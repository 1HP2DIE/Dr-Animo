package com.animo.app.download

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import java.io.File
import java.io.IOException

/**
 * Where finished downloads are published.
 *
 * The default is the shared **Downloads** folder (`Download/Animo/<Series>/`), so a file manager,
 * a USB cable or any video player finds the episode. The viewer can instead pick any folder from
 * the system picker; that tree permission is persisted in settings and used until they reset it.
 */
sealed class DownloadFolder {
    /** Public Downloads: `Download/Animo/<Series>/` (MediaStore on Android 10+). */
    data object Downloads : DownloadFolder()

    /** A folder the viewer picked through the system tree picker. */
    data class Chosen(val uri: Uri) : DownloadFolder()
}

object DownloadFolders {

    /**
     * Reads the saved preference. Anything that is not a `content://` tree URI — the empty default
     * or a corrupted value — falls back to the shared Downloads folder.
     */
    fun parse(saved: String?): DownloadFolder =
        saved?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { runCatching { Uri.parse(it) }.getOrNull() }
            ?.takeIf { it.scheme == "content" }
            ?.let(DownloadFolder::Chosen)
            ?: DownloadFolder.Downloads
}

/**
 * Writes a finished download to shared storage and reads/deletes it later.
 *
 * A download is staged in the app's private folder first (resumable, chunked, one file), then
 * published here by copying once:
 *  - **Chosen folder** — `DocumentFile`-free [DocumentsContract] calls: create (or reuse) a series
 *    folder inside the tree, create the file and stream the bytes in.
 *  - **Downloads (Android 10+)** — a [MediaStore.Downloads] entry under
 *    `Download/Animo/<Series>/`; no storage permission is needed.
 *  - **Downloads (Android 7–9)** — a plain file in the public Downloads folder; the caller asks for
 *    `WRITE_EXTERNAL_STORAGE` before the first download.
 *
 * A stored path is either an absolute path (classic file, old entries) or a `content://` URI
 * (MediaStore entry or picked-folder document). [playableUrl] turns either into the URL the player
 * opens — Media3's `DefaultDataSource` routes both `file://` and `content://`.
 */
class DownloadFiles(private val context: Context) {

    private val resolver get() = context.contentResolver

    /** Publishes [source] as `<series>/<fileName>` in [folder] and returns its stored path/URI. */
    fun publish(
        source: File,
        series: String,
        fileName: String,
        mime: String,
        folder: DownloadFolder,
    ): String = when (folder) {
        is DownloadFolder.Chosen -> publishToTree(source, series, fileName, mime, folder.uri)
        is DownloadFolder.Downloads ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                publishToMediaStore(source, series, fileName, mime)
            } else {
                publishLegacy(source, series, fileName)
            }
    }

    /** True when the stored file still exists (a MediaStore/folder entry or a plain file). */
    fun exists(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        if (!isContent(path)) return File(path).exists()
        val uri = Uri.parse(path)
        return runCatching {
            resolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        }.getOrDefault(false)
    }

    /** Deletes the stored file (plain file, MediaStore item or picked-folder document). */
    fun delete(path: String?) {
        if (path.isNullOrBlank()) return
        if (!isContent(path)) {
            runCatching { File(path).delete() }
            return
        }
        val uri = Uri.parse(path)
        runCatching {
            if (DocumentsContract.isDocumentUri(context, uri)) {
                DocumentsContract.deleteDocument(resolver, uri)
            } else {
                resolver.delete(uri, null, null)
            }
        }
    }

    // ---------------------------------------------------------------- Downloads (default)

    private fun publishToMediaStore(source: File, series: String, fileName: String, mime: String): String {
        val relative = "${Environment.DIRECTORY_DOWNLOADS}/Animo/$series"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, relative)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val uri = resolver.insert(collection, values)
            ?: throw IOException("could not create $fileName in Downloads")
        try {
            val out = resolver.openOutputStream(uri) ?: throw IOException("could not open $fileName for writing")
            out.use { target -> source.inputStream().use { input -> input.copyTo(target, BUFFER) } }
            val finished = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            resolver.update(uri, finished, null, null)
        } catch (error: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }
        return uri.toString()
    }

    @Suppress("DEPRECATION")
    private fun publishLegacy(source: File, series: String, fileName: String): String {
        try {
            val directory = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "Animo/$series",
            )
            if (!directory.exists() && !directory.mkdirs()) {
                throw IOException("could not create the Downloads folder")
            }
            val target = File(directory, fileName)
            val temp = File(directory, ".$fileName.part")
            source.inputStream().use { input -> temp.outputStream().use { output -> input.copyTo(output, BUFFER) } }
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.delete()
                throw IOException("could not save ${target.name}")
            }
            return target.absolutePath
        } catch (denied: SecurityException) {
            throw IOException("Allow storage access to save in Downloads, or pick a folder in Settings")
        }
    }

    // ---------------------------------------------------------------- chosen folder (SAF tree)

    private fun publishToTree(
        source: File,
        series: String,
        fileName: String,
        mime: String,
        tree: Uri,
    ): String = try {
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val seriesId = ensureDirectory(tree, rootId, series)
        val seriesUri = DocumentsContract.buildDocumentUriUsingTree(tree, seriesId)
        // Replace a same-named file (a retry / re-download) instead of leaving two copies.
        findChild(tree, seriesId, fileName)?.let { oldId ->
            runCatching {
                DocumentsContract.deleteDocument(
                    resolver,
                    DocumentsContract.buildDocumentUriUsingTree(tree, oldId),
                )
            }
        }
        val document = DocumentsContract.createDocument(resolver, seriesUri, mime, fileName)
            ?: throw IOException("could not create $fileName in the chosen folder")
        try {
            val out = resolver.openOutputStream(document, "w")
                ?: throw IOException("could not open $fileName in the chosen folder")
            out.use { target -> source.inputStream().use { input -> input.copyTo(target, BUFFER) } }
        } catch (error: Throwable) {
            runCatching { DocumentsContract.deleteDocument(resolver, document) }
            throw error
        }
        document.toString()
    } catch (denied: SecurityPermissionException) {
        throw IOException("Allow access to the picked folder, or pick it again in Settings")
    } catch (denied: SecurityException) {
        throw IOException("Allow access to the picked folder, or pick it again in Settings")
    }

    /** Thrown when the persisted tree permission was revoked; mapped to a readable message above. */
    private class SecurityPermissionException : RuntimeException()

    private fun ensureDirectory(tree: Uri, parentId: String, name: String): String {
        findChild(tree, parentId, name)?.let { return it }
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, parentId)
        val created = try {
            DocumentsContract.createDocument(resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, name)
        } catch (denied: SecurityException) {
            throw SecurityPermissionException()
        } ?: throw IOException("could not create the folder $name in the chosen folder")
        return DocumentsContract.getDocumentId(created)
    }

    private fun findChild(tree: Uri, parentId: String, name: String): String? {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        )
        return runCatching {
            resolver.query(children, columns, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    if (cursor.getString(1) == name) return cursor.getString(0)
                }
                null
            }
        }.getOrNull()
    }

    companion object {
        private const val BUFFER = 64 * 1024

        fun isContent(path: String): Boolean = path.startsWith("content://")

        /** What the player opens: a `content://` URI as-is, a plain path as `file://`. */
        fun playableUrl(path: String): String =
            if (isContent(path)) path else Uri.fromFile(File(path)).toString()

        /** MIME type the destination and external players key on, from the file name. */
        fun mimeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
            "mkv" -> "video/x-matroska"
            "ts" -> "video/mp2t"
            "srt" -> "application/x-subrip"
            "vtt" -> "text/vtt"
            "ass", "ssa" -> "text/plain"
            else -> "video/mp4"
        }

        /**
         * Human name of a picked tree folder, for Settings. Queries the provider first (a localized
         * or renamed folder) and falls back to the tree id's last segment.
         */
        fun folderName(context: Context, tree: Uri): String {
            val queried = runCatching {
                val document = DocumentsContract.buildDocumentUriUsingTree(
                    tree,
                    DocumentsContract.getTreeDocumentId(tree),
                )
                context.contentResolver
                    .query(document, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    }
            }.getOrNull()
            return queried?.takeIf { it.isNotBlank() }
                ?: tree.lastPathSegment
                    ?.substringAfterLast('/')
                    ?.substringAfterLast(':')
                    ?.takeIf { it.isNotBlank() }
                ?: "Chosen folder"
        }
    }
}

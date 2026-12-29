package com.animo.app.youtube.download

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.coroutines.coroutineContext

/** A freshly resolved track. [length] is what the player response said, when it said anything. */
data class YoutubeSource(val url: String, val itag: Int, val length: Long?)

/**
 * Downloads one googlevideo track into [fetch]'s part file in ranged chunks (an open-ended request
 * is throttled to playback speed). The part file's length is the resume point. An expired URL is
 * re-resolved once per failure; bytes are kept only when the new URL serves the same format and
 * length.
 */
class YoutubeRangeFetcher(
    private val client: OkHttpClient,
    private val userAgent: String,
    private val chunkBytes: Long = YoutubeDownloadRules.CHUNK_BYTES,
    private val retryDelayMs: Long = 2_000L,
) {

    /** Returns the track's total size once [part] holds all of it. */
    suspend fun fetch(
        part: File,
        initial: YoutubeSource,
        knownTotal: Long?,
        refresh: suspend () -> YoutubeSource,
        onProgress: suspend (have: Long, total: Long?) -> Unit,
    ): Long = withContext(Dispatchers.IO) {
        var source = initial
        var total = initial.length ?: knownTotal
        var refreshed = false
        var failures = 0
        while (true) {
            coroutineContext.ensureActive()
            if (total != null && part.length() > total) part.delete()
            val have = part.length()
            val range = YoutubeDownloadRules.nextRange(have, total, chunkBytes) ?: break
            val request = Request.Builder()
                .url(source.url)
                .header("User-Agent", userAgent)
                .header("Range", "bytes=${range.first}-${range.last}")
                .build()
            var expired = false
            var complete = false
            try {
                client.newCall(request).execute().use { response ->
                    when (response.code) {
                        403, 410 -> expired = true
                        206 -> {
                            val served = YoutubeDownloadRules.contentRangeTotal(response.header("Content-Range"))
                            if (served != null && total != null && served != total) {
                                // Another encode behind the same format: start this track over.
                                part.delete()
                                total = served
                                if (++failures > MAX_FAILURES) throw IOException("the file keeps changing size")
                            } else {
                                total = total ?: served
                                val got = append(response, part, total, onProgress)
                                if (got == 0L) throw IOException("the server sent no data")
                                // No size anywhere: a short answer is the end of the file.
                                if (total == null && got < range.last - range.first + 1) complete = true
                                failures = 0
                                refreshed = false
                            }
                        }
                        200 -> {
                            // The range was ignored: this body is the whole file.
                            part.delete()
                            val length = response.body?.contentLength()?.takeIf { it > 0L }
                            append(response, part, length, onProgress)
                            total = length ?: part.length()
                            if (part.length() < (length ?: 0L)) throw IOException("the download was cut short")
                        }
                        416 -> {
                            part.delete()
                            if (++failures > MAX_FAILURES) throw IOException("YouTube refused the range")
                        }
                        else -> throw IOException("YouTube answered HTTP ${response.code}")
                    }
                }
            } catch (error: IOException) {
                coroutineContext.ensureActive()
                if (++failures > MAX_FAILURES) throw error
                delay(retryDelayMs * failures)
                continue
            }
            if (expired) {
                if (refreshed) throw IOException("YouTube refused the download (the link expired)")
                val fresh = refresh()
                val sameContent = fresh.itag == source.itag &&
                    (fresh.length == null || total == null || fresh.length == total)
                if (!sameContent) {
                    part.delete()
                    total = fresh.length
                }
                source = fresh
                refreshed = true
                continue
            }
            onProgress(part.length(), total)
            if (complete) break
        }
        part.length()
    }

    /** Writes the body to the end of [part], reporting about once a second so slow chunks still move. */
    private suspend fun append(
        response: Response,
        part: File,
        total: Long?,
        onProgress: suspend (have: Long, total: Long?) -> Unit,
    ): Long {
        val input = response.body?.byteStream() ?: return 0L
        var written = 0L
        var reportedAt = System.currentTimeMillis()
        FileOutputStream(part, true).use { output ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                coroutineContext.ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
                written += read
                if (System.currentTimeMillis() - reportedAt >= REPORT_MS) {
                    reportedAt = System.currentTimeMillis()
                    onProgress(part.length(), total)
                }
            }
        }
        return written
    }

    private companion object {
        const val BUFFER = 64 * 1024
        const val MAX_FAILURES = 4
        const val REPORT_MS = 1_000L
    }
}

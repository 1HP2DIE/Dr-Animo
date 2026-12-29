package com.animo.app.youtube.download

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import com.animo.app.AppLog
import com.animo.app.R
import com.animo.app.download.DownloadFiles
import com.animo.app.download.DownloadFolders
import com.animo.app.player.Media3Factory
import com.animo.app.ui.settings.SettingsPreferences
import com.animo.app.youtube.YoutubeException
import com.animo.app.youtube.YoutubeStreamInfo
import com.animo.app.youtube.YoutubeVideo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap

/**
 * YouTube downloads: the list, the queue (one WorkManager job that drains it, [PARALLEL] at a time),
 * and the finished files. Parts are staged in the app's private folder, merged there and published
 * with the same [DownloadFiles] the episode downloader uses.
 */
class YoutubeDownloadCenter(
    private val context: Context,
    /** Fresh stream info for a video id; throws with a readable message. */
    private val resolve: suspend (String) -> YoutubeStreamInfo,
) {
    private val store = YoutubeDownloadStore(File(context.filesDir, "youtube_downloads.json"))
    private val files = DownloadFiles(context)
    private val preferences = SettingsPreferences(context)
    private val fetcher = YoutubeRangeFetcher(Media3Factory.playbackClient, Media3Factory.DEFAULT_USER_AGENT)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()

    /** Rows a delete is removing: a resume must not overtake the cancel that comes before it. */
    private val deleting = ConcurrentHashMap.newKeySet<String>()

    /** Pause, resume and delete run one after another, so a resume never overtakes its pause. */
    private val actions = Mutex()

    val entries: StateFlow<List<YoutubeDownloadEntry>> = store.entries

    init {
        scope.launch {
            // The list is read off the main thread; nothing is written before it is in memory.
            store.load()
            reconcileMissing()
            // Unfinished rows come back as QUEUED: give them a job so the download resumes.
            if (store.entries.value.any { it.status == YoutubeDownloadStatus.QUEUED }) schedule()
        }
    }

    /** Re-checks the finished rows: a file removed behind the app's back turns back into a retry. */
    fun reconcile() {
        scope.launch {
            store.load()
            actions.withLock { reconcileMissing() }
        }
    }

    private suspend fun reconcileMissing() {
        store.entries.value
            .filter { it.status == YoutubeDownloadStatus.DONE && !files.exists(it.filePath) }
            .forEach { entry ->
                store.update(entry.id) {
                    it.copy(
                        status = YoutubeDownloadStatus.FAILED,
                        filePath = null,
                        bytesDone = 0L,
                        error = context.getString(R.string.ui_youtube_dl_error_gone),
                    )
                }
            }
    }

    /** Waits until the saved list is in memory; the worker calls this before deciding to stop. */
    internal suspend fun awaitLoaded() {
        store.load()
    }

    suspend fun options(videoId: String): Result<List<YoutubeDownloadOption>> = try {
        val info = resolve(videoId)
        val options = YoutubeDownloadRules.options(info)
        when {
            info.isLive -> Result.failure(YoutubeException(context.getString(R.string.ui_youtube_dl_error_live)))
            options.isEmpty() -> Result.failure(YoutubeException(context.getString(R.string.ui_youtube_dl_error_none)))
            else -> Result.success(options)
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        Result.failure(YoutubeException(describe(error), error))
    }

    fun enqueue(video: YoutubeVideo, height: Int?) {
        scope.launch {
            store.load()
            val queued = actions.withLock {
                val id = YoutubeDownloadRules.entryId(video.id, height)
                if (id in deleting) return@withLock false
                val previous = store.get(id)
                if (previous != null) {
                    requeueRow(previous)
                } else {
                    store.upsert(
                        YoutubeDownloadEntry(
                            id = id,
                            videoId = video.id,
                            title = video.title,
                            channelName = video.channelName.orEmpty(),
                            thumbnailUrl = video.thumbnailUrl,
                            height = height,
                            createdAtMs = System.currentTimeMillis(),
                        ),
                    )
                    true
                }
            }
            if (queued) schedule()
        }
    }

    /** Resume a paused row or retry a failed one. */
    fun resume(id: String) {
        scope.launch {
            store.load()
            val queued = actions.withLock {
                if (id in deleting) return@withLock false
                store.get(id)?.let { requeueRow(it) } ?: false
            }
            if (queued) schedule()
        }
    }

    /** Pauses every running and queued row, keeping each one's downloaded parts. */
    fun pauseAll() {
        scope.launch {
            store.load()
            val running = actions.withLock {
                val ids = store.entries.value
                    .filter {
                        it.status == YoutubeDownloadStatus.QUEUED || it.status == YoutubeDownloadStatus.RUNNING
                    }
                    .map { it.id }
                ids.forEach { id ->
                    store.update(
                        id,
                        { it.status == YoutubeDownloadStatus.QUEUED || it.status == YoutubeDownloadStatus.RUNNING },
                    ) {
                        it.copy(status = YoutubeDownloadStatus.PAUSED, stage = YoutubeDownloadStage.FETCHING, speedBps = 0L)
                    }
                }
                ids.mapNotNull { jobs[it] }
            }
            // A network read or a file copy can take a while: never wait for it under the shared lock.
            running.forEach { it.cancelAndJoin() }
        }
    }

    /** Queues every paused row again and starts the worker when there is something to run. */
    fun resumeAll() {
        scope.launch {
            store.load()
            val queued = actions.withLock {
                var any = false
                store.entries.value
                    .filter { it.status == YoutubeDownloadStatus.PAUSED }
                    .forEach { entry -> if (requeueRow(entry)) any = true }
                any
            }
            if (queued) schedule()
        }
    }

    fun pause(id: String) {
        scope.launch {
            store.load()
            val job = actions.withLock {
                store.update(id, { it.status == YoutubeDownloadStatus.QUEUED || it.status == YoutubeDownloadStatus.RUNNING }) {
                    it.copy(status = YoutubeDownloadStatus.PAUSED, stage = YoutubeDownloadStage.FETCHING, speedBps = 0L)
                }
                jobs[id]
            }
            // A network read or a file copy can take a while: never wait for it under the shared lock.
            job?.cancelAndJoin()
        }
    }

    /** Cancels if needed, then removes the file, the parts and the row. */
    fun delete(id: String) {
        scope.launch {
            store.load()
            val job = actions.withLock {
                deleting.add(id)
                store.update(id) { it.copy(status = YoutubeDownloadStatus.PAUSED, stage = YoutubeDownloadStage.FETCHING, speedBps = 0L) }
                jobs[id]
            }
            job?.cancelAndJoin()
            actions.withLock {
                try {
                    store.get(id)?.let { files.delete(it.filePath) }
                    staging(id).deleteRecursively()
                    store.remove(id)
                } finally {
                    deleting.remove(id)
                }
            }
        }
    }

    /** The finished file's URI, or `null` when it is gone. */
    fun openUri(entry: YoutubeDownloadEntry): Uri? = runCatching {
        val path = entry.filePath?.takeIf { files.exists(it) } ?: return null
        if (DownloadFiles.isContent(path)) {
            Uri.parse(path)
        } else {
            FileProvider.getUriForFile(context, "${context.packageName}.downloads", File(path))
        }
    }.onFailure { AppLog.w("youtube download cannot be opened", it) }.getOrNull()

    /** `ACTION_VIEW` on the finished file, or `null` when it is gone. */
    fun openIntent(entry: YoutubeDownloadEntry): Intent? {
        val uri = openUri(entry) ?: return null
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, entry.mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra("title", entry.title)
        }
    }

    /** Moves [entry] back into the queue; true when it is now waiting for the worker. */
    private suspend fun requeueRow(entry: YoutubeDownloadEntry): Boolean {
        val done = entry.status == YoutubeDownloadStatus.DONE && files.exists(entry.filePath)
        if (done || entry.status == YoutubeDownloadStatus.RUNNING) return false
        store.update(entry.id) {
            it.copy(
                status = YoutubeDownloadStatus.QUEUED,
                stage = YoutubeDownloadStage.FETCHING,
                speedBps = 0L,
                bytesTotal = 0L,
                filePath = null,
                error = null,
            )
        }
        return true
    }

    // Appending (not KEEP) so a row added while the running job is finishing is still picked up.
    private suspend fun schedule() {
        // Wi-Fi only: the queued work waits for an unmetered network instead of burning mobile data.
        val network = if (preferences.wifiOnlyDownloads.first()) NetworkType.UNMETERED else NetworkType.CONNECTED
        val request = OneTimeWorkRequestBuilder<YoutubeDownloadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    /** Called by [YoutubeDownloadWorker]: runs until nothing is queued or running. */
    internal suspend fun drain(
        onTick: (List<YoutubeDownloadEntry>) -> Unit,
        onFinished: (YoutubeDownloadEntry) -> Unit,
    ): Unit = coroutineScope {
        while (true) {
            while (jobs.size < PARALLEL) {
                val entry = store.claimNext(System.nanoTime()) ?: break
                val job = launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                    run(entry.id, entry.runToken)
                    store.get(entry.id)
                        ?.takeIf { it.status == YoutubeDownloadStatus.DONE || it.status == YoutubeDownloadStatus.FAILED }
                        ?.let(onFinished)
                }
                jobs[entry.id] = job
                job.invokeOnCompletion { jobs.remove(entry.id, job) }
                // Paused between the claim and the job being visible to pause().
                if (store.get(entry.id)?.status == YoutubeDownloadStatus.RUNNING) job.start() else job.cancel()
            }
            if (jobs.isEmpty()) break
            onTick(entries.value.filter { it.status == YoutubeDownloadStatus.RUNNING })
            delay(TICK_MS)
        }
    }

    private suspend fun run(id: String, token: Long) {
        // Every write goes through this, so a paused or replaced run cannot touch the row.
        suspend fun mine(change: (YoutubeDownloadEntry) -> YoutubeDownloadEntry): Boolean =
            store.update(id, { it.status == YoutubeDownloadStatus.RUNNING && it.runToken == token }, change)

        try {
            val entry = store.get(id) ?: return
            val directory = staging(id).apply { mkdirs() }
            val name = YoutubeDownloadRules.fileName(entry.title, entry.videoId, entry.height)
            // A finished merge that could not be saved is kept, so a retry only saves it.
            val output = File(directory, if (entry.isAudio) "output.m4a" else "output.mp4")
            if (!output.exists()) produce(entry, directory, output, ::mine)
            val length = output.length()
            mine { it.copy(stage = YoutubeDownloadStage.SAVING, bytesDone = length, bytesTotal = length, speedBps = 0L) }
            val folder = DownloadFolders.parse(preferences.downloadFolderUri.first())
            var published: String? = null
            try {
                // Cancellable: a pause or delete cancels this copy's coroutine, and whatever reached
                // the shared folder is removed below.
                withContext(Dispatchers.IO) {
                    published = files.publish(output, FOLDER, name, entry.mime, folder)
                }
                currentCoroutineContext().ensureActive()
                val path = published ?: throw YoutubeException(context.getString(R.string.ui_youtube_dl_error_save))
                val kept = mine {
                    it.copy(status = YoutubeDownloadStatus.DONE, filePath = path, error = null)
                }
                if (kept) directory.deleteRecursively() else files.delete(path)
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable) {
                    published?.let { files.delete(it) }
                }
                throw cancelled
            }
        } catch (cancelled: CancellationException) {
            // Stopped by the system (not by the viewer): wait in the queue for the rescheduled job.
            withContext(NonCancellable) {
                mine { it.copy(status = YoutubeDownloadStatus.QUEUED, stage = YoutubeDownloadStage.FETCHING, speedBps = 0L) }
            }
            throw cancelled
        } catch (error: Throwable) {
            AppLog.w("youtube download $id failed", error)
            mine { it.copy(status = YoutubeDownloadStatus.FAILED, error = describe(error), speedBps = 0L) }
        }
    }

    /** Fetches the track(s) for [entry] and leaves the finished file at [output]. */
    private suspend fun produce(
        entry: YoutubeDownloadEntry,
        directory: File,
        output: File,
        mine: suspend ((YoutubeDownloadEntry) -> YoutubeDownloadEntry) -> Boolean,
    ) {
        suspend fun choose(): YoutubeDownloadOption = options(entry.videoId).getOrThrow()
            .firstOrNull { it.height == entry.height }
            ?: throw YoutubeException(context.getString(R.string.ui_youtube_dl_error_quality))

        val option = choose()
        mine { it.copy(stage = YoutubeDownloadStage.FETCHING) }
        val videoPart = File(directory, "video.part")
        val audioPart = File(directory, "audio.part")

        // Keep a part only when it came from the same format and length as what is served now.
        fun total(part: File, itag: Int, stored: Long, fresh: Int, length: Long?): Long? {
            val same = itag == fresh && (length == null || stored == 0L || stored == length)
            if (!same) part.delete()
            return length ?: stored.takeIf { same && it > 0L }
        }

        var videoTotal = option.video?.let {
            total(videoPart, entry.videoItag, entry.videoBytes, it.itag, it.contentLength)
        }
        var audioTotal = option.audio?.let {
            total(audioPart, entry.audioItag, entry.audioBytes, it.itag, it.contentLength)
        }
        // A previous attempt may have had the other layout: only the current option's parts exist.
        if (option.video == null) videoPart.delete()
        if (option.audio == null) audioPart.delete()
        mine {
            it.copy(
                videoItag = option.video?.itag ?: 0,
                videoBytes = videoTotal ?: 0L,
                audioItag = option.audio?.itag ?: 0,
                audioBytes = audioTotal ?: 0L,
            )
        }
        fun partBytes(): Long =
            (if (option.video != null) videoPart.length() else 0L) +
                (if (option.audio != null) audioPart.length() else 0L)
        checkSpace(directory, option.sizeBytes, partBytes())

        var sampleAt = System.currentTimeMillis()
        var sampleBytes = partBytes()
        suspend fun report() {
            val now = System.currentTimeMillis()
            val done = partBytes()
            val known = (option.video == null || videoTotal != null) && (option.audio == null || audioTotal != null)
            val speed = if (now > sampleAt) (done - sampleBytes).coerceAtLeast(0L) * 1000 / (now - sampleAt) else 0L
            sampleAt = now
            sampleBytes = done
            mine {
                it.copy(
                    bytesDone = done,
                    bytesTotal = if (known) (videoTotal ?: 0L) + (audioTotal ?: 0L) else 0L,
                    speedBps = speed,
                    videoBytes = videoTotal ?: 0L,
                    audioBytes = audioTotal ?: 0L,
                )
            }
        }

        option.video?.let { format ->
            videoTotal = fetcher.fetch(
                part = videoPart,
                initial = YoutubeSource(format.url, format.itag, format.contentLength),
                knownTotal = videoTotal,
                refresh = {
                    val fresh = choose().video ?: throw YoutubeException(context.getString(R.string.ui_youtube_dl_error_quality))
                    YoutubeSource(fresh.url, fresh.itag, fresh.contentLength)
                },
                onProgress = { _, size ->
                    videoTotal = size
                    report()
                },
            )
        }
        option.audio?.let { format ->
            audioTotal = fetcher.fetch(
                part = audioPart,
                initial = YoutubeSource(format.url, format.itag, format.contentLength),
                knownTotal = audioTotal,
                refresh = {
                    val fresh = choose().audio ?: throw YoutubeException(context.getString(R.string.ui_youtube_dl_error_quality))
                    YoutubeSource(fresh.url, fresh.itag, fresh.contentLength)
                },
                onProgress = { _, size ->
                    audioTotal = size
                    report()
                },
            )
        }

        if (option.audio == null) {
            if (!videoPart.renameTo(output)) throw YoutubeException(context.getString(R.string.ui_youtube_dl_error_save))
            return
        }
        // The merge is reported against the size of the parts, so it starts over from zero.
        val parts = videoPart.length() + audioPart.length()
        mine {
            it.copy(
                stage = YoutubeDownloadStage.MERGING,
                bytesDone = 0L,
                bytesTotal = parts,
                speedBps = 0L,
            )
        }
        checkSpace(directory, parts, parts)
        val merged = File(directory, "merge.tmp")
        try {
            YoutubeMuxer.mux(
                video = videoPart.takeIf { option.video != null },
                audio = audioPart,
                target = merged,
                onProgress = { fraction ->
                    mine { it.copy(bytesDone = (fraction.toDouble() * parts).toLong(), bytesTotal = parts) }
                },
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            AppLog.w("youtube merge failed", error)
            // Damaged parts would fail every retry: fetch them again. A full disk keeps them.
            if (directory.usableSpace > parts + SPACE_MARGIN) {
                videoPart.delete()
                audioPart.delete()
                mine {
                    it.copy(
                        videoItag = 0,
                        videoBytes = 0L,
                        audioItag = 0,
                        audioBytes = 0L,
                        bytesDone = 0L,
                        bytesTotal = 0L,
                    )
                }
            }
            throw YoutubeException(context.getString(R.string.ui_youtube_dl_error_merge), error)
        }
        if (!merged.renameTo(output)) throw YoutubeException(context.getString(R.string.ui_youtube_dl_error_save))
        videoPart.delete()
        audioPart.delete()
    }

    /** Room for what is still to fetch plus one more copy (the merge, then the published file). */
    private fun checkSpace(directory: File, size: Long?, have: Long) {
        if (size == null) return
        if (directory.usableSpace < (size - have).coerceAtLeast(0L) + size + SPACE_MARGIN) {
            throw YoutubeException(context.getString(R.string.ui_youtube_dl_error_space))
        }
    }

    /** A user-facing reason; raw exception text and host names never reach the screen. */
    private fun describe(error: Throwable): String {
        if (error is YoutubeException) {
            val cause = error.cause
            val message = error.message
            return when {
                cause.isNetwork() -> context.getString(R.string.ui_youtube_dl_error_network)
                cause != null && message == cause.message -> context.getString(R.string.ui_youtube_dl_error_failed)
                !message.isNullOrBlank() -> message
                else -> context.getString(R.string.ui_youtube_dl_error_failed)
            }
        }
        return when {
            error.message?.contains("ENOSPC") == true -> context.getString(R.string.ui_youtube_dl_error_space)
            error.isNetwork() -> context.getString(R.string.ui_youtube_dl_error_network)
            else -> context.getString(R.string.ui_youtube_dl_error_failed)
        }
    }

    private fun Throwable?.isNetwork(): Boolean =
        this is java.net.UnknownHostException || this is java.net.ConnectException ||
            this is java.net.SocketTimeoutException

    private fun staging(id: String): File =
        File(context.filesDir, "youtube-parts").resolve(id.replace(Regex("""[^A-Za-z0-9._-]"""), "_"))

    private companion object {
        const val FOLDER = "YouTube"
        const val WORK_NAME = "youtube-downloads"
        const val PARALLEL = 2
        const val TICK_MS = 1_000L
        const val SPACE_MARGIN = 50L * 1024L * 1024L
    }
}

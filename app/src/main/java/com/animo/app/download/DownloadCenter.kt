package com.animo.app.download

import android.content.ClipData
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
import androidx.work.workDataOf
import com.animo.app.AppLog
import com.animo.app.domain.model.Anime
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.Episode
import com.animo.app.domain.model.PlayableStream
import com.animo.app.domain.model.StreamContainer
import com.animo.app.domain.model.StreamSubtitle
import com.animo.app.domain.repo.AnimeRepository
import com.animo.app.domain.repo.StreamRepository
import com.animo.app.ui.settings.SettingsPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.CancellationException

/**
 * Everything about downloads in one place: the list, the queue (WorkManager, one unique job per
 * episode so a double tap cannot download twice), offline playback and handing a file to another
 * player.
 *
 * Files are staged in the app's private folder while downloading (resumable parts), then published
 * to the viewer's chosen folder, or to the shared **Downloads** folder (`Download/Animo/<Series>/`)
 * when none is picked — see [DownloadFiles]. A finished row stores either a `content://` URI or a
 * classic absolute path, so older rows keep playing.
 */
class DownloadCenter(
    private val context: Context,
    private val animeRepository: AnimeRepository,
    /** The network resolver, never the offline-first one: a download must fetch the real stream. */
    private val streamRepository: () -> StreamRepository,
    client: OkHttpClient,
) {
    private val store = DownloadStore(File(context.filesDir, "downloads.json"))
    private val preferences = SettingsPreferences(context)
    private val files = DownloadFiles(context)

    /** Lifetime of the app, for upkeep and batch queueing that no screen owns. */
    private val maintenance = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + Dispatchers.IO,
    )
    private val engine = DownloadEngine(client)

    val entries: StateFlow<List<DownloadEntry>> = store.entries

    init {
        // A queued row must always have a job behind it. `KEEP` leaves an existing job alone, so
        // this only revives rows whose job was lost (an interrupted server switch, a cleared queue).
        maintenance.launch {
            store.entries.value
                .filter { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.RUNNING }
                .forEach { schedule(it.id) }
        }
        reconcileFiles()
    }

    /**
     * Marks finished rows whose file is gone.
     *
     * A restore from a backup that did not carry the media, or a file manager on older Android,
     * leaves a row that says DONE and does nothing when tapped — and the only action offered on a
     * finished row is Delete. Saying it failed puts Retry back on the row instead.
     */
    private fun reconcileFiles() {
        maintenance.launch {
            store.entries.value
                .filter { it.status == DownloadStatus.DONE }
                .filter { entry -> !files.exists(entry.filePath) }
                .forEach { entry ->
                    store.update(entry.id) {
                        it.copy(
                            status = DownloadStatus.FAILED,
                            filePath = null,
                            progress = 0f,
                            error = "The file is no longer on this phone. Download it again.",
                        )
                    }
                }
        }
    }

    fun entry(episodeId: Long, audio: AudioTrack): DownloadEntry? =
        store.get(DownloadEntry.idOf(episodeId, audio.name))

    /** Every download of [episodeId], whatever its language. */
    fun entriesFor(episodeId: Long): List<DownloadEntry> = entries.value.filter { it.episodeId == episodeId }

    /**
     * Every language any server offers for [episode], merged across servers: "Japanese" on Server 1
     * and Server 2 is one choice with two sources. Original and English keep the SUB/DUB keys the
     * rest of the app uses; anything else (Hindi, Tamil…) gets its own.
     */
    suspend fun languages(animeId: Int, episode: Episode): List<DownloadLanguage> {
        val options = runCatching { streamRepository().serverOptions(animeId, episode) }.getOrDefault(emptyList())
        val merged = linkedMapOf<String, DownloadLanguage>()
        options.filter { it.reachable }.forEach { option ->
            option.languages.forEach { language ->
                val key = keyOf(language.audio, language.languageCode)
                val source = LanguageSource(option.server, language.id)
                val current = merged[key]
                merged[key] = current?.copy(sources = current.sources + source)
                    ?: DownloadLanguage(key, labelOf(key, language.label), language.audio, listOf(source))
            }
        }
        if (merged.isEmpty()) {
            if (episode.hasAudio(AudioTrack.SUB)) merged["SUB"] = DownloadLanguage("SUB", "Japanese (SUB)", AudioTrack.SUB, listOf(LanguageSource(null, null)))
            if (episode.hasAudio(AudioTrack.DUB)) merged["DUB"] = DownloadLanguage("DUB", "English (DUB)", AudioTrack.DUB, listOf(LanguageSource(null, null)))
        }
        val order = listOf("SUB", "DUB")
        return merged.values.sortedBy { order.indexOf(it.key).takeIf { i -> i >= 0 } ?: order.size }
    }

    /** Qualities and subtitle tracks one server has for one language. Resolving is the slow part. */
    suspend fun probe(animeId: Int, episode: Episode, language: DownloadLanguage, source: LanguageSource): Result<Probe> {
        val resolved = try {
            streamRepository().resolve(animeId, episode, language.audio, source.server, source.languageId)
        } catch (cancelled: CancellationException) {
            // mapCatching used to convert cancellation into a "failed" probe result, letting the
            // caller mark a cancelled probe complete and skip that server forever (BD-05).
            throw cancelled
        } catch (error: Throwable) {
            return Result.failure(error)
        }
        val stream = resolved.getOrElse { return Result.failure(it) }
        return try {
            Result.success(
                Probe(
                    source = source,
                    qualities = engine.options(stream),
                    subtitles = stream.subtitles.map { it.label }.distinct(),
                    defaultSubtitle = engine.defaultSubtitle(stream),
                ),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Result.failure(error)
        }
    }

    suspend fun enqueue(anime: Anime, episode: Episode, request: DownloadRequest) {
        val id = DownloadEntry.idOf(episode.id, request.language.key)
        val previous = store.get(id)
        if (previous != null && (isDone(previous) || previous.status == DownloadStatus.RUNNING)) return
        // A screen's scope dies on back; a queued row must still reach WorkManager and the disk.
        withContext(Dispatchers.IO + NonCancellable) {
        store.upsert(
            DownloadEntry(
                id = id,
                animeId = anime.id,
                animeTitle = anime.title,
                episodeId = episode.id,
                episodeNumber = episode.number,
                episodeTitle = episode.title,
                audio = request.language.audio.name,
                server = request.source.server?.number,
                languageId = request.source.languageId,
                languageLabel = if (request.language.key in setOf("SUB", "DUB")) "" else request.language.label,
                subtitleLabel = request.subtitleLabel,
                targetHeight = request.targetHeight,
                createdAtMs = previous?.createdAtMs ?: System.currentTimeMillis(),
            ),
        )
        schedule(id)
        }
    }

    /**
     * Queues [episodes] one after another with the automatic server and subtitle choice, in
     * [preferredAudio] when the episode offers it. Runs on the app-lifetime scope, so leaving the
     * screen does not stop it. Episodes already downloaded, queued or running are skipped, and one
     * that fails does not stop the rest.
     */
    fun enqueueMany(anime: Anime, episodes: List<Episode>, preferredAudio: AudioTrack, targetHeight: Int) {
        maintenance.launch {
            episodes.forEach { episode ->
                try {
                    if (entriesFor(episode.id).any { it.status != DownloadStatus.FAILED }) return@forEach
                    val languages = languages(anime.id, episode)
                    val language = languages.firstOrNull { it.key == preferredAudio.name }
                        ?: languages.firstOrNull()
                        ?: return@forEach
                    enqueue(anime, episode, DownloadRequest(language, language.sources.first(), targetHeight, null))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    AppLog.w("could not queue episode ${episode.id}", error)
                }
            }
        }
    }

    /**
     * Makes the next in-app playback of this episode use [entry]'s file even when it is not plain
     * SUB/DUB (a Hindi download, say): the Downloads screen calls it right before opening the player.
     */
    fun pinForPlayback(entry: DownloadEntry) {
        pinned[entry.episodeId] = entry.id
    }

    private val pinned = java.util.concurrent.ConcurrentHashMap<Long, String>()

    suspend fun retry(id: String) = withContext(Dispatchers.IO + NonCancellable) {
        store.update(id) { it.copy(status = DownloadStatus.QUEUED, error = null) }
        schedule(id, replace = true)
    }

    /** Cancels a running download and deletes whatever it wrote. */
    suspend fun delete(id: String) = withContext(Dispatchers.IO + NonCancellable) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(id))
        // Files first, row second: a row that points at deleted files can only be deleted again,
        // while an orphaned file would never be reachable from the UI.
        store.get(id)?.let(::removeFiles)
        store.remove(id)
    }

    private fun removeFiles(entry: DownloadEntry) {
        files.delete(entry.filePath)
        files.delete(entry.subtitlePath)
        // Unfinished pieces live in the entry's own staging folder, wherever the final folder is.
        stagingFor(entry).deleteRecursively()
    }

    /** Finished and still on disk — a `content://` URI is checked through the resolver. */
    private fun isDone(entry: DownloadEntry): Boolean =
        entry.status == DownloadStatus.DONE && files.exists(entry.filePath)

    /** Servers that have [entry]'s language for its episode, for the "change server" picker. */
    suspend fun sourcesFor(entry: DownloadEntry): List<LanguageSource> {
        val episode = animeRepository.observeEpisodes(entry.animeId).first().firstOrNull { it.id == entry.episodeId }
            ?: return emptyList()
        val key = entry.id.substringAfter(':')
        return languages(entry.animeId, episode).firstOrNull { it.key == key }?.sources.orEmpty()
            .filter { it.server != null }
    }

    /**
     * Starts [id] again on another server. Pieces from different servers never mix (each server
     * has its own encode, so byte N or segment N is a different moment), so the old file goes.
     */
    suspend fun changeServer(id: String, source: LanguageSource) = withContext(Dispatchers.IO + NonCancellable) {
        stopAndWait(id)
        store.get(id)?.let { entry ->
            removeFiles(entry)
            store.update(id) {
                it.restartOn(source, note = null)
            }
            schedule(id, replace = true)
        }
    }

    /**
     * Cancels the job for [id] and waits (briefly) until it has really stopped. Cancelling is
     * asynchronous: without the wait, the old job can still write a last piece into the file the
     * new server is about to start, and a `KEEP` enqueue would be dropped as a duplicate.
     */
    private suspend fun stopAndWait(id: String) {
        val work = WorkManager.getInstance(context)
        work.cancelUniqueWork(workName(id))
        kotlinx.coroutines.withTimeoutOrNull(5_000L) {
            work.getWorkInfosForUniqueWorkFlow(workName(id)).first { infos ->
                infos.none { it.state == androidx.work.WorkInfo.State.RUNNING }
            }
        }
    }

    private fun DownloadEntry.restartOn(source: LanguageSource, note: String?) = copy(
        server = source.server?.number,
        languageId = source.languageId,
        status = DownloadStatus.QUEUED,
        progress = 0f,
        bytesDone = 0L,
        bytesTotal = 0L,
        speedBps = 0L,
        qualityLabel = "",
        filePath = null,
        subtitlePath = null,
        error = null,
        note = note,
        runToken = System.nanoTime(),
    )

    /**
     * Called by [DownloadWorker]. When a server fails, the download starts over on the next server
     * that has the same language, until one works or none is left. Returns false on final failure.
     */
    internal suspend fun run(id: String, onProgress: (DownloadEntry) -> Unit): Boolean {
        val tried = mutableSetOf<Int>()
        while (true) {
            val token = store.get(id)?.runToken ?: return true
            when (attempt(id, onProgress)) {
                Attempt.DONE -> return true
                // A full disk, an unmounted card: another server would fail the same way, after
                // downloading the whole episode again.
                Attempt.LOCAL_FAILED -> return false
                Attempt.SERVER_FAILED -> Unit
            }
            // Cancelled, or another server was picked meanwhile: that run owns the row now.
            if (!kotlinx.coroutines.currentCoroutineContext().isActive) return false
            val failed = store.get(id)?.takeIf { it.runToken == token } ?: return false
            // Auto-order resolution already swept every server inside the repository; without a
            // concrete failed server there is nothing new to try (and retrying the same sweep was
            // the "up to 4 full sweeps" path).
            val failedServer = failed.server ?: return false
            tried.add(failedServer)
            val next = runCatching { sourcesFor(failed) }.getOrDefault(emptyList())
                .firstOrNull { it.server != null && it.server.number !in tried }
                ?: return false
            AppLog.i("download $id: Server ${failed.server} failed, switching to ${next.server?.label}")
            removeFiles(failed)
            store.update(id) {
                // Somebody may have picked another server while this attempt was finishing; that
                // choice wins over the fallback.
                if (it.runToken == token) {
                    it.restartOn(next, note = "Server ${failed.server ?: "?"} failed · switched to ${next.server?.label}")
                } else {
                    it
                }
            }
        }
    }

    private enum class Attempt { DONE, SERVER_FAILED, LOCAL_FAILED }

    private suspend fun attempt(id: String, onProgress: (DownloadEntry) -> Unit): Attempt {
        val entry = store.get(id) ?: return Attempt.DONE
        if (isDone(entry)) return Attempt.DONE
        val token = entry.runToken
        // Every write below goes through this, so a superseded job cannot touch the new run's row.
        suspend fun mine(change: (DownloadEntry) -> DownloadEntry) =
            store.update(id) { if (it.runToken == token) change(it) else it }
        mine { it.copy(status = DownloadStatus.RUNNING, error = null, speedBps = 0L) }
        // Speed: bytes over the last few seconds, smoothed so one stalled range does not make the
        // meter jump to zero and back.
        var sampleAt = System.currentTimeMillis()
        var sampleBytes = -1L
        var speed = 0.0
        var lastPersistMs = 0L
        return try {
            val audio = AudioTrack.entries.firstOrNull { it.name == entry.audio } ?: AudioTrack.SUB
            val episode = animeRepository.observeEpisodes(entry.animeId).first().firstOrNull { it.id == entry.episodeId }
                ?: throw DownloadException("the episode is no longer in the catalogue")
            val stream = streamRepository().resolve(
                entry.animeId,
                episode,
                audio,
                entry.server?.let { com.animo.app.domain.model.StreamServer.fromNumber(it) },
                entry.languageId,
            ).getOrThrow()
            // Automatic order may land anywhere; remember where, so a failure moves on from there.
            stream.server?.let { actual -> mine { it.copy(server = actual.number) } }
            val serverTag = (stream.server?.number ?: entry.server)?.let { " S$it" }.orEmpty()
            val staging = stagingFor(entry)
            val result = engine.download(
                stream = stream,
                targetHeight = entry.targetHeight,
                directory = staging,
                // The server is in the name, so a late write from a job on another server never lands
                // in this run's file or its resume ledger.
                baseName = { quality -> "${filePrefix(entry)} [${audioLabel(entry)} $quality$serverTag]" },
                subtitleLabel = entry.subtitleLabel,
                onProgress = { done, total, fraction ->
                    val now = System.currentTimeMillis()
                    if (sampleBytes < 0) {
                        sampleBytes = done
                        sampleAt = now
                    } else if (now - sampleAt >= SPEED_WINDOW_MS) {
                        val instant = (done - sampleBytes).coerceAtLeast(0L) * 1000.0 / (now - sampleAt)
                        speed = if (speed == 0.0) instant else speed * 0.6 + instant * 0.4
                        sampleBytes = done
                        sampleAt = now
                    }
                    // Every write here rewrites the whole JSON list and wakes every collector, so
                    // the store is told about progress about once a second, not on every tick.
                    if (now - lastPersistMs < PERSIST_INTERVAL_MS) {
                        store.get(id)?.let(onProgress)
                        return@download
                    }
                    lastPersistMs = now
                    mine {
                        // A range that failed after counting its bytes can report past 100%; the bar
                        // must never draw beyond its track.
                        it.copy(
                            bytesDone = done,
                            bytesTotal = total,
                            progress = fraction.coerceIn(0f, 1f),
                            speedBps = speed.toLong(),
                        )
                    }
                    store.get(id)?.let(onProgress)
                },
            )
            // Publish from the private staging folder to the viewer's folder (chosen, or Downloads).
            // The staging copy is only removed after the destination accepted the whole file, so a
            // failed copy can be retried without downloading the episode again.
            val mime = DownloadFiles.mimeFor(result.file.name)
            val length = result.file.length()
            val series = seriesFolder(entry)
            val folder = DownloadFolders.parse(preferences.downloadFolderUri.first())
            val published = withContext(Dispatchers.IO) {
                val video = files.publish(result.file, series, result.file.name, mime, folder)
                // A subtitle is a side-car: losing it must not fail an otherwise finished episode.
                val subtitle = result.subtitle?.let { sub ->
                    runCatching {
                        files.publish(sub, series, sub.name, DownloadFiles.mimeFor(sub.name), folder)
                    }.onFailure { AppLog.w("download subtitle publish failed", it) }.getOrNull()
                }
                video to subtitle
            }
            staging.deleteRecursively()
            mine {
                it.copy(
                    status = DownloadStatus.DONE,
                    progress = 1f,
                    speedBps = 0L,
                    filePath = published.first,
                    subtitlePath = published.second,
                    mime = mime,
                    qualityLabel = result.qualityLabel,
                    bytesDone = length,
                    bytesTotal = length,
                )
            }
            Attempt.DONE
        } catch (cancelled: CancellationException) {
            // Deleted or stopped by the system: WorkManager reschedules a stopped job by itself.
            // The coroutine is already cancelled, so a plain suspend store write would throw before
            // persisting and leave the row stuck at RUNNING until the next process start (BD-28).
            withContext(NonCancellable) {
                store.get(id)?.let { current ->
                    if (current.status == DownloadStatus.RUNNING) mine { it.copy(status = DownloadStatus.QUEUED) }
                }
            }
            throw cancelled
        } catch (error: Throwable) {
            AppLog.w("download $id failed", error)
            mine { it.copy(status = DownloadStatus.FAILED, error = describe(error), speedBps = 0L) }
            if (error.isServerProblem()) Attempt.SERVER_FAILED else Attempt.LOCAL_FAILED
        }
    }

    /**
     * The downloaded file as a stream the app's own player can open, or `null` when this episode
     * and audio are not downloaded (or the file was removed behind the app's back).
     */
    fun localStream(episodeId: Long, audio: AudioTrack): PlayableStream? {
        val entry = selectOfflineEntry(
            episodeId = episodeId,
            audioName = audio.name,
            pinnedId = pinned[episodeId],
            get = store::get,
            entriesForEpisode = { entriesFor(episodeId) },
        ) ?: return null
        // A content:// row cannot be stat'ed by the model; check through the resolver here.
        val filePath = entry.filePath?.takeIf { files.exists(it) } ?: return null
        val subtitle = entry.subtitlePath?.takeIf { files.exists(it) }
        return PlayableStream(
            masterUrl = DownloadFiles.playableUrl(filePath),
            referer = "",
            userAgent = "",
            audio = audio,
            container = StreamContainer.PROGRESSIVE,
            subtitles = listOfNotNull(
                subtitle?.let {
                    StreamSubtitle(
                        url = DownloadFiles.playableUrl(it),
                        label = entry.subtitleLabel?.takeIf { it.isNotBlank() } ?: "Subtitles",
                        language = "eng",
                        isDefault = true,
                        forced = audio == AudioTrack.DUB,
                    )
                },
            ),
        )
    }

    /**
     * `ACTION_VIEW` for another player. The content URI is granted read access; the extras are the
     * ones VLC and MX Player read for a title and a side-car subtitle.
     */
    fun externalPlayerIntent(entry: DownloadEntry): Intent? {
        val path = entry.filePath?.takeIf { files.exists(it) } ?: return null
        val video = storedUri(path)
        val subtitle = entry.subtitlePath?.takeIf { files.exists(it) }?.let(::storedUri)
        val title = "${entry.animeTitle} · E${entry.episodeNumber}"
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(video, mimeOf(entry))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra("title", title)
            if (subtitle != null) {
                clipData = ClipData.newRawUri(title, video).apply { addItem(ClipData.Item(subtitle)) }
                putExtra("subtitles_location", subtitle.toString())
                putExtra("subs", arrayOf(subtitle))
                putExtra("subs.enable", arrayOf(subtitle))
            }
        }
    }

    private fun storedUri(path: String): Uri =
        if (DownloadFiles.isContent(path)) Uri.parse(path) else uriFor(File(path))

    private fun mimeOf(entry: DownloadEntry): String =
        entry.mime.ifBlank { DownloadFiles.mimeFor(entry.filePath.orEmpty()) }

    private fun uriFor(file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.downloads", file)

    private suspend fun schedule(id: String, replace: Boolean = false) {
        // Wi-Fi only: the queued work waits for an unmetered network instead of burning mobile data.
        val network = if (preferences.wifiOnlyDownloads.first()) NetworkType.UNMETERED else NetworkType.CONNECTED
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(workDataOf(DownloadWorker.KEY_ID to id))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .addTag(DownloadWorker.TAG)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            workName(id),
            if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
            request,
        )
    }

    /** Private per-entry staging folder; resumable parts stay here until the file is published. */
    private fun stagingFor(entry: DownloadEntry): File =
        File(context.filesDir, "download-parts").resolve(entry.id.replace(Regex("""[^A-Za-z0-9._-]"""), "_"))

    private fun seriesFolder(entry: DownloadEntry): String =
        DownloadEngine.sanitize(entry.animeTitle).ifBlank { "Anime ${entry.animeId}" }

    private fun filePrefix(entry: DownloadEntry): String = DownloadEngine.sanitize(
        "E%02d %s".format(entry.episodeNumber, entry.episodeTitle).trim(),
    )

    private fun audioLabel(entry: DownloadEntry): String = when {
        entry.languageLabel.isNotBlank() -> DownloadEngine.sanitize(entry.languageLabel)
        entry.audio == AudioTrack.DUB.name -> "DUB"
        else -> "SUB"
    }

    private fun keyOf(audio: AudioTrack, code: String?): String {
        val iso = code?.lowercase()?.take(2)
        return when {
            audio == AudioTrack.SUB && (iso == null || iso == "ja") -> "SUB"
            audio == AudioTrack.DUB && (iso == null || iso == "en") -> "DUB"
            else -> "lang-${iso ?: audio.name.lowercase()}"
        }
    }

    private fun labelOf(key: String, label: String): String = when (key) {
        "SUB" -> "Japanese (SUB)"
        "DUB" -> "English (DUB)"
        else -> label
    }

    private fun describe(error: Throwable): String = when {
        error is DownloadException -> error.message.orEmpty()
        error is java.net.SocketTimeoutException || error.message?.contains("timeout", ignoreCase = true) == true ->
            "The server is very slow right now. Tap retry: the finished parts are kept."
        error is java.net.UnknownHostException || error is java.net.ConnectException ->
            "No connection to the server. Tap retry when you are online."
        else -> error.message ?: error.javaClass.simpleName
    }

    private fun workName(id: String) = "download-$id"

    private companion object {
        const val SPEED_WINDOW_MS = 2_000L
        const val PERSIST_INTERVAL_MS = 1_000L
    }
}

/** A source for one language: a server and its id for that language (`null`s = automatic order). */
data class LanguageSource(val server: com.animo.app.domain.model.StreamServer?, val languageId: String?)

data class DownloadLanguage(
    val key: String,
    val label: String,
    val audio: AudioTrack,
    val sources: List<LanguageSource>,
)

data class Probe(
    val source: LanguageSource,
    val qualities: List<QualityOption>,
    val subtitles: List<String>,
    val defaultSubtitle: String?,
)

data class DownloadRequest(
    val language: DownloadLanguage,
    val source: LanguageSource,
    val targetHeight: Int,
    /** `null` = automatic, empty = none. */
    val subtitleLabel: String?,
)

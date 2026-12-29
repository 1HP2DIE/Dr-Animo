package com.animo.app.youtube.download

import com.animo.app.AppLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

@Serializable
enum class YoutubeDownloadStatus { QUEUED, RUNNING, PAUSED, DONE, FAILED }

/** What a RUNNING row is busy with. */
@Serializable
enum class YoutubeDownloadStage { FETCHING, MERGING, SAVING }

/** One saved (or saving) video or song. No stream URL is kept: they expire. */
@Serializable
data class YoutubeDownloadEntry(
    val id: String,
    val videoId: String,
    val title: String,
    val channelName: String = "",
    val thumbnailUrl: String? = null,
    /** `null` = audio only (M4A). */
    val height: Int? = null,
    val status: YoutubeDownloadStatus = YoutubeDownloadStatus.QUEUED,
    val stage: YoutubeDownloadStage = YoutubeDownloadStage.FETCHING,
    val bytesDone: Long = 0L,
    /** 0 while unknown. */
    val bytesTotal: Long = 0L,
    val speedBps: Long = 0L,
    /** Which format each part file came from, so a resume never mixes two encodes. */
    val videoItag: Int = 0,
    val videoBytes: Long = 0L,
    val audioItag: Int = 0,
    val audioBytes: Long = 0L,
    /** `content://` URI or absolute path of the finished file. */
    val filePath: String? = null,
    val error: String? = null,
    val createdAtMs: Long = 0L,
    /** Set when a run claims the row; a superseded run can no longer write to it. */
    val runToken: Long = 0L,
) {
    val isAudio: Boolean get() = height == null
    val mime: String get() = if (isAudio) "audio/mp4" else "video/mp4"
    val progress: Float
        get() = when {
            status == YoutubeDownloadStatus.DONE -> 1f
            bytesTotal > 0L -> (bytesDone.toFloat() / bytesTotal).coerceIn(0f, 1f)
            else -> 0f
        }

    /**
     * Nothing is running after a process death, so an unfinished row goes back into the queue for
     * the worker to resume; a paused row stays paused until the viewer resumes it.
     */
    fun afterRestart(): YoutubeDownloadEntry = when (status) {
        YoutubeDownloadStatus.QUEUED, YoutubeDownloadStatus.RUNNING ->
            copy(status = YoutubeDownloadStatus.QUEUED, stage = YoutubeDownloadStage.FETCHING, speedBps = 0L)
        else -> this
    }
}

/** The YouTube download list, one JSON file in app storage, apart from the episode downloads. */
class YoutubeDownloadStore(private val file: File) {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val serializer = ListSerializer(YoutubeDownloadEntry.serializer())
    private val mutex = Mutex()
    private val loaded = CompletableDeferred<Unit>()

    private val _entries = MutableStateFlow<List<YoutubeDownloadEntry>>(emptyList())
    val entries: StateFlow<List<YoutubeDownloadEntry>> = _entries.asStateFlow()

    /**
     * Reads the list off the main thread once. Until it finishes the flow is empty and writes wait;
     * calling it again (or after it finished) is a no-op.
     */
    suspend fun load() {
        if (loaded.isCompleted) return
        val list = withContext(Dispatchers.IO) { read() }
        mutex.withLock {
            if (!loaded.isCompleted) {
                _entries.value = list
                loaded.complete(Unit)
            }
        }
    }

    /** Waits for the first [load] (or the implicit one inside a write). */
    suspend fun awaitLoaded() {
        loaded.await()
    }

    fun get(id: String): YoutubeDownloadEntry? = _entries.value.firstOrNull { it.id == id }

    suspend fun upsert(entry: YoutubeDownloadEntry) {
        mutate { list ->
            if (list.any { it.id == entry.id }) list.map { if (it.id == entry.id) entry else it } else list + entry
        }
    }

    /** Applies [change] when the row exists and passes [condition]; true when it did. */
    suspend fun update(
        id: String,
        condition: (YoutubeDownloadEntry) -> Boolean = { true },
        change: (YoutubeDownloadEntry) -> YoutubeDownloadEntry,
    ): Boolean {
        var applied = false
        mutate { list ->
            list.map {
                if (it.id == id && condition(it)) {
                    applied = true
                    change(it)
                } else {
                    it
                }
            }
        }
        return applied
    }

    /** Takes the oldest waiting row and marks it RUNNING in one step. */
    suspend fun claimNext(token: Long): YoutubeDownloadEntry? {
        var claimed: YoutubeDownloadEntry? = null
        mutate { list ->
            val next = list.filter { it.status == YoutubeDownloadStatus.QUEUED }.minByOrNull { it.createdAtMs }
                ?: return@mutate list
            val running = next.copy(
                status = YoutubeDownloadStatus.RUNNING,
                stage = YoutubeDownloadStage.FETCHING,
                speedBps = 0L,
                error = null,
                runToken = token,
            )
            claimed = running
            list.map { if (it.id == next.id) running else it }
        }
        return claimed
    }

    suspend fun remove(id: String) {
        mutate { list -> list.filterNot { it.id == id } }
    }

    private suspend fun mutate(change: (List<YoutubeDownloadEntry>) -> List<YoutubeDownloadEntry>) {
        if (!loaded.isCompleted) load()
        mutex.withLock {
            val current = _entries.value
            val next = change(current)
            if (next == current) return
            _entries.value = next
            runCatching {
                val tmp = File(file.parentFile, file.name + ".tmp")
                tmp.writeText(json.encodeToString(serializer, next))
                if (!tmp.renameTo(file)) {
                    // Some volumes refuse to replace an existing file. Move the old one aside first
                    // and put it back if the new one will not take: a failed replace must not lose
                    // the list.
                    val backup = File(file.parentFile, file.name + ".bak")
                    if (!file.exists() || file.renameTo(backup)) {
                        if (tmp.renameTo(file)) {
                            backup.delete()
                        } else {
                            backup.renameTo(file)
                            throw IOException("could not replace the YouTube download list")
                        }
                    } else {
                        throw IOException("could not replace the YouTube download list")
                    }
                }
            }.onFailure { AppLog.w("youtube download list write failed", it) }
        }
    }

    /** Reads the newest readable copy: the list, a write that stopped at the last step, or the backup. */
    private fun read(): List<YoutubeDownloadEntry> {
        val candidates = listOf(
            file,
            File(file.parentFile, file.name + ".tmp"),
            File(file.parentFile, file.name + ".bak"),
        )
        for (candidate in candidates) {
            if (!candidate.exists()) continue
            runCatching {
                json.decodeFromString(serializer, candidate.readText()).map { it.afterRestart() }
            }.onSuccess { return it }
                .onFailure { AppLog.w("youtube download list unreadable", it) }
        }
        return emptyList()
    }
}

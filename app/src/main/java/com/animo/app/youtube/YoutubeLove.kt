package com.animo.app.youtube

import com.animo.app.AppLog
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.decodeFromJsonElement

/** A video or song the viewer loved. [music] items play in audio-only mode. */
@Serializable
data class YoutubeLovedItem(
    val video: YoutubeVideo,
    val music: Boolean = false,
    val lovedAt: Long = 0L,
)

/** The chips on the Love tab. */
enum class YoutubeLoveFilter { ALL, VIDEOS, MUSIC }

/**
 * The outcome of reading a stored love list. [unreadable] is true when the stored text is not a
 * JSON array at all: nothing could be salvaged, and the caller must keep the original blob aside
 * before its next write overwrites the key.
 */
data class YoutubeLoveRead(
    val items: List<YoutubeLovedItem>,
    val unreadable: Boolean = false,
)

/**
 * Pure rules of the love list, newest first. Order is insertion order: a new love is prepended
 * and an existing one keeps its place, so a wall clock that steps backwards cannot shuffle the
 * list. The list is capped at [LoveLimit], dropping the oldest entries.
 */
object YoutubeLoveList {

    /** Most loved entries kept; older ones fall off the end like watch history does. */
    const val LoveLimit = 200

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Removes [video] when it is already loved, otherwise adds it at the front. The stored copy
     * of an already-loved entry is left alone here; [refresh] updates it while it plays.
     */
    fun toggle(
        items: List<YoutubeLovedItem>,
        video: YoutubeVideo,
        music: Boolean,
        now: Long,
    ): List<YoutubeLovedItem> {
        if (video.id.isBlank()) return items
        val rest = items.filterNot { it.video.id == video.id }
        if (rest.size != items.size) return rest
        return (listOf(YoutubeLovedItem(video, music, now)) + rest).take(LoveLimit)
    }

    /**
     * Refreshes an already-loved [video]: merges fresher metadata into the stored copy, puts it in
     * the [music] bucket, and keeps its place in the list. A video that is not loved is untouched
     * (never added), and a blank metadata field never erases a stored one.
     */
    fun refresh(
        items: List<YoutubeLovedItem>,
        video: YoutubeVideo,
        music: Boolean,
    ): List<YoutubeLovedItem> {
        if (video.id.isBlank()) return items
        if (items.none { it.video.id == video.id }) return items
        return items.map { item ->
            if (item.video.id == video.id) {
                item.copy(video = mergeVideo(item.video, video), music = music)
            } else {
                item
            }
        }
    }

    fun filter(items: List<YoutubeLovedItem>, filter: YoutubeLoveFilter): List<YoutubeLovedItem> =
        when (filter) {
            YoutubeLoveFilter.ALL -> items
            YoutubeLoveFilter.VIDEOS -> items.filterNot { it.music }
            YoutubeLoveFilter.MUSIC -> items.filter { it.music }
        }

    fun encode(items: List<YoutubeLovedItem>): String = json.encodeToString(items)

    fun decode(raw: String?): List<YoutubeLovedItem> = read(raw).items

    /**
     * Reads [raw] element by element, so one damaged or changed entry only costs that entry
     * instead of the whole list. Unknown keys are ignored on every element.
     */
    fun read(raw: String?): YoutubeLoveRead {
        if (raw.isNullOrBlank()) return YoutubeLoveRead(emptyList())
        val array = runCatching { json.parseToJsonElement(raw) as? JsonArray }.getOrNull()
        if (array == null) {
            AppLog.w("loved list is not a JSON array, keeping it aside")
            return YoutubeLoveRead(emptyList(), unreadable = true)
        }
        val items = ArrayList<YoutubeLovedItem>(array.size)
        var dropped = 0
        array.forEach { element ->
            val item = runCatching {
                json.decodeFromJsonElement<YoutubeLovedItem>(element)
            }.getOrNull()
            if (item != null && item.video.id.isNotBlank()) {
                items.add(item)
            } else {
                dropped++
            }
        }
        if (dropped > 0) AppLog.w("dropped $dropped unreadable loved entries")
        return YoutubeLoveRead(items.take(LoveLimit))
    }

    /** Fresh non-blank fields win, unknown ones keep what was stored. */
    private fun mergeVideo(old: YoutubeVideo, fresh: YoutubeVideo): YoutubeVideo = fresh.copy(
        title = fresh.title.ifBlank { old.title },
        channelId = fresh.channelId ?: old.channelId,
        channelName = fresh.channelName?.takeIf { it.isNotBlank() } ?: old.channelName,
        thumbnailUrl = fresh.thumbnailUrl?.takeIf { it.isNotBlank() } ?: old.thumbnailUrl,
        durationSeconds = fresh.durationSeconds ?: old.durationSeconds,
        durationText = fresh.durationText?.takeIf { it.isNotBlank() } ?: old.durationText,
        viewsText = fresh.viewsText?.takeIf { it.isNotBlank() } ?: old.viewsText,
        publishedText = fresh.publishedText?.takeIf { it.isNotBlank() } ?: old.publishedText,
    )
}

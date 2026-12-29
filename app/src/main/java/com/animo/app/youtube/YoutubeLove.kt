package com.animo.app.youtube

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** A video or song the viewer loved. [music] items play in audio-only mode. */
@Serializable
data class YoutubeLovedItem(
    val video: YoutubeVideo,
    val music: Boolean = false,
    val lovedAt: Long = 0L,
)

/** The chips on the Love tab. */
enum class YoutubeLoveFilter { ALL, VIDEOS, MUSIC }

/** Pure rules of the love list, newest first. */
object YoutubeLoveList {

    private val json = Json { ignoreUnknownKeys = true }

    /** Removes [video] when it is already loved, otherwise adds it. */
    fun toggle(
        items: List<YoutubeLovedItem>,
        video: YoutubeVideo,
        music: Boolean,
        now: Long,
    ): List<YoutubeLovedItem> {
        if (video.id.isBlank()) return items
        val rest = items.filterNot { it.video.id == video.id }
        if (rest.size != items.size) return rest
        return (listOf(YoutubeLovedItem(video, music, now)) + items).sortedByDescending { it.lovedAt }
    }

    fun filter(items: List<YoutubeLovedItem>, filter: YoutubeLoveFilter): List<YoutubeLovedItem> =
        when (filter) {
            YoutubeLoveFilter.ALL -> items
            YoutubeLoveFilter.VIDEOS -> items.filterNot { it.music }
            YoutubeLoveFilter.MUSIC -> items.filter { it.music }
        }

    fun encode(items: List<YoutubeLovedItem>): String = json.encodeToString(items)

    fun decode(raw: String?): List<YoutubeLovedItem> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<YoutubeLovedItem>>(raw) }
            .getOrDefault(emptyList())
    }
}

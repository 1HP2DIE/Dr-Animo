package com.animo.app.youtube

import com.animo.app.AppLog
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.decodeFromJsonElement

/**
 * Pure rules of the Watch later list, newest first. Order is insertion order: a new save is
 * prepended and saving an already-saved video removes it, so a wall clock that steps backwards
 * cannot shuffle the list. The list is capped at [WatchLaterLimit], dropping the oldest entries.
 */
object YoutubeWatchLater {

    /** Most saved videos kept; older ones fall off the end like the love list does. */
    const val WatchLaterLimit = 200

    private val json = Json { ignoreUnknownKeys = true }

    /** Removes [video] when it is already saved, otherwise adds it at the front. */
    fun toggle(items: List<YoutubeVideo>, video: YoutubeVideo): List<YoutubeVideo> {
        if (video.id.isBlank()) return items
        val rest = items.filterNot { it.id == video.id }
        if (rest.size != items.size) return rest
        return (listOf(video) + rest).take(WatchLaterLimit)
    }

    /**
     * Drops every video whose id is in [ids], keeping the order of the rest. A blank [ids] set
     * returns the list untouched.
     */
    fun remove(items: List<YoutubeVideo>, ids: Set<String>): List<YoutubeVideo> {
        if (ids.isEmpty()) return items
        return items.filterNot { it.id in ids }
    }

    fun encode(items: List<YoutubeVideo>): String = json.encodeToString(items)

    /**
     * Reads [raw] element by element, so one damaged or changed entry only costs that entry
     * instead of the whole list. Duplicate ids keep their first (newest) copy and the list is
     * capped at [WatchLaterLimit].
     */
    fun decode(raw: String?): List<YoutubeVideo> {
        if (raw.isNullOrBlank()) return emptyList()
        val array = runCatching { json.parseToJsonElement(raw) as? JsonArray }.getOrNull()
        if (array == null) {
            AppLog.w("watch later list is not a JSON array")
            return emptyList()
        }
        val seen = HashSet<String>()
        val items = ArrayList<YoutubeVideo>(minOf(array.size, WatchLaterLimit))
        var dropped = 0
        array.forEach { element ->
            val video = runCatching {
                json.decodeFromJsonElement<YoutubeVideo>(element)
            }.getOrNull()
            if (video == null || video.id.isBlank() || !seen.add(video.id)) {
                dropped++
            } else if (items.size < WatchLaterLimit) {
                items.add(video)
            }
        }
        if (dropped > 0) AppLog.w("dropped $dropped unreadable watch later entries")
        return items
    }
}

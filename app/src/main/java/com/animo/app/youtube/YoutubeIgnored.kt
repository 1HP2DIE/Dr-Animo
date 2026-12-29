package com.animo.app.youtube

import com.animo.app.AppLog
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.decodeFromJsonElement

/**
 * Pure rules of the "Not interested" list: video ids hidden from feeds and suggestions, newest
 * first and capped at [IgnoredLimit]. Stored as a JSON array of ids.
 */
object YoutubeIgnored {

    /** Most ignored ids kept; older ones fall off the end like the other saved lists. */
    const val IgnoredLimit = 500

    private val json = Json

    /** Puts [id] at the front, dropping an older copy of the same id. */
    fun add(items: List<String>, id: String): List<String> {
        val clean = id.trim()
        if (clean.isEmpty()) return items
        val rest = items.filterNot { it == clean }
        return (listOf(clean) + rest).take(IgnoredLimit)
    }

    fun encode(items: List<String>): String = json.encodeToString(items)

    /**
     * Reads [raw] element by element, so one damaged entry only costs that entry. Blank ids and
     * duplicates are dropped, keeping the first (newest) copy, and the list is capped.
     */
    fun decode(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        val array = runCatching { json.parseToJsonElement(raw) as? JsonArray }.getOrNull()
        if (array == null) {
            AppLog.w("ignored list is not a JSON array")
            return emptyList()
        }
        val seen = LinkedHashSet<String>()
        var dropped = 0
        array.forEach { element ->
            val id = runCatching { json.decodeFromJsonElement<String>(element) }
                .getOrNull()
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            if (id == null) dropped++ else seen.add(id)
        }
        if (dropped > 0) AppLog.w("dropped $dropped unreadable ignored entries")
        return seen.take(IgnoredLimit)
    }

    /** Drops ignored ids from a video list, keeping the order of the rest. */
    fun filter(videos: List<YoutubeVideo>, ignored: Set<String>): List<YoutubeVideo> =
        if (ignored.isEmpty()) videos else videos.filterNot { it.id in ignored }
}

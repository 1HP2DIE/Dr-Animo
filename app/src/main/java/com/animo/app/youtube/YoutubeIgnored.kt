package com.animo.app.youtube

import com.animo.app.AppLog
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.decodeFromJsonElement

/**
 * Pure rules of the "Not interested" list: video ids and channel ids hidden from feeds and
 * suggestions, newest first and capped at [IgnoredLimit]. Stored as a JSON array of ids.
 */
object YoutubeIgnored {

    /** Most ignored ids kept; older ones fall off the end like the other saved lists. */
    const val IgnoredLimit = 500

    /** Most ignored channel ids kept. */
    const val IgnoredChannelLimit = 500

    private val json = Json

    /** Puts [id] at the front, dropping an older copy of the same id. */
    fun add(items: List<String>, id: String): List<String> {
        val clean = id.trim()
        if (clean.isEmpty()) return items
        val rest = items.filterNot { it == clean }
        return (listOf(clean) + rest).take(IgnoredLimit)
    }

    /**
     * Puts [channelId] at the front of the ignored channel set, dropping an older copy, and caps
     * the result at [IgnoredChannelLimit]. The newest id is kept even when the set is full.
     */
    fun addChannel(ids: Set<String>, channelId: String): Set<String> {
        val clean = channelId.trim()
        if (clean.isEmpty()) return ids
        val next = LinkedHashSet<String>(minOf(ids.size + 1, IgnoredChannelLimit))
        next.add(clean)
        for (id in ids) {
            if (next.size >= IgnoredChannelLimit) break
            if (id != clean) next.add(id)
        }
        return next
    }

    /** Drops [videoId] from an ignored id set. A blank id leaves the set alone. */
    fun removeVideo(ids: Set<String>, videoId: String): Set<String> {
        val clean = videoId.trim()
        if (clean.isEmpty()) return ids
        return ids - clean
    }

    /** Drops [channelId] from an ignored channel set. A blank id leaves the set alone. */
    fun removeChannel(ids: Set<String>, channelId: String): Set<String> {
        val clean = channelId.trim()
        if (clean.isEmpty()) return ids
        return ids - clean
    }

    fun encode(items: List<String>): String = json.encodeToString(items)

    fun encode(items: Set<String>): String = json.encodeToString(items.toList())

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

    /** Same tolerant read as [decode], as a set (keeps the stored order). */
    fun decodeSet(raw: String?): Set<String> = LinkedHashSet(decode(raw))

    /** Drops ignored ids from a video list, keeping the order of the rest. */
    fun filter(videos: List<YoutubeVideo>, ignored: Set<String>): List<YoutubeVideo> =
        if (ignored.isEmpty()) videos else videos.filterNot { it.id in ignored }

    /**
     * Drops videos whose id is ignored and videos belonging to an ignored channel, keeping the
     * order of the rest. A video without a channel id is only matched by its own id.
     */
    fun filter(
        videos: List<YoutubeVideo>,
        ignoredVideoIds: Set<String>,
        ignoredChannelIds: Set<String>,
    ): List<YoutubeVideo> {
        if (ignoredVideoIds.isEmpty() && ignoredChannelIds.isEmpty()) return videos
        return videos.filterNot { video ->
            video.id in ignoredVideoIds ||
                video.channelId?.trim()?.let { it.isNotEmpty() && it in ignoredChannelIds } == true
        }
    }
}

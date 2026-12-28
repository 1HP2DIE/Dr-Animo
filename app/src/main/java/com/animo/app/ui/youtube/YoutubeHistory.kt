package com.animo.app.ui.youtube

import com.animo.app.youtube.YoutubeWatchProgress
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** Filter chips on the History page. */
enum class YoutubeHistoryFilter { ALL, WATCHING, WATCHED }

/** Day heading a history row falls under. */
sealed interface YoutubeHistoryDay {
    data object Today : YoutubeHistoryDay
    data object Yesterday : YoutubeHistoryDay
    data class Earlier(val date: LocalDate) : YoutubeHistoryDay
}

/** One heading plus the rows watched that day, newest first. */
data class YoutubeHistorySection(
    val day: YoutubeHistoryDay,
    val items: List<YoutubeWatchProgress>,
)

/**
 * Pure rules behind the YouTube hub's History page and its search box: day grouping, filtering,
 * relative ages and local search completions. No Android types, so the JVM tests pin them.
 */
object YoutubeHistoryRules {

    /**
     * Newest first, bucketed under Today / Yesterday / the date. Sections come out in the order
     * their first row appears, so Today leads and older dates follow newest-first.
     */
    fun sections(
        items: List<YoutubeWatchProgress>,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<YoutubeHistorySection> {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return items.sortedByDescending { it.updatedAt }
            .groupBy { item ->
                val day = Instant.ofEpochMilli(item.updatedAt).atZone(zone).toLocalDate()
                when (day) {
                    today -> YoutubeHistoryDay.Today
                    today.minusDays(1) -> YoutubeHistoryDay.Yesterday
                    else -> YoutubeHistoryDay.Earlier(day)
                }
            }
            .map { (day, rows) -> YoutubeHistorySection(day, rows) }
    }

    /** Rows whose title or channel contains [query] and that pass the chip [filter]. */
    fun filter(
        items: List<YoutubeWatchProgress>,
        query: String,
        filter: YoutubeHistoryFilter,
    ): List<YoutubeWatchProgress> {
        val needle = query.trim()
        return items.filter { item ->
            val passes = when (filter) {
                YoutubeHistoryFilter.ALL -> true
                YoutubeHistoryFilter.WATCHING -> item.resumable
                YoutubeHistoryFilter.WATCHED -> item.finished
            }
            passes && (
                needle.isEmpty() ||
                    item.video.title.contains(needle, ignoreCase = true) ||
                    item.video.channelName?.contains(needle, ignoreCase = true) == true
                )
        }
    }

    /** "just now", "5m ago", "3h ago", "6d ago", "2w ago", "4mo ago", "2y ago". */
    fun ageText(updatedAtMs: Long, nowMs: Long): String {
        val diff = (nowMs - updatedAtMs).coerceAtLeast(0L)
        val minutes = diff / 60_000L
        val hours = minutes / 60L
        val days = hours / 24L
        return when {
            minutes < 1L -> "just now"
            minutes < 60L -> "${minutes}m ago"
            hours < 24L -> "${hours}h ago"
            days < 7L -> "${days}d ago"
            days < 30L -> "${days / 7L}w ago"
            days < 365L -> "${days / 30L}mo ago"
            else -> "${days / 365L}y ago"
        }
    }

    /**
     * True for an upload flagged as fresh in its metadata ("2h ago", "45 minutes ago",
     * "just now") — the same "New" badge the YouTube app puts on fresh cards.
     */
    fun isNew(publishedText: String?): Boolean {
        val text = publishedText?.trim()?.lowercase(Locale.ROOT) ?: return false
        if (text.isEmpty()) return false
        if (text == "now" || text == "just now" || text == "today") return true
        return NEW_AGE.containsMatchIn(text)
    }

    /** Shareable watch URL for a video id. */
    fun shareUrl(videoId: String): String =
        "https://www.youtube.com/watch?v=${videoId.trim()}"

    /**
     * Local completions for the search box while typing: past searches first (prefix, then
     * contains), then feed / history titles (word-prefix, then contains). Best matches first,
     * duplicates (same text ignoring case) dropped, capped at [limit].
     */
    fun suggestions(
        query: String,
        recent: List<String>,
        titles: List<String>,
        limit: Int = 8,
    ): List<String> {
        val needle = query.trim()
        if (needle.isEmpty()) return emptyList()
        val out = LinkedHashMap<String, String>()
        fun offer(text: String) {
            val clean = text.trim()
            if (clean.isEmpty() || out.size >= limit) return
            out.putIfAbsent(clean.lowercase(Locale.ROOT), clean)
        }
        recent.filter { it.contains(needle, ignoreCase = true) && wordStartIndex(it, needle) == 0 }
            .forEach(::offer)
        recent.filter { it.contains(needle, ignoreCase = true) }.forEach(::offer)
        titles.filter { wordStartIndex(it, needle) >= 0 }.forEach(::offer)
        titles.filter { it.contains(needle, ignoreCase = true) }.forEach(::offer)
        return out.values.toList()
    }

    /** Where the query sits inside [suggestion] so the completion can be bolded, or null. */
    fun matchRange(query: String, suggestion: String): IntRange? {
        val needle = query.trim()
        if (needle.isEmpty()) return null
        val index = wordStartIndex(suggestion, needle).takeIf { it >= 0 }
            ?: suggestion.indexOf(needle, ignoreCase = true).takeIf { it >= 0 }
            ?: return null
        return index until (index + needle.length)
    }

    /** Index of the first occurrence starting on a word boundary, or -1. */
    private fun wordStartIndex(text: String, needle: String): Int {
        var from = 0
        while (from <= text.length - needle.length) {
            val index = text.indexOf(needle, from, ignoreCase = true)
            if (index < 0) return -1
            if (index == 0 || !text[index - 1].isLetterOrDigit()) return index
            from = index + 1
        }
        return -1
    }

    private val NEW_AGE = Regex(
        """^(\d+)\s*(s|sec|secs|second|seconds|m|min|mins|minute|minutes|h|hr|hrs|hour|hours)(\s+ago)?$""",
    )
}

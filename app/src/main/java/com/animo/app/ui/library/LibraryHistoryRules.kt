package com.animo.app.ui.library

import com.animo.app.domain.model.Anime
import com.animo.app.domain.repo.HistoryEntry
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Sort chips on the Library lists. */
enum class LibrarySort { Recent, Az, Progress }

/** Day heading a history row falls under — the same Today / Yesterday / date buckets the hub uses. */
sealed interface LibraryDay {
    data object Today : LibraryDay
    data object Yesterday : LibraryDay
    data class Earlier(val date: LocalDate) : LibraryDay
}

/** One heading plus the rows touched that day, newest first. */
data class LibraryHistorySection(
    val day: LibraryDay,
    val entries: List<HistoryEntry>,
)

/**
 * Pure rules behind the Library lists: day grouping and sorting. No Android types, so the JVM
 * tests pin them.
 */
object LibraryHistoryRules {

    /**
     * Buckets [entries] under Today / Yesterday / the date, newest first inside and across the
     * sections, so Today leads and older dates follow newest-first.
     */
    fun sections(
        entries: List<HistoryEntry>,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<LibraryHistorySection> {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return entries.sortedByDescending { it.updatedAtMs }.groupBy { entry ->
            val day = Instant.ofEpochMilli(entry.updatedAtMs).atZone(zone).toLocalDate()
            when (day) {
                today -> LibraryDay.Today
                today.minusDays(1) -> LibraryDay.Yesterday
                else -> LibraryDay.Earlier(day)
            }
        }.map { (day, rows) -> LibraryHistorySection(day, rows) }
    }

    /** History rows in the chosen order. [LibrarySort.Recent] keeps the query's newest-first. */
    fun sortHistory(entries: List<HistoryEntry>, sort: LibrarySort): List<HistoryEntry> = when (sort) {
        LibrarySort.Recent -> entries
        LibrarySort.Az -> entries.sortedWith { a, b ->
            val byTitle = String.CASE_INSENSITIVE_ORDER.compare(a.animeTitle, b.animeTitle)
            if (byTitle != 0) byTitle else a.episodeNumber.compareTo(b.episodeNumber)
        }
        // Furthest through first; rows without a usable length go last instead of leading at 0.
        LibrarySort.Progress -> entries.sortedByDescending { it.fraction ?: -1f }
    }

    /** Series rows in the chosen order; [latest] supplies the resume point Progress sorts by. */
    fun sortSeries(
        rows: List<Anime>,
        latest: Map<Int, HistoryEntry>,
        sort: LibrarySort,
    ): List<Anime> = when (sort) {
        LibrarySort.Recent -> rows
        LibrarySort.Az -> rows.sortedWith { a, b -> String.CASE_INSENSITIVE_ORDER.compare(a.title, b.title) }
        LibrarySort.Progress -> rows.sortedByDescending { latest[it.id]?.fraction ?: -1f }
    }
}

package com.animo.app.ui.library

import com.animo.app.domain.model.Anime
import com.animo.app.domain.repo.HistoryEntry
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Rules behind the Library lists: day bucketing of history rows and the Recent / A–Z / Progress
 * sorting. Pure JVM, so no device is needed to pin them.
 */
class LibraryHistoryRulesTest {

    private val zone = ZoneOffset.UTC
    private val now = 1_766_000_000_000L // 2025-12-17T19:33:20Z

    private fun entry(
        episodeId: Long,
        title: String = "Series $episodeId",
        episodeNumber: Int = 1,
        positionMs: Long = 60_000L,
        durationMs: Long = 600_000L,
        updatedAtMs: Long = now - 60_000L,
    ) = HistoryEntry(
        episodeId = episodeId,
        animeId = episodeId.toInt(),
        animeTitle = title,
        episodeNumber = episodeNumber,
        positionMs = positionMs,
        durationMs = durationMs,
        updatedAtMs = updatedAtMs,
    )

    private fun anime(id: Int, title: String) = Anime(id = id, title = title)

    @Test
    fun `history groups into today yesterday and older dates keeping newest first`() {
        val today = entry(1, updatedAtMs = now - 60_000L)
        val yesterday = entry(2, updatedAtMs = now - 24 * 3_600_000L)
        val older = entry(3, updatedAtMs = now - 5 * 24 * 3_600_000L)

        val sections = LibraryHistoryRules.sections(listOf(older, today, yesterday), now, zone)

        assertEquals(3, sections.size)
        assertEquals(LibraryDay.Today, sections[0].day)
        assertEquals(listOf(1L), sections[0].entries.map { it.episodeId })
        assertEquals(LibraryDay.Yesterday, sections[1].day)
        assertEquals(listOf(2L), sections[1].entries.map { it.episodeId })
        val day = sections[2].day
        assertTrue(day is LibraryDay.Earlier)
        assertEquals(LocalDate.of(2025, 12, 12), (day as LibraryDay.Earlier).date)
    }

    @Test
    fun `sort by A to Z ignores case and orders episodes of one series by number`() {
        val rows = listOf(
            entry(1, title = "zeta", episodeNumber = 1),
            entry(2, title = "Alpha", episodeNumber = 3),
            entry(3, title = "alpha", episodeNumber = 1),
            entry(4, title = "Beta", episodeNumber = 1),
        )

        val sorted = LibraryHistoryRules.sortHistory(rows, LibrarySort.Az)

        assertEquals(listOf("alpha", "Alpha", "Beta", "zeta"), sorted.map { it.animeTitle })
        assertEquals(listOf(1, 3), sorted.take(2).map { it.episodeNumber })
    }

    @Test
    fun `sort by progress puts the furthest through first and unknown lengths last`() {
        val rows = listOf(
            entry(1, positionMs = 100_000L, durationMs = 600_000L), // 1/6
            entry(2, positionMs = 0L, durationMs = 0L), // unknown
            entry(3, positionMs = 500_000L, durationMs = 600_000L), // 5/6
        )

        val sorted = LibraryHistoryRules.sortHistory(rows, LibrarySort.Progress)

        assertEquals(listOf(3L, 1L, 2L), sorted.map { it.episodeId })
    }

    @Test
    fun `sort series by progress reads the latest history row, unknown goes last`() {
        val rows = listOf(anime(1, "One Piece"), anime(2, "Bleach"), anime(3, "Naruto"))
        val latest = mapOf(
            1 to entry(10, positionMs = 300_000L, durationMs = 600_000L), // 1/2
            3 to entry(30, positionMs = 550_000L, durationMs = 600_000L), // 11/12
        )

        val progress = LibraryHistoryRules.sortSeries(rows, latest, LibrarySort.Progress)
        assertEquals(listOf(3, 1, 2), progress.map { it.id })

        val az = LibraryHistoryRules.sortSeries(rows, latest, LibrarySort.Az)
        assertEquals(listOf(2, 3, 1), az.map { it.id })

        val recent = LibraryHistoryRules.sortSeries(rows, latest, LibrarySort.Recent)
        assertEquals(listOf(1, 2, 3), recent.map { it.id })
    }
}

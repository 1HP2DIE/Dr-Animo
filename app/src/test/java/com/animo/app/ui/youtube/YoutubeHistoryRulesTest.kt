package com.animo.app.ui.youtube

import com.animo.app.youtube.YoutubeVideo
import com.animo.app.youtube.YoutubeWatchProgress
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Rules behind the History page and the search box suggestions. Kept on the JVM so grouping by
 * day, the age line and the completion ranking are pinned without a device.
 */
class YoutubeHistoryRulesTest {

    private val zone = ZoneOffset.UTC
    private val now = 1_766_000_000_000L // 2025-12-17T19:33:20Z

    private fun entry(
        id: String,
        title: String = "Video $id",
        channel: String? = "Channel $id",
        positionMs: Long = 60_000L,
        durationMs: Long = 600_000L,
        updatedAtMs: Long = now - 60_000L,
    ): YoutubeWatchProgress = YoutubeWatchProgress(
        video = YoutubeVideo(id = id, title = title, channelName = channel),
        positionMs = positionMs,
        durationMs = durationMs,
        updatedAt = updatedAtMs,
    )

    @Test
    fun `history groups into today yesterday and older dates newest first`() {
        val today = entry("today", updatedAtMs = now - 60_000L)
        val yesterday = entry("yesterday", updatedAtMs = now - 24 * 3_600_000L)
        val older = entry("older", updatedAtMs = now - 5 * 24 * 3_600_000L)

        val sections = YoutubeHistoryRules.sections(listOf(older, today, yesterday), now, zone)

        assertEquals(3, sections.size)
        assertEquals(YoutubeHistoryDay.Today, sections[0].day)
        assertEquals(listOf("today"), sections[0].items.map { it.video.id })
        assertEquals(YoutubeHistoryDay.Yesterday, sections[1].day)
        assertEquals(listOf("yesterday"), sections[1].items.map { it.video.id })
        val day = sections[2].day
        assertTrue(day is YoutubeHistoryDay.Earlier)
        assertEquals(
            LocalDate.of(2025, 12, 12),
            (day as YoutubeHistoryDay.Earlier).date,
        )
    }

    @Test
    fun `same older date lands in one section while keeping newest first inside it`() {
        val first = entry("a", updatedAtMs = now - 5 * 24 * 3_600_000L)
        val second = entry("b", updatedAtMs = now - 5 * 24 * 3_600_000L - 3_600_000L)

        val sections = YoutubeHistoryRules.sections(listOf(second, first), now, zone)

        assertEquals(1, sections.size)
        assertEquals(listOf("a", "b"), sections[0].items.map { it.video.id })
    }

    @Test
    fun `filter matches title and channel and respects the chip`() {
        val watching = entry("w", title = "Lofi beats", positionMs = 60_000L, durationMs = 600_000L)
        val watched = entry("f", title = "Other", channel = "Lofi Girl", positionMs = 600_000L, durationMs = 600_000L)

        val all = YoutubeHistoryRules.filter(listOf(watching, watched), "", YoutubeHistoryFilter.ALL)
        assertEquals(2, all.size)

        val matches = YoutubeHistoryRules.filter(listOf(watching, watched), "lofi", YoutubeHistoryFilter.ALL)
        assertEquals(listOf("w", "f"), matches.map { it.video.id })

        assertEquals(
            listOf("w"),
            YoutubeHistoryRules.filter(listOf(watching, watched), "lofi", YoutubeHistoryFilter.WATCHING)
                .map { it.video.id },
        )
        assertEquals(
            listOf("f"),
            YoutubeHistoryRules.filter(listOf(watching, watched), "lofi", YoutubeHistoryFilter.WATCHED)
                .map { it.video.id },
        )
    }

    @Test
    fun `age text walks from just now to years`() {
        assertEquals("just now", YoutubeHistoryRules.ageText(now - 10_000L, now))
        assertEquals("5m ago", YoutubeHistoryRules.ageText(now - 5 * 60_000L, now))
        assertEquals("3h ago", YoutubeHistoryRules.ageText(now - 3 * 3_600_000L, now))
        assertEquals("6d ago", YoutubeHistoryRules.ageText(now - 6 * 86_400_000L, now))
        assertEquals("2w ago", YoutubeHistoryRules.ageText(now - 15 * 86_400_000L, now))
        assertEquals("4mo ago", YoutubeHistoryRules.ageText(now - 130 * 86_400_000L, now))
        assertEquals("2y ago", YoutubeHistoryRules.ageText(now - 800L * 86_400_000L, now))
    }

    @Test
    fun `new badge only for uploads within a day`() {
        assertTrue(YoutubeHistoryRules.isNew("2h ago"))
        assertTrue(YoutubeHistoryRules.isNew("45 minutes ago"))
        assertTrue(YoutubeHistoryRules.isNew("just now"))
        assertFalse(YoutubeHistoryRules.isNew("2d ago"))
        assertFalse(YoutubeHistoryRules.isNew("2w ago"))
        assertFalse(YoutubeHistoryRules.isNew("2mo ago"))
        assertFalse(YoutubeHistoryRules.isNew(null))
        assertFalse(YoutubeHistoryRules.isNew(""))
    }

    @Test
    fun `suggestions rank recent prefix matches before titles and drop duplicates`() {
        val result = YoutubeHistoryRules.suggestions(
            query = "lofi",
            recent = listOf("lofi hip hop", "chill lofi", "lofi hip hop"),
            titles = listOf("Lofi Girl - beats", "Chill lofi mix", "Jazz"),
        )

        assertEquals("lofi hip hop", result.first())
        assertEquals(result.distinctBy { it.lowercase() }, result)
        assertTrue(result.contains("chill lofi"))
        assertTrue(result.contains("Lofi Girl - beats"))
        assertFalse(result.contains("Jazz"))
        assertEquals(4, result.size)
    }

    @Test
    fun `blank query has no suggestions and the limit is honoured`() {
        assertTrue(YoutubeHistoryRules.suggestions("  ", listOf("a"), listOf("b")).isEmpty())

        val many = YoutubeHistoryRules.suggestions(
            query = "an",
            recent = emptyList(),
            titles = (1..20).map { "Anime title $it" },
        )
        assertEquals(8, many.size)
    }

    @Test
    fun `match range points at the query inside the suggestion`() {
        assertEquals(0 until 4, YoutubeHistoryRules.matchRange("lofi", "Lofi beats"))
        assertEquals(6 until 10, YoutubeHistoryRules.matchRange("lofi", "Chill lofi mix"))
        assertNull(YoutubeHistoryRules.matchRange("x", "Lofi beats"))
        assertNull(YoutubeHistoryRules.matchRange(" ", "Lofi beats"))
    }
}

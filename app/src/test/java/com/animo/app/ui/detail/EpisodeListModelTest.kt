package com.animo.app.ui.detail

import com.animo.app.ui.flow.testEpisode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EpisodeListModelTest {

    private fun episodes(numbers: IntRange) =
        numbers.map { testEpisode(id = it.toLong(), animeId = 1, number = it) }

    @Test
    fun `ranges chunk by position and are labelled with real numbers`() {
        assertEquals(
            listOf(EpisodeRange(0, 50, 101, 150), EpisodeRange(50, 100, 151, 200), EpisodeRange(100, 120, 201, 220)),
            episodeRanges(episodes(101..220)),
        )
        assertEquals(listOf(EpisodeRange(0, 50, 1, 50)), episodeRanges(episodes(1..50)))
        assertEquals(emptyList<EpisodeRange>(), episodeRanges(emptyList()))
    }

    @Test
    fun `jump finds the range and displayed row in both sort orders`() {
        val list = episodes(101..220)
        assertEquals(EpisodeJump(range = 1, row = 4), findEpisodeJump(list, 155, newestFirst = false))
        assertEquals(EpisodeJump(range = 1, row = 45), findEpisodeJump(list, 155, newestFirst = true))
        // The last range is short: its reversed rows count from its own end.
        assertEquals(EpisodeJump(range = 2, row = 19), findEpisodeJump(list, 201, newestFirst = true))
        assertNull(findEpisodeJump(list, 5, newestFirst = false))
    }

    @Test
    fun `next downloads skip taken episodes and stop at five`() {
        val next = nextToDownload(episodes(1..10), index = 1, takenIds = setOf(4L, 5L))
        assertEquals(listOf(3, 6, 7, 8, 9), next.map { it.number })
        assertEquals(emptyList<Int>(), nextToDownload(episodes(1..3), index = 2, takenIds = emptySet()).map { it.number })
    }

    // ------------------------------------------------------------ seasons

    private fun titleEpisode(id: Long, number: Int, title: String) =
        testEpisode(id = id, animeId = 1, number = number, title = title)

    @Test
    fun `season is read from the episode title and defaults to one`() {
        assertEquals(2, episodeSeason(titleEpisode(1L, 1, "S2 · Ep 5 · Name")))
        assertEquals(3, episodeSeason(titleEpisode(2L, 1, "Season 3 · Ep 4")))
        assertEquals(2, episodeSeason(titleEpisode(3L, 1, "2nd Season · Ep 1")))
        assertEquals(2, episodeSeason(titleEpisode(4L, 1, "Season II · Ep 7")))
        assertEquals(1, episodeSeason(titleEpisode(5L, 1, "The Journey's End")))
        assertEquals(1, episodeSeason(titleEpisode(6L, 1, "")))
    }

    @Test
    fun `episode seasons are listed ascending and collapse to one without markers`() {
        val marked = listOf(
            titleEpisode(1L, 1, "S2 · Ep 1"),
            titleEpisode(2L, 2, "S1 · Ep 1"),
            titleEpisode(3L, 3, "S1 · Ep 2"),
            titleEpisode(4L, 4, "S2 · Ep 2"),
        )
        assertEquals(listOf(1, 2), episodeSeasons(marked))

        val markerless = listOf(
            titleEpisode(5L, 1, "The Journey's End"),
            titleEpisode(6L, 2, "Second Step"),
        )
        assertEquals(listOf(1), episodeSeasons(markerless))
        assertEquals(emptyList<Int>(), episodeSeasons(emptyList()))
    }

    @Test
    fun `seasonEpisodes filters by season and leaves a single season list untouched`() {
        val s2e1 = titleEpisode(1L, 1, "S2 · Ep 1")
        val s1e1 = titleEpisode(2L, 2, "S1 · Ep 1")
        val s1e2 = titleEpisode(3L, 3, "S1 · Ep 2")
        val s2e2 = titleEpisode(4L, 4, "S2 · Ep 2")
        val mixed = listOf(s2e1, s1e1, s1e2, s2e2)

        assertEquals(listOf(s1e1, s1e2), seasonEpisodes(mixed, season = 1, seasonCount = 2))
        assertEquals(listOf(s2e1, s2e2), seasonEpisodes(mixed, season = 2, seasonCount = 2))
        // Single-season lists short-circuit before any filtering, markers or not.
        assertEquals(mixed, seasonEpisodes(mixed, season = 1, seasonCount = 1))
    }
}

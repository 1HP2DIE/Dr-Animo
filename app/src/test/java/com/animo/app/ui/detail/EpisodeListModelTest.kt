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
}

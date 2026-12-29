package com.animo.app.ui.youtube

import com.animo.app.youtube.YoutubeVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YoutubeHubModelsTest {

    private fun videos(vararg ids: String) = ids.map { YoutubeVideo(id = it, title = it) }

    private fun List<YoutubeVideo>.ids() = map { it.id }

    @Test
    fun interleaveTakesTurnsBetweenSources() {
        val mixed = YoutubeFeedMixer.interleave(listOf(videos("a", "b", "c"), videos("x")))

        assertEquals(listOf("a", "x", "b", "c"), mixed.ids())
    }

    @Test
    fun interleaveDropsDuplicatesExcludedIdsAndStopsAtTheLimit() {
        val mixed = YoutubeFeedMixer.interleave(
            listOf(videos("seen", "a", "b"), videos("a", "x", "y")),
            limit = 3,
            exclude = setOf("seen"),
        )

        assertEquals(listOf("a", "x", "b"), mixed.ids())
    }

    @Test
    fun interleaveOfNothingIsEmpty() {
        assertTrue(YoutubeFeedMixer.interleave(emptyList()).isEmpty())
        assertTrue(YoutubeFeedMixer.interleave(listOf(emptyList())).isEmpty())
    }

    @Test
    fun aLoadedShelfIsServedFromCacheUnlessForced() {
        val fresh = YoutubeShelf()
        assertTrue(fresh.needsLoad(force = false))
        assertFalse(fresh.startLoading().needsLoad(force = false))

        val loaded = fresh.startLoading().succeeded(videos("a"))
        assertFalse(loaded.needsLoad(force = false))
        assertTrue(loaded.needsLoad(force = true))
        assertFalse(fresh.succeeded(emptyList()).needsLoad(force = false))
    }

    @Test
    fun aFailedRefreshKeepsTheRowsAndLoadsAgain() {
        val failed = YoutubeShelf().startLoading().failed("offline")
        assertEquals("offline", failed.error)
        assertTrue(failed.needsLoad(force = false))

        val refreshed = YoutubeShelf().succeeded(videos("a")).startLoading().failed(null)
        assertEquals(listOf("a"), refreshed.items.ids())
        assertEquals("", refreshed.error)
        assertNull(refreshed.startLoading().error)
    }
}

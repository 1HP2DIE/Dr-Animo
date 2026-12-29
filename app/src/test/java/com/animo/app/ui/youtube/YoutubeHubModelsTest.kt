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
    fun aNeverLoadedFailureLoadsAgain() {
        val failed = YoutubeShelf().startLoading().failed("offline")

        assertEquals("offline", failed.error)
        assertFalse(failed.loading)
        assertTrue(failed.needsLoad(force = false))
        assertFalse(failed.startLoading().needsLoad(force = false))
    }

    @Test
    fun aFailedRefreshKeepsTheRowsAndLoadsAgain() {
        val refreshed = YoutubeShelf().succeeded(videos("a")).startLoading().failed("offline")

        assertEquals(listOf("a"), refreshed.items.ids())
        assertTrue(refreshed.loaded)
        assertEquals("offline", refreshed.error)
        assertTrue(refreshed.needsLoad(force = false))

        val reloading = refreshed.startLoading()
        assertEquals(listOf("a"), reloading.items.ids())
        assertNull(reloading.error)
        assertFalse(reloading.needsLoad(force = false))
    }

    @Test
    fun withoutIgnoredStripsShelvesResultsAndKeepsSavedLists() {
        val state = YoutubeUiState(
            videoShelves = mapOf(
                YoutubeCategory.ALL to YoutubeShelf(items = videos("keep", "hide", "also")),
            ),
            musicShelves = mapOf(
                YoutubeMood.QUICK_PICKS to YoutubeShelf(items = videos("hide", "song")),
            ),
            subsShelf = YoutubeShelf(items = videos("sub", "hide")),
            results = videos("result", "hide"),
            watchLater = videos("hide", "saved"),
            ignored = setOf("hide"),
        )

        val cleaned = state.withoutIgnored(setOf("hide"))

        assertEquals(listOf("keep", "also"), cleaned.homeShelf.items.ids())
        assertEquals(listOf("song"), cleaned.musicShelf.items.ids())
        assertEquals(listOf("sub"), cleaned.subsShelf.items.ids())
        assertEquals(listOf("result"), cleaned.results.ids())
        assertEquals(listOf("hide", "saved"), cleaned.watchLater.ids())
        assertEquals(state, state.withoutIgnored(emptySet()))
    }

    @Test
    fun aFailedRefreshWithNoMessageStillLoadsAgainAndASuccessClearsTheError() {
        val refreshed = YoutubeShelf().succeeded(videos("a")).startLoading().failed(null)

        assertEquals("", refreshed.error)
        assertTrue(refreshed.needsLoad(force = false))

        val reloaded = refreshed.startLoading().succeeded(videos("a", "b"))

        assertNull(reloaded.error)
        assertEquals(listOf("a", "b"), reloaded.items.ids())
        assertFalse(reloaded.loading)
        assertFalse(reloaded.needsLoad(force = false))
    }
}

package com.animo.app.ui.youtube

import com.animo.app.youtube.YoutubeCaptionTrack
import com.animo.app.youtube.YoutubeVideo
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

    @Test
    fun suggestionsMergePutsRemoteFirstAndDedupesIgnoringCase() {
        val merged = YoutubeSuggestions.merge(
            remote = listOf("Cricket highlights", "  ", "cricket HIGHLIGHTS"),
            local = listOf("Cricket highlights live", "cricket highlights"),
        )

        assertEquals(listOf("Cricket highlights", "Cricket highlights live"), merged)
    }

    @Test
    fun suggestionsMergeIsCappedAtTheLimit() {
        val merged = YoutubeSuggestions.merge(
            remote = (1..12).map { "remote $it" },
            local = listOf("local"),
            limit = 5,
        )

        assertEquals((1..5).map { "remote $it" }, merged)
        assertEquals(
            YoutubeSuggestions.Limit,
            YoutubeSuggestions.merge((1..20).map { "q$it" }, emptyList()).size,
        )
    }

    @Test
    fun queueAddNextPutsTheVideoAtTheFrontAndDropsAnOlderCopy() {
        val queue = videos("a", "b")

        val added = YoutubeQueue.addNext(queue, YoutubeVideo(id = "b", title = "b"), currentId = "now")

        assertEquals(listOf("b", "a"), added.ids())
        assertEquals(
            listOf("x", "a"),
            YoutubeQueue.addNext(videos("a"), YoutubeVideo(id = "x", title = "x"), currentId = "now").ids(),
        )
    }

    @Test
    fun queueAddLastAppendsOnceAndNeverQueuesCurrentOrBlank() {
        val existing = videos("a")

        assertEquals(
            listOf("a", "b"),
            YoutubeQueue.addLast(existing, YoutubeVideo(id = "b", title = "b"), currentId = "now").ids(),
        )
        assertEquals(
            listOf("a"),
            YoutubeQueue.addLast(existing, YoutubeVideo(id = "a", title = "a"), currentId = "now").ids(),
        )
        assertEquals(
            listOf("a"),
            YoutubeQueue.addLast(existing, YoutubeVideo(id = "now", title = "now"), currentId = "now").ids(),
        )
        assertEquals(
            listOf("a"),
            YoutubeQueue.addLast(existing, YoutubeVideo(id = " ", title = "blank"), currentId = "now").ids(),
        )
    }

    @Test
    fun queueIsCappedAtFiftyAndAddNextDropsTheOldestOverTheLimit() {
        var queue = emptyList<YoutubeVideo>()
        for (index in 1..60) {
            queue = YoutubeQueue.addLast(
                queue,
                YoutubeVideo(id = "v$index", title = "v$index"),
                currentId = "now",
            )
        }

        assertEquals(YoutubeQueue.QueueLimit, queue.size)
        assertEquals("v1", queue.first().id)
        assertEquals("v50", queue.last().id)

        val added = YoutubeQueue.addNext(
            videos("a", "b", "c"),
            YoutubeVideo(id = "x", title = "x"),
            currentId = "now",
            limit = 3,
        )
        assertEquals(listOf("x", "a", "b"), added.ids())
    }

    @Test
    fun queueRemoveDropsTheMatchingIdAndIgnoresBlank() {
        val queue = videos("a", "b", "c")

        assertEquals(listOf("a", "c"), YoutubeQueue.remove(queue, "b").ids())
        assertEquals(listOf("a", "b", "c"), YoutubeQueue.remove(queue, "  ").ids())
    }

    @Test
    fun pickShuffledNeverReturnsTheCurrentVideoAndIsNullWithNoAlternative() {
        val related = listOf(
            YoutubeVideo(id = "now", title = "now"),
            YoutubeVideo(id = "a", title = "a"),
            YoutubeVideo(id = "b", title = "b"),
        )
        val random = Random(42)

        repeat(20) {
            val picked = YoutubeQueue.pickShuffled(related, currentId = "now", random = random)
            assertNotNull(picked)
            assertTrue(picked!!.id != "now")
        }
        assertNull(
            YoutubeQueue.pickShuffled(
                listOf(YoutubeVideo(id = "now", title = "now")),
                currentId = "now",
                random = random,
            ),
        )
        assertNull(YoutubeQueue.pickShuffled(emptyList(), currentId = "now", random = random))
    }

    @Test
    fun captionMatchPrefersUrlThenVssIdThenLanguage() {
        val previous = YoutubeCaptionTrack(
            url = "https://t/1",
            languageCode = "en",
            name = "English",
            autoGenerated = false,
            vssId = "en.1",
        )
        val sameUrl = YoutubeCaptionTrack(
            url = "https://t/1",
            languageCode = "en",
            name = "English",
            autoGenerated = false,
            vssId = "en.4",
        )
        val otherLanguage = YoutubeCaptionTrack(
            url = "https://t/2",
            languageCode = "bn",
            name = "Bangla",
            autoGenerated = false,
            vssId = "bn",
        )

        assertEquals(sameUrl, YoutubeCaptionRules.match(listOf(otherLanguage, sameUrl), previous))

        val sameVssId = YoutubeCaptionTrack(
            url = "https://t/9",
            languageCode = "en",
            name = "English",
            autoGenerated = false,
            vssId = "en.1",
        )
        assertEquals(sameVssId, YoutubeCaptionRules.match(listOf(otherLanguage, sameVssId), previous))

        val sameLanguage = YoutubeCaptionTrack(
            url = "https://t/5",
            languageCode = "EN",
            name = "English",
            autoGenerated = false,
            vssId = "en.5",
        )
        val autoGenerated = YoutubeCaptionTrack(
            url = "https://t/6",
            languageCode = "en",
            name = "English (auto-generated)",
            autoGenerated = true,
            vssId = "a.en",
        )
        assertEquals(
            sameLanguage,
            YoutubeCaptionRules.match(listOf(autoGenerated, sameLanguage), previous),
        )
        assertNull(YoutubeCaptionRules.match(listOf(autoGenerated), previous))
        assertNull(YoutubeCaptionRules.match(emptyList(), previous))
    }

    @Test
    fun libraryFilterMatchesTitleAndChannelIgnoringCaseAndSortsOldestAsReverse() {
        val list = listOf(
            YoutubeVideo(id = "1", title = "Cricket Highlights", channelName = "Star Sports"),
            YoutubeVideo(id = "2", title = "Bangla Song", channelName = "Music Hub"),
            YoutubeVideo(id = "3", title = "Other", channelName = null),
        )

        assertEquals(listOf("1"), YoutubeLibraryRules.filter(list, "  cricket ", YoutubeWatchLaterSort.NEWEST).ids())
        assertEquals(listOf("2"), YoutubeLibraryRules.filter(list, "MUSIC", YoutubeWatchLaterSort.NEWEST).ids())
        assertEquals(listOf("1", "2", "3"), YoutubeLibraryRules.filter(list, "", YoutubeWatchLaterSort.NEWEST).ids())
        assertEquals(listOf("3", "2", "1"), YoutubeLibraryRules.filter(list, "", YoutubeWatchLaterSort.OLDEST).ids())
        assertTrue(YoutubeLibraryRules.filter(list, "zzz", YoutubeWatchLaterSort.NEWEST).isEmpty())
    }
}

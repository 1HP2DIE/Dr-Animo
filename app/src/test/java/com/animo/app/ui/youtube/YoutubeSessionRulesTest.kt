package com.animo.app.ui.youtube

import com.animo.app.ui.Routes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YoutubeSessionRulesTest {

    private val live = YoutubeSessionSnapshot(requestKey = "page-1", videoId = "a", audioOnly = false)

    private fun open(
        current: YoutubeSessionSnapshot? = live,
        requestKey: String = "page-2",
        videoId: String = "a",
        audioOnly: Boolean = false,
        expanding: Boolean = false,
    ) = youtubeOpenDecision(current, requestKey, videoId, audioOnly, expanding)

    @Test
    fun nothingLiveStartsFresh() {
        assertEquals(YoutubeOpenDecision.Replace, open(current = null, expanding = true))
    }

    @Test
    fun samePageKeepsPlaybackEvenAfterNextMovedOn() {
        assertEquals(YoutubeOpenDecision.Keep, open(requestKey = "page-1", videoId = "z", audioOnly = true))
    }

    @Test
    fun miniPlayerReusesWhateverIsPlaying() {
        assertEquals(
            YoutubeOpenDecision.Reuse(toggleAudioOnly = false),
            open(videoId = "z", audioOnly = true, expanding = true),
        )
    }

    @Test
    fun sameVideoReusesAndFollowsTheRequestedMode() {
        assertEquals(YoutubeOpenDecision.Reuse(toggleAudioOnly = false), open())
        assertEquals(YoutubeOpenDecision.Reuse(toggleAudioOnly = true), open(audioOnly = true))
    }

    @Test
    fun anotherOrFailedVideoReplaces() {
        assertEquals(YoutubeOpenDecision.Replace, open(videoId = "b"))
        assertEquals(YoutubeOpenDecision.Replace, open(current = live.copy(failed = true)))
    }

    @Test
    fun expandingAFailedSessionReplacesIt() {
        assertEquals(
            YoutubeOpenDecision.Replace,
            open(current = live.copy(failed = true), expanding = true),
        )
    }

    @Test
    fun theSameFailedPageKeepsItsSessionUnlessExpanding() {
        assertEquals(
            YoutubeOpenDecision.Keep,
            open(current = live.copy(failed = true), requestKey = "page-1"),
        )
        assertEquals(
            YoutubeOpenDecision.Replace,
            open(current = live.copy(failed = true), requestKey = "page-1", expanding = true),
        )
    }

    @Test
    fun browsePagesKeepOnlyALoadedPlayer() {
        listOf(Routes.YOUTUBE, Routes.YOUTUBE_CHANNEL).forEach { route ->
            assertFalse(youtubeRouteReleasesSession(route, hasPlayer = true))
            assertTrue(youtubeRouteReleasesSession(route, hasPlayer = false))
        }
    }

    @Test
    fun playerAndVerifyKeepWhileOtherRoutesRelease() {
        listOf(null, Routes.YOUTUBE_PLAYER, Routes.YOUTUBE_VERIFY).forEach { route ->
            assertFalse(youtubeRouteReleasesSession(route, hasPlayer = false))
        }
        listOf(Routes.HOME, Routes.LIBRARY, Routes.PLAYER, Routes.DETAIL).forEach { route ->
            assertTrue(youtubeRouteReleasesSession(route, hasPlayer = true))
        }
    }

    @Test
    fun metaLineSkipsUnknownParts() {
        assertEquals("1M views · 2 days ago", youtubeMetaLine(null, "1M views", "", "2 days ago"))
        assertEquals("", youtubeMetaLine(null, ""))
    }
}

package com.animo.app.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Caption cue selection for the player overlay ([YoutubeCaptions.activeCue]). */
class YoutubeCaptionsTest {

    private val cues = listOf(
        YoutubeCaptionCue(startMs = 0, endMs = 2_000, text = "one"),
        YoutubeCaptionCue(startMs = 2_000, endMs = 4_000, text = " two "),
        YoutubeCaptionCue(startMs = 5_000, endMs = 6_000, text = "three"),
    )

    @Test
    fun `active cue picks the cue whose window contains the position`() {
        assertNull(YoutubeCaptions.activeCue(emptyList(), 0))
        assertNull(YoutubeCaptions.activeCue(cues, -100))
        assertEquals("one", YoutubeCaptions.activeCue(cues, 0))
        assertEquals("one", YoutubeCaptions.activeCue(cues, 1_999))
        assertEquals("two", YoutubeCaptions.activeCue(cues, 2_000))
        // A gap between cues has no active caption.
        assertNull(YoutubeCaptions.activeCue(cues, 4_500))
        assertEquals("three", YoutubeCaptions.activeCue(cues, 5_999))
        assertNull(YoutubeCaptions.activeCue(cues, 6_000))
        assertNull(YoutubeCaptions.activeCue(cues, 90_000))
    }

    @Test
    fun `cues without a duration run until the next cue starts`() {
        val untimed = listOf(
            YoutubeCaptionCue(startMs = 0, endMs = 0, text = "a"),
            YoutubeCaptionCue(startMs = 1_000, endMs = 1_000, text = "b"),
            YoutubeCaptionCue(startMs = 2_000, endMs = 3_000, text = "c"),
        )
        assertEquals("a", YoutubeCaptions.activeCue(untimed, 0))
        assertEquals("a", YoutubeCaptions.activeCue(untimed, 999))
        assertEquals("b", YoutubeCaptions.activeCue(untimed, 1_000))
        assertEquals("b", YoutubeCaptions.activeCue(untimed, 1_999))
        assertEquals("c", YoutubeCaptions.activeCue(untimed, 2_500))
        assertNull(YoutubeCaptions.activeCue(untimed, 3_000))
    }

    @Test
    fun `last cue without a duration stays open ended`() {
        val open = listOf(
            YoutubeCaptionCue(startMs = 1_000, endMs = 1_000, text = "last"),
        )
        assertNull(YoutubeCaptions.activeCue(open, 999))
        assertEquals("last", YoutubeCaptions.activeCue(open, 1_000))
        assertEquals("last", YoutubeCaptions.activeCue(open, 10_000_000))
    }

    @Test
    fun `blank cue text is treated as no caption`() {
        val blank = listOf(YoutubeCaptionCue(startMs = 0, endMs = 5_000, text = "   \n "))
        assertNull(YoutubeCaptions.activeCue(blank, 1_000))
    }
}

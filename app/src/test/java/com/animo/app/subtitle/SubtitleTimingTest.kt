package com.animo.app.subtitle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleTimingTest {

    private val cues = listOf(
        SubtitleCue(startMs = 1_000L, endMs = 2_000L, text = "one"),
        SubtitleCue(startMs = 5_000L, endMs = 6_000L, text = "two"),
    )

    @Test
    fun `default style has no timing offset`() {
        assertEquals(0L, SubtitleStyles.Default.timingOffsetMs)
        assertEquals("0.0 s", SubtitleTiming.formatOffset(0L))
    }

    @Test
    fun `sanitize clamps absurd offsets into the supported window`() {
        val clean = SubtitleStyleLimits.sanitize(
            SubtitleStyle(timingOffsetMs = 999_999L),
        )
        assertEquals(SubtitleStyleLimits.TIMING_MAX_MS, clean.timingOffsetMs)
        val negative = SubtitleStyleLimits.sanitize(
            SubtitleStyle(timingOffsetMs = -999_999L),
        )
        assertEquals(SubtitleStyleLimits.TIMING_MIN_MS, negative.timingOffsetMs)
    }

    @Test
    fun `positive offset looks ahead so a cue shows earlier`() {
        // At 900 ms the cue has not started, but a +100 ms lookup sees 1 000 ms.
        assertTrue(cues.activeAt(900L).isEmpty())
        assertEquals(listOf("one"), cues.activeAt(900L, timingOffsetMs = 100L).map { it.text })
    }

    @Test
    fun `negative offset delays a cue`() {
        // At 2 000 ms the cue has ended, but a -200 ms lookup sees 1 800 ms.
        assertTrue(cues.activeAt(2_000L).isEmpty())
        assertEquals(listOf("one"), cues.activeAt(2_000L, timingOffsetMs = -200L).map { it.text })
    }

    @Test
    fun `clock shift is additive and adjustment is stepped and clamped`() {
        assertEquals(1_100L, SubtitleTiming.shiftedClockMs(1_000L, 100L))
        assertEquals(900L, SubtitleTiming.shiftedClockMs(1_000L, -100L))
        assertEquals(100L, SubtitleTiming.adjust(0L, SubtitleTiming.STEP_MS))
        assertEquals(SubtitleStyleLimits.TIMING_MAX_MS, SubtitleTiming.adjust(SubtitleStyleLimits.TIMING_MAX_MS, 100L))
        assertEquals(SubtitleStyleLimits.TIMING_MIN_MS, SubtitleTiming.adjust(SubtitleStyleLimits.TIMING_MIN_MS, -100L))
    }

    @Test
    fun `offset formatting is locale independent with one decimal`() {
        assertEquals("+0.1 s", SubtitleTiming.formatOffset(100L))
        assertEquals("+1.5 s", SubtitleTiming.formatOffset(1_500L))
        assertEquals("-0.5 s", SubtitleTiming.formatOffset(-500L))
        assertEquals("0.0 s", SubtitleTiming.formatOffset(0L))
    }
}

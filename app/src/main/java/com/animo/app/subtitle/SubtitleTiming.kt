package com.animo.app.subtitle

import kotlin.math.abs

/**
 * Global subtitle timing offset (`subdelay`), persisted as part of [SubtitleStyle].
 *
 * The video is never moved: a cue lookup is simply evaluated against `clock + offset`. Because that
 * looks *ahead* on the timeline, a positive value makes subtitles appear earlier (useful when lines
 * lag behind the audio) and a negative value delays them (when lines run ahead). The value is kept
 * in milliseconds so the 0.1 s stepper is exact and does not accumulate float drift.
 */
object SubtitleTiming {

    /** One stepper tap: a tenth of a second. */
    const val STEP_MS: Long = SubtitleStyleLimits.TIMING_STEP_MS

    /** The playback clock a cue lookup should use: the position plus the viewer's offset. */
    fun shiftedClockMs(positionMs: Long, timingOffsetMs: Long): Long = positionMs + timingOffsetMs

    /** Move the offset by one [STEP_MS] (or any delta), clamped to the style's supported range. */
    fun adjust(offsetMs: Long, deltaMs: Long): Long =
        (offsetMs + deltaMs).coerceIn(SubtitleStyleLimits.TIMING_MIN_MS, SubtitleStyleLimits.TIMING_MAX_MS)

    /** `+0.1 s`, `0.0 s`, `-0.5 s` — locale-independent, one decimal place. */
    fun formatOffset(offsetMs: Long): String {
        val roundedTenths = (abs(offsetMs) + 50L) / 100L
        val sign = when {
            offsetMs > 0L -> "+"
            offsetMs < 0L -> "-"
            else -> ""
        }
        return "$sign${roundedTenths / 10}.${roundedTenths % 10} s"
    }
}

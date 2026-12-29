package com.animo.app.youtube.download

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import com.animo.app.AppLog
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.coroutines.coroutineContext

/** [MediaFormat.KEY_DURATION] in microseconds, `0` when the file does not say. */
private fun MediaFormat.durationUs(): Long = runCatching {
    if (containsKey(MediaFormat.KEY_DURATION)) getLong(MediaFormat.KEY_DURATION) else 0L
}.getOrDefault(0L).coerceAtLeast(0L)

/**
 * Stream copy into one MP4 with the platform's extractor and muxer: nothing is re-encoded. With
 * [video] `null` it rewrites the fragmented DASH audio as a plain `.m4a`.
 */
object YoutubeMuxer {

    private const val MIN_SAMPLE_BUFFER = 4 * 1024 * 1024

    /** Cancellation and progress are looked at every so many samples, not on every one. */
    private const val CANCEL_EVERY = 256L
    private const val PROGRESS_EVERY = 32L

    /** A report is due once the fraction moved by this much, or this long passed since the last. */
    internal const val PROGRESS_STEP = 0.01f
    internal const val PROGRESS_INTERVAL_MS = 200L

    private class Track(val extractor: MediaExtractor, val format: MediaFormat) {
        var output = -1
        var done = false

        /** Presentation time of the sample the extractor sits on; cached, so never asked twice. */
        var timeUs = Long.MAX_VALUE

        val durationUs: Long = format.durationUs()
    }

    /**
     * Merged fraction from the furthest presentation time written and the longest track: `0f..1f`,
     * and `0f` while the length is unknown (nothing better than the indeterminate bar to show).
     */
    internal fun progressFraction(doneUs: Long, totalUs: Long): Float {
        if (totalUs <= 0L || doneUs <= 0L) return 0f
        return (doneUs.toDouble() / totalUs.toDouble()).coerceAtMost(1.0).toFloat()
    }

    /** True when [next] is worth reporting: it moved on, by a percent or after the interval. */
    internal fun progressDue(last: Float, next: Float, sinceMs: Long, nowMs: Long): Boolean =
        next > last && (next - last >= PROGRESS_STEP || nowMs - sinceMs >= PROGRESS_INTERVAL_MS)

    /**
     * Copies every sample of [video] (when not `null`) and [audio] into [target] in presentation
     * order. [onProgress] hears the fraction of the longest track that is written, at most every
     * percent and [PROGRESS_INTERVAL_MS]; the lengths come from the track formats, so nothing is
     * reported when the files do not say how long they are.
     */
    suspend fun mux(
        video: File?,
        audio: File,
        target: File,
        onProgress: (suspend (Float) -> Unit)? = null,
    ) {
        val context = coroutineContext
        val tracks = ArrayList<Track>(2)
        var muxer: MediaMuxer? = null
        var finished = false
        val startedAt = SystemClock.uptimeMillis()
        try {
            video?.let { tracks += open(it, "video/") }
            tracks += open(audio, "audio/")
            val out = MediaMuxer(target.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = out
            tracks.forEach { it.output = out.addTrack(it.format) }
            val capacity = tracks.maxOf { track ->
                if (track.format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    track.format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
                } else {
                    0
                }
            }.coerceAtLeast(MIN_SAMPLE_BUFFER)
            // Direct on purpose: without a direct address the extractor and the muxer both copy the
            // whole backing array in and out on every sample, turning a stream copy into minutes of
            // memcpy for a long video.
            val buffer = ByteBuffer.allocateDirect(capacity)
            val info = MediaCodec.BufferInfo()
            // MediaMuxer rejects negative times; shift every track by the same amount.
            val offset = tracks.minOf { it.extractor.sampleTime }.coerceAtMost(0L)
            tracks.forEach { it.timeUs = it.extractor.sampleTime }
            val totalUs = tracks.maxOf { it.durationUs }
            val samples = LongArray(tracks.size)
            var furthestUs = 0L
            var bytes = 0L
            var reported = 0f
            var reportedAt = startedAt
            AppLog.i(
                "youtube mux: ${tracks.size} track(s) " +
                    tracks.joinToString(" + ") { it.format.getString(MediaFormat.KEY_MIME).orEmpty() } +
                    ", ${totalUs / 1000} ms long, buffer $capacity bytes",
            )
            out.start()
            while (true) {
                // Interleave: always copy the track that is furthest behind. With the times cached
                // this picks the track by index: no JNI calls and no allocation per sample.
                var index = -1
                var time = Long.MAX_VALUE
                for (candidate in tracks.indices) {
                    val track = tracks[candidate]
                    if (!track.done && track.timeUs < time) {
                        index = candidate
                        time = track.timeUs
                    }
                }
                if (index < 0) break
                val track = tracks[index]
                val count = samples[index]
                if (count % CANCEL_EVERY == 0L) context.ensureActive()
                val size = track.extractor.readSampleData(buffer, 0)
                if (size < 0) {
                    track.done = true
                    continue
                }
                val flags = if (track.extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                    MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else {
                    0
                }
                val timeUs = (track.timeUs - offset).coerceAtLeast(0L)
                info.set(0, size, timeUs, flags)
                out.writeSampleData(track.output, buffer, info)
                bytes += size
                samples[index] = count + 1
                furthestUs = maxOf(furthestUs, timeUs)
                if (!track.extractor.advance()) {
                    track.done = true
                } else {
                    track.timeUs = track.extractor.sampleTime
                }
                if (onProgress != null && totalUs > 0L && (count + 1) % PROGRESS_EVERY == 0L) {
                    val fraction = progressFraction(furthestUs, totalUs)
                    val now = SystemClock.uptimeMillis()
                    if (progressDue(reported, fraction, reportedAt, now)) {
                        reported = fraction
                        reportedAt = now
                        onProgress(fraction)
                    }
                }
            }
            if (onProgress != null && totalUs > 0L && reported < 1f) onProgress(1f)
            out.stop()
            finished = true
            AppLog.i(
                "youtube mux: ${samples.sum()} samples (${samples.joinToString("+")}), $bytes bytes, " +
                    "${SystemClock.uptimeMillis() - startedAt} ms",
            )
        } finally {
            runCatching { muxer?.release() }
            tracks.forEach { runCatching { it.extractor.release() } }
            if (!finished) target.delete()
        }
    }

    private fun open(file: File, kind: String): Track {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                if (format.getString(MediaFormat.KEY_MIME)?.startsWith(kind) == true) {
                    extractor.selectTrack(index)
                    return Track(extractor, format)
                }
            }
            throw IOException("no ${kind.trimEnd('/')} track in the downloaded file")
        } catch (error: Throwable) {
            extractor.release()
            throw error
        }
    }
}

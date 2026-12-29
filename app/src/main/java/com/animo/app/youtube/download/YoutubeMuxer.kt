package com.animo.app.youtube.download

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.coroutines.coroutineContext

/**
 * Stream copy into one MP4 with the platform's extractor and muxer: nothing is re-encoded. With
 * [video] `null` it rewrites the fragmented DASH audio as a plain `.m4a`.
 */
object YoutubeMuxer {

    private const val MIN_SAMPLE_BUFFER = 4 * 1024 * 1024

    private class Track(val extractor: MediaExtractor, val format: MediaFormat) {
        var output = -1
        var done = false
    }

    suspend fun mux(video: File?, audio: File, target: File) {
        val tracks = mutableListOf<Track>()
        var muxer: MediaMuxer? = null
        var finished = false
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
            val buffer = ByteBuffer.allocate(capacity)
            val info = MediaCodec.BufferInfo()
            // MediaMuxer rejects negative times; shift every track by the same amount.
            val offset = tracks.minOf { it.extractor.sampleTime }.coerceAtMost(0L)
            out.start()
            while (true) {
                coroutineContext.ensureActive()
                // Interleave: always copy the track that is furthest behind.
                val track = tracks.filterNot { it.done }.minByOrNull { it.extractor.sampleTime } ?: break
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
                info.set(0, size, (track.extractor.sampleTime - offset).coerceAtLeast(0L), flags)
                out.writeSampleData(track.output, buffer, info)
                if (!track.extractor.advance()) track.done = true
            }
            out.stop()
            finished = true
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

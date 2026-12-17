@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.animo.app.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.IOException

/**
 * Some CDNs hand out MPEG-TS segments disguised as PNG files: a valid 1×1 PNG whose real payload
 * sits in a custom `tsDa` chunk (measured on VidZee's `planetaryodyssey.xyz` host — the response
 * is `image/png`, starts with the PNG signature, and the TS sync bytes begin at the chunk body).
 *
 * ExoPlayer sniffs the segment and gives up with `PARSING_CONTAINER_MALFORMED: Cannot find sync
 * byte`, so this wrapper peeks at the first bytes of every open: when it sees the PNG signature it
 * walks the chunks, drops everything else, and streams the `tsDa` chunk payload (plus any further
 * `tsDa` chunks in the same file). Any other response — playlists, plain TS, MP4 — is replayed
 * untouched from the bytes already read, so the wrapper is safe to apply to every playback.
 */
class PngUnwrapDataSource(private val upstream: DataSource) : DataSource {

    private var mode = Mode.IDLE
    private var prefix = ByteArray(0)
    private var prefixPos = 0
    private var chunkRemaining = 0L
    private var closed = false

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    @Throws(IOException::class)
    override fun open(dataSpec: DataSpec): Long {
        closed = false
        prefixPos = 0
        chunkRemaining = 0
        upstream.open(dataSpec)
        val head = ByteArray(PNG_SIGNATURE_SIZE)
        val got = readFully(head, PNG_SIGNATURE_SIZE)
        if (got == PNG_SIGNATURE_SIZE && isPng(head)) {
            mode = Mode.PNG
            if (seekFirstTsChunk()) return C.LENGTH_UNSET.toLong()
            // A PNG with no TS chunk is not something we can serve; let the load fail as "empty".
            mode = Mode.IDLE
            closed = true
            return C.LENGTH_UNSET.toLong()
        }
        prefix = head.copyOf(got)
        mode = Mode.PASSTHROUGH
        // We already consumed a few bytes, so any length the upstream reported is no longer exact;
        // LENGTH_UNSET tells the caller to read until end of input.
        return C.LENGTH_UNSET.toLong()
    }

    @Throws(IOException::class)
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (closed) return C.RESULT_END_OF_INPUT
        when (mode) {
            Mode.IDLE -> return C.RESULT_END_OF_INPUT
            Mode.PASSTHROUGH -> {
                if (prefixPos < prefix.size) {
                    val take = minOf(length, prefix.size - prefixPos)
                    System.arraycopy(prefix, prefixPos, buffer, offset, take)
                    prefixPos += take
                    return take
                }
                return upstream.read(buffer, offset, length)
            }
            Mode.PNG -> {
                if (chunkRemaining <= 0L) {
                    // End of one tsDa chunk: skip its CRC and continue only when another tsDa chunk
                    // follows in the same file.
                    if (!skipCrcAndFindNextTsChunk()) {
                        closed = true
                        return C.RESULT_END_OF_INPUT
                    }
                }
                val want = minOf(length.toLong(), chunkRemaining).toInt().coerceAtLeast(1)
                val n = upstream.read(buffer, offset, want)
                if (n <= 0) {
                    closed = true
                    return C.RESULT_END_OF_INPUT
                }
                chunkRemaining -= n
                return n
            }
        }
    }

    override fun getUri(): Uri? = upstream.uri

    @Throws(IOException::class)
    override fun close() {
        closed = true
        upstream.close()
    }

    /** Reads the next chunk header; if it is `tsDa` leaves the stream at its body and returns true. */
    private fun seekFirstTsChunk(): Boolean {
        while (true) {
            val header = ByteArray(CHUNK_HEADER_SIZE)
            if (readFully(header, CHUNK_HEADER_SIZE) != CHUNK_HEADER_SIZE) return false
            val type = String(header, 4, 4, Charsets.US_ASCII)
            val size = readBeInt(header, 0)
            if (type == TS_CHUNK) {
                chunkRemaining = size.toLong().coerceAtLeast(0L)
                return chunkRemaining > 0L
            }
            if (size < 0) return false
            // Skip body + 4-byte CRC of a chunk we do not want.
            if (!discard(size.toLong() + CRC_SIZE)) return false
        }
    }

    /** After a finished chunk: drop its CRC, then look for another `tsDa` chunk; else stop. */
    private fun skipCrcAndFindNextTsChunk(): Boolean {
        if (!discard(CRC_SIZE)) return false
        val header = ByteArray(CHUNK_HEADER_SIZE)
        if (readFully(header, CHUNK_HEADER_SIZE) != CHUNK_HEADER_SIZE) return false
        val type = String(header, 4, 4, Charsets.US_ASCII)
        val size = readBeInt(header, 0)
        if (type != TS_CHUNK || size <= 0) return false
        chunkRemaining = size.toLong()
        return true
    }

    /** Reads exactly [count] bytes from upstream into [into]; returns how many were available. */
    private fun readFully(into: ByteArray, count: Int): Int {
        var total = 0
        while (total < count) {
            val n = upstream.read(into, total, count - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private fun discard(count: Long): Boolean {
        if (count <= 0L) return true
        val scratch = ByteArray(DISCARD_BUFFER)
        var left = count
        while (left > 0L) {
            val want = minOf(left, DISCARD_BUFFER.toLong()).toInt()
            val n = upstream.read(scratch, 0, want)
            if (n <= 0) return false
            left -= n
        }
        return true
    }

    private fun isPng(head: ByteArray): Boolean {
        for (i in PNG_SIGNATURE.indices) if (head[i] != PNG_SIGNATURE[i]) return false
        return true
    }

    private fun readBeInt(bytes: ByteArray, at: Int): Int =
        ((bytes[at].toInt() and 0xFF) shl 24) or
            ((bytes[at + 1].toInt() and 0xFF) shl 16) or
            ((bytes[at + 2].toInt() and 0xFF) shl 8) or
            (bytes[at + 3].toInt() and 0xFF)

    private enum class Mode { IDLE, PNG, PASSTHROUGH }

    /** Every DataSource instance is single-use per open; the factory hands out wrapped ones. */
    class Factory(private val upstreamFactory: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = PngUnwrapDataSource(upstreamFactory.createDataSource())
    }

    companion object {
        private const val TS_CHUNK = "tsDa"
        private const val CHUNK_HEADER_SIZE = 8
        private const val CRC_SIZE = 4L
        private const val DISCARD_BUFFER = 8 * 1024
        private const val PNG_SIGNATURE_SIZE = 8
        private val PNG_SIGNATURE = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        )
    }
}

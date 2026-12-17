package com.animo.app.player

import android.app.Application
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PngUnwrapDataSourceTest {

    private class ByteSource(private val bytes: ByteArray) : DataSource {
        private var pos = 0
        override fun addTransferListener(transferListener: TransferListener) = Unit
        override fun open(dataSpec: DataSpec): Long {
            pos = 0
            return bytes.size.toLong()
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (pos >= bytes.size) return C.RESULT_END_OF_INPUT
            val take = minOf(length, bytes.size - pos)
            System.arraycopy(bytes, pos, buffer, offset, take)
            pos += take
            return take
        }
        override fun getUri(): Uri = Uri.parse("https://example.invalid/segment")
        override fun close() = Unit
    }

    private fun readAll(dataSource: DataSource): ByteArray {
        dataSource.open(DataSpec(Uri.parse("https://example.invalid/segment")))
        val out = ByteArrayOutputStream()
        val buf = ByteArray(997) // deliberately not a multiple of anything
        while (true) {
            val n = dataSource.read(buf, 0, buf.size)
            if (n <= 0) break
            out.write(buf, 0, n)
        }
        dataSource.close()
        return out.toByteArray()
    }

    private fun be32(v: Int): ByteArray =
        byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())

    private fun chunk(type: String, body: ByteArray): ByteArray =
        be32(body.size) + type.toByteArray(Charsets.US_ASCII) + body + be32(0)

    private val signature = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )

    private fun png(vararg chunks: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(signature)
        chunks.forEach { out.write(it) }
        return out.toByteArray()
    }

    @Test
    fun `png segment is unwrapped to its tsDa payload`() {
        val ts = ByteArray(4096) { i -> (i % 188 == 0).let { if (it) 0x47 else (i and 0xFF).toByte() } }
        val pngBytes = png(
            chunk("IHDR", ByteArray(13)),
            chunk("IDAT", ByteArray(11) { 0x78 }),
            chunk("tsDa", ts),
            chunk("IEND", ByteArray(0)),
        )

        val result = readAll(PngUnwrapDataSource(ByteSource(pngBytes)))

        assertArrayEquals(ts, result)
    }

    @Test
    fun `plain stream passes through byte-identical`() {
        val ts = ByteArray(2048) { i -> if (i % 188 == 0) 0x47 else (i and 0x7F).toByte() }

        val result = readAll(PngUnwrapDataSource(ByteSource(ts)))

        assertArrayEquals(ts, result)
    }

    @Test
    fun `consecutive tsDa chunks are streamed one after the other`() {
        val first = ByteArray(700) { 0x11 }
        val second = ByteArray(900) { 0x22 }
        val pngBytes = png(
            chunk("IHDR", ByteArray(13)),
            chunk("tsDa", first),
            chunk("tsDa", second),
            chunk("IEND", ByteArray(0)),
        )

        val result = readAll(PngUnwrapDataSource(ByteSource(pngBytes)))

        assertArrayEquals(first + second, result)
    }

    @Test
    fun `png without a tsDa chunk ends cleanly instead of crashing`() {
        val pngBytes = png(chunk("IHDR", ByteArray(13)), chunk("IEND", ByteArray(0)))

        val result = readAll(PngUnwrapDataSource(ByteSource(pngBytes)))

        assertEquals(0, result.size)
    }

    @Test
    fun `read before open reports end of input instead of touching the upstream`() {
        val wrapper = PngUnwrapDataSource(ByteSource(byteArrayOf()))

        assertEquals(C.RESULT_END_OF_INPUT, wrapper.read(ByteArray(8), 0, 8))
    }
}

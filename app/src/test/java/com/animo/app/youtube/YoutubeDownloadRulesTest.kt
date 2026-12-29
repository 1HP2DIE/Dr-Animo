package com.animo.app.youtube

import com.animo.app.youtube.download.YoutubeDownloadEntry
import com.animo.app.youtube.download.YoutubeDownloadRules
import com.animo.app.youtube.download.YoutubeDownloadStatus
import com.animo.app.youtube.download.YoutubeDownloadStore
import com.animo.app.youtube.download.YoutubeRangeFetcher
import com.animo.app.youtube.download.YoutubeSource
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class YoutubeDownloadRulesTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun format(
        itag: Int,
        mime: String,
        height: Int? = null,
        audio: Boolean = false,
        videoOnly: Boolean = false,
        bitrate: Int = 1,
        length: Long? = 100L,
    ) = YoutubeFormat(
        itag = itag,
        url = "https://example.test/$itag",
        mimeType = mime,
        height = height,
        bitrate = bitrate,
        audioOnly = audio,
        videoOnly = videoOnly,
        contentLength = length,
    )

    private fun info(vararg formats: YoutubeFormat, live: Boolean = false) =
        YoutubeStreamInfo("vid", "Title", "Author", isLive = live, formats = formats.toList())

    private val avc = "video/mp4; codecs=\"avc1.640028\""
    private val aac = "audio/mp4; codecs=\"mp4a.40.2\""

    @Test
    fun `progressive wins, adaptive avc merges, other codecs and above 1080p are never offered`() {
        val options = YoutubeDownloadRules.options(
            info(
                format(18, "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"", 360),
                format(134, avc, 360, videoOnly = true),
                format(137, avc, 1080, videoOnly = true),
                format(248, "video/webm; codecs=\"vp9\"", 720, videoOnly = true),
                format(399, "video/mp4; codecs=\"av01.0.08M.08\"", 480, videoOnly = true),
                format(266, avc, 2160, videoOnly = true),
                format(140, aac, audio = true, bitrate = 128),
                format(251, "audio/webm; codecs=\"opus\"", audio = true, bitrate = 160),
            ),
        )
        assertEquals(listOf(1080, 360, null), options.map { it.height })
        assertEquals(137 to 140, options[0].video?.itag to options[0].audio?.itag)
        assertEquals(200L, options[0].sizeBytes)
        assertEquals(18, options[1].video?.itag)
        assertNull(options[1].audio)
        assertNull(options[2].video)
    }

    @Test
    fun `no aac means no merge, unknown length means no size, live offers nothing`() {
        val silent = format(137, avc, 1080, videoOnly = true)
        assertTrue(YoutubeDownloadRules.options(info(silent)).isEmpty())
        val unsized = YoutubeDownloadRules.options(info(silent, format(140, aac, audio = true, length = null)))
        assertNull(unsized.first().sizeBytes)
        assertTrue(YoutubeDownloadRules.options(info(format(140, aac, audio = true), live = true)).isEmpty())
    }

    @Test
    fun `chunk ranges cover the file and stop at its end`() {
        assertEquals(0L..9L, YoutubeDownloadRules.nextRange(0L, 25L, 10L))
        assertEquals(20L..24L, YoutubeDownloadRules.nextRange(20L, 25L, 10L))
        assertNull(YoutubeDownloadRules.nextRange(25L, 25L, 10L))
        assertEquals(5L..14L, YoutubeDownloadRules.nextRange(5L, null, 10L))
        assertEquals(1234L, YoutubeDownloadRules.contentRangeTotal("bytes 0-99/1234"))
        assertNull(YoutubeDownloadRules.contentRangeTotal("bytes 0-99/*"))
    }

    @Test
    fun `file names are safe, short enough and unique per quality`() {
        assertEquals("a b c [id] 720p.mp4", YoutubeDownloadRules.fileName("..a/b:c?", "id", 720))
        assertEquals("YouTube [id].m4a", YoutubeDownloadRules.fileName("///", "id", null))
        val long = YoutubeDownloadRules.fileName("গান".repeat(100), "dQw4w9WgXcQ", 1080)
        assertTrue(long.toByteArray().size < 200)
    }

    @Test
    fun `list survives a restart and unfinished rows come back paused`() = runBlocking {
        val file = File(folder.root, "youtube_downloads.json")
        val store = YoutubeDownloadStore(file)
        YoutubeDownloadStatus.entries.forEachIndexed { index, status ->
            store.upsert(
                YoutubeDownloadEntry("v:$index", "v", "T$index", status = status, speedBps = 9L, createdAtMs = index.toLong()),
            )
        }
        val reloaded = YoutubeDownloadStore(file).entries.value
        assertEquals(
            listOf("PAUSED", "PAUSED", "PAUSED", "DONE", "FAILED"),
            reloaded.map { it.status.name },
        )
        assertEquals(store.entries.value.map { it.afterRestart() }, reloaded)
    }

    @Test
    fun `claim takes the oldest queued row once`() = runBlocking {
        val store = YoutubeDownloadStore(File(folder.root, "list.json"))
        store.upsert(YoutubeDownloadEntry("b", "b", "B", createdAtMs = 2))
        store.upsert(YoutubeDownloadEntry("a", "a", "A", createdAtMs = 1))
        assertEquals("a", store.claimNext(1)?.id)
        assertEquals("b", store.claimNext(2)?.id)
        assertNull(store.claimNext(3))
    }

    /** A server over [data] that honours `Range` and answers 403 for URLs ending in `old`. */
    private fun server(data: ByteArray, ranges: MutableList<String>) = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val request = chain.request()
            val range = request.header("Range").orEmpty()
            val builder = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("x")
            if (request.url.encodedPath.endsWith("old")) {
                builder.code(403).body(ByteArray(0).toResponseBody()).build()
            } else {
                ranges += range
                val (from, to) = range.removePrefix("bytes=").split("-").map { it.toInt() }
                val end = minOf(to, data.size - 1)
                builder.code(206)
                    .header("Content-Range", "bytes $from-$end/${data.size}")
                    .body(data.copyOfRange(from, end + 1).toResponseBody())
                    .build()
            }
        }
        .build()

    @Test
    fun `fetch resumes a part and re-resolves an expired url`() = runBlocking {
        val data = ByteArray(25) { it.toByte() }
        val ranges = mutableListOf<String>()
        val part = folder.newFile("video.part").apply { writeBytes(data.copyOfRange(0, 7)) }
        var refreshes = 0
        val total = YoutubeRangeFetcher(server(data, ranges), "ua", chunkBytes = 10, retryDelayMs = 0).fetch(
            part = part,
            initial = YoutubeSource("https://example.test/old", 137, 25L),
            knownTotal = null,
            refresh = {
                refreshes++
                YoutubeSource("https://example.test/new", 137, 25L)
            },
            onProgress = { _, _ -> },
        )
        assertEquals(25L, total)
        assertEquals(1, refreshes)
        assertEquals(listOf("bytes=7-16", "bytes=17-24"), ranges)
        assertArrayEquals(data, part.readBytes())
    }

    @Test
    fun `a different format after re-resolve restarts the part`() = runBlocking {
        val data = ByteArray(12) { 7 }
        val ranges = mutableListOf<String>()
        val part = folder.newFile("audio.part").apply { writeBytes(ByteArray(5) { 1 }) }
        YoutubeRangeFetcher(server(data, ranges), "ua", chunkBytes = 100, retryDelayMs = 0).fetch(
            part = part,
            initial = YoutubeSource("https://example.test/old", 140, 20L),
            knownTotal = null,
            refresh = { YoutubeSource("https://example.test/new", 139, 12L) },
            onProgress = { _, _ -> },
        )
        assertEquals(listOf("bytes=0-11"), ranges)
        assertArrayEquals(data, part.readBytes())
    }
}

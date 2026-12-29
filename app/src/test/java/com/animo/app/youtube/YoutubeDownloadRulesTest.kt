package com.animo.app.youtube

import com.animo.app.youtube.download.YoutubeDownloadEntry
import com.animo.app.youtube.download.YoutubeDownloadRules
import com.animo.app.youtube.download.YoutubeDownloadStage
import com.animo.app.youtube.download.YoutubeDownloadStatus
import com.animo.app.youtube.download.YoutubeDownloadStore
import com.animo.app.youtube.download.YoutubeMuxer
import com.animo.app.youtube.download.YoutubeRangeFetcher
import com.animo.app.youtube.download.YoutubeSource
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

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
    fun `progressive wins, adaptive avc merges, other codecs and above 2160p are never offered`() {
        val options = YoutubeDownloadRules.options(
            info(
                format(18, "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"", 360),
                format(134, avc, 360, videoOnly = true),
                format(137, avc, 1080, videoOnly = true),
                format(271, avc, 1440, videoOnly = true),
                format(266, avc, 2160, videoOnly = true),
                format(313, avc, 4320, videoOnly = true),
                format(248, "video/webm; codecs=\"vp9\"", 720, videoOnly = true),
                format(315, "video/webm; codecs=\"vp9\"", 2160, videoOnly = true),
                format(399, "video/mp4; codecs=\"av01.0.08M.08\"", 480, videoOnly = true),
                format(140, aac, audio = true, bitrate = 128),
                format(251, "audio/webm; codecs=\"opus\"", audio = true, bitrate = 160),
            ),
        )
        assertEquals(listOf(2160, 1440, 1080, 360, null), options.map { it.height })
        assertEquals(266 to 140, options[0].video?.itag to options[0].audio?.itag)
        assertEquals(200L, options[0].sizeBytes)
        assertEquals(271 to 140, options[1].video?.itag to options[1].audio?.itag)
        assertEquals(137 to 140, options[2].video?.itag to options[2].audio?.itag)
        assertEquals(18, options[3].video?.itag)
        assertNull(options[3].audio)
        assertNull(options[4].video)
        assertEquals(2160, YoutubeDownloadRules.MAX_HEIGHT)
    }

    @Test
    fun `higher codecs without avc at 1440p or 2160p are skipped`() {
        val options = YoutubeDownloadRules.options(
            info(
                format(137, avc, 1080, videoOnly = true),
                format(400, "video/mp4; codecs=\"av01.0.08M.08\"", 1440, videoOnly = true),
                format(315, "video/webm; codecs=\"vp9\"", 2160, videoOnly = true),
                format(140, aac, audio = true),
            ),
        )
        assertEquals(listOf(1080, null), options.map { it.height })
        assertEquals(137, options[0].video?.itag)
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
    fun `content range answers parse their start, end and total`() {
        val range = YoutubeDownloadRules.contentRange("bytes 7-16/25")
        assertEquals(7L, range?.start)
        assertEquals(16L, range?.end)
        assertEquals(25L, range?.total)
        val open = YoutubeDownloadRules.contentRange("bytes 0-9/*")
        assertEquals(0L, open?.start)
        assertEquals(9L, open?.end)
        assertNull(open?.total)
        val refused = YoutubeDownloadRules.contentRange("bytes */25")
        assertNull(refused?.start)
        assertNull(refused?.end)
        assertEquals(25L, refused?.total)
        assertNull(YoutubeDownloadRules.contentRange("bytes */25")?.start)
        assertNull(YoutubeDownloadRules.contentRange(null))
        assertNull(YoutubeDownloadRules.contentRange("items 0-9/25"))
        assertNull(YoutubeDownloadRules.contentRange("bytes 9-4/25"))
    }

    @Test
    fun `file names are safe, short enough and unique per quality`() {
        assertEquals("a b c [id] 720p.mp4", YoutubeDownloadRules.fileName("..a/b:c?", "id", 720))
        assertEquals("YouTube [id].m4a", YoutubeDownloadRules.fileName("///", "id", null))
        val long = YoutubeDownloadRules.fileName("গান".repeat(100), "dQw4w9WgXcQ", 1080)
        assertTrue(long.toByteArray().size < 200)
    }

    @Test
    fun `file names sanitize and clamp a hostile video id`() {
        val traversal = YoutubeDownloadRules.fileName("T", "../x", 720)
        assertEquals("T [x] 720p.mp4", traversal)
        assertFalse(traversal.contains('/'))
        val special = YoutubeDownloadRules.fileName("T", "a/b\\c\"d", 720)
        assertFalse(special.contains('/'))
        assertFalse(special.contains('\\'))
        assertFalse(special.contains('"'))
        assertEquals("T [video].m4a", YoutubeDownloadRules.fileName("T", "", null))
        val longId = YoutubeDownloadRules.fileName("T", "a".repeat(500), 720)
        assertTrue(longId.toByteArray().size <= 255)
        assertTrue(longId.contains("[${"a".repeat(64)}]"))
        val longBoth = YoutubeDownloadRules.fileName("গান".repeat(200), "ভিডিও".repeat(100), 1080)
        assertTrue(longBoth.toByteArray().size <= 255)
    }

    @Test
    fun `both qualities of the same video have distinct names`() {
        val p360 = YoutubeDownloadRules.fileName("T", "vid", 360)
        val p720 = YoutubeDownloadRules.fileName("T", "vid", 720)
        assertEquals("T [vid] 360p.mp4", p360)
        assertEquals("T [vid] 720p.mp4", p720)
        assertTrue(p360 != p720)
    }

    @Test
    fun `list survives a restart and unfinished rows queue again`() = runBlocking {
        val file = File(folder.root, "youtube_downloads.json")
        val store = YoutubeDownloadStore(file)
        store.load()
        YoutubeDownloadStatus.entries.forEachIndexed { index, status ->
            store.upsert(
                YoutubeDownloadEntry(
                    "v:$index",
                    "v",
                    "T$index",
                    status = status,
                    stage = YoutubeDownloadStage.MERGING,
                    bytesDone = 5L,
                    speedBps = 9L,
                    createdAtMs = index.toLong(),
                ),
            )
        }
        val reloadedStore = YoutubeDownloadStore(file)
        assertTrue(reloadedStore.entries.value.isEmpty())
        reloadedStore.load()
        val reloaded = reloadedStore.entries.value
        assertEquals(
            listOf("QUEUED", "QUEUED", "PAUSED", "DONE", "FAILED"),
            reloaded.map { it.status.name },
        )
        assertEquals(store.entries.value.map { it.afterRestart() }, reloaded)
        val resumed = reloaded.first()
        assertEquals(YoutubeDownloadStage.FETCHING, resumed.stage)
        assertEquals(5L, resumed.bytesDone)
        assertEquals(0L, resumed.speedBps)
    }

    @Test
    fun `a write before the first load keeps earlier rows`() = runBlocking {
        val file = File(folder.root, "late.json")
        val first = YoutubeDownloadStore(file)
        first.load()
        first.upsert(YoutubeDownloadEntry("a", "a", "A", createdAtMs = 1))
        val second = YoutubeDownloadStore(file)
        second.upsert(YoutubeDownloadEntry("b", "b", "B", createdAtMs = 2))
        assertEquals(listOf("a", "b"), second.entries.value.map { it.id })
    }

    @Test
    fun `a lost or corrupted list falls back to the tmp and bak copies`() = runBlocking {
        val file = File(folder.root, "recover.json")
        val store = YoutubeDownloadStore(file)
        store.load()
        store.upsert(YoutubeDownloadEntry("live", "live", "Live"))
        val saved = file.readText()
        val backup = File(folder.root, "recover.json.bak")
        val tmp = File(folder.root, "recover.json.tmp")
        // A replace that stopped after moving the old list aside.
        backup.writeText(saved)
        file.delete()
        val fromBackup = YoutubeDownloadStore(file)
        fromBackup.load()
        assertEquals(listOf("live"), fromBackup.entries.value.map { it.id })
        // A replace that stopped at the temporary copy.
        backup.delete()
        tmp.writeText(saved)
        val fromTmp = YoutubeDownloadStore(file)
        fromTmp.load()
        assertEquals(listOf("live"), fromTmp.entries.value.map { it.id })
        // A corrupted main file falls through to the readable copy instead of dropping the list.
        tmp.delete()
        file.writeText("{not json")
        backup.writeText(saved)
        val repaired = YoutubeDownloadStore(file)
        repaired.load()
        assertEquals(listOf("live"), repaired.entries.value.map { it.id })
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

    private fun stubClient(handler: (Request, String, Int) -> Response): OkHttpClient {
        var calls = 0
        return OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                handler(request, request.header("Range").orEmpty(), calls++)
            }
            .build()
    }

    private fun reply(
        request: Request,
        code: Int,
        body: ByteArray = ByteArray(0),
        contentRange: String? = null,
    ): Response {
        val builder = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .message("x")
            .code(code)
            .body(body.toResponseBody())
        if (contentRange != null) builder.header("Content-Range", contentRange)
        return builder.build()
    }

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

    @Test
    fun `a 200 ignores the range and is read whole`() = runBlocking {
        val data = ByteArray(25) { it.toByte() }
        val part = folder.newFile("full.part")
        var requests = 0
        val client = stubClient { request, _, _ ->
            requests++
            reply(request, 200, data)
        }
        val total = YoutubeRangeFetcher(client, "ua", chunkBytes = 10, retryDelayMs = 0).fetch(
            part = part,
            initial = YoutubeSource("https://example.test/v", 18, null),
            knownTotal = null,
            refresh = { error("must not refresh") },
            onProgress = { _, _ -> },
        )
        assertEquals(25L, total)
        assertEquals(1, requests)
        assertArrayEquals(data, part.readBytes())
    }

    @Test
    fun `a 206 at the wrong offset is dropped and requested again from the start`() = runBlocking {
        val data = ByteArray(25) { it.toByte() }
        val part = folder.newFile("offset.part")
        val ranges = mutableListOf<String>()
        val client = stubClient { request, range, call ->
            ranges += range
            if (call == 0) {
                // Asked for 0-9, answered with 5-14: must never be appended at offset 0.
                reply(request, 206, data.copyOfRange(5, 15), "bytes 5-14/25")
            } else {
                val (from, to) = range.removePrefix("bytes=").split("-").map { it.toInt() }
                val end = minOf(to, data.size - 1)
                reply(request, 206, data.copyOfRange(from, end + 1), "bytes $from-$end/25")
            }
        }
        val total = YoutubeRangeFetcher(client, "ua", chunkBytes = 10, retryDelayMs = 0).fetch(
            part = part,
            initial = YoutubeSource("https://example.test/v", 137, 25L),
            knownTotal = null,
            refresh = { error("must not refresh") },
            onProgress = { _, _ -> },
        )
        assertEquals(25L, total)
        assertArrayEquals(data, part.readBytes())
        assertEquals(listOf("bytes=0-9", "bytes=0-9", "bytes=10-19", "bytes=20-24"), ranges)
    }

    @Test
    fun `a short 206 without a total keeps going until a 416 confirms the end`() = runBlocking {
        val data = ByteArray(25) { it.toByte() }
        val part = folder.newFile("short.part")
        val ranges = mutableListOf<String>()
        val client = stubClient { request, range, _ ->
            ranges += range
            if (range.startsWith("bytes=25-")) {
                reply(request, 416, contentRange = "bytes */25")
            } else {
                val (from, to) = range.removePrefix("bytes=").split("-").map { it.toInt() }
                val end = minOf(to, data.size - 1)
                reply(request, 206, data.copyOfRange(from, end + 1), "bytes $from-$end/*")
            }
        }
        val total = YoutubeRangeFetcher(client, "ua", chunkBytes = 10, retryDelayMs = 0).fetch(
            part = part,
            initial = YoutubeSource("https://example.test/v", 137, null),
            knownTotal = null,
            refresh = { error("must not refresh") },
            onProgress = { _, _ -> },
        )
        assertEquals(25L, total)
        assertArrayEquals(data, part.readBytes())
        assertEquals(listOf("bytes=0-9", "bytes=10-19", "bytes=20-29", "bytes=25-34"), ranges)
    }

    @Test
    fun `a 416 whose total matches the part marks the download complete`() = runBlocking {
        val data = ByteArray(25) { it.toByte() }
        val part = folder.newFile("done.part").apply { writeBytes(data) }
        var requests = 0
        val client = stubClient { request, _, _ ->
            requests++
            reply(request, 416, contentRange = "bytes */25")
        }
        val total = YoutubeRangeFetcher(client, "ua", chunkBytes = 10, retryDelayMs = 0).fetch(
            part = part,
            initial = YoutubeSource("https://example.test/v", 137, null),
            knownTotal = null,
            refresh = { error("must not refresh") },
            onProgress = { _, _ -> },
        )
        assertEquals(25L, total)
        assertEquals(1, requests)
        assertArrayEquals(data, part.readBytes())
    }

    @Test
    fun `a 416 whose total does not match the part restarts from zero`() = runBlocking {
        val data = ByteArray(25) { it.toByte() }
        val part = folder.newFile("incomplete.part").apply { writeBytes(ByteArray(10) { 99 }) }
        val ranges = mutableListOf<String>()
        val client = stubClient { request, range, call ->
            ranges += range
            if (call == 0) {
                reply(request, 416, contentRange = "bytes */25")
            } else {
                val (from, to) = range.removePrefix("bytes=").split("-").map { it.toInt() }
                val end = minOf(to, data.size - 1)
                reply(request, 206, data.copyOfRange(from, end + 1), "bytes $from-$end/25")
            }
        }
        val total = YoutubeRangeFetcher(client, "ua", chunkBytes = 10, retryDelayMs = 0).fetch(
            part = part,
            initial = YoutubeSource("https://example.test/v", 137, null),
            knownTotal = null,
            refresh = { error("must not refresh") },
            onProgress = { _, _ -> },
        )
        assertEquals(25L, total)
        assertArrayEquals(data, part.readBytes())
        assertEquals(listOf("bytes=10-19", "bytes=0-9", "bytes=10-19", "bytes=20-24"), ranges)
    }

    @Test
    fun `a different total restarts the part and keeps the new size`() = runBlocking {
        val fresh = ByteArray(12) { (it + 100).toByte() }
        val part = folder.newFile("changed.part").apply { writeBytes(ByteArray(4) { 1 }) }
        val ranges = mutableListOf<String>()
        val client = stubClient { request, range, _ ->
            ranges += range
            val (from, to) = range.removePrefix("bytes=").split("-").map { it.toInt() }
            val end = minOf(to, fresh.size - 1)
            reply(request, 206, fresh.copyOfRange(from, end + 1), "bytes $from-$end/12")
        }
        val total = YoutubeRangeFetcher(client, "ua", chunkBytes = 10, retryDelayMs = 0).fetch(
            part = part,
            initial = YoutubeSource("https://example.test/v", 137, 25L),
            knownTotal = null,
            refresh = { error("must not refresh") },
            onProgress = { _, _ -> },
        )
        assertEquals(12L, total)
        assertArrayEquals(fresh, part.readBytes())
        assertEquals(listOf("bytes=4-13", "bytes=0-9", "bytes=10-11"), ranges)
    }

    @Test
    fun `wrong ranges fail after the bounded retries`() = runBlocking {
        val part = folder.newFile("bad.part")
        var requests = 0
        val client = stubClient { request, _, _ ->
            requests++
            reply(request, 206, ByteArray(10), "bytes 3-12/20")
        }
        try {
            YoutubeRangeFetcher(client, "ua", chunkBytes = 10, retryDelayMs = 0).fetch(
                part = part,
                initial = YoutubeSource("https://example.test/v", 137, 20L),
                knownTotal = null,
                refresh = { error("must not refresh") },
                onProgress = { _, _ -> },
            )
            fail("expected the wrong ranges to give up")
        } catch (expected: IOException) {
            // Expected: bounded by MAX_FAILURES.
        }
        assertEquals(5, requests)
        assertEquals(0L, part.length())
    }

    @Test
    fun `merge progress is the merged fraction and an unknown length reports none`() {
        assertEquals(0f, YoutubeMuxer.progressFraction(0L, 10_000L), 0f)
        assertEquals(0.25f, YoutubeMuxer.progressFraction(2_500L, 10_000L), 0.001f)
        assertEquals(1f, YoutubeMuxer.progressFraction(12_000L, 10_000L), 0f)
        assertEquals(0f, YoutubeMuxer.progressFraction(5_000L, 0L), 0f)
        assertEquals(0f, YoutubeMuxer.progressFraction(-1L, 10_000L), 0f)
    }

    @Test
    fun `merge progress is reported by the percent or the interval, never backwards`() {
        assertTrue(YoutubeMuxer.progressDue(0f, 0.02f, 0L, 10L))
        assertFalse(YoutubeMuxer.progressDue(0f, 0.005f, 0L, 10L))
        assertFalse(YoutubeMuxer.progressDue(0f, 0.005f, 0L, YoutubeMuxer.PROGRESS_INTERVAL_MS - 1L))
        assertTrue(YoutubeMuxer.progressDue(0f, 0.005f, 0L, YoutubeMuxer.PROGRESS_INTERVAL_MS))
        assertFalse(YoutubeMuxer.progressDue(0.5f, 0.5f, 0L, 10_000L))
        assertFalse(YoutubeMuxer.progressDue(0.5f, 0.4f, 0L, 10_000L))
    }
}

package com.animo.app.player.anivoflix

import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.StreamContainer
import com.animo.app.player.ResolveException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic tests for [AnivoFlixPlayback]. Fixtures mirror the live chain recorded on
 * 2026-12-27: embed page → player session → `check=1` JSON → progressive Matroska URL.
 */
class AnivoFlixPlaybackTest {

    private val embedHtml = """
        <!doctype html><html><head><title>Stream via TOXcloud Player</title></head><body>
        <script>
          const servers = [{key:'abyss', url:'https://abyssplayer.com/xy9va_niL'},
                           {key:'toxplayhd', url:'https://player.toxhost.workers.dev/play/qCVf5ruAxZyMeKB0KGZn0nL7dZbUUF8p'}];
        </script></body></html>
    """.trimIndent()

    private val readyJson = """{"ready":true,"streamUrl":"https://decrypt.toxhost.workers.dev/download/QUJD/Our.First.Love.S01E07.mkv"}"""
    private val notReadyJson = """{"ready":false,"streamUrl":null}"""

    private fun body(request: Request, text: String): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(text.toResponseBody("text/html; charset=utf-8".toMediaType()))
            .build()

    private fun client(routes: Map<String, String>): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val request = chain.request()
                    val full = request.url.toString()
                    val match = routes.entries.firstOrNull { (prefix, _) -> full.startsWith(prefix) }
                        ?: return@Interceptor Response.Builder()
                            .request(request)
                            .protocol(Protocol.HTTP_1_1)
                            .code(404)
                            .message("Not Found")
                            .body("".toResponseBody("text/html".toMediaType()))
                            .build()
                    body(request, match.value)
                },
            )
            .build()

    private fun playback(client: OkHttpClient, pauses: MutableList<Long> = mutableListOf()) = AnivoFlixPlayback(
        client = client,
        dispatcher = Dispatchers.Unconfined,
        pause = { pauses += it },
    )

    @Test
    fun `embed link resolves through player session to a progressive stream`() = runBlocking {
        val saved = mutableListOf<String>()
        val client = client(
            mapOf(
                "https://toxcloud.info/embed/VqdfAgeS2k5pCGJc" to embedHtml,
                "https://player.toxhost.workers.dev/play/qCVf5ruAxZyMeKB0KGZn0nL7dZbUUF8p?check=1" to readyJson,
            ),
        )
        val playback = AnivoFlixPlayback(
            client = client,
            dispatcher = Dispatchers.Unconfined,
            pause = { saved += "pause" },
        )

        val result = playback.resolve("https://toxcloud.info/embed/VqdfAgeS2k5pCGJc", AudioTrack.SUB)

        assertTrue(result.isSuccess)
        val stream = result.getOrThrow()
        assertEquals(
            "https://decrypt.toxhost.workers.dev/download/QUJD/Our.First.Love.S01E07.mkv",
            stream.masterUrl,
        )
        assertEquals(StreamContainer.PROGRESSIVE, stream.container)
        assertEquals("", stream.referer)
        assertEquals(AudioTrack.SUB, stream.audio)
        assertTrue(stream.headers.isEmpty())
        assertTrue(saved.isEmpty())
    }

    @Test
    fun `preparing episode polls until ready and then succeeds`() = runBlocking {
        var polls = 0
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                when {
                    request.url.toString() == "https://toxcloud.info/embed/abc" -> body(request, embedHtml)
                    request.url.toString().startsWith("https://player.toxhost.workers.dev/play/qCVf5ruAxZyMeKB0KGZn0nL7dZbUUF8p") -> {
                        polls++
                        body(request, if (polls >= 3) readyJson else notReadyJson)
                    }
                    else -> body(request, "")
                }
            }
            .build()
        val pauses = mutableListOf<Long>()
        val result = playback(client, pauses).resolve("https://toxcloud.info/embed/abc", AudioTrack.SUB)

        assertTrue(result.isSuccess)
        assertEquals(3, polls)
        assertEquals(listOf(2_000L, 2_000L), pauses)
    }

    @Test
    fun `always not ready ends with the preparing message`() = runBlocking {
        val client = client(
            mapOf(
                "https://toxcloud.info/embed/abc" to embedHtml,
                "https://player.toxhost.workers.dev/play/qCVf5ruAxZyMeKB0KGZn0nL7dZbUUF8p?check=1" to notReadyJson,
            ),
        )
        val result = playback(client).resolve("https://toxcloud.info/embed/abc", AudioTrack.SUB)

        assertTrue(result.isFailure)
        val error = result.exceptionOrNull()
        assertTrue(error is ResolveException.NotFound)
        assertEquals(AnivoFlixPlayback.PREPARING_MESSAGE, error?.message)
    }

    @Test
    fun `embed page without a known player session fails cleanly`() = runBlocking {
        val client = client(
            mapOf("https://toxcloud.info/embed/abc" to """<html><a href="https://abyssplayer.com/xyz">alt</a></html>"""),
        )
        val result = playback(client).resolve("https://toxcloud.info/embed/abc", AudioTrack.SUB)

        assertTrue(result.isFailure)
        assertEquals(AnivoFlixPlayback.NO_SOURCE_MESSAGE, result.exceptionOrNull()?.message)
    }

    @Test
    fun `direct media url is returned without a network call`() = runBlocking {
        val client = OkHttpClient.Builder()
            .addInterceptor { throw AssertionError("must not request $it") }
            .build()

        val mkv = playback(client).resolve("https://cdn.example.invalid/file.mkv?t=1", AudioTrack.SUB)
        assertTrue(mkv.isSuccess)
        assertEquals(StreamContainer.PROGRESSIVE, mkv.getOrThrow().container)
        assertEquals("https://cdn.example.invalid/file.mkv?t=1", mkv.getOrThrow().masterUrl)

        val hls = playback(client).resolve("https://cdn.example.invalid/master.m3u8", AudioTrack.SUB)
        assertTrue(hls.isSuccess)
        assertEquals(StreamContainer.HLS, hls.getOrThrow().container)
    }

    @Test
    fun `dramawatch short key resolves through the public resolve endpoint`() = runBlocking {
        val client = client(
            mapOf(
                "https://dramawatch.strp2p.com/api/public/resolve?file1=3pb3wt&host=dramawatch.strp2p.com" to
                    """{"ok":true,"url":"https://cdn.example.invalid/movie.mp4"}""",
            ),
        )
        val result = playback(client).resolve("https://dramawatch.strp2p.com/#3pb3wt", AudioTrack.SUB)

        assertTrue(result.isSuccess)
        assertEquals("https://cdn.example.invalid/movie.mp4", result.getOrThrow().masterUrl)
        assertEquals(StreamContainer.PROGRESSIVE, result.getOrThrow().container)
    }

    @Test
    fun `a dead short key fails as not found`() = runBlocking {
        val client = client(
            mapOf("https://dramawatch.strp2p.com/api/public/resolve" to """{"ok":false,"error":"not found"}"""),
        )
        val result = playback(client).resolve("https://dramawatch.strp2p.com/#oldkey", AudioTrack.SUB)

        assertTrue(result.isFailure)
        assertEquals(AnivoFlixPlayback.NO_SOURCE_MESSAGE, result.exceptionOrNull()?.message)
    }

    // ---------------------------------------------------------------- pure helpers

    @Test
    fun `direct container classifies media extensions only`() {
        assertEquals(StreamContainer.PROGRESSIVE, AnivoFlixPlayback.directContainer("https://x/a.mkv"))
        assertEquals(StreamContainer.PROGRESSIVE, AnivoFlixPlayback.directContainer("https://x/a.mp4?sign=1"))
        assertEquals(StreamContainer.PROGRESSIVE, AnivoFlixPlayback.directContainer("https://x/a.MKV"))
        assertEquals(StreamContainer.HLS, AnivoFlixPlayback.directContainer("https://x/master.m3u8#t=1"))
        assertNull(AnivoFlixPlayback.directContainer("https://toxcloud.info/embed/abc"))
        assertNull(AnivoFlixPlayback.directContainer("https://dramawatch.strp2p.com/#key"))
    }

    @Test
    fun `player reference is only taken from the known player host`() {
        val ref = AnivoFlixPlayback.parsePlayerRef(embedHtml)
        assertNotNull(ref)
        assertEquals("player.toxhost.workers.dev", ref!!.host)
        assertEquals("qCVf5ruAxZyMeKB0KGZn0nL7dZbUUF8p", ref.session)
        assertEquals(
            "https://player.toxhost.workers.dev/play/qCVf5ruAxZyMeKB0KGZn0nL7dZbUUF8p?check=1",
            ref.checkUrl,
        )

        // Another host is ignored even if it looks like a player path.
        assertNull(AnivoFlixPlayback.parsePlayerRef("""<script src="https://evil.example.invalid/play/abcdefgh12345678"></script>"""))
        // Subdomains of the known host stay allowed.
        val sub = AnivoFlixPlayback.parsePlayerRef("https://eu.player.toxhost.workers.dev/play/abcdefgh12345678")
        assertNotNull(sub)
        assertEquals("eu.player.toxhost.workers.dev", sub!!.host)
    }

    @Test
    fun `play answer parsing requires ready and a real stream url`() {
        val ready = AnivoFlixPlayback.parsePlayAnswer(readyJson)
        assertTrue(ready!!.ready)
        assertTrue(ready.streamUrl!!.startsWith("https://decrypt.toxhost.workers.dev/download/"))

        val waiting = AnivoFlixPlayback.parsePlayAnswer(notReadyJson)
        assertFalse(waiting!!.ready)
        assertNull(waiting.streamUrl)

        assertFalse(AnivoFlixPlayback.parsePlayAnswer("""{"ready":true,"streamUrl":""}""")!!.ready)
        assertNull(AnivoFlixPlayback.parsePlayAnswer("not json"))
    }

    @Test
    fun `short link key is only read from an strp2p fragment`() {
        assertEquals("3pb3wt", AnivoFlixPlayback.shortLinkKey("https://dramawatch.strp2p.com/#3pb3wt"))
        assertEquals("3pb3wt", AnivoFlixPlayback.shortLinkKey("https://dramawatch.strp2p.com/#3pb3wt&dl=1"))
        assertNull(AnivoFlixPlayback.shortLinkKey("https://dramawatch.strp2p.com/"))
        assertNull(AnivoFlixPlayback.shortLinkKey("https://other.example.invalid/#3pb3wt"))
        assertNull(AnivoFlixPlayback.shortLinkKey("https://dramawatch.strp2p.com/#a b"))
    }
}

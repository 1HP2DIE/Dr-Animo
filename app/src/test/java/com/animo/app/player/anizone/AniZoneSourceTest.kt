package com.animo.app.player.anizone

import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.Episode
import com.animo.app.domain.model.StreamContainer
import com.animo.app.domain.repo.SourceRequest
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** AniZone source: title search → episode page → multi-audio HLS master, against fake pages. */
class AniZoneSourceTest {

    private fun fixture(path: String): String = File("src/test/resources/$path").readText()

    private val search = fixture("anizone/search.html")
    private val series = fixture("anizone/series.html")
    private val episode = fixture("anizone/episode.html")
    private val master = fixture("anizone/master.m3u8")

    private class FakeNet(private val handler: (Request) -> Response) {
        val requests = mutableListOf<Request>()

        fun client(): OkHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                requests += request
                handler(request)
            }
            .build()
    }

    private fun response(request: Request, body: String, code: Int = 200): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("fake")
        .body(body.toResponseBody("text/html; charset=utf-8".toMediaType()))
        .build()

    private fun fake(masterBody: String = master): FakeNet = FakeNet { request ->
        val url = request.url.toString()
        when {
            request.url.encodedPath == "/anime" && request.url.queryParameter("search") != null ->
                response(request, search)
            url == "https://anizone.example/anime/mdkytdqp/1" -> response(request, episode)
            url.startsWith("https://cdn.example/") && url.endsWith("/master.m3u8") -> response(request, masterBody)
            else -> response(request, "not found", code = 404)
        }
    }

    private fun source(net: FakeNet) = AniZoneSource(
        client = net.client(),
        host = { "https://anizone.example" },
        dispatcher = Dispatchers.Unconfined,
    )

    private fun request(titles: List<String> = listOf("Sousou no Frieren"), number: Int = 1) = SourceRequest(
        episode = Episode(id = 7L, animeId = 1, number = number),
        anilistId = null,
        titles = titles,
        year = 2023,
        isSeries = true,
    )

    @Test
    fun `sub resolves to the multi-audio master playlist`() = runBlocking {
        val net = fake()
        val stream = source(net).resolve(request(), AudioTrack.SUB, null).getOrThrow()

        assertEquals(
            "https://cdn.example/a7305a5d-5bc8-4944-843a-f8675561b940/master.m3u8",
            stream.masterUrl,
        )
        assertEquals("https://anizone.example/", stream.referer)
        assertEquals(StreamContainer.HLS, stream.container)
        assertEquals(AudioTrack.SUB, stream.audio)
        assertEquals("ja", stream.preferredAudioLanguage)
        assertTrue(stream.subtitles.isNotEmpty())
        assertEquals("Sousou no Frieren", net.requests.first { it.url.encodedPath == "/anime" }
            .url.queryParameter("search"))
    }

    @Test
    fun `dub asks the master playlist for the english audio track`() = runBlocking {
        val stream = source(fake()).resolve(request(), AudioTrack.DUB, null).getOrThrow()
        assertEquals(AudioTrack.DUB, stream.audio)
        assertEquals("en", stream.preferredAudioLanguage)
    }

    @Test
    fun `languages are read from the master playlist audio group`() = runBlocking {
        val languages = source(fake()).languages(request())
        assertEquals(listOf("sub", "dub"), languages.map { it.id })
    }

    @Test
    fun `master without an english track offers sub only`() = runBlocking {
        val japaneseOnly = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="Japanese",DEFAULT=YES,LANGUAGE="ja",URI="audio/ja.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=1,AUDIO="a"
            video/720.m3u8
        """.trimIndent()
        val languages = source(fake(masterBody = japaneseOnly)).languages(request())
        assertEquals(listOf("sub"), languages.map { it.id })
    }

    @Test
    fun `missing title fails as NotFound`() = runBlocking {
        val net = fake()
        val result = source(net).resolve(request(titles = listOf("Unrelated Show")), AudioTrack.SUB, null)
        assertTrue(result.isFailure)
        assertTrue(source(net).languages(request(titles = listOf("Unrelated Show"))).isEmpty())
        assertTrue(net.requests.none { it.url.encodedPath.contains("/anime/") })
    }

    @Test
    fun `missing episode page fails as NotFound`() = runBlocking {
        val result = source(fake()).resolve(request(number = 42), AudioTrack.SUB, null)
        assertTrue(result.isFailure)
        assertTrue(source(fake()).languages(request(number = 42)).isEmpty())
    }
}

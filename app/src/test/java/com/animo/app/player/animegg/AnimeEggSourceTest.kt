package com.animo.app.player.animegg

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

/** AnimEgg source: search → series → watch → embed → direct files, with fake responses. */
class AnimeEggSourceTest {

    private fun fixture(path: String): String = File("src/test/resources/$path").readText()

    private val search = fixture("animegg/search.json")
    private val series = fixture("animegg/series.html")
    private val watch = fixture("animegg/watch.html")
    private val embed = fixture("animegg/embed.html")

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

    private fun fake(): FakeNet = FakeNet { request ->
        when (request.url.encodedPath) {
            "/search/auto/" -> response(request, search)
            "/series/sousou-no-frieren" -> response(request, series)
            "/sousou-no-frieren-episode-1" -> response(request, watch)
            "/embed/131519", "/embed/131769" -> response(request, embed)
            else -> response(request, "not found", code = 404)
        }
    }

    private fun source(net: FakeNet) = AnimeEggSource(
        client = net.client(),
        host = { "https://animegg.example" },
        dispatcher = Dispatchers.Unconfined,
    )

    private fun request(number: Int = 1, titles: List<String> = listOf("Sousou no Frieren")) = SourceRequest(
        episode = Episode(id = 7L, animeId = 1, number = number),
        anilistId = null,
        titles = titles,
        year = 2023,
        isSeries = true,
    )

    @Test
    fun `sub resolves the best direct mp4 with the embed page as referer`() = runBlocking {
        val net = fake()
        val stream = source(net).resolve(request(), AudioTrack.SUB, null).getOrThrow()

        assertEquals("https://cdn.example/play/3/video.mp4?for=1", stream.masterUrl)
        assertEquals("https://animegg.example/embed/131519", stream.referer)
        assertEquals(StreamContainer.PROGRESSIVE, stream.container)
        assertEquals(AudioTrack.SUB, stream.audio)
        assertEquals(listOf(1080, 720, 360), stream.alternates.map { it.height })
        assertEquals("https://other.example/720.mp4", stream.alternates[1].url)
        assertTrue(net.requests.any { it.url.encodedPath == "/sousou-no-frieren-episode-1" })
    }

    @Test
    fun `dub picks the dubbed embed id`() = runBlocking {
        val net = fake()
        val stream = source(net).resolve(request(), AudioTrack.DUB, null).getOrThrow()
        assertEquals("https://animegg.example/embed/131769", stream.referer)
        assertEquals(AudioTrack.DUB, stream.audio)
    }

    @Test
    fun `languages list both tracks when the episode carries both versions`() = runBlocking {
        val languages = source(fake()).languages(request())
        assertEquals(listOf("sub", "dub"), languages.map { it.id })
    }

    @Test
    fun `missing title fails as NotFound`() = runBlocking {
        val net = fake()
        val result = source(net).resolve(request(titles = listOf("Unrelated Show")), AudioTrack.SUB, null)
        assertTrue(result.isFailure)
        assertTrue(source(net).languages(request(titles = listOf("Unrelated Show"))).isEmpty())
        assertTrue(net.requests.none { it.url.encodedPath.startsWith("/embed/") })
    }

    @Test
    fun `episode not on the series page fails as NotFound`() = runBlocking {
        val net = fake()
        val result = source(net).resolve(request(number = 42), AudioTrack.SUB, null)
        assertTrue(result.isFailure)
        assertTrue(source(net).languages(request(number = 42)).isEmpty())
        assertTrue(net.requests.none { it.url.encodedPath.startsWith("/embed/") })
    }

    @Test
    fun `unsupported language id is refused rather than switched`() = runBlocking {
        val net = fake()
        val result = source(net).resolve(request(), AudioTrack.SUB, "hi")
        assertTrue(result.isFailure)
        assertTrue(net.requests.isEmpty())
    }
}

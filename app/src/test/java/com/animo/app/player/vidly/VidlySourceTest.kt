package com.animo.app.player.vidly

import com.animo.app.data.remote.HttpClientFactory
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.Episode
import com.animo.app.domain.model.StreamContainer
import com.animo.app.domain.model.TmdbRef
import com.animo.app.domain.repo.SourceRequest
import com.animo.app.player.ResolveException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The HTTP layer is an OkHttp interceptor, so every hop is exercised offline: the page HTML, the
 * encrypted `v1.` payload (live captures) and the request URLs/headers are all asserted.
 */
class VidlySourceTest {

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("vidly/$name")) { "missing fixture $name" }
            .bufferedReader()
            .use { it.readText() }
            .trim()

    private fun source(
        fake: FakeVidly,
        lookup: (SourceRequest) -> TmdbRef? = { TMDB_MOVIE },
    ): VidlySource = VidlySource(
        client = fake.client(),
        tmdbLookup = { lookup(it) },
        host = { HOST },
        origin = { ORIGIN },
        dispatcher = Dispatchers.Unconfined,
    )

    @Test
    fun `movie resolves through the page token and the encrypted sources payload`() {
        val fake = FakeVidly { req ->
            when {
                req.url.encodedPath == "/movie/550" -> html(req, pageHtml(TOKEN))
                req.url.encodedPath == "/api/sources" -> text(req, fixture("movie550.v1"))
                else -> text(req, """{"error":"Not found"}""", 404)
            }
        }
        val stream = runBlocking {
            source(fake).resolve(movieRequest(), AudioTrack.SUB, null)
        }.getOrThrow()

        assertTrue(stream.masterUrl.contains("/v/main/master.m3u8"))
        assertEquals(ORIGIN, stream.referer)
        assertEquals(HttpClientFactory.UA_DESKTOP, stream.userAgent)
        assertEquals(StreamContainer.HLS, stream.container)
        assertEquals(AudioTrack.SUB, stream.audio)

        val page = fake.requests.first { it.url.encodedPath == "/movie/550" }
        assertEquals("aurora", page.url.queryParameter("theme"))
        assertEquals("1", page.url.queryParameter("preview"))
        assertEquals("navigate", page.header("sec-fetch-mode"))
        assertEquals("document", page.header("sec-fetch-dest"))

        val api = fake.requests.first { it.url.encodedPath == "/api/sources" }
        // The shared client's navigation fingerprint makes Vidly's API answer 404; the source pins
        // a same-origin CORS fetch instead.
        assertEquals("cors", api.header("sec-fetch-mode"))
        assertEquals("same-origin", api.header("sec-fetch-site"))
        assertEquals("empty", api.header("sec-fetch-dest"))
        assertEquals("movie", api.url.queryParameter("kind"))
        assertEquals("", api.url.queryParameter("provider"))
        assertEquals(TOKEN, api.url.queryParameter("t"))
        assertEquals("550", api.url.queryParameter("tmdb"))
        assertNull(api.url.queryParameter("s"))
        assertNull(api.url.queryParameter("e"))
    }

    @Test
    fun `tv resolves season and episode from the title hint`() {
        val fake = FakeVidly { req ->
            when {
                req.url.encodedPath == "/tv/1399/2/5" -> html(req, pageHtml(TOKEN))
                req.url.encodedPath == "/api/sources" -> text(req, fixture("movie550.v1"))
                else -> text(req, """{"error":"Not found"}""", 404)
            }
        }
        val stream = runBlocking {
            source(fake, lookup = { TMDB_TV }).resolve(tvRequest(title = "S2 · Ep 5", number = 1), AudioTrack.DUB, null)
        }.getOrThrow()

        assertTrue(stream.masterUrl.contains("/v/main/master.m3u8"))
        val api = fake.requests.first { it.url.encodedPath == "/api/sources" }
        assertEquals("tv", api.url.queryParameter("kind"))
        assertEquals("1399", api.url.queryParameter("tmdb"))
        assertEquals("2", api.url.queryParameter("s"))
        assertEquals("5", api.url.queryParameter("e"))
    }

    @Test
    fun `anime picks orbit-sub for sub and orbit-dub for dub`() {
        val fake = FakeVidly { req ->
            when {
                req.url.encodedPath == "/anime/21/1" -> html(req, pageHtml(TOKEN))
                req.url.encodedPath == "/api/sources" -> text(req, fixture("movie550.v1"))
                else -> text(req, """{"error":"Not found"}""", 404)
            }
        }
        runBlocking {
            source(fake, lookup = { null }).resolve(animeRequest(), AudioTrack.SUB, null)
        }.getOrThrow()
        val sub = fake.requests.first { it.url.encodedPath == "/api/sources" }
        assertEquals("anime", sub.url.queryParameter("kind"))
        assertEquals("orbit-sub", sub.url.queryParameter("provider"))
        assertEquals("21", sub.url.queryParameter("anilist"))
        assertEquals("1", sub.url.queryParameter("e"))

        val fakeDub = FakeVidly { req ->
            when {
                req.url.encodedPath == "/anime/21/1" -> html(req, pageHtml(TOKEN))
                req.url.encodedPath == "/api/sources" -> text(req, fixture("movie550.v1"))
                else -> text(req, """{"error":"Not found"}""", 404)
            }
        }
        runBlocking {
            source(fakeDub, lookup = { null }).resolve(animeRequest(), AudioTrack.DUB, null)
        }.getOrThrow()
        val dub = fakeDub.requests.first { it.url.encodedPath == "/api/sources" }
        assertEquals("orbit-dub", dub.url.queryParameter("provider"))
    }

    @Test
    fun `noReferrer streams carry a blank referer so Media3 sends no Referer`() {
        // The default server answers with the prism payload (the signed-MP4 server), which is the
        // shape that carries noReferrer: true.
        val fake = FakeVidly { req ->
            when {
                req.url.encodedPath == "/movie/550" -> html(req, pageHtml(TOKEN))
                req.url.encodedPath == "/api/sources" -> text(req, fixture("movie550_prism.v1"))
                else -> text(req, """{"error":"Not found"}""", 404)
            }
        }
        val stream = runBlocking {
            source(fake).resolve(movieRequest(), AudioTrack.DUB, "hi")
        }.getOrThrow()

        assertEquals("", stream.referer)
        assertEquals(StreamContainer.PROGRESSIVE, stream.container)
        assertTrue(stream.masterUrl.contains(".mp4"))
    }

    @Test
    fun `a 404 maps to NotFound and a 403 to Blocked`() {
        val notFound = FakeVidly { req -> text(req, """{"error":"Not found"}""", 404) }
        val nf = runBlocking { source(notFound).resolve(movieRequest(), AudioTrack.SUB, null) }
        assertTrue(nf.exceptionOrNull() is ResolveException.NotFound)

        val blocked = FakeVidly { req -> text(req, "blocked", 403) }
        val b = runBlocking { source(blocked).resolve(movieRequest(), AudioTrack.SUB, null) }
        assertTrue(b.exceptionOrNull() is ResolveException.Blocked)
    }

    @Test
    fun `languages reports auto for movie and sub plus dub for anime`() {
        val fake = FakeVidly { req ->
            when {
                req.url.encodedPath == "/movie/550" -> html(req, pageHtml(TOKEN))
                req.url.encodedPath == "/anime/21/1" -> html(req, pageHtml(TOKEN))
                req.url.encodedPath == "/api/sources" -> text(req, fixture("movie550.v1"))
                else -> text(req, """{"error":"Not found"}""", 404)
            }
        }
        val movie = runBlocking { source(fake).languages(movieRequest()) }
        assertEquals(listOf("auto"), movie.map { it.id })

        val anime = runBlocking { source(fake, lookup = { null }).languages(animeRequest()) }
        assertEquals(listOf("sub", "dub"), anime.map { it.id })
    }

    @Test
    fun `a known tmdbId on the request skips the lookup chain`() {
        var lookups = 0
        val fake = FakeVidly { req ->
            when {
                req.url.encodedPath == "/movie/550" -> html(req, pageHtml(TOKEN))
                req.url.encodedPath == "/api/sources" -> text(req, fixture("movie550.v1"))
                else -> text(req, """{"error":"Not found"}""", 404)
            }
        }
        val request = movieRequest().copy(tmdbId = 550, imdbId = "tt0137523")
        runBlocking {
            source(fake, lookup = { lookups++; null }).resolve(request, AudioTrack.SUB, null)
        }.getOrThrow()
        assertEquals(0, lookups)
    }

    private fun movieRequest(): SourceRequest = SourceRequest(
        episode = Episode(id = 2L, animeId = 2, number = 1, title = ""),
        anilistId = null,
        titles = listOf("Fight Club"),
        year = 1999,
        isSeries = false,
    )

    private fun tvRequest(title: String, number: Int): SourceRequest = SourceRequest(
        episode = Episode(id = 3L, animeId = 3, number = number, title = title),
        anilistId = null,
        titles = listOf("Game of Thrones"),
        year = 2011,
        isSeries = true,
    )

    private fun animeRequest(): SourceRequest = SourceRequest(
        episode = Episode(id = 4L, animeId = 4, number = 1, title = ""),
        anilistId = "21",
        titles = listOf("One Piece"),
        year = 1999,
        isSeries = true,
    )

    private fun pageHtml(token: String): String =
        """{"media":{"kind":"movie"},"token":"$token","theme":"aurora"}""".replace("\"", "\\\"")

    private class FakeVidly(private val handler: (Request) -> Response) {
        val requests = mutableListOf<Request>()

        fun client(): OkHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                requests += request
                handler(request)
            }
            .build()
    }

    private companion object {
        const val HOST = "https://vidly.pro"
        const val ORIGIN = "https://vidly.pro/"
        const val TOKEN = "my4qwdeu.JKo2e4dSSDul4p_j6tcIF9gO4Q6KYD9Q"

        val TMDB_MOVIE = TmdbRef(id = 550, isSeries = false, imdbId = "tt0137523")
        val TMDB_TV = TmdbRef(id = 1399, isSeries = true, imdbId = "tt0944947")

        fun html(request: Request, body: String): Response = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("fake")
            .body(body.toResponseBody("text/html; charset=utf-8".toMediaType()))
            .build()

        fun text(request: Request, body: String, code: Int = 200): Response = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("fake")
            .body(body.toResponseBody("text/plain; charset=utf-8".toMediaType()))
            .build()
    }
}

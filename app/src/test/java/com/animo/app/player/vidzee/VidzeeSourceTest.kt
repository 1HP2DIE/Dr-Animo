package com.animo.app.player.vidzee

import com.animo.app.data.remote.HttpClientFactory
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.Episode
import com.animo.app.domain.model.StreamContainer
import com.animo.app.domain.model.TmdbRef
import com.animo.app.domain.repo.SourceRequest
import com.animo.app.player.ResolveException
import java.io.IOException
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
 * The HTTP layer is an OkHttp interceptor, so every hop is exercised offline (same pattern as
 * `MovieLinkStreamResolverTest`): no socket, no MockWebServer dependency, and the assertions can
 * inspect the exact request URLs and headers.
 */
class VidzeeSourceTest {

    private fun source(
        fake: FakeVidzee,
        lookup: (SourceRequest) -> TmdbRef? = { TMDB_TV },
    ): VidzeeSource = VidzeeSource(
        client = fake.client(),
        tmdbLookup = { lookup(it) },
        core = { CORE },
        origin = { ORIGIN },
        dispatcher = Dispatchers.Unconfined,
    )

    @Test
    fun `tv resolves season and episode from the title hint and never sends e=1`() {
        val fake = FakeVidzee { req ->
            when (req.url.encodedPath) {
                "/streams/tv/1399/2/5" -> json(
                    req,
                    """{"language":"Auto","url":"https://planetaryodyssey.xyz/tv/tok/bigtits.m3u8","headers":{}}""",
                )
                "/subs/tv/1399/2/5" -> json(req, "[]")
                "/introdb/segments" -> json(req, """{"intro":null,"recap":null,"outro":null}""")
                else -> json(req, """{"error":"Not found"}""", 404)
            }
        }
        val stream = runBlocking {
            source(fake).resolve(tvRequest(title = "S2 · Ep 5", number = 1), AudioTrack.DUB, null)
        }.getOrThrow()

        assertEquals("https://planetaryodyssey.xyz/tv/tok/bigtits.m3u8", stream.masterUrl)
        assertEquals(ORIGIN, stream.referer)
        assertEquals(StreamContainer.HLS, stream.container)
        assertEquals(AudioTrack.DUB, stream.audio)

        val streamCall = fake.requests.first { it.url.encodedPath.startsWith("/streams/tv/") }
        assertEquals("/streams/tv/1399/2/5", streamCall.url.encodedPath)
        assertEquals("peak", streamCall.url.queryParameter("s"))
        assertNull(streamCall.url.queryParameter("e"))
        assertEquals(HttpClientFactory.UA_DESKTOP, streamCall.header("User-Agent"))

        val subsCall = fake.requests.first { it.url.encodedPath.startsWith("/subs/") }
        assertEquals("/subs/tv/1399/2/5", subsCall.url.encodedPath)
        val introCall = fake.requests.first { it.url.encodedPath == "/introdb/segments" }
        assertEquals("tt0944947", introCall.url.queryParameter("imdb_id"))
        assertEquals("2", introCall.url.queryParameter("season"))
        assertEquals("5", introCall.url.queryParameter("episode"))
    }

    @Test
    fun `tv falls back to season 1 and the catalogue episode number without a hint`() {
        val fake = FakeVidzee { req ->
            when (req.url.encodedPath) {
                "/streams/tv/1399/1/3" -> json(
                    req,
                    """{"language":"Auto","url":"https://planetaryodyssey.xyz/tv/tok/bigtits.m3u8","headers":{}}""",
                )
                "/subs/tv/1399/1/3" -> json(req, "[]")
                else -> json(req, """{"error":"Not found"}""", 404)
            }
        }
        val stream = runBlocking {
            source(fake).resolve(tvRequest(title = "", number = 3), AudioTrack.DUB, null)
        }.getOrThrow()
        assertEquals("https://planetaryodyssey.xyz/tv/tok/bigtits.m3u8", stream.masterUrl)
        assertTrue(fake.requests.any { it.url.encodedPath == "/streams/tv/1399/1/3" })
    }

    @Test
    fun `server fallback tries peak then dcloud`() {
        val fake = FakeVidzee { req ->
            when {
                req.url.encodedPath == "/streams/movie/550" && req.url.queryParameter("s") == "peak" ->
                    json(req, """{"error":"Unknown server"}""", 400)
                req.url.encodedPath == "/streams/movie/550" && req.url.queryParameter("s") == "dcloud" ->
                    json(
                        req,
                        """{"language":"Auto","url":"https://cdn2.ngcloud.app/movie/tok/stream.m3u8","headers":{}}""",
                    )
                req.url.encodedPath == "/subs/movie/550" -> json(req, "[]")
                else -> json(req, """{"error":"Not found"}""", 404)
            }
        }
        val stream = runBlocking {
            source(fake, lookup = { TMDB_MOVIE }).resolve(movieRequest(), AudioTrack.DUB, null)
        }.getOrThrow()

        assertEquals("https://cdn2.ngcloud.app/movie/tok/stream.m3u8", stream.masterUrl)
        assertEquals(StreamContainer.HLS, stream.container)
        val tried = fake.requests
            .filter { it.url.encodedPath == "/streams/movie/550" }
            .map { it.url.queryParameter("s") }
        assertEquals(listOf("peak", "dcloud"), tried)
    }

    @Test
    fun `language mismatch skips the server and tries the next`() {
        val fake = FakeVidzee { req ->
            when {
                req.url.encodedPath == "/streams/movie/550" && req.url.queryParameter("s") == "peak" ->
                    json(
                        req,
                        """{"language":"English","url":"https://planetaryodyssey.xyz/movie/tok/en.m3u8","headers":{}}""",
                    )
                req.url.encodedPath == "/streams/movie/550" && req.url.queryParameter("s") == "dcloud" ->
                    json(
                        req,
                        """{"language":"Hindi","url":"https://cdn2.ngcloud.app/movie/tok/hi.m3u8","headers":{}}""",
                    )
                req.url.encodedPath == "/subs/movie/550" -> json(req, "[]")
                else -> json(req, """{"error":"Not found"}""", 404)
            }
        }
        val stream = runBlocking {
            source(fake, lookup = { TMDB_MOVIE }).resolve(movieRequest(), AudioTrack.DUB, "hi")
        }.getOrThrow()

        assertEquals("https://cdn2.ngcloud.app/movie/tok/hi.m3u8", stream.masterUrl)
        assertEquals(AudioTrack.DUB, stream.audio)
        val tried = fake.requests
            .filter { it.url.encodedPath == "/streams/movie/550" }
            .map { it.url.queryParameter("s") }
        assertEquals(listOf("peak", "dcloud"), tried)
    }

    @Test
    fun `every server contradicting the requested language fails as NotFound`() {
        val fake = FakeVidzee { req ->
            if (req.url.encodedPath == "/streams/movie/550") {
                json(
                    req,
                    """{"language":"English","url":"https://planetaryodyssey.xyz/movie/tok/en.m3u8","headers":{}}""",
                )
            } else {
                json(req, "[]")
            }
        }
        val error = runBlocking {
            source(fake, lookup = { TMDB_MOVIE }).resolve(movieRequest(), AudioTrack.DUB, "hi")
        }.exceptionOrNull()
        assertTrue(error is ResolveException.NotFound)
    }

    @Test
    fun `subtitles attach from the subs endpoint and respect a stream user agent`() {
        val fake = FakeVidzee { req ->
            when (req.url.encodedPath) {
                "/streams/movie/550" -> json(
                    req,
                    """{"language":"Auto","url":"https://planetaryodyssey.xyz/movie/tok/bigtits.m3u8","headers":{"User-Agent":"VidZeePlayer/1.0"}}""",
                )
                "/subs/movie/550" -> json(
                    req,
                    """[
                      {"label":"English","file":"https://rezesubs.com/subs/movie/en.vtt"},
                      {"label":"English","file":"https://rezesubs.com/subs/movie/en.vtt"},
                      {"label":"Hindi","file":"https://rezesubs.com/subs/movie/hi.vtt"}
                    ]""",
                )
                else -> json(req, """{"error":"Not found"}""", 404)
            }
        }
        val stream = runBlocking {
            source(fake, lookup = { TMDB_MOVIE }).resolve(movieRequest(), AudioTrack.DUB, null)
        }.getOrThrow()

        assertEquals("VidZeePlayer/1.0", stream.userAgent)
        assertEquals(2, stream.subtitles.size)
        assertEquals("https://rezesubs.com/subs/movie/en.vtt", stream.subtitles[0].url)
        assertEquals("English", stream.subtitles[0].label)
        assertEquals("en", stream.subtitles[0].language)
        assertEquals("hi", stream.subtitles[1].language)
    }

    @Test
    fun `a failing subs endpoint does not fail the resolve`() {
        val fake = FakeVidzee { req ->
            when (req.url.encodedPath) {
                "/streams/movie/550" -> json(
                    req,
                    """{"language":"Auto","url":"https://planetaryodyssey.xyz/movie/tok/bigtits.m3u8","headers":{}}""",
                )
                else -> json(req, """{"error":"Not found"}""", 404)
            }
        }
        val stream = runBlocking {
            source(fake, lookup = { TMDB_MOVIE }).resolve(movieRequest(), AudioTrack.DUB, null)
        }.getOrThrow()
        assertTrue(stream.subtitles.isEmpty())
    }

    @Test
    fun `languages map the server language names to the repo vocabulary`() {
        val fake = FakeVidzee { req ->
            when (req.url.encodedPath) {
                "/streams/languages/tv/1399/2/5" -> json(req, """{"languages":["Hindi","English"]}""")
                else -> json(req, """{"error":"Not found"}""", 404)
            }
        }
        val langs = runBlocking { source(fake).languages(tvRequest(title = "S2 · Ep 5", number = 1)) }
        assertEquals(listOf("hi", "en"), langs.map { it.id })
        assertEquals(listOf("Hindi", "English"), langs.map { it.label })
        assertEquals(listOf(AudioTrack.DUB, AudioTrack.DUB), langs.map { it.audio })
    }

    @Test
    fun `languages returns empty on error`() {
        val fake = FakeVidzee { req -> json(req, """{"error":"Not found"}""", 404) }
        val langs = runBlocking { source(fake).languages(tvRequest(title = "S2 · Ep 5", number = 1)) }
        assertTrue(langs.isEmpty())
    }

    @Test
    fun `404 maps to NotFound, 403 to Blocked and io to Network`() {
        val notFound = FakeVidzee { req -> json(req, """{"error":"Not found"}""", 404) }
        val nf = runBlocking {
            source(notFound, lookup = { TMDB_MOVIE }).resolve(movieRequest(), AudioTrack.DUB, null)
        }.exceptionOrNull()
        assertTrue(nf is ResolveException.NotFound)

        val blocked = FakeVidzee { req -> json(req, "forbidden", 403) }
        val b = runBlocking {
            source(blocked, lookup = { TMDB_MOVIE }).resolve(movieRequest(), AudioTrack.DUB, null)
        }.exceptionOrNull()
        assertTrue(b is ResolveException.Blocked)

        val broken = FakeVidzee { throw IOException("connection reset") }
        val io = runBlocking {
            source(broken, lookup = { TMDB_MOVIE }).resolve(movieRequest(), AudioTrack.DUB, null)
        }.exceptionOrNull()
        assertTrue(io is ResolveException.Network)
    }

    @Test
    fun `missing tmdb ref fails as NotFound without any request`() {
        val fake = FakeVidzee { req -> json(req, "{}") }
        val error = runBlocking {
            source(fake, lookup = { null }).resolve(movieRequest(), AudioTrack.DUB, null)
        }.exceptionOrNull()
        assertTrue(error is ResolveException.NotFound)
        assertTrue(fake.requests.isEmpty())
    }

    private fun tvRequest(title: String, number: Int): SourceRequest = SourceRequest(
        episode = Episode(id = 1L, animeId = 1, number = number, title = title),
        anilistId = null,
        titles = listOf("Game of Thrones"),
        year = 2011,
        isSeries = true,
    )

    private fun movieRequest(): SourceRequest = SourceRequest(
        episode = Episode(id = 2L, animeId = 2, number = 1, title = ""),
        anilistId = null,
        titles = listOf("Fight Club"),
        year = 1999,
        isSeries = false,
    )

    /** Returns synthetic responses without touching the network. */
    private class FakeVidzee(private val handler: (Request) -> Response) {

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
        const val CORE = "https://core.vidzee.wtf"
        const val ORIGIN = "https://player.vidzee.wtf/"

        val TMDB_TV = TmdbRef(id = 1399, isSeries = true, imdbId = "tt0944947")
        val TMDB_MOVIE = TmdbRef(id = 550, isSeries = false)

        fun json(request: Request, body: String, code: Int = 200): Response = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("fake")
            .body(body.toResponseBody("application/json; charset=utf-8".toMediaType()))
            .build()
    }
}

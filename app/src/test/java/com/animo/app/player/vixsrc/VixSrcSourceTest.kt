package com.animo.app.player.vixsrc

import com.animo.app.data.remote.HttpClientFactory
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.Episode
import com.animo.app.domain.model.StreamContainer
import com.animo.app.domain.model.TmdbRef
import com.animo.app.domain.repo.SourceRequest
import com.animo.app.player.ResolveException
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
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
 * Offline source-level tests: every hop (API JSON, embed HTML, HLS master) goes through one OkHttp
 * interceptor, so the exact request URLs and headers are asserted with no socket.
 */
class VixSrcSourceTest {

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("vixsrc/$name")) { "missing fixture $name" }
            .bufferedReader()
            .use { it.readText() }

    private fun source(
        fake: FakeVix,
        lookup: suspend (SourceRequest) -> TmdbRef? = { TMDB_MOVIE },
    ): VixSrcSource = VixSrcSource(
        client = fake.client(),
        tmdbLookup = lookup,
        host = { HOST },
        dispatcher = Dispatchers.Unconfined,
    )

    private fun happyRoutes(
        apiFixture: String = "api_movie_550.json",
        embedPath: String = "/embed/170060",
        playlistBody: String = fixture("playlist_170060.m3u8"),
    ): FakeVix = FakeVix { req ->
        when {
            req.url.encodedPath.startsWith("/api/") -> text(req, fixture(apiFixture))
            req.url.encodedPath == embedPath -> html(req, fixture("embed_movie_170060.html"))
            req.url.encodedPath == "/playlist/170060" -> Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("fake")
                .body(playlistBody.toResponseBody("application/vnd.apple.mpegurl".toMediaType()))
                .build()
            else -> text(req, """{"error":"Not found"}""", 404)
        }
    }

    @Test
    fun `movie resolves through api then embed then the hls master`() {
        val fake = happyRoutes()
        var lookups = 0
        val stream = runBlocking {
            source(fake, lookup = { lookups++; TMDB_MOVIE })
                .resolve(movieRequest(tmdbId = 550), AudioTrack.DUB, "en")
        }.getOrThrow()

        assertEquals(
            "https://vixsrc.to/playlist/170060?cf=1&token=2f09064fee90075c2948f5ff5b5083ce&expires=1803491489",
            stream.masterUrl,
        )
        assertEquals("$HOST/", stream.referer)
        assertEquals(HttpClientFactory.UA_DESKTOP, stream.userAgent)
        assertEquals(StreamContainer.HLS, stream.container)
        assertEquals(AudioTrack.DUB, stream.audio)
        assertEquals("eng", stream.preferredAudioLanguage)
        assertEquals(0, lookups)

        val api = fake.requests.first { it.url.encodedPath == "/api/movie/550" }
        assertEquals("application/json", api.header("Accept"))

        val embed = fake.requests.first { it.url.encodedPath == "/embed/170060" }
        assertEquals("$HOST/", embed.header("Referer"))
        assertEquals("text/html", embed.header("Accept"))
        assertEquals("71c4ee7a5169a988d810243085c690c8", embed.url.queryParameter("token"))
        assertEquals("vixsrc", embed.url.queryParameter("skin"))

        val playlist = fake.requests.first { it.url.encodedPath == "/playlist/170060" }
        assertEquals("$HOST/", playlist.header("Referer"))
        assertEquals("1", playlist.url.queryParameter("cf"))
        assertEquals("2f09064fee90075c2948f5ff5b5083ce", playlist.url.queryParameter("token"))
        assertEquals("1803491489", playlist.url.queryParameter("expires"))
        assertNull(playlist.url.queryParameter("asn"))
        assertNull(playlist.url.queryParameter("h"))
    }

    @Test
    fun `tv resolves season and episode from the title hint`() {
        val fake = happyRoutes(apiFixture = "api_tv_1399_2_5.json", embedPath = "/embed/629750")
        val stream = runBlocking {
            source(fake).resolve(tvRequest(title = "S2 · Ep 5 · The Ghost of Harrenhal", number = 1), AudioTrack.SUB, null)
        }.getOrThrow()

        assertTrue(stream.masterUrl.contains("/playlist/170060"))
        val api = fake.requests.first { it.url.encodedPath.startsWith("/api/") }
        assertEquals("/api/tv/1399/2/5", api.url.encodedPath)
        assertTrue(fake.requests.any { it.url.encodedPath == "/embed/629750" })
        // No language id requested: the playlist default stays in charge.
        assertNull(stream.preferredAudioLanguage)
        assertEquals(AudioTrack.SUB, stream.audio)
    }

    @Test
    fun `tv falls back to season 1 and the catalogue episode number without a hint`() {
        val fake = happyRoutes(apiFixture = "api_tv_1399_2_5.json", embedPath = "/embed/629750")
        runBlocking {
            source(fake).resolve(tvRequest(title = "", number = 3), AudioTrack.SUB, null)
        }.getOrThrow()
        assertTrue(fake.requests.any { it.url.encodedPath == "/api/tv/1399/1/3" })
    }

    @Test
    fun `tmdb lookup is used when the row carries no tmdb id`() {
        val fake = happyRoutes()
        val stream = runBlocking {
            source(fake, lookup = { TMDB_MOVIE }).resolve(movieRequest(tmdbId = null), AudioTrack.SUB, null)
        }.getOrThrow()
        assertTrue(stream.masterUrl.contains("token="))
    }

    @Test
    fun `missing tmdb id fails as NotFound without any request`() {
        val fake = happyRoutes()
        val error = runBlocking {
            source(fake, lookup = { null }).resolve(movieRequest(tmdbId = null), AudioTrack.SUB, null)
        }.exceptionOrNull()
        assertTrue(error is ResolveException.NotFound)
        assertTrue(fake.requests.isEmpty())
    }

    @Test
    fun `second server is tried when the active stream playlist fails`() {
        val fake = FakeVix { req ->
            when {
                req.url.encodedPath == "/api/movie/550" -> text(req, fixture("api_movie_550.json"))
                req.url.encodedPath == "/embed/170060" -> html(req, fixture("embed_movie_170060.html"))
                req.url.encodedPath == "/playlist/170060" && req.url.queryParameter("cf") == "1" ->
                    text(req, "forbidden", 403)
                req.url.encodedPath == "/playlist/170060" ->
                    text(req, fixture("playlist_170060.m3u8"))
                else -> text(req, "{}", 404)
            }
        }
        val stream = runBlocking {
            source(fake).resolve(movieRequest(tmdbId = 550), AudioTrack.SUB, null)
        }.getOrThrow()

        assertTrue(stream.masterUrl.contains("cf=0"))
        val tried = fake.requests
            .filter { it.url.encodedPath == "/playlist/170060" }
            .map { it.url.queryParameter("cf") }
        assertEquals(listOf("1", "0"), tried)
    }

    @Test
    fun `embed page without playlist config fails as Parse`() {
        val fake = FakeVix { req ->
            when (req.url.encodedPath) {
                "/api/movie/550" -> text(req, fixture("api_movie_550.json"))
                else -> html(req, "<html><body>nothing</body></html>")
            }
        }
        val error = runBlocking {
            source(fake).resolve(movieRequest(tmdbId = 550), AudioTrack.SUB, null)
        }.exceptionOrNull()
        assertTrue(error is ResolveException.Parse)
    }

    @Test
    fun `404 maps to NotFound, 403 to Blocked and io to Network`() {
        val notFound = FakeVix { req -> text(req, "not found", 404) }
        val nf = runBlocking {
            source(notFound).resolve(movieRequest(tmdbId = 550), AudioTrack.SUB, null)
        }.exceptionOrNull()
        assertTrue(nf is ResolveException.NotFound)

        val blocked = FakeVix { req -> text(req, "forbidden", 403) }
        val b = runBlocking {
            source(blocked).resolve(movieRequest(tmdbId = 550), AudioTrack.SUB, null)
        }.exceptionOrNull()
        assertTrue(b is ResolveException.Blocked)

        val broken = FakeVix { throw IOException("connection reset") }
        val io = runBlocking {
            source(broken).resolve(movieRequest(tmdbId = 550), AudioTrack.SUB, null)
        }.exceptionOrNull()
        assertTrue(io is ResolveException.Network)
    }

    @Test
    fun `languages come from the hls audio renditions and resolve reuses the cached chain`() {
        val fake = happyRoutes()
        val src = source(fake)

        val languages = runBlocking { src.languages(movieRequest(tmdbId = 550)) }
        assertEquals(listOf("it", "en"), languages.map { it.id })
        assertEquals(listOf("Italian", "English"), languages.map { it.label })
        val afterProbe = fake.requests.size
        assertTrue(afterProbe >= 3)

        val stream = runBlocking { src.resolve(movieRequest(tmdbId = 550), AudioTrack.DUB, "it") }.getOrThrow()
        assertEquals(afterProbe, fake.requests.size)
        assertEquals("ita", stream.preferredAudioLanguage)
        assertEquals(AudioTrack.DUB, stream.audio)
    }

    @Test
    fun `languages returns Auto when the playlist has no audio renditions`() {
        val barePlaylist = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1200000\nhttps://vixsrc.to/v.m3u8\n"
        val fake = happyRoutes(playlistBody = barePlaylist)
        val languages = runBlocking { source(fake).languages(movieRequest(tmdbId = 550)) }
        assertEquals(listOf("auto"), languages.map { it.id })

        val stream = runBlocking {
            source(happyRoutes(playlistBody = barePlaylist))
                .resolve(movieRequest(tmdbId = 550), AudioTrack.DUB, "auto")
        }.getOrThrow()
        assertNull(stream.preferredAudioLanguage)
        assertEquals(AudioTrack.DUB, stream.audio)
    }

    @Test
    fun `languages returns empty on any failure`() {
        val fake = FakeVix { req -> text(req, "not found", 404) }
        val languages = runBlocking { source(fake).languages(movieRequest(tmdbId = 550)) }
        assertTrue(languages.isEmpty())
    }

    private fun movieRequest(tmdbId: Int?): SourceRequest = SourceRequest(
        episode = Episode(id = 2L, animeId = 2, number = 1, title = "139 min"),
        anilistId = null,
        titles = listOf("Fight Club"),
        year = 1999,
        isSeries = false,
        tmdbId = tmdbId,
    )

    private fun tvRequest(title: String, number: Int): SourceRequest = SourceRequest(
        episode = Episode(id = 1L, animeId = 1, number = number, title = title),
        anilistId = null,
        titles = listOf("Game of Thrones"),
        year = 2011,
        isSeries = true,
        tmdbId = 1399,
    )

    private class FakeVix(private val handler: (Request) -> Response) {

        val requests = CopyOnWriteArrayList<Request>()

        fun client(): OkHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                requests += request
                handler(request)
            }
            .build()
    }

    private companion object {
        const val HOST = "https://vixsrc.test"

        val TMDB_MOVIE = TmdbRef(id = 550, isSeries = false, imdbId = "tt0137523")

        fun text(request: Request, body: String, code: Int = 200): Response = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("fake")
            .body(body.toResponseBody("application/json; charset=utf-8".toMediaType()))
            .build()

        fun html(request: Request, body: String, code: Int = 200): Response = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("fake")
            .body(body.toResponseBody("text/html; charset=utf-8".toMediaType()))
            .build()
    }
}

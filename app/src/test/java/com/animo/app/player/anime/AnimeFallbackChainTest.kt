package com.animo.app.player.anime

import com.animo.app.data.repo.StreamRepositoryImpl
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.Episode
import com.animo.app.domain.model.PlayableStream
import com.animo.app.domain.model.StreamServer
import com.animo.app.player.ResolveException
import com.animo.app.player.StreamResolver
import java.io.File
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

/** Priority order of the anime fallback chain: ReAnime → AnimEgg → AniZone. */
class AnimeFallbackChainTest {

    private fun fixture(path: String): String = File("src/test/resources/$path").readText()

    private val animeEggSearch = fixture("animegg/search.json")
    private val animeEggSeries = fixture("animegg/series.html")
    private val animeEggWatch = fixture("animegg/watch.html")
    private val animeEggEmbed = fixture("animegg/embed.html")
    private val aniZoneSearch = fixture("anizone/search.html")
    private val aniZoneEpisode = fixture("anizone/episode.html")
    private val aniZoneMaster = fixture("anizone/master.m3u8")

    private class FakeNet(
        private val handler: (Request) -> Response,
    ) {
        private val recorded = mutableListOf<String>()

        val requests: List<String> get() = recorded

        fun client(): OkHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                recorded += request.url.toString()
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

    /** ReAnime always misses; AnimEgg and AniZone can be enabled/disabled per test. */
    private fun fake(animeEgg: Boolean, aniZone: Boolean): FakeNet = FakeNet { request ->
        val url = request.url.toString()
        val path = request.url.encodedPath
        when {
            url.startsWith("https://reanime.example/api/v1/search") ->
                response(request, """{"results":[]}""")
            animeEgg && path == "/search/auto/" -> response(request, animeEggSearch)
            animeEgg && path == "/series/sousou-no-frieren" -> response(request, animeEggSeries)
            animeEgg && path == "/sousou-no-frieren-episode-1" -> response(request, animeEggWatch)
            animeEgg && (path == "/embed/131519" || path == "/embed/131769") ->
                response(request, animeEggEmbed)
            aniZone && path == "/anime" -> response(request, aniZoneSearch)
            aniZone && url == "https://anizone.example/anime/mdkytdqp/1" -> response(request, aniZoneEpisode)
            aniZone && url.startsWith("https://cdn.example/") && url.endsWith("/master.m3u8") ->
                response(request, aniZoneMaster)
            else -> response(request, "not found", code = 404)
        }
    }

    private object FailingResolver : StreamResolver {
        override suspend fun resolve(embedUrl: String, audio: AudioTrack): Result<PlayableStream> =
            Result.failure(ResolveException.Dead("fake primary is down"))
    }

    private fun repository(
        net: FakeNet,
        reAnime: Boolean = true,
        animeEgg: Boolean = true,
        aniZone: Boolean = true,
    ) = StreamRepositoryImpl(
        resolverProvider = { FailingResolver },
        alternative = null,
        anilistIdOf = { null },
        animeTitlesOf = { listOf("Sousou no Frieren") },
        animeYearOf = { 2023 },
        fallbacks = AnimeFallbackChain.sources(
            client = net.client(),
            log = {},
            reAnimeBase = if (reAnime) "https://reanime.example" else null,
            reAnimePlayer = if (reAnime) "https://flix.example" else null,
            animeEggHost = if (animeEgg) "https://animegg.example" else null,
            aniZoneHost = if (aniZone) "https://anizone.example" else null,
        ),
        probeTimeoutMs = 5_000L,
    )

    private val episode = Episode(
        id = 9L,
        animeId = 1,
        number = 1,
        subUrl = "https://primary.example/sub/1",
    )

    @Test
    fun `chain sources are ordered ReAnime then AnimEgg then AniZone`() {
        val sources = AnimeFallbackChain.sources(
            client = OkHttpClient(),
            reAnimeBase = "https://reanime.example",
            reAnimePlayer = "https://flix.example",
            animeEggHost = "https://animegg.example",
            aniZoneHost = "https://anizone.example",
        )
        assertEquals(
            listOf(StreamServer.REANIME, StreamServer.ANIMEGG, StreamServer.ANIZONE),
            sources.map { it.server },
        )
    }

    @Test
    fun `missing slots shorten the chain without changing the order`() {
        val client = OkHttpClient()
        assertEquals(
            listOf(StreamServer.ANIMEGG),
            AnimeFallbackChain.sources(
                client,
                reAnimeBase = null,
                animeEggHost = "https://animegg.example",
                aniZoneHost = null,
            ).map { it.server },
        )
        assertEquals(
            listOf(StreamServer.ANIZONE),
            AnimeFallbackChain.sources(
                client,
                reAnimeBase = "https://reanime.example",
                reAnimePlayer = null,
                animeEggHost = null,
                aniZoneHost = "https://anizone.example",
            ).map { it.server },
        )
        assertTrue(
            AnimeFallbackChain.sources(
                client,
                reAnimeBase = null,
                reAnimePlayer = null,
                animeEggHost = null,
                aniZoneHost = null,
            ).isEmpty(),
        )
    }

    @Test
    fun `ReAnime is tried before AnimEgg and AniZone when it fails`() = runBlocking {
        val net = fake(animeEgg = true, aniZone = true)
        val stream = repository(net).resolve(1, episode, AudioTrack.SUB, null, null).getOrThrow()

        assertEquals(StreamServer.ANIMEGG, stream.server)
        assertEquals("https://cdn.example/play/3/video.mp4?for=1", stream.masterUrl)
        val reAnimeFirst = net.requests.indexOfFirst { it.startsWith("https://reanime.example/") }
        val animeEggFirst = net.requests.indexOfFirst { it.startsWith("https://animegg.example/") }
        assertTrue(reAnimeFirst >= 0 && animeEggFirst > reAnimeFirst)
        assertTrue(net.requests.none { it.startsWith("https://anizone.example/") })
    }

    @Test
    fun `AniZone answers when ReAnime and AnimEgg both fail`() = runBlocking {
        val net = fake(animeEgg = false, aniZone = true)
        val stream = repository(net, animeEgg = true, aniZone = true).resolve(1, episode, AudioTrack.SUB, null, null)
            .getOrThrow()

        assertEquals(StreamServer.ANIZONE, stream.server)
        assertEquals("https://cdn.example/a7305a5d-5bc8-4944-843a-f8675561b940/master.m3u8", stream.masterUrl)
        val reAnimeFirst = net.requests.indexOfFirst { it.startsWith("https://reanime.example/") }
        val animeEggFirst = net.requests.indexOfFirst { it.startsWith("https://animegg.example/") }
        val aniZoneFirst = net.requests.indexOfFirst { it.startsWith("https://anizone.example/") }
        assertTrue(reAnimeFirst in 0 until animeEggFirst)
        assertTrue(animeEggFirst < aniZoneFirst)
    }

    @Test
    fun `the whole chain failing returns a failure rather than throwing`() = runBlocking {
        val net = fake(animeEgg = false, aniZone = false)
        val result = repository(net, reAnime = true, animeEgg = true, aniZone = true)
            .resolve(1, episode, AudioTrack.SUB, null, null)
        assertTrue(result.isFailure)
        assertTrue(net.requests.any { it.startsWith("https://reanime.example/") })
    }

    @Test
    fun `fallback request carries the row titles and year into each source`() = runBlocking {
        val net = fake(animeEgg = true, aniZone = false)
        repository(net, reAnime = false, animeEgg = true, aniZone = false)
            .resolve(1, episode, AudioTrack.SUB, null, null)
            .getOrThrow()
        val search = net.requests.first { it.startsWith("https://animegg.example/search/auto/") }
        assertTrue(search.contains("q=Sousou%20no%20Frieren"))
    }
}

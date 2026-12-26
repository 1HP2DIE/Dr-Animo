package com.animo.app.data.repo

import com.animo.app.data.remote.provider.cinemeta.CinemetaMeta
import com.animo.app.data.remote.provider.cinemeta.CinemetaWire
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.CatalogIds
import com.animo.app.domain.model.Episode
import com.animo.app.domain.model.PlayableStream
import com.animo.app.domain.model.ServerLanguage
import com.animo.app.domain.model.StreamContainer
import com.animo.app.domain.model.StreamServer
import com.animo.app.domain.repo.FallbackStreamSource
import com.animo.app.domain.repo.SourceRequest
import com.animo.app.player.ResolveException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemetaStreamRepositoryTest {

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("cinemeta/$name")) { "missing fixture $name" }
            .bufferedReader()
            .use { it.readText() }

    private val movieMeta: CinemetaMeta = CinemetaWire.parseMeta(fixture("meta_movie_550.json"))!!
    private val seriesMeta: CinemetaMeta = CinemetaWire.parseMeta(fixture("meta_series_66732.json"))!!

    private val movieId = CatalogIds.forCinemetaKey("movie/tt0137523")
    private val seriesId = CatalogIds.forCinemetaKey("series/tt4574334")

    private class FakeSource(
        override val server: StreamServer,
        private val languages: List<ServerLanguage> = listOf(
            ServerLanguage(id = "auto", label = "Auto", audio = AudioTrack.SUB),
        ),
        private val result: (SourceRequest, AudioTrack, String?) -> Result<PlayableStream> = { _, audio, _ ->
            Result.success(
                PlayableStream(
                    masterUrl = "https://cdn.test/${server.name.lowercase()}/master.m3u8",
                    referer = "https://origin.test/",
                    userAgent = "UA",
                    audio = audio,
                    container = StreamContainer.HLS,
                ),
            )
        },
    ) : FallbackStreamSource {
        val requests = mutableListOf<SourceRequest>()

        override suspend fun languages(request: SourceRequest): List<ServerLanguage> = languages

        override suspend fun resolve(
            request: SourceRequest,
            audio: AudioTrack,
            languageId: String?,
        ): Result<PlayableStream> {
            requests += request
            return result(request, audio, languageId)
        }
    }

    private fun repository(
        fallbacks: List<FallbackStreamSource>,
        meta: CinemetaMeta? = movieMeta,
        isSeries: Boolean = false,
    ): CinemetaStreamRepository = CinemetaStreamRepository(
        fallbacks = fallbacks,
        rowOf = { id ->
            when (id) {
                movieId -> CinemetaStreamRepository.CinemetaRow(
                    title = "Fight Club",
                    year = 1999,
                    isSeries = false,
                    tmdbId = 550,
                    imdbId = "tt0137523",
                    originUrl = "movie/tt0137523",
                )
                seriesId -> CinemetaStreamRepository.CinemetaRow(
                    title = "Stranger Things",
                    year = 2016,
                    isSeries = true,
                    tmdbId = 66732,
                    imdbId = "tt4574334",
                    originUrl = "series/tt4574334",
                )
                else -> null
            }
        },
        metaOf = { _, _ -> meta },
    )

    @Test
    fun `a film becomes one playable episode`() {
        val result = runBlocking { repository(emptyList()).episodes(movieId, "movie/tt0137523") }
        val episodes = result.getOrThrow()
        assertEquals(1, episodes.size)
        assertEquals(1, episodes[0].number)
        assertEquals("139 min", episodes[0].title)
        assertEquals(CinemetaIds.episodeId(movieId, 1), episodes[0].id)
    }

    @Test
    fun `a series becomes one episode per video with season and episode in the title`() {
        val result = runBlocking {
            repository(emptyList(), meta = seriesMeta).episodes(seriesId, "series/tt4574334")
        }
        val episodes = result.getOrThrow()
        assertEquals(3, episodes.size)
        assertEquals(listOf(1, 2, 3), episodes.map { it.number })
        assertTrue(episodes[0].title.startsWith("S1 · Ep 1"))
        assertTrue(episodes[1].title.startsWith("S1 · Ep 2"))
        assertEquals(CinemetaIds.episodeId(seriesId, 1), episodes[0].id)
    }

    @Test
    fun `resolve fills the tmdb id and imdb id into the source request`() {
        val source = FakeSource(StreamServer.VIDLY)
        val episode = Episode(id = 1L, animeId = movieId, number = 1, title = "139 min")
        val stream = runBlocking {
            repository(listOf(source)).resolve(movieId, episode, AudioTrack.SUB)
        }.getOrThrow()

        assertEquals(StreamServer.VIDLY, stream.server)
        assertEquals("https://cdn.test/vidly/master.m3u8", stream.masterUrl)
        val request = source.requests.single()
        assertEquals(550, request.tmdbId)
        assertEquals("tt0137523", request.imdbId)
        assertEquals(false, request.isSeries)
        assertEquals(listOf("Fight Club"), request.titles)
        assertEquals(1999, request.year)
    }

    @Test
    fun `resolve walks the fallback order and returns the first success`() {
        val failing = FakeSource(
            server = StreamServer.VIDZEE,
            result = { _, _, _ -> Result.failure(ResolveException.NotFound("no stream")) },
        )
        val working = FakeSource(StreamServer.VIDNEST)
        val episode = Episode(id = 1L, animeId = movieId, number = 1, title = "")
        val stream = runBlocking {
            repository(listOf(failing, working)).resolve(movieId, episode, AudioTrack.SUB)
        }.getOrThrow()

        assertEquals(StreamServer.VIDNEST, stream.server)
        assertEquals(1, failing.requests.size)
        assertEquals(1, working.requests.size)
    }

    @Test
    fun `an explicit server is tried first`() {
        val first = FakeSource(StreamServer.VIDZEE)
        val second = FakeSource(StreamServer.VIDNEST)
        val episode = Episode(id = 1L, animeId = movieId, number = 1, title = "")
        val stream = runBlocking {
            repository(listOf(first, second)).resolve(movieId, episode, AudioTrack.SUB, StreamServer.VIDNEST, null)
        }.getOrThrow()

        assertEquals(StreamServer.VIDNEST, stream.server)
        assertTrue(first.requests.isEmpty())
        assertEquals(1, second.requests.size)
    }

    @Test
    fun `serverOptions probes every fallback and reports reachability`() {
        val reachable = FakeSource(StreamServer.VIDLY)
        val dead = FakeSource(StreamServer.VIDZEE, languages = emptyList())
        val episode = Episode(id = 1L, animeId = movieId, number = 1, title = "")
        val options = runBlocking { repository(listOf(reachable, dead)).serverOptions(movieId, episode) }

        assertEquals(listOf(StreamServer.VIDLY, StreamServer.VIDZEE), options.map { it.server })
        assertTrue(options[0].reachable)
        assertTrue(options[0].isUsable)
        assertTrue(!options[1].reachable)
    }

    @Test
    fun `a non-cinemeta id is rejected`() {
        val episode = Episode(id = 1L, animeId = 1, number = 1, title = "")
        val result = runBlocking { repository(emptyList()).resolve(1, episode, AudioTrack.SUB) }
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun `episode ids stay inside the cinemeta block and clear of other bands`() {
        val id = CinemetaIds.episodeId(seriesId, 5)
        assertTrue(id < 0)
        assertTrue(CatalogIds.isCinemeta(seriesId))
        assertTrue(!CatalogIds.isMovieLink(seriesId))
        assertTrue(!CatalogIds.isHindi(seriesId))
        assertNotNull(CinemetaIds.episodeId(movieId, 1))
    }
}

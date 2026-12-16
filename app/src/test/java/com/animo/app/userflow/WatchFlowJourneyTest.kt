package com.animo.app.userflow

import com.animo.app.data.hindi.HindiIds
import com.animo.app.data.repo.RoutingStreamRepository
import com.animo.app.data.repo.StreamRepositoryImpl
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.CatalogIds
import com.animo.app.domain.model.Episode
import com.animo.app.domain.model.PlayableStream
import com.animo.app.domain.model.StreamServer
import com.animo.app.domain.repo.AlternativeStreamSource
import com.animo.app.domain.repo.EpisodeProgress
import com.animo.app.player.AltStreamAudio
import com.animo.app.player.ResolveException
import com.animo.app.player.StreamResolver
import com.animo.app.ui.common.pickAudio
import com.animo.app.ui.common.supportsAudio
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Journey 2 — watch a show.
 *
 * Home → detail (episode backfill) → pick an episode → SUB/DUB → resolve through the real routing
 * repository → progress is saved → Continue Watching and History show it → resume point survives an
 * audio switch.
 */
class WatchFlowJourneyTest {

    private val animeId = 1001
    private val ep1Id = 900_001L
    private val ep2Id = 900_002L
    private val duration = 1_440_000L

    private fun catalogue(): InMemoryCatalogue {
        val catalogue = InMemoryCatalogue()
        catalogue.ingestDto(
            animeDto(
                id = animeId,
                title = "Frieren: Beyond Journey's End",
                alternative = "Sousou no Frieren",
                status = "Currently Airing",
                episodes = "2",
                year = 2023,
                score = "9.30",
                isSub = 2,
                isDub = 2,
                genres = listOf("Adventure", "Fantasy"),
            ),
        )
        catalogue.ingestEpisodeDtos(
            animeId,
            listOf(
                episodeDto(ep1Id, number = 1, title = "The Journey's End", animeId = animeId),
                episodeDto(ep2Id, number = 2, title = "The Hero's Funeral", animeId = animeId, dub = null),
            ),
        )
        return catalogue
    }

    private class RecordingResolver(
        var answer: suspend (String, AudioTrack) -> Result<PlayableStream> = { url, audio ->
            Result.success(
                testStream(
                    masterUrl = "https://cdn.invalid/${url.substringAfterLast('/')}-${audio.name.lowercase()}.m3u8",
                    audio = audio,
                ),
            )
        },
    ) : StreamResolver {
        val calls = mutableListOf<Pair<String, AudioTrack>>()

        override suspend fun resolve(embedUrl: String, audio: AudioTrack): Result<PlayableStream> {
            calls += embedUrl to audio
            return answer(embedUrl, audio)
        }
    }

    private class FakeAlternative(
        var result: Result<PlayableStream>,
        val tracks: List<AltStreamAudio> = emptyList(),
    ) : AlternativeStreamSource {
        val calls = mutableListOf<Pair<String, String?>>()
        var lastLanguage: String? = null

        override suspend fun resolve(
            anilistId: String,
            episode: Episode,
            audio: AudioTrack,
            languageId: String?,
            seasonHint: Int?,
            year: Int?,
        ): Result<PlayableStream> {
            calls += anilistId to languageId
            lastLanguage = languageId
            return result
        }

        override suspend fun languages(
            anilistId: String,
            episode: Episode,
            seasonHint: Int?,
            year: Int?,
        ): List<AltStreamAudio> = tracks
    }

    // ---------------------------------------------------------------- home -> detail

    @Test
    fun `opening a title from home backfills its episode list`() = runBlocking {
        val catalogue = InMemoryCatalogue()
        // Home's shelf is the first thing a viewer sees.
        catalogue.ingestDto(
            animeDto(
                id = animeId,
                title = "Frieren: Beyond Journey's End",
                status = "Currently Airing",
                episodes = "2",
                isSub = 2,
                isDub = 2,
            ),
        )
        val home = catalogue.observeRecentOriginal(24).first()
        assertEquals(listOf("Frieren: Beyond Journey's End"), home.map { it.title })

        val detail = catalogue.observeAnime(animeId).first()
        assertNotNull(detail)
        assertEquals("Frieren: Beyond Journey's End", detail!!.title)
        assertTrue(detail.hasSub)
        assertTrue(detail.hasDub)

        // Opening the detail screen triggers ensureEpisodes and its rows appear sorted.
        catalogue.ingestEpisodeDtos(
            animeId,
            listOf(
                episodeDto(ep2Id, number = 2, title = "The Hero's Funeral", animeId = animeId, dub = null),
                episodeDto(ep1Id, number = 1, title = "The Journey's End", animeId = animeId),
            ),
        )
        assertTrue(catalogue.ensureEpisodes(animeId).isSuccess)
        assertEquals(listOf(animeId), catalogue.ensureCalls)

        val episodes = catalogue.observeEpisodes(animeId).first()
        assertEquals(listOf(1, 2), episodes.map { it.number })
        assertEquals(listOf("The Journey's End", "The Hero's Funeral"), episodes.map { it.title })
        assertTrue(episodes[0].supportsAudio(AudioTrack.SUB))
        assertTrue(episodes[0].supportsAudio(AudioTrack.DUB))
        // Episode 2 has no dub URL: the DUB choice must fall back to SUB for it.
        assertFalse(episodes[1].supportsAudio(AudioTrack.DUB))
        assertEquals(AudioTrack.DUB, episodes[0].pickAudio(AudioTrack.DUB))
        assertEquals(AudioTrack.SUB, episodes[1].pickAudio(AudioTrack.DUB))
    }

    // ---------------------------------------------------------------- SUB / DUB + routing

    @Test
    fun `sub and dub resolve their own embeds and an audio switch keeps the resume point`() = runBlocking {
        val catalogue = catalogue()
        val episodes = catalogue.observeEpisodes(animeId).first()
        val episode = episodes.first()

        val resolver = RecordingResolver()
        val original = StreamRepositoryImpl(
            resolverProvider = { resolver },
            anilistIdOf = { "154587" },
            animeTitlesOf = { listOf("Frieren: Beyond Journey's End", "Sousou no Frieren") },
            animeYearOf = { 2023 },
        )
        val hindi = RecordingStreamRepository("hindi")
        val movieLink = RecordingStreamRepository("movielink")
        val routing = RoutingStreamRepository(original, hindi = { hindi }, movieLink = { movieLink })

        val sub = routing.resolve(animeId, episode, AudioTrack.SUB).getOrThrow()
        assertEquals("https://primary.invalid/sub/1", resolver.calls.single().first)
        assertEquals(AudioTrack.SUB, resolver.calls.single().second)
        assertEquals("https://cdn.invalid/1-sub.m3u8", sub.masterUrl)
        assertEquals(StreamServer.PRIMARY, sub.server)

        // Switching to DUB resolves the dub embed and does not touch the other catalogues.
        val dub = routing.resolve(animeId, episode, AudioTrack.DUB).getOrThrow()
        assertEquals("https://primary.invalid/dub/1", resolver.calls.last().first)
        assertEquals(AudioTrack.DUB, resolver.calls.last().second)
        assertEquals("https://cdn.invalid/1-dub.m3u8", dub.masterUrl)
        assertTrue(hindi.calls.isEmpty())
        assertTrue(movieLink.calls.isEmpty())

        // Saved position belongs to the episode, so switching audio resumes from the same place.
        catalogue.saveProgress(animeId, episode.id, 120_000L, duration)
        assertEquals(120_000L, catalogue.progressFor(episode.id))
        routing.resolve(animeId, episode, AudioTrack.DUB).getOrThrow()
        assertEquals(120_000L, catalogue.progressFor(episode.id))

        // A Hindi id goes to the Hindi backend, a MovieLink id to the MovieLink backend.
        val hindiId = HindiIds.toono("naruto-hindi")
        routing.resolve(hindiId, episode, AudioTrack.DUB).getOrThrow()
        assertEquals(listOf(hindiId), hindi.calls.map { it.animeId })
        assertEquals(2, resolver.calls.size)

        val movieId = CatalogIds.forSlug("movie/jawan-2023")
        routing.resolve(movieId, episode, AudioTrack.SUB).getOrThrow()
        assertEquals(listOf(movieId), movieLink.calls.map { it.animeId })
    }

    @Test
    fun `a dead primary embed falls through to the alternative server`() = runBlocking {
        val episode = Episode(
            id = ep1Id,
            animeId = animeId,
            number = 1,
            subUrl = "https://primary.invalid/sub/1",
            dubUrl = "https://primary.invalid/dub/1",
        )
        val resolver = RecordingResolver { _, _ -> Result.failure(ResolveException.NotFound("primary down")) }
        val alternative = FakeAlternative(
            result = Result.success(testStream(masterUrl = "https://alt.invalid/master.m3u8")),
        )
        val repo = StreamRepositoryImpl(
            resolverProvider = { resolver },
            alternative = alternative,
            anilistIdOf = { "154587" },
            animeTitlesOf = { listOf("Frieren: Beyond Journey's End") },
            animeYearOf = { 2023 },
        )

        val stream = repo.resolve(animeId, episode, AudioTrack.SUB).getOrThrow()

        assertEquals("https://alt.invalid/master.m3u8", stream.masterUrl)
        assertEquals(StreamServer.ALTERNATIVE, stream.server)
        assertEquals(1, alternative.calls.size)
        assertEquals("154587" to null, alternative.calls.single())
    }

    // ---------------------------------------------------------------- progress -> library

    @Test
    fun `saved progress appears in continue watching and history with real fractions`() = runBlocking {
        val catalogue = catalogue()
        val episodes = catalogue.observeEpisodes(animeId).first()
        val ep1 = episodes[0]
        val ep2 = episodes[1]

        catalogue.saveProgress(animeId, ep1.id, 120_000L, duration)

        assertEquals(120_000L, catalogue.progressFor(ep1.id))
        val progress = catalogue.observeEpisodeProgress(animeId).first()
        val ep1Progress = progress.getValue(ep1.id)
        assertEquals(120_000L, ep1Progress.positionMs)
        assertEquals(duration, ep1Progress.durationMs)
        assertNotNull(ep1Progress.fraction)
        assertEquals(120_000f / duration.toFloat(), ep1Progress.fraction!!, 0.0001f)
        assertFalse(ep1Progress.isWatched)

        val continueWatching = catalogue.observeContinueWatchingItems(20).first()
        assertEquals(1, continueWatching.size)
        val card = continueWatching.single()
        assertEquals(animeId, card.anime.id)
        assertEquals(1, card.episodeNumber)
        assertEquals(120_000L, card.positionMs)
        assertEquals(duration, card.durationMs)
        assertNotNull(card.fraction)
        assertEquals(120_000f / duration.toFloat(), card.fraction!!, 0.0001f)
        assertEquals(listOf("Frieren: Beyond Journey's End"), catalogue.observeContinueWatching(20).first().map { it.title })

        val history = catalogue.observeHistory(200).first()
        assertEquals(1, history.size)
        val entry = history.single()
        assertEquals(ep1.id, entry.episodeId)
        assertEquals(animeId, entry.animeId)
        assertEquals("Frieren: Beyond Journey's End", entry.animeTitle)
        assertEquals(1, entry.episodeNumber)
        assertEquals("The Journey's End", entry.episodeTitle)
        assertEquals(120_000L, entry.positionMs)
        assertEquals(duration, entry.durationMs)
        assertTrue(entry.updatedAtMs > 0L)
        assertNotNull(entry.fraction)
        assertEquals(120_000f / duration.toFloat(), entry.fraction!!, 0.0001f)

        // Watching episode 2 moves the "continue" card and adds a second history row.
        catalogue.saveProgress(animeId, ep2.id, 300_000L, duration)
        val historyAfter = catalogue.observeHistory(200).first()
        assertEquals(listOf(ep2.id, ep1.id), historyAfter.map { it.episodeId })
        assertEquals(2, historyAfter.map { it.episodeNumber }.toSet().size)

        val cardAfter = catalogue.observeContinueWatchingItems(20).first().single()
        assertEquals(2, cardAfter.episodeNumber)
        assertEquals(300_000L, cardAfter.positionMs)
        assertEquals(1, catalogue.observeContinueWatching(20).first().size)

        // Re-watching an earlier episode after episode 2 puts *that* episode back on top.
        catalogue.saveProgress(animeId, ep1.id, 600_000L, duration)
        val cardAgain = catalogue.observeContinueWatchingItems(20).first().single()
        assertEquals(1, cardAgain.episodeNumber)
        assertEquals(600_000L, cardAgain.positionMs)
        assertEquals(listOf(ep1.id, ep2.id), catalogue.observeHistory(200).first().map { it.episodeId })
        val grid = catalogue.observeEpisodeProgress(animeId).first()
        assertEquals(600_000L, grid.getValue(ep1.id).positionMs)
        assertEquals(300_000L, grid.getValue(ep2.id).positionMs)
    }

    @Test
    fun `a near-end position is watched while a zero-duration callback is not`() = runBlocking {
        val catalogue = catalogue()
        val episodes = catalogue.observeEpisodes(animeId).first()
        val ep1 = episodes[0]
        val ep2 = episodes[1]

        // Early player callback with duration still 0 must not fabricate a tick or a percentage.
        catalogue.saveProgress(animeId, ep2.id, 10_000L, 0L)
        val early = catalogue.observeEpisodeProgress(animeId).first().getValue(ep2.id)
        assertNull(early.fraction)
        assertFalse(early.isWatched)
        val earlyHistory = catalogue.observeHistory(200).first().first { it.episodeId == ep2.id }
        assertNull(earlyHistory.fraction)

        // The last 5% is the outro and counts as watched.
        catalogue.saveProgress(animeId, ep1.id, 1_400_000L, duration)
        val watched = catalogue.observeEpisodeProgress(animeId).first().getValue(ep1.id)
        assertTrue(watched.isWatched)
        assertEquals(EpisodeProgress.WATCHED_FRACTION, 0.95f, 0.0001f)
        assertEquals(1_400_000f / duration.toFloat(), watched.fraction!!, 0.0001f)

        // A bad callback past the end is clamped to 100%, not allowed past it.
        catalogue.saveProgress(animeId, ep1.id, 2_000_000L, duration)
        val clamped = catalogue.observeEpisodeProgress(animeId).first().getValue(ep1.id)
        assertEquals(duration, clamped.positionMs)
        assertEquals(1f, clamped.fraction!!, 0.0001f)
        assertEquals(duration, catalogue.progressFor(ep1.id))
    }

    @Test
    fun `a language the primary server does not carry fails instead of switching audio`() = runBlocking {
        val episode = Episode(
            id = ep1Id,
            animeId = animeId,
            number = 1,
            subUrl = "https://primary.invalid/sub/1",
            dubUrl = "https://primary.invalid/dub/1",
        )
        val resolver = RecordingResolver()
        val repo = StreamRepositoryImpl(
            resolverProvider = { resolver },
            anilistIdOf = { "154587" },
        )

        // "hi" is not a language the original server carries; it must not silently play SUB.
        val result = repo.resolve(animeId, episode, AudioTrack.DUB, StreamServer.PRIMARY, "hi")

        assertTrue(result.isFailure)
        assertTrue(resolver.calls.isEmpty())
        assertTrue(result.exceptionOrNull() is ResolveException.NotFound)
    }
}

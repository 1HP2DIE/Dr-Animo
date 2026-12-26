package com.animo.app.data.repo

import com.animo.app.data.remote.provider.kisskh.KisskhWire
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.CatalogIds
import com.animo.app.domain.model.ContentKind
import com.animo.app.domain.model.Episode
import com.animo.app.domain.model.PlayableStream
import com.animo.app.domain.model.Providers
import com.animo.app.domain.model.ServerOption
import com.animo.app.domain.model.StreamServer
import com.animo.app.domain.repo.StreamRepository
import com.animo.app.player.ResolveException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KisskhStreamRepositoryTest {

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("kisskh/$name")) { "missing fixture $name" }
            .bufferedReader()
            .use { it.readText() }

    private val detail = KisskhWire.parseDetail(fixture("drama_8714.json"))!!
    private val animeId = CatalogIds.forKisskhDrama(8714)

    private fun repository(detailAvailable: Boolean = true): KisskhStreamRepository =
        KisskhStreamRepository(detailOf = { if (detailAvailable) detail else null })

    private val episode = Episode(id = 42L, animeId = animeId, number = 1, title = "Episode 1")

    // ---------------------------------------------------------------- id band

    @Test
    fun `the kisskh band is a direct collision-free mapping of drama ids`() {
        assertEquals(CatalogIds.KISSKH_MAX, CatalogIds.forKisskhDrama(1))
        assertEquals(CatalogIds.KISSKH_MIN, CatalogIds.forKisskhDrama(CatalogIds.KISSKH_WIDTH))
        assertEquals(1, CatalogIds.kisskhDramaId(CatalogIds.KISSKH_MAX))
        assertEquals(CatalogIds.KISSKH_WIDTH, CatalogIds.kisskhDramaId(CatalogIds.KISSKH_MIN))

        val ids = (1..5_000).map { CatalogIds.forKisskhDrama(it) }
        assertEquals(5_000, ids.toSet().size)
        ids.forEachIndexed { index, id ->
            assertTrue(CatalogIds.isKisskh(id))
            assertEquals(index + 1, CatalogIds.kisskhDramaId(id))
        }
        assertNull(CatalogIds.kisskhDramaId(CatalogIds.KISSKH_MAX + 1))
        assertNull(CatalogIds.kisskhDramaId(CatalogIds.KISSKH_MIN - 1))
    }

    @Test
    fun `the kisskh band is disjoint from every other catalogue`() {
        val id = CatalogIds.forKisskhDrama(8714)
        assertFalse(CatalogIds.isHindi(id))
        assertFalse(CatalogIds.isMovieLink(id))
        assertFalse(CatalogIds.isCinemeta(id))
        assertTrue(CatalogIds.isKisskh(id))
        assertFalse(CatalogIds.isKisskh(CatalogIds.HINDI_B_MIN))
        assertFalse(CatalogIds.isKisskh(-2_000_000_000))
        assertFalse(CatalogIds.isKisskh(Int.MIN_VALUE))
        assertEquals(Providers.KISSKH, Providers.idFor(id))
    }

    @Test
    fun `content kind inference maps kisskh rows to series unless the type says movie`() {
        assertEquals(ContentKind.SERIES, ContentKind.infer(Providers.KISSKH, "TV", 12))
        assertEquals(ContentKind.SERIES, ContentKind.infer(Providers.KISSKH, "TVSeries", 12))
        assertEquals(ContentKind.MOVIE, ContentKind.infer(Providers.KISSKH, "Movie", 1))
        assertEquals(ContentKind.SERIES, ContentKind.infer(Providers.KISSKH, null, 12))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `forKisskhDrama rejects zero`() {
        CatalogIds.forKisskhDrama(0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `forKisskhDrama rejects an id past the band width`() {
        CatalogIds.forKisskhDrama(CatalogIds.KISSKH_WIDTH + 1)
    }

    // ---------------------------------------------------------------- episodes

    @Test
    fun `episodes come from the detail record with positional numbers and fractional labels`() = runBlocking {
        val rows = repository().episodes(animeId, "drama/8714").getOrThrow()

        // Fixture holds episodes numbered 16.2, 16.1 and 16.0 in descending wire order.
        assertEquals(3, rows.size)
        assertEquals(listOf(1, 2, 3), rows.map { it.number })
        assertEquals(
            listOf("Episode 16", "Episode 16.1", "Episode 16.2"),
            rows.map { it.title },
        )
        assertEquals(listOf("152379", "152945", "152947"), rows.map { it.embedId })
        rows.forEach { row ->
            assertEquals(animeId, row.animeId)
            assertNull("no stream link is invented", row.subUrl)
            assertNull(row.dubUrl)
            assertEquals(KisskhIds.episodeId(animeId, row.number), row.id)
        }
        assertEquals(3, rows.map { it.id }.toSet().size)
    }

    @Test
    fun `episode ids never collide with Hindi or other negative bands`() {
        val kisskh = KisskhIds.episodeId(CatalogIds.KISSKH_MIN, 1)
        val hindiWidest = -(1_899_999_999L * 1_000L + 999L)
        assertNotEquals(kisskh, hindiWidest)
        assertTrue("kisskh episode blocks sit below Hindi", kisskh < hindiWidest)
    }

    @Test
    fun `episodes reject a foreign id, a missing key and an unavailable detail`() = runBlocking {
        assertTrue(repository().episodes(42, "drama/8714").exceptionOrNull() is IllegalArgumentException)
        assertTrue(
            repository().episodes(animeId, "").exceptionOrNull() is ResolveException.NotFound,
        )
        assertTrue(
            repository(detailAvailable = false).episodes(animeId, "drama/8714").exceptionOrNull()
                is ResolveException.NotFound,
        )
    }

    @Test
    fun `a detail with no episodes is a not-found failure`() = runBlocking {
        val empty = KisskhStreamRepository(detailOf = { detail.copy(episodes = emptyList()) })
        assertTrue(empty.episodes(animeId, "drama/8714").exceptionOrNull() is ResolveException.NotFound)
    }

    @Test
    fun `origin url parsing accepts stored keys, bare ids and full urls`() {
        assertEquals(8714, KisskhIds.dramaIdOf("drama/8714"))
        assertEquals(8714, KisskhIds.dramaIdOf(" 8714 "))
        assertEquals(8714, KisskhIds.dramaIdOf("https://mirror.invalid/api/DramaList/Drama/8714?isq=false"))
        assertNull(KisskhIds.dramaIdOf(""))
        assertNull(KisskhIds.dramaIdOf("drama/abc"))
        assertNull(KisskhIds.dramaIdOf("drama/0"))
    }

    // ---------------------------------------------------------------- playback

    @Test
    fun `playback answers a typed no-source failure and never a fake stream`() = runBlocking {
        val repo = repository()
        val sub = repo.resolve(animeId, episode, AudioTrack.SUB)
        val dub = repo.resolve(animeId, episode, AudioTrack.DUB, server = StreamServer.PRIMARY)

        listOf(sub, dub).forEach { result ->
            assertTrue(result.isFailure)
            val error = result.exceptionOrNull()
            assertTrue(error is ResolveException.NotFound)
            assertEquals(KisskhStreamRepository.NO_SOURCE_MESSAGE, error?.message)
        }
        assertTrue(repo.serverOptions(animeId, episode).isEmpty())
        repo.invalidate(episode.id)
    }

    @Test
    fun `routing sends a kisskh id to the kisskh repository and surfaces its failure`() = runBlocking {
        val original = object : StreamRepository {
            override suspend fun resolve(animeId: Int, episode: Episode, audio: AudioTrack) =
                Result.success(
                    PlayableStream(
                        masterUrl = "https://original.invalid/master.m3u8",
                        referer = "https://original.invalid/",
                        userAgent = "test",
                        audio = audio,
                    ),
                )

            override suspend fun serverOptions(animeId: Int, episode: Episode): List<ServerOption> = emptyList()
            override suspend fun invalidate(episodeId: Long) {}
        }
        val routing = RoutingStreamRepository(
            original = original,
            hindi = { null },
            movieLink = { null },
            cinemeta = { null },
            kisskh = { repository() },
        )

        val result = routing.resolve(animeId, episode, AudioTrack.SUB)

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is ResolveException.NotFound)
        assertEquals(KisskhStreamRepository.NO_SOURCE_MESSAGE, result.exceptionOrNull()?.message)
    }
}

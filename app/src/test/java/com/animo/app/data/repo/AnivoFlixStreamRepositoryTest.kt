package com.animo.app.data.repo

import com.animo.app.data.remote.provider.anivoflix.AnivoFlixEpisode
import com.animo.app.data.remote.provider.anivoflix.AnivoFlixMediaSource
import com.animo.app.data.remote.provider.anivoflix.AnivoFlixSeason
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.CatalogIds
import com.animo.app.domain.model.Episode
import com.animo.app.player.anivoflix.AnivoFlixPlayback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Episode mapping and resolve rules of [AnivoFlixStreamRepository] with a fake Firestore source. */
class AnivoFlixStreamRepositoryTest {

    private val animeId = CatalogIds.forAnivoFlix("9NuNgpJYyKnxd5N5f7vC")

    private class FakeMedia(
        private val seasons: Map<String, List<AnivoFlixSeason>>,
        private val episodes: Map<Pair<String, String>, List<AnivoFlixEpisode>>,
    ) : AnivoFlixMediaSource {
        val seasonCalls = mutableListOf<String>()
        val episodeCalls = mutableListOf<Pair<String, String>>()

        override suspend fun seasons(docId: String): Result<List<AnivoFlixSeason>> {
            seasonCalls += docId
            return Result.success(seasons[docId].orEmpty())
        }

        override suspend fun episodes(docId: String, seasonId: String): Result<List<AnivoFlixEpisode>> {
            episodeCalls += docId to seasonId
            return Result.success(episodes[docId to seasonId].orEmpty())
        }
    }

    private fun readyClient(): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val request = chain.request()
            val text = if (request.url.toString().contains("check=1")) {
                """{"ready":true,"streamUrl":"https://decrypt.toxhost.workers.dev/download/QUJD/ep.mkv"}"""
            } else {
                """<script src="https://player.toxhost.workers.dev/play/abcdefgh12345678"></script>"""
            }
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(text.toResponseBody("text/html".toMediaType()))
                .build()
        }
        .build()

    private fun playback(client: OkHttpClient = readyClient()) = AnivoFlixPlayback(
        client = client,
        dispatcher = Dispatchers.Unconfined,
        pause = {},
    )

    @Test
    fun `seasons and episodes are merged in order and numbered from one`() = runBlocking {
        val doc = "9NuNgpJYyKnxd5N5f7vC"
        val media = FakeMedia(
            seasons = mapOf(
                doc to listOf(
                    AnivoFlixSeason("s2", number = 2, title = "Season 2"),
                    AnivoFlixSeason("s1", number = 1, title = "Season 1"),
                ),
            ),
            episodes = mapOf(
                (doc to "s1") to listOf(
                    AnivoFlixEpisode("e2", number = 2, title = "Episode 2", url = "https://toxcloud.info/embed/E2"),
                    AnivoFlixEpisode("e1", number = 1, title = "Episode 1", url = "https://toxcloud.info/embed/E1"),
                ),
                (doc to "s2") to listOf(
                    AnivoFlixEpisode("e3", number = 1, title = "Episode 3", url = "https://toxcloud.info/embed/E3"),
                ),
            ),
        )
        val repo = AnivoFlixStreamRepository(media = media, playback = playback(), now = { 1_795_000_000L })

        val result = repo.episodes(animeId, doc)

        assertTrue(result.isSuccess)
        val rows = result.getOrThrow()
        assertEquals(3, rows.size)
        assertEquals(listOf(1, 2, 3), rows.map { it.number })
        assertEquals(listOf("Episode 1", "Episode 2", "Episode 3"), rows.map { it.title })
        assertEquals(listOf("e1", "e2", "e3"), rows.map { it.embedId })
        assertEquals(
            listOf(
                "https://toxcloud.info/embed/E1",
                "https://toxcloud.info/embed/E2",
                "https://toxcloud.info/embed/E3",
            ),
            rows.map { it.subUrl },
        )
        // Deterministic keys from (animeId, number); no dub link is invented.
        assertEquals(AnivoFlixIds.episodeId(animeId, 1), rows[0].id)
        assertEquals(3, rows.map { it.id }.distinct().size)
        assertTrue(rows.all { it.dubUrl == null })
        assertEquals(listOf(doc), media.seasonCalls)
    }

    @Test
    fun `a single-file movie maps its quality label to one row`() = runBlocking {
        val doc = "movieDoc"
        val media = FakeMedia(
            seasons = mapOf(doc to listOf(AnivoFlixSeason("s1", number = 1, title = "Season 1"))),
            episodes = mapOf(
                (doc to "s1") to listOf(
                    AnivoFlixEpisode(
                        "ep1",
                        number = null,
                        label = "1080p",
                        title = "Quality 1",
                        url = "https://toxcloud.info/embed/HR96",
                        downloadUrl = "https://toxcloud.info/file/HR96",
                    ),
                ),
            ),
        )
        val id = CatalogIds.forAnivoFlix(doc)
        val repo = AnivoFlixStreamRepository(media = media, playback = playback(), now = { 1L })

        val rows = repo.episodes(id, doc).getOrThrow()

        assertEquals(1, rows.size)
        assertEquals(1, rows[0].number)
        assertEquals("Quality 1", rows[0].title)
        assertEquals("https://toxcloud.info/embed/HR96", rows[0].subUrl)
    }

    @Test
    fun `resolve uses the episode embed link and serves the single track for a dub request`() = runBlocking {
        val media = FakeMedia(emptyMap(), emptyMap())
        val repo = AnivoFlixStreamRepository(media = media, playback = playback())

        val episode = Episode(
            id = AnivoFlixIds.episodeId(animeId, 7),
            animeId = animeId,
            number = 7,
            title = "Episode 7",
            subUrl = "https://toxcloud.info/embed/VqdfAgeS2k5pCGJc",
        )
        val result = repo.resolve(animeId, episode, AudioTrack.DUB)

        assertTrue(result.isSuccess)
        val stream = result.getOrThrow()
        assertEquals(
            "https://decrypt.toxhost.workers.dev/download/QUJD/ep.mkv",
            stream.masterUrl,
        )
        assertEquals(AudioTrack.SUB, stream.audio)
        assertTrue(media.seasonCalls.isEmpty())
    }

    @Test
    fun `a row without a stored link falls back to the fresh episode list`() = runBlocking {
        val doc = "doc1"
        val id = CatalogIds.forAnivoFlix(doc)
        val media = FakeMedia(
            seasons = mapOf(doc to listOf(AnivoFlixSeason("s1", number = 1))),
            episodes = mapOf(
                (doc to "s1") to listOf(
                    AnivoFlixEpisode("e1", number = 1, url = "https://toxcloud.info/embed/AAA"),
                    AnivoFlixEpisode("e2", number = 2, url = "https://toxcloud.info/embed/BBB"),
                ),
            ),
        )
        val repo = AnivoFlixStreamRepository(
            media = media,
            playback = playback(),
            originOf = { originId -> if (originId == id) doc else null },
        )
        val staleless = Episode(id = AnivoFlixIds.episodeId(id, 2), animeId = id, number = 2, subUrl = null)

        val result = repo.resolve(id, staleless, AudioTrack.SUB)

        assertTrue(result.isSuccess)
        assertEquals(listOf(doc), media.seasonCalls)
        assertEquals(listOf(doc to "s1"), media.episodeCalls)
    }

    @Test
    fun `no link anywhere is a not-found failure with the standard message`() = runBlocking {
        val doc = "doc1"
        val id = CatalogIds.forAnivoFlix(doc)
        val repo = AnivoFlixStreamRepository(
            media = FakeMedia(emptyMap(), emptyMap()),
            playback = playback(),
        )
        val episode = Episode(id = AnivoFlixIds.episodeId(id, 1), animeId = id, number = 1, subUrl = null)

        val result = repo.resolve(id, episode, AudioTrack.SUB)

        assertTrue(result.isFailure)
        assertEquals(AnivoFlixPlayback.NO_SOURCE_MESSAGE, result.exceptionOrNull()?.message)
    }

    @Test
    fun `a title with no seasons reports no episodes`() = runBlocking {
        val doc = "empty"
        val id = CatalogIds.forAnivoFlix(doc)
        val repo = AnivoFlixStreamRepository(media = FakeMedia(emptyMap(), emptyMap()), playback = playback())

        val result = repo.episodes(id, doc)

        assertTrue(result.isFailure)
        assertEquals(AnivoFlixStreamRepository.NO_EPISODES_MESSAGE, result.exceptionOrNull()?.message)
    }

    @Test
    fun `foreign ids and malformed document keys are rejected`() = runBlocking {
        val repo = AnivoFlixStreamRepository(media = FakeMedia(emptyMap(), emptyMap()), playback = playback())

        assertFalse(repo.episodes(1234, "doc").isSuccess)
        assertFalse(repo.episodes(animeId, "").isSuccess)
        assertFalse(repo.episodes(animeId, "a/b").isSuccess)
        assertFalse(
            repo.resolve(1234, Episode(id = 1, animeId = 1234, number = 1), AudioTrack.SUB).isSuccess,
        )

        // Episode ids sit in the negative space above the KissKH episode block.
        val epId = AnivoFlixIds.episodeId(CatalogIds.ANIVOFLIX_MIN, 1)
        assertNotNull(epId)
        assertTrue(epId < AnivoFlixIds.episodeId(animeId, 1))
        // Larger episode numbers are more negative (same block scheme as KissKH/Hindi).
        assertTrue(AnivoFlixIds.episodeId(animeId, 2) < AnivoFlixIds.episodeId(animeId, 1))
    }
}

package com.animo.app.player.animegg

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** AnimEgg listing, episode, version and direct-file parsing against captured shapes. */
class AnimeEggProtocolTest {

    private fun fixture(path: String): String =
        File("src/test/resources/$path").readText()

    @Test
    fun `search hits accept relative and absolute urls`() {
        val hits = AnimeEggProtocol.searchHits(fixture("animegg/search.json"))
        assertEquals(2, hits.size)
        assertEquals("/series/sousou-no-frieren", hits[0].path)
        assertEquals("/series/frieren-s2", hits[1].path)
        assertEquals("//vidcache.example:8161/frieren.jpg", hits[0].thumbnail)
    }

    @Test
    fun `title match is exact after normalisation, never a sequel`() {
        val hits = AnimeEggProtocol.searchHits(fixture("animegg/search.json"))
        assertEquals(
            "/series/sousou-no-frieren",
            AnimeEggProtocol.match(hits, listOf("Frieren: Beyond Journey's End", "Sousou no Frieren"))?.path,
        )
        assertNull(AnimeEggProtocol.match(hits, listOf("Frieren")))
    }

    @Test
    fun `series page newmanga children are reversed into episode order`() {
        val episodes = AnimeEggProtocol.episodes(fixture("animegg/series.html"))
        assertEquals(listOf(1, 2, 3), episodes.map { it.number })
        assertEquals("/sousou-no-frieren-episode-1", episodes[0].path)
        assertEquals(
            "/sousou-no-frieren-episode-2",
            AnimeEggProtocol.episodePath(fixture("animegg/series.html"), 2),
        )
        assertNull(AnimeEggProtocol.episodePath(fixture("animegg/series.html"), 9))
    }

    @Test
    fun `watch page yields sub and dub embed ids regardless of attribute order`() {
        val versions = AnimeEggProtocol.versions(fixture("animegg/watch.html"))
        assertEquals(mapOf("subbed" to "131519", "dubbed" to "131769"), versions)
    }

    @Test
    fun `embed page yields per-quality files sorted high to low`() {
        val html = fixture("animegg/embed.html")
        val sources = AnimeEggProtocol.sources(html)
        assertEquals(listOf(1080, 720, 360), sources.map { it.height })
        assertEquals("/play/3/video.mp4?for=1", sources[0].path)
        assertEquals("https://other.example/720.mp4", sources[1].path)
        assertEquals("https://cdn.example", AnimeEggProtocol.baseUrl(html))
    }

    @Test
    fun `embed page variants accept quoted keys and survive missing videoSources`() {
        val quoted = """<script>var videoSources = [{"file":"/play/9/x.mp4","label":"480p"}];</script>"""
        val sources = AnimeEggProtocol.sources(quoted)
        assertEquals(1, sources.size)
        assertEquals(480, sources[0].height)
        assertTrue(AnimeEggProtocol.sources("<html>nothing</html>").isEmpty())
    }
}

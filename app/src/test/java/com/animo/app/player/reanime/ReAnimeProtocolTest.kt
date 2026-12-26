package com.animo.app.player.reanime

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ReAnime search and episode-list parsing against captured payload shapes. */
class ReAnimeProtocolTest {

    private fun fixture(path: String): String =
        File("src/test/resources/$path").readText()

    @Test
    fun `search results yield anilist id, titles and audio counts`() {
        val hits = ReAnimeProtocol.searchHits(fixture("reanime/search.json"))
        assertEquals(2, hits.size)
        val first = hits[0]
        assertEquals("frieren-beyond-journey-s-end-yw2a3j", first.animeId)
        assertEquals(154587, first.anilistId)
        assertTrue(first.titles.contains("Frieren: Beyond Journey’s End"))
        assertTrue(first.titles.contains("Sousou no Frieren"))
        assertEquals(2023, first.year)
        assertEquals(28, first.episodes)
        assertEquals(28, first.subbed)
        assertEquals(28, first.dubbed)
    }

    @Test
    fun `pick matches by anilist id first, then by title and year`() {
        val hits = ReAnimeProtocol.searchHits(fixture("reanime/search.json"))

        assertEquals(154587, ReAnimeProtocol.pick(hits, emptyList(), anilistId = "154587")?.anilistId)
        assertNull(ReAnimeProtocol.pick(hits, emptyList(), anilistId = "999999"))

        val byTitle = ReAnimeProtocol.pick(
            hits = hits,
            titles = listOf("Sousou no Frieren"),
            year = 2023,
        )
        assertEquals("frieren-beyond-journey-s-end-yw2a3j", byTitle?.animeId)

        // A query with no matching title yields nothing rather than the first hit.
        assertNull(ReAnimeProtocol.pick(hits, listOf("Unrelated Show"), year = 2023))
    }

    @Test
    fun `pick prefers the season matching the catalogue year`() {
        val hits = listOf(
            ReAnimeProtocol.Hit("s1", 1, listOf("Frieren"), year = 2023, episodes = 28, subbed = 28, dubbed = 28),
            ReAnimeProtocol.Hit("s2", 2, listOf("Frieren"), year = 2026, episodes = 10, subbed = 10, dubbed = 10),
        )
        assertEquals("s2", ReAnimeProtocol.pick(hits, listOf("Frieren"), year = 2026)?.animeId)
        assertEquals("s1", ReAnimeProtocol.pick(hits, listOf("Frieren"), year = 2023)?.animeId)
    }

    @Test
    fun `watch page flight payload yields episodes with audio and filler flags`() {
        val html = fixture("reanime/watch.html")
        val episodes = ReAnimeProtocol.episodes(html)
        assertEquals(2, episodes.size)
        assertEquals(1, episodes[0].number)
        assertEquals("The Journey's End", episodes[0].title)
        assertTrue(episodes[0].subbed)
        assertTrue(episodes[0].dubbed)
        assertFalse(episodes[0].filler)
        assertEquals(2, episodes[1].number)
        assertEquals("It Didn't Have to Be Magic...", episodes[1].title)
    }

    @Test
    fun `page without an episodes array yields an empty list`() {
        assertTrue(ReAnimeProtocol.episodes("<html></html>").isEmpty())
        assertTrue(ReAnimeProtocol.episodes("episodes:[{broken").isEmpty())
    }

    @Test
    fun `filler and dub flags are read per episode`() {
        val html = """episodes:[{dubbed:false,episode_number:5,is_filler:true,subbed:true,title:"Filler Day"}]"""
        val episodes = ReAnimeProtocol.episodes(html)
        assertEquals(1, episodes.size)
        assertTrue(episodes[0].filler)
        assertFalse(episodes[0].dubbed)
        assertTrue(episodes[0].subbed)
    }
}

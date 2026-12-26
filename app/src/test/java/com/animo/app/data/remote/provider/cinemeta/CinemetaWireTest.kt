package com.animo.app.data.remote.provider.cinemeta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fixtures are trimmed live captures from 2026-12-26 (`catalog/movie/top`, `meta/movie/tt0137523`,
 * `meta/series/tt4574334`), so the parser is verified against the real wire shape.
 */
class CinemetaWireTest {

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("cinemeta/$name")) { "missing fixture $name" }
            .bufferedReader()
            .use { it.readText() }

    @Test
    fun `parses a catalog page with tmdb ids`() {
        val page = CinemetaWire.parseCatalog(fixture("catalog_movie_top.json"))
        assertEquals(3, page.metas.size)
        assertFalse(page.hasNext)

        val first = page.metas[0]
        assertEquals("tt18270542", first.imdbId)
        assertEquals("movie", first.type)
        assertEquals("Ray Gunn", first.name)
        assertEquals(2026, first.year)
        assertEquals(940009, first.tmdbId)
        assertFalse(first.isSeries)
        assertTrue(first.genres.isNotEmpty())
        assertTrue(first.poster.startsWith("https://"))
        assertTrue(first.background.startsWith("https://"))
    }

    @Test
    fun `parses a movie meta with tmdb id`() {
        val meta = CinemetaWire.parseMeta(fixture("meta_movie_550.json"))
        assertNotNull(meta)
        meta!!
        assertEquals("tt0137523", meta.imdbId)
        assertEquals("Fight Club", meta.name)
        assertEquals(1999, meta.year)
        assertEquals(550, meta.tmdbId)
        assertFalse(meta.isSeries)
        assertEquals("movie", meta.kind)
        assertTrue(meta.genres.contains("Drama"))
        assertTrue(meta.videos.isEmpty())
    }

    @Test
    fun `parses a series meta with its episode list`() {
        val meta = CinemetaWire.parseMeta(fixture("meta_series_66732.json"))
        assertNotNull(meta)
        meta!!
        assertEquals("tt4574334", meta.imdbId)
        assertEquals("Stranger Things", meta.name)
        assertEquals(2016, meta.year)
        assertEquals(66732, meta.tmdbId)
        assertTrue(meta.isSeries)
        assertEquals("series", meta.kind)
        assertEquals(3, meta.videos.size)

        val first = meta.videos.first()
        assertEquals(1, first.season)
        assertEquals(1, first.episode)
        assertTrue(first.name.isNotBlank())
        assertTrue(first.id.startsWith("tt4574334:"))
    }

    @Test
    fun `malformed bodies degrade to empty or null`() {
        assertTrue(CinemetaWire.parseCatalog("not json").metas.isEmpty())
        assertTrue(CinemetaWire.parseCatalog("{}").metas.isEmpty())
        assertNull(CinemetaWire.parseMeta("not json"))
        assertNull(CinemetaWire.parseMeta("{}"))
        assertNull(CinemetaWire.parseMeta("""{"meta":{"id":"no-imdb"}}"""))
    }
}

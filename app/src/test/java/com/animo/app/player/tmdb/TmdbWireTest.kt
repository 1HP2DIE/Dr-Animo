package com.animo.app.player.tmdb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fixtures mirror the live responses documented in `research/TMDB_FREE.md` (verified 2026-12-17):
 * IMDb suggestion `d[]`, Cinemeta meta, ani.zip mappings and Wikidata search/SPARQL.
 */
class TmdbWireTest {

    private val suggestionJson = """
        {"d":[
          {"id":"nm0000123","l":"Fight Club Cast","q":"name","qid":"name"},
          {"id":"tt0137523","l":"Fight Club","q":"feature","qid":"movie","y":1999,"s":"Brad Pitt, Edward Norton"},
          {"id":"tt1187043","l":"3 Idiots","q":"feature","qid":"movie","y":2009},
          {"id":"tt4574334","l":"Stranger Things","q":"TV series","qid":"tvSeries","y":2016},
          {"id":"tt0137523","l":"Fight Club duplicate","q":"feature","qid":"movie","y":1999}
        ]}
    """.trimIndent()

    @Test
    fun `suggestion parse drops non-tt entries, dedupes and keeps fields`() {
        val list = TmdbWire.parseSuggestions(suggestionJson)
        assertEquals(3, list.size)
        val first = list[0]
        assertEquals("tt0137523", first.imdbId)
        assertEquals("Fight Club", first.title)
        assertEquals("movie", first.qid)
        assertEquals(1999, first.year)
        assertEquals(false, first.isSeries)
        assertEquals(true, list[2].isSeries)
    }

    @Test
    fun `suggestion parse tolerates malformed body`() {
        assertTrue(TmdbWire.parseSuggestions("not json").isEmpty())
        assertTrue(TmdbWire.parseSuggestions("{}").isEmpty())
        assertTrue(TmdbWire.parseSuggestions("""{"d":[]}""").isEmpty())
    }

    @Test
    fun `qid mapping covers films and series`() {
        assertEquals(false, TmdbWire.seriesOfQid("movie"))
        assertEquals(false, TmdbWire.seriesOfQid("tvMovie"))
        assertEquals(false, TmdbWire.seriesOfQid("video"))
        assertEquals(true, TmdbWire.seriesOfQid("tvSeries"))
        assertEquals(true, TmdbWire.seriesOfQid("tvMiniSeries"))
        assertEquals(true, TmdbWire.seriesOfQid("tvSpecial"))
        assertNull(TmdbWire.seriesOfQid("name"))
        assertNull(TmdbWire.seriesOfQid(null))
    }

    @Test
    fun `best candidate prefers exact title and matching year and kind`() {
        val list = TmdbWire.parseSuggestions(suggestionJson)
        val picked = TmdbWire.bestCandidate(list, listOf("Fight Club"), 1999, false)
        assertNotNull(picked)
        assertEquals("tt0137523", picked!!.imdbId)

        val show = TmdbWire.bestCandidate(list, listOf("Stranger Things"), 2016, true)
        assertNotNull(show)
        assertEquals("tt4574334", show!!.imdbId)
        assertEquals(true, show.isSeries)
    }

    @Test
    fun `best candidate rejects unrelated titles`() {
        val list = TmdbWire.parseSuggestions(suggestionJson)
        assertNull(TmdbWire.bestCandidate(list, listOf("Interstellar"), 2014, false))
        assertTrue(TmdbWire.rankCandidates(list, emptyList(), 1999, false).isEmpty())
    }

    @Test
    fun `rank candidates orders by score and drops unacceptable ones`() {
        val list = TmdbWire.parseSuggestions(suggestionJson)
        val ranked = TmdbWire.rankCandidates(list, listOf("Fight Club"), 1999, false)
        assertEquals("tt0137523", ranked.first().imdbId)
        // Year mismatch still title-matches but ranks below the exact year.
        val withWrongYear = TmdbWire.parseSuggestions(
            """{"d":[{"id":"tt2","l":"Fight Club","qid":"movie","y":1960},{"id":"tt1","l":"Fight Club","qid":"movie","y":1999}]}""",
        )
        val order = TmdbWire.rankCandidates(withWrongYear, listOf("Fight Club"), 1999, false)
        assertEquals(listOf("tt1", "tt2"), order.map { it.imdbId })
        // Wrong kind still matches title, just scores lower.
        val kindOnly = TmdbWire.parseSuggestions(
            """{"d":[{"id":"tt1","l":"Fight Club","qid":"tvSeries","y":1999}]}""",
        )
        assertTrue(TmdbWire.rankCandidates(kindOnly, listOf("Fight Club"), 1999, false).isNotEmpty())
    }

    @Test
    fun `cinemeta moviedb_id parses string and number`() {
        assertEquals(550, TmdbWire.parseCinemetaTmdbId("""{"meta":{"id":"tt0137523","type":"movie","moviedb_id":"550"}}"""))
        assertEquals(66732, TmdbWire.parseCinemetaTmdbId("""{"meta":{"id":"tt4574334","type":"series","moviedb_id":66732}}"""))
    }

    @Test
    fun `cinemeta stub without moviedb_id is unresolved`() {
        val stub = """{"meta":{"id":"tt23849204","type":"movie","behaviorHints":{"defaultVideoId":"tt23849204"}}}"""
        assertNull(TmdbWire.parseCinemetaTmdbId(stub))
        assertNull(TmdbWire.parseCinemetaTmdbId("""{"meta":{"moviedb_id":""}}"""))
        assertNull(TmdbWire.parseCinemetaTmdbId("""{"meta":{"moviedb_id":"0"}}"""))
        assertNull(TmdbWire.parseCinemetaTmdbId("not json"))
        assertNull(TmdbWire.parseCinemetaTmdbId("{}"))
    }

    @Test
    fun `ani_zip mapping parses nested and flat shapes`() {
        val nested = """{"anilist_id":16498,"mappings":{"anilist_id":16498,"imdb_id":"tt2560140","themoviedb_id":"1429","mal_id":16498,"type":"TV"}}"""
        val mapping = TmdbWire.parseAniZipMapping(nested)
        assertNotNull(mapping)
        assertEquals(1429, mapping!!.tmdbId)
        assertEquals("tt2560140", mapping.imdbId)
        assertEquals(true, mapping.isSeries)
        assertEquals(16498, mapping.anilistId)
        assertEquals(16498, mapping.malId)

        val flat = """{"anilist_id":16498,"imdb_id":"tt2560140","themoviedb_id":"1429","type":"TV"}"""
        val flatMapping = TmdbWire.parseAniZipMapping(flat)!!
        assertEquals(mapping.tmdbId, flatMapping.tmdbId)
        assertEquals(mapping.imdbId, flatMapping.imdbId)
        assertEquals(mapping.isSeries, flatMapping.isSeries)
        assertEquals(16498, flatMapping.anilistId)
        assertNull(flatMapping.malId)

        val movie = """{"mappings":{"imdb_id":"tt1234567","themoviedb_id":99,"type":"movie"}}"""
        val movieMapping = TmdbWire.parseAniZipMapping(movie)!!
        assertEquals(99, movieMapping.tmdbId)
        assertEquals(false, movieMapping.isSeries)

        val imdbOnly = TmdbWire.parseAniZipMapping("""{"mappings":{"imdb_id":"tt2560140","type":"TV"}}""")!!
        assertNull(imdbOnly.tmdbId)
        assertEquals("tt2560140", imdbOnly.imdbId)
        assertTrue(imdbOnly.isSeries == true)
        assertFalse(imdbOnly.imdbId!!.isEmpty())

        assertNull(TmdbWire.parseAniZipMapping("""{"mappings":{}}"""))
        assertNull(TmdbWire.parseAniZipMapping("""{"mappings":{"themoviedb_id":0}}"""))
        assertNull(TmdbWire.parseAniZipMapping("nope"))
    }

    @Test
    fun `wikidata search parses entities`() {
        val body = """
            {"search":[
              {"id":"Q190050","label":"Fight Club","description":"1999 film by David Fincher"},
              {"id":"P123","label":"not an item"}
            ]}
        """.trimIndent()
        val entities = TmdbWire.parseWikidataSearch(body)
        assertEquals(1, entities.size)
        assertEquals("Q190050", entities[0].qid)
        assertEquals("Fight Club", entities[0].label)
        assertEquals("1999 film by David Fincher", entities[0].description)
        assertTrue(TmdbWire.parseWikidataSearch("{}").isEmpty())
    }

    @Test
    fun `wikidata claims parse bindings`() {
        val body = """
            {"head":{"vars":["imdb","movie","tv"]},
             "results":{"bindings":[
               {"imdb":{"type":"literal","value":"tt0137523"},"movie":{"type":"literal","value":"550"}}
             ]}}
        """.trimIndent()
        val claims = TmdbWire.parseWikidataClaims(body)
        assertNotNull(claims)
        assertEquals("tt0137523", claims!!.imdbId)
        assertEquals(550, claims.movieTmdbId)
        assertNull(claims.tvTmdbId)

        val tv = TmdbWire.parseWikidataClaims(
            """{"results":{"bindings":[{"imdb":{"value":"tt4574334"},"tv":{"value":"66732"}}]}}""",
        )!!
        assertEquals(66732, tv.tvTmdbId)
        assertNull(tv.movieTmdbId)

        assertNull(TmdbWire.parseWikidataClaims("""{"results":{"bindings":[]}}"""))
        assertNull(TmdbWire.parseWikidataClaims("{}"))
    }
}

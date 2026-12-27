package com.animo.app.player.tmdb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic tests for [TitleMetaResolver] through its `fetchText` seam; fixtures are shaped
 * like the live IMDb suggestion and Cinemeta meta responses recorded in `research/TMDB_FREE.md`
 * (plus the `country` field verified 2026-12-27: `"South Korea"` for a Korean drama).
 */
class TitleMetaResolverTest {

    private class FakeWeb {
        private val routes = mutableListOf<Pair<String, String?>>()
        val calls = mutableListOf<String>()

        fun on(prefix: String, body: String?) {
            routes += prefix to body
        }

        suspend fun fetch(url: String): String? {
            calls += url
            return routes.firstOrNull { (prefix, _) -> url.startsWith(prefix) }?.second
        }
    }

    private val suggestionDrama = """
        {"d":[
          {"id":"tt7278588","l":"Because This Is My First Life","q":"TV series","qid":"tvSeries","y":2017},
          {"id":"nm0733427","l":"Harry Shearer","q":"actor","qid":"name"}
        ]}
    """.trimIndent()

    private val cinemetaDrama = """
        {"meta":{"id":"tt7278588","type":"series","name":"Because This Is My First Life",
        "genres":["Comedy","Drama","Romance"],"country":"South Korea",
        "description":"Ji Ho is a single woman.","releaseInfo":"2017","moviedb_id":74074}}
    """.trimIndent()

    private fun resolver(web: FakeWeb) = TitleMetaResolver(
        client = OkHttpClient(),
        dispatcher = Dispatchers.Unconfined,
        fetchText = web::fetch,
    )

    @Test
    fun `korean drama resolves genres, country and description from imdb and cinemeta`() = runBlocking {
        val web = FakeWeb()
        web.on("https://v3.sg.media-imdb.com/suggestion/x/Because%20This%20Is%20My%20First%20Life%202017.json", suggestionDrama)
        web.on("https://v3-cinemeta.strem.io/meta/series/tt7278588.json", cinemetaDrama)

        val result = resolver(web).resolve(
            titles = listOf("Because This Is My First Life"),
            year = 2017,
            isSeries = true,
        )

        assertTrue(result is TitleMetaLookup.Found)
        val meta = (result as TitleMetaLookup.Found).meta
        assertEquals("tt7278588", meta.imdbId)
        assertTrue(meta.isSeries)
        assertEquals(listOf("Comedy", "Drama", "Romance"), meta.genres)
        assertEquals("South Korea", meta.country)
        assertEquals("Ji Ho is a single woman.", meta.description)
        assertEquals(2017, meta.year)
        assertEquals(74074, meta.tmdbId)
        assertEquals(
            listOf(
                "https://v3.sg.media-imdb.com/suggestion/x/Because%20This%20Is%20My%20First%20Life%202017.json",
                "https://v3-cinemeta.strem.io/meta/series/tt7278588.json",
            ),
            web.calls,
        )
    }

    @Test
    fun `no matching suggestion is a no-match, not a failure`() = runBlocking {
        val web = FakeWeb()
        web.on("https://v3.sg.media-imdb.com/suggestion/x/", """{"d":[{"id":"nm0000123","l":"Some Person","qid":"name"}]}""")

        val result = resolver(web).resolve(listOf("Unknown Drama"), year = null, isSeries = true)

        assertEquals(TitleMetaLookup.NoMatch, result)
    }

    @Test
    fun `every request failing reports Failed so the row is retried later`() = runBlocking {
        val result = resolver(FakeWeb()).resolve(listOf("Offline Drama"), null, true)

        assertTrue(result is TitleMetaLookup.Failed)
    }

    @Test
    fun `a cinemeta stub without genres or country is skipped for the next candidate`() = runBlocking {
        val web = FakeWeb()
        web.on(
            "https://v3.sg.media-imdb.com/suggestion/x/Some%20Show%202020.json",
            """{"d":[
              {"id":"tt1111111","l":"Some Show","qid":"tvSeries","y":2020},
              {"id":"tt2222222","l":"Some Show","qid":"tvSeries","y":2020}
            ]}""",
        )
        web.on("https://v3-cinemeta.strem.io/meta/series/tt1111111.json", """{"meta":{"id":"tt1111111","type":"series","behaviorHints":{}}}""")
        web.on(
            "https://v3-cinemeta.strem.io/meta/series/tt2222222.json",
            """{"meta":{"id":"tt2222222","type":"series","genres":["Drama"],"country":"Japan"}}""",
        )

        val result = resolver(web).resolve(listOf("Some Show"), 2020, isSeries = true)

        assertTrue(result is TitleMetaLookup.Found)
        val meta = (result as TitleMetaLookup.Found).meta
        assertEquals("tt2222222", meta.imdbId)
        assertEquals("Japan", meta.country)
        assertEquals(listOf("Drama"), meta.genres)
    }
}

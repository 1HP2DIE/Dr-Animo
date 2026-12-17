package com.animo.app.player.tmdb

import com.animo.app.domain.model.Episode
import com.animo.app.domain.model.TmdbRef
import com.animo.app.domain.repo.SourceRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic tests for [TmdbResolver]: every network call goes through the [TmdbResolver]
 * `fetchText` seam and is answered from fixture JSON shaped like the live responses in
 * `research/TMDB_FREE.md`. No test touches the network.
 */
class TmdbResolverTest {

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

    private val suggestionFightClub = """
        {"d":[
          {"id":"nm0000123","l":"Fight Club Cast","q":"name","qid":"name"},
          {"id":"tt0137523","l":"Fight Club","q":"feature","qid":"movie","y":1999,"s":"Brad Pitt, Edward Norton"}
        ]}
    """.trimIndent()

    private val suggestionStrangerThings = """
        {"d":[
          {"id":"tt1234567","l":"Stranger Things Promo","q":"video","qid":"video","y":2016},
          {"id":"tt4574334","l":"Stranger Things","q":"TV series","qid":"tvSeries","y":2016}
        ]}
    """.trimIndent()

    private val cinemetaFightClub = """{"meta":{"id":"tt0137523","type":"movie","moviedb_id":"550","name":"Fight Club"}}"""
    private val cinemetaStrangerThings = """{"meta":{"id":"tt4574334","type":"series","moviedb_id":66732,"name":"Stranger Things"}}"""
    private val cinemetaStub = """{"meta":{"id":"tt0137523","type":"movie","behaviorHints":{"defaultVideoId":"tt0137523"}}}"""

    private fun resolver(web: FakeWeb, clock: () -> Long = { 1_000L }, ttl: Long = 24 * 60 * 60 * 1000L, logs: MutableList<String> = mutableListOf()) =
        TmdbResolver(
            client = OkHttpClient(),
            cacheTtlMs = ttl,
            clock = clock,
            log = { logs += it },
            dispatcher = Dispatchers.Unconfined,
            fetchText = web::fetch,
        )

    @Test
    fun `movie resolves through imdb suggestion and cinemeta`() = runBlocking {
        val web = FakeWeb()
        web.on("https://v3.sg.media-imdb.com/suggestion/x/Fight%20Club%201999.json", suggestionFightClub)
        web.on("https://v3-cinemeta.strem.io/meta/movie/tt0137523.json", cinemetaFightClub)
        val logs = mutableListOf<String>()

        val ref = resolver(web, logs = logs).resolve(listOf("Fight Club"), 1999, isSeries = false)

        assertEquals(TmdbRef(id = 550, isSeries = false, imdbId = "tt0137523"), ref)
        assertEquals(
            listOf(
                "https://v3.sg.media-imdb.com/suggestion/x/Fight%20Club%201999.json",
                "https://v3-cinemeta.strem.io/meta/movie/tt0137523.json",
            ),
            web.calls,
        )
        assertEquals(1, logs.size)
        assertTrue(logs[0].contains("movie 550"))
        assertTrue(logs[0].contains("imdb=tt0137523"))
    }

    @Test
    fun `series resolves with series qid and series cinemeta path`() = runBlocking {
        val web = FakeWeb()
        web.on("https://v3.sg.media-imdb.com/suggestion/x/Stranger%20Things%202016.json", suggestionStrangerThings)
        web.on("https://v3-cinemeta.strem.io/meta/series/tt4574334.json", cinemetaStrangerThings)

        val ref = resolver(web).resolve(listOf("Stranger Things"), 2016, isSeries = true)

        assertEquals(TmdbRef(id = 66732, isSeries = true, imdbId = "tt4574334"), ref)
    }

    @Test
    fun `cinemeta stub candidate is skipped for the next ranked candidate`() = runBlocking {
        val web = FakeWeb()
        web.on(
            "https://v3.sg.media-imdb.com/suggestion/x/Fight%20Club%201999.json",
            """{"d":[
              {"id":"tt0137523","l":"Fight Club","q":"feature","qid":"movie","y":1999},
              {"id":"tt9999999","l":"Fight Club 1999","q":"feature","qid":"movie","y":1999}
            ]}""",
        )
        web.on("https://v3-cinemeta.strem.io/meta/movie/tt0137523.json", cinemetaStub)
        web.on("https://v3-cinemeta.strem.io/meta/movie/tt9999999.json", cinemetaFightClub)

        val ref = resolver(web).resolve(listOf("Fight Club"), 1999, isSeries = false)

        assertEquals(TmdbRef(id = 550, isSeries = false, imdbId = "tt9999999"), ref)
        assertEquals(3, web.calls.size)
    }

    @Test
    fun `anilist id resolves through ani_zip without title lookup`() = runBlocking {
        val web = FakeWeb()
        web.on(
            "https://api.ani.zip/mappings?anilist_id=16498",
            """{"anilist_id":16498,"mappings":{"anilist_id":16498,"imdb_id":"tt2560140","themoviedb_id":"1429","mal_id":16498,"type":"TV"}}""",
        )

        val ref = resolver(web).resolve(
            titles = listOf("Attack on Titan"),
            year = 2013,
            isSeries = true,
            anilistId = "16498",
        )

        assertEquals(TmdbRef(id = 1429, isSeries = true, imdbId = "tt2560140"), ref)
        assertEquals(listOf("https://api.ani.zip/mappings?anilist_id=16498"), web.calls)
    }

    @Test
    fun `anilist mapping with only imdb id falls through cinemeta`() = runBlocking {
        val web = FakeWeb()
        web.on(
            "https://api.ani.zip/mappings?anilist_id=16498",
            """{"mappings":{"imdb_id":"tt0137523","type":"movie"}}""",
        )
        web.on("https://v3-cinemeta.strem.io/meta/movie/tt0137523.json", cinemetaFightClub)

        val ref = resolver(web).resolve(listOf("Some Title"), 1999, isSeries = false, anilistId = "16498")

        assertEquals(TmdbRef(id = 550, isSeries = false, imdbId = "tt0137523"), ref)
        assertEquals(2, web.calls.size)
    }

    @Test
    fun `missing anilist mapping falls through to the title chain`() = runBlocking {
        val web = FakeWeb()
        web.on("https://api.ani.zip/mappings?anilist_id=16498", null)
        web.on("https://v3.sg.media-imdb.com/suggestion/x/Fight%20Club%201999.json", suggestionFightClub)
        web.on("https://v3-cinemeta.strem.io/meta/movie/tt0137523.json", cinemetaFightClub)

        val ref = resolver(web).resolve(listOf("Fight Club"), 1999, isSeries = false, anilistId = "16498")

        assertEquals(TmdbRef(id = 550, isSeries = false, imdbId = "tt0137523"), ref)
        assertEquals(3, web.calls.size)
    }

    @Test
    fun `second title variant is tried when the first suggestion query is empty`() = runBlocking {
        val web = FakeWeb()
        web.on("https://v3.sg.media-imdb.com/suggestion/x/First%20Title%201999.json", """{"d":[]}""")
        web.on("https://v3.sg.media-imdb.com/suggestion/x/Fight%20Club%201999.json", suggestionFightClub)
        web.on("https://v3-cinemeta.strem.io/meta/movie/tt0137523.json", cinemetaFightClub)

        val ref = resolver(web).resolve(listOf("First Title", "Fight Club"), 1999, isSeries = false)

        assertEquals(TmdbRef(id = 550, isSeries = false, imdbId = "tt0137523"), ref)
        assertEquals(3, web.calls.size)
    }

    @Test
    fun `wikidata fallback resolves when suggestion yields nothing`() = runBlocking {
        val web = FakeWeb()
        web.on("https://v3.sg.media-imdb.com/suggestion/x/Fight%20Club%201999.json", """{"d":[]}""")
        web.on(
            "https://www.wikidata.org/w/api.php?action=wbsearchentities",
            """{"search":[{"id":"Q190050","label":"Fight Club","description":"1999 film by David Fincher"}]}""",
        )
        web.on(
            "https://query.wikidata.org/sparql?query=",
            """{"results":{"bindings":[{"imdb":{"value":"tt0137523"},"movie":{"value":"550"}}]}}""",
        )

        val ref = resolver(web).resolve(listOf("Fight Club"), 1999, isSeries = false)

        assertEquals(TmdbRef(id = 550, isSeries = false, imdbId = "tt0137523"), ref)
        assertTrue(web.calls.any { it.contains("wbsearchentities") })
        assertTrue(web.calls.any { it.startsWith("https://query.wikidata.org/sparql?query=") })
    }

    @Test
    fun `wikidata ignores the wrong media type`() = runBlocking {
        val web = FakeWeb()
        web.on("https://v3.sg.media-imdb.com/suggestion/x/Fight%20Club%201999.json", """{"d":[]}""")
        web.on(
            "https://www.wikidata.org/w/api.php?action=wbsearchentities",
            """{"search":[{"id":"Q190050","label":"Fight Club"}]}""",
        )
        // Only a TV id, but the row is a movie → unresolved rather than the wrong id.
        web.on(
            "https://query.wikidata.org/sparql?query=",
            """{"results":{"bindings":[{"imdb":{"value":"tt0137523"},"tv":{"value":"66732"}}]}}""",
        )

        assertNull(resolver(web).resolve(listOf("Fight Club"), 1999, isSeries = false))
    }

    @Test
    fun `cache hit avoids a second fetch and expiry refetches`() = runBlocking {
        val web = FakeWeb()
        web.on("https://v3.sg.media-imdb.com/suggestion/x/Fight%20Club%201999.json", suggestionFightClub)
        web.on("https://v3-cinemeta.strem.io/meta/movie/tt0137523.json", cinemetaFightClub)
        var now = 1_000L
        val resolver = resolver(web, clock = { now }, ttl = 10_000L)

        val first = resolver.resolve(listOf("Fight Club"), 1999, isSeries = false)
        val callsAfterFirst = web.calls.size
        assertEquals(2, callsAfterFirst)

        now += 5_000L
        val second = resolver.resolve(listOf("Fight Club"), 1999, isSeries = false)
        assertEquals(first, second)
        assertEquals(callsAfterFirst, web.calls.size)

        now += 6_000L
        resolver.resolve(listOf("Fight Club"), 1999, isSeries = false)
        assertEquals(callsAfterFirst + 2, web.calls.size)
    }

    @Test
    fun `network failure returns null and never throws`() = runBlocking {
        val web = FakeWeb()
        val logs = mutableListOf<String>()

        val ref = resolver(web, logs = logs).resolve(listOf("Nothing"), null, isSeries = null)

        assertNull(ref)
        assertEquals(1, logs.size)
        assertTrue(logs[0].contains("unresolved"))
    }

    @Test
    fun `source request overload passes titles year isSeries and anilist id`() = runBlocking {
        val web = FakeWeb()
        web.on(
            "https://api.ani.zip/mappings?anilist_id=16498",
            """{"mappings":{"imdb_id":"tt2560140","themoviedb_id":"1429","type":"TV"}}""",
        )
        val request = SourceRequest(
            episode = Episode(id = 1L, animeId = 1, number = 1),
            anilistId = "16498",
            titles = listOf("Attack on Titan", "Shingeki no Kyojin"),
            year = 2013,
            isSeries = true,
        )

        val ref = resolver(web).resolve(request)

        assertEquals(TmdbRef(id = 1429, isSeries = true, imdbId = "tt2560140"), ref)
    }

    @Test
    fun `empty titles and no anilist id resolve to null without fetching`() = runBlocking {
        val web = FakeWeb()
        assertNull(resolver(web).resolve(emptyList(), 1999, isSeries = false))
        assertNull(resolver(web).resolve(listOf("  "), null, null, anilistId = " "))
        assertTrue(web.calls.isEmpty())
    }
}

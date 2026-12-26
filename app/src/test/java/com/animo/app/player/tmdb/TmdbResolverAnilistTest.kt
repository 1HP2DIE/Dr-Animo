package com.animo.app.player.tmdb

import com.animo.app.domain.model.TmdbRef
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** `TmdbResolver.resolveAnilist`: ani.zip mapping with row-id validation, against offline fixtures. */
class TmdbResolverAnilistTest {

    private val mappingFixture = File("src/test/resources/anizip/mapping_154587.json").readText()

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

    private fun resolver(web: FakeWeb) = TmdbResolver(
        client = OkHttpClient(),
        dispatcher = Dispatchers.Unconfined,
        fetchText = web::fetch,
    )

    @Test
    fun `ani_zip fixture maps anilist id to tmdbId and imdbId`() = runBlocking {
        val web = FakeWeb()
        web.on("https://api.ani.zip/mappings?anilist_id=154587", mappingFixture)

        val ref = resolver(web).resolveAnilist("154587", malId = "52991")

        assertEquals(TmdbRef(id = 209867, isSeries = true, imdbId = "tt22248376"), ref)
        assertEquals(listOf("https://api.ani.zip/mappings?anilist_id=154587"), web.calls)
    }

    @Test
    fun `mapping with a different mal id is rejected`() = runBlocking {
        val web = FakeWeb()
        web.on("https://api.ani.zip/mappings?anilist_id=154587", mappingFixture)

        assertNull(resolver(web).resolveAnilist("154587", malId = "1"))
    }

    @Test
    fun `mapping echoing a different anilist id is rejected`() = runBlocking {
        val web = FakeWeb()
        web.on(
            "https://api.ani.zip/mappings?anilist_id=154587",
            """{"mappings":{"anilist_id":9999,"mal_id":52991,"imdb_id":"tt22248376","themoviedb_id":"209867","type":"TV"}}""",
        )

        assertNull(resolver(web).resolveAnilist("154587", malId = "52991"))
    }

    @Test
    fun `missing mapping returns null without throwing`() = runBlocking {
        val web = FakeWeb()
        web.on("https://api.ani.zip/mappings?anilist_id=52991", null)

        assertNull(resolver(web).resolveAnilist("52991"))
        assertNull(resolver(web).resolveAnilist("not-a-number"))
        assertEquals(1, web.calls.size)
    }

    @Test
    fun `mapping with only an imdb id falls through cinemeta`() = runBlocking {
        val web = FakeWeb()
        web.on(
            "https://api.ani.zip/mappings?anilist_id=16498",
            """{"mappings":{"anilist_id":16498,"mal_id":16498,"imdb_id":"tt0137523","type":"movie"}}""",
        )
        web.on(
            "https://v3-cinemeta.strem.io/meta/movie/tt0137523.json",
            """{"meta":{"id":"tt0137523","type":"movie","moviedb_id":"550"}}""",
        )

        val ref = resolver(web).resolveAnilist("16498", malId = "16498")

        assertEquals(TmdbRef(id = 550, isSeries = false, imdbId = "tt0137523"), ref)
        assertEquals(2, web.calls.size)
    }
}

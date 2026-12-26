package com.animo.app.data.sync

import com.animo.app.data.local.dao.SlugStamp
import com.animo.app.data.local.entity.AnimeEntity
import com.animo.app.data.remote.provider.cinemeta.CinemetaClient
import com.animo.app.data.remote.provider.movielink.MovieLinkCard
import com.animo.app.data.remote.provider.movielink.MovieLinkCatalogue
import com.animo.app.data.remote.provider.movielink.MovieLinkKind
import com.animo.app.data.remote.provider.movielink.MovieLinkPage
import com.animo.app.domain.model.Providers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteSearchTest {

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("cinemeta/$name")) { "missing fixture $name" }
            .bufferedReader()
            .use { it.readText() }

    private fun json(request: Request, body: String): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(200)
        .message("fake")
        .body(body.toResponseBody("application/json; charset=utf-8".toMediaType()))
        .build()

    private class FakeStore(
        private val existing: Map<Int, SlugStamp> = emptyMap(),
    ) : CinemetaStore {
        val rows = mutableListOf<AnimeEntity>()
        override suspend fun slugStamps(ids: List<Int>): List<SlugStamp> = ids.mapNotNull { existing[it] }
        override suspend fun upsertAll(rows: List<AnimeEntity>) {
            this.rows += rows
        }
    }

    private class FakeMovieLink(
        private val cards: List<MovieLinkCard>,
        override val isConfigured: Boolean = true,
    ) : MovieLinkCatalogue {
        val queries = mutableListOf<String>()
        override suspend fun cataloguePage(page: Int): Result<MovieLinkPage> =
            Result.success(MovieLinkPage(page = page, cards = emptyList(), hasNext = false))

        override suspend fun searchCards(q: String): Result<List<MovieLinkCard>> {
            queries += q
            return Result.success(cards)
        }

        override fun posterUrl(raw: String): String = if (raw.startsWith("http")) raw else "https://x.invalid/$raw"
    }

    @Test
    fun `searches cinemeta movie and series and movie link, and upserts hits`() = runBlocking {
        val requests = mutableListOf<String>()
        val movieCatalog = fixture("catalog_movie_top.json")
        val empty = """{"metas":[],"hasNext":false}"""
        val client = CinemetaClient(
            client = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    requests += req.url.toString()
                    json(req, if (req.url.encodedPath.contains("/movie/")) movieCatalog else empty)
                }
                .build(),
            base = { "https://meta.invalid" },
            dispatcher = Dispatchers.Unconfined,
        )
        val movieLink = FakeMovieLink(
            listOf(
                MovieLinkCard(
                    seriesId = "movie/iron-man-2020",
                    title = "Iron Man BD",
                    year = 2020,
                    poster = "/img/p.jpg",
                    kind = MovieLinkKind.MOVIE,
                ),
            ),
        )
        val store = FakeStore()
        val search = RemoteSearch(
            cinemeta = client,
            movieLink = movieLink,
            store = store,
            now = { 1_000L },
        )

        val written = search.search("  iron   man ")

        assertTrue("expected rows written, got $written", written > 0)
        // One Cinemeta request per kind, both with the normalised search term.
        assertEquals(2, requests.count { it.contains("search=iron") })
        assertTrue(requests.any { it.contains("/movie/") })
        assertTrue(requests.any { it.contains("/series/") })
        assertEquals(listOf("iron man"), movieLink.queries)
        assertTrue(store.rows.any { it.providerId == Providers.CINEMETA })
        val mlRow = store.rows.single { it.providerId == Providers.MOVIE_LINK }
        assertEquals("Iron Man BD", mlRow.title)
        assertEquals("https://x.invalid//img/p.jpg", mlRow.poster)
    }

    @Test
    fun `short query skips all lookups`() = runBlocking {
        var asked = 0
        val client = CinemetaClient(
            client = OkHttpClient.Builder().addInterceptor { _ -> asked++; error("must not be called") }.build(),
            base = { "https://meta.invalid" },
            dispatcher = Dispatchers.Unconfined,
        )
        val store = FakeStore()
        val written = RemoteSearch(client, null, store).search(" a ")

        assertEquals(0, written)
        assertEquals(0, asked)
        assertTrue(store.rows.isEmpty())
    }

    @Test
    fun `keeps detail state and skips a slug collision in stored rows`() = runBlocking {
        val movieLink = FakeMovieLink(
            listOf(
                MovieLinkCard(seriesId = "movie/a-2020", title = "Same Hash A", year = 2020),
                MovieLinkCard(seriesId = "series/b-2021", title = "Same Hash B", year = 2021),
            ),
        )
        // Both cards are forced onto the same id by making the store report the id of the first as
        // already taken by another slug: the second card must be skipped, not overwrite it.
        val firstId = com.animo.app.domain.model.CatalogIds.forSlug("movie/a-2020")
        val secondId = com.animo.app.domain.model.CatalogIds.forSlug("series/b-2021")
        val store = FakeStore(
            existing = mapOf(
                firstId to SlugStamp(firstId, slug = "a-2020", episodeCount = 4, detailFetchedAt = 9L),
                secondId to SlugStamp(secondId, slug = "other-slug", episodeCount = 1, detailFetchedAt = 1L),
            ),
        )
        val written = RemoteSearch(null, movieLink, store).search("same hash")

        assertEquals(1, written)
        val kept = store.rows.single()
        assertEquals(firstId, kept.id)
        assertEquals(4, kept.episodeCount)
        assertEquals(9L, kept.detailFetchedAt)
    }
}

package com.animo.app.data.sync

import com.animo.app.data.local.dao.SlugStamp
import com.animo.app.data.local.entity.AnimeEntity
import com.animo.app.data.remote.provider.cinemeta.CinemetaClient
import java.io.IOException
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

class CinemetaSyncerTest {

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("cinemeta/$name")) { "missing fixture $name" }
            .bufferedReader()
            .use { it.readText() }

    private fun client(handler: (Request) -> Response): CinemetaClient = CinemetaClient(
        client = OkHttpClient.Builder()
            .addInterceptor { chain -> handler(chain.request()) }
            .build(),
        base = { BASE },
        dispatcher = Dispatchers.Unconfined,
    )

    private fun json(request: Request, body: String, code: Int = 200): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("fake")
        .body(body.toResponseBody("application/json; charset=utf-8".toMediaType()))
        .build()

    private class FakeStore(
        private val existing: Map<Int, SlugStamp> = emptyMap(),
    ) : CinemetaStore {
        val rows = mutableListOf<AnimeEntity>()
        override suspend fun slugStamps(ids: List<Int>): List<SlugStamp> =
            ids.mapNotNull { existing[it] }

        override suspend fun upsertAll(rows: List<AnimeEntity>) {
            this.rows += rows
        }
    }

    private class FakeCursor(var cursor: CinemetaCursor = CinemetaCursor()) : CinemetaCursorStore {
        override suspend fun read(): CinemetaCursor = cursor
        override suspend fun write(cursor: CinemetaCursor) {
            this.cursor = cursor
        }
    }

    @Test
    fun `walks pages, writes rows and advances the cursor`() {
        val requests = mutableListOf<String>()
        val catalog = fixture("catalog_movie_top.json")
        val client = client { req ->
            requests += req.url.toString()
            json(req, catalog)
        }
        val store = FakeStore()
        val cursor = FakeCursor()
        val syncer = CinemetaSyncer(
            client = client,
            store = store,
            cursorStore = cursor,
            maxPages = 2,
            now = { 1_000L },
        )

        val progress = mutableListOf<Pair<Int, Int>>()
        val result = runBlocking { syncer.sync(force = false) { done, total -> progress += done to total } }

        assertTrue(result.isSuccess)
        assertEquals(6, result.getOrThrow())
        assertEquals(6, store.rows.size) // two pages × three fixture records
        assertEquals(listOf(1 to 2, 2 to 2), progress)
        // The fixture page has fewer than 50 records, so the walk jumps to the next catalog.
        assertEquals(2, requests.size)
        assertTrue(requests[0].contains("/catalog/movie/top.json"))
        assertTrue(requests[1].contains("/catalog/series/top.json"))
        assertEquals(2 * CinemetaSyncer.PAGES_PER_CATALOG, cursor.cursor.lastPage)
        assertEquals(1_000L, cursor.cursor.lastSyncEpoch)
    }

    @Test
    fun `rows carry the tmdb id, imdb id and page key`() {
        val client = client { req -> json(req, fixture("catalog_movie_top.json")) }
        val store = FakeStore()
        val syncer = CinemetaSyncer(client, store, FakeCursor(), maxPages = 1, now = { 42L })
        runBlocking { syncer.sync(force = false) { _, _ -> } }

        val row = store.rows.first()
        assertEquals(940009, row.tmdbId)
        assertEquals("tt18270542", row.imdbId)
        assertEquals("movie/tt18270542", row.originUrl)
        assertEquals("cinemeta", row.providerId)
        assertEquals("MOVIE", row.contentKind)
        assertEquals("Movie", row.type)
        assertEquals(1, row.episodeCount)
        assertEquals(42L, row.updatedAtEpoch)
        assertEquals("Ray Gunn", row.title)
        assertEquals(2026, row.year)
        assertEquals(7.5, row.score!!, 0.001)
    }

    @Test
    fun `a hash collision keeps the existing row and skips the incoming card`() {
        val client = client { req -> json(req, fixture("catalog_movie_top.json")) }
        val first = CinemetaRows.row(
            com.animo.app.data.remote.provider.cinemeta.CinemetaWire
                .parseCatalog(fixture("catalog_movie_top.json")).metas.first(),
            previous = null,
            now = 1L,
        )
        val store = FakeStore(
            existing = mapOf(
                first.id to SlugStamp(
                    id = first.id,
                    slug = "tt-someone-else",
                    episodeCount = 5,
                    detailFetchedAt = 99L,
                ),
            ),
        )
        val syncer = CinemetaSyncer(client, store, FakeCursor(), maxPages = 1, now = { 42L })
        runBlocking { syncer.sync(force = false) { _, _ -> } }

        assertTrue(store.rows.none { it.id == first.id })
        assertEquals(2, store.rows.size)
    }

    @Test
    fun `a first page failure is a failed run and leaves the cursor untouched`() {
        val client = client { req -> json(req, "boom", 500) }
        val store = FakeStore()
        val cursor = FakeCursor(CinemetaCursor(lastPage = 3, lastSyncEpoch = 7L))
        val syncer = CinemetaSyncer(client, store, cursor, maxPages = 2)

        val result = runBlocking { syncer.sync(force = false) { _, _ -> } }

        assertTrue(result.isFailure)
        assertTrue(store.rows.isEmpty())
        assertEquals(3, cursor.cursor.lastPage)
    }

    @Test
    fun `a later page failure returns success with what was written`() {
        var calls = 0
        val catalog = fixture("catalog_movie_top.json")
        val client = client { req ->
            calls += 1
            if (calls == 1) json(req, catalog) else json(req, "boom", 500)
        }
        val store = FakeStore()
        val cursor = FakeCursor()
        val syncer = CinemetaSyncer(client, store, cursor, maxPages = 3)

        val result = runBlocking { syncer.sync(force = false) { _, _ -> } }

        assertTrue(result.isSuccess)
        assertEquals(3, result.getOrThrow())
        assertEquals(CinemetaSyncer.PAGES_PER_CATALOG, cursor.cursor.lastPage)
    }

    @Test
    fun `force restarts at the first catalog`() {
        val requests = mutableListOf<String>()
        val client = client { req ->
            requests += req.url.toString()
            json(req, fixture("catalog_movie_top.json"))
        }
        val cursor = FakeCursor(CinemetaCursor(lastPage = 3 * CinemetaSyncer.PAGES_PER_CATALOG))
        val syncer = CinemetaSyncer(client, FakeStore(), cursor, maxPages = 1)

        runBlocking { syncer.sync(force = true) { _, _ -> } }

        assertTrue(requests.first().contains("/catalog/movie/top.json"))
        assertTrue(requests.first().contains("skip=0") || !requests.first().contains("skip="))
    }

    private companion object {
        const val BASE = "https://cinemeta.test"
    }
}

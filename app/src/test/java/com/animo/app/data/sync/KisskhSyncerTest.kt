package com.animo.app.data.sync

import com.animo.app.data.local.dao.SlugStamp
import com.animo.app.data.local.entity.AnimeEntity
import com.animo.app.data.remote.provider.kisskh.KisskhClient
import com.animo.app.domain.model.CatalogIds
import com.animo.app.domain.model.ContentKind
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KisskhSyncerTest {

    private fun client(handler: (Request) -> Response): KisskhClient = KisskhClient(
        client = OkHttpClient.Builder()
            .addInterceptor { chain -> handler(chain.request()) }
            .build(),
        base = { BASE },
        pageSize = 2,
        minIntervalMs = 0,
        dispatcher = Dispatchers.Unconfined,
    )

    private fun json(request: Request, body: String, code: Int = 200): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("fake")
        .body(body.toResponseBody("application/json; charset=utf-8".toMediaType()))
        .build()

    private fun pageBody(page: Int, totalCount: Int, ids: List<Int>): String {
        val cards = ids.joinToString(",") { id ->
            """{"id":$id,"title":"Drama $id","thumbnail":"https://img.invalid/$id.jpg",""" +
                """"episodesCount":12,"label":"","favoriteID":0}"""
        }
        return """{"page":$page,"pageSize":${ids.size},"totalCount":$totalCount,"data":[$cards]}"""
    }

    private class FakeStore(
        private val existing: Map<Int, SlugStamp> = emptyMap(),
    ) : KisskhStore {
        val rows = mutableListOf<AnimeEntity>()
        override suspend fun slugStamps(ids: List<Int>): List<SlugStamp> =
            ids.mapNotNull { existing[it] }

        override suspend fun upsertAll(rows: List<AnimeEntity>) {
            this.rows += rows
        }
    }

    private class FakeCursor(var cursor: KisskhCursor = KisskhCursor()) : KisskhCursorStore {
        override suspend fun read(): KisskhCursor = cursor
        override suspend fun write(cursor: KisskhCursor) {
            this.cursor = cursor
        }
    }

    @Test
    fun `walks pages, writes rows and advances the cursor`() {
        val requests = mutableListOf<String>()
        val client = client { req ->
            requests += req.url.toString()
            val page = req.url.queryParameter("page")?.toIntOrNull() ?: 1
            json(req, pageBody(page, totalCount = 6, ids = listOf(page * 10, page * 10 + 1)))
        }
        val store = FakeStore()
        val cursor = FakeCursor()
        val syncer = KisskhSyncer(
            catalogue = client,
            store = store,
            cursorStore = cursor,
            maxPages = 2,
            now = { 1_000L },
        )

        val progress = mutableListOf<Pair<Int, Int>>()
        val result = runBlocking { syncer.sync(force = false) { done, total -> progress += done to total } }

        assertTrue(result.isSuccess)
        assertEquals(4, result.getOrThrow())
        assertEquals(4, store.rows.size)
        assertEquals(listOf(1 to 2, 2 to 2), progress)
        assertEquals(2, requests.size)
        assertTrue(requests[0].contains("/api/DramaList/List?"))
        assertTrue(requests[0].contains("page=1"))
        assertTrue(requests[0].contains("pageSize=2"))
        assertTrue(requests[0].contains("type=0"))
        assertTrue(requests[1].contains("page=2"))
        assertEquals(2, cursor.cursor.lastPage)
        assertEquals(3, cursor.cursor.nextPage)
        assertEquals(1_000L, cursor.cursor.lastSyncEpoch)
    }

    @Test
    fun `reaching the reported total wraps the cursor to page 1`() {
        val client = client { req ->
            val page = req.url.queryParameter("page")?.toIntOrNull() ?: 1
            json(req, pageBody(page, totalCount = 4, ids = listOf(page * 10, page * 10 + 1)))
        }
        val cursor = FakeCursor(KisskhCursor(lastPage = 0))
        val syncer = KisskhSyncer(client, FakeStore(), cursor, maxPages = 5, now = { 7L })

        val result = runBlocking { syncer.sync(force = false) { _, _ -> } }

        assertTrue(result.isSuccess)
        assertEquals(4, result.getOrThrow())
        assertEquals(0, cursor.cursor.lastPage)
        assertEquals(1, cursor.cursor.nextPage)
        assertEquals(7L, cursor.cursor.lastSyncEpoch)
    }

    @Test
    fun `an empty page ends the walk and wraps`() {
        val client = client { req -> json(req, """{"page":2,"pageSize":2,"totalCount":4,"data":[]}""") }
        val cursor = FakeCursor(KisskhCursor(lastPage = 1))
        val syncer = KisskhSyncer(client, FakeStore(), cursor, maxPages = 3, now = { 5L })

        val result = runBlocking { syncer.sync(force = false) { _, _ -> } }

        assertTrue(result.isSuccess)
        assertEquals(0, result.getOrThrow())
        assertEquals(0, cursor.cursor.lastPage)
    }

    @Test
    fun `row carries the kisskh band, slug, year and episode count`() {
        val client = client { req ->
            val body = """{"page":1,"pageSize":1,"totalCount":1,"data":[""" +
                """{"id":6158,"title":"Hidden Love (2023)","thumbnail":"https://img.invalid/6158.jpg",""" +
                """"episodesCount":26,"label":"Remake Sub"}]}"""
            json(req, body)
        }
        val store = FakeStore()
        val syncer = KisskhSyncer(client, store, FakeCursor(), maxPages = 1, now = { 42L })
        runBlocking { syncer.sync(force = false) { _, _ -> } }

        val row = store.rows.single()
        assertEquals(CatalogIds.forKisskhDrama(6158), row.id)
        assertTrue(CatalogIds.isKisskh(row.id))
        assertEquals(6158, CatalogIds.kisskhDramaId(row.id))
        assertEquals("kisskh-6158", row.slug)
        assertEquals("Hidden Love (2023)", row.title)
        assertEquals(2023, row.year)
        assertEquals(26, row.episodesDeclared)
        assertEquals(26, row.episodeCount)
        assertEquals("drama/6158", row.originUrl)
        assertEquals("kisskh", row.source)
        assertEquals(Providers.KISSKH, row.providerId)
        assertEquals(ContentKind.SERIES.name, row.contentKind)
        assertEquals("TV", row.type)
        assertEquals("https://img.invalid/6158.jpg", row.poster)
        assertEquals(42L, row.updatedAtEpoch)
        assertNull(row.language)
        assertNull(row.detailFetchedAt)
    }

    @Test
    fun `a stored slug collision keeps the existing row and skips the incoming card`() {
        val ignored = CatalogIds.forKisskhDrama(10)
        val store = FakeStore(
            existing = mapOf(
                ignored to SlugStamp(id = ignored, slug = "someone-elses-slug", episodeCount = 3, detailFetchedAt = 9L),
            ),
        )
        val client = client { req -> json(req, pageBody(1, totalCount = 2, ids = listOf(10, 11))) }
        val syncer = KisskhSyncer(client, store, FakeCursor(), maxPages = 1, now = { 1L })
        runBlocking { syncer.sync(force = false) { _, _ -> } }

        assertEquals(1, store.rows.size)
        assertEquals(CatalogIds.forKisskhDrama(11), store.rows.single().id)
    }

    @Test
    fun `a detail pass episode count and timestamp survive a listing upsert`() {
        val firstId = CatalogIds.forKisskhDrama(10)
        val store = FakeStore(
            existing = mapOf(
                firstId to SlugStamp(id = firstId, slug = "kisskh-10", episodeCount = 50, detailFetchedAt = 99L),
            ),
        )
        val client = client { req -> json(req, pageBody(1, totalCount = 2, ids = listOf(10, 11))) }
        val syncer = KisskhSyncer(client, store, FakeCursor(), maxPages = 1, now = { 1L })
        runBlocking { syncer.sync(force = false) { _, _ -> } }

        val row = store.rows.single { it.id == firstId }
        assertEquals(50, row.episodeCount)
        assertEquals(99L, row.detailFetchedAt)
    }

    @Test
    fun `a first page failure is a failed run and leaves the cursor untouched`() {
        val client = client { req -> json(req, "boom", 500) }
        val store = FakeStore()
        val cursor = FakeCursor(KisskhCursor(lastPage = 3, lastSyncEpoch = 7L))
        val syncer = KisskhSyncer(client, store, cursor, maxPages = 2)

        val result = runBlocking { syncer.sync(force = false) { _, _ -> } }

        assertTrue(result.isFailure)
        assertTrue(store.rows.isEmpty())
        assertEquals(3, cursor.cursor.lastPage)
        assertEquals(7L, cursor.cursor.lastSyncEpoch)
    }

    @Test
    fun `a later page failure returns success with what was written`() {
        var calls = 0
        val client = client { req ->
            calls += 1
            if (calls == 1) json(req, pageBody(1, totalCount = 6, ids = listOf(10, 11)))
            else json(req, "boom", 500)
        }
        val store = FakeStore()
        val cursor = FakeCursor()
        val syncer = KisskhSyncer(client, store, cursor, maxPages = 3)

        val result = runBlocking { syncer.sync(force = false) { _, _ -> } }

        assertTrue(result.isSuccess)
        assertEquals(2, result.getOrThrow())
        assertEquals(1, cursor.cursor.lastPage)
        assertEquals(2, cursor.cursor.nextPage)
    }

    @Test
    fun `force restarts at page 1`() {
        val requests = mutableListOf<String>()
        val client = client { req ->
            requests += req.url.toString()
            val page = req.url.queryParameter("page")?.toIntOrNull() ?: 1
            json(req, pageBody(page, totalCount = 100, ids = listOf(page * 10, page * 10 + 1)))
        }
        val cursor = FakeCursor(KisskhCursor(lastPage = 5))
        val syncer = KisskhSyncer(client, FakeStore(), cursor, maxPages = 1)

        runBlocking { syncer.sync(force = true) { _, _ -> } }

        assertEquals(1, requests.size)
        assertTrue(requests.single().contains("page=1"))
        assertEquals(1, cursor.cursor.lastPage)
    }

    @Test
    fun `a detail endpoint failure leaves the listing rows intact`() = runBlocking {
        val client = client { req -> json(req, "not json") }
        val store = FakeStore()
        val result = KisskhSyncer(client, store, FakeCursor(), maxPages = 1).sync(force = false) { _, _ -> }

        assertTrue(result.isSuccess)
        assertEquals(0, result.getOrThrow())
        assertTrue(store.rows.isEmpty())
        assertFalse(CatalogIds.isKisskh(0))
    }

    private companion object {
        const val BASE = "https://kisskh.test"
    }
}

package com.animo.app.data.sync

import com.animo.app.data.local.dao.SlugStamp
import com.animo.app.data.local.entity.AnimeEntity
import com.animo.app.data.remote.provider.anivoflix.AnivoFlixCatalogue
import com.animo.app.data.remote.provider.anivoflix.AnivoFlixPage
import com.animo.app.data.remote.provider.anivoflix.AnivoFlixTitle
import com.animo.app.domain.model.CatalogIds
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnivoFlixSyncerTest {

    private class FakeCatalogue(
        private val pages: Map<Int, Result<List<AnivoFlixTitle>>>,
    ) : AnivoFlixCatalogue {
        val requests = mutableListOf<Int>()
        override val isConfigured: Boolean = true

        override suspend fun cataloguePage(offset: Int, limit: Int): Result<AnivoFlixPage> {
            requests += offset
            val result = pages[offset] ?: Result.success(emptyList())
            return result.map { titles ->
                AnivoFlixPage(
                    offset = offset,
                    titles = titles,
                    hasMore = titles.size >= limit,
                )
            }
        }
    }

    private class FakeStore(
        private val existing: Map<Int, SlugStamp> = emptyMap(),
    ) : AnivoFlixStore {
        val rows = mutableListOf<AnimeEntity>()
        override suspend fun slugStamps(ids: List<Int>): List<SlugStamp> =
            ids.mapNotNull { existing[it] }

        override suspend fun upsertAll(rows: List<AnimeEntity>) {
            this.rows += rows
        }
    }

    private class FakeCursor(var cursor: AnivoFlixCursor = AnivoFlixCursor()) : AnivoFlixCursorStore {
        override suspend fun read(): AnivoFlixCursor = cursor
        override suspend fun write(cursor: AnivoFlixCursor) {
            this.cursor = cursor
        }
    }

    private fun titles(count: Int, start: Int = 1): List<AnivoFlixTitle> =
        (start until start + count).map { index ->
            AnivoFlixTitle(
                id = "doc-$index",
                title = "Title $index",
                type = "Movie",
                year = 2020,
                languages = listOf("Hindi"),
            )
        }

    @Test
    fun `walks bounded pages and advances the cursor`() {
        val catalogue = FakeCatalogue(
            mapOf(
                0 to Result.success(titles(100, 1)),
                100 to Result.success(titles(100, 101)),
            ),
        )
        val store = FakeStore()
        val cursor = FakeCursor()
        val syncer = AnivoFlixSyncer(
            catalogue = catalogue,
            store = store,
            cursorStore = cursor,
            maxPages = 2,
            now = { 1_000L },
        )
        val progress = mutableListOf<Pair<Int, Int>>()

        val result = runBlocking { syncer.sync(force = false) { done, total -> progress += done to total } }

        assertTrue(result.isSuccess)
        assertEquals(200, result.getOrThrow())
        assertEquals(200, store.rows.size)
        assertEquals(listOf(0, 100), catalogue.requests)
        assertEquals(listOf(1 to 2, 2 to 2), progress)
        assertEquals(2, cursor.cursor.lastPage)
        assertEquals(3, cursor.cursor.nextPage)
        assertEquals(1_000L, cursor.cursor.lastSyncEpoch)
    }

    @Test
    fun `short page finishes the walk and wraps the cursor to page 1`() {
        val catalogue = FakeCatalogue(mapOf(0 to Result.success(titles(5))))
        val store = FakeStore()
        val cursor = FakeCursor()
        val syncer = AnivoFlixSyncer(catalogue, store, cursor, maxPages = 4)
        val progress = mutableListOf<Pair<Int, Int>>()

        val result = runBlocking { syncer.sync(force = false) { done, total -> progress += done to total } }

        assertTrue(result.isSuccess)
        assertEquals(5, store.rows.size)
        assertEquals(listOf(0), catalogue.requests)
        assertEquals(listOf(1 to 4), progress)
        assertEquals(AnivoFlixSyncer.MAX_PAGES, cursor.cursor.lastPage)
        assertEquals(1, cursor.cursor.nextPage)
    }

    @Test
    fun `a first page failure is a failed run and leaves the cursor untouched`() {
        val catalogue = FakeCatalogue(mapOf(300 to Result.failure(IllegalStateException("boom"))))
        val store = FakeStore()
        val cursor = FakeCursor(AnivoFlixCursor(lastPage = 3, lastSyncEpoch = 7L))
        val syncer = AnivoFlixSyncer(catalogue, store, cursor, maxPages = 2)

        val result = runBlocking { syncer.sync(force = false) { _, _ -> } }

        assertTrue(result.isFailure)
        assertTrue(store.rows.isEmpty())
        assertEquals(3, cursor.cursor.lastPage)
        // Cursor page 3 -> next page 4, offset 300.
        assertEquals(listOf(300), catalogue.requests)
    }

    @Test
    fun `a later page failure returns success with what was written`() {
        val catalogue = FakeCatalogue(
            mapOf(
                0 to Result.success(titles(100, 1)),
                100 to Result.failure(IllegalStateException("page two down")),
            ),
        )
        val store = FakeStore()
        val cursor = FakeCursor()
        val syncer = AnivoFlixSyncer(catalogue, store, cursor, maxPages = 3)

        val result = runBlocking { syncer.sync(force = false) { _, _ -> } }

        assertTrue(result.isSuccess)
        assertEquals(100, result.getOrThrow())
        assertEquals(100, store.rows.size)
        assertEquals(1, cursor.cursor.lastPage)
        assertEquals(2, cursor.cursor.nextPage)
        assertEquals(listOf(0, 100), catalogue.requests)
    }

    @Test
    fun `a hash collision keeps the stored row and skips the incoming title`() {
        val firstId = CatalogIds.forAnivoFlix("doc-1")
        val store = FakeStore(
            existing = mapOf(
                firstId to SlugStamp(
                    id = firstId,
                    slug = "someone-else",
                    episodeCount = 4,
                    detailFetchedAt = 99L,
                ),
            ),
        )
        val catalogue = FakeCatalogue(mapOf(0 to Result.success(titles(2))))
        val cursor = FakeCursor()
        val syncer = AnivoFlixSyncer(catalogue, store, cursor, maxPages = 1, now = { 42L })

        val result = runBlocking { syncer.sync(force = false) { _, _ -> } }

        assertTrue(result.isSuccess)
        assertEquals(1, result.getOrThrow())
        assertEquals(1, store.rows.size)
        assertEquals(CatalogIds.forAnivoFlix("doc-2"), store.rows.single().id)
        assertEquals("anivoflix", store.rows.single().providerId)
    }

    @Test
    fun `force restarts at page 1`() {
        val catalogue = FakeCatalogue(mapOf(0 to Result.success(titles(2))))
        val cursor = FakeCursor(AnivoFlixCursor(lastPage = 3, lastSyncEpoch = 9L))
        val syncer = AnivoFlixSyncer(catalogue, FakeStore(), cursor, maxPages = 1)

        val result = runBlocking { syncer.sync(force = true) { _, _ -> } }

        assertTrue(result.isSuccess)
        assertEquals(listOf(0), catalogue.requests)
    }

    @Test
    fun `unconfigured catalogue fails fast without touching the cursor`() {
        val catalogue = object : AnivoFlixCatalogue {
            override val isConfigured: Boolean = false
            override suspend fun cataloguePage(offset: Int, limit: Int): Result<AnivoFlixPage> =
                error("must not be called")
        }
        val cursor = FakeCursor(AnivoFlixCursor(lastPage = 2, lastSyncEpoch = 5L))
        val syncer = AnivoFlixSyncer(catalogue, FakeStore(), cursor, maxPages = 1)

        val result = runBlocking { syncer.sync(force = false) { _, _ -> } }

        assertTrue(result.isFailure)
        assertEquals(2, cursor.cursor.lastPage)
    }
}

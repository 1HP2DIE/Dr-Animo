package com.animo.app.data.sync

import com.animo.app.data.local.dao.SlugStamp
import com.animo.app.data.local.entity.AnimeEntity
import com.animo.app.data.remote.provider.movielink.MovieLinkBlockedException
import com.animo.app.data.remote.provider.movielink.MovieLinkCard
import com.animo.app.data.remote.provider.movielink.MovieLinkCatalogue
import com.animo.app.data.remote.provider.movielink.MovieLinkHttpException
import com.animo.app.data.remote.provider.movielink.MovieLinkKind
import com.animo.app.data.remote.provider.movielink.MovieLinkPage
import com.animo.app.data.remote.provider.movielink.MovieLinkParser
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The catalogue walk's contract: how many pages one run covers, that the cursor only ever moves
 * over contiguous committed pages, and that the prefetch window is bounded and never double-writes.
 *
 * The fakes are the two-method seams from `MovieLinkStore.kt`; the catalogue fake serves synthetic
 * cards so a page number is readable straight off the written slug (`"p7-c0"` is page 7's first
 * card) without a fixture per page.
 */
class MovieLinkSyncerTest {

    private class FakeCatalogue(
        override val isConfigured: Boolean = true,
        private val delayMs: Long = 0L,
        private val serve: suspend (Int) -> Result<MovieLinkPage>,
    ) : MovieLinkCatalogue {

        /** Page numbers whose request body actually ran, in start order. */
        val requests = mutableListOf<Int>()

        private val inFlight = AtomicInteger(0)
        val maxInFlight = AtomicInteger(0)

        override suspend fun cataloguePage(page: Int): Result<MovieLinkPage> {
            requests += page
            val now = inFlight.incrementAndGet()
            maxInFlight.updateAndGet { previous -> maxOf(previous, now) }
            try {
                if (delayMs > 0L) delay(delayMs)
                return serve(page)
            } finally {
                inFlight.decrementAndGet()
            }
        }

        override fun posterUrl(raw: String): String =
            if (raw.startsWith("http")) raw else "https://mirror.invalid/$raw"
    }

    private class FakeStore(
        private val existing: Map<Int, SlugStamp> = emptyMap(),
    ) : MovieLinkStore {
        val rows = mutableListOf<AnimeEntity>()

        /** One entry per upsert call, as the database saw them. */
        val upserts = mutableListOf<List<Int>>()

        override suspend fun slugStamps(ids: List<Int>): List<SlugStamp> =
            ids.mapNotNull { existing[it] }

        override suspend fun upsertAll(rows: List<AnimeEntity>) {
            this.rows += rows
            upserts += rows.map { it.id }
        }
    }

    private class FakeCursor(var cursor: MovieLinkCursor = MovieLinkCursor()) : MovieLinkCursorStore {
        /** Every value written to the cursor row, in order. */
        val writes = mutableListOf<Int>()

        override suspend fun read(): MovieLinkCursor = cursor

        override suspend fun write(cursor: MovieLinkCursor) {
            this.cursor = cursor
            writes += cursor.lastPage
        }
    }

    private fun cardsFor(page: Int, count: Int): List<MovieLinkCard> =
        List(count) { index ->
            val slug = "p$page-c$index"
            MovieLinkCard(
                seriesId = "movie/$slug",
                title = "Page $page Card $index",
                year = 2020,
                poster = "/img/$slug.jpg",
                kind = MovieLinkKind.MOVIE,
            )
        }

    private fun pageOf(page: Int, count: Int = 2, hasNext: Boolean = true): MovieLinkPage =
        MovieLinkPage(page = page, cards = cardsFor(page, count), hasNext = hasNext)

    private fun slugsOf(store: FakeStore): Set<String> = store.rows.map { it.slug }.toSet()

    @Test
    fun `walks two hundred pages in a single run and commits the cursor page by page`() = runBlocking {
        val catalogue = FakeCatalogue { page -> Result.success(pageOf(page)) }
        val store = FakeStore()
        val cursor = FakeCursor()
        val syncer = MovieLinkSyncer(
            catalogue = catalogue,
            store = store,
            cursorStore = cursor,
            maxPages = 200,
            batchPauseMs = 0L,
            now = { 1_000L },
        )

        val progress = mutableListOf<Pair<Int, Int>>()
        val result = syncer.sync(force = false) { done, total -> progress += done to total }

        assertTrue(result.isSuccess)
        assertEquals(400, result.getOrThrow())
        assertEquals((1..200).toList(), catalogue.requests.sorted())
        assertEquals(400, store.rows.size)
        assertEquals(400, store.rows.map { it.id }.distinct().size)
        assertEquals(400, slugsOf(store).size)
        assertEquals((1..200).toList(), cursor.writes)
        assertEquals(200, cursor.cursor.lastPage)
        assertEquals(1_000L, cursor.cursor.lastSyncEpoch)
        assertEquals((1..200).map { it to 200 }, progress)
    }

    @Test
    fun `the default budget walks the whole 529-page catalogue in three runs`() = runBlocking {
        assertTrue(
            "the default budget must cover the catalogue in at most three runs",
            MovieLinkParser.MAX_PAGE <= MovieLinkSyncer.DEFAULT_PAGES_PER_RUN * 3,
        )
        val catalogue = FakeCatalogue { page -> Result.success(pageOf(page, count = 1)) }
        val store = FakeStore()
        val cursor = FakeCursor()
        val syncer = MovieLinkSyncer(
            catalogue = catalogue,
            store = store,
            cursorStore = cursor,
            batchPauseMs = 0L,
            now = { 1_000L },
        )

        val runs = mutableListOf<List<Int>>()
        repeat(3) { index ->
            val before = catalogue.requests.size
            val result = syncer.sync(force = false) { _, _ -> }
            assertTrue("run ${index + 1} failed: ${result.exceptionOrNull()}", result.isSuccess)
            runs += catalogue.requests.subList(before, catalogue.requests.size).sorted()
        }

        assertEquals(listOf((1..180).toList(), (181..360).toList(), (361..529).toList()), runs)
        assertEquals(MovieLinkParser.MAX_PAGE, catalogue.requests.size)
        assertEquals((1..MovieLinkParser.MAX_PAGE).toList(), catalogue.requests.sorted())
        assertEquals(MovieLinkParser.MAX_PAGE, store.rows.size)
        assertEquals(MovieLinkParser.MAX_PAGE, slugsOf(store).size)
        assertEquals(MovieLinkParser.MAX_PAGE, cursor.cursor.lastPage)
        assertEquals(1, cursor.cursor.nextPage)

        // A finished catalogue wraps: the next run re-walks the head, where new titles appear.
        val head = MovieLinkSyncer(
            catalogue = catalogue,
            store = FakeStore(),
            cursorStore = cursor,
            maxPages = 1,
            batchPauseMs = 0L,
            now = { 1_000L },
        )
        val before = catalogue.requests.size
        assertTrue(head.sync(force = false) { _, _ -> }.isSuccess)
        assertEquals(listOf(1), catalogue.requests.subList(before, catalogue.requests.size))
        assertEquals(1, cursor.cursor.lastPage)
    }

    @Test
    fun `a failed page stops the cursor on the last contiguous success and drops prefetched pages`() = runBlocking {
        var broken: Int? = 4
        val catalogue = FakeCatalogue { page ->
            if (page == broken) {
                Result.failure(MovieLinkHttpException(503, "HTTP 503 on index page"))
            } else {
                Result.success(pageOf(page, count = 1))
            }
        }
        val store = FakeStore()
        val cursor = FakeCursor()
        val syncer = MovieLinkSyncer(
            catalogue = catalogue,
            store = store,
            cursorStore = cursor,
            maxPages = 10,
            concurrency = 4,
            batchPauseMs = 0L,
            now = { 1_000L },
        )

        val first = syncer.sync(force = false) { _, _ -> }

        assertTrue(first.isSuccess)
        assertEquals(3, first.getOrThrow())
        assertEquals(listOf(1, 2, 3), cursor.writes)
        assertEquals(3, cursor.cursor.lastPage)
        assertEquals(4, cursor.cursor.nextPage)
        assertEquals(setOf("p1-c0", "p2-c0", "p3-c0"), slugsOf(store))

        // The next run retries the gap and then carries on from it — no page skipped, none doubled.
        broken = null
        catalogue.requests.clear()
        val second = syncer.sync(force = false) { _, _ -> }

        assertTrue(second.isSuccess)
        assertEquals(10, second.getOrThrow())
        assertEquals((4..13).toList(), catalogue.requests.sorted())
        assertEquals(13, cursor.cursor.lastPage)
        assertEquals((1..13).map { "p$it-c0" }.toSet(), slugsOf(store))
        assertEquals(13, store.rows.size)
    }

    @Test
    fun `a first page failure is a failed run and leaves the cursor untouched`() = runBlocking {
        val catalogue = FakeCatalogue { page ->
            if (page == 8) {
                Result.failure(MovieLinkBlockedException(403, "HTTP 403 on index page"))
            } else {
                Result.success(pageOf(page, count = 1))
            }
        }
        val store = FakeStore()
        val cursor = FakeCursor(MovieLinkCursor(lastPage = 7, lastSyncEpoch = 11L))
        val syncer = MovieLinkSyncer(
            catalogue = catalogue,
            store = store,
            cursorStore = cursor,
            maxPages = 5,
            batchPauseMs = 0L,
        )

        val result = syncer.sync(force = false) { _, _ -> }

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is MovieLinkBlockedException)
        assertTrue(store.rows.isEmpty())
        assertTrue(cursor.writes.isEmpty())
        assertEquals(7, cursor.cursor.lastPage)
        assertEquals(11L, cursor.cursor.lastSyncEpoch)
        assertTrue("the failing first page must have been requested", 8 in catalogue.requests)
    }

    @Test
    fun `a blocked page mid-walk stops cleanly on the last contiguous page`() = runBlocking {
        val catalogue = FakeCatalogue { page ->
            if (page == 6) {
                Result.failure(MovieLinkBlockedException(403, "challenge on index page (HTTP 403)"))
            } else {
                Result.success(pageOf(page, count = 1))
            }
        }
        val store = FakeStore()
        val cursor = FakeCursor()
        val syncer = MovieLinkSyncer(
            catalogue = catalogue,
            store = store,
            cursorStore = cursor,
            maxPages = 12,
            batchPauseMs = 0L,
            now = { 1_000L },
        )

        val result = syncer.sync(force = false) { _, _ -> }

        assertTrue(result.isSuccess)
        assertEquals(5, result.getOrThrow())
        assertEquals(listOf(1, 2, 3, 4, 5), cursor.writes)
        assertEquals(5, cursor.cursor.lastPage)
        assertEquals(setOf("p1-c0", "p2-c0", "p3-c0", "p4-c0", "p5-c0"), slugsOf(store))
    }

    @Test
    fun `a thrown page exception is reported as a failed page, not an aborted run`() = runBlocking {
        val catalogue = FakeCatalogue { page ->
            if (page == 4) throw IOException("mirror rotated")
            Result.success(pageOf(page, count = 1))
        }
        val store = FakeStore()
        val cursor = FakeCursor()
        val syncer = MovieLinkSyncer(
            catalogue = catalogue,
            store = store,
            cursorStore = cursor,
            maxPages = 10,
            batchPauseMs = 0L,
            now = { 1_000L },
        )

        val result = syncer.sync(force = false) { _, _ -> }

        assertTrue(result.isSuccess)
        assertEquals(3, result.getOrThrow())
        assertEquals(listOf(1, 2, 3), cursor.writes)
        assertEquals(setOf("p1-c0", "p2-c0", "p3-c0"), slugsOf(store))
    }

    @Test
    fun `force restarts at page 1 and a resumed run starts at the stored cursor`() = runBlocking {
        val catalogue = FakeCatalogue { page -> Result.success(pageOf(page, count = 1)) }
        val store = FakeStore()
        val cursor = FakeCursor(MovieLinkCursor(lastPage = 100, lastSyncEpoch = 5L))
        val syncer = MovieLinkSyncer(
            catalogue = catalogue,
            store = store,
            cursorStore = cursor,
            maxPages = 2,
            concurrency = 1,
            batchPauseMs = 0L,
            now = { 1_000L },
        )

        assertTrue(syncer.sync(force = false) { _, _ -> }.isSuccess)
        assertEquals(listOf(101, 102), catalogue.requests.sorted())
        assertEquals(102, cursor.cursor.lastPage)

        catalogue.requests.clear()
        assertTrue(syncer.sync(force = true) { _, _ -> }.isSuccess)
        assertEquals(listOf(1, 2), catalogue.requests.sorted())
        assertEquals(2, cursor.cursor.lastPage)
        assertEquals(setOf("p101-c0", "p102-c0", "p1-c0", "p2-c0"), slugsOf(store))
    }

    @Test
    fun `the fetch window is bounded and every page is written once, in order`() = runBlocking {
        val catalogue = FakeCatalogue(delayMs = 15L) { page -> Result.success(pageOf(page, count = 2)) }
        val store = FakeStore()
        val cursor = FakeCursor()
        val syncer = MovieLinkSyncer(
            catalogue = catalogue,
            store = store,
            cursorStore = cursor,
            maxPages = 20,
            concurrency = 4,
            batchPauseMs = 0L,
            now = { 3L },
        )

        val result = syncer.sync(force = false) { _, _ -> }

        assertTrue(result.isSuccess)
        assertEquals(40, result.getOrThrow())
        assertTrue(
            "expected a pipelined window, saw ${catalogue.maxInFlight.get()} in flight",
            catalogue.maxInFlight.get() in 2..4,
        )
        assertEquals((1..20).toList(), catalogue.requests.sorted())
        assertEquals(20, catalogue.requests.distinct().size)
        // Fetch order is concurrent; commit order is still page order.
        assertEquals((1..20).toList(), cursor.writes)
        assertEquals(40, store.rows.size)
        assertEquals(40, store.rows.map { it.id }.distinct().size)
        assertEquals(40, slugsOf(store).size)
        // One upsert per page: a prefetched page never writes twice.
        assertEquals(20, store.upserts.size)
    }

    @Test
    fun `the fetch window is clamped to the concurrency ceiling`() = runBlocking {
        val catalogue = FakeCatalogue(delayMs = 10L) { page -> Result.success(pageOf(page, count = 1)) }
        val syncer = MovieLinkSyncer(
            catalogue = catalogue,
            store = FakeStore(),
            cursorStore = FakeCursor(),
            maxPages = 12,
            concurrency = 99,
            batchPauseMs = 0L,
        )

        assertTrue(syncer.sync(force = false) { _, _ -> }.isSuccess)

        val peak = catalogue.maxInFlight.get()
        assertTrue("expected a bounded window, saw $peak in flight", peak in 2..MovieLinkSyncer.MAX_CONCURRENCY)
    }

    @Test
    fun `an empty page ends the walk, discards prefetched pages and wraps the cursor`() = runBlocking {
        val catalogue = FakeCatalogue { page ->
            when (page) {
                1, 2 -> Result.success(pageOf(page, count = 1))
                3 -> Result.success(MovieLinkPage(page = 3, cards = emptyList(), hasNext = false))
                else -> Result.success(pageOf(page, count = 1))
            }
        }
        val store = FakeStore()
        val cursor = FakeCursor()
        val syncer = MovieLinkSyncer(
            catalogue = catalogue,
            store = store,
            cursorStore = cursor,
            maxPages = 10,
            concurrency = 4,
            batchPauseMs = 0L,
            now = { 1_000L },
        )

        val result = syncer.sync(force = false) { _, _ -> }

        assertTrue(result.isSuccess)
        assertEquals(2, result.getOrThrow())
        assertEquals(listOf(1, 2, MovieLinkParser.MAX_PAGE), cursor.writes)
        assertEquals(MovieLinkParser.MAX_PAGE, cursor.cursor.lastPage)
        assertEquals(1, cursor.cursor.nextPage)
        assertEquals(setOf("p1-c0", "p2-c0"), slugsOf(store))
    }

    @Test
    fun `a small breather lands between window-sized batches and never after the last page`() = runBlocking {
        val waits = mutableListOf<Long>()
        val catalogue = FakeCatalogue { page -> Result.success(pageOf(page, count = 1)) }
        val syncer = MovieLinkSyncer(
            catalogue = catalogue,
            store = FakeStore(),
            cursorStore = FakeCursor(),
            maxPages = 8,
            concurrency = 2,
            batchPauseMs = 150L,
            pause = { waits += it },
        )

        assertTrue(syncer.sync(force = false) { _, _ -> }.isSuccess)

        assertEquals(listOf(150L, 150L, 150L), waits)
    }

    @Test
    fun `cancellation stops the walk with the cursor on the last committed page`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val catalogue = FakeCatalogue { page ->
            if (page == 4) gate.await()
            Result.success(pageOf(page, count = 1))
        }
        val store = FakeStore()
        val cursor = FakeCursor()
        val syncer = MovieLinkSyncer(
            catalogue = catalogue,
            store = store,
            cursorStore = cursor,
            maxPages = 12,
            concurrency = 4,
            batchPauseMs = 0L,
        )
        val reachedThree = CompletableDeferred<Unit>()

        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            syncer.sync(force = false) { done, _ -> if (done == 3) reachedThree.complete(Unit) }
        }

        reachedThree.await()
        job.cancelAndJoin()

        assertTrue(job.isCancelled)
        assertEquals(listOf(1, 2, 3), cursor.writes)
        assertEquals(3, cursor.cursor.lastPage)
        assertEquals(3, store.rows.size)
    }

    @Test
    fun `a second walk is refused while one is running`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val catalogue = FakeCatalogue { page ->
            if (page == 1) gate.await()
            Result.success(pageOf(page, count = 1))
        }
        val syncer = MovieLinkSyncer(
            catalogue = catalogue,
            store = FakeStore(),
            cursorStore = FakeCursor(),
            maxPages = 1,
            batchPauseMs = 0L,
        )

        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            syncer.sync(force = false) { _, _ -> }
        }
        val second = syncer.sync(force = false) { _, _ -> }

        assertTrue(second.isFailure)
        assertEquals("movielink sync already running", second.exceptionOrNull()?.message)

        gate.complete(Unit)
        first.join()
    }
}

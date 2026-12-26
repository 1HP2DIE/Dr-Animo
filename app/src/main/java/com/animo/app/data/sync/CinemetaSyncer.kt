package com.animo.app.data.sync

import com.animo.app.data.local.dao.AnimeDao
import com.animo.app.data.local.dao.SlugStamp
import com.animo.app.data.local.dao.SyncCursorDao
import com.animo.app.data.local.entity.AnimeEntity
import com.animo.app.data.local.entity.SyncCursorEntity
import com.animo.app.data.remote.provider.cinemeta.CinemetaClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex

/**
 * Pulls the Cinemeta movie/TV catalogue into the `anime` table, a bounded number of pages at a
 * time.
 *
 * ## Why bounded, and why a cursor
 * The addon publishes six catalogs (`movie`/`series` × `top`/`year`/`imdbRating`), 50 records per
 * page. Walking all of them in one go is dozens of requests and long enough that the user closes
 * the app mid-run, so one call walks at most [maxPages] pages and stores where it stopped. The next
 * call continues from there; when the walk reaches the last catalog it wraps to the first, because
 * `top` is popularity-ordered and the head is what changes. `force` restarts at the first page.
 *
 * ## What a page write may touch
 * - **Only its own rows.** Ids come from `CatalogIds.forCinemetaKey`, inside the Cinemeta band.
 * - **Nothing is deleted.** A title that leaves a catalog keeps its row; the detail screen and
 *   favourites still work, and a re-listing upserts over the same id.
 * - **A hash collision loses one card, not a row.** Two keys mapping onto one id are
 *   indistinguishable by id, so an existing row whose `slug` differs is left alone and the incoming
 *   card is skipped (first writer wins).
 *
 * ## Failure shape
 * A first-page failure is a failed run (nothing was written, the cursor did not move). A later page
 * failure stops the walk and returns **success** with what was written: the cursor sits on the last
 * committed page, so the next run retries exactly the failed page. Cancellation is rethrown
 * untouched.
 *
 * @param maxPages pages per call. Clamped to at least 1 and to the catalogue length.
 * @param now epoch **seconds**, the unit `updatedAtEpoch` carries; injectable for tests.
 * @param log one-line trace sink, no `android.util.Log` so the class runs on the JVM.
 */
class CinemetaSyncer(
    private val client: CinemetaClient,
    private val store: CinemetaStore,
    private val cursorStore: CinemetaCursorStore,
    private val maxPages: Int = DEFAULT_PAGES_PER_RUN,
    private val now: () -> Long = { System.currentTimeMillis() / 1000L },
    private val log: (String) -> Unit = {},
) {

    /** A second concurrent walk would write the same cursor from two places; refuse instead. */
    private val mutex = Mutex()

    /**
     * Walks up to [maxPages] catalog pages and upserts their records.
     *
     * @param force ignore the stored cursor and restart at the first catalog.
     * @param onProgress `(pages done this run, pages planned for this run)` — 1-based, monotone,
     *   emitted only after a page's rows are committed.
     * @return the number of rows written, or the failure that stopped the run before its first page.
     */
    suspend fun sync(
        force: Boolean,
        onProgress: suspend (done: Int, total: Int) -> Unit,
    ): Result<Int> {
        if (!mutex.tryLock()) {
            return Result.failure(IllegalStateException("cinemeta sync already running"))
        }
        try {
            return walk(force, onProgress)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun walk(
        force: Boolean,
        onProgress: suspend (done: Int, total: Int) -> Unit,
    ): Result<Int> {
        val totalPages = CATALOGS.size * PAGES_PER_CATALOG
        val planned = maxPages.coerceIn(1, totalPages)
        val cursor = if (force) CinemetaCursor() else cursorStore.read()
        var globalPage = cursor.nextPage.coerceIn(0, totalPages - 1)
        var written = 0
        var pagesDone = 0

        while (pagesDone < planned) {
            val catalogIndex = globalPage / PAGES_PER_CATALOG
            val pageInCatalog = globalPage % PAGES_PER_CATALOG
            val (kind, catalogId) = CATALOGS[catalogIndex]
            val skip = pageInCatalog * CinemetaClient.PAGE_SIZE

            val page = client.catalog(kind = kind, catalogId = catalogId, skip = skip)
                .getOrElse { error ->
                    if (pagesDone == 0) {
                        log("cinemeta first page failed: ${error.javaClass.simpleName}")
                        return Result.failure(error)
                    }
                    log("cinemeta page $globalPage failed after $written rows: ${error.javaClass.simpleName}")
                    return Result.success(written)
                }

            val rows = page.metas.map { meta -> CinemetaRows.row(meta, previous = null, now = now()) }
            val ids = rows.map { it.id }
            val stamps = if (ids.isEmpty()) emptyList() else store.slugStamps(ids)
            val byId = stamps.associateBy { it.id }
            val accepted = rows.mapNotNull { row ->
                val existing = byId[row.id]
                if (existing != null && existing.slug != row.slug) {
                    log("cinemeta collision on ${row.id}: keeping ${existing.slug}, skipping ${row.slug}")
                    return@mapNotNull null
                }
                row.copy(
                    episodeCount = maxOf(row.episodeCount, existing?.episodeCount ?: 0),
                    detailFetchedAt = existing?.detailFetchedAt,
                )
            }
            if (accepted.isNotEmpty()) {
                store.upsertAll(accepted)
                written += accepted.size
            }

            pagesDone += 1
            emit(onProgress, pagesDone, planned)

            val exhausted = page.metas.size < CinemetaClient.PAGE_SIZE ||
                pageInCatalog == PAGES_PER_CATALOG - 1
            val next = if (exhausted) {
                (catalogIndex + 1) * PAGES_PER_CATALOG
            } else {
                globalPage + 1
            }
            globalPage = if (next >= totalPages) 0 else next
            cursorStore.write(CinemetaCursor(lastPage = globalPage, lastSyncEpoch = now()))
        }

        log("cinemeta wrote $written rows over $pagesDone pages")
        return Result.success(written)
    }

    private suspend fun emit(
        onProgress: suspend (done: Int, total: Int) -> Unit,
        done: Int,
        total: Int,
    ) {
        runCatching { onProgress(done, total) }
    }

    companion object {
        /** Pages walked per catalog before moving on (50 records each → 1,000 titles per catalog). */
        const val PAGES_PER_CATALOG = 20

        /** Pages per sync call (~30 s at the addon's cadence). */
        const val DEFAULT_PAGES_PER_RUN = 12

        /** The six catalogs, in walk order. */
        val CATALOGS: List<Pair<String, String>> = CinemetaClient.CATALOGS
    }
}

/**
 * Where the Cinemeta walk stopped, in domain terms.
 *
 * [lastPage] is the **next** global page to fetch (0-based across the flattened catalog list), so
 * a run that is cancelled or fails mid-way resumes exactly where it stopped.
 */
data class CinemetaCursor(
    val lastPage: Int = 0,
    val lastSyncEpoch: Long = 0L,
) {
    val nextPage: Int get() = lastPage.coerceAtLeast(0)
}

/** The two reads and one write the syncer needs from the `anime` table. */
interface CinemetaStore {
    suspend fun slugStamps(ids: List<Int>): List<SlugStamp>
    suspend fun upsertAll(rows: List<AnimeEntity>)
}

/** [CinemetaStore] over the real DAO. Writes nothing but `anime` rows. */
class RoomCinemetaStore(private val animeDao: AnimeDao) : CinemetaStore {
    override suspend fun slugStamps(ids: List<Int>): List<SlugStamp> =
        if (ids.isEmpty()) emptyList() else animeDao.slugStampsFor(ids)

    override suspend fun upsertAll(rows: List<AnimeEntity>) {
        if (rows.isNotEmpty()) animeDao.upsertAll(rows)
    }
}

/** Persistence seam for [CinemetaCursor]. */
interface CinemetaCursorStore {
    suspend fun read(): CinemetaCursor
    suspend fun write(cursor: CinemetaCursor)
}

/** [CinemetaCursorStore] over [SyncCursorDao], one row per provider. */
class RoomCinemetaCursorStore(
    private val dao: SyncCursorDao,
    private val provider: String = "cinemeta",
) : CinemetaCursorStore {
    override suspend fun read(): CinemetaCursor =
        dao.find(provider)?.let { CinemetaCursor(it.lastPage, it.lastSyncEpoch) } ?: CinemetaCursor()

    override suspend fun write(cursor: CinemetaCursor) {
        dao.put(SyncCursorEntity(provider, cursor.lastPage, cursor.lastSyncEpoch))
    }
}

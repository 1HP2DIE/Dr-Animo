package com.animo.app.data.sync

import com.animo.app.data.local.dao.AnimeDao
import com.animo.app.data.local.dao.SlugStamp
import com.animo.app.data.local.dao.SyncCursorDao
import com.animo.app.data.local.entity.AnimeEntity
import com.animo.app.data.local.entity.SyncCursorEntity
import com.animo.app.data.remote.provider.kisskh.KisskhCard
import com.animo.app.data.remote.provider.kisskh.KisskhCatalogue
import com.animo.app.domain.model.CatalogIds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex

/**
 * Pulls the KissKH drama listing into the `anime` table, a bounded number of pages at a time.
 *
 * ## Why bounded, and why a cursor
 * The catalogue is ~10,800 dramas at 100 cards per page (~108 pages). Walking it in one go is a long
 * paced run that outlives a worker slot, so one call walks at most [maxPages] pages and stores where
 * it stopped. The next call continues from there; when the walk reaches the last page (the response
 * carries `totalCount`) it wraps to page 1, because the listing is newest-first and the head is what
 * changes. `force` restarts at page 1, still bounded by [maxPages].
 *
 * ## What a page write may touch
 * - **Only its own rows.** Ids come from [CatalogIds.forKisskhDrama],
 *   inside the KissKH band; no other catalogue can be addressed.
 * - **Nothing is deleted.** A title that leaves the listing keeps its row.
 * - **A slug conflict loses one card, not a row.** The band is a direct id mapping, so a conflict
 *   can only mean a foreign row already owns the id or slug; the stored row wins.
 *
 * ## Failure shape
 * A first-page failure is a failed run (nothing written, cursor untouched). A later page failure
 * stops the walk and returns **success** with what was written: the cursor sits on the last
 * committed page, so the next run retries exactly the failed page. Cancellation is rethrown.
 *
 * @param maxPages pages per call. Clamped to at least 1.
 * @param now epoch **seconds**, the unit `updatedAtEpoch` carries; injectable for tests.
 * @param log one-line trace sink, no `android.util.Log` so the class runs on the JVM.
 */
class KisskhSyncer(
    private val catalogue: KisskhCatalogue,
    private val store: KisskhStore,
    private val cursorStore: KisskhCursorStore,
    private val maxPages: Int = DEFAULT_PAGES_PER_RUN,
    private val now: () -> Long = { System.currentTimeMillis() / 1000L },
    private val log: (String) -> Unit = {},
) {

    /** A second concurrent walk would write the same cursor from two places; refuse instead. */
    private val mutex = Mutex()

    /**
     * Walks up to [maxPages] listing pages and upserts their cards.
     *
     * @param force ignore the stored cursor and restart at page 1.
     * @param onProgress `(pages done this run, pages planned for this run)` — emitted only after a
     *   page's rows are committed, so it can never run ahead of the database.
     * @return the number of rows written, or the failure that stopped the run before its first page.
     */
    suspend fun sync(
        force: Boolean,
        onProgress: suspend (done: Int, total: Int) -> Unit,
    ): Result<Int> {
        if (!catalogue.isConfigured) {
            return Result.failure(IllegalStateException("KissKH catalogue base is not configured"))
        }
        if (!mutex.tryLock()) {
            return Result.failure(IllegalStateException("kisskh sync already running"))
        }
        try {
            return walk(force, onProgress)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            log("kisskh sync aborted: ${error.javaClass.simpleName}")
            return Result.failure(error)
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun walk(
        force: Boolean,
        onProgress: suspend (done: Int, total: Int) -> Unit,
    ): Result<Int> {
        val start = if (force) 1 else cursorStore.read().nextPage
        val planned = maxPages.coerceAtLeast(1)

        var written = 0
        var done = 0
        var lastPage = start - 1

        for (offset in 0 until planned) {
            val page = start + offset
            currentCoroutineContext().ensureActive()

            val parsed = catalogue.cataloguePage(page).getOrElse { error ->
                if (done == 0) {
                    log("kisskh page $page failed before anything was written: ${error.javaClass.simpleName}")
                    return Result.failure(error)
                }
                log("kisskh page $page failed after $done page(s) — resuming there next run")
                return Result.success(written)
            }

            written += writePage(parsed.cards)
            done += 1
            lastPage = page

            // An empty page or the reported total is the end signal. Reaching the end wraps the
            // cursor to page 1 so the next run re-walks the newest-first head.
            val end = parsed.isEmpty || !parsed.hasNext
            if (end) {
                log("kisskh page $page is the catalogue end — cursor wraps to page 1")
                lastPage = 0
            }

            persist(lastPage)
            emit(onProgress, done, planned)
            if (end) break
        }

        log("kisskh sync: $written rows over $done page(s) from page $start")
        return Result.success(written)
    }

    // ------------------------------------------------------------------ writing

    private suspend fun writePage(cards: List<KisskhCard>): Int {
        if (cards.isEmpty()) return 0

        val candidates = ArrayList<Candidate>(cards.size)
        for (card in cards) {
            if (card.id <= 0) {
                log("kisskh: card with id ${card.id} is invalid — skipped")
                continue
            }
            val slug = KisskhRows.slugOf(card)
            val id = runCatching {
                CatalogIds.forKisskhDrama(card.id)
            }.getOrNull() ?: continue
            if (!CatalogIds.isKisskh(id)) {
                log("kisskh: card '${card.id}' does not map into the id band — skipped")
                continue
            }
            candidates += Candidate(id = id, slug = slug, card = card)
        }
        if (candidates.isEmpty()) return 0

        val stored: Map<Int, SlugStamp> =
            store.slugStamps(candidates.map { it.id }.distinct()).associateBy { it.id }

        val at = now()
        val rows = ArrayList<AnimeEntity>(candidates.size)
        val claimed = HashSet<Int>(candidates.size)

        for (candidate in candidates) {
            if (!claimed.add(candidate.id)) {
                log("kisskh: duplicate drama ${candidate.card.id} on this page — skipped")
                continue
            }
            val previous = stored[candidate.id]
            if (previous != null && previous.slug != candidate.slug) {
                log(
                    "kisskh: id ${candidate.id} already holds slug '${previous.slug}' — " +
                        "kept the stored row",
                )
                continue
            }
            val row = try {
                KisskhRows.row(
                    card = candidate.card,
                    previous = previous,
                    poster = catalogue.posterUrl(candidate.card.poster),
                    now = at,
                )
            } catch (error: Exception) {
                log("kisskh: '${candidate.slug}' is unmappable: ${error.message}")
                continue
            }
            rows += row
        }

        if (rows.isEmpty()) return 0
        return upsert(rows)
    }

    private suspend fun upsert(rows: List<AnimeEntity>): Int =
        try {
            store.upsertAll(rows)
            rows.size
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            log("kisskh: page upsert failed (${error.message}) — retrying row by row")
            var written = 0
            for (row in rows) {
                try {
                    store.upsertAll(listOf(row))
                    written += 1
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (rowError: Throwable) {
                    log("kisskh: row ${row.id} ('${row.slug}') rejected: ${rowError.message}")
                }
            }
            written
        }

    private suspend fun persist(lastPage: Int) {
        try {
            cursorStore.write(KisskhCursor(lastPage = lastPage, lastSyncEpoch = now()))
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            log("kisskh: could not persist cursor at page $lastPage: ${error.javaClass.simpleName}")
        }
    }

    private suspend fun emit(
        onProgress: suspend (done: Int, total: Int) -> Unit,
        done: Int,
        total: Int,
    ) {
        try {
            onProgress(done, total)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            log("kisskh: progress callback threw: ${error.javaClass.simpleName}")
        }
    }

    private data class Candidate(
        val id: Int,
        val slug: String,
        val card: KisskhCard,
    )

    companion object {
        /** Pages per run: 25 × 100 cards = 2,500 dramas (~13 s at the client's 500 ms spacing). */
        const val DEFAULT_PAGES_PER_RUN = 25
    }
}

/**
 * Where the KissKH walk stopped, in domain terms.
 *
 * [lastPage] is the last page **fully written** — not the next page to fetch — so a run that is
 * cancelled, killed or fails mid-way resumes at [nextPage] and can never skip a half-committed page.
 * `0` means "never synced" or "wrapped at the end", both of which start at page 1.
 */
data class KisskhCursor(
    val lastPage: Int = 0,
    val lastSyncEpoch: Long = 0L,
) {
    val nextPage: Int get() = lastPage.coerceAtLeast(0) + 1
}

/** The two reads and one write the syncer needs from the `anime` table. */
interface KisskhStore {
    suspend fun slugStamps(ids: List<Int>): List<SlugStamp>
    suspend fun upsertAll(rows: List<AnimeEntity>)
}

/** [KisskhStore] over the real DAO. Writes nothing but `anime` rows. */
class RoomKisskhStore(private val animeDao: AnimeDao) : KisskhStore {
    override suspend fun slugStamps(ids: List<Int>): List<SlugStamp> =
        if (ids.isEmpty()) emptyList() else animeDao.slugStampsFor(ids)

    override suspend fun upsertAll(rows: List<AnimeEntity>) {
        if (rows.isNotEmpty()) animeDao.upsertAll(rows)
    }
}

/** Persistence seam for [KisskhCursor]. */
interface KisskhCursorStore {
    suspend fun read(): KisskhCursor
    suspend fun write(cursor: KisskhCursor)
}

/** [KisskhCursorStore] over [SyncCursorDao], one row per provider. */
class RoomKisskhCursorStore(
    private val dao: SyncCursorDao,
    private val provider: String = KisskhCatalogue.PROVIDER_ID,
) : KisskhCursorStore {
    override suspend fun read(): KisskhCursor =
        dao.find(provider)?.let { KisskhCursor(it.lastPage, it.lastSyncEpoch) } ?: KisskhCursor()

    override suspend fun write(cursor: KisskhCursor) {
        dao.put(SyncCursorEntity(provider, cursor.lastPage, cursor.lastSyncEpoch))
    }
}

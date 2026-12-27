package com.animo.app.data.sync

import com.animo.app.data.local.dao.AnimeDao
import com.animo.app.data.local.dao.SlugStamp
import com.animo.app.data.local.dao.SyncCursorDao
import com.animo.app.data.local.entity.AnimeEntity
import com.animo.app.data.local.entity.SyncCursorEntity
import com.animo.app.data.remote.provider.anivoflix.AnivoFlixCatalogue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex

/**
 * Where the AnivoFlix Firestore walk stopped, in domain terms.
 *
 * [lastPage] is the last page **fully written** to Room (1-based); [nextPage] is the page the next
 * run starts from, wrapping to 1 when [lastPage] reached the catalogue ceiling. A run that ends
 * because the page came back short writes [MAX_PAGE] to force the next run back to page 1, since
 * the listing is small and the head is what changes.
 */
data class AnivoFlixCursor(
    val lastPage: Int = 0,
    val lastSyncEpoch: Long = 0L,
) {
    val nextPage: Int
        get() = if (lastPage >= AnivoFlixSyncer.MAX_PAGES) 1 else (lastPage + 1).coerceAtLeast(1)

    companion object {
        const val MAX_PAGE = AnivoFlixSyncer.MAX_PAGES
    }
}

/** The two reads and one write the AnivoFlix syncer needs from the `anime` table. */
interface AnivoFlixStore {
    suspend fun slugStamps(ids: List<Int>): List<SlugStamp>
    suspend fun upsertAll(rows: List<AnimeEntity>)
}

/** [AnivoFlixStore] over the real DAO. Writes nothing but `anime` rows. */
class RoomAnivoFlixStore(private val animeDao: AnimeDao) : AnivoFlixStore {
    override suspend fun slugStamps(ids: List<Int>): List<SlugStamp> =
        if (ids.isEmpty()) emptyList() else animeDao.slugStampsFor(ids)

    override suspend fun upsertAll(rows: List<AnimeEntity>) {
        if (rows.isNotEmpty()) animeDao.upsertAll(rows)
    }
}

/** Persistence seam for [AnivoFlixCursor]. */
interface AnivoFlixCursorStore {
    suspend fun read(): AnivoFlixCursor
    suspend fun write(cursor: AnivoFlixCursor)
}

/** [AnivoFlixCursorStore] over [SyncCursorDao], one row per provider. */
class RoomAnivoFlixCursorStore(
    private val dao: SyncCursorDao,
    private val provider: String = AnivoFlixCatalogue.PROVIDER_ID,
) : AnivoFlixCursorStore {
    override suspend fun read(): AnivoFlixCursor =
        dao.find(provider)?.let { AnivoFlixCursor(it.lastPage, it.lastSyncEpoch) } ?: AnivoFlixCursor()

    override suspend fun write(cursor: AnivoFlixCursor) {
        dao.put(SyncCursorEntity(provider, cursor.lastPage, cursor.lastSyncEpoch))
    }
}

/**
 * Pulls the AnivoFlix Firestore catalogue into the `anime` table, a bounded number of pages at a
 * time.
 *
 * Each page is one structured-query read (`limit`/`offset` over `movies` ordered by `__name__`).
 * One call walks at most [maxPages] pages and stores where it stopped; the next call continues from
 * the next page, wrapping to page 1 after the short final page. `force` restarts at page 1.
 *
 * Only ids from [com.animo.app.domain.model.CatalogIds.forAnivoFlix] are written, so the other
 * catalogues cannot be addressed. A slug collision keeps the stored row (first writer wins), a
 * first-page failure is a failed run with the cursor untouched, and a later-page failure returns
 * success with the rows already committed so the next run retries the failed page. Cancellation is
 * rethrown untouched.
 */
class AnivoFlixSyncer(
    private val catalogue: AnivoFlixCatalogue,
    private val store: AnivoFlixStore,
    private val cursorStore: AnivoFlixCursorStore,
    private val maxPages: Int = DEFAULT_PAGES_PER_RUN,
    private val now: () -> Long = { System.currentTimeMillis() / 1000L },
    private val log: (String) -> Unit = {},
) {

    private val mutex = Mutex()

    suspend fun sync(
        force: Boolean,
        onProgress: suspend (done: Int, total: Int) -> Unit,
    ): Result<Int> {
        if (!catalogue.isConfigured) {
            return Result.failure(IllegalStateException("AnivoFlix Firestore catalogue is not configured"))
        }
        if (!mutex.tryLock()) {
            return Result.failure(IllegalStateException("anivoflix sync already running"))
        }
        try {
            return walk(force, onProgress)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            log("anivoflix sync aborted: ${error.javaClass.simpleName}")
            return Result.failure(error)
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun walk(
        force: Boolean,
        onProgress: suspend (done: Int, total: Int) -> Unit,
    ): Result<Int> {
        val start = if (force) 1 else cursorStore.read().nextPage.coerceIn(1, MAX_PAGES)
        val planned = minOf(maxPages.coerceAtLeast(1), MAX_PAGES - start + 1)

        var written = 0
        var done = 0
        var lastPage = start - 1
        var finished = false

        for (page in start until start + planned) {
            currentCoroutineContext().ensureActive()
            val offset = (page - 1) * AnivoFlixCatalogue.PAGE_SIZE

            val parsed = catalogue.cataloguePage(offset, AnivoFlixCatalogue.PAGE_SIZE)
                .getOrElse { error ->
                    if (done == 0) {
                        log("anivoflix page $page failed before anything was written: ${error.javaClass.simpleName}")
                        return Result.failure(error)
                    }
                    log("anivoflix page $page failed after $done page(s) — resuming there next run")
                    return Result.success(written)
                }

            written += writePage(parsed.titles)
            done += 1
            lastPage = page
            if (parsed.titles.size < AnivoFlixCatalogue.PAGE_SIZE || !parsed.hasMore) {
                log("anivoflix page $page ended the catalogue (${parsed.titles.size} titles)")
                lastPage = MAX_PAGES
                finished = true
            }

            persist(lastPage)
            emit(onProgress, done, planned)
            if (finished) break
        }

        log("anivoflix sync: $written rows over $done page(s) from page $start")
        return Result.success(written)
    }

    private suspend fun writePage(titles: List<com.animo.app.data.remote.provider.anivoflix.AnivoFlixTitle>): Int {
        if (titles.isEmpty()) return 0

        val candidates = ArrayList<Candidate>(titles.size)
        for (title in titles) {
            val id = runCatching { com.animo.app.domain.model.CatalogIds.forAnivoFlix(title.id) }.getOrNull()
                ?: continue
            if (!com.animo.app.domain.model.CatalogIds.isAnivoFlix(id)) {
                log("anivoflix: '${title.id}' does not map into the id band — skipped")
                continue
            }
            val slug = AnivoFlixRows.slugOf(title)
            if (slug == "anivoflix-") continue
            candidates += Candidate(id = id, slug = slug, title = title)
        }
        if (candidates.isEmpty()) return 0

        val stored: Map<Int, SlugStamp> =
            store.slugStamps(candidates.map { it.id }.distinct()).associateBy { it.id }
        val at = now()
        val rows = ArrayList<AnimeEntity>(candidates.size)
        val claimed = HashSet<Int>(candidates.size)

        for (candidate in candidates) {
            if (!claimed.add(candidate.id)) {
                log("anivoflix: '${candidate.slug}' collides with another card on this page — skipped")
                continue
            }
            val previous = stored[candidate.id]
            if (previous != null && previous.slug != candidate.slug) {
                log("anivoflix: hash collision at ${candidate.id} — kept the stored row")
                continue
            }
            val row = try {
                AnivoFlixRows.row(candidate.title, previous, at)
            } catch (error: Exception) {
                log("anivoflix: '${candidate.slug}' is unmappable: ${error.javaClass.simpleName}")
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
            log("anivoflix: page upsert failed (${error.javaClass.simpleName}) — retrying row by row")
            var written = 0
            for (row in rows) {
                try {
                    store.upsertAll(listOf(row))
                    written += 1
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (rowError: Throwable) {
                    log("anivoflix: row ${row.id} rejected: ${rowError.javaClass.simpleName}")
                }
            }
            written
        }

    private suspend fun persist(lastPage: Int) {
        try {
            cursorStore.write(AnivoFlixCursor(lastPage = lastPage, lastSyncEpoch = now()))
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            log("anivoflix: could not persist cursor at page $lastPage: ${error.javaClass.simpleName}")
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
            log("anivoflix: progress callback threw: ${error.javaClass.simpleName}")
        }
    }

    private data class Candidate(
        val id: Int,
        val slug: String,
        val title: com.animo.app.data.remote.provider.anivoflix.AnivoFlixTitle,
    )

    companion object {
        /**
         * Pages per run. The measured catalogue (~555 documents) is 6 pages of 100, so one bounded
         * run covers it; the walk still stops early on the short final page, and 8 leaves headroom
         * for growth. A manual "Sync now" forces page 1, so it must be able to reach the end.
         */
        const val DEFAULT_PAGES_PER_RUN = 8

        /** Hard ceiling for a runaway offset. */
        const val MAX_PAGES = 100
    }
}

package com.animo.app.data.sync

import com.animo.app.data.local.entity.AnimeEntity
import com.animo.app.data.remote.provider.cinemeta.CinemetaClient
import com.animo.app.data.remote.provider.movielink.MovieLinkCatalogue
import com.animo.app.domain.model.CatalogIds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex

/**
 * On-demand catalogue lookup for a search query.
 *
 * The background sync walkers are deliberately bounded (12 Cinemeta pages, 25 MovieLink pages per
 * run), so a freshly installed build only holds a slice of each catalogue and a local-only search
 * misses everything the walker has not reached yet. This asks the catalogues that publish a search
 * endpoint — Cinemeta (`movie`/`series` search) and MovieLink (`/search?q=`) — and upserts the hits
 * into the same `anime` table the local search reads, so the Room flow re-emits with them.
 *
 * It writes through [CinemetaStore] (the same slug-stamp seam the syncers use), never deletes a row
 * and refuses to run two lookups at once. Failure is silent: a search that cannot reach a catalogue
 * simply leaves the local results as they were.
 */
class RemoteSearch(
    private val cinemeta: CinemetaClient?,
    private val movieLink: MovieLinkCatalogue?,
    private val store: CinemetaStore,
    private val now: () -> Long = { System.currentTimeMillis() / 1000L },
    private val log: (String) -> Unit = {},
) {

    private val mutex = Mutex()

    /** Upserts matching titles and returns how many rows were written. A skipped lookup returns 0. */
    suspend fun search(query: String): Int {
        val q = query.trim().replace(Regex("\\s+"), " ")
        if (q.length < MIN_QUERY_CHARS) return 0
        if (!mutex.tryLock()) return 0
        try {
            val written = searchCinemeta(q) + searchMovieLink(q)
            if (written > 0) log("remote search '$q' wrote $written rows")
            return written
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            log("remote search '$q' failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
            return 0
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun searchCinemeta(q: String): Int {
        val client = cinemeta ?: return 0
        val at = now()
        val rows = ArrayList<AnimeEntity>()
        for (kind in KINDS) {
            val page = client.catalog(kind = kind, catalogId = "top", search = q).getOrNull() ?: continue
            for (meta in page.metas) {
                if (meta.imdbId.isBlank()) continue
                rows += CinemetaRows.row(meta, previous = null, now = at)
            }
        }
        return upsert(rows)
    }

    private suspend fun searchMovieLink(q: String): Int {
        val catalogue = movieLink ?: return 0
        val cards = catalogue.searchCards(q).getOrNull().orEmpty()
        if (cards.isEmpty()) return 0
        val at = now()
        val rows = ArrayList<AnimeEntity>()
        for (card in cards) {
            val slug = MovieLinkRows.slugOf(card)
            if (slug.isEmpty()) continue
            val id = runCatching { CatalogIds.forSlug(card.seriesId) }.getOrNull() ?: continue
            if (!CatalogIds.isMovieLink(id)) continue
            val row = try {
                MovieLinkRows.row(
                    card = card,
                    previous = null,
                    poster = catalogue.posterUrl(card.poster),
                    now = at,
                )
            } catch (error: Exception) {
                log("remote search movielink: '${card.seriesId}' unmappable: ${error.message}")
                continue
            }
            rows += row
        }
        return upsert(rows)
    }

    /**
     * Same guards the sync walkers apply: carry forward the detail pass's state and let the stored
     * row win when two slugs hash onto one id.
     */
    private suspend fun upsert(rows: List<AnimeEntity>): Int {
        if (rows.isEmpty()) return 0
        val stored = store.slugStamps(rows.map { it.id }.distinct()).associateBy { it.id }
        val accepted = rows.mapNotNull { row ->
            val existing = stored[row.id]
            if (existing != null && existing.slug != row.slug) return@mapNotNull null
            row.copy(
                episodeCount = maxOf(row.episodeCount, existing?.episodeCount ?: 0),
                detailFetchedAt = existing?.detailFetchedAt ?: row.detailFetchedAt,
            ).keepingEnrichment(existing)
        }
        if (accepted.isEmpty()) return 0
        return try {
            store.upsertAll(accepted)
            accepted.size
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            log("remote search: batch upsert failed (${error.message}) — retrying row by row")
            var written = 0
            for (row in accepted) {
                try {
                    store.upsertAll(listOf(row))
                    written += 1
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (rowError: Throwable) {
                    log("remote search: row ${row.id} ('${row.slug}') rejected: ${rowError.message}")
                }
            }
            written
        }
    }

    companion object {
        /** One letter matches half a catalogue; from two letters a lookup is worth a request. */
        const val MIN_QUERY_CHARS = 2

        private val KINDS = listOf("movie", "series")
    }
}

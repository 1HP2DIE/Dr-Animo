package com.animo.app.data.sync

import com.animo.app.data.local.dao.AniIdRow
import com.animo.app.data.local.dao.AnimeDao
import com.animo.app.domain.model.TmdbRef

/**
 * Fills `anime.tmdbId` / `anime.imdbId` on original-catalogue rows from their AniList id through
 * `api.ani.zip/mappings` (research/TMDB_FREE.md), so the TMDB-keyed stream servers can serve anime
 * rows too.
 *
 * The work is a bounded queue: [AnimeDao.aniRowsAwaitingTmdb] only returns rows that still have
 * `tmdbId IS NULL`, so each run makes progress without a cursor, and a mapping miss simply leaves
 * the row in place (it is retried on a later run; nothing is stored for a miss). Rows are filled
 * one by one, sequential on purpose, to stay inside api.ani.zip's polite rate.
 */
class AnimeTmdbBackfill(
    private val rows: suspend (Int) -> List<AniIdRow>,
    private val save: suspend (id: Int, tmdbId: Int, imdbId: String?) -> Unit,
    private val lookup: suspend (anilistId: String, malId: String?) -> TmdbRef?,
    private val log: (String) -> Unit = {},
    private val perRun: Int = DEFAULT_LIMIT,
) {

    /** @return how many rows received a TMDB id this run. */
    suspend fun backfill(limit: Int = perRun): Int {
        if (limit <= 0) return 0
        val candidates = runCatching { rows(limit) }.getOrElse { error ->
            log("tmdb backfill: queue unreadable (${error.javaClass.simpleName})")
            return 0
        }
        if (candidates.isEmpty()) return 0

        var filled = 0
        var missed = 0
        for (row in candidates) {
            val anilistId = row.aniId?.trim().orEmpty()
            if (anilistId.isEmpty()) continue
            val malId = row.malId?.trim()?.takeIf { it.isNotEmpty() }
            val ref = runCatching { lookup(anilistId, malId) }.getOrNull()
            if (ref == null) {
                missed++
                continue
            }
            runCatching { save(row.id, ref.id, ref.imdbId) }
                .onSuccess { filled++ }
                .onFailure { log("tmdb backfill: save failed for id=${row.id} (${it.javaClass.simpleName})") }
        }
        log("tmdb backfill: $filled/${candidates.size} rows mapped ($missed unresolved)")
        return filled
    }

    companion object {
        /** One run's ceiling — a polite request budget, not a catalogue-wide pass. */
        const val DEFAULT_LIMIT = 40

        fun fromDao(
            dao: AnimeDao,
            lookup: suspend (anilistId: String, malId: String?) -> TmdbRef?,
            log: (String) -> Unit = {},
        ): AnimeTmdbBackfill = AnimeTmdbBackfill(
            rows = { dao.aniRowsAwaitingTmdb(it) },
            save = { id, tmdbId, imdbId -> dao.updateTmdb(id, tmdbId, imdbId) },
            lookup = lookup,
            log = log,
        )
    }
}

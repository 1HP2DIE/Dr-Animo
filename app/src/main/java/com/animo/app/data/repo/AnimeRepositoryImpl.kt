package com.animo.app.data.repo

import androidx.room.withTransaction
import androidx.sqlite.db.SimpleSQLiteQuery
import com.animo.app.data.local.AnimoDatabase
import com.animo.app.data.local.FilterSql
import com.animo.app.data.local.FtsQuery
import com.animo.app.data.local.dao.AnimeDao
import com.animo.app.data.local.dao.EpisodeDao
import com.animo.app.data.local.dao.ProgressDao
import com.animo.app.data.local.dao.ProviderCount
import com.animo.app.data.local.entity.EpisodeEntity
import com.animo.app.data.local.entity.ProgressEntity
import com.animo.app.data.local.filterFacetsOf
import com.animo.app.data.local.toDomain
import com.animo.app.data.sync.CatalogSyncer
import com.animo.app.data.sync.EpisodeBackfill
import com.animo.app.domain.model.Anime
import com.animo.app.domain.model.CatalogIds
import com.animo.app.domain.model.CatalogueCounts
import com.animo.app.domain.model.ContentKind
import com.animo.app.domain.model.Episode
import com.animo.app.domain.model.FilterFacets
import com.animo.app.domain.model.Filters
import com.animo.app.domain.model.Providers
import com.animo.app.domain.model.SyncProgress
import com.animo.app.domain.model.SyncState
import com.animo.app.domain.repo.AnimeRepository
import com.animo.app.domain.repo.ContinueWatchingItem
import com.animo.app.domain.repo.HistoryEntry
import com.animo.app.domain.repo.ProgressPoint
import com.animo.app.domain.repo.EpisodeProgress
import com.animo.app.domain.repo.HindiCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * Room is the source of truth; the UI never waits on the network. Every list here is a pure Room
 * Flow, so a screen renders instantly on a cold, offline start (ARCHITECTURE.md non-negotiable 5).
 *
 * The two network entry points ([refreshCatalog], [ensureEpisodes]) are the only suspension points
 * that can block, and both are triggered by explicit user or WorkManager intent.
 */
class AnimeRepositoryImpl(
    private val db: AnimoDatabase,
    private val animeDao: AnimeDao,
    private val episodeDao: EpisodeDao,
    private val progressDao: ProgressDao,
    private val catalogSyncer: CatalogSyncer,
    private val episodeBackfill: EpisodeBackfill,
    /**
     * Read lazily, not captured: the Hindi layer is registered after the container is built, and this
     * repository is a process-wide singleton that must see that registration.
     */
    private val hindiCatalog: () -> HindiCatalog? = { null },
    /**
     * The movielinkbd catalogue: its own id space below Hindi, and the only thing that knows how to
     * turn a `movie/<slug>` page into episode rows. Lazy for the same reason as [hindiCatalog] — the
     * provider is registered after the container is built, and this repository is a process-wide
     * singleton that must see that registration.
     */
    private val movieLinkStream: () -> MovieLinkStreamRepository? = { null },
    /**
     * The Cinemeta catalogue: its own id space below MovieLink, and the only thing that knows how
     * to turn a `series/tt…` page key into episode rows. Lazy for the same reason as the others.
     */
    private val cinemetaStream: () -> CinemetaStreamRepository? = { null },
    /**
     * The KissKH drama catalogue: catalogue-only, its episode list comes from the detail endpoint
     * and playback answers a typed "no source" failure. Lazy like the others.
     */
    private val kisskhStream: () -> KisskhStreamRepository? = { null },
    /**
     * The AnivoFlix catalogue: Firestore episodes + the embed-chain playback resolver. Lazy like
     * the others — the repository is built before the Firestore-backed catalogue is registered.
     */
    private val anivoFlixStream: () -> AnivoFlixStreamRepository? = { null },
    /**
     * Stamps "Last sync" after a catalogue walk that actually finished.
     *
     * Kept as a lambda instead of a settings dependency: the repository has no Context, and the UI
     * layer is the only place that knows where the timestamp lives. Calling it here (rather than
     * from one screen) is what makes the value true for the worker and the drawer's Sync now too,
     * which previously only recorded it if Settings happened to be open.
     */
    private val recordSynced: suspend (Long) -> Unit = {},
) : AnimeRepository {

    private val _sync = MutableStateFlow(SyncProgress(0, 0, SyncState.IDLE))

    override val sync: Flow<SyncProgress> = _sync.asStateFlow()

    // ---------------------------------------------------------------- reads

    override fun observeRecent(limit: Int): Flow<List<Anime>> =
        animeDao.observeRecent(limit).map { rows -> rows.map { it.toDomain() } }

    override fun observeRecentOriginal(limit: Int): Flow<List<Anime>> =
        animeDao.observeRecentOriginal(limit).map { rows -> rows.map { it.toDomain() } }

    override fun observeRecentHindi(limit: Int): Flow<List<Anime>> =
        animeDao.observeRecentHindi(limit).map { rows -> rows.map { it.toDomain() } }

    override fun observeTopRated(limit: Int): Flow<List<Anime>> =
        animeDao.observeTopRated(limit).map { rows -> rows.map { it.toDomain() } }

    override fun observeRecentCinemeta(limit: Int): Flow<List<Anime>> =
        animeDao.observeRecentCinemeta(limit).map { rows -> rows.map { it.toDomain() } }

    override suspend fun counts(): CatalogueCounts = withContext(Dispatchers.IO) {
        CatalogueCounts(
            original = animeDao.countOriginal(),
            hindi = animeDao.countHindi(),
        )
    }

    override fun search(
        query: String,
        filters: Filters,
        limit: Int,
        offset: Int,
    ): Flow<List<Anime>> {
        // `null` means "nothing searchable in the box" and the statement then has no FTS clause at
        // all — an empty search lists the whole (filtered) catalogue instead of matching nothing.
        val statement = FilterSql.build(
            match = FtsQuery.build(query),
            filters = filters,
            limit = limit,
            offset = offset,
        )
        return animeDao
            .observeFiltered(SimpleSQLiteQuery(statement.sql, statement.args.toTypedArray()))
            .map { rows -> rows.map { it.toDomain() } }
    }

    /**
     * Built from the catalogue, never the network, so the filter sheet is populated on a cold,
     * offline start and can never offer a value that returns an empty screen. Recomputed per
     * emission (no cached copy that could outlive a sync) off the main thread.
     *
     * The per-row projection answers five facets; language and provider are whole-table
     * vocabularies (one DISTINCT, one GROUP BY), so they are read per emission instead of being
     * folded into the projection — the same invalidation triggers both, so the sheet still cannot
     * go stale against the grid.
     */
    override fun observeFacets(): Flow<FilterFacets> =
        animeDao.observeFacetRows()
            .map { rows ->
                filterFacetsOf(rows).copy(
                    languages = animeDao.languagesPresent(),
                    countries = animeDao.countriesPresent(),
                    providers = orderedProviders(animeDao.countsByProvider()),
                )
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    /**
     * Provider ids in [Providers.ALL] order, so the chips and the provider page never reorder
     * themselves between emissions. A provider the build does not know about yet is kept (and sorted
     * last) instead of being hidden, and a blank bucket — only reachable if a writer forgot the
     * column — is dropped rather than shown as an unnamed chip.
     */
    private fun orderedProviders(counts: List<ProviderCount>): List<String> {
        val present = counts.filter { it.count > 0 }.map { it.providerId }.toSet()
        val known = Providers.ALL.map { it.id }.filter { it in present }
        val unknown = present
            .filter { id -> id.isNotBlank() && Providers.spec(id) == null }
            .sorted()
        return known + unknown
    }

    override fun observeAnime(id: Int): Flow<Anime?> =
        animeDao.observeById(id).map { row -> row?.toDomain() }

    override fun observeEpisodes(animeId: Int): Flow<List<Episode>> =
        episodeDao.observeForAnime(animeId).map { rows -> rows.map { it.toDomain() } }

    override fun observeContinueWatching(limit: Int): Flow<List<Anime>> =
        // Derived from the richer query so both shelves share one ordering rule (most recently
        // touched episode first) instead of two SQL statements that could drift apart.
        observeContinueWatchingItems(limit).map { items -> items.map { it.anime } }

    override fun observeContinueWatchingItems(limit: Int): Flow<List<ContinueWatchingItem>> =
        progressDao.observeContinueWatching(limit).map { rows ->
            rows.map { row ->
                ContinueWatchingItem(
                    anime = row.anime.toDomain(),
                    episodeNumber = row.episodeNumber,
                    positionMs = row.positionMs,
                    durationMs = row.durationMs,
                )
            }
        }

    override fun observeHistory(limit: Int): Flow<List<HistoryEntry>> =
        progressDao.observeHistory(limit).map { rows ->
            rows.map { row ->
                HistoryEntry(
                    episodeId = row.episodeId,
                    animeId = row.animeId,
                    animeTitle = row.animeTitle,
                    poster = row.poster,
                    episodeNumber = row.episodeNumber,
                    episodeTitle = row.episodeTitle,
                    positionMs = row.positionMs,
                    durationMs = row.durationMs,
                    updatedAtMs = row.updatedAtMs,
                )
            }
        }

    /**
     * One query for the season, not one per cell: `progress` is indexed on `animeId`, so this stays
     * a single index scan however many episodes a title has, and Room re-runs it on every write to
     * the table (the player's `saveProgress`) without the screen being re-opened.
     */
    override fun observeEpisodeProgress(animeId: Int): Flow<Map<Long, EpisodeProgress>> =
        progressDao.observeForAnime(animeId).map { rows ->
            rows.associate { row ->
                row.episodeId to EpisodeProgress(
                    positionMs = row.positionMs,
                    durationMs = row.durationMs,
                    updatedAtMs = row.updatedAtMs,
                )
            }
        }

    override suspend fun catalogSize(): Int = animeDao.count()

    // ---------------------------------------------------------------- writes / network

    override suspend fun refreshCatalog(force: Boolean): Result<Unit> {
        val result = catalogSyncer.sync(force) { progress -> _sync.value = progress }
        if (result.isSuccess) runCatching { recordSynced(System.currentTimeMillis()) }
        return result
    }

    override suspend fun ensureEpisodes(animeId: Int): Result<Unit> = when {
        // AnivoFlix rows keep their episodes in a Firestore subcollection tree.
        CatalogIds.isAnivoFlix(animeId) -> ensureAnivoFlixEpisodes(animeId)
        // Cinemeta titles sit below the MovieLink band and read their list from the meta endpoint.
        CatalogIds.isCinemeta(animeId) -> ensureCinemetaEpisodes(animeId)
        // KissKH dramas sit above the Hindi bands and read their list from the detail endpoint.
        CatalogIds.isKisskh(animeId) -> ensureKisskhEpisodes(animeId)
        // movielink titles are below the Hindi range and read their list from the provider page too.
        MovieLinkIds.isMovieLink(animeId) -> ensureMovieLinkEpisodes(animeId)
        // Hindi rows resolve their episode list from the provider page, not from the API.
        animeId < 0 -> ensureHindiEpisodes(animeId)
        else -> episodeBackfill.ensure(animeId)
    }

    /** Manual refresh: the detail screen's button must really ask again, not replay the cache policy. */
    override suspend fun refreshEpisodes(animeId: Int): Result<Unit> = when {
        CatalogIds.isAnivoFlix(animeId) -> ensureAnivoFlixEpisodes(animeId, force = true)
        CatalogIds.isCinemeta(animeId) -> ensureCinemetaEpisodes(animeId, force = true)
        CatalogIds.isKisskh(animeId) -> ensureKisskhEpisodes(animeId, force = true)
        MovieLinkIds.isMovieLink(animeId) -> ensureMovieLinkEpisodes(animeId, force = true)
        animeId < 0 -> ensureHindiEpisodes(animeId, force = true)
        else -> episodeBackfill.refetch(animeId).map { }
    }

    /**
     * AnivoFlix stores episodes in a Firestore subcollection tree (`seasons` → `episodes`), read
     * through the registered stream repository. Each row keeps the episode's embed link; playback
     * resolves that link, so nothing is invented here. A re-open is free once rows exist.
     */
    private suspend fun ensureAnivoFlixEpisodes(animeId: Int, force: Boolean = false): Result<Unit> {
        val repository = anivoFlixStream()
            ?: return Result.failure(IllegalStateException("AnivoFlix catalogue is not available"))
        if (!force && episodeDao.countForAnime(animeId) > 0) return Result.success(Unit)

        val row = animeDao.findById(animeId)
            ?: return Result.failure(IllegalStateException("no AnivoFlix title with id $animeId"))

        return repository.episodes(animeId, row.originUrl).map { episodes ->
            val fetchedAt = System.currentTimeMillis()
            db.withTransaction {
                episodeDao.upsertAll(
                    episodes.map { episode ->
                        EpisodeEntity(
                            episodeId = episode.id,
                            animeId = animeId,
                            number = episode.number,
                            title = episode.title,
                            jpTitle = "",
                            embedId = episode.embedId,
                            subUrl = episode.subUrl,
                            dubUrl = episode.dubUrl,
                            updatedAt = "",
                            updatedAtEpoch = episode.updatedAtEpoch,
                        )
                    },
                )
                val owner = row.providerId.ifBlank { Providers.ANIVOFLIX }
                animeDao.updateDetailMeta(
                    id = animeId,
                    count = episodes.size,
                    fetchedAt = fetchedAt,
                    contentKind = ContentKind.infer(owner, row.type, episodes.size).name,
                )
            }
        }
    }

    /**
     * The movielink index has no episode API either: the list is the `#mlbdEpisodeDownloads` grid of the
     * title page, and each cell's `/p/<token>` is the player itself. A re-open is free once rows exist,
     * for the same reason as the Hindi branch — the page fetch is the expensive part and must not be
     * repeated just to draw a list.
     *
     * The rows are written with ids derived from `(animeId, number)` ([MovieLinkIds.episodeId]), so a
     * second sync upserts the same keys instead of appending a duplicate list.
     */
    private suspend fun ensureMovieLinkEpisodes(animeId: Int, force: Boolean = false): Result<Unit> {
        val repository = movieLinkStream()
            ?: return Result.failure(IllegalStateException("MovieLink catalogue is not available"))
        if (!force && episodeDao.countForAnime(animeId) > 0) return Result.success(Unit)

        val row = animeDao.findById(animeId)
            ?: return Result.failure(IllegalStateException("no MovieLink title with id $animeId"))

        return repository.episodes(animeId, row.originUrl).map { episodes ->
            val fetchedAt = System.currentTimeMillis()
            db.withTransaction {
                episodeDao.upsertAll(
                    episodes.map { episode ->
                        EpisodeEntity(
                            episodeId = episode.id,
                            animeId = animeId,
                            number = episode.number,
                            title = episode.title,
                            jpTitle = "",
                            embedId = episode.embedId,
                            subUrl = episode.subUrl,
                            dubUrl = episode.dubUrl,
                            updatedAt = "",
                            updatedAtEpoch = episode.updatedAtEpoch,
                        )
                    },
                )
                val owner = row.providerId.ifBlank { Providers.MOVIE_LINK }
                animeDao.updateDetailMeta(
                    id = animeId,
                    count = episodes.size,
                    fetchedAt = fetchedAt,
                    contentKind = ContentKind.infer(owner, row.type, episodes.size).name,
                )
            }
        }
    }

    /**
     * Cinemeta has no episode API either: the list is the title's meta (`videos[]`). A film is one
     * playable entry; a series' episodes are numbered positionally with `S{season} · Ep {episode}`
     * in the title. A re-open is free once rows exist.
     */
    private suspend fun ensureCinemetaEpisodes(animeId: Int, force: Boolean = false): Result<Unit> {
        val repository = cinemetaStream()
            ?: return Result.failure(IllegalStateException("Cinemeta catalogue is not available"))
        if (!force && episodeDao.countForAnime(animeId) > 0) return Result.success(Unit)

        val row = animeDao.findById(animeId)
            ?: return Result.failure(IllegalStateException("no Cinemeta title with id $animeId"))

        return repository.episodes(animeId, row.originUrl).map { episodes ->
            val fetchedAt = System.currentTimeMillis()
            db.withTransaction {
                episodeDao.upsertAll(
                    episodes.map { episode ->
                        EpisodeEntity(
                            episodeId = episode.id,
                            animeId = animeId,
                            number = episode.number,
                            title = episode.title,
                            jpTitle = "",
                            embedId = episode.embedId,
                            subUrl = episode.subUrl,
                            dubUrl = episode.dubUrl,
                            updatedAt = "",
                            updatedAtEpoch = episode.updatedAtEpoch,
                        )
                    },
                )
                val owner = row.providerId.ifBlank { Providers.CINEMETA }
                animeDao.updateDetailMeta(
                    id = animeId,
                    count = episodes.size,
                    fetchedAt = fetchedAt,
                    contentKind = ContentKind.infer(owner, row.type, episodes.size).name,
                )
            }
        }
    }

    /**
     * The drama catalogue has no separate episode endpoint either: the list is the title's detail
     * record (`episodes[]`). Rows carry real episode metadata but no stream link; playback then
     * answers the typed "no source" failure instead of inventing one. A re-open is free once rows
     * exist.
     */
    private suspend fun ensureKisskhEpisodes(animeId: Int, force: Boolean = false): Result<Unit> {
        val repository = kisskhStream()
            ?: return Result.failure(IllegalStateException("KissKH catalogue is not available"))
        if (!force && episodeDao.countForAnime(animeId) > 0) return Result.success(Unit)

        val row = animeDao.findById(animeId)
            ?: return Result.failure(IllegalStateException("no KissKH title with id $animeId"))

        return repository.episodes(animeId, row.originUrl).map { episodes ->
            val fetchedAt = System.currentTimeMillis()
            db.withTransaction {
                episodeDao.upsertAll(
                    episodes.map { episode ->
                        EpisodeEntity(
                            episodeId = episode.id,
                            animeId = animeId,
                            number = episode.number,
                            title = episode.title,
                            jpTitle = "",
                            embedId = episode.embedId,
                            subUrl = episode.subUrl,
                            dubUrl = episode.dubUrl,
                            updatedAt = "",
                            updatedAtEpoch = episode.updatedAtEpoch,
                        )
                    },
                )
                val owner = row.providerId.ifBlank { Providers.KISSKH }
                animeDao.updateDetailMeta(
                    id = animeId,
                    count = episodes.size,
                    fetchedAt = fetchedAt,
                    contentKind = ContentKind.infer(owner, row.type, episodes.size).name,
                )
            }
        }
    }

    /**
     * There is no episode endpoint for a Hindi provider, so the list is parsed from the title page and
     * cached the same way. A re-open is free once rows exist, which matters because the resolve chain
     * (page -> embed -> decrypt) is the expensive part and must not be repeated just to draw a list.
     */
    private suspend fun ensureHindiEpisodes(animeId: Int, force: Boolean = false): Result<Unit> {
        val catalog = hindiCatalog()
            ?: return Result.failure(IllegalStateException("Hindi catalogue is not available"))
        if (!force && episodeDao.countForAnime(animeId) > 0) return Result.success(Unit)

        val row = animeDao.findById(animeId)
            ?: return Result.failure(IllegalStateException("no Hindi title with id $animeId"))

        return catalog.episodes(animeId, row.originUrl).map { episodes ->
            val fetchedAt = System.currentTimeMillis()
            db.withTransaction {
                episodeDao.upsertAll(
                    episodes.map { episode ->
                        EpisodeEntity(
                            episodeId = episode.id,
                            animeId = animeId,
                            number = episode.number,
                            title = episode.title,
                            jpTitle = "",
                            embedId = episode.embedId,
                            subUrl = episode.subUrl,
                            dubUrl = episode.dubUrl,
                            updatedAt = "",
                            updatedAtEpoch = episode.updatedAtEpoch,
                        )
                    },
                )
                val owner = row.providerId.ifBlank { Providers.HINDI }
                animeDao.updateDetailMeta(
                    id = animeId,
                    count = episodes.size,
                    fetchedAt = fetchedAt,
                    contentKind = ContentKind.infer(owner, row.type, episodes.size).name,
                )
            }
        }
    }

    override suspend fun saveProgress(
        animeId: Int,
        episodeId: Long,
        positionMs: Long,
        durationMs: Long,
    ) {
        val position = positionMs.coerceAtLeast(0L)
        val duration = durationMs.coerceAtLeast(0L)
        progressDao.upsert(
            ProgressEntity(
                episodeId = episodeId,
                animeId = animeId,
                // Clamped so a bad player callback can never write a position past the end.
                positionMs = if (duration > 0L) position.coerceAtMost(duration) else position,
                durationMs = duration,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    override suspend fun progressFor(episodeId: Long): Long =
        progressDao.positionFor(episodeId) ?: 0L

    override suspend fun setWatched(animeId: Int, episodeIds: List<Long>, watched: Boolean) {
        if (episodeIds.isEmpty()) return
        // One transaction, so the progress flows emit once for the whole batch.
        db.withTransaction {
            val chunks = episodeIds.chunked(SQL_VARIABLE_CHUNK)
            if (!watched) {
                chunks.forEach { progressDao.clearEpisodes(it) }
                return@withTransaction
            }
            val durations = chunks.flatMap { progressDao.rowsFor(it) }.associate { it.episodeId to it.durationMs }
            // Ends at "now", so nothing is stamped in the future.
            val base = System.currentTimeMillis() - (episodeIds.size - 1)
            progressDao.upsertAll(
                episodeIds.mapIndexed { index, episodeId ->
                    // An unknown length becomes 1 ms: position = duration still reads as finished.
                    val duration = durations[episodeId]?.takeIf { it > 0L } ?: 1L
                    ProgressEntity(
                        episodeId = episodeId,
                        animeId = animeId,
                        positionMs = duration,
                        durationMs = duration,
                        updatedAt = base + index,
                    )
                },
            )
        }
    }

    override suspend fun clearProgressForAnime(animeId: Int) {
        progressDao.clearForAnime(animeId)
    }

    override suspend fun restoreProgress(points: List<ProgressPoint>) {
        if (points.isEmpty()) return
        progressDao.upsertAll(
            points.map { point ->
                ProgressEntity(
                    episodeId = point.episodeId,
                    animeId = point.animeId,
                    positionMs = point.positionMs.coerceAtLeast(0L),
                    durationMs = point.durationMs.coerceAtLeast(0L),
                    updatedAt = point.updatedAtMs,
                )
            },
        )
    }

    /**
     * One indexed lookup (`progress` is indexed on `animeId`, ordered by `updatedAt DESC LIMIT 1`),
     * matching the continue-watching query's idea of "last touched".
     */
    override suspend fun latestWatchedEpisodeId(animeId: Int): Long? =
        withContext(Dispatchers.IO) { progressDao.latestForAnime(animeId)?.episodeId }

    /** Exposed for the detail screen's resume row without leaking the DAO. */
    suspend fun latestProgressForAnime(animeId: Int): ProgressEntity? =
        progressDao.latestForAnime(animeId)

    /** Wipes the catalog (settings "clear cache"). Progress rows survive in their own table. */
    suspend fun clearCatalog() {
        db.withTransaction { animeDao.deleteAll() }
    }

    private companion object {
        /** Under SQLite's 999 bound-variable limit on older Android. */
        const val SQL_VARIABLE_CHUNK = 900
    }
}

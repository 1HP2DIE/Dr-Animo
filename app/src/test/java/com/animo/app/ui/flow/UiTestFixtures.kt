package com.animo.app.ui.flow

import com.animo.app.domain.model.Anime
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.CatalogueCounts
import com.animo.app.domain.model.Episode
import com.animo.app.domain.model.FilterFacets
import com.animo.app.domain.model.Filters
import com.animo.app.domain.model.PlayableStream
import com.animo.app.domain.model.SortOrder
import com.animo.app.domain.model.SyncProgress
import com.animo.app.domain.model.SyncState
import com.animo.app.domain.repo.AnimeRepository
import com.animo.app.domain.repo.ContinueWatchingItem
import com.animo.app.domain.repo.EpisodeProgress
import com.animo.app.domain.repo.HindiCatalog
import com.animo.app.domain.repo.HistoryEntry
import com.animo.app.domain.repo.StreamRepository
import com.animo.app.ui.AppContainer
import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf

// ---------------------------------------------------------------- builders

fun testAnime(
    id: Int = 1,
    title: String = "Frieren: Beyond Journey's End",
    description: String = "An elf mage retraces the journey she shared with a hero party.",
    score: Double? = 9.03,
    year: Int? = 2023,
    status: String = "Finished",
    type: String = "TV",
    genres: List<String> = listOf("Adventure", "Fantasy"),
    episodeCount: Int = 2,
    poster: String = "",
    background: String = "",
): Anime = Anime(
    id = id,
    title = title,
    description = description,
    score = score,
    year = year,
    status = status,
    type = type,
    genres = genres,
    episodeCount = episodeCount,
    poster = poster,
    background = background,
)

fun testEpisode(
    id: Long = 1_001L,
    animeId: Int = 1,
    number: Int = 1,
    title: String = "The Journey's End",
    subUrl: String? = "https://cdn.invalid/sub/$number.m3u8",
    dubUrl: String? = "https://cdn.invalid/dub/$number.m3u8",
): Episode = Episode(
    id = id,
    animeId = animeId,
    number = number,
    title = title,
    embedId = "embed-$id",
    subUrl = subUrl,
    dubUrl = dubUrl,
)

fun testHierarchyAnime(): List<Anime> = listOf(
    testAnime(id = 1, title = "Frieren", genres = listOf("Adventure", "Fantasy"), year = 2023),
    testAnime(id = 2, title = "One Piece", genres = listOf("Action", "Adventure"), year = 1999),
    testAnime(id = 3, title = "Jujutsu Kaisen", genres = listOf("Action"), year = 2020),
)

// ---------------------------------------------------------------- fakes

/**
 * In-memory catalogue implementing the domain contract the screens read. Search mirrors the
 * axes a viewer can touch in Browse (query, kind, genre, year, letter, dub) so the real
 * BrowseViewModel can be driven end to end without Room.
 */
class FakeAnimeRepository(
    val animeById: MutableMap<Int, Anime> = LinkedHashMap(),
    val episodesByAnime: MutableMap<Int, List<Episode>> = LinkedHashMap(),
    val progressByAnime: MutableMap<Int, Map<Long, EpisodeProgress>> = LinkedHashMap(),
    var facets: FilterFacets = FilterFacets(),
    var countsValue: CatalogueCounts = CatalogueCounts(),
    var history: List<HistoryEntry> = emptyList(),
    var ensureEpisodesResult: Result<Unit> = Result.success(Unit),
    var refreshCatalogBehavior: suspend () -> Result<Unit> = { Result.success(Unit) },
    var searchHandler: ((String, Filters) -> List<Anime>)? = null,
    /** Overrides for the three Home rails; `null` falls back to [animeById]. */
    var recentOriginalOverride: List<Anime>? = null,
    var recentHindiOverride: List<Anime>? = null,
    var topRatedOverride: List<Anime>? = null,
    var recentCinemetaOverride: List<Anime>? = null,
    /** Keeps Home in UiState.Loading by never completing a shelf flow. */
    var stallShelves: Boolean = false,
) : AnimeRepository {

    val syncState = MutableStateFlow(SyncProgress(done = 0, total = 0, state = SyncState.IDLE))
    var ensureEpisodesCalls = 0
    var refreshCatalogCalls = 0
    var lastSavedProgress: Triple<Int, Long, Long>? = null
    var lastSearch: Pair<String, Filters>? = null

    fun seedAnime(anime: Anime) {
        animeById[anime.id] = anime
    }

    fun seedEpisodes(animeId: Int, episodes: List<Episode>) {
        episodesByAnime[animeId] = episodes
    }

    fun seedProgress(animeId: Int, progress: Map<Long, EpisodeProgress>) {
        progressByAnime[animeId] = progress
    }

    override fun observeRecent(limit: Int): Flow<List<Anime>> = flowOf(animeById.values.take(limit))

    override fun observeRecentOriginal(limit: Int): Flow<List<Anime>> =
        if (stallShelves) emptyFlow() else flowOf(recentOriginalOverride ?: animeById.values.take(limit))

    override fun observeRecentHindi(limit: Int): Flow<List<Anime>> =
        if (stallShelves) emptyFlow() else flowOf(recentHindiOverride ?: emptyList())

    override fun observeTopRated(limit: Int): Flow<List<Anime>> =
        if (stallShelves) emptyFlow() else flowOf(topRatedOverride ?: animeById.values.take(limit))

    override fun observeRecentCinemeta(limit: Int): Flow<List<Anime>> =
        if (stallShelves) emptyFlow() else flowOf(recentCinemetaOverride ?: emptyList())

    override suspend fun counts(): CatalogueCounts = countsValue

    override fun search(query: String, filters: Filters, limit: Int, offset: Int): Flow<List<Anime>> {
        lastSearch = query to filters
        val source = searchHandler?.invoke(query, filters) ?: applyFilters(animeById.values.toList(), query, filters)
        return flowOf(source.drop(offset).take(limit))
    }

    override fun observeFacets(): Flow<FilterFacets> = flowOf(facets)

    override fun observeAnime(id: Int): Flow<Anime?> = flowOf(animeById[id])

    override fun observeEpisodes(animeId: Int): Flow<List<Episode>> = flowOf(episodesByAnime[animeId].orEmpty())

    override fun observeContinueWatching(limit: Int): Flow<List<Anime>> =
        flowOf(progressByAnime.keys.mapNotNull { animeById[it] }.take(limit))

    override fun observeContinueWatchingItems(limit: Int): Flow<List<ContinueWatchingItem>> =
        if (stallShelves) emptyFlow() else flowOf(
            progressByAnime.mapNotNull { (animeId, progress) ->
                animeById[animeId]?.let { anime ->
                    val latest = progress.maxByOrNull { it.value.updatedAtMs }?.value
                    ContinueWatchingItem(
                        anime = anime,
                        episodeNumber = episodesByAnime[animeId]?.firstOrNull()?.number ?: 1,
                        positionMs = latest?.positionMs ?: 0L,
                        durationMs = latest?.durationMs ?: 0L,
                    )
                }
            }.take(limit),
        )

    override fun observeHistory(limit: Int): Flow<List<HistoryEntry>> = flowOf(history.take(limit))

    override fun observeEpisodeProgress(animeId: Int): Flow<Map<Long, EpisodeProgress>> =
        flowOf(progressByAnime[animeId].orEmpty())

    override val sync: Flow<SyncProgress> = syncState.asStateFlow()

    override suspend fun catalogSize(): Int = animeById.size

    override suspend fun refreshCatalog(force: Boolean): Result<Unit> {
        refreshCatalogCalls++
        return refreshCatalogBehavior()
    }

    override suspend fun ensureEpisodes(animeId: Int): Result<Unit> {
        ensureEpisodesCalls++
        return ensureEpisodesResult
    }

    override suspend fun saveProgress(animeId: Int, episodeId: Long, positionMs: Long, durationMs: Long) {
        lastSavedProgress = Triple(animeId, episodeId, positionMs)
    }

    override suspend fun progressFor(episodeId: Long): Long =
        progressByAnime.values.flatMap { it.entries }.firstOrNull { it.key == episodeId }?.value?.positionMs ?: 0L

    override suspend fun setWatched(animeId: Int, episodeIds: List<Long>, watched: Boolean) {
        val current = progressByAnime[animeId].orEmpty()
        progressByAnime[animeId] = if (watched) {
            current + episodeIds.associateWith { EpisodeProgress(positionMs = 1L, durationMs = 1L) }
        } else {
            current - episodeIds.toSet()
        }
    }

    private fun applyFilters(rows: List<Anime>, query: String, filters: Filters): List<Anime> {
        val needle = query.trim().lowercase(Locale.US)
        val filtered = rows.filter { anime ->
            (needle.isEmpty() || anime.title.lowercase(Locale.US).contains(needle)) &&
                (filters.genres.isEmpty() || filters.genres.any { genre ->
                    anime.genres.any { it.equals(genre, ignoreCase = true) }
                }) &&
                (filters.letter == null || anime.title.firstOrNull()?.uppercaseChar() == filters.letter) &&
                (filters.yearFrom == null || (anime.year ?: 0) >= filters.yearFrom) &&
                (filters.yearTo == null || (anime.year ?: 0) <= filters.yearTo) &&
                (filters.type == null || anime.type == filters.type) &&
                (filters.status == null || anime.status.equals(filters.status, ignoreCase = true)) &&
                (!filters.hasDub || anime.dubCount != null) &&
                (!filters.hindiOnly || anime.id < 0) &&
                (filters.kinds.isEmpty() || anime.contentKind in filters.kinds) &&
                (filters.languages.isEmpty() || anime.language in filters.languages) &&
                (filters.providers.isEmpty() || anime.providerId in filters.providers)
        }
        return when (filters.sort) {
            SortOrder.TITLE_ASC -> filtered.sortedBy { it.title }
            SortOrder.TITLE_DESC -> filtered.sortedByDescending { it.title }
            SortOrder.YEAR_DESC -> filtered.sortedByDescending { it.year ?: 0 }
            SortOrder.YEAR_ASC -> filtered.sortedBy { it.year ?: 0 }
            SortOrder.SCORE_DESC -> filtered.sortedByDescending { it.score ?: 0.0 }
            SortOrder.RECENT -> filtered
        }
    }
}

class FakeStreamRepository(
    var resolveResult: Result<PlayableStream> = Result.failure(UnsupportedOperationException("no streams in UI test")),
) : StreamRepository {
    var invalidatedEpisodeId: Long? = null

    override suspend fun resolve(animeId: Int, episode: Episode, audio: AudioTrack): Result<PlayableStream> =
        resolveResult

    override suspend fun invalidate(episodeId: Long) {
        invalidatedEpisodeId = episodeId
    }
}

class FakeHindiCatalog(
    var syncResult: Result<Int> = Result.success(0),
    var count: Int = 0,
    /** Receives the progress callback so a test can drive "3 / 12" while the sync is in flight. */
    var onSync: (suspend (onProgress: (done: Int, total: Int) -> Unit) -> Unit)? = null,
) : HindiCatalog {
    var syncCalls = 0

    override suspend fun sync(force: Boolean, onProgress: (done: Int, total: Int) -> Unit): Result<Int> {
        syncCalls++
        onSync?.invoke(onProgress)
        return syncResult
    }

    override suspend fun episodes(animeId: Int, originUrl: String): Result<List<Episode>> = Result.success(emptyList())

    override suspend fun catalogCount(): Int = count
}

class FakeAppContainer(
    override val animeRepository: AnimeRepository,
    override val streamRepository: StreamRepository = FakeStreamRepository(),
    override val hindiCatalog: HindiCatalog? = null,
) : AppContainer

/** Convenience: mutable list wrapper that also lets a test read the current state. */
fun <T> List<T>.toStateFlow(): StateFlow<List<T>> = MutableStateFlow(this).asStateFlow()

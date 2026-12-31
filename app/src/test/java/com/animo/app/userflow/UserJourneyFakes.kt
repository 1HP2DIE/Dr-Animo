package com.animo.app.userflow

import com.animo.app.data.local.FacetRow
import com.animo.app.data.local.FilterSql
import com.animo.app.data.local.FtsQuery
import com.animo.app.data.local.dao.FavoriteDao
import com.animo.app.data.local.dao.ProviderPrefDao
import com.animo.app.data.local.entity.AnimeEntity
import com.animo.app.data.local.entity.EpisodeEntity
import com.animo.app.data.local.entity.FavoriteEntity
import com.animo.app.data.local.entity.ProgressEntity
import com.animo.app.data.local.entity.ProviderPrefEntity
import com.animo.app.data.local.filterFacetsOf
import com.animo.app.data.local.toDomain
import com.animo.app.data.remote.Normalize
import com.animo.app.data.remote.dto.AnimeDto
import com.animo.app.data.remote.dto.EpisodeDto
import com.animo.app.data.remote.toEntity
import com.animo.app.domain.model.Anime
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.CatalogIds
import com.animo.app.domain.model.CatalogueCounts
import com.animo.app.domain.model.ContentKind
import com.animo.app.domain.model.Episode
import com.animo.app.domain.model.FilterFacets
import com.animo.app.domain.model.Filters
import com.animo.app.domain.model.PlayableStream
import com.animo.app.domain.model.Providers
import com.animo.app.domain.model.ServerOption
import com.animo.app.domain.model.SortOrder
import com.animo.app.domain.model.StreamAlternate
import com.animo.app.domain.model.StreamContainer
import com.animo.app.domain.model.StreamServer
import com.animo.app.domain.model.StreamSubtitle
import com.animo.app.domain.model.SyncProgress
import com.animo.app.domain.model.SyncState
import com.animo.app.domain.repo.AnimeRepository
import com.animo.app.domain.repo.ContinueWatchingItem
import com.animo.app.domain.repo.EpisodeProgress
import com.animo.app.domain.repo.HindiCatalog
import com.animo.app.domain.repo.HistoryEntry
import com.animo.app.domain.repo.StreamRepository
import com.animo.app.subtitle.SubtitleFile
import com.animo.app.subtitle.online.OnlineSubtitleSource
import com.animo.app.subtitle.online.SubtitleQuery
import com.animo.app.subtitle.online.SubtitleResult
import java.io.Closeable
import java.io.InputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import okhttp3.OkHttpClient

// ============================================================================
// Journey builders — small helpers so each test reads like a user story.
// ============================================================================

fun animeDto(
    id: Int,
    title: String,
    alternative: String = "",
    status: String = "Currently Airing",
    episodes: String? = null,
    year: Int? = 2023,
    score: String? = null,
    isSub: Int? = null,
    isDub: Int? = null,
    genres: List<String> = listOf("Action", "Fantasy"),
    type: List<String> = listOf("TV"),
    updatedAt: String = "2026-11-16 17:40:55",
    slug: String = "slug-$id",
): AnimeDto = AnimeDto(
    id = id,
    title = title,
    alternative = alternative,
    slug = slug,
    year = year,
    status = status,
    score = score,
    episodes = episodes,
    isSub = isSub,
    isDub = isDub,
    updatedAt = updatedAt,
    terms = com.animo.app.data.remote.dto.TermsByTypeDto(
        genre = genres,
        type = type,
    ),
)

fun episodeDto(
    id: Long,
    number: Int,
    title: String = "Episode $number",
    animeId: Int = 1001,
    sub: String? = "https://primary.invalid/sub/$number",
    dub: String? = "https://primary.invalid/dub/$number",
): EpisodeDto = EpisodeDto(
    id = id,
    title = title,
    number = number,
    embedId = "embed-$id",
    embedUrl = com.animo.app.data.remote.dto.EmbedUrlDto(sub = sub, dub = dub),
)

fun testStream(
    masterUrl: String = "https://cdn.invalid/master.m3u8",
    referer: String = "https://primary.invalid/",
    userAgent: String = "test-agent",
    audio: AudioTrack = AudioTrack.SUB,
    container: StreamContainer = StreamContainer.HLS,
    subtitles: List<StreamSubtitle> = emptyList(),
    server: StreamServer? = null,
    alternates: List<StreamAlternate> = emptyList(),
): PlayableStream = PlayableStream(
    masterUrl = masterUrl,
    referer = referer,
    userAgent = userAgent,
    audio = audio,
    container = container,
    subtitles = subtitles,
    server = server,
    alternates = alternates,
)

fun Episode.toEntity(animeId: Int = this.animeId): EpisodeEntity = EpisodeEntity(
    episodeId = id,
    animeId = animeId,
    number = number,
    title = title,
    jpTitle = "",
    embedId = embedId,
    subUrl = subUrl,
    dubUrl = dubUrl,
    updatedAt = "",
    updatedAtEpoch = updatedAtEpoch,
)

fun AnimeEntity.toDomainModel(): Anime = toDomain()

// ============================================================================
// In-memory catalogue
//
// Holds the same row shapes Room stores and maps through the app's real
// `toDomain()` mapper. Search applies the same Normalize/FilterSql/FtsQuery
// helpers the SQL builder uses, so a journey can seed DTOs exactly like a sync
// and then read the shelves/browse/search results the way a screen would.
// ============================================================================

class InMemoryCatalogue : AnimeRepository {

    private val gate = Any()
    private val clock = AtomicLong(1_700_000_000_000L)

    private val _anime = MutableStateFlow<List<AnimeEntity>>(emptyList())
    private val _episodes = MutableStateFlow<Map<Int, List<EpisodeEntity>>>(emptyMap())
    private val _progress = MutableStateFlow<List<ProgressEntity>>(emptyList())
    private val _sync = MutableStateFlow(SyncProgress(0, 0, SyncState.IDLE))

    val refreshCalls = mutableListOf<Boolean>()
    val ensureCalls = mutableListOf<Int>()

    var refreshAction: (suspend (Boolean) -> Result<Unit>)? = null
    var ensureAction: (suspend (Int) -> Result<Unit>)? = null

    override val sync: Flow<SyncProgress> = _sync.asStateFlow()

    // ---------------------------------------------------------------- seeding

    fun ingestDtos(dtos: List<AnimeDto>): List<Anime> {
        val entities = dtos.map { it.toEntity() }
        ingestEntities(entities)
        return entities.map { it.toDomain() }
    }

    fun ingestDto(dto: AnimeDto): Anime = ingestDtos(listOf(dto)).single()

    fun ingestEntities(entities: List<AnimeEntity>) {
        synchronized(gate) {
            val incoming = entities.associateBy { it.id }
            _anime.value = _anime.value.filterNot { it.id in incoming } + entities
        }
    }

    fun ingestEntity(entity: AnimeEntity): Anime {
        ingestEntities(listOf(entity))
        return entity.toDomain()
    }

    fun putEpisodes(animeId: Int, entities: List<EpisodeEntity>) {
        synchronized(gate) {
            _episodes.value = _episodes.value + (animeId to entities)
        }
    }

    fun ingestEpisodeDtos(animeId: Int, dtos: List<EpisodeDto>): List<Episode> {
        val entities = dtos.map { it.toEntity(animeId) }
        putEpisodes(animeId, entities)
        return entities.map { it.toDomain() }
    }

    fun ingestEpisodes(animeId: Int, episodes: List<Episode>) {
        putEpisodes(animeId, episodes.map { it.toEntity(animeId) })
    }

    fun snapshotEntities(): List<AnimeEntity> = _anime.value
    fun snapshotEpisodes(): List<EpisodeEntity> = _episodes.value.values.flatten()

    // ---------------------------------------------------------------- reads

    override fun observeRecent(limit: Int): Flow<List<Anime>> =
        _anime.map { rows ->
            rows.sortedWith(recentComparator()).take(limit.coerceAtLeast(0)).map { it.toDomain() }
        }

    override fun observeRecentOriginal(limit: Int): Flow<List<Anime>> =
        _anime.map { rows ->
            rows.filter { it.id > 0 }
                .sortedWith(recentComparator())
                .take(limit.coerceAtLeast(0))
                .map { it.toDomain() }
        }

    override fun observeRecentHindi(limit: Int): Flow<List<Anime>> =
        _anime.map { rows ->
            rows.filter { CatalogIds.isHindi(it.id) }
                .sortedWith(recentComparator())
                .take(limit.coerceAtLeast(0))
                .map { it.toDomain() }
        }

    override fun observeTopRated(limit: Int): Flow<List<Anime>> =
        _anime.map { rows ->
            rows.filter { it.id > 0 && it.score != null }
                .sortedWith(
                    compareBy<AnimeEntity> { it.score == null }
                        .thenByDescending { it.score ?: 0.0 }
                        .thenByDescending { it.updatedAtEpoch }
                        .thenByDescending { it.id },
                )
                .take(limit.coerceAtLeast(0))
                .map { it.toDomain() }
        }

    override suspend fun counts(): CatalogueCounts {
        val rows = _anime.value
        return CatalogueCounts(
            original = rows.count { it.id > 0 },
            hindi = rows.count { CatalogIds.isHindi(it.id) },
        )
    }

    override fun search(
        query: String,
        filters: Filters,
        limit: Int,
        offset: Int,
    ): Flow<List<Anime>> = _anime.map { rows ->
        queryRows(rows, query, filters, limit, offset).map { it.toDomain() }
    }

    override fun observeFacets(): Flow<FilterFacets> = _anime.map { rows ->
        val facets = filterFacetsOf(
            rows.map { row ->
                FacetRow(
                    genres = row.genres,
                    year = row.year,
                    type = row.type,
                    statusNorm = row.statusNorm,
                    titleNorm = row.titleNorm,
                )
            },
        )
        val counts = rows.groupingBy { it.providerId }.eachCount()
        val present = counts.filter { it.value > 0 && it.key.isNotBlank() }.keys
        val known = Providers.ALL.map { it.id }.filter { it in present }
        val unknown = present.filter { Providers.spec(it) == null }.sorted()
        facets.copy(
            languages = rows.mapNotNull { it.language }.filter { it.isNotBlank() }.distinct().sorted(),
            providers = known + unknown,
        )
    }

    override fun observeAnime(id: Int): Flow<Anime?> =
        _anime.map { rows -> rows.firstOrNull { it.id == id }?.toDomain() }

    override fun observeEpisodes(animeId: Int): Flow<List<Episode>> =
        _episodes.map { map ->
            map[animeId].orEmpty()
                .sortedWith(compareBy<EpisodeEntity> { it.number }.thenBy { it.episodeId })
                .map { it.toDomain() }
        }

    override fun observeContinueWatching(limit: Int): Flow<List<Anime>> =
        observeContinueWatchingItems(limit).map { items -> items.map { it.anime } }

    override fun observeContinueWatchingItems(limit: Int): Flow<List<ContinueWatchingItem>> =
        combine(_anime, _episodes, _progress) { rows, episodes, progress ->
            val animeById = rows.associateBy { it.id }
            val seen = HashSet<Int>()
            val items = ArrayList<ContinueWatchingItem>()
            progress.sortedByDescending { it.updatedAt }.forEach { point ->
                if (point.animeId in seen) return@forEach
                val anime = animeById[point.animeId] ?: return@forEach
                seen += point.animeId
                val episode = episodes[point.animeId].orEmpty().firstOrNull { it.episodeId == point.episodeId }
                items += ContinueWatchingItem(
                    anime = anime.toDomain(),
                    episodeNumber = episode?.number ?: 0,
                    positionMs = point.positionMs,
                    durationMs = point.durationMs,
                )
            }
            items.take(limit.coerceAtLeast(0))
        }

    override fun observeHistory(limit: Int): Flow<List<HistoryEntry>> =
        combine(_anime, _episodes, _progress) { rows, episodes, progress ->
            val animeById = rows.associateBy { it.id }
            progress.sortedByDescending { it.updatedAt }.mapNotNull { point ->
                val anime = animeById[point.animeId] ?: return@mapNotNull null
                val episode = episodes[point.animeId].orEmpty().firstOrNull { it.episodeId == point.episodeId }
                HistoryEntry(
                    episodeId = point.episodeId,
                    animeId = point.animeId,
                    animeTitle = anime.title,
                    poster = anime.poster,
                    episodeNumber = episode?.number ?: 0,
                    episodeTitle = episode?.title.orEmpty(),
                    positionMs = point.positionMs,
                    durationMs = point.durationMs,
                    updatedAtMs = point.updatedAt,
                )
            }.take(limit.coerceAtLeast(0))
        }

    override fun observeEpisodeProgress(animeId: Int): Flow<Map<Long, EpisodeProgress>> =
        _progress.map { rows ->
            rows.filter { it.animeId == animeId }.associate { row ->
                row.episodeId to EpisodeProgress(
                    positionMs = row.positionMs,
                    durationMs = row.durationMs,
                    updatedAtMs = row.updatedAt,
                )
            }
        }

    // ---------------------------------------------------------------- writes

    override suspend fun catalogSize(): Int = _anime.value.size

    override suspend fun refreshCatalog(force: Boolean): Result<Unit> {
        refreshCalls += force
        _sync.value = SyncProgress(0, 1, SyncState.RUNNING, "catalog")
        val result = refreshAction?.invoke(force) ?: Result.success(Unit)
        _sync.value = if (result.isSuccess) {
            SyncProgress(1, 1, SyncState.IDLE, "done")
        } else {
            SyncProgress(1, 1, SyncState.ERROR, result.exceptionOrNull()?.message ?: "sync failed")
        }
        return result
    }

    override suspend fun ensureEpisodes(animeId: Int): Result<Unit> {
        ensureCalls += animeId
        return ensureAction?.invoke(animeId) ?: Result.success(Unit)
    }

    override suspend fun saveProgress(
        animeId: Int,
        episodeId: Long,
        positionMs: Long,
        durationMs: Long,
    ) {
        val position = positionMs.coerceAtLeast(0L)
        val duration = durationMs.coerceAtLeast(0L)
        val stored = if (duration > 0L) position.coerceAtMost(duration) else position
        val row = ProgressEntity(
            episodeId = episodeId,
            animeId = animeId,
            positionMs = stored,
            durationMs = duration,
            updatedAt = clock.addAndGet(1_000L),
        )
        synchronized(gate) {
            _progress.value = _progress.value.filterNot { it.episodeId == episodeId } + row
        }
    }

    override suspend fun setWatched(animeId: Int, episodeIds: List<Long>, watched: Boolean) {
        synchronized(gate) {
            val ids = episodeIds.toSet()
            val durations = _progress.value.filter { it.episodeId in ids }.associate { it.episodeId to it.durationMs }
            val kept = _progress.value.filterNot { it.episodeId in ids }
            _progress.value = if (!watched) {
                kept
            } else {
                kept + episodeIds.map { id ->
                    val duration = durations[id]?.takeIf { it > 0L } ?: 1L
                    ProgressEntity(id, animeId, duration, duration, clock.incrementAndGet())
                }
            }
        }
    }

    override suspend fun progressFor(episodeId: Long): Long =
        _progress.value.firstOrNull { it.episodeId == episodeId }?.positionMs ?: 0L

    // ---------------------------------------------------------------- query engine

    private fun queryRows(
        rows: List<AnimeEntity>,
        query: String,
        filters: Filters,
        limit: Int,
        offset: Int,
    ): List<AnimeEntity> {
        val match = FtsQuery.build(query)
        val genreArgs = FilterSql.genreArgs(filters.genres)
        val kindArgs = FilterSql.kindArgs(filters.kinds)
        val languageArgs = FilterSql.languageArgs(filters.languages)
        val providerArgs = FilterSql.providerArgs(filters.providers)
        val typeKey = filters.type?.let(Normalize::typeMatchKey)
        val statusKey = Normalize.normalizeStatus(filters.status.orEmpty())
        val letter = filters.letter

        return rows.asSequence()
            .filter { row -> match == null || matchesFts(row, match) }
            .filter { row -> genreArgs.all { row.genres.lowercase().contains(it) } }
            .filter { row -> filters.yearFrom == null || (row.year != null && row.year >= filters.yearFrom) }
            .filter { row -> filters.yearTo == null || (row.year != null && row.year <= filters.yearTo) }
            .filter { row ->
                typeKey == null ||
                    row.type.lowercase().replace('_', ' ').replace(Regex("\\s+"), " ").trim() == typeKey
            }
            .filter { row -> statusKey.isEmpty() || row.statusNorm == statusKey }
            .filter { row ->
                when {
                    letter == null -> true
                    letter == '#' -> row.titleNorm.isNotEmpty() && row.titleNorm.first().isDigit()
                    else -> Normalize.normalizeLetter(letter)?.let { row.titleNorm.startsWith(it.toString()) } ?: true
                }
            }
            .filter { row -> !filters.hasDub || (row.isDub != null && row.isDub > 0) }
            .filter { row -> !filters.hindiOnly || CatalogIds.isHindi(row.id) }
            .filter { row -> kindArgs.isEmpty() || row.contentKind in kindArgs }
            .filter { row -> languageArgs.isEmpty() || (row.language != null && row.language in languageArgs) }
            .filter { row -> providerArgs.isEmpty() || row.providerId in providerArgs }
            .sortedWith(comparatorFor(filters.sort))
            .drop(offset.coerceAtLeast(0))
            .take(limit.coerceIn(1, FilterSql.MAX_LIMIT))
            .toList()
    }

    private fun matchesFts(row: AnimeEntity, match: String): Boolean {
        val fields = listOf(row.title, row.alternative, row.titles, row.native, row.genres, row.studios)
        val words = fields.flatMap { field ->
            field.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        }
        return match.split(' ').filter { it.isNotEmpty() }.all { token ->
            val prefix = token.removeSuffix("*").lowercase()
            words.any { it.startsWith(prefix) }
        }
    }

    private fun recentComparator(): Comparator<AnimeEntity> =
        compareByDescending<AnimeEntity> { it.updatedAtEpoch }.thenByDescending { it.id }

    private fun comparatorFor(sort: SortOrder): Comparator<AnimeEntity> = when (sort) {
        SortOrder.RECENT -> recentComparator()
        SortOrder.TITLE_ASC -> compareBy<AnimeEntity> { it.titleNorm }.thenByDescending { it.id }
        SortOrder.TITLE_DESC -> compareByDescending<AnimeEntity> { it.titleNorm }.thenByDescending { it.id }
        SortOrder.YEAR_DESC -> compareBy<AnimeEntity> { it.year == null }
            .thenByDescending { it.year ?: 0 }
            .thenByDescending { it.id }
        SortOrder.YEAR_ASC -> compareBy<AnimeEntity> { it.year == null }
            .thenBy { it.year ?: 0 }
            .thenByDescending { it.id }
        SortOrder.SCORE_DESC -> compareBy<AnimeEntity> { it.score == null }
            .thenByDescending { it.score ?: 0.0 }
            .thenByDescending { it.id }
    }
}

// ============================================================================
// Room DAO fakes
// ============================================================================

class FakeFavoriteDao : FavoriteDao {

    private val _anime = MutableStateFlow<List<AnimeEntity>>(emptyList())
    private val _favorites = MutableStateFlow<Map<Int, Long>>(emptyMap())

    fun seedAnime(rows: List<AnimeEntity>) {
        val incoming = rows.associateBy { it.id }
        _anime.value = _anime.value.filterNot { it.id in incoming } + rows
    }

    fun seedFavorite(animeId: Int, addedAtMs: Long) {
        _favorites.update { it + (animeId to addedAtMs) }
    }

    fun favoriteCount(): Int = _favorites.value.size

    override suspend fun upsert(item: FavoriteEntity) {
        _favorites.update { it + (item.animeId to item.addedAtMs) }
    }

    override suspend fun upsertAll(items: List<FavoriteEntity>) {
        _favorites.update { current -> current + items.associate { it.animeId to it.addedAtMs } }
    }

    override suspend fun delete(animeId: Int) {
        _favorites.update { it - animeId }
    }

    override suspend fun deleteAll(animeIds: List<Int>) {
        _favorites.update { current -> current - animeIds.toSet() }
    }

    override fun observeIsFavorite(animeId: Int): Flow<Boolean> =
        _favorites.map { animeId in it }

    override fun observeIds(): Flow<List<Int>> =
        _favorites.map { it.keys.toList() }

    override fun observeFavorites(): Flow<List<AnimeEntity>> =
        combine(_anime, _favorites) { rows, favorites ->
            rows.filter { it.id in favorites }
                .sortedByDescending { favorites[it.id] ?: 0L }
        }

    override suspend fun idsAiredSinceFetch(nowMs: Long, limit: Int): List<Int> =
        _anime.value.filter { row ->
            row.id > 0 &&
                row.statusNorm in setOf("currently_airing", "not_yet_aired") &&
                row.nextAirAt != null &&
                row.nextAirAt * 1000L <= nowMs &&
                (row.detailFetchedAt == null || row.detailFetchedAt < row.nextAirAt * 1000L)
        }.sortedByDescending { it.nextAirAt }.take(limit).map { it.id }

    override suspend fun favoriteIdsDue(cutoffMs: Long, limit: Int): List<Int> =
        _anime.value.filter { row ->
            row.id in _favorites.value &&
                row.id > 0 &&
                row.statusNorm != "finished_airing" &&
                (row.detailFetchedAt == null || row.detailFetchedAt <= cutoffMs)
        }.take(limit).map { it.id }

    override fun observeAiring(): Flow<List<AnimeEntity>> =
        _anime.map { rows ->
            rows.filter { it.statusNorm in setOf("currently_airing", "not_yet_aired") && it.nextAirAt != null }
                .sortedBy { it.nextAirAt }
        }
}

class FakeProviderPrefDao : ProviderPrefDao {

    private val _rows = MutableStateFlow<Map<String, ProviderPrefEntity>>(emptyMap())
    val rows: StateFlow<Map<String, ProviderPrefEntity>> = _rows.asStateFlow()

    var failReads: Boolean = false
    var failWrites: Boolean = false

    override suspend fun all(): List<ProviderPrefEntity> {
        if (failReads) throw IOException("preference table unreadable")
        return _rows.value.values.toList()
    }

    override suspend fun find(provider: String): ProviderPrefEntity? {
        if (failReads) throw IOException("preference table unreadable")
        return _rows.value[provider]
    }

    override suspend fun put(pref: ProviderPrefEntity) {
        if (failWrites) throw IOException("preference table read-only")
        _rows.update { it + (pref.provider to pref) }
    }

    override suspend fun clear(provider: String) {
        if (failWrites) throw IOException("preference table read-only")
        _rows.update { it - provider }
    }
}

// ============================================================================
// Stream / catalogue fakes
// ============================================================================

data class StreamCall(
    val animeId: Int,
    val episodeId: Long,
    val audio: AudioTrack,
    val server: StreamServer?,
    val languageId: String?,
)

class RecordingStreamRepository(
    val label: String,
    var resolveHandler: suspend (Int, Episode, AudioTrack, StreamServer?, String?) -> Result<PlayableStream> =
        { _, _, audio, _, _ ->
            Result.success(
                testStream(
                    masterUrl = "https://$label.invalid/master.m3u8",
                    referer = "https://$label.invalid/",
                    audio = audio,
                ),
            )
        },
    var optionsHandler: suspend (Int, Episode) -> List<ServerOption> = { _, _ -> emptyList() },
) : StreamRepository {

    val calls = mutableListOf<StreamCall>()
    val optionCalls = mutableListOf<Int>()
    val invalidated = mutableListOf<Long>()
    val deletedCalls = mutableListOf<Int>()

    override suspend fun resolve(animeId: Int, episode: Episode, audio: AudioTrack): Result<PlayableStream> =
        resolve(animeId, episode, audio, null, null)

    override suspend fun resolve(
        animeId: Int,
        episode: Episode,
        audio: AudioTrack,
        server: StreamServer?,
        languageId: String?,
    ): Result<PlayableStream> {
        calls += StreamCall(animeId, episode.id, audio, server, languageId)
        return resolveHandler(animeId, episode, audio, server, languageId)
    }

    override suspend fun serverOptions(animeId: Int, episode: Episode): List<ServerOption> {
        optionCalls += animeId
        return optionsHandler(animeId, episode)
    }

    override suspend fun invalidate(episodeId: Long) {
        invalidated += episodeId
    }
}

class FakeHindiCatalog(
    var result: Result<Int> = Result.success(2),
    var episodesResult: Result<List<Episode>> = Result.success(emptyList()),
    var count: Int = 7,
    var ticks: List<Pair<Int, Int>> = listOf(1 to 2, 2 to 2),
) : HindiCatalog {

    var syncCalls: Int = 0
    var episodeCalls: Int = 0
    var lastForce: Boolean? = null

    override suspend fun sync(force: Boolean, onProgress: (Int, Int) -> Unit): Result<Int> {
        syncCalls++
        lastForce = force
        ticks.forEach { (done, total) -> onProgress(done, total) }
        return result
    }

    override suspend fun episodes(animeId: Int, originUrl: String): Result<List<Episode>> {
        episodeCalls++
        return episodesResult
    }

    override suspend fun catalogCount(): Int = count
}

class FakeOnlineSubtitleSource(
    override val id: String,
    override val name: String,
    var results: List<SubtitleResult> = emptyList(),
    var fail: Boolean = false,
    var payload: SubtitleFile? = null,
) : OnlineSubtitleSource {

    var searches = 0
    var downloads = 0
    var lastQuery: SubtitleQuery? = null

    override suspend fun search(query: SubtitleQuery, client: OkHttpClient): List<SubtitleResult> {
        searches++
        lastQuery = query
        if (fail) throw IOException("$name is down")
        // Real sources filter by episode server-side (query.episode is part of the request); the
        // shared repository trusts that contract. Mirror it so a journey cannot rely on the
        // repository rejecting an off-episode result a real source would never have sent.
        val episode = query.episode ?: return results
        return results.filter { result ->
            val named = EPISODE_MARKER.find(result.title)?.groupValues?.get(1)?.toIntOrNull()
            named == null || named == episode
        }
    }

    private companion object {
        val EPISODE_MARKER = Regex("""(?i)s\d{1,2}e(\d{1,4})""")
    }

    override suspend fun download(result: SubtitleResult, client: OkHttpClient): SubtitleFile {
        downloads++
        return payload ?: SubtitleFile("${result.title}.srt", "1\n00:00:01,000 --> 00:00:02,000\nDownloaded\n")
    }
}

// ============================================================================
// Tiny loopback HTTP server for the real DownloadEngine journey.
// ============================================================================

class MiniHttpServer(
    private val respond: (path: String, headers: Map<String, String>) -> MiniReply,
) : Closeable {

    data class MiniReply(
        val status: String = "200 OK",
        val headers: List<Pair<String, String>> = emptyList(),
        val body: ByteArray = ByteArray(0),
    )

    private val socket = ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"))
    val port: Int get() = socket.localPort

    private val worker = Thread {
        while (!socket.isClosed) {
            try {
                socket.accept().use(::handle)
            } catch (_: Exception) {
                // Closed while accepting: the journey is over.
            }
        }
    }.apply {
        isDaemon = true
        start()
    }

    private fun handle(client: Socket) {
        client.soTimeout = 5_000
        val input = client.getInputStream()
        val requestLine = input.readHttpLine().orEmpty()
        val headers = LinkedHashMap<String, String>()
        while (true) {
            val line = input.readHttpLine() ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) {
                headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
            }
        }
        val path = requestLine.split(' ').getOrNull(1).orEmpty().substringBefore('?')
        val reply = respond(path, headers)
        val out = client.getOutputStream()
        out.write(
            buildString {
                append("HTTP/1.1 ${reply.status}\r\n")
                reply.headers.forEach { (name, value) -> append("$name: $value\r\n") }
                append("Content-Length: ${reply.body.size}\r\n")
                append("Connection: close\r\n\r\n")
            }.toByteArray(),
        )
        out.write(reply.body)
        out.flush()
    }

    override fun close() {
        socket.close()
        worker.join(1_000)
    }

    private fun InputStream.readHttpLine(): String? {
        val line = StringBuilder()
        while (true) {
            val byte = read()
            if (byte < 0) return if (line.isEmpty()) null else line.toString()
            when (byte) {
                '\r'.code -> Unit
                '\n'.code -> return line.toString()
                else -> line.append(byte.toChar())
            }
        }
    }
}

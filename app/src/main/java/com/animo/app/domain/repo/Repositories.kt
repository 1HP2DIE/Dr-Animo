package com.animo.app.domain.repo

import com.animo.app.domain.model.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf

interface AnimeRepository {
    fun observeRecent(limit: Int = 60): Flow<List<Anime>>

    /**
     * Home shelves. Split by id sign so one provider's sync clock cannot bury the other:
     * Hindi rows are stamped with the sync time, which is always newer than an original's
     * `updatedAt`, so a single "recent" stream returned Hindi-only content.
     */
    fun observeRecentOriginal(limit: Int = 24): Flow<List<Anime>>
    fun observeRecentHindi(limit: Int = 20): Flow<List<Anime>>
    fun observeTopRated(limit: Int = 20): Flow<List<Anime>>

    /** The Cinemeta movie/TV rail. Default empty so existing fakes keep working. */
    fun observeRecentCinemeta(limit: Int = 20): Flow<List<Anime>> = flowOf(emptyList())
    suspend fun counts(): CatalogueCounts

    fun search(query: String, filters: Filters = Filters(), limit: Int = 60, offset: Int = 0): Flow<List<Anime>>
    /** Facet values for the filter sheet — derived from the local catalogue, never the network. */
    fun observeFacets(): Flow<FilterFacets>
    fun observeAnime(id: Int): Flow<Anime?>
    fun observeEpisodes(animeId: Int): Flow<List<Episode>>
    fun observeContinueWatching(limit: Int = 20): Flow<List<Anime>>
    /** Same rows and ordering as [observeContinueWatching], plus the resume point of each series. */
    fun observeContinueWatchingItems(limit: Int = 20): Flow<List<ContinueWatchingItem>>

    /** Every watched episode, newest first — one row per episode, not per series. */
    fun observeHistory(limit: Int = 200): Flow<List<HistoryEntry>>

    /**
     * Resume points of one series, keyed by episode id.
     *
     * One statement per series instead of one per episode: the detail grid paints a tick or a bar on
     * every cell, and a 1,000-episode season must not turn a cold screen into 1,000 queries. It is a
     * Flow, so a write from the player updates the grid without re-opening the screen.
     */
    fun observeEpisodeProgress(animeId: Int): Flow<Map<Long, EpisodeProgress>>
    val sync: Flow<SyncProgress>

    suspend fun catalogSize(): Int
    suspend fun refreshCatalog(force: Boolean = false): Result<Unit>
    suspend fun ensureEpisodes(animeId: Int): Result<Unit>

    /**
     * Force a fresh episode fetch for the detail screen's Refresh / Check again action, ignoring
     * the freshness windows the automatic backfill respects. Without this a tap on a title the
     * policy considers up to date returned success without asking anyone, so the button looked
     * dead. Defaults to [ensureEpisodes] so existing fakes keep working.
     */
    suspend fun refreshEpisodes(animeId: Int): Result<Unit> = ensureEpisodes(animeId)
    suspend fun saveProgress(animeId: Int, episodeId: Long, positionMs: Long, durationMs: Long)
    suspend fun progressFor(episodeId: Long): Long

    /**
     * Marks episodes of [animeId] by hand. Watched rows sit at 100% (keeping a known duration) and
     * get an `updatedAt` that increases in list order, so pass [episodeIds] in ascending episode
     * order. Unwatched deletes the progress rows.
     */
    suspend fun setWatched(animeId: Int, episodeIds: List<Long>, watched: Boolean)

    /**
     * Drops every progress row of [animeId] — "remove from continue watching" in the library.
     *
     * Default walks the episode list, so fakes and other implementations keep working without
     * touching the progress table directly.
     */
    suspend fun clearProgressForAnime(animeId: Int) {
        val episodeIds = observeEpisodes(animeId).first().map { it.id }
        setWatched(animeId, episodeIds, false)
    }

    /**
     * Puts saved progress rows back exactly as they were, keeping the original `updatedAt` so the
     * history rows return to their old positions — the undo path after removing history.
     *
     * Default re-saves through [saveProgress], which is enough for row existence but stamps "now".
     */
    suspend fun restoreProgress(points: List<ProgressPoint>) {
        points.forEach { saveProgress(it.animeId, it.episodeId, it.positionMs, it.durationMs) }
    }

    /**
     * The progress row with the newest `updatedAt` for [animeId], or `null` when nothing was watched.
     *
     * Resume must follow the most recently watched episode, not the highest-numbered one with any
     * progress: the continue-watching rail is ordered by MAX(updatedAt), so the card's episode and the
     * target of a tap have to agree. Default implementation derives it from history so existing
     * fakes keep working; `AnimeRepositoryImpl` overrides it with a single indexed query.
     */
    suspend fun latestWatchedEpisodeId(animeId: Int): Long? =
        observeHistory(500).first().firstOrNull { it.animeId == animeId }?.episodeId
}

/**
 * A "continue watching" card: the series plus the resume point of the episode it was last touched
 * on.
 *
 * [fraction] is deliberately nullable instead of defaulting to 0: progress rows do exist with
 * `positionMs` or `durationMs` at 0 (a player callback that fired before the media settled, a row
 * written by an older build), and dividing by zero would either crash or paint a full bar. `null`
 * means "we do not know how far this is", and the card renders exactly as it did before progress
 * existed — no bar, no percentage — rather than inventing one.
 */
/**
 * A saved resume point as stored: which episode of which series, how far, and when it was written.
 * [restoreProgress] takes these so an undo puts the row back unchanged instead of stamping "now".
 */
data class ProgressPoint(
    val animeId: Int,
    val episodeId: Long,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAtMs: Long,
)

/**
 * One watched episode. Unlike [ContinueWatchingItem], which collapses a series to the row the viewer
 * would resume, this keeps every episode separate: history is the answer to "which episodes did I
 * watch, and how far did each get", so two episodes of one show are two entries.
 */
data class HistoryEntry(
    val episodeId: Long,
    val animeId: Int,
    val animeTitle: String,
    val poster: String = "",
    /** 0 when the episode list was never backfilled. */
    val episodeNumber: Int = 0,
    val episodeTitle: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val updatedAtMs: Long = 0L,
) {
    /** The raw save point, so a deletion can be put back exactly (undo). */
    val point: ProgressPoint
        get() = ProgressPoint(
            animeId = animeId,
            episodeId = episodeId,
            positionMs = positionMs,
            durationMs = durationMs,
            updatedAtMs = updatedAtMs,
        )

    /** 0..1, clamped, or `null` when the row cannot describe progress at all. */
    val fraction: Float?
        get() = when {
            durationMs <= 0L -> null
            positionMs <= 0L -> null
            else -> (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        }
}

data class ContinueWatchingItem(
    val anime: Anime,
    /** Episode number of the resume point; 0 when the episode list was never backfilled. */
    val episodeNumber: Int = 0,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
) {
    /** 0..1, clamped, or `null` when the row cannot describe progress at all. */
    val fraction: Float?
        get() = when {
            durationMs <= 0L -> null
            positionMs <= 0L -> null
            else -> (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        }
}

/**
 * Saved resume point of a single episode, as the detail grid needs it: how far in, and how long the
 * episode actually is.
 *
 * [fraction] is nullable for the same reason as [ContinueWatchingItem.fraction] — older rows and
 * early player callbacks carry `durationMs = 0`, and a fabricated 100% bar is worse than no bar.
 * [isWatched] therefore never fires on an unknown length: a tick has to be earned by real numbers.
 */
data class EpisodeProgress(
    val positionMs: Long,
    val durationMs: Long,
    val updatedAtMs: Long = 0L,
) {
    /** 0..1, clamped, or `null` when the row cannot describe progress at all. */
    val fraction: Float?
        get() = when {
            durationMs <= 0L -> null
            positionMs <= 0L -> null
            else -> (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        }

    /** Watched through to the end: the grid swaps the progress line for a tick. */
    val isWatched: Boolean get() = (fraction ?: 0f) >= WATCHED_FRACTION

    companion object {
        /**
         * "Finished" starts before the literal end: the last 5% of an episode is the outro and the
         * next-episode card, which nobody watches, so requiring 0.995 would leave a visible stub on
         * every completed cell for ever.
         */
        const val WATCHED_FRACTION = 0.95f
    }
}

/**
 * The Hindi-dub catalogue. Kept out of [AnimeRepository] on purpose: it has its own providers, its
 * own rate budget and its own failure modes, and the UI must still work when every Hindi provider is
 * down.
 *
 * Rows are written into the same `anime` table with a **negative id** (see `Anime.isHindi`), so
 * browse, search, facets, history and the player all treat them as ordinary titles.
 */
interface HindiCatalog {
    /** Pulls both providers into Room. Returns the number of titles written. */
    suspend fun sync(force: Boolean = false, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): Result<Int>

    /** Episodes for one Hindi title, read from the provider page (there is no episode API). */
    suspend fun episodes(animeId: Int, originUrl: String): Result<List<Episode>>

    suspend fun catalogCount(): Int
}

interface StreamRepository {

    suspend fun resolve(animeId: Int, episode: Episode, audio: AudioTrack): Result<PlayableStream>

    /**
     * Resolve on a specific server and language. `server = null` means "auto": the primary is tried
     * first and the next server is used when it fails, which is what makes a dead server invisible
     * to the viewer. Defaults keep the Hindi repository (which has no server concept) untouched.
     */
    suspend fun resolve(
        animeId: Int,
        episode: Episode,
        audio: AudioTrack,
        server: StreamServer? = null,
        languageId: String? = null,
    ): Result<PlayableStream> = resolve(animeId, episode, audio)

    /** Servers and the languages each one actually offers for [episode]. Cheap for the primary, a probe for the rest. */
    suspend fun serverOptions(animeId: Int, episode: Episode): List<ServerOption> = emptyList()

    suspend fun invalidate(episodeId: Long)
}

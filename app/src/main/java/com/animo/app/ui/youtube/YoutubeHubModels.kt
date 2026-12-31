package com.animo.app.ui.youtube

import androidx.annotation.StringRes
import com.animo.app.youtube.YoutubeCaptionTrack
import com.animo.app.youtube.YoutubeIgnored
import com.animo.app.youtube.YoutubeVideo
import java.util.Locale
import kotlin.random.Random

/** The Videos home chips. [query] is what the chip searches; [ALL] is the mixed feed instead. */
enum class YoutubeCategory(val query: String?) {
    ALL(null),
    GAMING("gaming videos"),
    NEWS("latest news today"),
    MOVIES("new movie trailers"),
    CRICKET("cricket highlights"),
    COMEDY("comedy videos"),
    TECHNOLOGY("technology reviews"),
}

/** The Music home mood chips. */
enum class YoutubeMood(val query: String) {
    QUICK_PICKS("popular songs"),
    RELAX("relaxing songs"),
    WORKOUT("workout songs"),
    ROMANCE("romantic songs"),
    PARTY("party songs"),
    FOCUS("focus instrumental music"),
    BOLLYWOOD("bollywood hit songs"),
    BANGLA("bangla songs"),
}

/** One chip's cached content. Kept in memory for as long as the hub's ViewModel lives. */
data class YoutubeShelf(
    val items: List<YoutubeVideo> = emptyList(),
    val loading: Boolean = false,
    /** True once a load succeeded, even with nothing in it. */
    val loaded: Boolean = false,
    /** Non-null when the last load failed; blank when there is no message to show. */
    val error: String? = null,
) {
    /**
     * Selecting a chip loads it only the first time, again after a failure (a failed refresh
     * keeps [loaded] true but leaves a non-null [error]), or when [force]d.
     */
    fun needsLoad(force: Boolean): Boolean = force || (!loading && (!loaded || error != null))

    fun startLoading(): YoutubeShelf = copy(loading = true, error = null)

    fun succeeded(videos: List<YoutubeVideo>): YoutubeShelf =
        YoutubeShelf(items = videos, loaded = true)

    /** A failed refresh keeps the rows already on screen. */
    fun failed(message: String?): YoutubeShelf = copy(loading = false, error = message.orEmpty())
}

/**
 * Removes ignored videos from every feed surface (shelves, results). The saved lists — Love,
 * Watch later and History — deliberately keep them: the viewer chose to keep those.
 */
fun YoutubeUiState.withoutIgnored(ids: Set<String>): YoutubeUiState {
    if (ids.isEmpty()) return this
    return copy(
        videoShelves = videoShelves.mapValues { (_, shelf) -> shelf.withoutIgnored(ids) },
        musicShelves = musicShelves.mapValues { (_, shelf) -> shelf.withoutIgnored(ids) },
        subsShelf = subsShelf.withoutIgnored(ids),
        results = YoutubeIgnored.filter(results, ids),
    )
}

private fun YoutubeShelf.withoutIgnored(ids: Set<String>): YoutubeShelf =
    if (items.isEmpty()) this else copy(items = YoutubeIgnored.filter(items, ids))

object YoutubeFeedMixer {

    /**
     * Round-robin over [sources] (first of each, then second of each, …), dropping repeated ids
     * and anything in [exclude], so no single source takes over the top of the feed.
     */
    fun interleave(
        sources: List<List<YoutubeVideo>>,
        limit: Int = 40,
        exclude: Set<String> = emptySet(),
    ): List<YoutubeVideo> {
        val seen = HashSet(exclude)
        val mixed = ArrayList<YoutubeVideo>()
        val longest = sources.maxOfOrNull { it.size } ?: 0
        for (index in 0 until longest) {
            for (source in sources) {
                if (mixed.size >= limit) return mixed
                val video = source.getOrNull(index) ?: continue
                if (seen.add(video.id)) mixed.add(video)
            }
        }
        return mixed
    }
}

/**
 * Search-box completion rules: YouTube's own suggestions lead (they are where the viewer's query
 * actually goes), local matches follow as the fallback, duplicates are dropped ignoring case and
 * the list is capped at [Limit].
 */
object YoutubeSuggestions {

    /** Most suggestions shown while typing. */
    const val Limit = 10

    fun merge(
        remote: List<String>,
        local: List<String>,
        limit: Int = Limit,
    ): List<String> {
        val out = LinkedHashMap<String, String>()
        for (source in listOf(remote, local)) {
            for (raw in source) {
                if (out.size >= limit) return out.values.toList()
                val clean = raw.trim()
                if (clean.isEmpty()) continue
                out.putIfAbsent(clean.lowercase(Locale.ROOT), clean)
            }
        }
        return out.values.toList()
    }
}

/**
 * Queue rules for the player's "Play next" and "Add to queue": deduped by video id, the video that
 * is already playing is never queued and the list is capped at [QueueLimit].
 */
object YoutubeQueue {

    /** Most videos kept queued. */
    const val QueueLimit = 50

    /** "Play next": puts [video] at the front, dropping an older copy of it. */
    fun addNext(
        queue: List<YoutubeVideo>,
        video: YoutubeVideo,
        currentId: String,
        limit: Int = QueueLimit,
    ): List<YoutubeVideo> {
        if (!canQueue(video, currentId)) return queue
        val rest = queue.filterNot { it.id == video.id }
        return (listOf(video) + rest).take(limit)
    }

    /** "Add to queue": appends [video] at the back unless it is already queued. */
    fun addLast(
        queue: List<YoutubeVideo>,
        video: YoutubeVideo,
        currentId: String,
        limit: Int = QueueLimit,
    ): List<YoutubeVideo> {
        if (!canQueue(video, currentId)) return queue
        if (queue.any { it.id == video.id }) return queue
        return (queue + video).take(limit)
    }

    /** Drops [videoId] from the queue; a blank id leaves the queue alone. */
    fun remove(queue: List<YoutubeVideo>, videoId: String): List<YoutubeVideo> {
        val clean = videoId.trim()
        if (clean.isEmpty()) return queue
        return queue.filterNot { it.id == clean }
    }

    /**
     * Shuffle-next pick: a random related video that is not the one playing, or `null` when the
     * rail has nothing else.
     */
    fun pickShuffled(
        related: List<YoutubeVideo>,
        currentId: String,
        random: Random = Random.Default,
    ): YoutubeVideo? {
        val candidates = related.filter { it.id.isNotBlank() && it.id != currentId }
        if (candidates.isEmpty()) return null
        return candidates[random.nextInt(candidates.size)]
    }

    private fun canQueue(video: YoutubeVideo, currentId: String): Boolean =
        video.id.isNotBlank() && video.id != currentId
}

/** Which caption track to keep selected when the playing video changes. */
object YoutubeCaptionRules {

    /**
     * The track in [tracks] that matches [previous] — the same URL first, then the same `vssId`,
     * then the same language (auto-generated or not). `null` when the new video offers no match.
     */
    fun match(tracks: List<YoutubeCaptionTrack>, previous: YoutubeCaptionTrack): YoutubeCaptionTrack? {
        if (tracks.isEmpty()) return null
        tracks.firstOrNull { it.url == previous.url && it.url.isNotBlank() }?.let { return it }
        if (previous.vssId.isNotBlank()) {
            tracks.firstOrNull { it.vssId == previous.vssId }?.let { return it }
        }
        if (previous.languageCode.isNotBlank()) {
            tracks.firstOrNull { track ->
                track.languageCode.equals(previous.languageCode, ignoreCase = true) &&
                    track.autoGenerated == previous.autoGenerated
            }?.let { return it }
        }
        return null
    }
}

/** The Library page's two tabs. */
enum class YoutubeLibraryTab { WATCH_LATER, PLAYLISTS }

/** Watch later sort order. The saved list is newest first, so oldest is its reverse. */
enum class YoutubeWatchLaterSort { NEWEST, OLDEST }

/** Pure rules behind the Library page: searching and sorting Watch later. */
object YoutubeLibraryRules {

    fun filter(
        videos: List<YoutubeVideo>,
        query: String,
        sort: YoutubeWatchLaterSort,
    ): List<YoutubeVideo> {
        val needle = query.trim()
        val matched = if (needle.isEmpty()) {
            videos
        } else {
            videos.filter { video ->
                video.title.contains(needle, ignoreCase = true) ||
                    video.channelName?.contains(needle, ignoreCase = true) == true
            }
        }
        return if (sort == YoutubeWatchLaterSort.OLDEST) matched.reversed() else matched
    }
}

/**
 * One-shot snackbar message for the hub, as a string resource so no UI text lives in the
 * ViewModel. [undoVideoId] is set when the snackbar offers "Undo" for a hidden video;
 * [undoHistory] when it offers "Undo" for rows removed from the watch history.
 */
data class YoutubeHubMessage(
    @StringRes val textRes: Int,
    val formatArg: String? = null,
    val undoVideoId: String? = null,
    val undoHistory: Boolean = false,
) {
    /** True when the snackbar has an Undo action to show. */
    val canUndo: Boolean get() = undoVideoId != null || undoHistory
}

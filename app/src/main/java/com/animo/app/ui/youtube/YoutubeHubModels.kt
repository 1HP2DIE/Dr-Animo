package com.animo.app.ui.youtube

import com.animo.app.youtube.YoutubeIgnored
import com.animo.app.youtube.YoutubeVideo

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

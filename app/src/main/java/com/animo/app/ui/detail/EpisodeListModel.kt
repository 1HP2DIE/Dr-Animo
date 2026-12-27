package com.animo.app.ui.detail

import com.animo.app.domain.model.Episode
import com.animo.app.ui.common.isPlayable

internal const val EPISODE_RANGE_SIZE = 50

/** Series longer than this keep the playing episode at the top of the list; shorter ones stay put. */
internal const val EPISODE_FOLLOW_THRESHOLD = 12

/**
 * A run of episodes by position in the ascending list ([start] until [end]), labelled with the real
 * episode numbers at its two ends — numbering may have gaps or not start at 1.
 */
internal data class EpisodeRange(val start: Int, val end: Int, val firstNumber: Int, val lastNumber: Int)

/** Where a jump lands: the range to select and the row inside it, as displayed. */
internal data class EpisodeJump(val range: Int, val row: Int)

/** [episodes] must be in ascending order, as for everything below. */
internal fun episodeRanges(episodes: List<Episode>): List<EpisodeRange> =
    (episodes.indices step EPISODE_RANGE_SIZE).map { start ->
        val end = minOf(start + EPISODE_RANGE_SIZE, episodes.size)
        EpisodeRange(start, end, episodes[start].number, episodes[end - 1].number)
    }

/** `null` when no episode carries [number]. */
internal fun findEpisodeJump(episodes: List<Episode>, number: Int, newestFirst: Boolean): EpisodeJump? {
    val index = episodes.indexOfFirst { it.number == number }
    if (index < 0) return null
    val range = index / EPISODE_RANGE_SIZE
    val offset = index % EPISODE_RANGE_SIZE
    val size = minOf(EPISODE_RANGE_SIZE, episodes.size - range * EPISODE_RANGE_SIZE)
    return EpisodeJump(range, if (newestFirst) size - 1 - offset else offset)
}

/** The first [count] playable episodes after [index] that are not in [takenIds]. */
internal fun nextToDownload(
    episodes: List<Episode>,
    index: Int,
    takenIds: Set<Long>,
    count: Int = 5,
): List<Episode> = episodes.asSequence()
    .drop(index + 1)
    .filter { it.isPlayable() && it.id !in takenIds }
    .take(count)
    .toList()

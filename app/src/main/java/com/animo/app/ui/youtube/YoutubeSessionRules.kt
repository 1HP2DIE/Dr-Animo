package com.animo.app.ui.youtube

import com.animo.app.ui.Routes

/** What the live YouTube session is playing, as far as opening the player page cares. */
internal data class YoutubeSessionSnapshot(
    val requestKey: String,
    val videoId: String,
    val audioOnly: Boolean,
    /** The video never resolved, so there is nothing worth keeping. */
    val failed: Boolean = false,
)

internal sealed interface YoutubeOpenDecision {
    /** The same player page again (activity recreation, back from verify): leave playback alone. */
    data object Keep : YoutubeOpenDecision

    /** A new page for the video already loaded: hand it the live player. */
    data class Reuse(val toggleAudioOnly: Boolean) : YoutubeOpenDecision

    /** Release whatever is live and start over. */
    data object Replace : YoutubeOpenDecision
}

/**
 * [expanding] is true when the page was opened from the mini player, which always means "show what
 * is playing" whatever the route arguments say; a failed session has nothing to show, so
 * expanding it replaces it. Without expanding, the same request page keeps its session even when
 * it failed (activity recreation, back from verify), because that page still owns the state.
 */
internal fun youtubeOpenDecision(
    current: YoutubeSessionSnapshot?,
    requestKey: String,
    videoId: String,
    audioOnly: Boolean,
    expanding: Boolean,
): YoutubeOpenDecision = when {
    current == null -> YoutubeOpenDecision.Replace
    expanding -> if (current.failed) {
        YoutubeOpenDecision.Replace
    } else {
        YoutubeOpenDecision.Reuse(toggleAudioOnly = false)
    }
    current.requestKey == requestKey -> YoutubeOpenDecision.Keep
    current.videoId == videoId && !current.failed ->
        YoutubeOpenDecision.Reuse(toggleAudioOnly = current.audioOnly != audioOnly)
    else -> YoutubeOpenDecision.Replace
}

/**
 * Whether arriving at [route] ends the session. The player and verify pages keep it, the hub and
 * channel pages keep it only when there is a player to minimize, and anything else ends it. A null
 * route is the graph not being ready yet.
 *
 * The keep list ([Routes.YOUTUBE], [Routes.YOUTUBE_CHANNEL], [Routes.YOUTUBE_PLAYER],
 * [Routes.YOUTUBE_VERIFY]) is exhaustive on purpose: every route outside it releases the session,
 * so a new YouTube-flow route must be added here or the mini player's playback dies on arrival.
 */
internal fun youtubeRouteReleasesSession(route: String?, hasPlayer: Boolean): Boolean = when (route) {
    null, Routes.YOUTUBE_PLAYER, Routes.YOUTUBE_VERIFY -> false
    Routes.YOUTUBE, Routes.YOUTUBE_CHANNEL -> !hasPlayer
    else -> true
}

/** "views · age", leaving out whatever is unknown. */
internal fun youtubeMetaLine(vararg parts: String?): String =
    parts.filterNot { it.isNullOrBlank() }.joinToString(" · ")

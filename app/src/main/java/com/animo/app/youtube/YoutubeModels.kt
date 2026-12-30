package com.animo.app.youtube

import kotlinx.serialization.Serializable

/**
 * One YouTube video row. Deliberately flat and serializable: the same shape is used for search
 * results, music results and channel uploads, and a subscribed channel list is persisted as JSON.
 */
@Serializable
data class YoutubeVideo(
    val id: String,
    val title: String,
    val channelId: String? = null,
    val channelName: String? = null,
    val thumbnailUrl: String? = null,
    val durationSeconds: Int? = null,
    val durationText: String? = null,
    val viewsText: String? = null,
    val publishedText: String? = null,
)

/**
 * Local watch progress for one video: the Continue Watching rail and the recent-history list read
 * this, and tapping a resumable entry passes [positionMs] to the player. Kept on-device only.
 */
@Serializable
data class YoutubeWatchProgress(
    val video: YoutubeVideo,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val updatedAt: Long = 0L,
) {
    val fraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

    val finished: Boolean
        get() = durationMs > 0L && positionMs >= durationMs - 5_000L

    /** Worth offering in Continue Watching: started, not basically finished. */
    val resumable: Boolean
        get() = durationMs > 0L && positionMs >= 5_000L && !finished
}

/** `125` → `2:05`, `3948` → `1:05:48`. Mirrors the UI clock for stored history rows. */
fun formatYoutubeDuration(totalSeconds: Int): String {
    val seconds = totalSeconds.coerceAtLeast(0)
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** A YouTube channel the viewer subscribed to (or a search hit waiting to be added). */
@Serializable
data class YoutubeChannel(
    val id: String,
    val title: String,
    val handle: String? = null,
    val thumbnailUrl: String? = null,
    val subscribersText: String? = null,
    val videoCountText: String? = null,
    val description: String? = null,
)

/**
 * One format entry from InnerTube's `streamingData`. [audioOnly] / [videoOnly] come from which
 * array the format was listed in (`adaptiveFormats` are always split; `formats` are muxed).
 */
@Serializable
data class YoutubeFormat(
    val itag: Int,
    val url: String,
    val mimeType: String,
    val height: Int? = null,
    val width: Int? = null,
    val qualityLabel: String? = null,
    val fps: Int? = null,
    val bitrate: Int = 0,
    val audioOnly: Boolean = false,
    val videoOnly: Boolean = false,
    /** Size of the whole file in bytes, when the player response says it. */
    val contentLength: Long? = null,
)

/** One selectable video quality, e.g. 720p. [usesMerge] = video-only + a separate audio track. */
data class YoutubeQuality(
    val height: Int,
    val label: String,
    val usesMerge: Boolean,
)

/** What ExoPlayer loads. `videoUrl == null` with [audioUrl] set = music (audio-only) mode. */
data class YoutubePlayback(
    val videoUrl: String? = null,
    val audioUrl: String? = null,
    val hlsUrl: String? = null,
) {
    val isAudioOnly: Boolean get() = videoUrl == null && hlsUrl == null
}

/**
 * A signed googlevideo URL captured from the invisible-WebView fallback. [mimeType] is the `mime`
 * query parameter the player sent (empty when absent).
 */
data class CapturedUrl(
    val url: String,
    val mimeType: String = "",
)

/** One watch-page `next` answer: the related rail and the video's chapter markers. */
data class YoutubeWatchPage(
    val related: List<YoutubeVideo> = emptyList(),
    val chapters: List<YoutubeChapter> = emptyList(),
)

/** One page of channel uploads plus the continuation token for the next page. */
data class YoutubePage(
    val items: List<YoutubeVideo>,
    val nextToken: String? = null,
)

/** The channel page tabs [YoutubeClient.channelTab] can open. */
enum class YoutubeChannelTab { HOME, VIDEOS, LIVE, PLAYLISTS }

/**
 * One playlist card from a channel's Playlists tab (a `lockupViewModel` with
 * `LOCKUP_CONTENT_TYPE_PLAYLIST`). [id] is the bare playlist id: any `VL` browse prefix the
 * response carried is stripped, and [YoutubeClient.playlistVideos] re-adds it.
 */
@Serializable
data class YoutubePlaylist(
    val id: String,
    val title: String,
    val thumbnailUrl: String? = null,
    val videoCountText: String? = null,
    val channelName: String? = null,
    val channelId: String? = null,
)

/** One page of a channel tab: videos (Home/Videos/Live) or playlists (Playlists). */
data class YoutubeChannelTabPage(
    val videos: List<YoutubeVideo> = emptyList(),
    val playlists: List<YoutubePlaylist> = emptyList(),
    val nextToken: String? = null,
)

/** One caption track from the player response's `captions.playerCaptionsTracklistRenderer`. */
@Serializable
data class YoutubeCaptionTrack(
    /** Timed-text base URL; [YoutubeClient.fetchCaptionCues] requests it with `fmt=json3`. */
    val url: String,
    val languageCode: String = "",
    val name: String = "",
    /** True for YouTube's automatically generated (`kind == "asr"`) track. */
    val autoGenerated: Boolean = false,
    val vssId: String = "",
)

/**
 * One timed caption line from a `fmt=json3` track. `endMs <= startMs` means the track gave no
 * duration for that event; [YoutubeCaptions.activeCue] then ends it at the next cue's start.
 */
@Serializable
data class YoutubeCaptionCue(
    val startMs: Long,
    val endMs: Long,
    val text: String,
)

/** One chapter marker from the player response (`chapterRenderer` / description chapter). */
@Serializable
data class YoutubeChapter(
    val startMs: Long,
    val title: String,
)

/** Caption timing helper for the player overlay; pure so it is covered by JVM unit tests. */
object YoutubeCaptions {
    /**
     * The caption text visible at [positionMs]: the last cue (in [cues] order, which
     * `YoutubeParsers.parseCaptionJson3` returns sorted by start) that starts at or before the
     * position and has not ended yet. A cue with no end (`endMs <= startMs`) runs until the next
     * cue's start, or is open-ended when it is last. Returns trimmed text, or `null` when no cue
     * is active or the active cue is blank.
     */
    fun activeCue(cues: List<YoutubeCaptionCue>, positionMs: Long): String? {
        var active: YoutubeCaptionCue? = null
        var activeEnd = 0L
        for ((index, cue) in cues.withIndex()) {
            if (cue.startMs > positionMs) continue
            active = cue
            activeEnd = if (cue.endMs > cue.startMs) {
                cue.endMs
            } else {
                cues.asSequence()
                    .drop(index + 1)
                    .firstOrNull { it.startMs > cue.startMs }
                    ?.startMs
                    ?: Long.MAX_VALUE
            }
        }
        val cue = active ?: return null
        if (positionMs >= activeEnd) return null
        return cue.text.trim().takeIf { it.isNotEmpty() }
    }
}

/**
 * Everything the player needs for one video, straight from the InnerTube `player` response.
 *
 * Selection rules ([playback], [qualities]) are pure on purpose so they can be unit-tested on the
 * JVM without a device or the network.
 */
@Serializable
data class YoutubeStreamInfo(
    val videoId: String,
    val title: String,
    val author: String,
    val channelId: String? = null,
    val lengthSeconds: Int = 0,
    val thumbnailUrl: String? = null,
    val isLive: Boolean = false,
    val hlsUrl: String? = null,
    val formats: List<YoutubeFormat> = emptyList(),
    /** Caption tracks the player response offered (empty when the video has none). */
    val captionTracks: List<YoutubeCaptionTrack> = emptyList(),
    /** Chapter markers the player response offered, sorted by start (empty when none). */
    val chapters: List<YoutubeChapter> = emptyList(),
) {
    /** Muxed video+audio streams (the `formats` array). */
    val progressiveFormats: List<YoutubeFormat>
        get() = formats.filter { !it.audioOnly && !it.videoOnly && it.url.isNotBlank() }

    /** Video-only renditions (`adaptiveFormats`), need a separate audio track. */
    val videoOnlyFormats: List<YoutubeFormat>
        get() = formats.filter { it.videoOnly && it.url.isNotBlank() }

    /** Audio-only renditions (`adaptiveFormats`), used by music mode and merged streams. */
    val audioFormats: List<YoutubeFormat>
        get() = formats.filter { it.audioOnly && it.url.isNotBlank() }

    /** Heights the player can actually play, highest first. */
    val qualities: List<YoutubeQuality>
        get() {
            val heights = LinkedHashSet<Int>()
            progressiveFormats.mapNotNullTo(heights) { it.height?.takeIf { h -> h > 0 } }
            videoOnlyFormats.mapNotNullTo(heights) { it.height?.takeIf { h -> h > 0 } }
            val audio = bestAudio()
            return heights.sortedDescending().mapNotNull { height ->
                when {
                    progressiveAt(height) != null -> YoutubeQuality(height, "${height}p", usesMerge = false)
                    videoOnlyAt(height) != null && audio != null ->
                        YoutubeQuality(height, "${height}p", usesMerge = true)
                    else -> null
                }
            }
        }

    /** Best rendition at or below 720p, or the highest one when nothing that low is offered. */
    fun defaultQuality(): YoutubeQuality? =
        qualities.firstOrNull { it.height <= 720 } ?: qualities.firstOrNull()

    /** Best audio track: m4a (AAC) first for broad decoder support, then highest bitrate. */
    fun bestAudio(): YoutubeFormat? {
        val audio = audioFormats
        if (audio.isEmpty()) return null
        val m4a = audio.filter { it.mimeType.startsWith("audio/mp4") }
        return (m4a.ifEmpty { audio }).maxByOrNull { it.bitrate }
    }

    /**
     * Picks the stream(s) for [height] (`null` = default quality) and [audioOnly].
     *
     * Audio-only tries the best audio track and only falls back to video when the response has no
     * audio-only format. Video prefers a muxed rendition at the chosen height, then a video-only
     * rendition merged with the best audio track, then any muxed stream, and HLS last.
     */
    fun playback(height: Int?, audioOnly: Boolean): YoutubePlayback? {
        // A live stream's adaptive URLs are DASH live segments that only play through a manifest;
        // its HLS variant is the one URL the progressive Media3 player can follow.
        if (isLive) hlsUrl?.takeIf { it.isNotBlank() }?.let { return YoutubePlayback(hlsUrl = it) }
        val audio = bestAudio()
        if (audioOnly) {
            return audio?.let { YoutubePlayback(audioUrl = it.url) }
                ?: playback(height, audioOnly = false)
        }
        val target = height ?: defaultQuality()?.height
        if (target != null) {
            progressiveAt(target)?.let { return YoutubePlayback(videoUrl = it.url) }
            val video = videoOnlyAt(target)
            if (video != null && audio != null) {
                return YoutubePlayback(videoUrl = video.url, audioUrl = audio.url)
            }
        }
        val muxed = progressiveFormats.firstOrNull { it.mimeType.startsWith("video/mp4") }
            ?: progressiveFormats.firstOrNull()
        if (muxed != null) return YoutubePlayback(videoUrl = muxed.url)
        if (audio == null) {
            hlsUrl?.takeIf { it.isNotBlank() }?.let { return YoutubePlayback(hlsUrl = it) }
        }
        val video = videoOnlyFallback()
        if (video != null && audio != null) return YoutubePlayback(videoUrl = video.url, audioUrl = audio.url)
        hlsUrl?.takeIf { it.isNotBlank() }?.let { return YoutubePlayback(hlsUrl = it) }
        return null
    }

    private fun progressiveAt(height: Int): YoutubeFormat? {
        val at = progressiveFormats.filter { it.height == height }
        return at.firstOrNull { it.mimeType.startsWith("video/mp4") } ?: at.firstOrNull()
    }

    private fun videoOnlyAt(height: Int): YoutubeFormat? =
        pickVideo(videoOnlyFormats.filter { it.height == height })

    private fun videoOnlyFallback(): YoutubeFormat? = pickVideo(videoOnlyFormats)

    /** Prefer H.264/AVC mp4 (plays on every decoder ever shipped), then any mp4, then the rest. */
    private fun pickVideo(candidates: List<YoutubeFormat>): YoutubeFormat? {
        if (candidates.isEmpty()) return null
        val avc = candidates.filter {
            it.mimeType.startsWith("video/mp4") && !it.mimeType.contains("av01")
        }
        val mp4 = candidates.filter { it.mimeType.startsWith("video/mp4") }
        return (avc.ifEmpty { mp4 }.ifEmpty { candidates }).maxByOrNull { it.bitrate }
    }
}

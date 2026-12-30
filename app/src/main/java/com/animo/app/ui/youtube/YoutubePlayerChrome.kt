package com.animo.app.ui.youtube

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.animo.app.R
import com.animo.app.ui.common.formatClock
import com.animo.app.youtube.YoutubeChapter
import com.animo.app.youtube.YoutubeVideo
import kotlin.math.roundToInt

/**
 * Fixed colour and gradient roles for the YouTube player chrome. The YouTube overlay is always
 * white-on-video with its own red progress line, independent of the app theme.
 */
internal object YoutubeChrome {
    /** YouTube's progress red, measured from the shipping app (#FF0033 — not brand #FF0000). */
    val red = Color(0xFFFF0033)
    val white = Color(0xFFFFFFFF)
    val whiteMuted = Color(0xB3FFFFFF)
    val track = Color(0x4DFFFFFF)
    val buffered = Color(0x66FFFFFF)

    /** Translucent black behind round controls (~30%). */
    val controlFill = Color(0x4D000000)

    /** Heavier black behind pills and mini-player buttons (~60%). */
    val pillFill = Color(0x99000000)
    val captionBox = Color(0x99000000)

    val topScrim = Brush.verticalGradient(listOf(Color(0x73000000), Color(0x00000000)))
    val bottomScrim = Brush.verticalGradient(listOf(Color(0x00000000), Color(0x80000000)))
}

/**
 * Full-bleed YouTube timeline: a 3dp line drawn on the video's bottom edge, #FF0033 played part,
 * pale buffered part, 12dp thumb that grows to 20dp while dragging, 2dp openings at chapter
 * boundaries and a rounded timestamp + chapter title pill floating above the thumb.
 */
@Composable
internal fun YoutubeSeekBar(
    positionMs: Long,
    bufferedMs: Long,
    durationMs: Long,
    chapters: List<YoutubeChapter>,
    onScrub: (Long) -> Unit,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    /** How far the drawn line sits above the bottom of the touch container (portrait clears the sheet overlap). */
    trackInset: androidx.compose.ui.unit.Dp = 7.dp,
) {
    val enabled = durationMs > 0L
    val safeDuration = durationMs.coerceAtLeast(1L)
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val fraction = dragFraction ?: (positionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    val bufferedFraction = (bufferedMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    val dragging = dragFraction != null
    val grow by animateFloatAsState(
        targetValue = if (dragging) 1f else 0f,
        animationSpec = tween(durationMillis = 120),
        label = "youtube-seek-grow",
    )
    val density = LocalDensity.current
    var barWidthPx by remember { mutableIntStateOf(0) }
    var pillWidthPx by remember { mutableIntStateOf(0) }
    var pillHeightPx by remember { mutableIntStateOf(0) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(36.dp)
            .onSizeChanged { barWidthPx = it.width }
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                if (enabled) {
                    setProgress { target ->
                        onSeek((target.coerceIn(0f, 1f) * safeDuration).toLong())
                        true
                    }
                }
            }
            .pointerInput(enabled, safeDuration) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset ->
                    val target = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                    onSeek((target * safeDuration).toLong())
                }
            }
            .pointerInput(enabled, safeDuration) {
                if (!enabled) return@pointerInput
                fun fractionAt(x: Float) = (x / size.width.toFloat()).coerceIn(0f, 1f)
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        val start = fractionAt(offset.x)
                        dragFraction = start
                        onScrub((start * safeDuration).toLong())
                    },
                    onDragEnd = {
                        val released = dragFraction
                        dragFraction = null
                        if (released != null) onSeek((released * safeDuration).toLong())
                    },
                    onDragCancel = {
                        val released = dragFraction
                        dragFraction = null
                        if (released != null) onSeek((released * safeDuration).toLong())
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val current = fractionAt(change.position.x)
                        dragFraction = current
                        onScrub((current * safeDuration).toLong())
                    },
                )
            },
    ) {
        Canvas(
            Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
        ) {
            val trackHeight = 3.dp.toPx()
            val thumbRadius = (6.dp + 4.dp * grow).toPx()
            val centerY = size.height - trackInset.toPx()
            val top = centerY - trackHeight / 2f
            val corner = CornerRadius(trackHeight / 2f, trackHeight / 2f)

            fun channel(color: Color, to: Float) {
                if (to <= 0f) return
                drawRoundRect(
                    color = color,
                    topLeft = Offset(0f, top),
                    size = Size(size.width * to, trackHeight),
                    cornerRadius = corner,
                )
            }
            channel(YoutubeChrome.track, 1f)
            channel(YoutubeChrome.buffered, bufferedFraction)
            channel(YoutubeChrome.red, fraction)

            // 2dp openings at chapter boundaries (3dp while dragging), like the shipping bar.
            if (enabled && chapters.size > 1) {
                val gap = (if (dragging) 3.dp else 2.dp).toPx()
                chapters.drop(1).forEach { chapter ->
                    val at = chapter.startMs
                    if (at in 1 until safeDuration) {
                        val x = size.width * (at.toFloat() / safeDuration)
                        drawRect(
                            color = Color.Black,
                            topLeft = Offset(x - gap / 2f, top - 1f),
                            size = Size(gap, trackHeight + 2f),
                            blendMode = BlendMode.Clear,
                        )
                    }
                }
            }

            if (enabled) {
                drawCircle(
                    color = YoutubeChrome.red,
                    radius = thumbRadius,
                    center = Offset(size.width * fraction, centerY),
                )
            }
        }

        // Scrub pill: timestamp + the chapter it lands in, floating above the thumb.
        val dragAt = dragFraction
        if (dragAt != null && barWidthPx > 0) {
            val targetMs = (dragAt * safeDuration).toLong()
            val chapter = chapters.lastOrNull { it.startMs <= targetMs }?.title
            val x = (barWidthPx * dragAt - pillWidthPx / 2f)
                .coerceIn(0f, (barWidthPx - pillWidthPx).toFloat().coerceAtLeast(0f))
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .wrapContentSize(align = Alignment.TopStart, unbounded = true)
                    .offset {
                        IntOffset(
                            x.roundToInt(),
                            -(pillHeightPx + with(density) { 4.dp.roundToPx() }),
                        )
                    }
                    .onSizeChanged {
                        pillWidthPx = it.width
                        pillHeightPx = it.height
                    }
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xE6000000))
                    .padding(horizontal = 12.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = formatClock(targetMs),
                    color = YoutubeChrome.white,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                if (!chapter.isNullOrBlank()) {
                    Text(
                        text = chapter,
                        color = YoutubeChrome.white,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 180.dp),
                    )
                }
            }
        }
    }
}

/** Time capsule bottom-left: `0:26 / 33:22`; tapping flips the right side to remaining time. */
@Composable
internal fun YoutubeTimeCapsule(
    positionMs: Long,
    durationMs: Long,
    showRemaining: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val position = formatClock(positionMs)
    val right = if (showRemaining) {
        "-" + formatClock((durationMs - positionMs).coerceAtLeast(0L))
    } else {
        formatClock(durationMs)
    }
    val label = stringResource(R.string.ui_youtube_player_time_toggle)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(YoutubeChrome.pillFill)
            .clickable(onClick = onToggle)
            .semantics { contentDescription = "$position $right" }
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "$position / $right",
            color = YoutubeChrome.white,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/** Round 48dp overlay button with the translucent control fill. */
@Composable
internal fun YoutubeCircleButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconSize: Int = 26,
    tint: Color = YoutubeChrome.white,
    fill: Color = YoutubeChrome.controlFill,
) {
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(fill)
            .clickable(onClick = onClick)
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(iconSize.dp),
        )
    }
}

/** Top row: collapse chevron, landscape title + channel, play/pause capsule, CC, PiP, settings. */
@Composable
internal fun YoutubeTopBar(
    landscape: Boolean,
    title: String,
    channel: String,
    playing: Boolean,
    captionsOn: Boolean,
    onCollapse: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onToggleCaptions: () -> Unit,
    onPip: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        YoutubeCircleButton(
            icon = Icons.Rounded.KeyboardArrowDown,
            contentDescription = stringResource(R.string.ui_youtube_player_collapse),
            onClick = onCollapse,
            iconSize = 28,
            fill = Color.Transparent,
        )
        if (landscape) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp),
            ) {
                Text(
                    text = title,
                    color = YoutubeChrome.white,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (channel.isNotBlank()) {
                    Text(
                        text = channel,
                        color = YoutubeChrome.whiteMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } else {
            Spacer(Modifier.weight(1f))
        }
        PlayPauseCapsule(playing = playing, onClick = onTogglePlayPause)
        IconTopBarButton(
            icon = Icons.Rounded.Subtitles,
            contentDescription = stringResource(R.string.ui_youtube_player_captions_toggle),
            onClick = onToggleCaptions,
            tint = if (captionsOn) YoutubeChrome.white else YoutubeChrome.whiteMuted,
        )
        IconTopBarButton(
            icon = Icons.Rounded.PictureInPictureAlt,
            contentDescription = stringResource(R.string.ui_youtube_player_pip),
            onClick = onPip,
        )
        IconTopBarButton(
            icon = Icons.Rounded.Settings,
            contentDescription = stringResource(R.string.ui_youtube_player_settings),
            onClick = onSettings,
        )
    }
}

/** The top-right toggle pill: translucent track with a white thumb carrying ▶ or ⏸. */
@Composable
private fun PlayPauseCapsule(playing: Boolean, onClick: () -> Unit) {
    val label = stringResource(if (playing) R.string.ui_youtube_pause else R.string.ui_youtube_play)
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = label
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(width = 44.dp, height = 26.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(YoutubeChrome.controlFill)
                .padding(3.dp),
            contentAlignment = if (playing) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(YoutubeChrome.white),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = Color.Black,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

@Composable
private fun IconTopBarButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    tint: Color = YoutubeChrome.white,
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(24.dp),
        )
    }
}

/** Centre transport: previous, play/pause, next — three 48dp circles on one row. */
@Composable
internal fun YoutubeCenterControls(
    playing: Boolean,
    onPrevious: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(28.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        YoutubeCircleButton(
            icon = Icons.Rounded.SkipPrevious,
            contentDescription = stringResource(R.string.ui_youtube_player_previous),
            onClick = onPrevious,
            iconSize = 28,
        )
        YoutubeCircleButton(
            icon = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = stringResource(if (playing) R.string.ui_youtube_pause else R.string.ui_youtube_play),
            onClick = onTogglePlayPause,
            iconSize = 30,
        )
        YoutubeCircleButton(
            icon = Icons.Rounded.SkipNext,
            contentDescription = stringResource(R.string.ui_youtube_next),
            onClick = onNext,
            iconSize = 28,
        )
    }
}

/** Fullscreen toggle sitting bottom-right of the video. */
@Composable
internal fun YoutubeFullscreenButton(
    fullscreen: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    YoutubeCircleButton(
        icon = if (fullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
        contentDescription = stringResource(
            if (fullscreen) R.string.ui_player_exit_fullscreen else R.string.ui_player_fullscreen,
        ),
        onClick = onClick,
        modifier = modifier,
        iconSize = 24,
    )
}

/**
 * Captions: each line in its own black rounded box (4dp radius), left-aligned inside a centred
 * container, 16sp white — the way the YouTube overlay reads a two-line cue.
 */
@Composable
internal fun YoutubeCaptionsOverlay(text: String, modifier: Modifier = Modifier) {
    val lines = remember(text) {
        text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }.take(3)
    }
    if (lines.isEmpty()) return
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.width(IntrinsicSize.Max),
            horizontalAlignment = Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            lines.forEach { line ->
                Text(
                    text = line,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(YoutubeChrome.captionBox)
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                    color = Color.White,
                    fontSize = 16.sp,
                    lineHeight = 21.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Locked player: no controls, no gestures. A centred pill reads "Screen locked"; the first tap on
 * the video turns it into "Tap to unlock" and tapping the pill itself unlocks the controls.
 */
@Composable
internal fun YoutubeLockOverlay(
    showUnlockHint: Boolean,
    onTapVideo: () -> Unit,
    onUnlock: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTapVideo,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(24.dp))
                .background(YoutubeChrome.pillFill)
                .clickable(onClick = onUnlock)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = null,
                tint = YoutubeChrome.white,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(
                    if (showUnlockHint) R.string.ui_youtube_player_tap_to_unlock
                    else R.string.ui_youtube_player_screen_locked,
                ),
                color = YoutubeChrome.white,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/**
 * Landscape-only bottom action row: like, save, share, more actions, and a "More videos" chip
 * with the next video's thumbnail that opens the tray.
 */
@Composable
internal fun YoutubeLandscapeActions(
    state: YoutubePlayerUiState,
    onLike: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onMore: () -> Unit,
    onMoreVideos: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        val saved = state.videoId in state.watchLaterIds
        LandscapeActionButton(
            icon = if (state.loved) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            contentDescription = stringResource(R.string.ui_youtube_player_like),
            onClick = onLike,
            tint = if (state.loved) YoutubeChrome.red else YoutubeChrome.white,
        )
        LandscapeActionButton(
            icon = if (saved) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
            contentDescription = stringResource(
                if (saved) R.string.ui_youtube_player_saved else R.string.ui_youtube_player_save,
            ),
            onClick = onSave,
            tint = if (saved) YoutubeChrome.white else YoutubeChrome.whiteMuted,
        )
        LandscapeActionButton(
            icon = Icons.Rounded.Share,
            contentDescription = stringResource(R.string.ui_youtube_share),
            onClick = onShare,
        )
        LandscapeActionButton(
            icon = Icons.Rounded.MoreVert,
            contentDescription = stringResource(R.string.ui_youtube_more_actions),
            onClick = onMore,
        )
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onMoreVideos)
                .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.ui_youtube_player_more_videos),
                color = YoutubeChrome.white,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            val next = state.queue.firstOrNull() ?: state.related.firstOrNull()
            if (next != null) {
                Box(
                    modifier = Modifier
                        .size(width = 64.dp, height = 36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF1E1E1E)),
                ) {
                    if (!next.thumbnailUrl.isNullOrBlank()) {
                        YoutubeThumbnail(
                            url = next.thumbnailUrl,
                            modifier = Modifier.matchParentSize(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LandscapeActionButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    tint: Color = YoutubeChrome.white,
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(24.dp),
        )
    }
}

/** The "More videos" landscape tray: header, close, horizontal 16:9 cards. */
@Composable
internal fun YoutubeMoreVideosTray(
    videos: List<YoutubeVideo>,
    onPlay: (YoutubeVideo) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xE6000000))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.ui_youtube_player_more_videos),
                    color = YoutubeChrome.white,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                IconTopBarButton(
                    icon = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.ui_player_menu_close),
                    onClick = onDismiss,
                )
            }
            if (videos.isEmpty()) {
                Text(
                    text = stringResource(R.string.ui_youtube_player_more_videos_empty),
                    color = YoutubeChrome.whiteMuted,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(20.dp),
                )
            } else {
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(videos, key = { it.id }) { video ->
                        Column(
                            modifier = Modifier
                                .width(220.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onPlay(video) },
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(124.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFF1E1E1E)),
                            ) {
                                if (!video.thumbnailUrl.isNullOrBlank()) {
                                    YoutubeThumbnail(
                                        url = video.thumbnailUrl,
                                        modifier = Modifier.matchParentSize(),
                                    )
                                }
                                if (!video.durationText.isNullOrBlank()) {
                                    VideoDurationPill(
                                        text = video.durationText,
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(6.dp),
                                    )
                                }
                            }
                            Text(
                                text = video.title,
                                color = YoutubeChrome.white,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                            val meta = listOfNotNull(
                                video.channelName?.takeIf { it.isNotBlank() },
                                video.viewsText?.takeIf { it.isNotBlank() },
                            ).joinToString(" · ")
                            if (meta.isNotEmpty()) {
                                Text(
                                    text = meta,
                                    color = YoutubeChrome.whiteMuted,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

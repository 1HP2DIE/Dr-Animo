package com.animo.app.ui.youtube

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.animo.app.R
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * A YouTube browse page with the floating mini player docked bottom-right while something is
 * loaded, and [bottomBar] under both.
 */
@Composable
internal fun WithYoutubeMiniPlayer(
    onExpand: (YoutubePlayerUiState) -> Unit,
    modifier: Modifier = Modifier,
    bottomBar: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.(Modifier) -> Unit,
) {
    val session = YoutubeSessionHolder.current?.takeIf { it.player != null }
    Column(modifier.fillMaxSize()) {
        // Whatever is docked below takes over the navigation bar inset, so the page above must not pad for it too.
        Box(
            modifier = Modifier
                .weight(1f)
                .then(
                    if (session != null || bottomBar != null) {
                        Modifier.consumeWindowInsets(WindowInsets.navigationBars)
                    } else {
                        Modifier
                    },
                ),
        ) {
            Column(Modifier.fillMaxSize()) {
                content(Modifier.weight(1f))
            }
            if (session != null) {
                YoutubeMiniPlayer(
                    session = session,
                    onExpand = onExpand,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .then(
                            if (bottomBar == null) Modifier.navigationBarsPadding() else Modifier,
                        )
                        .padding(end = 8.dp, bottom = 8.dp),
                )
            }
        }
        bottomBar?.invoke()
    }
}

/**
 * The modern YouTube mini player: a 198dp square docked bottom-right, video filling the box,
 * always-visible 48dp pause (top-left) and close (top-right), title chip bottom-left and the red
 * progress line along the bottom edge. Drag sideways past a third of its width to dismiss.
 */
@Composable
private fun YoutubeMiniPlayer(
    session: YoutubeSession,
    onExpand: (YoutubePlayerUiState) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by session.viewModel.state.collectAsStateWithLifecycle()
    var playing by remember(session) { mutableStateOf(false) }
    var progress by remember(session) { mutableFloatStateOf(0f) }
    var dragX by remember(session) { mutableFloatStateOf(0f) }

    val resumed = rememberIsResumed()
    LaunchedEffect(session, resumed) {
        if (!resumed) return@LaunchedEffect
        while (true) {
            val player = session.player ?: break
            val duration = player.duration
            playing = player.isPlaying
            progress = if (duration > 0L) {
                (player.currentPosition.toFloat() / duration).coerceIn(0f, 1f)
            } else {
                0f
            }
            delay(250L)
        }
    }

    Box(
        modifier = modifier
            .offset { IntOffset(dragX.roundToInt(), 0) }
            .size(198.dp)
            .shadow(4.dp, RoundedCornerShape(8.dp))
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black)
            .pointerInput(session) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        if (abs(dragX) > size.width / 3f) YoutubeSessionHolder.release() else dragX = 0f
                    },
                    onDragCancel = { dragX = 0f },
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        dragX += amount
                    },
                )
            }
            .clickable { onExpand(state) },
    ) {
        if (state.audioOnly) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(56.dp),
                )
            }
        } else {
            YoutubeThumbnail(
                url = state.thumbnailUrl,
                modifier = Modifier.matchParentSize(),
            )
        }

        MiniPlayerButton(
            icon = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = stringResource(
                if (playing) R.string.ui_youtube_pause else R.string.ui_youtube_play,
            ),
            onClick = session::togglePlayPause,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(4.dp),
        )
        MiniPlayerButton(
            icon = Icons.Rounded.Close,
            contentDescription = stringResource(R.string.ui_youtube_mini_close),
            onClick = YoutubeSessionHolder::release,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(4.dp),
        )

        if (state.title.isNotBlank()) {
            Text(
                text = state.title,
                color = Color.White,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 6.dp, end = 6.dp, bottom = 8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(YoutubeChrome.pillFill)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }

        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(2.5.dp)
                .background(YoutubeChrome.track),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress)
                    .height(2.5.dp)
                    .background(YoutubeChrome.red),
            )
        }
    }
}

@Composable
private fun MiniPlayerButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(YoutubeChrome.pillFill)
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
            tint = Color.White,
            modifier = Modifier.size(22.dp),
        )
    }
}

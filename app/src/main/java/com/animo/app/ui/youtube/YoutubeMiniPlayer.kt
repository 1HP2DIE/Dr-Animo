package com.animo.app.ui.youtube

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.animo.app.R
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * A YouTube browse page with the mini player docked under it while something is loaded, and
 * [bottomBar] under both.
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
        content(
            Modifier
                .weight(1f)
                .then(
                    if (session != null || bottomBar != null) {
                        Modifier.consumeWindowInsets(WindowInsets.navigationBars)
                    } else {
                        Modifier
                    },
                ),
        )
        if (session != null) {
            YoutubeMiniPlayer(
                session = session,
                onExpand = onExpand,
                modifier = if (bottomBar != null) {
                    Modifier.consumeWindowInsets(WindowInsets.navigationBars)
                } else {
                    Modifier
                },
            )
        }
        bottomBar?.invoke()
    }
}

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
    val hasNext = state.related.isNotEmpty() && !state.loading

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier
            .fillMaxWidth()
            .offset { IntOffset(dragX.roundToInt(), 0) }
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
            },
    ) {
        Column(Modifier.navigationBarsPadding()) {
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                drawStopIndicator = {},
                gapSize = 0.dp,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onExpand(state) }
                    .padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .width(80.dp)
                        .height(45.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                ) {
                    AsyncImage(
                        model = state.thumbnailUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize(),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = state.title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = state.channelName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = session::togglePlayPause, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = stringResource(
                            if (playing) R.string.ui_youtube_pause else R.string.ui_youtube_play,
                        ),
                    )
                }
                IconButton(
                    onClick = session.viewModel::playNextVideo,
                    enabled = hasNext,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = stringResource(R.string.ui_youtube_next),
                    )
                }
                IconButton(onClick = YoutubeSessionHolder::release, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.ui_youtube_mini_close),
                    )
                }
            }
        }
    }
}

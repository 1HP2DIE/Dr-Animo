package com.animo.app.ui.youtube

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.animo.app.R
import com.animo.app.di.ServiceLocator
import com.animo.app.ui.common.EmptyState
import com.animo.app.ui.common.ErrorState
import com.animo.app.ui.common.LoadingState
import com.animo.app.ui.common.SearchField
import com.animo.app.ui.common.SectionHeader
import com.animo.app.ui.shell.AnimoTopBar
import com.animo.app.youtube.YoutubeChannel
import com.animo.app.youtube.YoutubePreferences
import com.animo.app.youtube.YoutubeVideo
import com.animo.app.youtube.YoutubeWatchProgress

/**
 * YouTube hub: search videos, search music (YouTube Music) and manage subscribed channels.
 *
 * Rows open the native player — music rows open it in audio-only mode. Channels are added by
 * pasting a link / `@handle` / `UC…` id (resolved directly) or by typing a name (channel search).
 */
@Composable
fun YouTubeScreen(
    onOpenChannel: (YoutubeChannel) -> Unit,
    onPlay: (video: YoutubeVideo, audioOnly: Boolean) -> Unit,
    onResume: (video: YoutubeVideo, positionMs: Long) -> Unit,
    onOpenDrawer: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val client = remember { ServiceLocator.youtubeClient }
    val prefs = remember(context) { YoutubePreferences(context) }
    val factory = remember(client, prefs) { youtubeViewModelFactory(client, prefs) }
    val viewModel: YoutubeViewModel = viewModel(factory = factory)
    val state by viewModel.state.collectAsStateWithLifecycle()

    YouTubeScreenContent(
        state = state,
        onTabChange = viewModel::onTabChange,
        onQueryChange = viewModel::onQueryChange,
        onSearch = viewModel::search,
        onAddInputChange = viewModel::onAddInputChange,
        onAddChannel = viewModel::addChannel,
        onSubscribe = viewModel::subscribe,
        onUnsubscribe = viewModel::unsubscribe,
        onOpenChannel = onOpenChannel,
        onPlay = onPlay,
        onResume = onResume,
        onRemoveHistory = viewModel::removeHistory,
        onClearHistory = viewModel::clearHistory,
        onRefreshHome = { viewModel.loadHome(force = true) },
        onOpenDrawer = onOpenDrawer,
        modifier = modifier,
    )
}

@Composable
internal fun YouTubeScreenContent(
    state: YoutubeUiState,
    onTabChange: (YoutubeTab) -> Unit,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onAddInputChange: (String) -> Unit,
    onAddChannel: () -> Unit,
    onSubscribe: (YoutubeChannel) -> Unit,
    onUnsubscribe: (YoutubeChannel) -> Unit,
    onOpenChannel: (YoutubeChannel) -> Unit,
    onPlay: (YoutubeVideo, Boolean) -> Unit,
    onResume: (YoutubeVideo, Long) -> Unit = { video, _ -> onPlay(video, false) },
    onRemoveHistory: (String) -> Unit = {},
    onClearHistory: () -> Unit = {},
    onRefreshHome: () -> Unit = {},
    onOpenDrawer: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            AnimoTopBar(
                title = stringResource(R.string.ui_youtube_title),
                onOpenDrawer = onOpenDrawer,
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            ) {
                YoutubeTab.entries.forEachIndexed { index, tab ->
                    SegmentedButton(
                        selected = state.tab == tab,
                        onClick = { onTabChange(tab) },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = index,
                            count = YoutubeTab.entries.size,
                        ),
                        label = { Text(text = youtubeTabLabel(tab)) },
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            if (state.tab == YoutubeTab.HOME) {
                HomeTab(
                    state = state,
                    onResume = onResume,
                    onRemoveHistory = onRemoveHistory,
                    onClearHistory = onClearHistory,
                    onRefreshHome = onRefreshHome,
                    onPlay = onPlay,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (state.tab == YoutubeTab.CHANNELS) {
                ChannelsTab(
                    state = state,
                    onAddInputChange = onAddInputChange,
                    onAddChannel = onAddChannel,
                    onSubscribe = onSubscribe,
                    onUnsubscribe = onUnsubscribe,
                    onOpenChannel = onOpenChannel,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                val musicMode = state.tab == YoutubeTab.MUSIC
                SearchField(
                    value = state.query,
                    onValueChange = onQueryChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    placeholder = stringResource(
                        if (musicMode) R.string.ui_youtube_search_music
                        else R.string.ui_youtube_search_videos,
                    ),
                    onSearch = onSearch,
                )
                Spacer(Modifier.height(6.dp))
                VideoResults(
                    state = state,
                    musicMode = musicMode,
                    onRetry = onSearch,
                    onPlay = { video -> onPlay(video, musicMode) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun youtubeTabLabel(tab: YoutubeTab): String = stringResource(
    when (tab) {
        YoutubeTab.HOME -> R.string.ui_youtube_tab_home
        YoutubeTab.VIDEOS -> R.string.ui_youtube_tab_videos
        YoutubeTab.MUSIC -> R.string.ui_youtube_tab_music
        YoutubeTab.CHANNELS -> R.string.ui_youtube_tab_channels
    },
)

@Composable
private fun HomeTab(
    state: YoutubeUiState,
    onResume: (YoutubeVideo, Long) -> Unit,
    onRemoveHistory: (String) -> Unit,
    onClearHistory: () -> Unit,
    onRefreshHome: () -> Unit,
    onPlay: (YoutubeVideo, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(bottom = 32.dp),
    ) {
        if (state.continueWatching.isNotEmpty()) {
            item(key = "continue-header") {
                SectionHeader(
                    title = stringResource(R.string.ui_youtube_continue_watching),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            item(key = "continue-rail") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(items = state.continueWatching, key = { "continue-${it.video.id}" }) { item ->
                        ContinueWatchingCard(
                            item = item,
                            onClick = { onResume(item.video, item.positionMs) },
                        )
                    }
                }
            }
        }

        if (state.recent.isNotEmpty()) {
            item(key = "recent-header") {
                SectionHeader(
                    title = stringResource(R.string.ui_youtube_recent),
                    actionLabel = stringResource(R.string.ui_youtube_clear_history),
                    onAction = onClearHistory,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            items(
                items = state.recent.take(10),
                key = { "recent-${it.video.id}" },
            ) { item ->
                HistoryRow(
                    item = item,
                    onClick = {
                        onResume(item.video, if (item.resumable) item.positionMs else 0L)
                    },
                    onRemove = { onRemoveHistory(item.video.id) },
                )
            }
        }

        item(key = "feed-header") {
            val title = when (state.feedSource) {
                YoutubeFeedSource.CHANNELS -> stringResource(R.string.ui_youtube_feed_channels)
                YoutubeFeedSource.RELATED -> stringResource(R.string.ui_youtube_feed_related)
                YoutubeFeedSource.TRENDING -> stringResource(R.string.ui_youtube_feed_trending)
                null -> stringResource(R.string.ui_youtube_feed_suggested)
            }
            SectionHeader(
                title = title,
                actionLabel = stringResource(R.string.ui_youtube_refresh),
                onAction = onRefreshHome,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        when {
            state.feedLoading && state.feed.isEmpty() -> item(key = "feed-loading") {
                LoadingState(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                    label = stringResource(R.string.ui_youtube_loading),
                )
            }
            state.feedError != null && state.feed.isEmpty() && state.history.isEmpty() -> item(key = "feed-error") {
                ErrorState(
                    message = state.feedError,
                    onRetry = onRefreshHome,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                )
            }
            state.feedError != null && state.feed.isEmpty() -> item(key = "feed-inline-error") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.ui_youtube_feed_failed),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onRefreshHome) {
                        Text(stringResource(R.string.ui_youtube_player_retry))
                    }
                }
            }
            state.feed.isEmpty() && !state.feedLoading && state.feedLoaded -> item(key = "feed-empty") {
                EmptyState(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    title = stringResource(R.string.ui_youtube_empty_title),
                    body = stringResource(R.string.ui_youtube_empty_videos_body),
                    icon = Icons.Rounded.PlayCircle,
                )
            }
            else -> {
                if (state.feedLoading) {
                    item(key = "feed-refreshing") {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                        )
                    }
                }
                items(items = state.feed, key = { "feed-${it.id}" }) { video ->
                    YoutubeVideoRow(
                        video = video,
                        onClick = { onPlay(video, false) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ContinueWatchingCard(
    item: YoutubeWatchProgress,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .width(238.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            if (!item.video.thumbnailUrl.isNullOrBlank()) {
                AsyncImage(
                    model = item.video.thumbnailUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            }
            item.video.durationText?.let { duration ->
                Text(
                    text = duration,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xCC000000))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
            LinearProgressIndicator(
                progress = { item.fraction },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(3.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = Color.White.copy(alpha = 0.3f),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = item.video.title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (!item.video.channelName.isNullOrBlank()) {
            Text(
                text = item.video.channelName.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun HistoryRow(
    item: YoutubeWatchProgress,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(120.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            if (!item.video.thumbnailUrl.isNullOrBlank()) {
                AsyncImage(
                    model = item.video.thumbnailUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            }
            LinearProgressIndicator(
                progress = { item.fraction },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(3.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = Color.White.copy(alpha = 0.3f),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = item.video.title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val percent = (item.fraction * 100f).toInt()
            val meta = buildList {
                item.video.channelName?.takeIf { it.isNotBlank() }?.let { add(it) }
                if (item.durationMs > 0L) {
                    add(if (item.finished) "Watched" else "${percent}%")
                }
            }.joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        IconButton(onClick = onRemove) {
            Icon(
                imageVector = Icons.Rounded.RemoveCircleOutline,
                contentDescription = stringResource(R.string.ui_youtube_remove),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun VideoResults(
    state: YoutubeUiState,
    musicMode: Boolean,
    onRetry: () -> Unit,
    onPlay: (YoutubeVideo) -> Unit,
    modifier: Modifier = Modifier,
) {
    when {
        state.searching && state.results.isEmpty() -> LoadingState(
            modifier = modifier,
            label = stringResource(R.string.ui_youtube_loading),
        )
        state.error != null -> ErrorState(
            message = state.error,
            onRetry = onRetry,
            modifier = modifier,
        )
        state.results.isNotEmpty() -> LazyColumn(
            modifier = modifier,
            contentPadding = PaddingValues(top = 4.dp, bottom = 32.dp),
        ) {
            items(items = state.results, key = { it.id }) { video ->
                YoutubeVideoRow(
                    video = video,
                    square = musicMode,
                    onClick = { onPlay(video) },
                )
            }
        }
        state.searched -> EmptyState(
            modifier = modifier,
            title = stringResource(R.string.ui_youtube_no_results_title),
            body = stringResource(R.string.ui_youtube_no_results_body),
        )
        else -> EmptyState(
            modifier = modifier,
            title = stringResource(
                if (musicMode) R.string.ui_youtube_tab_music else R.string.ui_youtube_empty_title,
            ),
            body = stringResource(
                if (musicMode) R.string.ui_youtube_empty_music_body
                else R.string.ui_youtube_empty_videos_body,
            ),
            icon = Icons.Rounded.PlayCircle,
        )
    }
}

@Composable
private fun ChannelsTab(
    state: YoutubeUiState,
    onAddInputChange: (String) -> Unit,
    onAddChannel: () -> Unit,
    onSubscribe: (YoutubeChannel) -> Unit,
    onUnsubscribe: (YoutubeChannel) -> Unit,
    onOpenChannel: (YoutubeChannel) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item(key = "add-row") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SearchField(
                    value = state.addInput,
                    onValueChange = onAddInputChange,
                    modifier = Modifier.weight(1f),
                    placeholder = stringResource(R.string.ui_youtube_add_channel_hint),
                    onSearch = onAddChannel,
                )
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = onAddChannel,
                    enabled = state.addInput.isNotBlank() && !state.adding,
                ) {
                    if (state.adding) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = LocalContentColor.current,
                        )
                    } else {
                        Text(stringResource(R.string.ui_youtube_add))
                    }
                }
            }
        }

        state.addMessage?.let { message ->
            item(key = "add-message") {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                )
            }
        }
        state.addError?.let { message ->
            item(key = "add-error") {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                )
            }
        }

        if (state.channelHits.isNotEmpty()) {
            item(key = "hits-header") {
                SectionHeader(
                    title = stringResource(R.string.ui_youtube_found_channels),
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            items(items = state.channelHits, key = { "hit-${it.id}" }) { channel ->
                val added = state.channels.any { it.id == channel.id }
                YoutubeChannelRow(
                    channel = channel,
                    onClick = { if (added) onOpenChannel(channel) else onSubscribe(channel) },
                    trailing = {
                        if (added) {
                            OutlinedButton(onClick = { onUnsubscribe(channel) }) {
                                Text(stringResource(R.string.ui_youtube_added))
                            }
                        } else {
                            Button(onClick = { onSubscribe(channel) }) {
                                Text(stringResource(R.string.ui_youtube_add))
                            }
                        }
                    },
                )
            }
        }

        item(key = "channels-header") {
            SectionHeader(
                title = stringResource(R.string.ui_youtube_your_channels),
                modifier = Modifier.padding(top = 10.dp),
            )
        }

        if (state.channels.isEmpty()) {
            item(key = "channels-empty") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp, horizontal = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.size(40.dp),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = stringResource(R.string.ui_youtube_no_channels_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.ui_youtube_no_channels_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            items(items = state.channels, key = { "channel-${it.id}" }) { channel ->
                YoutubeChannelRow(
                    channel = channel,
                    onClick = { onOpenChannel(channel) },
                    trailing = {
                        IconButton(onClick = { onUnsubscribe(channel) }) {
                            Icon(
                                imageVector = Icons.Rounded.RemoveCircleOutline,
                                contentDescription = stringResource(R.string.ui_youtube_remove),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                )
            }
        }
    }
}

// ---------------------------------------------------------------- shared rows

/** One video row: 16:9 thumbnail (1:1 for music), title, channel / views / age. */
@Composable
internal fun YoutubeVideoRow(
    video: YoutubeVideo,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    square: Boolean = false,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(if (square) 92.dp else 138.dp)
                .then(if (square) Modifier.aspectRatio(1f) else Modifier.aspectRatio(16f / 9f))
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            if (!video.thumbnailUrl.isNullOrBlank()) {
                AsyncImage(
                    model = video.thumbnailUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            }
            video.durationText?.let { duration ->
                Text(
                    text = duration,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xCC000000))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = video.title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = listOfNotNull(video.channelName, video.viewsText, video.publishedText)
                .filter { it.isNotBlank() }
            if (meta.isNotEmpty()) {
                Text(
                    text = meta.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

/** One channel row: avatar, title, handle / subscribers, optional trailing action. */
@Composable
internal fun YoutubeChannelRow(
    channel: YoutubeChannel,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        YoutubeAvatar(
            url = channel.thumbnailUrl,
            title = channel.title,
            size = 46.dp,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = channel.title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = listOfNotNull(channel.handle, channel.subscribersText)
                .filter { it.isNotBlank() }
            if (meta.isNotEmpty()) {
                Text(
                    text = meta.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!channel.description.isNullOrBlank()) {
                Text(
                    text = channel.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 1.dp),
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        trailing()
    }
}

@Composable
internal fun YoutubeAvatar(
    url: String?,
    title: String,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        if (!url.isNullOrBlank()) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        } else {
            Text(
                text = title.trim().take(1).uppercase().ifBlank { "?" },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

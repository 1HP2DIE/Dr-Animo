package com.animo.app.ui.youtube

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.animo.app.R
import com.animo.app.di.ServiceLocator
import com.animo.app.ui.common.EmptyState
import com.animo.app.ui.common.ErrorState
import com.animo.app.ui.common.LoadingState
import com.animo.app.youtube.YoutubeChannelTab
import com.animo.app.youtube.YoutubePlaylist
import com.animo.app.youtube.YoutubePreferences
import com.animo.app.youtube.YoutubeVideo

/**
 * One subscribed (or just discovered) channel: header with avatar, handle, subscribers and a
 * Subscribe toggle, then Home / Videos / Live / Playlists tabs that load page by page, with a
 * playlist opening into its own paged list.
 */
@Composable
fun YoutubeChannelScreen(
    channelId: String,
    onBack: () -> Unit,
    onPlay: (YoutubeVideo) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val client = remember { ServiceLocator.youtubeClient }
    val prefs = remember(context) { YoutubePreferences(context) }
    val factory = remember(client, prefs, channelId) {
        youtubeChannelViewModelFactory(client, prefs, channelId)
    }
    val viewModel: YoutubeChannelViewModel = viewModel(
        key = "yt-channel-$channelId",
        factory = factory,
    )
    val state by viewModel.state.collectAsStateWithLifecycle()
    YoutubeChannelScreenContent(
        state = state,
        onBack = onBack,
        onRetry = viewModel::retry,
        onToggleSubscribed = viewModel::toggleSubscribed,
        onTabSelect = viewModel::onTabSelect,
        onLoadMore = viewModel::loadMore,
        onOpenPlaylist = viewModel::openPlaylist,
        onClosePlaylist = viewModel::closePlaylist,
        onLoadMorePlaylist = viewModel::loadMorePlaylist,
        onPlay = onPlay,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun YoutubeChannelScreenContent(
    state: YoutubeChannelUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onToggleSubscribed: () -> Unit,
    onTabSelect: (YoutubeChannelTab) -> Unit,
    onLoadMore: () -> Unit,
    onOpenPlaylist: (YoutubePlaylist) -> Unit,
    onClosePlaylist: () -> Unit,
    onLoadMorePlaylist: () -> Unit,
    onPlay: (YoutubeVideo) -> Unit,
    modifier: Modifier = Modifier,
) {
    val openPlaylist = state.playlist
    BackHandler(enabled = openPlaylist != null) { onClosePlaylist() }
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = openPlaylist?.playlist?.title
                            ?: state.channel?.title
                            ?: stringResource(R.string.ui_youtube_title),
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = { if (openPlaylist != null) onClosePlaylist() else onBack() },
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.ui_action_back),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { innerPadding ->
        val contentModifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
        when {
            state.loading && state.channel == null -> LoadingState(
                modifier = contentModifier,
                label = stringResource(R.string.ui_youtube_loading),
            )
            state.error != null && state.channel == null -> ErrorState(
                message = state.error.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.ui_youtube_channel_load_failed),
                onRetry = onRetry,
                secondaryLabel = stringResource(R.string.ui_action_back),
                onSecondary = onBack,
                modifier = contentModifier,
            )
            else -> LazyColumn(
                modifier = contentModifier,
                contentPadding = PaddingValues(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                item(key = "header") {
                    ChannelHeader(
                        state = state,
                        onToggleSubscribed = onToggleSubscribed,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
                if (openPlaylist != null) {
                    item(key = "playlist-header") {
                        PlaylistHeader(
                            playlist = openPlaylist,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                    playlistItems(
                        playlist = openPlaylist,
                        onRetry = onRetry,
                        onLoadMorePlaylist = onLoadMorePlaylist,
                        onPlay = onPlay,
                    )
                } else {
                    item(key = "tabs") {
                        ChannelTabs(selected = state.tab, onTabSelect = onTabSelect)
                    }
                    tabItems(
                        state = state,
                        onRetry = onRetry,
                        onLoadMore = onLoadMore,
                        onOpenPlaylist = onOpenPlaylist,
                        onPlay = onPlay,
                    )
                }
            }
        }
    }
}

private fun LazyListScope.tabItems(
    state: YoutubeChannelUiState,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenPlaylist: (YoutubePlaylist) -> Unit,
    onPlay: (YoutubeVideo) -> Unit,
) {
    val tab = state.tab
    val tabState = state.activeTab
    val error = tabState.error
    if (tabState.loading && tabState.videos.isEmpty() && tabState.playlists.isEmpty()) {
        item(key = "tab-loading") { ChannelSpinner() }
        return
    }
    if (!error.isNullOrBlank()) {
        item(key = "tab-error") {
            ChannelErrorRow(
                message = error.ifBlank { stringResource(R.string.ui_youtube_channel_tab_failed) },
                onRetry = onRetry,
            )
        }
    }
    if (tab == YoutubeChannelTab.PLAYLISTS) {
        if (tabState.loaded && tabState.playlists.isEmpty() && error.isNullOrBlank()) {
            item(key = "tab-playlists-empty") {
                EmptyState(
                    title = stringResource(R.string.ui_youtube_channel_playlists_empty_title),
                    body = stringResource(R.string.ui_youtube_channel_playlists_empty_body),
                    icon = Icons.Rounded.PlaylistPlay,
                )
            }
        }
        items(items = tabState.playlists, key = { "channel-playlist-${it.id}" }) { playlist ->
            ChannelPlaylistRow(playlist = playlist, onClick = { onOpenPlaylist(playlist) })
        }
    } else {
        if (tabState.loaded && tabState.videos.isEmpty() && error.isNullOrBlank()) {
            item(key = "tab-empty") {
                EmptyState(
                    title = stringResource(R.string.ui_youtube_channel_empty_title),
                    body = stringResource(R.string.ui_youtube_channel_empty_body),
                    icon = Icons.Rounded.PlayCircle,
                )
            }
        }
        items(items = tabState.videos, key = { "channel-video-${it.id}" }) { video ->
            YoutubeVideoRow(video = video, onClick = { onPlay(video) })
        }
    }
    tabState.nextToken?.let { token ->
        item(key = "tab-more-$token") {
            ChannelLoadMore(token = token, onLoadMore = onLoadMore)
        }
    }
}

private fun LazyListScope.playlistItems(
    playlist: YoutubeChannelPlaylistState,
    onRetry: () -> Unit,
    onLoadMorePlaylist: () -> Unit,
    onPlay: (YoutubeVideo) -> Unit,
) {
    val error = playlist.error
    if (playlist.loading && playlist.videos.isEmpty()) {
        item(key = "playlist-loading") { ChannelSpinner() }
    } else if (!error.isNullOrBlank() && playlist.videos.isEmpty()) {
        item(key = "playlist-error") {
            ChannelErrorRow(
                message = error.ifBlank { stringResource(R.string.ui_youtube_channel_playlist_load_failed) },
                onRetry = onRetry,
            )
        }
    } else if (playlist.loaded && playlist.videos.isEmpty()) {
        item(key = "playlist-empty") {
            EmptyState(
                title = stringResource(R.string.ui_youtube_channel_playlist_empty_title),
                body = stringResource(R.string.ui_youtube_channel_playlist_empty_body),
                icon = Icons.Rounded.PlaylistPlay,
            )
        }
    }
    items(items = playlist.videos, key = { "playlist-video-${it.id}" }) { video ->
        YoutubeVideoRow(video = video, onClick = { onPlay(video) })
    }
    playlist.nextToken?.let { token ->
        item(key = "playlist-more-$token") {
            ChannelLoadMore(token = token, onLoadMore = onLoadMorePlaylist)
        }
    }
}

@Composable
private fun ChannelTabs(
    selected: YoutubeChannelTab,
    onTabSelect: (YoutubeChannelTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    TabRow(
        selectedTabIndex = YoutubeChannelTab.entries.indexOf(selected),
        modifier = modifier.fillMaxWidth(),
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.primary,
    ) {
        YoutubeChannelTab.entries.forEach { tab ->
            Tab(
                selected = tab == selected,
                onClick = { onTabSelect(tab) },
                text = {
                    Text(
                        text = stringResource(channelTabLabel(tab)),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
    }
}

private fun channelTabLabel(tab: YoutubeChannelTab): Int = when (tab) {
    YoutubeChannelTab.HOME -> R.string.ui_youtube_channel_tab_home
    YoutubeChannelTab.VIDEOS -> R.string.ui_youtube_channel_tab_videos
    YoutubeChannelTab.LIVE -> R.string.ui_youtube_channel_tab_live
    YoutubeChannelTab.PLAYLISTS -> R.string.ui_youtube_channel_tab_playlists
}

@Composable
private fun ChannelSpinner(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(24.dp),
            strokeWidth = 2.dp,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun ChannelLoadMore(
    token: String,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Composed only when scrolled into view; a new token re-keys the effect, so the next page
    // loads while the viewer stays at the bottom.
    LaunchedEffect(token) { onLoadMore() }
    ChannelSpinner(modifier = modifier)
}

@Composable
private fun ChannelErrorRow(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRetry) {
            Text(stringResource(R.string.action_retry))
        }
    }
}

@Composable
private fun PlaylistHeader(
    playlist: YoutubeChannelPlaylistState,
    modifier: Modifier = Modifier,
) {
    val info = playlist.playlist
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        Text(
            text = info?.title.orEmpty(),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val meta = listOfNotNull(info?.channelName, info?.videoCountText)
            .filter { it.isNotBlank() }
        if (meta.isNotEmpty()) {
            Text(
                text = meta.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** One playlist card in the channel's Playlists tab: thumbnail, title, count and channel. */
@Composable
private fun ChannelPlaylistRow(
    playlist: YoutubePlaylist,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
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
                .width(138.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            YoutubeThumbnail(
                url = playlist.thumbnailUrl,
                modifier = Modifier.matchParentSize(),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .size(26.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xCC000000)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlaylistPlay,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = playlist.title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = listOfNotNull(playlist.videoCountText, playlist.channelName)
                .filter { it.isNotBlank() }
            if (meta.isNotEmpty()) {
                Text(
                    text = meta.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun ChannelHeader(
    state: YoutubeChannelUiState,
    onToggleSubscribed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val channel = state.channel
    Column(modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            YoutubeAvatar(
                url = channel?.thumbnailUrl,
                title = channel?.title ?: state.channelId,
                size = 56.dp,
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = channel?.title ?: state.channelId,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = listOfNotNull(channel?.handle, channel?.subscribersText, channel?.videoCountText)
                    .filter { it.isNotBlank() }
                if (meta.isNotEmpty()) {
                    Text(
                        text = meta.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            if (state.subscribed) {
                OutlinedButton(onClick = onToggleSubscribed) {
                    Text(stringResource(R.string.ui_youtube_unsubscribe))
                }
            } else {
                Button(onClick = onToggleSubscribed) {
                    Text(stringResource(R.string.ui_youtube_subscribe))
                }
            }
        }
        if (!channel?.description.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = channel?.description.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(12.dp))
    }
}

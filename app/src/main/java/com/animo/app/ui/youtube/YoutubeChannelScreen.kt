package com.animo.app.ui.youtube

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.animo.app.R
import com.animo.app.di.ServiceLocator
import com.animo.app.ui.common.ErrorState
import com.animo.app.ui.common.LoadingState
import com.animo.app.ui.common.SectionHeader
import com.animo.app.youtube.YoutubePreferences
import com.animo.app.youtube.YoutubeVideo

/**
 * One subscribed (or just discovered) channel: header with avatar, handle, subscribers and a
 * Subscribe toggle, then its uploads with automatic next-page loading at the bottom.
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
        onRetry = viewModel::load,
        onToggleSubscribed = viewModel::toggleSubscribed,
        onLoadMore = viewModel::loadMore,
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
    onLoadMore: () -> Unit,
    onPlay: (YoutubeVideo) -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = state.channel?.title
                            ?: stringResource(R.string.ui_youtube_title),
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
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
        when {
            state.loading && state.videos.isEmpty() && state.channel == null -> LoadingState(
                modifier = Modifier.padding(innerPadding),
                label = stringResource(R.string.ui_youtube_loading),
            )
            state.error != null && state.channel == null -> ErrorState(
                message = state.error,
                onRetry = onRetry,
                secondaryLabel = stringResource(R.string.ui_action_back),
                onSecondary = onBack,
                modifier = Modifier.padding(innerPadding),
            )
            else -> LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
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
                item(key = "uploads-header") {
                    SectionHeader(
                        title = stringResource(R.string.ui_youtube_channel_videos),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
                state.error?.let { message ->
                    item(key = "error") {
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                        )
                    }
                }
                items(items = state.videos, key = { it.id }) { video ->
                    YoutubeVideoRow(video = video, onClick = { onPlay(video) })
                }
                if (state.nextToken != null) {
                    item(key = "load-more") {
                        // Composed only when scrolled into view; a new token re-keys the effect,
                        // so the next page loads while the viewer stays at the bottom.
                        LaunchedEffect(state.nextToken) { onLoadMore() }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 20.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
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
                size = 64.dp,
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

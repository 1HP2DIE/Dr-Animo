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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material.icons.rounded.WatchLater
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animo.app.R
import com.animo.app.ui.common.EmptyState
import com.animo.app.ui.common.ErrorState
import com.animo.app.ui.common.LoadingState
import com.animo.app.ui.common.SectionHeader
import com.animo.app.youtube.YoutubeChannel
import com.animo.app.youtube.YoutubeLoveFilter
import com.animo.app.youtube.YoutubeLoveList
import com.animo.app.youtube.YoutubeLovedItem
import com.animo.app.youtube.YoutubeVideo
import com.animo.app.youtube.YoutubeWatchProgress

/** How many music items lead a mood as large covers before the compact rows start. */
private const val MUSIC_COVERS = 8

// ---------------------------------------------------------------- videos

/** The Home tab: Continue watching over the mixed feed. */
@Composable
internal fun YoutubeFeedHome(
    state: YoutubeUiState,
    onPlay: (YoutubeVideo) -> Unit,
    onResume: (YoutubeVideo, Long) -> Unit,
    onMore: (YoutubeVideo) -> Unit,
    onOpenHistory: () -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val avatars = remember(state.channels) { state.channels.associate { it.id to it.thumbnailUrl } }
    Column(modifier = modifier) {
        val continueWatching = state.continueWatching
        ShelfList(
            key = YoutubeCategory.ALL.name,
            shelf = state.homeShelf,
            onRefresh = onRefresh,
            header = {
                if (continueWatching.isNotEmpty()) {
                    item(key = "continue-header") {
                        SectionHeader(
                            title = stringResource(R.string.ui_youtube_continue_watching),
                            actionLabel = stringResource(R.string.ui_youtube_see_all),
                            onAction = onOpenHistory,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                    item(key = "continue-rail") {
                        ContinueWatchingRail(
                            items = continueWatching,
                            onResume = onResume,
                            onMore = { item -> onMore(item.video) },
                        )
                    }
                }
            },
        ) { videos -> feedCards(videos, avatars, onPlay, onMore) }
    }
}

/** The Videos tab: category chips over full-width 16:9 cards. */
@Composable
internal fun YoutubeVideoHome(
    state: YoutubeUiState,
    onCategoryChange: (YoutubeCategory) -> Unit,
    onPlay: (YoutubeVideo) -> Unit,
    onMore: (YoutubeVideo) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val avatars = remember(state.channels) { state.channels.associate { it.id to it.thumbnailUrl } }
    Column(modifier = modifier) {
        ChipRow(
            // "All" is the Home tab's feed.
            options = YoutubeCategory.entries - YoutubeCategory.ALL,
            selected = state.category,
            label = { categoryLabel(it) },
            onSelect = onCategoryChange,
        )
        ShelfList(
            key = state.category.name,
            shelf = state.videoShelf,
            onRefresh = onRefresh,
        ) { videos -> feedCards(videos, avatars, onPlay, onMore) }
    }
}

// ---------------------------------------------------------------- subs

/** The Subs tab: the subscribed channels in a row, then their latest uploads. */
@Composable
internal fun YoutubeSubsHome(
    state: YoutubeUiState,
    onOpenChannel: (YoutubeChannel) -> Unit,
    onManageChannels: () -> Unit,
    onPlay: (YoutubeVideo) -> Unit,
    onMore: (YoutubeVideo) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state.channels.isEmpty()) {
        EmptyState(
            title = stringResource(R.string.ui_youtube_no_channels_title),
            body = stringResource(R.string.ui_youtube_subs_empty_body),
            icon = Icons.Rounded.Subscriptions,
            actionLabel = stringResource(R.string.ui_youtube_subs_add),
            onAction = onManageChannels,
            modifier = modifier,
        )
        return
    }
    val avatars = remember(state.channels) { state.channels.associate { it.id to it.thumbnailUrl } }
    Column(modifier = modifier) {
        ShelfList(
            key = YoutubeTab.SUBS.name,
            shelf = state.subsShelf,
            onRefresh = onRefresh,
            header = {
                item(key = "channels-rail") {
                    ChannelRail(channels = state.channels, onOpenChannel = onOpenChannel)
                }
                item(key = "channels-manage") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = onManageChannels) {
                            Text(stringResource(R.string.ui_youtube_subs_manage))
                        }
                    }
                }
            },
        ) { videos -> feedCards(videos, avatars, onPlay, onMore) }
    }
}

@Composable
private fun ChannelRail(channels: List<YoutubeChannel>, onOpenChannel: (YoutubeChannel) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items(items = channels, key = { it.id }) { channel ->
            Column(
                modifier = Modifier
                    .width(76.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onOpenChannel(channel) }
                    .padding(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                YoutubeAvatar(url = channel.thumbnailUrl, title = channel.title, size = 56.dp)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = channel.title,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// ---------------------------------------------------------------- love

/** The Love tab: what the viewer loved, newest first. */
@Composable
internal fun YoutubeLoveHome(
    items: List<YoutubeLovedItem>,
    onPlay: (YoutubeLovedItem) -> Unit,
    onMore: (YoutubeLovedItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    var filter by rememberSaveable { mutableStateOf(YoutubeLoveFilter.ALL) }
    if (items.isEmpty()) {
        EmptyState(
            title = stringResource(R.string.ui_youtube_love_empty_title),
            body = stringResource(R.string.ui_youtube_love_empty_body),
            icon = Icons.Rounded.FavoriteBorder,
            modifier = modifier,
        )
        return
    }
    val visible = remember(items, filter) { YoutubeLoveList.filter(items, filter) }
    Column(modifier = modifier) {
        ChipRow(
            options = YoutubeLoveFilter.entries,
            selected = filter,
            label = { loveFilterLabel(it) },
            onSelect = { filter = it },
        )
        if (visible.isEmpty()) {
            val (title, body) = when (filter) {
                YoutubeLoveFilter.MUSIC ->
                    R.string.ui_youtube_love_music_empty_title to R.string.ui_youtube_love_music_empty_body
                else ->
                    R.string.ui_youtube_love_videos_empty_title to R.string.ui_youtube_love_videos_empty_body
            }
            EmptyState(
                title = stringResource(title),
                body = stringResource(body),
                icon = Icons.Rounded.FavoriteBorder,
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 32.dp),
            ) {
                items(items = visible, key = { it.video.id }) { item ->
                    YoutubeVideoRow(
                        video = item.video,
                        square = item.music,
                        onClick = { onPlay(item) },
                        onMore = { onMore(item) },
                    )
                }
            }
        }
    }
}

@Composable
private fun loveFilterLabel(filter: YoutubeLoveFilter): String = stringResource(
    when (filter) {
        YoutubeLoveFilter.ALL -> R.string.ui_youtube_category_all
        YoutubeLoveFilter.VIDEOS -> R.string.ui_youtube_tab_videos
        YoutubeLoveFilter.MUSIC -> R.string.ui_youtube_tab_music
    },
)

// ---------------------------------------------------------------- music

/** The Music home: mood chips, a row of large covers, then compact rows. */
@Composable
internal fun YoutubeMusicHome(
    state: YoutubeUiState,
    onMoodChange: (YoutubeMood) -> Unit,
    onPlay: (YoutubeVideo) -> Unit,
    onMore: (YoutubeVideo) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        ChipRow(
            options = YoutubeMood.entries,
            selected = state.mood,
            label = { moodLabel(it) },
            onSelect = onMoodChange,
        )
        ShelfList(
            key = state.mood.name,
            shelf = state.musicShelf,
            onRefresh = onRefresh,
        ) { songs ->
            // A short list stays all rows; covers never swallow the whole mood.
            val covers = if (songs.size > MUSIC_COVERS) songs.take(MUSIC_COVERS) else emptyList()
            if (covers.isNotEmpty()) {
                item(key = "covers") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(items = covers, key = { it.id }) { song ->
                            MusicCover(
                                video = song,
                                onClick = { onPlay(song) },
                                onMore = { onMore(song) },
                            )
                        }
                    }
                }
            }
            items(items = songs.drop(covers.size), key = { "song-${it.id}" }) { song ->
                MusicRow(video = song, onClick = { onPlay(song) }, onMore = { onMore(song) })
            }
        }
    }
}

// ---------------------------------------------------------------- shared

private fun LazyListScope.feedCards(
    videos: List<YoutubeVideo>,
    avatars: Map<String, String?>,
    onPlay: (YoutubeVideo) -> Unit,
    onMore: (YoutubeVideo) -> Unit,
) {
    items(items = videos, key = { "feed-${it.id}" }) { video ->
        YoutubeFeedCard(
            video = video,
            avatarUrl = avatars[video.channelId],
            onClick = { onPlay(video) },
            onMore = { onMore(video) },
        )
    }
}

@Composable
private fun <T> ChipRow(
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(items = options, key = { it.toString() }) { option ->
            FilterChip(
                selected = option == selected,
                onClick = { onSelect(option) },
                label = { Text(label(option)) },
            )
        }
    }
}

/**
 * One chip's list with pull-to-refresh and its loading, error and empty states. Every [key] keeps
 * its own scroll position.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShelfList(
    key: String,
    shelf: YoutubeShelf,
    onRefresh: () -> Unit,
    header: LazyListScope.() -> Unit = {},
    content: LazyListScope.(List<YoutubeVideo>) -> Unit,
) {
    val listStates = rememberSaveableStateHolder()
    PullToRefreshBox(
        isRefreshing = shelf.loading && shelf.items.isNotEmpty(),
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
        key(key) {
            listStates.SaveableStateProvider(key) {
                LazyColumn(
                    state = rememberLazyListState(),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 32.dp),
                ) {
                    header()
                    val error = shelf.error
                    when {
                        shelf.items.isNotEmpty() -> {
                            if (error != null) {
                                item(key = "refresh-failed") { RefreshFailedRow(onRetry = onRefresh) }
                            }
                            content(shelf.items)
                        }
                        error != null -> item(key = "error") {
                            ErrorState(
                                message = error.ifBlank {
                                    stringResource(R.string.ui_youtube_hub_load_failed)
                                },
                                onRetry = onRefresh,
                                modifier = Modifier.fillParentMaxSize(),
                            )
                        }
                        shelf.loaded -> item(key = "empty") {
                            EmptyState(
                                title = stringResource(R.string.ui_youtube_hub_empty_title),
                                body = stringResource(R.string.ui_youtube_hub_empty_body),
                                icon = Icons.Rounded.PlayCircle,
                                modifier = Modifier.fillParentMaxSize(),
                            )
                        }
                        else -> item(key = "loading") {
                            LoadingState(
                                label = stringResource(R.string.ui_youtube_loading),
                                modifier = Modifier.fillParentMaxSize(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RefreshFailedRow(onRetry: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.ui_youtube_feed_failed),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRetry) {
            Text(stringResource(R.string.ui_youtube_player_retry))
        }
    }
}

@Composable
private fun ContinueWatchingRail(
    items: List<YoutubeWatchProgress>,
    onResume: (YoutubeVideo, Long) -> Unit,
    onMore: (YoutubeWatchProgress) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(items = items, key = { it.video.id }) { item ->
            ContinueWatchingCard(
                item = item,
                onClick = { onResume(item.video, item.positionMs) },
                onMore = { onMore(item) },
            )
        }
    }
}

@Composable
private fun ContinueWatchingCard(
    item: YoutubeWatchProgress,
    onClick: () -> Unit,
    onMore: () -> Unit,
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
            YoutubeThumbnail(
                url = item.video.thumbnailUrl,
                modifier = Modifier.matchParentSize(),
            )
            VideoDurationPill(
                text = item.video.durationText,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp),
            )
            LinearProgressIndicator(
                progress = { item.fraction },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(3.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = Color.White.copy(alpha = 0.3f),
            )
            ThumbnailMoreButton(
                onClick = onMore,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp),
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

/** One feed card: edge-to-edge 16:9 thumbnail, then avatar, title, "channel · views · age" and ⋮. */
@Composable
private fun YoutubeFeedCard(
    video: YoutubeVideo,
    avatarUrl: String?,
    onClick: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(bottom = 12.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(colors.surfaceContainerHigh),
        ) {
            YoutubeThumbnail(
                url = video.thumbnailUrl,
                modifier = Modifier.matchParentSize(),
            )
            if (YoutubeHistoryRules.isNew(video.publishedText)) {
                NewBadge(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp),
                )
            }
            VideoDurationPill(
                text = video.durationText,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp),
            )
        }
        Row(modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 10.dp)) {
            YoutubeAvatar(url = avatarUrl, title = video.channelName ?: video.title, size = 36.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = video.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = listOfNotNull(video.channelName, video.viewsText, video.publishedText)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                if (meta.isNotBlank()) {
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
            MoreButton(onClick = onMore)
        }
    }
}

@Composable
private fun MusicCover(video: YoutubeVideo, onClick: () -> Unit, onMore: () -> Unit) {
    Column(
        modifier = Modifier
            .width(140.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
    ) {
        Box {
            SquareArt(url = video.thumbnailUrl, modifier = Modifier.size(140.dp))
            ThumbnailMoreButton(
                onClick = onMore,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = video.title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        video.channelName?.takeIf { it.isNotBlank() }?.let { artist ->
            Text(
                text = artist,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MusicRow(video: YoutubeVideo, onClick: () -> Unit, onMore: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SquareArt(url = video.thumbnailUrl, modifier = Modifier.size(52.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = video.title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = listOfNotNull(video.channelName, video.durationText)
                .filter { it.isNotBlank() }
                .joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        MoreButton(onClick = onMore)
    }
}

@Composable
private fun SquareArt(url: String?, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        YoutubeThumbnail(
            url = url,
            modifier = Modifier.matchParentSize(),
        )
    }
}

@Composable
private fun MoreButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            imageVector = Icons.Rounded.MoreVert,
            contentDescription = stringResource(R.string.ui_youtube_more_actions),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** ⋮ laid over a thumbnail corner: a small dark disc so it stays visible on any artwork. */
@Composable
private fun ThumbnailMoreButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(Color(0x99000000)),
        contentAlignment = Alignment.Center,
    ) {
        IconButton(onClick = onClick, modifier = Modifier.size(32.dp)) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = stringResource(R.string.ui_youtube_more_actions),
                tint = Color.White,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

// ---------------------------------------------------------------- watch later

/** The full-screen Watch later page: back + title, then 16:9 rows with a ⋮ menu each. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun YoutubeWatchLaterScreen(
    videos: List<YoutubeVideo>,
    onBack: () -> Unit,
    onPlay: (YoutubeVideo) -> Unit,
    onMore: (YoutubeVideo) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = colors.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.ui_youtube_watch_later),
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.ui_action_back),
                            tint = colors.onSurfaceVariant,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = colors.background,
                    titleContentColor = colors.onSurface,
                    navigationIconContentColor = colors.onSurfaceVariant,
                ),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (videos.isEmpty()) {
                EmptyState(
                    title = stringResource(R.string.ui_youtube_watch_later_empty_title),
                    body = stringResource(R.string.ui_youtube_watch_later_empty_body),
                    icon = Icons.Rounded.WatchLater,
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 32.dp),
                ) {
                    items(items = videos, key = { it.id }) { video ->
                        YoutubeVideoRow(
                            video = video,
                            onClick = { onPlay(video) },
                            onMore = { onMore(video) },
                        )
                    }
                }
            }
        }
    }
}

/** Duration tag in the thumbnail's bottom corner. */
@Composable
internal fun VideoDurationPill(text: String?, modifier: Modifier = Modifier) {
    if (text.isNullOrBlank()) return
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = Color.White,
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(Color(0xCC000000))
            .padding(horizontal = 4.dp, vertical = 1.dp),
    )
}

/** The small "New" tag YouTube puts on a fresh upload's thumbnail. */
@Composable
private fun NewBadge(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.ui_youtube_new_badge),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = Color.Black,
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(Color.White)
            .padding(horizontal = 5.dp, vertical = 1.dp),
    )
}

@Composable
private fun categoryLabel(category: YoutubeCategory): String = stringResource(
    when (category) {
        YoutubeCategory.ALL -> R.string.ui_youtube_category_all
        YoutubeCategory.GAMING -> R.string.ui_youtube_category_gaming
        YoutubeCategory.NEWS -> R.string.ui_youtube_category_news
        YoutubeCategory.MOVIES -> R.string.ui_youtube_category_movies
        YoutubeCategory.CRICKET -> R.string.ui_youtube_category_cricket
        YoutubeCategory.COMEDY -> R.string.ui_youtube_category_comedy
        YoutubeCategory.TECHNOLOGY -> R.string.ui_youtube_category_technology
    },
)

@Composable
private fun moodLabel(mood: YoutubeMood): String = stringResource(
    when (mood) {
        YoutubeMood.QUICK_PICKS -> R.string.ui_youtube_mood_quick_picks
        YoutubeMood.RELAX -> R.string.ui_youtube_mood_relax
        YoutubeMood.WORKOUT -> R.string.ui_youtube_mood_workout
        YoutubeMood.ROMANCE -> R.string.ui_youtube_mood_romance
        YoutubeMood.PARTY -> R.string.ui_youtube_mood_party
        YoutubeMood.FOCUS -> R.string.ui_youtube_mood_focus
        YoutubeMood.BOLLYWOOD -> R.string.ui_youtube_mood_bollywood
        YoutubeMood.BANGLA -> R.string.ui_youtube_mood_bangla
    },
)

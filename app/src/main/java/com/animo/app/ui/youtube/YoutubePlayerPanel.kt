package com.animo.app.ui.youtube

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animo.app.R
import com.animo.app.youtube.YoutubeVideo

/** Everything under the portrait video, laid out like the YouTube app's watch page. */
@Composable
internal fun YoutubePlayerPanel(
    state: YoutubePlayerUiState,
    sleepMinutes: Int?,
    backgroundPlay: Boolean,
    onToggleAudioOnly: () -> Unit,
    onToggleBackgroundPlay: () -> Unit,
    onToggleSubscribed: () -> Unit,
    onToggleLoved: () -> Unit,
    onOpenChannel: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onPlayVideo: (YoutubeVideo) -> Unit,
    onMore: (YoutubeVideo) -> Unit,
    onClearQueue: () -> Unit,
    onRemoveFromQueue: (String) -> Unit,
    onRetry: () -> Unit,
    onRetryRelated: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var downloadOpen by rememberSaveable(state.videoId) { mutableStateOf(false) }
    if (downloadOpen) {
        YoutubeDownloadSheet(video = state.asVideo(), onDismiss = { downloadOpen = false })
    }
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(
            bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 16.dp,
        ),
    ) {
        if (state.loading) {
            item(key = "loading") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        }
        state.error?.let { message ->
            item(key = "error") {
                Row(
                    modifier = Modifier.padding(start = 16.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (state.failedVideo != null) {
                            stringResource(R.string.ui_youtube_switch_failed)
                        } else {
                            message
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.error,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onRetry) {
                        Text(stringResource(R.string.ui_youtube_player_retry))
                    }
                }
            }
        }
        item(key = "title") { TitleBlock(state) }
        item(key = "channel") { ChannelLine(state, onToggleSubscribed, onOpenChannel) }
        item(key = "pills") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ActionPill(
                    if (state.loved) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    R.string.ui_youtube_pill_love,
                    selected = state.loved,
                    onClick = onToggleLoved,
                )
                ActionPill(Icons.Rounded.Share, R.string.ui_youtube_share) {
                    shareYoutubeVideo(context, state.asVideo())
                }
                ActionPill(Icons.Rounded.Download, R.string.ui_youtube_dl_action) {
                    downloadOpen = true
                }
                if (!state.local) {
                    ActionPill(
                        Icons.Rounded.MusicNote,
                        R.string.ui_youtube_pill_audio,
                        selected = state.audioOnly,
                        onClick = onToggleAudioOnly,
                    )
                }
                ActionPill(
                    Icons.Rounded.GraphicEq,
                    R.string.ui_youtube_background_play,
                    selected = backgroundPlay,
                    onClick = onToggleBackgroundPlay,
                )
                ActionPill(Icons.Rounded.Settings, R.string.ui_youtube_pill_settings, onClick = onOpenSettings)
            }
        }
        if (sleepMinutes != null) {
            item(key = "sleep") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenSettings)
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.Bedtime, null, tint = colors.tertiary, modifier = Modifier.size(18.dp))
                    Text(
                        text = if (sleepMinutes == 0) {
                            stringResource(R.string.ui_youtube_sleep_chip_end)
                        } else {
                            stringResource(R.string.ui_youtube_sleep_chip_min, sleepMinutes)
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.tertiary,
                    )
                }
            }
        }
        if (state.queue.isNotEmpty()) {
            item(key = "queue-header") {
                Row(
                    modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.ui_youtube_player_queue),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onClearQueue) {
                        Text(stringResource(R.string.ui_action_clear))
                    }
                }
            }
            items(items = state.queue, key = { "queue-${it.id}" }) { video ->
                QueueRow(
                    video = video,
                    onClick = { onPlayVideo(video) },
                    onMore = { onMore(video) },
                    onRemove = { onRemoveFromQueue(video.id) },
                )
            }
        }
        item(key = "up-next") {
            Row(
                modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.ui_youtube_up_next),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onRetryRelated, enabled = !state.relatedLoading) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.ui_youtube_refresh),
                        tint = colors.onSurfaceVariant,
                    )
                }
            }
        }
        if (state.related.isEmpty() && state.relatedLoading) {
            item(key = "related-loading") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            }
        } else if (state.related.isEmpty() && state.relatedError != null) {
            item(key = "related-error") {
                Row(
                    modifier = Modifier.padding(start = 16.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.ui_youtube_related_failed),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onRetryRelated) {
                        Text(stringResource(R.string.ui_youtube_player_retry))
                    }
                }
            }
        }
        items(items = state.related, key = { "video-${it.id}" }) { video ->
            if (state.audioOnly) {
                YoutubeVideoRow(
                    video = video,
                    onClick = { onPlayVideo(video) },
                    square = true,
                    onMore = { onMore(video) },
                )
            } else {
                UpNextCard(
                    video = video,
                    onClick = { onPlayVideo(video) },
                    onMore = { onMore(video) },
                )
            }
        }
    }
}

@Composable
private fun QueueRow(
    video: YoutubeVideo,
    onClick: () -> Unit,
    onMore: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        YoutubeVideoRow(
            video = video,
            onClick = onClick,
            onMore = onMore,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onRemove) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = stringResource(R.string.ui_youtube_player_queue_remove),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun TitleBlock(state: YoutubePlayerUiState) {
    var expanded by rememberSaveable(state.videoId) { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { expanded = !expanded }
            .animateContentSize()
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(
            text = state.title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = if (expanded) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis,
        )
        val meta = youtubeMetaLine(
            if (state.info?.isLive == true) stringResource(R.string.ui_youtube_live) else null,
            state.viewsText,
            state.publishedText,
        )
        if (meta.isNotEmpty()) {
            Text(
                text = meta,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun ChannelLine(
    state: YoutubePlayerUiState,
    onToggleSubscribed: () -> Unit,
    onOpenChannel: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val name = state.channelName.ifBlank { stringResource(R.string.ui_youtube_title) }
        val channelId = state.channelId?.takeIf { it.isNotBlank() }
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = channelId != null) { channelId?.let(onOpenChannel) }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            YoutubeAvatar(url = state.savedChannel?.thumbnailUrl, title = name, size = 40.dp)
            Spacer(Modifier.width(12.dp))
            Text(
                text = name,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        if (channelId != null) {
            Spacer(Modifier.width(8.dp))
            if (state.savedChannel != null) {
                OutlinedButton(onClick = onToggleSubscribed, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.ui_youtube_unsubscribe))
                }
            } else {
                Button(onClick = onToggleSubscribed, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.ui_youtube_subscribe))
                }
            }
        }
    }
}

@Composable
private fun ActionPill(
    icon: ImageVector,
    label: Int,
    selected: Boolean? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val on = selected == true
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (on) colors.primaryContainer else colors.surfaceContainerHigh,
        contentColor = if (on) colors.onPrimaryContainer else colors.onSurface,
        border = if (on) BorderStroke(1.dp, colors.primary) else null,
        modifier = Modifier.semantics {
            role = Role.Button
            if (selected != null) this.selected = selected
        },
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(icon, null, modifier = Modifier.size(18.dp))
            Text(stringResource(label), style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

@Composable
private fun UpNextCard(video: YoutubeVideo, onClick: () -> Unit, onMore: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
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
            if (!video.thumbnailUrl.isNullOrBlank()) {
                YoutubeThumbnail(
                    url = video.thumbnailUrl,
                    modifier = Modifier.matchParentSize(),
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
            val channel = video.channelName.orEmpty()
            YoutubeAvatar(
                url = null,
                title = channel.ifBlank { video.title },
                size = 36.dp,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = video.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = youtubeMetaLine(channel, video.viewsText, video.publishedText),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onMore) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = stringResource(R.string.ui_youtube_more_actions),
                    tint = colors.onSurfaceVariant,
                )
            }
        }
    }
}

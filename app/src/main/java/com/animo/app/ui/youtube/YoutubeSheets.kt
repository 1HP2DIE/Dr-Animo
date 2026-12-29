package com.animo.app.ui.youtube

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddToQueue
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.NotInterested
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.WatchLater
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animo.app.R
import com.animo.app.youtube.YoutubeSavedPlaylist
import com.animo.app.youtube.YoutubeVideo

/**
 * Saves the sheet's target video across rotation/process recreation so an open action sheet or
 * download dialog survives it. Null (sheet closed) is stored as an empty list.
 */
internal val youtubeVideoSaver: Saver<YoutubeVideo?, Any> = listSaver<YoutubeVideo?, Any>(
    save = { video ->
        if (video == null) {
            emptyList()
        } else {
            listOf<Any>(
                video.id,
                video.title,
                video.channelId.orEmpty(),
                video.channelName.orEmpty(),
                video.thumbnailUrl.orEmpty(),
                video.durationSeconds ?: -1,
                video.durationText.orEmpty(),
                video.viewsText.orEmpty(),
                video.publishedText.orEmpty(),
            )
        }
    },
    restore = { values ->
        val id = values.getOrNull(0) as? String
        if (id.isNullOrEmpty()) {
            null
        } else {
            val duration = values.getOrNull(5) as? Int ?: -1
            YoutubeVideo(
                id = id,
                title = values.getOrNull(1) as? String ?: "",
                channelId = (values.getOrNull(2) as? String).orEmpty().takeIf { it.isNotEmpty() },
                channelName = (values.getOrNull(3) as? String).orEmpty().takeIf { it.isNotEmpty() },
                thumbnailUrl = (values.getOrNull(4) as? String).orEmpty().takeIf { it.isNotEmpty() },
                durationSeconds = duration.takeIf { it >= 0 },
                durationText = (values.getOrNull(6) as? String).orEmpty().takeIf { it.isNotEmpty() },
                viewsText = (values.getOrNull(7) as? String).orEmpty().takeIf { it.isNotEmpty() },
                publishedText = (values.getOrNull(8) as? String).orEmpty().takeIf { it.isNotEmpty() },
            )
        }
    },
)

/** One row inside the shared "More actions" sheet: icon + label, like the YouTube app. */
data class YoutubeSheetAction(
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
)

/**
 * YouTube-app style action sheet: the M3 drag handle on top, the video title as a small caption,
 * then one icon + label row per action ("Share", "Remove from watch history").
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun YoutubeActionSheet(
    title: String,
    actions: List<YoutubeSheetAction>,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 24.dp, top = 2.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 6.dp),
            )
            actions.forEach { action ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = action.onClick)
                        .padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    Icon(
                        imageVector = action.icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = action.label,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

/** The "Add to Love" / "Remove from Love" row of the sheet. */
@Composable
internal fun youtubeLoveAction(loved: Boolean, onClick: () -> Unit) = YoutubeSheetAction(
    label = stringResource(if (loved) R.string.ui_youtube_love_remove else R.string.ui_youtube_love_add),
    icon = if (loved) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
    onClick = onClick,
)

/**
 * The "More actions" rows for one video, in the YouTube app's order: Watch later / Remove,
 * Download, Share, Not interested (feed surfaces only), Don't recommend channel, Report, Save to
 * playlist, Play next, Add to queue, Love, and — for a video in the watch history — Remove from
 * watch history. Play next and Add to queue only show while a player session is live. Callers
 * close their sheet inside the callbacks.
 */
@Composable
internal fun youtubeVideoSheetActions(
    inWatchLater: Boolean,
    loved: Boolean,
    inHistory: Boolean,
    onWatchLater: () -> Unit,
    onDownload: () -> Unit,
    onShare: () -> Unit,
    onToggleLove: () -> Unit,
    onNotInterested: (() -> Unit)? = null,
    onRemoveHistory: (() -> Unit)? = null,
    showNotInterested: Boolean = true,
    onDontRecommendChannel: (() -> Unit)? = null,
    onReport: (() -> Unit)? = null,
    onSaveToPlaylist: (() -> Unit)? = null,
    onPlayNext: (() -> Unit)? = null,
    onAddToQueue: (() -> Unit)? = null,
): List<YoutubeSheetAction> = buildList {
    val hasSession = YoutubeSessionHolder.current != null
    add(
        YoutubeSheetAction(
            label = stringResource(
                if (inWatchLater) R.string.ui_youtube_watch_later_remove
                else R.string.ui_youtube_watch_later_add,
            ),
            icon = Icons.Rounded.WatchLater,
            onClick = onWatchLater,
        ),
    )
    add(
        YoutubeSheetAction(
            label = stringResource(R.string.ui_youtube_dl_action),
            icon = Icons.Rounded.Download,
            onClick = onDownload,
        ),
    )
    add(
        YoutubeSheetAction(
            label = stringResource(R.string.ui_youtube_share),
            icon = Icons.Rounded.Share,
            onClick = onShare,
        ),
    )
    if (showNotInterested && onNotInterested != null) {
        add(
            YoutubeSheetAction(
                label = stringResource(R.string.ui_youtube_not_interested),
                icon = Icons.Rounded.NotInterested,
                onClick = onNotInterested,
            ),
        )
    }
    if (onDontRecommendChannel != null) {
        add(
            YoutubeSheetAction(
                label = stringResource(R.string.ui_youtube_dont_recommend_channel),
                icon = Icons.Rounded.Block,
                onClick = onDontRecommendChannel,
            ),
        )
    }
    if (onReport != null) {
        add(
            YoutubeSheetAction(
                label = stringResource(R.string.ui_youtube_report),
                icon = Icons.Rounded.Flag,
                onClick = onReport,
            ),
        )
    }
    if (onSaveToPlaylist != null) {
        add(
            YoutubeSheetAction(
                label = stringResource(R.string.ui_youtube_save_to_playlist),
                icon = Icons.Rounded.PlaylistAdd,
                onClick = onSaveToPlaylist,
            ),
        )
    }
    if (hasSession && onPlayNext != null) {
        add(
            YoutubeSheetAction(
                label = stringResource(R.string.ui_youtube_play_next),
                icon = Icons.Rounded.PlaylistPlay,
                onClick = onPlayNext,
            ),
        )
    }
    if (hasSession && onAddToQueue != null) {
        add(
            YoutubeSheetAction(
                label = stringResource(R.string.ui_youtube_add_to_queue),
                icon = Icons.Rounded.AddToQueue,
                onClick = onAddToQueue,
            ),
        )
    }
    add(youtubeLoveAction(loved = loved, onClick = onToggleLove))
    if (inHistory && onRemoveHistory != null) {
        add(
            YoutubeSheetAction(
                label = stringResource(R.string.ui_youtube_history_remove),
                icon = Icons.Rounded.DeleteOutline,
                onClick = onRemoveHistory,
            ),
        )
    }
}

/**
 * Every callback a video's ⋮ sheet needs, so the hub, History and Library screens stay in step
 * without a dozen separate parameters. Defaults are no-ops for screens that do not offer an action.
 */
data class YoutubeVideoActionCallbacks(
    val onWatchLater: (YoutubeVideo) -> Unit = {},
    val onToggleLove: (YoutubeVideo, Boolean) -> Unit = { _, _ -> },
    val onIgnoreVideo: (YoutubeVideo) -> Unit = {},
    val onReportVideo: (YoutubeVideo) -> Unit = {},
    val onIgnoreChannel: (String) -> Unit = {},
    val onTogglePlaylist: (playlistId: String, video: YoutubeVideo) -> Unit = { _, _ -> },
    val onCreatePlaylist: (name: String, video: YoutubeVideo) -> Unit = { _, _ -> },
    val onPlayNext: (YoutubeVideo) -> Unit = {},
    val onAddToQueue: (YoutubeVideo) -> Unit = {},
    val onRemoveHistory: (YoutubeVideo) -> Unit = {},
)

/**
 * The shared ⋮ action sheet for one [video], plus the Save to playlist picker it opens. The
 * caller keeps the sheet open/closed through [onDismiss] and downloads/shares through its own
 * callbacks; [showNotInterested] is false on the saved lists (Love, Watch later, Playlists,
 * History), where "Not interested" makes no sense.
 */
@Composable
internal fun YoutubeVideoSheetHost(
    video: YoutubeVideo?,
    music: Boolean = false,
    lovedIds: Set<String>,
    watchLaterIds: Set<String>,
    watchedIds: Set<String>,
    playlists: List<YoutubeSavedPlaylist>,
    actions: YoutubeVideoActionCallbacks,
    onDismiss: () -> Unit,
    onDownload: (YoutubeVideo) -> Unit,
    onShare: (YoutubeVideo) -> Unit,
    showNotInterested: Boolean = true,
) {
    var pickerVideo by rememberSaveable(stateSaver = youtubeVideoSaver) {
        mutableStateOf<YoutubeVideo?>(null)
    }
    video?.let { target ->
        val channelId = target.channelId?.trim()?.takeIf { it.isNotEmpty() }
        YoutubeActionSheet(
            title = target.title,
            actions = youtubeVideoSheetActions(
                inWatchLater = target.id in watchLaterIds,
                loved = target.id in lovedIds,
                inHistory = target.id in watchedIds,
                onWatchLater = {
                    onDismiss()
                    actions.onWatchLater(target)
                },
                onDownload = {
                    onDismiss()
                    onDownload(target)
                },
                onShare = {
                    onDismiss()
                    onShare(target)
                },
                onToggleLove = {
                    onDismiss()
                    actions.onToggleLove(target, music)
                },
                onNotInterested = if (showNotInterested) {
                    {
                        onDismiss()
                        actions.onIgnoreVideo(target)
                    }
                } else {
                    null
                },
                onRemoveHistory = {
                    onDismiss()
                    actions.onRemoveHistory(target)
                },
                showNotInterested = showNotInterested,
                onDontRecommendChannel = if (channelId != null) {
                    {
                        onDismiss()
                        actions.onIgnoreChannel(channelId)
                    }
                } else {
                    null
                },
                onReport = {
                    onDismiss()
                    actions.onReportVideo(target)
                },
                onSaveToPlaylist = {
                    onDismiss()
                    pickerVideo = target
                },
                onPlayNext = {
                    onDismiss()
                    actions.onPlayNext(target)
                },
                onAddToQueue = {
                    onDismiss()
                    actions.onAddToQueue(target)
                },
            ),
            onDismiss = onDismiss,
        )
    }
    pickerVideo?.let { target ->
        YoutubePlaylistPickerSheet(
            video = target,
            playlists = playlists,
            onToggle = { playlistId -> actions.onTogglePlaylist(playlistId, target) },
            onCreate = { name -> actions.onCreatePlaylist(name, target) },
            onDismiss = { pickerVideo = null },
        )
    }
}

/**
 * "Save to playlist" sheet: every saved playlist with a checkbox (on when it already holds the
 * video; tapping a row toggles it), a "New playlist" row that asks for a name and creates the
 * playlist with this video as its first item, and Done to close.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun YoutubePlaylistPickerSheet(
    video: YoutubeVideo,
    playlists: List<YoutubeSavedPlaylist>,
    onToggle: (String) -> Unit,
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var creating by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 24.dp, top = 2.dp, bottom = 18.dp),
        ) {
            Text(
                text = stringResource(R.string.ui_youtube_save_to_playlist),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = video.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
            )
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            name = ""
                            creating = true
                        }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(Modifier.width(14.dp))
                    Text(
                        text = stringResource(R.string.ui_youtube_new_playlist),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                if (playlists.isEmpty()) {
                    Text(
                        text = stringResource(R.string.ui_youtube_playlists_empty_title),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
                playlists.forEach { playlist ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggle(playlist.id) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = playlist.contains(video.id),
                            onCheckedChange = null,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = playlist.name,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = stringResource(
                                    R.string.ui_youtube_playlist_video_count,
                                    playlist.videos.size,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.ui_youtube_done))
                }
            }
        }
    }
    if (creating) {
        AlertDialog(
            onDismissRequest = { creating = false },
            title = { Text(stringResource(R.string.ui_youtube_new_playlist)) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.ui_youtube_playlist_name)) },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = {
                        val clean = name.trim()
                        creating = false
                        name = ""
                        if (clean.isNotEmpty()) onCreate(clean)
                    },
                ) {
                    Text(stringResource(R.string.ui_youtube_create))
                }
            },
            dismissButton = {
                TextButton(onClick = { creating = false }) {
                    Text(stringResource(R.string.ui_youtube_cancel))
                }
            },
        )
    }
}

/** Share one video through the system chooser — the same sheet the YouTube app opens. */
internal fun shareYoutubeVideo(context: Context, video: YoutubeVideo) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, video.title)
        putExtra(Intent.EXTRA_TEXT, "${video.title}\n${YoutubeHistoryRules.shareUrl(video.id)}")
    }
    runCatching { context.startActivity(Intent.createChooser(send, null)) }
}

package com.animo.app.ui.downloads

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.animo.app.R
import com.animo.app.download.formatSpeed
import com.animo.app.youtube.download.YoutubeDownloadEntry
import com.animo.app.youtube.download.YoutubeDownloadStage
import com.animo.app.youtube.download.YoutubeDownloadStatus
import kotlin.math.roundToInt

/** What the Downloads page can do with a YouTube row. */
data class YoutubeDownloadActions(
    val onOpen: (YoutubeDownloadEntry) -> Unit = {},
    val onPause: (YoutubeDownloadEntry) -> Unit = {},
    val onResume: (YoutubeDownloadEntry) -> Unit = {},
    val onDelete: (YoutubeDownloadEntry) -> Unit = {},
)

/** The "YouTube" part of the Downloads list, below the episodes. */
internal fun LazyListScope.youtubeDownloadSection(
    entries: List<YoutubeDownloadEntry>,
    actions: YoutubeDownloadActions,
) {
    if (entries.isEmpty()) return
    item(key = "youtube-header") {
        Text(
            text = stringResource(R.string.ui_youtube_dl_section),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
    items(entries, key = { "youtube-${it.id}" }) { entry -> YoutubeDownloadRow(entry, actions) }
}

@Composable
private fun YoutubeDownloadRow(entry: YoutubeDownloadEntry, actions: YoutubeDownloadActions) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    var confirmDelete by remember(entry.id) { mutableStateOf(false) }
    val done = entry.status == YoutubeDownloadStatus.DONE

    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)

    val quality = entry.height?.let { "${it}p" } ?: stringResource(R.string.ui_youtube_dl_audio_short)
    val progressText = if (entry.bytesTotal > 0L) {
        "${size(entry.bytesDone)} / ${size(entry.bytesTotal)}"
    } else {
        size(entry.bytesDone)
    }
    val state = when (entry.status) {
        YoutubeDownloadStatus.DONE -> size(entry.bytesTotal)
        YoutubeDownloadStatus.QUEUED -> stringResource(R.string.ui_downloads_queued)
        YoutubeDownloadStatus.PAUSED -> stringResource(R.string.ui_youtube_dl_paused) + " · " + progressText
        YoutubeDownloadStatus.FAILED -> stringResource(R.string.ui_downloads_failed)
        YoutubeDownloadStatus.RUNNING -> when (entry.stage) {
            YoutubeDownloadStage.MERGING ->
                if (entry.progress > 0f) {
                    stringResource(
                        R.string.ui_youtube_dl_merging_percent,
                        (entry.progress * 100).roundToInt().coerceIn(0, 100),
                    )
                } else {
                    stringResource(R.string.ui_youtube_dl_merging)
                }
            YoutubeDownloadStage.SAVING -> stringResource(R.string.ui_youtube_dl_saving)
            YoutubeDownloadStage.FETCHING ->
                if (entry.speedBps > 0L) "$progressText · ${formatSpeed(entry.speedBps)}" else progressText
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outline.copy(alpha = 0.4f), shape)
            .clickable(enabled = done) { actions.onOpen(entry) }
            .padding(start = 10.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(
                model = entry.thumbnailUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(width = 72.dp, height = 44.dp)
                    .clip(shape)
                    .background(colors.surfaceContainerHighest),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "$quality · $state",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            when (entry.status) {
                YoutubeDownloadStatus.DONE -> {
                    YoutubeRowAction(Icons.Rounded.PlayArrow, R.string.ui_downloads_play, colors.primary) {
                        actions.onOpen(entry)
                    }
                    YoutubeRowAction(Icons.Rounded.Delete, R.string.ui_downloads_delete) { confirmDelete = true }
                }
                YoutubeDownloadStatus.QUEUED, YoutubeDownloadStatus.RUNNING -> {
                    YoutubeRowAction(Icons.Rounded.Pause, R.string.ui_youtube_dl_pause) { actions.onPause(entry) }
                    YoutubeRowAction(Icons.Rounded.Close, R.string.ui_downloads_cancel) { actions.onDelete(entry) }
                }
                YoutubeDownloadStatus.PAUSED -> {
                    YoutubeRowAction(Icons.Rounded.PlayArrow, R.string.ui_youtube_dl_resume, colors.primary) {
                        actions.onResume(entry)
                    }
                    YoutubeRowAction(Icons.Rounded.Close, R.string.ui_downloads_cancel) { actions.onDelete(entry) }
                }
                YoutubeDownloadStatus.FAILED -> {
                    YoutubeRowAction(Icons.Rounded.Refresh, R.string.ui_downloads_retry, colors.primary) {
                        actions.onResume(entry)
                    }
                    YoutubeRowAction(Icons.Rounded.Delete, R.string.ui_downloads_delete) { actions.onDelete(entry) }
                }
            }
        }
        if (entry.status == YoutubeDownloadStatus.FAILED) {
            entry.error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = colors.error)
            }
        }
        if (entry.status == YoutubeDownloadStatus.RUNNING) {
            val bar = Modifier
                .fillMaxWidth()
                .padding(end = 6.dp)
            // Every stage moves the bar once it knows how far it got, not only the fetch.
            if (entry.progress > 0f) {
                LinearProgressIndicator(progress = { entry.progress }, modifier = bar)
            } else {
                LinearProgressIndicator(modifier = bar)
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.ui_youtube_dl_delete_title)) },
            text = { Text(stringResource(R.string.ui_youtube_dl_delete_body, entry.title)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    actions.onDelete(entry)
                }) { Text(stringResource(R.string.ui_downloads_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text(stringResource(R.string.ui_downloads_cancel))
                }
            },
        )
    }
}

@Composable
private fun YoutubeRowAction(
    icon: ImageVector,
    description: Int,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
        Icon(icon, contentDescription = stringResource(description), tint = tint, modifier = Modifier.size(22.dp))
    }
}

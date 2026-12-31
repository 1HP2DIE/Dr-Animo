package com.animo.app.ui.downloads

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.animo.app.R
import com.animo.app.di.ServiceLocator
import com.animo.app.domain.model.AudioTrack
import com.animo.app.download.DownloadEntry
import com.animo.app.download.DownloadGrouping
import com.animo.app.download.DownloadStatus
import com.animo.app.download.LanguageSource
import com.animo.app.download.formatSpeed
import com.animo.app.download.formatTimeLeft
import com.animo.app.ui.common.BadgeTone
import com.animo.app.ui.common.EmptyState
import com.animo.app.ui.common.PillBadge
import com.animo.app.ui.youtube.YoutubeSessionHolder
import com.animo.app.youtube.download.YoutubeDownloadEntry
import com.animo.app.youtube.download.YoutubeDownloadStatus
import kotlinx.coroutines.launch

/**
 * Every download under its series and season, newest section first: play it here, hand it to
 * another player, or delete it. Running downloads show live progress (the worker writes it to the
 * same list the screen reads).
 */
@Composable
fun DownloadsScreen(
    onBack: () -> Unit,
    onPlayYoutube: (YoutubeDownloadEntry) -> Unit,
    onPlay: (animeId: Int, episodeId: Long, audio: AudioTrack) -> Unit,
    modifier: Modifier = Modifier,
) {
    val center = ServiceLocator.downloads
    val entries by center.entries.collectAsStateWithLifecycle()
    val youtubeCenter = ServiceLocator.youtubeDownloads
    val youtubeEntries by youtubeCenter.entries.collectAsStateWithLifecycle()
    // A finished file can be removed from Files while the app stays open; re-check on entry.
    LaunchedEffect(youtubeCenter) { youtubeCenter.reconcile() }
    val gone = stringResource(R.string.ui_youtube_dl_error_gone)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var switching by remember { mutableStateOf<DownloadEntry?>(null) }
    val chooserTitle = stringResource(R.string.ui_downloads_open_with_title)
    val noPlayer = stringResource(R.string.ui_downloads_no_player)

    DownloadsScreenContent(
        entries = entries,
        onBack = onBack,
        onPlay = { entry ->
            center.pinForPlayback(entry)
            val audio = AudioTrack.entries.firstOrNull { it.name == entry.audio } ?: AudioTrack.SUB
            onPlay(entry.animeId, entry.episodeId, audio)
        },
        onOpenWith = { entry ->
            val intent = center.externalPlayerIntent(entry)
            if (intent == null) {
                Toast.makeText(context, noPlayer, Toast.LENGTH_SHORT).show()
            } else {
                try {
                    context.startActivity(Intent.createChooser(intent, chooserTitle))
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(context, noPlayer, Toast.LENGTH_SHORT).show()
                }
            }
        },
        onRetry = { entry -> scope.launch { center.retry(entry.id) } },
        onChangeServer = { entry -> switching = entry },
        onDelete = { entry -> scope.launch { center.delete(entry.id) } },
        modifier = modifier,
        youtube = youtubeEntries,
        youtubeActions = YoutubeDownloadActions(
            onOpen = { entry ->
                val uri = youtubeCenter.openUri(entry)
                if (uri == null) {
                    youtubeCenter.reconcile()
                    Toast.makeText(context, gone, Toast.LENGTH_SHORT).show()
                } else {
                    YoutubeSessionHolder.local(entry.videoId, uri.toString())
                    onPlayYoutube(entry)
                }
            },
            onPause = { youtubeCenter.pause(it.id) },
            onResume = { youtubeCenter.resume(it.id) },
            onDelete = { youtubeCenter.delete(it.id) },
        ),
        onPauseAllYoutube = { youtubeCenter.pauseAll() },
        onResumeAllYoutube = { youtubeCenter.resumeAll() },
    )

    switching?.let { entry ->
        ChangeServerDialog(
            entry = entry,
            onPick = { source ->
                switching = null
                scope.launch { center.changeServer(entry.id, source) }
            },
            onDismiss = { switching = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadsScreenContent(
    entries: List<DownloadEntry>,
    onBack: () -> Unit,
    onPlay: (DownloadEntry) -> Unit,
    onOpenWith: (DownloadEntry) -> Unit,
    onRetry: (DownloadEntry) -> Unit,
    onChangeServer: (DownloadEntry) -> Unit,
    onDelete: (DownloadEntry) -> Unit,
    modifier: Modifier = Modifier,
    youtube: List<YoutubeDownloadEntry> = emptyList(),
    youtubeActions: YoutubeDownloadActions = YoutubeDownloadActions(),
    onPauseAllYoutube: () -> Unit = {},
    onResumeAllYoutube: () -> Unit = {},
) {
    val youtubeSorted = remember(youtube) { youtube.sortedByDescending { it.createdAtMs } }
    val groups = remember(entries) { DownloadGrouping.group(entries) }
    val totalBytes = remember(entries, youtube) {
        entries.filter { it.status == DownloadStatus.DONE }.sumOf { it.bytesTotal } +
            youtube.filter { it.status == YoutubeDownloadStatus.DONE }.sumOf { it.bytesTotal }
    }
    // Which series + season sections are folded shut, keyed by "series|season".
    val collapsedGroups = remember { mutableStateMapOf<String, Boolean>() }
    var selecting by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(setOf<String>()) }
    // Ids waiting for the delete dialog: one id from a row, many from a selection or "clear finished".
    var confirmDelete by remember { mutableStateOf<List<String>?>(null) }

    fun endSelection() {
        selecting = false
        selectedIds = emptySet()
    }

    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    if (selecting) {
                        Text(
                            text = stringResource(R.string.ui_downloads_selected_count, selectedIds.size),
                            style = MaterialTheme.typography.titleLarge,
                        )
                    } else {
                        Column {
                            Text(stringResource(R.string.ui_downloads_title), style = MaterialTheme.typography.titleLarge)
                            if (totalBytes > 0) {
                                Text(
                                    text = stringResource(R.string.ui_downloads_storage, formatBytes(totalBytes)),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { if (selecting) endSelection() else onBack() }) {
                        Icon(
                            imageVector = if (selecting) Icons.Rounded.Close else Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(
                                if (selecting) R.string.ui_detail_selection_cancel else R.string.ui_action_back,
                            ),
                        )
                    }
                },
                actions = {
                    if (selecting) {
                        val allSelected = entries.isNotEmpty() && selectedIds.size == entries.size
                        TextButton(
                            onClick = {
                                selectedIds = if (allSelected) emptySet() else entries.map { it.id }.toSet()
                            },
                        ) {
                            Text(
                                text = stringResource(
                                    if (allSelected) R.string.lists_deselect_all else R.string.lists_select_all,
                                ),
                            )
                        }
                        IconButton(
                            onClick = { confirmDelete = selectedIds.toList() },
                            enabled = selectedIds.isNotEmpty(),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Delete,
                                contentDescription = stringResource(R.string.ui_downloads_delete_selected),
                            )
                        }
                    } else {
                        if (entries.any { it.status == DownloadStatus.DONE }) {
                            IconButton(
                                onClick = {
                                    confirmDelete = entries
                                        .filter { it.status == DownloadStatus.DONE }
                                        .map { it.id }
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteSweep,
                                    contentDescription = stringResource(R.string.ui_downloads_clear_finished),
                                )
                            }
                        }
                        val active = youtube.any {
                            it.status == YoutubeDownloadStatus.RUNNING || it.status == YoutubeDownloadStatus.QUEUED
                        }
                        if (active) {
                            IconButton(onClick = onPauseAllYoutube) {
                                Icon(
                                    imageVector = Icons.Rounded.Pause,
                                    contentDescription = stringResource(R.string.ui_youtube_dl_pause_all),
                                )
                            }
                        } else if (youtube.any { it.status == YoutubeDownloadStatus.PAUSED }) {
                            IconButton(onClick = onResumeAllYoutube) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = stringResource(R.string.ui_youtube_dl_resume_all),
                                )
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            )
        },
    ) { padding ->
        if (groups.isEmpty() && youtubeSorted.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.ui_downloads_empty_title),
                body = stringResource(R.string.ui_youtube_dl_empty_body),
                icon = Icons.Rounded.DownloadForOffline,
                modifier = Modifier.padding(padding),
            )
            return@Scaffold
        }
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            groups.forEach { group ->
                val groupKey = "${group.series}|${group.season}"
                val collapsed = collapsedGroups[groupKey] == true
                item(key = "group-${group.series}-${group.season}") {
                    DownloadGroupHeader(
                        series = group.series,
                        season = group.season,
                        count = group.entries.size,
                        bytes = group.entries
                            .filter { it.status == DownloadStatus.DONE }
                            .sumOf { it.bytesTotal },
                        collapsed = collapsed,
                        onToggle = { collapsedGroups[groupKey] = !collapsed },
                    )
                }
                if (collapsed) return@forEach
                items(group.entries, key = { it.id }) { entry ->
                    DownloadRow(
                        entry = entry,
                        onPlay = { onPlay(entry) },
                        onOpenWith = { onOpenWith(entry) },
                        onRetry = { onRetry(entry) },
                        onChangeServer = { onChangeServer(entry) },
                        onDelete = { onDelete(entry) },
                        selecting = selecting,
                        selected = entry.id in selectedIds,
                        onToggleSelect = {
                            selectedIds = if (entry.id in selectedIds) {
                                selectedIds - entry.id
                            } else {
                                selectedIds + entry.id
                            }
                        },
                        onLongClick = {
                            if (selecting) {
                                selectedIds = if (entry.id in selectedIds) {
                                    selectedIds - entry.id
                                } else {
                                    selectedIds + entry.id
                                }
                            } else {
                                selecting = true
                                selectedIds = setOf(entry.id)
                            }
                        },
                    )
                }
            }
            youtubeDownloadSection(youtubeSorted, youtubeActions)
        }
    }

    confirmDelete?.takeIf { it.isNotEmpty() }?.let { ids ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(stringResource(R.string.ui_downloads_delete_title, ids.size)) },
            text = { Text(stringResource(R.string.ui_downloads_delete_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = null
                        endSelection()
                        ids.forEach { id -> entries.firstOrNull { it.id == id }?.let(onDelete) }
                    },
                ) {
                    Text(stringResource(R.string.ui_downloads_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) {
                    Text(stringResource(R.string.ui_downloads_cancel))
                }
            },
        )
    }
}

/** The servers that have this download's language; picking one starts the download over there. */
@Composable
private fun ChangeServerDialog(
    entry: DownloadEntry,
    onPick: (LanguageSource) -> Unit,
    onDismiss: () -> Unit,
) {
    var sources by remember(entry.id) { mutableStateOf<List<LanguageSource>?>(null) }
    LaunchedEffect(entry.id) { sources = ServiceLocator.downloads.sourcesFor(entry) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ui_downloads_change_server)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.ui_downloads_change_server_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                when (val list = sources) {
                    null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    else -> if (list.isEmpty()) {
                        Text(stringResource(R.string.ui_downloads_change_server_none))
                    } else {
                        list.forEach { source ->
                            val current = source.server?.number == entry.server
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(MaterialTheme.shapes.small)
                                    .background(
                                        if (current) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent,
                                    )
                                    .clickable(enabled = !current) { onPick(source) }
                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Dns,
                                    contentDescription = null,
                                    tint = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(source.server?.label.orEmpty(), modifier = Modifier.weight(1f))
                                if (current) {
                                    Text(
                                        text = stringResource(R.string.ui_downloads_current),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ui_downloads_cancel)) } },
    )
}

/**
 * Section heading of one series in one season: the series name, how many episodes and how many
 * bytes are in it, its season tag and a chevron that folds the section shut.
 */
@Composable
private fun DownloadGroupHeader(
    series: String,
    season: Int,
    count: Int,
    bytes: Long,
    collapsed: Boolean,
    onToggle: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val countText = stringResource(R.string.label_episodes_count, count)
    val meta = if (bytes > 0) {
        stringResource(R.string.ui_downloads_group_meta, countText, formatBytes(bytes))
    } else {
        countText
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onToggle)
            .heightIn(min = 48.dp)
            .padding(horizontal = 2.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = series,
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = meta,
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        PillBadge(text = "S$season", tone = BadgeTone.Muted)
        Icon(
            imageVector = if (collapsed) Icons.Rounded.ExpandMore else Icons.Rounded.ExpandLess,
            contentDescription = stringResource(
                if (collapsed) R.string.ui_downloads_group_expand else R.string.ui_downloads_group_collapse,
                series,
            ),
            tint = colors.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DownloadRow(
    entry: DownloadEntry,
    onPlay: () -> Unit,
    onOpenWith: () -> Unit,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
    onChangeServer: () -> Unit = {},
    selecting: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: () -> Unit = {},
    onLongClick: () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val heading = DownloadGrouping.heading(entry.animeTitle, entry.episodeTitle, entry.episodeNumber)
    val audioLabel = entry.languageLabel.ifBlank {
        stringResource(if (entry.audio == AudioTrack.DUB.name) R.string.label_dub else R.string.label_sub)
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outline.copy(alpha = 0.4f), shape)
            // Tapping only picks the row while selecting; a long press starts the selection.
            .combinedClickable(
                onClick = { if (selecting) onToggleSelect() },
                onLongClick = onLongClick,
            )
            .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = heading.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = heading.tag,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(6.dp))
                // What the file is: language and quality as badges, so they never read as numbers.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PillBadge(text = audioLabel, tone = BadgeTone.Accent)
                    entry.server?.let { PillBadge(text = "S$it", tone = BadgeTone.Muted) }
                    entry.qualityLabel.takeIf { it.isNotBlank() }?.let { PillBadge(text = it, tone = BadgeTone.Outlined) }
                    when (entry.status) {
                        DownloadStatus.DONE -> Text(
                            text = formatBytes(entry.bytesTotal),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant,
                        )
                        DownloadStatus.QUEUED -> Text(
                            text = stringResource(R.string.ui_downloads_queued),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant,
                        )
                        else -> Unit
                    }
                }
            }
            if (selecting) {
                Checkbox(checked = selected, onCheckedChange = null)
            } else {
                when (entry.status) {
                    DownloadStatus.DONE -> {
                        RowAction(Icons.Rounded.PlayArrow, stringResource(R.string.ui_downloads_play), onPlay, colors.primary)
                        RowAction(Icons.AutoMirrored.Rounded.OpenInNew, stringResource(R.string.ui_downloads_open_with), onOpenWith)
                        RowAction(Icons.Rounded.Delete, stringResource(R.string.ui_downloads_delete), onDelete)
                    }
                    DownloadStatus.FAILED -> {
                        RowAction(Icons.Rounded.Refresh, stringResource(R.string.ui_downloads_retry), onRetry, colors.primary)
                        RowAction(Icons.Rounded.SwapHoriz, stringResource(R.string.ui_downloads_change_server), onChangeServer)
                        RowAction(Icons.Rounded.Delete, stringResource(R.string.ui_downloads_delete), onDelete)
                    }
                    DownloadStatus.QUEUED, DownloadStatus.RUNNING -> {
                        RowAction(Icons.Rounded.SwapHoriz, stringResource(R.string.ui_downloads_change_server), onChangeServer)
                        RowAction(Icons.Rounded.Close, stringResource(R.string.ui_downloads_cancel), onDelete)
                    }
                }
            }
        }
        entry.note?.takeIf { entry.status != DownloadStatus.DONE }?.let { note ->
            Row(
                modifier = Modifier.padding(end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Rounded.SwapHoriz, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(16.dp))
                Text(note, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        if (entry.status == DownloadStatus.FAILED) {
            Row(
                modifier = Modifier.padding(end = 10.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = colors.error,
                    modifier = Modifier
                        .padding(top = 1.dp)
                        .size(16.dp),
                )
                Text(
                    text = entry.error ?: stringResource(R.string.ui_downloads_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error,
                )
            }
        }
        if (entry.status == DownloadStatus.RUNNING || entry.status == DownloadStatus.QUEUED) {
            if (entry.progress > 0f) {
                LinearProgressIndicator(
                    progress = { entry.progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(end = 10.dp),
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(end = 10.dp),
                )
            }
            if (entry.status == DownloadStatus.RUNNING) RunningMetrics(entry)
        }
    }
}

/**
 * Under the bar, each number in its own weight: the percent is the headline (accent, bold), the
 * size is plain, the speed carries an icon, the time left is quiet. Tabular figures stop the line
 * from jittering as digits change every second.
 */
@Composable
private fun RunningMetrics(entry: DownloadEntry) {
    val colors = MaterialTheme.colorScheme
    val numbers = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "${(entry.progress * 100).toInt()}%",
            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum", fontWeight = FontWeight.SemiBold),
            color = colors.primary,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (entry.bytesTotal > 0) {
                "${formatBytes(entry.bytesDone)} / ${formatBytes(entry.bytesTotal)}"
            } else {
                formatBytes(entry.bytesDone)
            },
            style = numbers,
            color = colors.onSurface,
            maxLines = 1,
        )
        Spacer(Modifier.weight(1f))
        if (entry.speedBps > 0) {
            Icon(
                imageVector = Icons.Rounded.Speed,
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(3.dp))
            Text(text = formatSpeed(entry.speedBps), style = numbers, color = colors.onSurface, maxLines = 1)
        }
        entry.secondsLeft?.let { seconds ->
            Spacer(Modifier.width(10.dp))
            Icon(
                imageVector = Icons.Rounded.Schedule,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(3.dp))
            Text(
                text = stringResource(R.string.ui_downloads_left, formatTimeLeft(seconds)),
                style = numbers,
                color = colors.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun RowAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    IconButton(onClick = onClick) {
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(22.dp))
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> "%.0f MB".format(bytes / (1L shl 20).toDouble())
    bytes >= 1L shl 10 -> "%.0f KB".format(bytes / (1L shl 10).toDouble())
    else -> "$bytes B"
}

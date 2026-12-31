package com.animo.app.ui.youtube

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animo.app.R
import com.animo.app.ui.common.EmptyState
import com.animo.app.ui.common.ListSelectionBar
import com.animo.app.ui.common.SearchField
import com.animo.app.youtube.YoutubeSavedPlaylist
import com.animo.app.youtube.YoutubeVideo
import com.animo.app.youtube.YoutubeWatchProgress
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Watch history for the YouTube hub, laid out like the YouTube app's History page:
 * back / title / search / clear in the top bar, filter chips, day headings ("Today", "Yesterday",
 * a date) and 16:9 rows with the watched bar on the thumbnail. Each row has the shared ⋮ sheet
 * (Watch later, Download, Share, Don't recommend channel, Report, Save to playlist, Play next,
 * Add to queue, Love, Remove from watch history). Long-pressing a row (or the checklist button)
 * enters multi-select for removing several entries at once, and the whole list can be cleared
 * after a confirmation.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun YoutubeHistoryScreen(
    history: List<YoutubeWatchProgress>,
    onBack: () -> Unit,
    onWatch: (YoutubeWatchProgress) -> Unit,
    onRemoveMany: (Set<String>) -> Unit,
    onClearAll: () -> Unit,
    historyPaused: Boolean = false,
    onHistoryPausedChange: (Boolean) -> Unit = {},
    lovedIds: Set<String> = emptySet(),
    watchLaterIds: Set<String> = emptySet(),
    playlists: List<YoutubeSavedPlaylist> = emptyList(),
    actions: YoutubeVideoActionCallbacks = YoutubeVideoActionCallbacks(),
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf(YoutubeHistoryFilter.ALL) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable(stateSaver = stringSetSaver) {
        mutableStateOf(emptySet<String>())
    }
    var sheetVideo by rememberSaveable(stateSaver = youtubeVideoSaver) {
        mutableStateOf<YoutubeVideo?>(null)
    }
    var downloadTarget by rememberSaveable(stateSaver = youtubeVideoSaver) {
        mutableStateOf<YoutubeVideo?>(null)
    }

    // Ages are composed once per change of the list — a stale "2h ago" beats a ticking clock.
    val nowMs = remember(history) { System.currentTimeMillis() }
    val watchedIds = remember(history) { history.map { it.video.id }.toSet() }
    val visible = remember(history, query, filter) {
        YoutubeHistoryRules.filter(history, query, filter)
    }
    val sections = remember(visible, nowMs) { YoutubeHistoryRules.sections(visible, nowMs) }
    val colors = MaterialTheme.colorScheme

    val exitSelection: () -> Unit = {
        selecting = false
        selected = emptySet()
    }
    val allVisibleSelected = visible.isNotEmpty() && visible.all { it.video.id in selected }
    val toggleSelection: (String) -> Unit = { id ->
        selected = if (id in selected) selected - id else selected + id
    }
    val beginSelection: (String) -> Unit = { id ->
        selecting = true
        selected = setOf(id)
    }

    BackHandler(enabled = selecting) { exitSelection() }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = colors.background,
        topBar = {
            if (searchOpen) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(start = 4.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = {
                            if (query.isNotEmpty()) query = "" else searchOpen = false
                        },
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.ui_action_back),
                            tint = colors.onSurfaceVariant,
                        )
                    }
                    SearchField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.weight(1f),
                        placeholder = stringResource(R.string.ui_youtube_history_search),
                        autoFocus = true,
                        onSearch = {},
                    )
                }
            } else if (selecting) {
                ListSelectionBar(
                    count = selected.size,
                    allSelected = allVisibleSelected,
                    onCancel = exitSelection,
                    onToggleAll = {
                        selected = if (allVisibleSelected) {
                            emptySet()
                        } else {
                            visible.map { it.video.id }.toSet()
                        }
                    },
                    onRemove = {
                        val ids = selected
                        exitSelection()
                        onRemoveMany(ids)
                    },
                )
            } else {
                TopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.ui_youtube_history_title),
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
                    actions = {
                        IconButton(onClick = { searchOpen = true }) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = stringResource(R.string.ui_action_search),
                                tint = colors.onSurfaceVariant,
                            )
                        }
                        if (history.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    selecting = true
                                    selected = emptySet()
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Checklist,
                                    contentDescription = stringResource(R.string.ui_youtube_select),
                                    tint = colors.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { confirmClear = true }) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = stringResource(R.string.ui_youtube_history_clear),
                                    tint = colors.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        scrolledContainerColor = colors.background,
                        titleContentColor = colors.onSurface,
                        navigationIconContentColor = colors.onSurfaceVariant,
                        actionIconContentColor = colors.onSurfaceVariant,
                    ),
                )
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            // Always shown (even when the list is empty) so a paused history can be turned back on.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.ui_youtube_history_pause),
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurface,
                    )
                    if (historyPaused) {
                        Text(
                            text = stringResource(R.string.ui_youtube_history_paused_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
                Switch(
                    checked = historyPaused,
                    onCheckedChange = onHistoryPausedChange,
                )
            }
            if (history.isEmpty()) {
                EmptyState(
                    title = stringResource(R.string.ui_youtube_history_empty_title),
                    body = stringResource(R.string.ui_youtube_history_empty_body),
                    icon = Icons.Rounded.History,
                )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    YoutubeHistoryFilter.entries.forEach { option ->
                        FilterChip(
                            selected = filter == option,
                            onClick = { filter = option },
                            label = { Text(historyFilterLabel(option)) },
                        )
                    }
                }
                if (visible.isEmpty()) {
                    EmptyState(
                        title = stringResource(R.string.ui_youtube_history_no_match_title),
                        body = stringResource(R.string.ui_youtube_history_no_match_body),
                        icon = Icons.Rounded.History,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 6.dp, bottom = 32.dp),
                    ) {
                        sections.forEach { section ->
                            item(key = "day-${section.day}") {
                                HistoryDayHeader(section.day)
                            }
                            items(
                                items = section.items,
                                key = { "history-${it.video.id}" },
                            ) { item ->
                                YoutubeHistoryRow(
                                    item = item,
                                    nowMs = nowMs,
                                    onClick = {
                                        if (selecting) toggleSelection(item.video.id) else onWatch(item)
                                    },
                                    onMore = if (selecting) null else {
                                        { sheetVideo = item.video }
                                    },
                                    onLongClick = {
                                        if (selecting) {
                                            toggleSelection(item.video.id)
                                        } else {
                                            beginSelection(item.video.id)
                                        }
                                    },
                                    showCheckbox = selecting,
                                    selected = item.video.id in selected,
                                    modifier = Modifier.padding(start = 16.dp, end = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.ui_youtube_history_clear_title)) },
            text = { Text(stringResource(R.string.ui_youtube_history_clear_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        onClearAll()
                    },
                ) {
                    Text(stringResource(R.string.ui_action_clear))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) {
                    Text(stringResource(R.string.ui_youtube_cancel))
                }
            },
        )
    }

    YoutubeVideoSheetHost(
        video = sheetVideo,
        music = false,
        lovedIds = lovedIds,
        watchLaterIds = watchLaterIds,
        watchedIds = watchedIds,
        playlists = playlists,
        actions = actions,
        onDismiss = { sheetVideo = null },
        onDownload = { video -> downloadTarget = video },
        onShare = { video -> shareYoutubeVideo(context, video) },
        showNotInterested = false,
    )

    downloadTarget?.let { video ->
        YoutubeDownloadSheet(video = video, onDismiss = { downloadTarget = null })
    }
}

@Composable
private fun historyFilterLabel(filter: YoutubeHistoryFilter): String = stringResource(
    when (filter) {
        YoutubeHistoryFilter.ALL -> R.string.ui_youtube_history_filter_all
        YoutubeHistoryFilter.WATCHING -> R.string.ui_youtube_history_filter_watching
        YoutubeHistoryFilter.WATCHED -> R.string.ui_youtube_history_filter_watched
    },
)

/** "Today", "Yesterday" or the date — the heading YouTube's history list uses. */
@Composable
private fun HistoryDayHeader(day: YoutubeHistoryDay, modifier: Modifier = Modifier) {
    val label = when (day) {
        YoutubeHistoryDay.Today -> stringResource(R.string.ui_youtube_history_today)
        YoutubeHistoryDay.Yesterday -> stringResource(R.string.ui_youtube_history_yesterday)
        is YoutubeHistoryDay.Earlier ->
            day.date.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.getDefault()))
    }
    Text(
        text = label,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

/**
 * One history row: 16:9 thumbnail with its watched bar, title, channel, age and a ⋮ menu — or,
 * in selection mode, a leading checkbox.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun YoutubeHistoryRow(
    item: YoutubeWatchProgress,
    nowMs: Long,
    onClick: () -> Unit,
    onMore: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    showCheckbox: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showCheckbox) {
            Checkbox(checked = selected, onCheckedChange = null)
        }
        Box(
            modifier = Modifier
                .width(154.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surfaceContainerHigh),
        ) {
            YoutubeThumbnail(
                url = item.video.thumbnailUrl,
                modifier = Modifier.matchParentSize(),
            )
            item.video.durationText?.takeIf { it.isNotBlank() }?.let { duration ->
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
            if (item.fraction > 0f) {
                LinearProgressIndicator(
                    progress = { item.fraction },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(3.dp),
                    color = colors.primary,
                    trackColor = Color.White.copy(alpha = 0.25f),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = item.video.title,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            item.video.channelName?.takeIf { it.isNotBlank() }?.let { channel ->
                Text(
                    text = channel,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            val age = if (item.updatedAt > 0L) YoutubeHistoryRules.ageText(item.updatedAt, nowMs) else ""
            val status = when {
                item.finished -> stringResource(R.string.ui_youtube_history_watched)
                item.fraction > 0f -> "${(item.fraction * 100).toInt()}%"
                else -> ""
            }
            val meta = listOfNotNull(status.takeIf { it.isNotBlank() }, age.takeIf { it.isNotBlank() })
                .joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (onMore != null) {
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

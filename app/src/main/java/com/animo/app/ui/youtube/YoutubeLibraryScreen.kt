package com.animo.app.ui.youtube

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.WatchLater
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animo.app.R
import com.animo.app.ui.common.EmptyState
import com.animo.app.ui.common.SearchField
import com.animo.app.youtube.YoutubeSavedPlaylist
import com.animo.app.youtube.YoutubeVideo

/** Saves a multi-select id set across rotation; a plain Set is not a bundle type. */
internal val stringSetSaver: Saver<Set<String>, Any> = listSaver(
    save = { it.toList() },
    restore = { it.toSet() },
)

/**
 * The full-screen Library page opened from the hub's Watch later button: a segmented "Watch
 * later | Playlists" switch on top.
 *
 * Watch later has a search box, a newest/oldest sort toggle and multi-select removal. Playlists
 * lists the saved playlists (first video's thumbnail, name, video count) and opens one into its
 * videos with Play all, multi-select removal, Rename and Delete. Each row keeps the shared ⋮
 * sheet, without "Not interested" (the saved lists never offer it).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun YoutubeLibraryScreen(
    watchLater: List<YoutubeVideo>,
    playlists: List<YoutubeSavedPlaylist>,
    lovedIds: Set<String>,
    watchLaterIds: Set<String>,
    watchedIds: Set<String>,
    onBack: () -> Unit,
    onPlay: (YoutubeVideo) -> Unit,
    onPlayAll: (YoutubeSavedPlaylist) -> Unit,
    onRemoveWatchLater: (Set<String>) -> Unit,
    onRemoveFromPlaylist: (playlistId: String, ids: Set<String>) -> Unit,
    onRenamePlaylist: (playlistId: String, name: String) -> Unit,
    onDeletePlaylist: (playlistId: String) -> Unit,
    actions: YoutubeVideoActionCallbacks,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var tab by rememberSaveable { mutableStateOf(YoutubeLibraryTab.WATCH_LATER) }
    var openPlaylistId by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(YoutubeWatchLaterSort.NEWEST) }
    var selectMode by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable(stateSaver = stringSetSaver) {
        mutableStateOf(emptySet<String>())
    }
    var sheetVideo by rememberSaveable(stateSaver = youtubeVideoSaver) {
        mutableStateOf<YoutubeVideo?>(null)
    }
    var downloadTarget by rememberSaveable(stateSaver = youtubeVideoSaver) {
        mutableStateOf<YoutubeVideo?>(null)
    }
    var renameTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var renameText by rememberSaveable { mutableStateOf("") }
    var deleteTarget by rememberSaveable { mutableStateOf<String?>(null) }

    val openPlaylist = openPlaylistId?.let { id -> playlists.firstOrNull { it.id == id } }
    val exitSelection: () -> Unit = {
        selectMode = false
        selected = emptySet()
    }
    val toggleSelection: (String) -> Unit = { id ->
        selected = if (id in selected) selected - id else selected + id
    }
    val beginSelection: (String) -> Unit = { id ->
        selectMode = true
        selected = setOf(id)
    }

    BackHandler(enabled = selectMode || openPlaylistId != null) {
        if (selectMode) {
            selectMode = false
            selected = emptySet()
        } else {
            openPlaylistId = null
            selected = emptySet()
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = colors.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = when {
                            selectMode -> stringResource(R.string.ui_youtube_selected_count, selected.size)
                            openPlaylist != null -> openPlaylist.name
                            else -> stringResource(R.string.ui_youtube_library_title)
                        },
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            when {
                                selectMode -> exitSelection()
                                openPlaylist != null -> {
                                    openPlaylistId = null
                                    exitSelection()
                                }
                                else -> onBack()
                            }
                        },
                    ) {
                        Icon(
                            imageVector = if (selectMode) {
                                Icons.Rounded.Close
                            } else {
                                Icons.AutoMirrored.Rounded.ArrowBack
                            },
                            contentDescription = stringResource(
                                if (selectMode) R.string.ui_youtube_cancel else R.string.ui_action_back,
                            ),
                            tint = colors.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    when {
                        selectMode -> {
                            if (selected.isNotEmpty()) {
                                IconButton(
                                    onClick = {
                                        val ids = selected
                                        if (openPlaylist != null) {
                                            onRemoveFromPlaylist(openPlaylist.id, ids)
                                        } else {
                                            onRemoveWatchLater(ids)
                                        }
                                        exitSelection()
                                    },
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = stringResource(R.string.ui_youtube_remove),
                                        tint = colors.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        openPlaylist != null -> {
                            IconButton(
                                onClick = {
                                    renameText = openPlaylist.name
                                    renameTarget = openPlaylist.id
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = stringResource(R.string.ui_youtube_rename),
                                    tint = colors.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { deleteTarget = openPlaylist.id }) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = stringResource(R.string.ui_youtube_delete),
                                    tint = colors.onSurfaceVariant,
                                )
                            }
                        }
                        tab == YoutubeLibraryTab.WATCH_LATER && watchLater.isNotEmpty() -> {
                            IconButton(
                                onClick = {
                                    selectMode = true
                                    selected = emptySet()
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Checklist,
                                    contentDescription = stringResource(R.string.ui_youtube_select),
                                    tint = colors.onSurfaceVariant,
                                )
                            }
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
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (openPlaylist != null) {
                PlaylistDetailPane(
                    playlist = openPlaylist,
                    selectMode = selectMode,
                    selected = selected,
                    onToggleSelect = toggleSelection,
                    onLongPress = beginSelection,
                    onPlay = onPlay,
                    onMore = { video -> sheetVideo = video },
                    onPlayAll = { onPlayAll(openPlaylist) },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    YoutubeLibraryTab.entries.forEachIndexed { index, option ->
                        SegmentedButton(
                            selected = tab == option,
                            onClick = {
                                tab = option
                                exitSelection()
                            },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = YoutubeLibraryTab.entries.size,
                            ),
                            label = {
                                Text(
                                    text = stringResource(
                                        when (option) {
                                            YoutubeLibraryTab.WATCH_LATER ->
                                                R.string.ui_youtube_library_watch_later
                                            YoutubeLibraryTab.PLAYLISTS ->
                                                R.string.ui_youtube_library_playlists
                                        },
                                    ),
                                    maxLines = 1,
                                )
                            },
                        )
                    }
                }
                when (tab) {
                    YoutubeLibraryTab.WATCH_LATER -> WatchLaterPane(
                        videos = watchLater,
                        query = query,
                        onQueryChange = { query = it },
                        sort = sort,
                        onSortChange = { sort = it },
                        selectMode = selectMode,
                        selected = selected,
                        onToggleSelect = toggleSelection,
                        onLongPress = beginSelection,
                        onPlay = onPlay,
                        onMore = { video -> sheetVideo = video },
                        modifier = Modifier.fillMaxSize(),
                    )
                    YoutubeLibraryTab.PLAYLISTS -> PlaylistsPane(
                        playlists = playlists,
                        onOpen = { playlist ->
                            openPlaylistId = playlist.id
                            exitSelection()
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    val renaming = renameTarget?.let { id -> playlists.firstOrNull { it.id == id } }
    if (renaming != null) {
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(stringResource(R.string.ui_youtube_playlist_rename_title)) },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text(stringResource(R.string.ui_youtube_playlist_name)) },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = renameText.isNotBlank(),
                    onClick = {
                        val clean = renameText.trim()
                        renameTarget = null
                        if (clean.isNotEmpty()) onRenamePlaylist(renaming.id, clean)
                    },
                ) {
                    Text(stringResource(R.string.ui_youtube_rename))
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text(stringResource(R.string.ui_youtube_cancel))
                }
            },
        )
    }

    val deleting = deleteTarget?.let { id -> playlists.firstOrNull { it.id == id } }
    if (deleting != null) {
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.ui_youtube_playlist_delete_title)) },
            text = { Text(stringResource(R.string.ui_youtube_playlist_delete_body, deleting.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteTarget = null
                        if (openPlaylistId == deleting.id) openPlaylistId = null
                        exitSelection()
                        onDeletePlaylist(deleting.id)
                    },
                ) {
                    Text(stringResource(R.string.ui_youtube_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WatchLaterPane(
    videos: List<YoutubeVideo>,
    query: String,
    onQueryChange: (String) -> Unit,
    sort: YoutubeWatchLaterSort,
    onSortChange: (YoutubeWatchLaterSort) -> Unit,
    selectMode: Boolean,
    selected: Set<String>,
    onToggleSelect: (String) -> Unit,
    onLongPress: (String) -> Unit,
    onPlay: (YoutubeVideo) -> Unit,
    onMore: (YoutubeVideo) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (videos.isEmpty()) {
        EmptyState(
            title = stringResource(R.string.ui_youtube_watch_later_empty_title),
            body = stringResource(R.string.ui_youtube_watch_later_empty_body),
            icon = Icons.Rounded.WatchLater,
            modifier = modifier,
        )
        return
    }
    val visible = remember(videos, query, sort) { YoutubeLibraryRules.filter(videos, query, sort) }
    Column(modifier = modifier) {
        SearchField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = stringResource(R.string.ui_youtube_library_search),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = sort == YoutubeWatchLaterSort.OLDEST,
                onClick = {
                    onSortChange(
                        if (sort == YoutubeWatchLaterSort.NEWEST) {
                            YoutubeWatchLaterSort.OLDEST
                        } else {
                            YoutubeWatchLaterSort.NEWEST
                        },
                    )
                },
                label = {
                    Text(
                        stringResource(
                            if (sort == YoutubeWatchLaterSort.OLDEST) {
                                R.string.ui_youtube_sort_oldest
                            } else {
                                R.string.ui_youtube_sort_newest
                            },
                        ),
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = if (sort == YoutubeWatchLaterSort.OLDEST) {
                            Icons.Rounded.ArrowUpward
                        } else {
                            Icons.Rounded.ArrowDownward
                        },
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
            )
        }
        if (visible.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.ui_youtube_history_no_match_title),
                body = stringResource(R.string.ui_youtube_history_no_match_body),
                icon = Icons.Rounded.WatchLater,
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 2.dp, bottom = 32.dp),
            ) {
                items(items = visible, key = { it.id }) { video ->
                    YoutubeVideoRow(
                        video = video,
                        onClick = {
                            if (selectMode) onToggleSelect(video.id) else onPlay(video)
                        },
                        onMore = if (selectMode) null else {
                            { onMore(video) }
                        },
                        onLongClick = {
                            if (selectMode) onToggleSelect(video.id) else onLongPress(video.id)
                        },
                        showCheckbox = selectMode,
                        selected = video.id in selected,
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaylistDetailPane(
    playlist: YoutubeSavedPlaylist,
    selectMode: Boolean,
    selected: Set<String>,
    onToggleSelect: (String) -> Unit,
    onLongPress: (String) -> Unit,
    onPlay: (YoutubeVideo) -> Unit,
    onMore: (YoutubeVideo) -> Unit,
    onPlayAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (playlist.videos.isEmpty()) {
        EmptyState(
            title = stringResource(R.string.ui_youtube_playlist_empty_title),
            body = stringResource(R.string.ui_youtube_playlist_empty_body),
            icon = Icons.Rounded.PlaylistPlay,
            modifier = modifier,
        )
        return
    }
    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(onClick = onPlayAll, enabled = !selectMode) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.ui_youtube_playlist_play_all))
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = stringResource(R.string.ui_youtube_playlist_video_count, playlist.videos.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 2.dp, bottom = 32.dp),
        ) {
            items(items = playlist.videos, key = { it.id }) { video ->
                YoutubeVideoRow(
                    video = video,
                    onClick = {
                        if (selectMode) onToggleSelect(video.id) else onPlay(video)
                    },
                    onMore = if (selectMode) null else {
                        { onMore(video) }
                    },
                    onLongClick = {
                        if (selectMode) onToggleSelect(video.id) else onLongPress(video.id)
                    },
                    showCheckbox = selectMode,
                    selected = video.id in selected,
                )
            }
        }
    }
}

@Composable
private fun PlaylistsPane(
    playlists: List<YoutubeSavedPlaylist>,
    onOpen: (YoutubeSavedPlaylist) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (playlists.isEmpty()) {
        EmptyState(
            title = stringResource(R.string.ui_youtube_playlists_empty_title),
            body = stringResource(R.string.ui_youtube_playlists_empty_body),
            icon = Icons.Rounded.PlaylistPlay,
            modifier = modifier,
        )
        return
    }
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(top = 4.dp, bottom = 32.dp),
    ) {
        items(items = playlists, key = { it.id }) { playlist ->
            YoutubePlaylistRow(playlist = playlist, onClick = { onOpen(playlist) })
        }
    }
}

/** One saved playlist in the Playlists tab: first video's thumbnail, name, video count. */
@Composable
private fun YoutubePlaylistRow(
    playlist: YoutubeSavedPlaylist,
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
                url = playlist.videos.firstOrNull()?.thumbnailUrl,
                modifier = Modifier.matchParentSize(),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = playlist.name,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.ui_youtube_playlist_video_count, playlist.videos.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

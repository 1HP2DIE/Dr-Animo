package com.animo.app.ui.settings

import android.content.Intent
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.rounded.Check
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.animo.app.BuildConfig
import com.animo.app.R
import com.animo.app.di.ServiceLocator
import com.animo.app.download.DownloadFiles
import com.animo.app.domain.model.AudioLanguageChain
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.SyncState
import com.animo.app.ui.changelog.Changelog
import com.animo.app.ui.LocalAppContainer
import com.animo.app.ui.shell.AnimoTopBar
import com.animo.app.ui.shell.formatCount
import com.animo.app.ui.theme.AnimoTheme
import com.animo.app.ui.theme.LocalThemePreference
import com.animo.app.ui.theme.ThemeMode
import com.animo.app.ui.theme.labelRes
import com.animo.app.youtube.YoutubePreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

@Composable
fun SettingsScreen(
    onOpenDrawer: () -> Unit,
    onOpenChangelog: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenSupport: () -> Unit = {},
    onOpenProviders: () -> Unit = {},
) {
    val container = LocalAppContainer.current
    val context = LocalContext.current.applicationContext
    val movieLinkCatalog = remember(container) { movieLinkCatalogOrNull() }
    val factory = remember(container, context, movieLinkCatalog) {
        settingsViewModelFactory(
            repository = container.animeRepository,
            context = context,
            hindiCatalog = container.hindiCatalog,
            movieLinkCatalog = movieLinkCatalog,
        )
    }
    val viewModel: SettingsViewModel = viewModel(factory = factory)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val themePreference = LocalThemePreference.current
    val scope = rememberCoroutineScope()
    var confirmResetNotInterested by remember { mutableStateOf(false) }
    val notInterestedDone = stringResource(R.string.ui_settings_reset_not_interested_done)
    val notInterestedFailed = stringResource(R.string.ui_settings_reset_not_interested_failed)
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            viewModel.setDownloadFolder(uri.toString(), DownloadFiles.folderName(context, uri))
        }
    }

    SettingsScreenContent(
        state = state,
        themeMode = themePreference.mode,
        onThemeModeChange = themePreference.onModeChange,
        onAutoplayChange = viewModel::setAutoplayNext,
        onAutoFullscreenChange = viewModel::setAutoFullscreen,
        onDownloadQualityChange = viewModel::setDownloadQuality,
        onWifiOnlyDownloadsChange = viewModel::setWifiOnlyDownloads,
        onChooseDownloadFolder = { folderPicker.launch(null) },
        onResetDownloadFolder = viewModel::clearDownloadFolder,
        onDefaultAudioChange = viewModel::setDefaultAudio,
        onPreferredAudioChange = viewModel::setPreferredAudioLanguages,
        onResetNotInterested = { confirmResetNotInterested = true },
        onSyncNow = viewModel::syncNow,
        onSyncHindi = viewModel::syncHindiNow,
        onSyncMovieLink = viewModel::syncMovieLinkNow,
        onOpenDrawer = onOpenDrawer,
        onOpenChangelog = {
            viewModel.markChangelogSeen()
            onOpenChangelog()
        },
        onOpenSupport = onOpenSupport,
        onOpenProviders = onOpenProviders,
        modifier = modifier,
    )

    // Lives here rather than in the ViewModel: the "Not interested" list is YouTube-owned storage,
    // so clearing it is a one-off suspend call through the same singleton `animo_ui` DataStore.
    if (confirmResetNotInterested) {
        AlertDialog(
            onDismissRequest = { confirmResetNotInterested = false },
            title = { Text(stringResource(R.string.ui_settings_reset_not_interested_title)) },
            text = { Text(stringResource(R.string.ui_settings_reset_not_interested_confirm_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmResetNotInterested = false
                        scope.launch {
                            val cleared = try {
                                YoutubePreferences(context).clearIgnored()
                                true
                            } catch (cancellation: CancellationException) {
                                throw cancellation
                            } catch (_: Throwable) {
                                false
                            }
                            Toast.makeText(
                                context,
                                if (cleared) notInterestedDone else notInterestedFailed,
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                ) {
                    Text(stringResource(R.string.ui_settings_reset_not_interested_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmResetNotInterested = false }) {
                    Text(stringResource(R.string.ui_downloads_cancel))
                }
            },
        )
    }
}

/**
 * Bridges the app's MovieLink syncer to the settings port. `null` means "this build has no
 * MovieLink source" — the screen then hides the block instead of offering a dead button. The lookup
 * lives here and nowhere else, so an unregistered syncer can only blank this one block.
 */
private fun movieLinkCatalogOrNull(): MovieLinkCatalog? {
    val syncer = runCatching { ServiceLocator.movieLinkSyncer }.getOrNull() ?: return null
    return object : MovieLinkCatalog {
        override suspend fun sync(
            force: Boolean,
            onProgress: suspend (done: Int, total: Int) -> Unit,
        ): Result<Int> = syncer.sync(force, onProgress)

        override suspend fun count(): Int = ServiceLocator.movieLinkCount()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreenContent(
    state: SettingsUiState,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    onAutoplayChange: (Boolean) -> Unit,
    onDefaultAudioChange: (AudioTrack) -> Unit,
    onPreferredAudioChange: (List<String>) -> Unit = {},
    onAutoFullscreenChange: (Boolean) -> Unit = {},
    onDownloadQualityChange: (DownloadQuality) -> Unit = {},
    onWifiOnlyDownloadsChange: (Boolean) -> Unit = {},
    onChooseDownloadFolder: () -> Unit = {},
    onResetDownloadFolder: () -> Unit = {},
    onResetNotInterested: () -> Unit = {},
    onSyncNow: () -> Unit,
    onSyncHindi: () -> Unit,
    onSyncMovieLink: () -> Unit,
    onOpenDrawer: () -> Unit,
    onOpenChangelog: () -> Unit,
    onOpenSupport: () -> Unit = {},
    onOpenProviders: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            AnimoTopBar(
                title = stringResource(R.string.ui_settings_title),
                onOpenDrawer = onOpenDrawer,
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "playback") {
                PlaybackSection(
                    autoplayNext = state.autoplayNext,
                    defaultAudio = state.defaultAudio,
                    preferredAudioLanguages = state.preferredAudioLanguages,
                    onAutoplayChange = onAutoplayChange,
                    onDefaultAudioChange = onDefaultAudioChange,
                    onPreferredAudioChange = onPreferredAudioChange,
                    autoFullscreen = state.autoFullscreen,
                    onAutoFullscreenChange = onAutoFullscreenChange,
                    downloadQuality = state.downloadQuality,
                    onDownloadQualityChange = onDownloadQualityChange,
                    wifiOnlyDownloads = state.wifiOnlyDownloads,
                    onWifiOnlyDownloadsChange = onWifiOnlyDownloadsChange,
                    downloadFolderUri = state.downloadFolderUri,
                    downloadFolderName = state.downloadFolderName,
                    onChooseDownloadFolder = onChooseDownloadFolder,
                    onResetDownloadFolder = onResetDownloadFolder,
                    onResetNotInterested = onResetNotInterested,
                )
            }
            item(key = "appearance") {
                AppearanceSection(themeMode = themeMode, onThemeModeChange = onThemeModeChange)
            }
            item(key = "catalogue") {
                CatalogueSection(
                    state = state,
                    onSyncNow = onSyncNow,
                    onSyncHindi = onSyncHindi,
                    onSyncMovieLink = onSyncMovieLink,
                    onOpenProviders = onOpenProviders,
                )
            }
            item(key = "about") {
                AboutSection(
                    changelogUnseen = Changelog.isUnseen(state.changelogSeenVersion),
                    onOpenChangelog = onOpenChangelog,
                    onOpenSupport = onOpenSupport,
                )
            }
        }
    }
}

@Composable
private fun SettingsSection(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.large)
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(horizontal = 16.dp, vertical = 4.dp),
            content = content,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppearanceSection(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
) {
    SettingsSection(title = stringResource(R.string.ui_settings_appearance)) {
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
        ) {
            val modes = ThemeMode.entries
            modes.forEachIndexed { index, mode ->
                SegmentedButton(
                    selected = themeMode == mode,
                    onClick = { onThemeModeChange(mode) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = modes.size),
                    label = { Text(text = stringResource(mode.labelRes()), maxLines = 1) },
                )
            }
        }

        val preference = com.animo.app.ui.theme.LocalThemePreference.current
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.ui_settings_accent),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        AccentSwatches(selected = preference.accent, onSelect = preference.onAccentChange)
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.small)
                .clickable { preference.onAmoledChange(!preference.amoled) }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.ui_settings_amoled),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.ui_settings_amoled_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            androidx.compose.material3.Switch(
                checked = preference.amoled,
                onCheckedChange = preference.onAmoledChange,
            )
        }
    }
}

/** One round swatch per accent; the picked one grows a ring and a check, both animated. */
@Composable
private fun AccentSwatches(
    selected: com.animo.app.ui.theme.AccentPalette,
    onSelect: (com.animo.app.ui.theme.AccentPalette) -> Unit,
) {
    val dark = com.animo.app.ui.theme.LocalIsDarkTheme.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        com.animo.app.ui.theme.AccentPalette.entries.forEach { accent ->
            val active = accent == selected
            val ring by androidx.compose.animation.core.animateDpAsState(
                targetValue = if (active) 3.dp else 0.dp,
                animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.6f),
                label = "swatch-ring",
            )
            val color = if (dark) accent.dark else accent.light
            val label = stringResource(accent.labelRes)
            Column(
                modifier = Modifier
                    .clip(MaterialTheme.shapes.small)
                    .clickable(onClickLabel = label) { onSelect(accent) }
                    .padding(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(androidx.compose.foundation.shape.CircleShape)
                        .border(ring, MaterialTheme.colorScheme.onSurface, androidx.compose.foundation.shape.CircleShape)
                        .padding(ring + 2.dp)
                        .clip(androidx.compose.foundation.shape.CircleShape)
                        .background(color),
                    contentAlignment = Alignment.Center,
                ) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = active,
                        enter = androidx.compose.animation.scaleIn() + androidx.compose.animation.fadeIn(),
                        exit = androidx.compose.animation.scaleOut() + androidx.compose.animation.fadeOut(),
                    ) {
                        Icon(
                            imageVector = androidx.compose.material.icons.Icons.Rounded.Check,
                            contentDescription = null,
                            tint = if (dark) accent.onDark else androidx.compose.ui.graphics.Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun CatalogueSection(
    state: SettingsUiState,
    onSyncNow: () -> Unit,
    onSyncHindi: () -> Unit,
    onSyncMovieLink: () -> Unit,
    onOpenProviders: () -> Unit = {},
) {
    SettingsSection(title = stringResource(R.string.ui_settings_library_data)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingsStat(
                label = stringResource(R.string.ui_settings_total_titles),
                value = formatCount(state.catalogueSize),
                modifier = Modifier.weight(1f),
            )
            SettingsStat(
                label = stringResource(R.string.ui_settings_storage_short),
                value = formatBytes(state.catalogueBytes),
                modifier = Modifier.weight(1f),
            )
            SettingsStat(
                label = stringResource(R.string.ui_settings_last_sync),
                value = formatSyncTime(state.lastSyncEpoch)
                    ?: stringResource(R.string.ui_settings_never_synced),
                secondary = formatSyncAge(state.lastSyncEpoch),
                modifier = Modifier.weight(1.3f),
            )
        }

        Button(
            onClick = onSyncNow,
            enabled = !state.isSyncing,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (state.isSyncing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    color = MaterialTheme.colorScheme.onPrimary,
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = stringResource(
                    if (state.isSyncing) R.string.ui_settings_syncing else R.string.ui_settings_sync_now,
                ),
            )
        }

        if (state.isSyncing && state.sync.total > 0) {
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { state.progressFraction },
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(
                    if (state.sync.state == SyncState.THROTTLED) {
                        R.string.ui_sync_throttled_progress
                    } else {
                        R.string.ui_sync_progress
                    },
                    state.sync.done,
                    state.sync.total,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (state.syncMessage != null) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.ui_settings_sync_failed, state.syncMessage),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        // Hindi is a separate catalogue with its own provider and budget, so it gets its own count,
        // its own button and its own progress. Hidden entirely when the build has no Hindi source.
        if (state.hindiAvailable) {
            Spacer(Modifier.height(8.dp))
            SettingsDivider()
            SettingsSourceRow(
                label = stringResource(R.string.ui_settings_hindi_titles),
                count = state.hindiCount,
                syncing = state.hindiSyncing,
                syncDescription = stringResource(
                    if (state.hindiSyncing) {
                        R.string.ui_settings_hindi_syncing
                    } else {
                        R.string.ui_settings_hindi_sync
                    },
                ),
                onSync = onSyncHindi,
            )

            // Shown for the whole run, not only once a page lands: a sync that is still waiting for
            // its first answer is exactly when the viewer needs to see that something is happening.
            // With no total yet the bar is indeterminate and the counter is omitted.
            if (state.hindiSyncing) {
                if (state.hindiTotal > 0) {
                    LinearProgressIndicator(
                        progress = { state.hindiProgressFraction },
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(
                            R.string.ui_settings_hindi_progress,
                            state.hindiDone,
                            state.hindiTotal,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                    )
                }
                Spacer(Modifier.height(8.dp))
            }

            state.hindiResultCount?.let { count ->
                Text(
                    text = stringResource(R.string.ui_settings_hindi_result, count),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }

            state.hindiMessage?.let { message ->
                Text(
                    text = stringResource(R.string.ui_settings_hindi_failed, message),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
        }

        // MovieLink is a third catalogue in the same table, so it gets a row like Hindi rather than
        // a card of its own: count, one force-sync button, progress, failure. Its `syncing` flag is
        // its own, so neither extra source disables the other's button.
        if (state.movieLinkAvailable) {
            if (!state.hindiAvailable) Spacer(Modifier.height(8.dp))
            SettingsDivider()
            SettingsSourceRow(
                label = stringResource(R.string.ui_settings_movielink_count),
                count = state.movieLinkCount,
                syncing = state.movieLinkSyncing,
                syncDescription = stringResource(
                    if (state.movieLinkSyncing) {
                        R.string.ui_settings_movielink_syncing
                    } else {
                        R.string.ui_settings_movielink_sync
                    },
                ),
                onSync = onSyncMovieLink,
            )

            if (state.movieLinkSyncing) {
                if (state.movieLinkTotal > 0) {
                    LinearProgressIndicator(
                        progress = { state.movieLinkProgressFraction },
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        // Same "done / total" shape as the Hindi line above: identical rendering, so
                        // it shares the format string instead of adding a duplicate resource.
                        text = stringResource(
                            R.string.ui_settings_hindi_progress,
                            state.movieLinkDone,
                            state.movieLinkTotal,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                    )
                }
                Spacer(Modifier.height(8.dp))
            }

            state.movieLinkMessage?.let { message ->
                Text(
                    // The failure string is only the message: the exception already names what
                    // failed, so there is no prefix here to repeat.
                    text = stringResource(R.string.ui_settings_movielink_failed, message),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
        }

        // Last row of the block, after every sync row: this is where all of the above is actually
        // configured per source, so it reads as the block's door rather than a fourth catalogue.
        if (!state.hindiAvailable && !state.movieLinkAvailable) Spacer(Modifier.height(8.dp))
        SettingsDivider()
        SettingsLinkRow(
            label = "Providers",
            subtitle = "Auto and manual sync per source",
            onClick = onOpenProviders,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun PlaybackSection(
    autoplayNext: Boolean,
    defaultAudio: AudioTrack,
    onAutoplayChange: (Boolean) -> Unit,
    onDefaultAudioChange: (AudioTrack) -> Unit,
    preferredAudioLanguages: List<String> = emptyList(),
    onPreferredAudioChange: (List<String>) -> Unit = {},
    autoFullscreen: Boolean = false,
    onAutoFullscreenChange: (Boolean) -> Unit = {},
    downloadQuality: DownloadQuality = DownloadQuality.HD,
    onDownloadQualityChange: (DownloadQuality) -> Unit = {},
    wifiOnlyDownloads: Boolean = false,
    onWifiOnlyDownloadsChange: (Boolean) -> Unit = {},
    downloadFolderUri: String? = null,
    downloadFolderName: String = "",
    onChooseDownloadFolder: () -> Unit = {},
    onResetDownloadFolder: () -> Unit = {},
    onResetNotInterested: () -> Unit = {},
) {
    SettingsSection(title = stringResource(R.string.ui_settings_playback)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.ui_settings_auto_fullscreen),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.ui_settings_auto_fullscreen_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(checked = autoFullscreen, onCheckedChange = onAutoFullscreenChange)
        }

        SettingsDivider()

        Column(Modifier.padding(vertical = 8.dp)) {
            Text(
                text = stringResource(R.string.ui_settings_download_quality),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.ui_settings_download_quality_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                val options = DownloadQuality.entries
                options.forEachIndexed { index, quality ->
                    SegmentedButton(
                        selected = downloadQuality == quality,
                        onClick = { onDownloadQualityChange(quality) },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                        label = {
                            Text(
                                stringResource(
                                    if (quality == DownloadQuality.HD) {
                                        R.string.ui_download_quality_hd
                                    } else {
                                        R.string.ui_download_quality_highest
                                    },
                                ),
                            )
                        },
                    )
                }
            }
        }

        SettingsDivider()

        Column(Modifier.padding(vertical = 8.dp)) {
            Text(
                text = stringResource(R.string.ui_settings_download_folder),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.ui_settings_download_folder_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (downloadFolderUri == null) {
                        stringResource(R.string.ui_download_folder_default)
                    } else {
                        downloadFolderName.ifBlank { stringResource(R.string.ui_download_folder_choose) }
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onChooseDownloadFolder) {
                    Text(stringResource(R.string.ui_download_folder_choose))
                }
                if (downloadFolderUri != null) {
                    TextButton(onClick = onResetDownloadFolder) {
                        Text(stringResource(R.string.ui_download_folder_reset))
                    }
                }
            }
        }

        SettingsDivider()

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.ui_settings_wifi_only_downloads),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.ui_settings_wifi_only_downloads_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(checked = wifiOnlyDownloads, onCheckedChange = onWifiOnlyDownloadsChange)
        }

        SettingsDivider()

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.ui_settings_autoplay),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.ui_settings_autoplay_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(checked = autoplayNext, onCheckedChange = onAutoplayChange)
        }

        SettingsDivider()

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.ui_settings_default_audio),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            SingleChoiceSegmentedButtonRow(modifier = Modifier.width(176.dp)) {
                val tracks = AudioTrack.entries
                tracks.forEachIndexed { index, audio ->
                    SegmentedButton(
                        selected = defaultAudio == audio,
                        onClick = { onDefaultAudioChange(audio) },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = tracks.size),
                        label = {
                            Text(
                                text = stringResource(
                                    if (audio == AudioTrack.SUB) R.string.label_sub else R.string.label_dub,
                                ),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        },
                    )
                }
            }
        }

        SettingsDivider()

        Column(Modifier.padding(vertical = 8.dp)) {
            Text(
                text = stringResource(R.string.ui_settings_audio_priority),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.ui_settings_audio_priority_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                AudioLanguageChain.options.forEach { option ->
                    val index = preferredAudioLanguages.indexOf(option.code)
                    FilterChip(
                        selected = index >= 0,
                        onClick = {
                            val next = if (index >= 0) {
                                preferredAudioLanguages - option.code
                            } else {
                                preferredAudioLanguages + option.code
                            }
                            onPreferredAudioChange(next)
                        },
                        label = {
                            Text(
                                if (index >= 0) "${index + 1}. ${option.label}" else option.label,
                            )
                        },
                    )
                }
            }
            if (preferredAudioLanguages.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(
                            R.string.ui_settings_audio_priority_current,
                            preferredAudioLanguages.joinToString(" → ") { AudioLanguageChain.label(it) },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { onPreferredAudioChange(emptyList()) }) {
                        Text(stringResource(R.string.ui_settings_audio_priority_reset))
                    }
                }
            }
        }

        SettingsDivider()

        // YouTube has no settings block of its own here, so its one reset lives at the end of the
        // playback block next to the other persisted preferences. The confirmation lives in
        // SettingsScreen, which has the context the YouTube store needs.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.ui_settings_reset_not_interested),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.ui_settings_reset_not_interested_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            TextButton(onClick = onResetNotInterested) {
                Text(stringResource(R.string.ui_settings_reset_not_interested_action))
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun AboutSection(
    changelogUnseen: Boolean,
    onOpenChangelog: () -> Unit,
    onOpenSupport: () -> Unit = {},
) {
    SettingsSection(title = stringResource(R.string.ui_settings_about)) {
        SettingsActionRow(
            label = stringResource(R.string.ui_settings_whats_new),
            badge = if (changelogUnseen) stringResource(R.string.ui_settings_badge_new) else null,
            onClick = onOpenChangelog,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        SettingsActionRow(
            label = stringResource(R.string.ui_support_title),
            value = stringResource(R.string.ui_support_settings_value),
            onClick = onOpenSupport,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        SettingsValueRow(
            label = stringResource(R.string.ui_settings_version),
            value = BuildConfig.VERSION_NAME,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        SettingsValueRow(
            label = stringResource(R.string.ui_settings_data_source),
            value = stringResource(R.string.ui_settings_data_source_value),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.ui_settings_disclaimer),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Start,
        )
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(
        thickness = 1.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
    )
}

/** One column of the library summary. */
@Composable
private fun SettingsStat(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    secondary: String? = null,
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (secondary != null) {
            Text(
                text = secondary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** An extra catalogue source: name, title count and its own small sync button. */
@Composable
private fun SettingsSourceRow(
    label: String,
    count: Int,
    syncing: Boolean,
    syncDescription: String,
    onSync: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = formatCount(count),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(4.dp))
        TextButton(
            onClick = onSync,
            enabled = !syncing,
            modifier = Modifier.semantics { contentDescription = syncDescription },
        ) {
            if (syncing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    color = MaterialTheme.colorScheme.primary,
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(stringResource(R.string.ui_settings_source_sync))
        }
    }
}

/**
 * A tappable settings row. [badge] renders a small accent pill before the chevron — used for "New"
 * on the release-notes row, so the changelog shows up on its own instead of needing a launch dialog.
 */
@Composable
private fun SettingsActionRow(
    label: String,
    onClick: () -> Unit,
    value: String? = null,
    badge: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (badge != null) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.width(8.dp))
        }
        if (value != null) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(4.dp))
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * A tappable row with a subtitle — the label/subtitle stack from the Appearance block, plus the
 * chevron from [SettingsActionRow]. Used where the value column would have to hold a sentence.
 */
@Composable
private fun SettingsLinkRow(
    label: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun SettingsValueRow(label: String, value: String, secondary: String? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (secondary != null) {
                Text(
                    text = secondary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * "Today, 14:45" / "Yesterday, 14:45" / a localised medium date ("12 Nov 2026"). The relative day
 * names are resources so translators keep the comma and the word order; the clock format comes from
 * the locale, not from a hardcoded pattern. `null` = never synced.
 *
 * `java.time` is available at minSdk 24: core library desugaring is enabled in `app/build.gradle.kts`.
 */
@Composable
private fun formatSyncTime(epochMs: Long?): String? {
    if (epochMs == null) return null
    val locale = Locale.getDefault()
    val zone = ZoneId.systemDefault()
    val syncedAt = Instant.ofEpochMilli(epochMs).atZone(zone)
    val clock = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)
    val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
    val time = clock.format(syncedAt)
    val today = LocalDate.now(zone)
    return when (syncedAt.toLocalDate()) {
        today -> stringResource(R.string.ui_settings_last_sync_today, time)
        today.minusDays(1) -> stringResource(R.string.ui_settings_last_sync_yesterday, time)
        // Also the future case: a backwards clock must not print "Today" for another date.
        else -> date.format(syncedAt)
    }
}

private const val MINUTE_MS = 60_000L

/** One week — past this the relative hint stops adding information over the exact date. */
private const val SYNC_HINT_WINDOW_MS = 7 * 24 * 60 * MINUTE_MS

/**
 * Cheap one-shot "3 hours ago" hint. Deliberately computed at composition instead of from a ticking
 * timer: a stale hint is harmless next to the exact time, a woken-up screen every minute is not.
 * Suppressed beyond a week, where it would only repeat the date already shown as the value.
 */
@Composable
private fun formatSyncAge(epochMs: Long?): String? {
    if (epochMs == null) return null
    val now = System.currentTimeMillis()
    val age = now - epochMs
    if (age < 0L || age > SYNC_HINT_WINDOW_MS) return null
    if (age < MINUTE_MS) return stringResource(R.string.ui_settings_sync_just_now)
    return DateUtils.getRelativeTimeSpanString(epochMs, now, MINUTE_MS).toString()
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000L -> String.format(Locale.US, "%.1f GB", bytes / 1_000_000_000.0)
    bytes >= 1_000_000L -> String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)
    bytes >= 1_000L -> String.format(Locale.US, "%.0f KB", bytes / 1_000.0)
    else -> "$bytes B"
}

// ---------------------------------------------------------------------------- preview

/** Container-free: the catalogue block (including the Hindi and MovieLink rows) is driven by a plain state value. */
@OptIn(ExperimentalMaterial3Api::class)
@Preview(
    name = "Settings · Hindi catalogue",
    showBackground = true,
    backgroundColor = 0xFF0D1113,
    widthDp = 390,
    heightDp = 900,
)
@Composable
private fun SettingsHindiPreview() {
    AnimoTheme {
        SettingsScreenContent(
            state = SettingsUiState(
                catalogueSize = 9_404,
                catalogueBytes = 128_000_000L,
                // Old timestamp on purpose: exercises the absolute-date branch of "Last sync".
                lastSyncEpoch = 1_700_000_000_000L,
                hindiAvailable = true,
                hindiCount = 412,
                hindiResultCount = 412,
                movieLinkAvailable = true,
                movieLinkCount = 1_204,
            ),
            themeMode = ThemeMode.DARK,
            onThemeModeChange = {},
            onAutoplayChange = {},
            onDefaultAudioChange = {},
            onSyncNow = {},
            onSyncHindi = {},
            onSyncMovieLink = {},
            onOpenDrawer = {},
            onOpenChangelog = {},
        )
    }
}

/** The other "Last sync" branch: a sync a few hours old shows "Today, HH:mm" + a relative hint. */
@OptIn(ExperimentalMaterial3Api::class)
@Preview(
    name = "Settings · last sync today",
    showBackground = true,
    backgroundColor = 0xFF0D1113,
    widthDp = 390,
    heightDp = 320,
)
@Composable
private fun SettingsLastSyncTodayPreview() {
    AnimoTheme {
        SettingsScreenContent(
            state = SettingsUiState(
                catalogueSize = 9_404,
                catalogueBytes = 128_000_000L,
                lastSyncEpoch = System.currentTimeMillis() - 3 * 60 * 60 * 1_000L,
                hindiAvailable = true,
                hindiCount = 2_975,
            ),
            themeMode = ThemeMode.DARK,
            onThemeModeChange = {},
            onAutoplayChange = {},
            onDefaultAudioChange = {},
            onSyncNow = {},
            onSyncHindi = {},
            onSyncMovieLink = {},
            onOpenDrawer = {},
            onOpenChangelog = {},
        )
    }
}

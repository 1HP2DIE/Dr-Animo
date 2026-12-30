package com.animo.app.ui.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.VolunteerActivism
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.animo.app.R
import com.animo.app.domain.model.SyncProgress
import com.animo.app.domain.model.SyncState
import com.animo.app.ui.Routes
import com.animo.app.ui.common.BrandAvatar
import com.animo.app.ui.theme.AnimoTheme
import com.animo.app.ui.theme.ThemeMode
import com.animo.app.ui.theme.labelRes

private val DrawerWidth = 316.dp

/**
 * Modal drawer: identity header, the destinations the bottom bar does not cover, app actions and
 * the theme switch.
 */
@Composable
fun AnimoDrawer(
    catalogueSize: Int,
    sync: SyncProgress,
    currentRoute: String?,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    onNavigate: (String) -> Unit,
    onSyncNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ModalDrawerSheet(modifier = modifier.width(DrawerWidth)) {
        AnimoDrawerContent(
            catalogueSize = catalogueSize,
            sync = sync,
            currentRoute = currentRoute,
            themeMode = themeMode,
            onThemeModeChange = onThemeModeChange,
            onNavigate = onNavigate,
            onSyncNow = onSyncNow,
        )
    }
}

@Composable
fun AnimoDrawerContent(
    catalogueSize: Int,
    sync: SyncProgress,
    currentRoute: String?,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    onNavigate: (String) -> Unit,
    onSyncNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val syncing = sync.state == SyncState.RUNNING || sync.state == SyncState.THROTTLED

    Column(
        modifier = modifier
            .fillMaxHeight()
            .padding(horizontal = 12.dp),
    ) {
        DrawerHeader(
            catalogueSize = catalogueSize,
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 20.dp, bottom = 16.dp),
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
        ) {
            val home = Destinations.home
            val homeSelected = currentRoute == home.matchRoute
            DrawerItem(
                icon = if (homeSelected) home.selectedIcon else home.icon,
                label = stringResource(home.labelRes),
                selected = homeSelected,
                onClick = { onNavigate(home.route) },
            )
            DrawerItem(
                icon = Icons.Outlined.Download,
                label = stringResource(R.string.ui_downloads_title),
                selected = currentRoute == Routes.DOWNLOADS,
                onClick = { onNavigate(Routes.DOWNLOADS) },
            )
            DrawerItem(
                icon = Icons.Outlined.Language,
                label = stringResource(R.string.ui_drawer_hindi_dubs),
                selected = false,
                onClick = { onNavigate(Routes.browse(hindi = true)) },
            )
            val youtube = Destinations.youtube
            val youtubeSelected = currentRoute == youtube.matchRoute
            DrawerItem(
                icon = if (youtubeSelected) youtube.selectedIcon else youtube.icon,
                label = stringResource(youtube.labelRes),
                selected = youtubeSelected,
                onClick = { onNavigate(youtube.route) },
            )

            DrawerDivider()

            DrawerItem(
                icon = Icons.Outlined.Sync,
                label = stringResource(R.string.ui_drawer_sync_now),
                selected = false,
                onClick = onSyncNow,
                trailing = { SyncProgressLabel(syncing = syncing, sync = sync) },
            )
            DrawerItem(
                icon = Icons.Outlined.Settings,
                label = stringResource(R.string.ui_settings_title),
                selected = currentRoute == Routes.SETTINGS,
                onClick = { onNavigate(Routes.SETTINGS) },
            )
            DrawerItem(
                // A heart here would read as "Favourites"; giving is a different thing.
                icon = Icons.Outlined.VolunteerActivism,
                label = stringResource(R.string.ui_support_title),
                selected = currentRoute == Routes.SUPPORT,
                onClick = { onNavigate(Routes.SUPPORT) },
            )
            DrawerItem(
                icon = Icons.Outlined.Info,
                label = stringResource(R.string.ui_drawer_about),
                selected = currentRoute == Routes.CHANGELOG,
                onClick = { onNavigate(Routes.CHANGELOG) },
            )
        }

        DrawerThemeFooter(
            themeMode = themeMode,
            onThemeModeChange = onThemeModeChange,
        )
    }
}

@Composable
private fun SyncProgressLabel(syncing: Boolean, sync: SyncProgress) {
    if (!syncing || sync.total <= 0) return
    Text(
        text = stringResource(R.string.ui_drawer_sync_progress, sync.done, sync.total),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun DrawerHeader(catalogueSize: Int, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BrandAvatar(size = 56.dp)
        Column {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleLarge,
                color = colors.onSurface,
            )
            Text(
                text = stringResource(R.string.ui_drawer_titles, formatCount(catalogueSize)),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DrawerThemeFooter(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 16.dp),
    ) {
        HorizontalDivider(
            thickness = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f),
        )
        Spacer(Modifier.height(12.dp))
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            val modes = ThemeMode.entries
            modes.forEachIndexed { index, mode ->
                SegmentedButton(
                    selected = mode == themeMode,
                    onClick = { onThemeModeChange(mode) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = modes.size),
                    label = {
                        Text(
                            text = stringResource(mode.labelRes()),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun DrawerDivider() {
    HorizontalDivider(
        thickness = 1.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
    )
}

@Preview(name = "Drawer dark", showBackground = true, backgroundColor = 0xFF0D1113, widthDp = 316, heightDp = 720)
@Composable
private fun AnimoDrawerDarkPreview() {
    AnimoTheme {
        AnimoDrawer(
            catalogueSize = 1942,
            sync = SyncProgress(done = 0, total = 0, state = SyncState.IDLE),
            currentRoute = Routes.HOME,
            themeMode = ThemeMode.DARK,
            onThemeModeChange = {},
            onNavigate = {},
            onSyncNow = {},
        )
    }
}

@Preview(name = "Drawer light", showBackground = true, backgroundColor = 0xFFF4F6F5, widthDp = 316, heightDp = 720)
@Composable
private fun AnimoDrawerLightPreview() {
    AnimoTheme(darkTheme = false) {
        AnimoDrawer(
            catalogueSize = 1942,
            sync = SyncProgress(done = 12, total = 95, state = SyncState.RUNNING),
            currentRoute = Routes.LIBRARY,
            themeMode = ThemeMode.SYSTEM,
            onThemeModeChange = {},
            onNavigate = {},
            onSyncNow = {},
        )
    }
}

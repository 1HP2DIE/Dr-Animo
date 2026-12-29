package com.animo.app.ui.youtube

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Subscriptions
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.animo.app.R

/** The hub's own bottom bar, styled like the app's [com.animo.app.ui.shell.AnimoBottomBar]. */
@Composable
internal fun YoutubeHubBar(
    selected: YoutubeTab,
    onSelect: (YoutubeTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.surfaceContainer),
    ) {
        HorizontalDivider(
            thickness = 1.dp,
            color = colors.outlineVariant.copy(alpha = 0.8f),
        )
        NavigationBar(
            containerColor = colors.surfaceContainer,
            tonalElevation = 0.dp,
        ) {
            YoutubeTab.entries.forEach { tab ->
                val on = tab == selected
                val (icon, selectedIcon, label) = when (tab) {
                    YoutubeTab.HOME -> Triple(
                        Icons.Outlined.Home,
                        Icons.Rounded.Home,
                        R.string.ui_youtube_tab_home,
                    )
                    YoutubeTab.VIDEOS -> Triple(
                        Icons.Outlined.PlayCircle,
                        Icons.Rounded.PlayCircle,
                        R.string.ui_youtube_tab_videos,
                    )
                    YoutubeTab.MUSIC -> Triple(
                        Icons.Outlined.MusicNote,
                        Icons.Rounded.MusicNote,
                        R.string.ui_youtube_tab_music,
                    )
                    YoutubeTab.SUBS -> Triple(
                        Icons.Outlined.Subscriptions,
                        Icons.Rounded.Subscriptions,
                        R.string.ui_youtube_tab_subs,
                    )
                    YoutubeTab.LOVE -> Triple(
                        Icons.Outlined.FavoriteBorder,
                        Icons.Rounded.Favorite,
                        R.string.ui_youtube_tab_love,
                    )
                }
                NavigationBarItem(
                    selected = on,
                    onClick = { onSelect(tab) },
                    icon = { Icon(if (on) selectedIcon else icon, contentDescription = null) },
                    label = { Text(text = stringResource(label), maxLines = 1) },
                    alwaysShowLabel = true,
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = colors.primary,
                        selectedTextColor = colors.primary,
                        indicatorColor = colors.primary.copy(alpha = 0.16f),
                        unselectedIconColor = colors.onSurfaceVariant,
                        unselectedTextColor = colors.onSurfaceVariant,
                    ),
                )
            }
        }
    }
}

package com.animo.app.ui.common

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.animo.app.R

/**
 * Top bar shown while a list is in multi-select mode: close, "N selected", Select all / Deselect
 * all and a remove button. Shared by Library, Favourites and the YouTube history page so the
 * controls sit in the same place everywhere.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListSelectionBar(
    count: Int,
    allSelected: Boolean,
    onCancel: () -> Unit,
    onToggleAll: () -> Unit,
    onRemove: () -> Unit,
    removeEnabled: Boolean = count > 0,
    extraActions: @Composable RowScope.() -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    TopAppBar(
        title = {
            Text(
                text = stringResource(R.string.lists_selected_count, count),
                style = MaterialTheme.typography.titleLarge,
            )
        },
        navigationIcon = {
            IconButton(onClick = onCancel) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.ui_detail_selection_cancel),
                    tint = colors.onSurfaceVariant,
                )
            }
        },
        actions = {
            TextButton(onClick = onToggleAll) {
                Text(
                    text = stringResource(
                        if (allSelected) R.string.lists_deselect_all else R.string.lists_select_all,
                    ),
                )
            }
            extraActions()
            IconButton(onClick = onRemove, enabled = removeEnabled) {
                Icon(
                    imageVector = Icons.Rounded.Delete,
                    contentDescription = stringResource(R.string.lists_remove_selected),
                    tint = colors.onSurfaceVariant,
                )
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = Color.Transparent,
            titleContentColor = colors.onSurface,
        ),
    )
}

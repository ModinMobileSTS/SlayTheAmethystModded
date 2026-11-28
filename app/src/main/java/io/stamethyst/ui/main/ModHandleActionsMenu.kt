package io.stamethyst.ui.main

import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import io.stamethyst.R

@Composable
internal fun ModHandleActionsMenu(
    expanded: Boolean,
    moveEnabled: Boolean,
    deleteEnabled: Boolean,
    onDismiss: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.main_batch_action_move)) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_move_folder), null) },
            enabled = moveEnabled,
            onClick = onMove,
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.main_mod_delete), color = MaterialTheme.colorScheme.error) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_delete), null, tint = MaterialTheme.colorScheme.error) },
            enabled = deleteEnabled,
            onClick = onDelete,
        )
    }
}

/** The release that finishes a drag/long press must never turn into a menu click. */
internal fun isModHandleTap(
    durationMillis: Long,
    distance: Float,
    longPressTimeoutMillis: Long,
    touchSlop: Float,
): Boolean = durationMillis >= 0L && durationMillis < longPressTimeoutMillis &&
    distance.isFinite() && distance >= 0f && distance < touchSlop

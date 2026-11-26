package io.stamethyst.ui.main

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.stamethyst.R
import io.stamethyst.backend.mods.LegacyModLibraryMigration
import io.stamethyst.ui.LauncherAlertDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun LegacyModMigrationAction(enabled: Boolean, onClick: () -> Unit) {
    val pulse = remember { Animatable(0f) }
    LaunchedEffect(enabled) {
        if (enabled) {
            // A finite cue respects the animation scale without drawing every frame indefinitely.
            repeat(2) {
                pulse.animateTo(1f, tween(310))
                pulse.animateTo(0f, tween(420))
            }
        } else {
            pulse.snapTo(0f)
        }
    }
    val colors = remember {
        Brush.linearGradient(listOf(Color(0xFF6327D7), Color(0xFFC02693), Color(0xFFFF9B49)))
    }
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp)) {
        Box(
            modifier = Modifier.size(36.dp)
                .graphicsLayer {
                    alpha = if (enabled) 1f else 0.4f
                    scaleX = 1f + pulse.value * 0.12f
                    scaleY = scaleX
                }
                .background(colors, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_mod_storage_migrate),
                contentDescription = stringResource(R.string.main_mod_migration_title),
                tint = Color.White,
                modifier = Modifier.size(21.dp),
            )
        }
    }
}

@Composable
internal fun LegacyModMigrationDialog(
    onDismiss: () -> Unit,
    onConfirm: (LegacyModLibraryMigration.Plan?) -> Unit,
    previewLoader: (suspend () -> LegacyModLibraryMigration.Plan)? = null,
) {
    val context = LocalContext.current.applicationContext
    var showDetails by rememberSaveable { mutableStateOf(false) }
    var requestedPreview by rememberSaveable { mutableStateOf(false) }
    var preview by remember { mutableStateOf<Result<LegacyModLibraryMigration.Plan>?>(null) }
    LaunchedEffect(showDetails) {
        if (showDetails && preview == null) {
            preview = try {
                Result.success(previewLoader?.invoke() ?: withContext(Dispatchers.IO) {
                    LegacyModLibraryMigration.preview(context)
                })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Result.failure(error)
            }
        }
    }
    if (showDetails) {
        LegacyMigrationDetailsDialog(preview) {
            if (preview?.isFailure == true) preview = null
            showDetails = false
        }
        return
    }
    LauncherAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.main_mod_migration_title), Modifier.weight(1f))
                IconButton(onClick = {
                    requestedPreview = true
                    showDetails = true
                }) {
                    Icon(
                        painter = painterResource(R.drawable.ic_info_outline),
                        contentDescription = stringResource(R.string.main_mod_migration_view_details),
                    )
                }
            }
        },
        text = { Text(stringResource(R.string.main_mod_migration_description)) },
        confirmButton = {
            TextButton(onClick = {
                val plan = preview?.getOrNull()
                if (requestedPreview && plan == null) showDetails = true else onConfirm(plan)
            }) {
                Text(stringResource(R.string.main_mod_migration_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}

@Composable
private fun LegacyMigrationDetailsDialog(
    preview: Result<LegacyModLibraryMigration.Plan>?,
    onBack: () -> Unit,
) {
    val files = preview?.getOrNull()?.files
    LauncherAlertDialog(
        onDismissRequest = onBack,
        scrollableText = false,
        title = { Text(stringResource(R.string.main_mod_migration_details_title)) },
        text = {
            when {
                preview == null -> CircularProgressIndicator(Modifier.size(28.dp))
                preview.isFailure -> Text(stringResource(R.string.main_mod_migration_preview_failed))
                files.isNullOrEmpty() -> Text(stringResource(R.string.main_mod_migration_empty))
                else -> LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(files, key = { it.source.absolutePath }) { file ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(file.source.name, style = MaterialTheme.typography.titleSmall)
                            MigrationPath(stringResource(R.string.main_mod_migration_source), file.source.absolutePath)
                            val destination = file.destination
                            if (destination != null) {
                                MigrationPath(stringResource(R.string.main_mod_migration_destination), destination.absolutePath)
                            } else {
                                Text(stringResource(R.string.main_mod_migration_keep_in_place))
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onBack) { Text(stringResource(R.string.common_content_desc_back)) }
        },
    )
}

@Composable
private fun MigrationPath(label: String, path: String) {
    Text(label, style = MaterialTheme.typography.labelMedium)
    SelectionContainer {
        Text(path, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
    }
}

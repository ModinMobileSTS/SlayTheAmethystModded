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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import io.stamethyst.backend.mods.WorkshopLegacyMigration
import io.stamethyst.backend.mods.WorkshopMigrationQueue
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
    queueOverride: WorkshopMigrationQueue? = null,
    entryLoader: (suspend () -> List<WorkshopLegacyMigration.Entry>)? = null,
) {
    val context = LocalContext.current.applicationContext
    val queue = remember(context, queueOverride) { queueOverride ?: WorkshopMigrationQueue.get(context) }
    val tasks by queue.tasks.collectAsState()
    var entries by remember { mutableStateOf<Result<List<WorkshopLegacyMigration.Entry>>?>(null) }
    val files = entries?.getOrNull().orEmpty()
    val rows = (files + tasks.values.filter { it.phase == WorkshopMigrationQueue.Phase.Succeeded }.map { it.entry })
        .distinctBy { it.id }
    val eligible = files.filter { it.skip == null && tasks[it.id]?.let { task ->
        task.active || task.phase == WorkshopMigrationQueue.Phase.Succeeded
    } != true }
    LaunchedEffect(Unit) {
        entries = try {
            Result.success(entryLoader?.invoke() ?: withContext(Dispatchers.IO) { WorkshopLegacyMigration.list(context) })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
    LauncherAlertDialog(
        onDismissRequest = onDismiss,
        scrollableText = false,
        title = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.main_mod_migration_title), Modifier.weight(1f))
                TextButton(enabled = eligible.isNotEmpty(), onClick = { queue.enqueue(eligible) }) {
                    Text(stringResource(R.string.main_mod_migration_all))
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.main_mod_migration_description, WorkshopMigrationQueue.PARALLELISM))
                when {
                    entries == null -> CircularProgressIndicator(Modifier.size(28.dp))
                    entries?.isFailure == true -> Text(stringResource(R.string.main_mod_migration_preview_failed))
                    rows.isEmpty() -> Text(stringResource(R.string.main_mod_migration_empty))
                    else -> LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(rows, key = { it.id }) { entry ->
                            MigrationCard(entry, tasks[entry.id], { queue.enqueue(listOf(entry)) }, { queue.cancel(entry.id) })
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_content_desc_back)) }
        },
    )
}

@Composable
private fun MigrationCard(
    entry: WorkshopLegacyMigration.Entry,
    task: WorkshopMigrationQueue.Task?,
    enqueue: () -> Unit,
    cancel: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(entry.title, style = MaterialTheme.typography.titleSmall)
            entry.workshop?.let { Text(stringResource(R.string.main_mod_migration_workshop_id, it.id.toString())) }
            entry.jars.forEach { MigrationPath(stringResource(R.string.main_mod_migration_source), it.absolutePath) }
            entry.destination?.let { MigrationPath(stringResource(R.string.main_mod_migration_destination), it.absolutePath) }
            val status = when (task?.phase) {
                WorkshopMigrationQueue.Phase.Queued -> R.string.main_mod_migration_queued
                WorkshopMigrationQueue.Phase.Downloading -> R.string.main_mod_migration_downloading
                WorkshopMigrationQueue.Phase.Preparing -> R.string.main_mod_migration_installing
                WorkshopMigrationQueue.Phase.Installing -> R.string.main_mod_migration_committing
                WorkshopMigrationQueue.Phase.Succeeded -> R.string.main_mod_migration_installed
                WorkshopMigrationQueue.Phase.Failed -> R.string.main_mod_migration_failed
                WorkshopMigrationQueue.Phase.Cancelled -> R.string.main_mod_migration_cancelled
                null -> when (entry.skip) {
                    WorkshopLegacyMigration.Skip.NoWorkshopId -> R.string.main_mod_migration_skip_no_id
                    WorkshopLegacyMigration.Skip.Ambiguous -> R.string.main_mod_migration_skip_ambiguous
                    WorkshopLegacyMigration.Skip.Ineligible -> R.string.main_mod_migration_skip_ineligible
                    WorkshopLegacyMigration.Skip.MissingFiles -> R.string.main_mod_migration_skip_missing
                    WorkshopLegacyMigration.Skip.Conflict -> R.string.main_mod_migration_skip_conflict
                    null -> null
                }
            }
            status?.let { Text(stringResource(it)) }
            task?.error?.takeIf(String::isNotBlank)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (task?.phase == WorkshopMigrationQueue.Phase.Downloading) {
                val progress = task.progress
                if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            }
            if (task?.cancellable == true) {
                TextButton(onClick = cancel) { Text(stringResource(android.R.string.cancel)) }
            } else if (entry.skip == null && task?.active != true && task?.phase != WorkshopMigrationQueue.Phase.Succeeded) {
                TextButton(onClick = enqueue) {
                    Text(stringResource(if (task == null) R.string.main_mod_migration_confirm else R.string.main_mod_migration_retry))
                }
            }
        }
    }
}

@Composable
private fun MigrationPath(label: String, path: String) {
    Text(label, style = MaterialTheme.typography.labelMedium)
    SelectionContainer {
        Text(path, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
    }
}

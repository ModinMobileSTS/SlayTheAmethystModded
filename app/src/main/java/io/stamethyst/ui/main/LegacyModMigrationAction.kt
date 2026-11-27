package io.stamethyst.ui.main

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.stamethyst.R
import io.stamethyst.backend.mods.WorkshopLegacyMigration
import io.stamethyst.backend.mods.WorkshopMigrationQueue
import io.stamethyst.ui.LauncherPanelDialog
import io.stamethyst.ui.workshop.WorkshopPreviewImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun LegacyModMigrationAction(
    enabled: Boolean,
    activeCount: Int = 0,
    onClick: () -> Unit,
) {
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
        Box(modifier = Modifier.size(44.dp), contentAlignment = Alignment.Center) {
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
            if (activeCount > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(999.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (activeCount > 99) "99+" else activeCount.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimary,
                        maxLines = 1,
                    )
                }
            }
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
    var entries by remember { mutableStateOf<Result<List<WorkshopLegacyMigration.Entry>>?>(null) }
    var expandedIds by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(Unit) {
        entries = try {
            Result.success(entryLoader?.invoke() ?: withContext(Dispatchers.IO) { WorkshopLegacyMigration.list(context) })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
    LauncherPanelDialog(onDismissRequest = onDismiss) {
        val tasks by queue.tasks.collectAsState()
        val activeTasks = tasks.values.filter { it.entry.skip == null && it.active }
        val succeededTasks = tasks.values.filter {
            it.entry.skip == null && it.phase == WorkshopMigrationQueue.Phase.Succeeded
        }
        val migratableFiles = entries?.getOrNull().orEmpty().filter { it.skip == null }
        val rows = (activeTasks.map { it.entry } + migratableFiles + succeededTasks.map { it.entry })
            .distinctBy { it.id }
        val eligible = migratableFiles.filter { entry ->
            tasks[entry.id]?.let { task ->
                task.active || task.phase == WorkshopMigrationQueue.Phase.Succeeded
            } != true
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp, top = 14.dp, end = 12.dp, bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.main_mod_migration_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Button(
                enabled = entries?.isSuccess == true && eligible.isNotEmpty(),
                onClick = { queue.enqueue(eligible) },
            ) {
                Text(stringResource(R.string.main_mod_migration_all))
            }
            IconButton(onClick = onDismiss) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = stringResource(R.string.common_action_close),
                )
            }
        }
        HorizontalDivider()
        Text(
            text = stringResource(R.string.main_mod_migration_description, WorkshopMigrationQueue.PARALLELISM),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 20.dp, top = 12.dp, end = 20.dp, bottom = 4.dp),
        )
        if (activeTasks.isNotEmpty()) {
            Text(
                text = stringResource(R.string.main_mod_migration_active_summary, activeTasks.size),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 20.dp, top = 4.dp, end = 20.dp, bottom = 4.dp),
            )
        }
        when {
            entries == null && activeTasks.isEmpty() -> Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(Modifier.size(28.dp))
            }
            entries?.isFailure == true && rows.isEmpty() -> Box(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.main_mod_migration_preview_failed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            rows.isEmpty() -> Box(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.main_mod_migration_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(rows, key = { it.id }) { entry ->
                    val expanded = entry.id in expandedIds
                    MigrationCard(
                        entry = entry,
                        task = tasks[entry.id],
                        expanded = expanded,
                        onToggleExpanded = {
                            expandedIds = if (expanded) expandedIds - entry.id else expandedIds + entry.id
                        },
                        enqueue = { queue.enqueue(listOf(entry)) },
                        cancel = { queue.cancel(entry.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun MigrationCard(
    entry: WorkshopLegacyMigration.Entry,
    task: WorkshopMigrationQueue.Task?,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    enqueue: () -> Unit,
    cancel: () -> Unit,
) {
    Card(
        onClick = onToggleExpanded,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WorkshopPreviewImage(
                    publishedFileId = entry.workshop?.id ?: 0uL,
                    url = entry.previewUrl,
                    localImagePath = entry.localPreviewImagePath,
                    useCachedPreviewWhenUrlMissing = true,
                    contentDescription = stringResource(R.string.workshop_preview_content_description, entry.title),
                    modifier = Modifier.size(56.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = entry.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    MigrationCardSubtitle(entry = entry, task = task)
                    when (task?.phase) {
                        WorkshopMigrationQueue.Phase.Downloading -> {
                            val progress = task.progress
                            val barModifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(999.dp))
                            if (progress == null) {
                                LinearProgressIndicator(modifier = barModifier)
                            } else {
                                LinearProgressIndicator(progress = { progress / 100f }, modifier = barModifier)
                            }
                        }
                        WorkshopMigrationQueue.Phase.Preparing,
                        WorkshopMigrationQueue.Phase.Installing -> {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(999.dp)),
                            )
                        }
                        else -> Unit
                    }
                }
                MigrationCardAction(task = task, enqueue = enqueue, cancel = cancel)
            }
            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    entry.jars.forEach { jar ->
                        MigrationPath(stringResource(R.string.main_mod_migration_source), jar.absolutePath)
                    }
                    entry.destination?.let { destination ->
                        MigrationPath(stringResource(R.string.main_mod_migration_destination), destination.absolutePath)
                    }
                }
            }
        }
    }
}

@Composable
private fun MigrationCardSubtitle(
    entry: WorkshopLegacyMigration.Entry,
    task: WorkshopMigrationQueue.Task?,
) {
    val text = when (task?.phase) {
        WorkshopMigrationQueue.Phase.Queued -> stringResource(R.string.main_mod_migration_queued)
        WorkshopMigrationQueue.Phase.Downloading -> {
            val base = stringResource(R.string.main_mod_migration_downloading)
            task.progress?.let { "$base $it%" } ?: base
        }
        WorkshopMigrationQueue.Phase.Preparing -> stringResource(R.string.main_mod_migration_installing)
        WorkshopMigrationQueue.Phase.Installing -> stringResource(R.string.main_mod_migration_committing)
        WorkshopMigrationQueue.Phase.Succeeded -> stringResource(R.string.main_mod_migration_installed)
        WorkshopMigrationQueue.Phase.Failed -> {
            task.error?.takeIf(String::isNotBlank) ?: stringResource(R.string.main_mod_migration_failed)
        }
        WorkshopMigrationQueue.Phase.Cancelled -> stringResource(R.string.main_mod_migration_cancelled)
        null -> entry.workshop?.let {
            stringResource(R.string.main_mod_migration_workshop_id, it.id.toString())
        } ?: entry.jars.firstOrNull()?.name.orEmpty()
    }
    val color = when (task?.phase) {
        WorkshopMigrationQueue.Phase.Queued,
        WorkshopMigrationQueue.Phase.Downloading,
        WorkshopMigrationQueue.Phase.Preparing,
        WorkshopMigrationQueue.Phase.Installing -> MaterialTheme.colorScheme.primary
        WorkshopMigrationQueue.Phase.Failed -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = color,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun MigrationCardAction(
    task: WorkshopMigrationQueue.Task?,
    enqueue: () -> Unit,
    cancel: () -> Unit,
) {
    when {
        task?.phase == WorkshopMigrationQueue.Phase.Succeeded -> {
            Icon(
                painter = painterResource(R.drawable.ic_check_circle),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp),
            )
        }
        task?.phase == WorkshopMigrationQueue.Phase.Installing -> {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
            )
        }
        task?.cancellable == true -> {
            OutlinedButton(
                onClick = cancel,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(34.dp),
            ) {
                Text(
                    text = stringResource(android.R.string.cancel),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        else -> {
            FilledTonalButton(
                onClick = enqueue,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                modifier = Modifier.height(34.dp),
            ) {
                Text(
                    text = stringResource(if (task == null) R.string.main_mod_migration_confirm else R.string.main_mod_migration_retry),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

@Composable
private fun MigrationPath(label: String, path: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SelectionContainer {
            Text(
                text = path,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

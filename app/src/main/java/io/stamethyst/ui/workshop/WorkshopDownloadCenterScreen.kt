package io.stamethyst.ui.workshop

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.stamethyst.R
import io.stamethyst.backend.workshop.WorkshopDownloadBlocklist
import io.stamethyst.backend.workshop.WorkshopDownloadLogService
import io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus
import io.stamethyst.backend.workshop.isActiveDownload
import io.stamethyst.ui.Icons
import io.stamethyst.ui.LauncherTopAppBar
import io.stamethyst.ui.RemoteBitmapCacheStore
import io.stamethyst.ui.icon.ArrowBack
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class DownloadCenterTaskSection {
    Transfer,
    Queue,
    Attention,
    History,
}

private enum class QueueTrailingMode {
    Preparing,
    NextInQueue,
    Prioritize,
    None,
}

private sealed interface DownloadCenterListEntry {
    val key: String
    val contentType: String

    data object Empty : DownloadCenterListEntry {
        override val key: String = "empty"
        override val contentType: String = "empty"
    }

    data class Heading(
        val id: String,
        val titleRes: Int,
        val count: Int,
        val expanded: Boolean? = null,
    ) : DownloadCenterListEntry {
        override val key: String = "heading:$id"
        override val contentType: String = "heading"
    }

    data class Task(
        val task: WorkshopDownloadTaskUi,
        val section: DownloadCenterTaskSection,
        val isNextInQueue: Boolean = false,
    ) : DownloadCenterListEntry {
        override val key: String = task.publishedFileId.toString()
        override val contentType: String = "task"
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun WorkshopDownloadCenterScreen(
    modifier: Modifier = Modifier,
    onBack: () -> Unit,
    onPause: (WorkshopDownloadTaskUi) -> Unit = {},
    onResume: (WorkshopDownloadTaskUi) -> Unit = {},
    onCancel: (WorkshopDownloadTaskUi) -> Unit = {},
    onRetry: (WorkshopDownloadTaskUi) -> Unit = {},
) {
    val activity = LocalActivity.current
    val view = LocalView.current
    val tasks = WorkshopDownloadCenterStore.tasks
    val taskSnapshot = tasks.toList()
    val sections = remember(taskSnapshot) { downloadSections(taskSnapshot) }
    val scope = rememberCoroutineScope()
    var historyOpen by rememberSaveable { mutableStateOf(false) }
    var traces by remember { mutableStateOf(emptyMap<ULong, TransferTrace>()) }
    var selectedTaskId by remember { mutableStateOf<ULong?>(null) }
    var pendingExportTaskId by remember { mutableStateOf<ULong?>(null) }

    val previousTaskStatuses = remember { mutableMapOf<ULong, WorkshopDownloadTaskStatus>() }
    val recentlyCompletedIds = remember { mutableStateMapOf<ULong, Long>() }

    LaunchedEffect(taskSnapshot) {
        val newlyCompleted = mutableListOf<ULong>()
        val currentIds = HashSet<ULong>(taskSnapshot.size)
        for (task in taskSnapshot) {
            if (task.isLocalPreparationTask) {
                previousTaskStatuses.remove(task.publishedFileId)
                continue
            }
            currentIds.add(task.publishedFileId)
            val prev = previousTaskStatuses[task.publishedFileId]
            if (prev != null && prev.isActiveDownload() && task.status == WorkshopDownloadTaskStatus.Completed) {
                newlyCompleted += task.publishedFileId
            }
            previousTaskStatuses[task.publishedFileId] = task.status
        }
        previousTaskStatuses.keys.retainAll(currentIds)
        if (newlyCompleted.isNotEmpty()) {
            WorkshopDownloadHaptics.onCompleted(view)
            val stamp = SystemClock.elapsedRealtime()
            newlyCompleted.forEach { id ->
                recentlyCompletedIds[id] = stamp
                scope.launch {
                    delay(2200L)
                    if (recentlyCompletedIds[id] == stamp) {
                        recentlyCompletedIds.remove(id)
                    }
                }
            }
        }
    }

    val listEntries = remember(sections, historyOpen, taskSnapshot.isEmpty()) {
        buildList {
            if (taskSnapshot.isEmpty()) {
                add(DownloadCenterListEntry.Empty)
            } else {
                sections.transfers.forEach { task ->
                    add(DownloadCenterListEntry.Task(task, DownloadCenterTaskSection.Transfer))
                }
                if (sections.queue.isNotEmpty()) {
                    add(DownloadCenterListEntry.Heading("queue", R.string.transfer_queue, sections.queue.size))
                    val firstReadyQueuedId = sections.queue.firstOrNull { !it.isLocalPreparationTask }?.publishedFileId
                    sections.queue.forEach { task ->
                        add(
                            DownloadCenterListEntry.Task(
                                task = task,
                                section = DownloadCenterTaskSection.Queue,
                                isNextInQueue = !task.isLocalPreparationTask && task.publishedFileId == firstReadyQueuedId,
                            ),
                        )
                    }
                }
                if (sections.attention.isNotEmpty()) {
                    add(DownloadCenterListEntry.Heading("attention", R.string.transfer_attention, sections.attention.size))
                    sections.attention.forEach { task ->
                        add(DownloadCenterListEntry.Task(task, DownloadCenterTaskSection.Attention))
                    }
                }
                if (sections.history.isNotEmpty()) {
                    add(
                        DownloadCenterListEntry.Heading(
                            id = "history",
                            titleRes = R.string.transfer_history,
                            count = sections.history.size,
                            expanded = historyOpen,
                        ),
                    )
                    if (historyOpen) {
                        sections.history.forEach { task ->
                            add(DownloadCenterListEntry.Task(task, DownloadCenterTaskSection.History))
                        }
                    }
                }
            }
        }
    }

    val exportLogLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val taskId = pendingExportTaskId
        pendingExportTaskId = null
        val task = taskId?.let(WorkshopDownloadCenterStore::find) ?: return@rememberLauncherForActivityResult
        if (uri != null) {
            runCatching { WorkshopDownloadLogService.exportLog(requireNotNull(activity), task.toRecord(), uri) }
                .onSuccess { Toast.makeText(activity, activity?.getString(R.string.workshop_download_log_exported), Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(activity, activity?.getString(R.string.workshop_download_log_export_failed, it.message ?: it.javaClass.simpleName), Toast.LENGTH_LONG).show() }
        }
    }

    LaunchedEffect(activity) {
        val context = activity ?: return@LaunchedEffect
        val sampler = TransferSampler()
        while (true) {
            val loadedTasks = withContext(Dispatchers.IO) {
                WorkshopDownloadCenterStore.loadTasksWithRecovery(context)
            }
            WorkshopDownloadCenterStore.replaceInMemory(loadedTasks)
            traces = sampler.sample(WorkshopDownloadCenterStore.tasks, SystemClock.elapsedRealtime())
            delay(WORKSHOP_DOWNLOAD_PROGRESS_REFRESH_INTERVAL_MS)
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            LauncherTopAppBar(
                title = { Text(stringResource(R.string.workshop_download_center_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.ArrowBack,
                            contentDescription = stringResource(R.string.common_content_desc_back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(
                items = listEntries,
                key = { it.key },
                contentType = { it.contentType },
            ) { entry ->
                val itemModifier = Modifier.animateItem(
                    fadeInSpec = WorkshopDownloadMotion.listFadeInSpec,
                    placementSpec = WorkshopDownloadMotion.listPlacementSpring,
                    fadeOutSpec = WorkshopDownloadMotion.listFadeOutSpec,
                )
                when (entry) {
                    DownloadCenterListEntry.Empty -> {
                        EmptyDownloadCenterCard(
                            onBack = onBack,
                            modifier = itemModifier,
                        )
                    }
                    is DownloadCenterListEntry.Heading -> {
                        DownloadSectionHeading(
                            title = entry.titleRes,
                            count = entry.count,
                            expanded = entry.expanded,
                            highlighted = entry.id == "history" && recentlyCompletedIds.isNotEmpty(),
                            toggle = {
                                if (entry.id == "history") {
                                    WorkshopDownloadHaptics.onActionTap(view)
                                    historyOpen = !historyOpen
                                }
                            },
                            modifier = itemModifier,
                        )
                    }
                    is DownloadCenterListEntry.Task -> {
                        val task = entry.task
                        val isExpandedTransfer = entry.section == DownloadCenterTaskSection.Transfer
                        val highlighted = task.publishedFileId in recentlyCompletedIds
                        Box(
                            modifier = itemModifier
                                .fillMaxWidth()
                                .animateContentSize(animationSpec = WorkshopDownloadMotion.cardSizeSpring),
                        ) {
                            AnimatedContent(
                                targetState = isExpandedTransfer,
                                transitionSpec = {
                                    (fadeIn(tween(220)) togetherWith fadeOut(tween(140)))
                                        .using(SizeTransform(clip = false) { _, _ -> WorkshopDownloadMotion.cardSizeSpring })
                                },
                                label = "workshopDownloadTaskMorph",
                            ) { expandedTransfer ->
                                if (expandedTransfer) {
                                    WorkshopTransferCard(
                                        task = task,
                                        trace = traces[task.publishedFileId] ?: TransferTrace(),
                                        onClick = { selectedTaskId = task.publishedFileId },
                                        onPause = { onPause(task) },
                                        onResume = { onResume(task) },
                                    )
                                } else {
                                    DownloadQueueRow(
                                        task = task,
                                        highlighted = highlighted,
                                        onClick = { selectedTaskId = task.publishedFileId },
                                    ) {
                                        when (entry.section) {
                                            DownloadCenterTaskSection.Queue -> {
                                                val trailingMode = when {
                                                    task.isPreparingDownload -> QueueTrailingMode.Preparing
                                                    entry.isNextInQueue -> QueueTrailingMode.NextInQueue
                                                    !WorkshopDownloadBlocklist.isBlocked(task.publishedFileId) -> QueueTrailingMode.Prioritize
                                                    else -> QueueTrailingMode.None
                                                }
                                                AnimatedContent(
                                                    targetState = trailingMode,
                                                    transitionSpec = { WorkshopDownloadMotion.iconSwapTransition() },
                                                    label = "workshopQueueTrailingAction",
                                                ) { mode ->
                                                    when (mode) {
                                                        QueueTrailingMode.Preparing -> {
                                                            Box(
                                                                modifier = Modifier.size(40.dp),
                                                                contentAlignment = Alignment.Center,
                                                            ) {
                                                                CircularProgressIndicator(
                                                                    modifier = Modifier.size(18.dp),
                                                                    strokeWidth = 2.dp,
                                                                )
                                                            }
                                                        }
                                                        QueueTrailingMode.NextInQueue -> {
                                                            Text(
                                                                stringResource(R.string.transfer_next),
                                                                style = MaterialTheme.typography.labelMedium,
                                                                color = MaterialTheme.colorScheme.primary,
                                                            )
                                                        }
                                                        QueueTrailingMode.Prioritize -> {
                                                            IconButton(onClick = {
                                                                WorkshopDownloadHaptics.onActionTap(view)
                                                                WorkshopDownloadCenterStore.moveQueuedTaskToFrontInMemory(task.publishedFileId)
                                                                scope.launch(Dispatchers.IO) {
                                                                    WorkshopDownloadCenterStore.moveQueuedTaskToFront(task.publishedFileId)
                                                                }
                                                            }) {
                                                                Icon(
                                                                    painterResource(R.drawable.ic_arrow_upward),
                                                                    stringResource(R.string.transfer_prioritize),
                                                                )
                                                            }
                                                        }
                                                        QueueTrailingMode.None -> Unit
                                                    }
                                                }
                                            }
                                            DownloadCenterTaskSection.Attention -> {
                                                if (!WorkshopDownloadBlocklist.isBlocked(task.publishedFileId)) {
                                                    TextButton(onClick = {
                                                        WorkshopDownloadHaptics.onActionTap(view)
                                                        onRetry(task)
                                                    }) {
                                                        Text(stringResource(R.string.workshop_action_retry))
                                                    }
                                                }
                                            }
                                            DownloadCenterTaskSection.History,
                                            DownloadCenterTaskSection.Transfer -> Unit
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    selectedTaskId?.let { taskId ->
        val task = tasks.firstOrNull { it.publishedFileId == taskId }
        if (task == null) {
            selectedTaskId = null
            return@let
        }
        DownloadTaskSheet(
            task = task,
            networkSpeed = traces[taskId]?.samples?.lastOrNull()?.network?.takeIf { task.status == WorkshopDownloadTaskStatus.Downloading },
            onDismiss = { selectedTaskId = null },
            onPause = { onPause(task) },
            onResume = { onResume(task) },
            onCancel = {
                onCancel(task)
                selectedTaskId = null
            },
            onRetry = { onRetry(task) },
            onExportLog = {
                pendingExportTaskId = task.publishedFileId
                exportLogLauncher.launch(WorkshopDownloadLogService.fileName(task.toRecord()))
            },
            onShareLog = { activity?.shareDownloadLog(task) },
        )
    }
}

@Composable
internal fun rememberWorkshopCover(url: String): Bitmap? {
    val context = LocalContext.current
    return androidx.compose.runtime.key(url) {
        val cached = remember(url) { RemoteBitmapCacheStore.peek(url) }
        produceState<Bitmap?>(cached, url) {
            if (value == null && url.isNotBlank()) {
                value = withContext(Dispatchers.IO) { RemoteBitmapCacheStore.load(context.applicationContext, url) }
            }
        }.value
    }
}

@Composable
internal fun WorkshopDownloadPreviewImage(url: String, contentDescription: String, modifier: Modifier = Modifier.size(72.dp)) {
    val bitmap = rememberWorkshopCover(url)
    val imageAlpha by animateFloatAsState(
        targetValue = if (bitmap != null) 1f else 0f,
        animationSpec = tween(200),
        label = "workshopDownloadPreviewAlpha",
    )
    Box(
        modifier = modifier
            .clip(CardDefaults.shape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Text("MOD", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = contentDescription,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = imageAlpha },
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
private fun EmptyDownloadCenterCard(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.workshop_download_empty_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                text = stringResource(R.string.workshop_download_empty_description),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = onBack) { Text(stringResource(R.string.workshop_action_back_to_workshop)) }
        }
    }
}

@Composable
internal fun WorkshopDownloadTaskStatus.defaultMessage(): String = when (this) {
    WorkshopDownloadTaskStatus.Queued -> stringResource(R.string.workshop_download_task_message_waiting)
    WorkshopDownloadTaskStatus.Resolving -> stringResource(R.string.workshop_download_task_message_resolving)
    WorkshopDownloadTaskStatus.Downloading -> stringResource(R.string.workshop_download_task_message_downloading)
    WorkshopDownloadTaskStatus.Pausing -> stringResource(R.string.workshop_download_task_message_pausing)
    WorkshopDownloadTaskStatus.Cancelling -> stringResource(R.string.workshop_download_task_message_cancelling)
    WorkshopDownloadTaskStatus.Paused -> stringResource(R.string.workshop_download_task_message_paused)
    WorkshopDownloadTaskStatus.Completed -> stringResource(R.string.workshop_download_task_status_completed)
    WorkshopDownloadTaskStatus.Failed -> stringResource(R.string.workshop_download_task_message_failed)
    WorkshopDownloadTaskStatus.Cancelled -> stringResource(R.string.workshop_download_task_message_cancelled)
}

@Composable
internal fun formatTransferBytes(bytes: Long): String {
    if (bytes < 0L) return stringResource(R.string.workshop_unknown_value)
    if (bytes == 0L) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB")
    var value = bytes.toDouble()
    var unitIndex = 0
    while (value >= 1024.0 && unitIndex < units.lastIndex) {
        value /= 1024.0
        unitIndex++
    }
    return if (unitIndex == 0) {
        "$bytes ${units[unitIndex]}"
    } else {
        "${String.format(Locale.US, "%.1f", value)} ${units[unitIndex]}"
    }
}

private fun Activity.shareDownloadLog(task: WorkshopDownloadTaskUi) {
    runCatching {
        val shareIntent = WorkshopDownloadLogService.prepareShareIntent(this, task.toRecord())
        startActivity(Intent.createChooser(shareIntent, getString(R.string.workshop_share_download_log_chooser_title)))
    }.onFailure {
        Toast.makeText(this, getString(R.string.workshop_share_download_log_failed, it.message ?: it.javaClass.simpleName), Toast.LENGTH_LONG).show()
    }
}

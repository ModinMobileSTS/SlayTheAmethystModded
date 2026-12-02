package io.stamethyst.ui.workshop

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.stamethyst.R
import io.stamethyst.backend.workshop.WorkshopDownloadBlocklist
import io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus as Status
import io.stamethyst.ui.main.SlidingTextSwap

private enum class SheetBodyMode {
    Failed,
    Transferring,
    Summary,
}

private enum class SheetPrimaryAction {
    Pause,
    Continue,
    Retry,
    Pausing,
    Cancelling,
    Close,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadTaskSheet(
    task: WorkshopDownloadTaskUi,
    networkSpeed: Long?,
    onDismiss: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onExportLog: () -> Unit,
    onShareLog: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val view = LocalView.current
    var expanded by rememberSaveable(task.publishedFileId.toString()) { mutableStateOf(false) }
    val statusColor by animateColorAsState(
        targetValue = if (task.status == Status.Failed) colors.error else colors.primary,
        animationSpec = WorkshopDownloadMotion.colorSpec,
        label = "workshopSheetStatusColor",
    )
    val technicalArrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(240, easing = FastOutSlowInEasing),
        label = "workshopSheetTechnicalChevron",
    )
    val bodyMode = when (task.status) {
        Status.Failed -> SheetBodyMode.Failed
        Status.Resolving, Status.Downloading, Status.Paused, Status.Pausing, Status.Cancelling -> SheetBodyMode.Transferring
        else -> SheetBodyMode.Summary
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surfaceContainerLow,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .animateContentSize(animationSpec = WorkshopDownloadMotion.cardSizeSpring),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    WorkshopDownloadPreviewImage(task.previewUrl, task.title, Modifier.size(64.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        val headerStatusText = if (task.isPreparingDownload) {
                            task.message.ifBlank { task.status.defaultMessage() }
                        } else {
                            task.status.defaultMessage()
                        }
                        SlidingTextSwap(
                            text = headerStatusText,
                            style = type.labelMedium,
                            color = statusColor,
                            maxLines = 1,
                        )
                        Text(task.title, style = type.titleLarge, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        if (task.authorName.isNotBlank()) Text(task.authorName, style = type.bodySmall, color = colors.onSurfaceVariant)
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(painterResource(R.drawable.ic_close), stringResource(R.string.common_action_close))
                    }
                }
                AnimatedContent(
                    targetState = bodyMode,
                    transitionSpec = {
                        (fadeIn(tween(200)) togetherWith fadeOut(tween(140)))
                            .using(SizeTransform(clip = false) { _, _ -> WorkshopDownloadMotion.cardSizeSpring })
                    },
                    label = "workshopSheetBodyMode",
                ) { mode ->
                    when (mode) {
                        SheetBodyMode.Failed -> Surface(shape = RoundedCornerShape(16.dp), color = colors.errorContainer) {
                            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                                Text(stringResource(R.string.workshop_detail_error), style = type.labelMedium)
                                Text(task.errorMessage.ifBlank { task.message.ifBlank { task.status.defaultMessage() } }, style = type.bodyMedium)
                            }
                        }
                        SheetBodyMode.Transferring -> Surface(
                            shape = RoundedCornerShape(16.dp), color = colors.surfaceContainer,
                        ) {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                TransferProgressRails(task)
                                if (networkSpeed != null) {
                                    SheetFact(
                                        stringResource(R.string.transfer_network),
                                        stringResource(R.string.workshop_download_speed_format, formatTransferBytes(networkSpeed)),
                                    )
                                }
                                if (task.status == Status.Paused && !task.preservePartialDownload) {
                                    Text(stringResource(R.string.workshop_resume_restart_warning), style = type.bodySmall)
                                }
                                if (task.status == Status.Downloading && task.message.isNotBlank() &&
                                    task.message != "正在下载" && task.message != task.status.defaultMessage()
                                ) {
                                    Text(task.message, style = type.bodySmall)
                                }
                            }
                        }
                        SheetBodyMode.Summary -> {
                            val declaredBytes = (task.totalBytes ?: task.fileSizeBytes).takeIf { it > 0L }
                            SheetFact(
                                stringResource(R.string.workshop_detail_size),
                                if (declaredBytes != null) {
                                    formatTransferBytes(declaredBytes)
                                } else if (task.isPreparingDownload) {
                                    stringResource(R.string.workshop_unknown_value)
                                } else {
                                    formatTransferBytes(0L)
                                },
                            )
                        }
                    }
                }
                Surface(shape = RoundedCornerShape(16.dp), color = colors.surfaceContainer) {
                    Column {
                        Row(
                            Modifier.fillMaxWidth().clickable { expanded = !expanded }.heightIn(min = 52.dp).padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                        ) {
                            Icon(painterResource(R.drawable.ic_log), null, Modifier.size(18.dp))
                            Text(stringResource(R.string.transfer_technical), Modifier.weight(1f), style = type.titleSmall)
                            Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.rotate(technicalArrowRotation))
                        }
                        AnimatedVisibility(expanded) {
                            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                SheetFact("Workshop ID", task.publishedFileId.toString())
                                task.totalFiles?.let { SheetFact(stringResource(R.string.workshop_detail_file), "${task.completedFiles ?: 0} / $it") }
                                task.totalChunks?.let { SheetFact(stringResource(R.string.workshop_detail_chunks), "${task.completedChunks ?: 0} / $it") }
                                if (task.errorClass.isNotBlank()) SheetFact(stringResource(R.string.workshop_detail_type), task.errorClass)
                                if (task.description.isNotBlank()) Text(task.description, style = type.bodySmall, maxLines = 6, overflow = TextOverflow.Ellipsis)
                                Row {
                                    TextButton(onClick = onExportLog) { Text(stringResource(R.string.workshop_action_export_log)) }
                                    TextButton(onClick = onShareLog) { Text(stringResource(R.string.workshop_action_share_log)) }
                                }
                            }
                        }
                    }
                }
            }
            val blocked = WorkshopDownloadBlocklist.isBlocked(task.publishedFileId)
            val primaryAction = when {
                blocked || task.isPreparingDownload -> SheetPrimaryAction.Close
                task.status == Status.Queued || task.status == Status.Downloading || task.status == Status.Resolving -> SheetPrimaryAction.Pause
                task.status == Status.Paused -> SheetPrimaryAction.Continue
                task.status == Status.Failed || task.status == Status.Cancelled -> SheetPrimaryAction.Retry
                task.status == Status.Pausing -> SheetPrimaryAction.Pausing
                task.status == Status.Cancelling -> SheetPrimaryAction.Cancelling
                else -> SheetPrimaryAction.Close
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (task.status != Status.Completed) {
                    TextButton(
                        onClick = {
                            WorkshopDownloadHaptics.onActionTap(view)
                            onCancel()
                        },
                        enabled = task.status != Status.Cancelling,
                    ) {
                        Text(stringResource(R.string.workshop_action_cancel_task), color = colors.error)
                    }
                }
                Spacer(Modifier.weight(1f))
                AnimatedContent(
                    targetState = primaryAction,
                    transitionSpec = { WorkshopDownloadMotion.iconSwapTransition() },
                    label = "workshopSheetPrimaryAction",
                ) { action ->
                    when (action) {
                        SheetPrimaryAction.Pause -> Button(onClick = {
                            WorkshopDownloadHaptics.onActionTap(view)
                            onPause()
                        }) { Text(stringResource(R.string.workshop_action_pause)) }
                        SheetPrimaryAction.Continue -> Button(onClick = {
                            WorkshopDownloadHaptics.onActionTap(view)
                            onResume()
                        }) { Text(stringResource(R.string.workshop_action_continue)) }
                        SheetPrimaryAction.Retry -> Button(onClick = {
                            WorkshopDownloadHaptics.onActionTap(view)
                            onRetry()
                        }) { Text(stringResource(R.string.workshop_action_retry)) }
                        SheetPrimaryAction.Pausing,
                        SheetPrimaryAction.Cancelling -> FilledTonalButton(
                            onClick = {},
                            enabled = false,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                stringResource(
                                    if (action == SheetPrimaryAction.Pausing) {
                                        R.string.workshop_download_task_message_pausing
                                    } else {
                                        R.string.workshop_download_task_message_cancelling
                                    },
                                ),
                            )
                        }
                        SheetPrimaryAction.Close -> FilledTonalButton(onClick = onDismiss) {
                            Text(stringResource(R.string.common_action_close))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetFact(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            modifier = Modifier.weight(1.25f),
        )
    }
}

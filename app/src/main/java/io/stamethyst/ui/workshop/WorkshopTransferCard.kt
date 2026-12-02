package io.stamethyst.ui.workshop

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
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
import io.stamethyst.ui.main.slidingTextStageKey
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private enum class TransferActionIcon {
    Transitioning,
    Play,
    Pause,
}

@Composable
internal fun WorkshopTransferCard(
    task: WorkshopDownloadTaskUi,
    trace: TransferTrace,
    onClick: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val pausedOrStopping = task.status == Status.Paused || task.status == Status.Pausing || task.status == Status.Cancelling
    val targetWash = if (pausedOrStopping) {
        lerp(scheme.surfaceContainer, scheme.surfaceContainerHighest, .45f)
    } else {
        lerp(scheme.surfaceContainer, scheme.primaryContainer, .24f)
    }
    val wash by animateColorAsState(
        targetValue = targetWash,
        animationSpec = tween(320, easing = FastOutSlowInEasing),
        label = "workshopTransferCardWash",
    )
    val cover = rememberWorkshopCover(task.previewUrl)
    val coverAlpha by animateFloatAsState(
        targetValue = if (cover != null) 1f else 0f,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "workshopTransferCoverAlpha",
    )
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = wash),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 600.dp
            if (cover != null) {
                Image(
                    bitmap = cover.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier
                        .matchParentSize()
                        .graphicsLayer { alpha = coverAlpha },
                    contentScale = ContentScale.Crop,
                )
                val veil = arrayOf(
                    0f to Color.Black.copy(alpha = .55f),
                    .23f to Color.Black.copy(alpha = .32f),
                    .40f to wash.copy(alpha = .83f),
                    .64f to wash.copy(alpha = .94f),
                    1f to wash,
                )
                Box(
                    Modifier
                        .matchParentSize()
                        .graphicsLayer { alpha = coverAlpha }
                        .background(if (wide) Brush.horizontalGradient(*veil) else Brush.verticalGradient(*veil)),
                )
            }
            val title: @Composable (Modifier) -> Unit = { titleModifier ->
                Column(
                    titleModifier.clickable(onClick = onClick).padding(16.dp),
                    verticalArrangement = if (wide) Arrangement.Bottom else Arrangement.Top,
                ) {
                    val ink = if (cover == null) scheme.onSurface else Color.White
                    Text(task.title, color = ink, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (task.authorName.isNotBlank()) Text(task.authorName, color = ink, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (wide) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    title(Modifier.weight(.44f).heightIn(min = 140.dp))
                    TransferReadout(task, trace, onPause, onResume, Modifier.weight(.56f))
                }
            } else {
                Column {
                    title(Modifier.fillMaxWidth().heightIn(min = 112.dp))
                    TransferReadout(task, trace, onPause, onResume, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun TransferReadout(
    task: WorkshopDownloadTaskUi,
    trace: TransferTrace,
    onPause: () -> Unit,
    onResume: () -> Unit,
    modifier: Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val view = LocalView.current
    val paused = task.status == Status.Paused
    val transitioning = task.status == Status.Pausing || task.status == Status.Cancelling
    val activeNetColor = scheme.primary
    val activeDiskColor = if (scheme.surface.luminance() < .5f) Color(0xFF9AD6AC) else Color(0xFF357356)
    val netColor by animateColorAsState(
        targetValue = if (paused) scheme.outline else activeNetColor,
        animationSpec = tween(280, easing = FastOutSlowInEasing),
        label = "workshopTransferNetColor",
    )
    val diskColor by animateColorAsState(
        targetValue = if (paused) scheme.outline.copy(alpha = 0.72f) else activeDiskColor,
        animationSpec = tween(280, easing = FastOutSlowInEasing),
        label = "workshopTransferDiskColor",
    )
    val graphEnergy by animateFloatAsState(
        targetValue = if (paused || transitioning) 0.42f else 1f,
        animationSpec = tween(340, easing = FastOutSlowInEasing),
        label = "workshopTransferGraphEnergy",
    )
    val sampleAdvance = remember(task.publishedFileId) { Animatable(1f) }
    var animatedRevision by remember(task.publishedFileId) { mutableIntStateOf(trace.revision) }
    val scaleAnimatable = remember(task.publishedFileId) {
        Animatable(resolveTransferChartMaxRate(trace.samples))
    }
    LaunchedEffect(task.publishedFileId, trace.revision) {
        val targetHi = resolveTransferChartMaxRate(trace.samples)
        if (trace.revision <= 0) {
            animatedRevision = 0
            sampleAdvance.snapTo(1f)
            scaleAnimatable.snapTo(targetHi)
        } else if (trace.revision != animatedRevision) {
            sampleAdvance.snapTo(0f)
            if (scaleAnimatable.value <= 1f && targetHi > 1f) {
                scaleAnimatable.snapTo(targetHi)
            }
            animatedRevision = trace.revision
            coroutineScope {
                launch {
                    sampleAdvance.animateTo(1f, tween(260, easing = FastOutSlowInEasing))
                }
                if (scaleAnimatable.value != targetHi) {
                    launch {
                        scaleAnimatable.animateTo(targetHi, tween(260, easing = FastOutSlowInEasing))
                    }
                }
            }
        }
    }
    val latest = if (paused) TransferRates(0L, 0L) else trace.samples.lastOrNull()
    Column(modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Metric(R.string.transfer_network, latest?.network, Modifier.weight(1f))
            Metric(R.string.transfer_peak, trace.peak, Modifier.weight(1f))
            Metric(R.string.transfer_disk, latest?.disk, Modifier.weight(1f))
        }
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(34.dp)
                .clipToBounds()
                .graphicsLayer { alpha = 0.35f + 0.65f * graphEnergy },
        ) {
            val hi = scaleAnimatable.value.coerceAtLeast(1f)
            val step = size.width / TRANSFER_CHART_SAMPLE_LIMIT.toFloat()
            // Hold advance at 0 on the first frame after revision increments so bars never
            // jump 1 slot left and then snap back right when LaunchedEffect resets sampleAdvance.
            val advance = resolveTransferChartAdvance(
                traceRevision = trace.revision,
                animatedRevision = animatedRevision,
                animatableAdvance = sampleAdvance.value,
            )
            fun y(value: Long, heightScale: Float = 1f) = transferChartSampleY(
                value = value,
                maxRate = hi,
                canvasHeight = size.height,
                graphEnergy = graphEnergy,
                heightScale = heightScale,
            )
            drawLine(scheme.outlineVariant, Offset(0f, size.height), Offset(size.width, size.height))
            var previous: Offset? = null
            var previousIsExiting = false
            val exitingSample = trace.exitingSample
            if (exitingSample != null && advance < 1f) {
                val exitingX = transferChartExitingCenterX(step, advance)
                exitingSample.network?.let { speed ->
                    val top = y(speed)
                    val barHeight = (size.height - top).coerceAtLeast(0f)
                    if (barHeight > 0.5f) {
                        drawRoundRect(
                            color = netColor.copy(alpha = .68f),
                            topLeft = Offset(exitingX - step * .32f, top),
                            size = Size(step * .64f, barHeight),
                            cornerRadius = CornerRadius(step * .22f, step * .22f),
                        )
                    }
                }
                previous = exitingSample.disk?.let { Offset(exitingX, y(it)) }
                previousIsExiting = previous != null
            }
            val lastIdx = trace.samples.lastIndex
            trace.samples.forEachIndexed { i, sample ->
                val isNewest = i == lastIdx && trace.revision > 0
                val x = transferChartSampleCenterX(trace.samples.size, i, step, advance)
                val barScale = if (isNewest) advance else 1f
                sample.network?.let { speed ->
                    val top = y(speed, barScale)
                    val barHeight = (size.height - top).coerceAtLeast(0f)
                    if (barHeight > 0.5f) {
                        drawRoundRect(
                            color = netColor.copy(alpha = .68f),
                            topLeft = Offset(x - step * .32f, top),
                            size = Size(step * .64f, barHeight),
                            cornerRadius = CornerRadius(step * .22f, step * .22f),
                        )
                    }
                }
                val point = sample.disk?.let { Offset(x, y(it)) }
                if (point != null) {
                    previous?.let { prev ->
                        when {
                            previousIsExiting -> {
                                val exitingAlpha = (1f - advance).coerceIn(0f, 1f)
                                if (exitingAlpha > 0.01f) {
                                    drawLine(
                                        diskColor.copy(alpha = diskColor.alpha * exitingAlpha),
                                        prev,
                                        point,
                                        1.6.dp.toPx(),
                                    )
                                }
                            }
                            isNewest -> {
                                if (advance > 0.01f) {
                                    val end = Offset(
                                        x = prev.x + (point.x - prev.x) * advance,
                                        y = prev.y + (point.y - prev.y) * advance,
                                    )
                                    drawLine(diskColor, prev, end, 1.6.dp.toPx())
                                }
                            }
                            else -> drawLine(diskColor, prev, point, 1.6.dp.toPx())
                        }
                    }
                }
                previous = point
                previousIsExiting = false
            }
        }
        val total = task.totalBytes?.takeIf { it > 0 }
        TransferProgressRails(task, netColor, diskColor)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val speed = trace.progressBytesPerSecond
            val eta = if (total != null && total > task.downloadedBytes && speed != null && speed > 0) {
                android.text.format.DateUtils.formatElapsedTime(kotlin.math.ceil((total - task.downloadedBytes).toDouble() / speed).toLong())
            } else null
            val footer = when {
                paused && !task.preservePartialDownload -> stringResource(R.string.workshop_resume_restart_warning)
                task.status != Status.Downloading -> task.status.defaultMessage()
                eta != null -> stringResource(R.string.transfer_eta, eta)
                task.message.isNotBlank() && task.message != "正在下载" && task.message != task.status.defaultMessage() -> task.message
                else -> stringResource(R.string.transfer_eta, "—")
            }
            val footerKey: Any = when {
                paused && !task.preservePartialDownload -> "restart_warning"
                task.status != Status.Downloading -> task.status
                eta != null -> "eta"
                task.message.isNotBlank() && task.message != "正在下载" && task.message != task.status.defaultMessage() ->
                    slidingTextStageKey(task.message)
                else -> "eta"
            }
            SlidingTextSwap(
                text = footer,
                transitionKey = footerKey,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!WorkshopDownloadBlocklist.isBlocked(task.publishedFileId)) {
                val actionEnabled = paused || task.status == Status.Downloading || task.status == Status.Resolving
                val actionContainerColor by animateColorAsState(
                    targetValue = when {
                        transitioning -> scheme.surfaceContainerHigh
                        paused -> scheme.primary
                        else -> scheme.secondaryContainer
                    },
                    animationSpec = WorkshopDownloadMotion.colorSpec,
                    label = "workshopTransferActionContainer",
                )
                val actionContentColor by animateColorAsState(
                    targetValue = when {
                        transitioning -> scheme.onSurfaceVariant
                        paused -> scheme.onPrimary
                        else -> scheme.onSecondaryContainer
                    },
                    animationSpec = WorkshopDownloadMotion.colorSpec,
                    label = "workshopTransferActionContent",
                )
                val buttonLabel = when {
                    transitioning -> task.status.defaultMessage()
                    paused -> stringResource(R.string.workshop_action_continue)
                    else -> stringResource(R.string.workshop_action_pause)
                }
                Button(
                    onClick = {
                        WorkshopDownloadHaptics.onActionTap(view)
                        if (paused) onResume() else onPause()
                    },
                    enabled = actionEnabled,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = actionContainerColor,
                        contentColor = actionContentColor,
                        disabledContainerColor = actionContainerColor,
                        disabledContentColor = actionContentColor,
                    ),
                ) {
                    val actionIcon = when {
                        transitioning -> TransferActionIcon.Transitioning
                        paused -> TransferActionIcon.Play
                        else -> TransferActionIcon.Pause
                    }
                    AnimatedContent(
                        targetState = actionIcon,
                        transitionSpec = { WorkshopDownloadMotion.iconSwapTransition() },
                        label = "workshopTransferActionIcon",
                    ) { icon ->
                        when (icon) {
                            TransferActionIcon.Transitioning -> {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = actionContentColor,
                                )
                            }
                            TransferActionIcon.Play -> {
                                Icon(
                                    painter = painterResource(R.drawable.ic_play_arrow),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            TransferActionIcon.Pause -> {
                                Icon(
                                    painter = painterResource(R.drawable.ic_pause),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(5.dp))
                    SlidingTextSwap(
                        text = buttonLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = actionContentColor,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun Metric(@StringRes label: Int, speed: Long?, modifier: Modifier) {
    Column(modifier) {
        Text(stringResource(label), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            text = speed?.let { stringResource(R.string.workshop_download_speed_format, formatTransferBytes(it)) } ?: "—",
            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
internal fun TransferProgressRails(
    task: WorkshopDownloadTaskUi,
    netColor: Color = MaterialTheme.colorScheme.primary,
    diskColor: Color = MaterialTheme.colorScheme.tertiary,
) {
    val activeWaiting = task.status == Status.Resolving || task.status == Status.Downloading
    TransferRail(R.string.transfer_data, task.downloadedBytes, task.totalBytes, netColor, indeterminateWhenUnknown = activeWaiting)
    TransferRail(R.string.transfer_files, task.writeProgressBytes, task.writeTotalBytes, diskColor, indeterminateWhenUnknown = false)
}

@Composable
private fun TransferRail(
    @StringRes label: Int,
    bytes: Long?,
    total: Long?,
    color: Color,
    indeterminateWhenUnknown: Boolean,
) {
    val knownTotal = total?.takeIf { it > 0 }
    val fraction = if (bytes != null && knownTotal != null) {
        (bytes.toDouble() / knownTotal).coerceIn(0.0, 1.0)
    } else null
    val caption = when {
        bytes == null -> "—"
        knownTotal == null -> formatTransferBytes(bytes)
        else -> "${formatTransferBytes(bytes)} / ${formatTransferBytes(knownTotal)}"
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(label), style = MaterialTheme.typography.labelSmall)
        val detail = fraction?.let { "$caption · ${(it * 100).toInt()}%" } ?: caption
        Text(detail, style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"))
    }
    if (fraction != null) {
        val displayed by animateFloatAsState(
            targetValue = fraction.toFloat(),
            animationSpec = tween(360, easing = LinearOutSlowInEasing),
            label = "workshopTransferRail",
        )
        LinearProgressIndicator(
            progress = { displayed },
            modifier = Modifier
                .fillMaxWidth()
                .height(5.dp)
                .clip(RoundedCornerShape(4.dp)),
            color = color,
        )
    } else if (indeterminateWhenUnknown) {
        LinearProgressIndicator(
            modifier = Modifier
                .fillMaxWidth()
                .height(5.dp)
                .clip(RoundedCornerShape(4.dp)),
            color = color.copy(alpha = 0.78f),
            trackColor = MaterialTheme.colorScheme.outlineVariant,
        )
    } else {
        Spacer(Modifier.fillMaxWidth().height(5.dp).background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp)))
    }
}

@Composable
internal fun DownloadSectionHeading(
    @StringRes title: Int,
    count: Int,
    expanded: Boolean? = null,
    highlighted: Boolean = false,
    toggle: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded == true) 180f else 0f,
        animationSpec = tween(240, easing = FastOutSlowInEasing),
        label = "workshopDownloadSectionChevron",
    )
    val badgeBg by animateColorAsState(
        targetValue = if (highlighted) scheme.primaryContainer else scheme.surfaceContainerHigh,
        animationSpec = tween(280, easing = FastOutSlowInEasing),
        label = "workshopDownloadSectionBadgeBg",
    )
    val badgeFg by animateColorAsState(
        targetValue = if (highlighted) scheme.onPrimaryContainer else scheme.onSurface,
        animationSpec = tween(280, easing = FastOutSlowInEasing),
        label = "workshopDownloadSectionBadgeFg",
    )
    Row(
        modifier
            .fillMaxWidth()
            .then(if (expanded != null) Modifier.clickable(onClick = toggle).heightIn(min = 48.dp) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
        Surface(shape = RoundedCornerShape(12.dp), color = badgeBg, contentColor = badgeFg) {
            RollingCountText(
                count = count,
                format = { it.toString() },
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelSmall,
                color = badgeFg,
            )
        }
        if (expanded != null) {
            Spacer(Modifier.weight(1f))
            Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.rotate(chevronRotation))
        }
    }
}

@Composable
internal fun DownloadQueueRow(
    task: WorkshopDownloadTaskUi,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    trailing: @Composable () -> Unit = {},
) {
    val scheme = MaterialTheme.colorScheme
    val failed = task.status == Status.Failed
    val containerColor by animateColorAsState(
        targetValue = when {
            highlighted -> lerp(scheme.surfaceContainerLow, scheme.primaryContainer, 0.34f)
            failed -> lerp(scheme.surfaceContainerLow, scheme.errorContainer, 0.24f)
            else -> scheme.surfaceContainerLow
        },
        animationSpec = tween(320, easing = FastOutSlowInEasing),
        label = "workshopQueueRowContainer",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            highlighted -> scheme.primary.copy(alpha = 0.65f)
            failed -> scheme.error.copy(alpha = 0.35f)
            else -> Color.Transparent
        },
        animationSpec = tween(320, easing = FastOutSlowInEasing),
        label = "workshopQueueRowBorder",
    )
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        border = if (borderColor.alpha > 0.01f) BorderStroke(1.dp, borderColor) else null,
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            WorkshopDownloadPreviewImage(task.previewUrl, task.title, Modifier.size(46.dp))
            Column(Modifier.weight(1f)) {
                Text(task.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                val caption = when {
                    failed -> task.errorMessage.ifBlank { task.message.ifBlank { task.status.defaultMessage() } }
                    task.isPreparingDownload -> task.message.ifBlank { task.status.defaultMessage() }
                    task.status == Status.Completed -> (task.totalBytes ?: task.fileSizeBytes).takeIf { it > 0 }?.let { formatTransferBytes(it) }
                    task.status == Status.Queued && task.fileSizeBytes > 0 -> formatTransferBytes(task.fileSizeBytes)
                    else -> task.status.defaultMessage()
                }
                if (caption != null) {
                    Text(
                        text = caption,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (failed) scheme.error else scheme.onSurfaceVariant,
                    )
                }
            }
            trailing()
        }
    }
}

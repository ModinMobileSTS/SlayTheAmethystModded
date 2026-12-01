package io.stamethyst.ui.main

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import io.stamethyst.R
import io.stamethyst.backend.steam.GameJarDownloadMode
import io.stamethyst.backend.steam.GameJarDownloadSnapshot
import io.stamethyst.backend.steam.GameJarDownloadStatus
import io.stamethyst.backend.steam.GameJarTransferRateSample
import io.stamethyst.ui.Icons
import io.stamethyst.ui.LauncherAlertDialog as AlertDialog
import io.stamethyst.ui.LauncherSwitch as Switch
import io.stamethyst.ui.RemoteBitmapCacheStore
import io.stamethyst.ui.icon.Download
import io.stamethyst.ui.resolve
import io.stamethyst.ui.workshop.WorkshopAnimatedDownloadArrow
import io.stamethyst.ui.workshop.WorkshopDownloadHaptics
import io.stamethyst.ui.workshop.WorkshopDownloadMotion
import io.stamethyst.ui.workshop.formatTransferBytes
import java.io.File
import kotlin.math.ceil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val STS_STORE_COVER_URLS = listOf(
    "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/646570/header.jpg",
    "https://cdn.cloudflare.steamstatic.com/steam/apps/646570/header.jpg",
)

private const val STS_APP_ID = "646570"

private enum class GameJarCardMode {
    IDLE,
    TRANSFER,
    FAILED,
}

@Composable
internal fun rememberStsStoreCover(): Bitmap? {
    val context = LocalContext.current
    return produceState<Bitmap?>(initialValue = null, context) {
        value = withContext(Dispatchers.IO) {
            for (url in STS_STORE_COVER_URLS) {
                val loaded = RemoteBitmapCacheStore.load(context.applicationContext, url)
                if (loaded != null) return@withContext loaded
            }
            null
        }
    }.value
}

@Composable
private fun StsCoverBackdrop(
    cover: Bitmap?,
    coverAlpha: Float,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.background(
            Brush.linearGradient(
                colors = listOf(
                    Color(0xFF1B1433),
                    Color(0xFF2C1B47),
                    Color(0xFF102537),
                ),
            ),
        ),
    ) {
        if (cover != null) {
            Image(
                bitmap = cover.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = coverAlpha },
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
internal fun GameJarTransferCard(
    snapshot: GameJarDownloadSnapshot,
    onOpenImportPicker: () -> Unit,
    onOpenTaskSheet: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
    onOpenSteamLoginDownload: () -> Unit,
    onImportLocalFile: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val mode = when {
        snapshot.isFailed -> GameJarCardMode.FAILED
        snapshot.isActive -> GameJarCardMode.TRANSFER
        else -> GameJarCardMode.IDLE
    }
    val paused = snapshot.isPaused
    val targetWash = when {
        snapshot.isFailed -> lerp(scheme.surfaceContainerLow, scheme.errorContainer, 0.26f)
        paused -> lerp(scheme.surfaceContainer, scheme.surfaceContainerHighest, 0.45f)
        else -> lerp(scheme.surfaceContainer, scheme.primaryContainer, 0.24f)
    }
    val wash by animateColorAsState(
        targetValue = targetWash,
        animationSpec = tween(320, easing = FastOutSlowInEasing),
        label = "gameJarTransferCardWash",
    )
    val borderColor by animateColorAsState(
        targetValue = if (snapshot.isFailed) scheme.error.copy(alpha = 0.38f) else Color.Transparent,
        animationSpec = tween(280, easing = FastOutSlowInEasing),
        label = "gameJarTransferCardBorder",
    )
    val cover = rememberStsStoreCover()
    val coverAlpha by animateFloatAsState(
        targetValue = if (cover != null) 1f else 0f,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "gameJarTransferCoverAlpha",
    )

    Card(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = WorkshopDownloadMotion.cardSizeSpring),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = wash),
        border = if (borderColor.alpha > 0.01f) BorderStroke(1.dp, borderColor) else null,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 600.dp
            StsCoverBackdrop(
                cover = cover,
                coverAlpha = coverAlpha,
                modifier = Modifier.matchParentSize(),
            )
            val veil = arrayOf(
                0f to Color.Black.copy(alpha = 0.55f),
                0.23f to Color.Black.copy(alpha = 0.32f),
                0.40f to wash.copy(alpha = 0.83f),
                0.64f to wash.copy(alpha = 0.94f),
                1f to wash,
            )
            Box(
                Modifier
                    .matchParentSize()
                    .background(
                        if (wide) Brush.horizontalGradient(*veil) else Brush.verticalGradient(*veil),
                    ),
            )
            val headerClick = if (mode == GameJarCardMode.TRANSFER) onOpenTaskSheet else onOpenImportPicker
            val headerTitle: @Composable (Modifier) -> Unit = { titleModifier ->
                Column(
                    modifier = titleModifier
                        .clickable(onClick = headerClick)
                        .padding(16.dp),
                    verticalArrangement = if (wide) Arrangement.Bottom else Arrangement.Top,
                ) {
                    Text(
                        text = stringResource(R.string.game_jar_card_title),
                        color = Color.White,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val readout: @Composable (Modifier) -> Unit = { readoutModifier ->
                AnimatedContent(
                    targetState = mode,
                    modifier = readoutModifier,
                    transitionSpec = {
                        (fadeIn(tween(220)) togetherWith fadeOut(tween(140)))
                            .using(SizeTransform(clip = false) { _, _ -> WorkshopDownloadMotion.cardSizeSpring })
                    },
                    label = "gameJarCardBodyMode",
                ) { activeMode ->
                    when (activeMode) {
                        GameJarCardMode.IDLE -> GameJarIdleReadout(
                            onOpenImportPicker = onOpenImportPicker,
                        )
                        GameJarCardMode.TRANSFER -> GameJarTransferReadout(
                            snapshot = snapshot,
                            onPause = onPause,
                            onResume = onResume,
                        )
                        GameJarCardMode.FAILED -> GameJarFailedReadout(
                            snapshot = snapshot,
                            onRetry = onRetry,
                            onOpenSteamLoginDownload = onOpenSteamLoginDownload,
                            onImportLocalFile = onImportLocalFile,
                        )
                    }
                }
            }
            val compactHeaderMinHeight by animateDpAsState(
                targetValue = if (mode == GameJarCardMode.TRANSFER) 104.dp else 94.dp,
                animationSpec = tween(260, easing = FastOutSlowInEasing),
                label = "gameJarCompactHeaderMinHeight",
            )
            if (wide) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    headerTitle(Modifier.weight(0.44f).heightIn(min = 140.dp))
                    readout(Modifier.weight(0.56f))
                }
            } else {
                Column {
                    headerTitle(Modifier.fillMaxWidth().heightIn(min = compactHeaderMinHeight))
                    readout(Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun GameJarIdleReadout(
    onOpenImportPicker: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Button(
            onClick = onOpenImportPicker,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(
                imageVector = Icons.Download,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.game_jar_card_action_install),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun GameJarFailedReadout(
    snapshot: GameJarDownloadSnapshot,
    onRetry: () -> Unit,
    onOpenSteamLoginDownload: () -> Unit,
    onImportLocalFile: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = colors.errorContainer,
            contentColor = colors.onErrorContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = stringResource(R.string.workshop_detail_error),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = snapshot.errorMessage?.resolve()
                        ?: stringResource(R.string.workshop_download_task_message_failed),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (snapshot.requiresSteamLogin) {
                Button(
                    onClick = onOpenSteamLoginDownload,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = stringResource(R.string.game_jar_card_action_steam_login),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Button(
                    onClick = onRetry,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = stringResource(R.string.workshop_action_retry),
                        maxLines = 1,
                    )
                }
            }
            OutlinedButton(onClick = onImportLocalFile) {
                Text(
                    text = stringResource(R.string.game_jar_card_action_local_import),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun GameJarTransferReadout(
    snapshot: GameJarDownloadSnapshot,
    onPause: () -> Unit,
    onResume: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val view = LocalView.current
    val paused = snapshot.isPaused
    val importing = snapshot.status == GameJarDownloadStatus.IMPORTING
    val trace = snapshot.trace
    val activeNetColor = scheme.primary
    val activeDiskColor = if (scheme.surface.luminance() < 0.5f) Color(0xFF9AD6AC) else Color(0xFF357356)
    val netColor by animateColorAsState(
        targetValue = if (paused) scheme.outline else activeNetColor,
        animationSpec = tween(280, easing = FastOutSlowInEasing),
        label = "gameJarTransferNetColor",
    )
    val diskColor by animateColorAsState(
        targetValue = if (paused) scheme.outline.copy(alpha = 0.72f) else activeDiskColor,
        animationSpec = tween(280, easing = FastOutSlowInEasing),
        label = "gameJarTransferDiskColor",
    )
    val graphEnergy by animateFloatAsState(
        targetValue = if (paused || importing) 0.42f else 1f,
        animationSpec = tween(340, easing = FastOutSlowInEasing),
        label = "gameJarTransferGraphEnergy",
    )
    val sampleAdvance = remember { Animatable(1f) }
    var animatedRevision by remember { mutableIntStateOf(trace.revision) }
    LaunchedEffect(trace.revision) {
        if (trace.revision > 0) {
            sampleAdvance.snapTo(0f)
            animatedRevision = trace.revision
            sampleAdvance.animateTo(1f, tween(260, easing = FastOutSlowInEasing))
        } else {
            animatedRevision = 0
            sampleAdvance.snapTo(1f)
        }
    }
    val targetHi = remember(trace.samples) {
        (trace.samples.maxOfOrNull {
            maxOf(it.networkBytesPerSecond ?: 0L, it.diskBytesPerSecond ?: 0L)
        } ?: 0L).coerceAtLeast(1L).toFloat()
    }
    val animatedHi by animateFloatAsState(
        targetValue = targetHi,
        animationSpec = tween(260, easing = FastOutSlowInEasing),
        label = "gameJarTransferChartScale",
    )
    val latest = if (paused) GameJarTransferRateSample(0L, 0L) else trace.samples.lastOrNull()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GameJarMetric(R.string.transfer_network, latest?.networkBytesPerSecond, Modifier.weight(1f))
            GameJarMetric(R.string.transfer_peak, trace.peakNetworkBytesPerSecond, Modifier.weight(1f))
            GameJarMetric(R.string.transfer_disk, latest?.diskBytesPerSecond, Modifier.weight(1f))
        }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .clipToBounds()
                .graphicsLayer { alpha = 0.35f + 0.65f * graphEnergy },
        ) {
            val hi = animatedHi.coerceAtLeast(1f)
            val step = size.width / 36f
            // Hold advance at 0 on the first frame after revision increments so bars never
            // snap left for 1 frame before LaunchedEffect resets sampleAdvance to 0.
            val advance = if (trace.revision > 0 && animatedRevision != trace.revision) {
                0f
            } else {
                sampleAdvance.value
            }
            val slideShift = (1f - advance) * step
            fun y(value: Long, heightScale: Float = 1f) =
                size.height * (1f - 0.92f * graphEnergy * heightScale * value.toFloat() / hi)
            drawLine(scheme.outlineVariant, Offset(0f, size.height), Offset(size.width, size.height))
            var previous: Offset? = null
            val lastIdx = trace.samples.lastIndex
            trace.samples.forEachIndexed { index, sample ->
                val isNewest = index == lastIdx && trace.revision > 0
                val x = (36 - trace.samples.size + index + 0.5f) * step + slideShift
                val barScale = if (isNewest) advance else 1f
                sample.networkBytesPerSecond?.let { speed ->
                    val top = y(speed, barScale)
                    val barHeight = (size.height - top).coerceAtLeast(0f)
                    if (barHeight > 0.5f) {
                        drawRoundRect(
                            color = netColor.copy(alpha = 0.68f),
                            topLeft = Offset(x - step * 0.32f, top),
                            size = Size(step * 0.64f, barHeight),
                            cornerRadius = CornerRadius(step * 0.22f, step * 0.22f),
                        )
                    }
                }
                val point = sample.diskBytesPerSecond?.let { Offset(x, y(it, barScale)) }
                if (point != null) {
                    previous?.let { prev -> drawLine(diskColor, prev, point, 1.6.dp.toPx()) }
                }
                previous = point
            }
        }
        GameJarProgressRails(snapshot = snapshot, netColor = netColor, diskColor = diskColor)
        Row(
            modifier = Modifier.heightIn(min = 40.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val total = snapshot.totalBytes?.takeIf { it > 0L }
            val speed = trace.progressBytesPerSecond
            val eta = if (
                snapshot.status == GameJarDownloadStatus.DOWNLOADING &&
                total != null &&
                total > snapshot.downloadedBytes &&
                speed != null &&
                speed > 0L
            ) {
                DateUtils.formatElapsedTime(ceil((total - snapshot.downloadedBytes).toDouble() / speed).toLong())
            } else {
                null
            }
            val footer = when {
                importing -> stringResource(R.string.game_jar_card_importing_footer)
                paused -> stringResource(R.string.quick_start_steam_download_paused)
                snapshot.status == GameJarDownloadStatus.CONNECTING ||
                    snapshot.status == GameJarDownloadStatus.RESOLVING ->
                    snapshot.statusMessage?.resolve()
                        ?: stringResource(R.string.quick_start_steam_download_waiting_detail)
                eta != null -> stringResource(R.string.transfer_eta, eta)
                else -> stringResource(R.string.transfer_eta, "—")
            }
            val footerKey = when {
                importing -> "importing"
                paused -> "paused"
                snapshot.status == GameJarDownloadStatus.CONNECTING ||
                    snapshot.status == GameJarDownloadStatus.RESOLVING -> "connecting"
                else -> "eta"
            }
            if (importing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(15.dp),
                    strokeWidth = 2.dp,
                    color = scheme.primary,
                )
            }
            SlidingTextSwap(
                text = footer,
                transitionKey = footerKey,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!importing) {
                val actionEnabled = snapshot.canPauseOrResume
                val actionContainerColor by animateColorAsState(
                    targetValue = if (paused) scheme.primary else scheme.secondaryContainer,
                    animationSpec = WorkshopDownloadMotion.colorSpec,
                    label = "gameJarTransferActionContainer",
                )
                val actionContentColor by animateColorAsState(
                    targetValue = if (paused) scheme.onPrimary else scheme.onSecondaryContainer,
                    animationSpec = WorkshopDownloadMotion.colorSpec,
                    label = "gameJarTransferActionContent",
                )
                val buttonLabel = if (paused) {
                    stringResource(R.string.workshop_action_continue)
                } else {
                    stringResource(R.string.workshop_action_pause)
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
                    AnimatedContent(
                        targetState = paused,
                        transitionSpec = { WorkshopDownloadMotion.iconSwapTransition() },
                        label = "gameJarTransferActionIcon",
                    ) { isPaused ->
                        Icon(
                            painter = painterResource(if (isPaused) R.drawable.ic_play_arrow else R.drawable.ic_pause),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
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
private fun GameJarMetric(
    @StringRes label: Int,
    speed: Long?,
    modifier: Modifier,
) {
    Column(modifier) {
        Text(
            text = stringResource(label),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = speed?.let { stringResource(R.string.workshop_download_speed_format, formatTransferBytes(it)) } ?: "—",
            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
internal fun GameJarProgressRails(
    snapshot: GameJarDownloadSnapshot,
    netColor: Color = MaterialTheme.colorScheme.primary,
    diskColor: Color = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFF9AD6AC) else Color(0xFF357356),
) {
    val activeWaiting = snapshot.status == GameJarDownloadStatus.CONNECTING ||
        snapshot.status == GameJarDownloadStatus.RESOLVING ||
        snapshot.status == GameJarDownloadStatus.DOWNLOADING
    val importing = snapshot.status == GameJarDownloadStatus.IMPORTING
    GameJarTransferRail(
        label = R.string.transfer_data,
        bytes = snapshot.downloadedBytes.takeIf { snapshot.totalBytes != null || it > 0L },
        total = snapshot.totalBytes,
        color = netColor,
        indeterminateWhenUnknown = activeWaiting,
    )
    GameJarTransferRail(
        label = R.string.transfer_files,
        bytes = snapshot.writeProgressBytes,
        total = snapshot.totalBytes,
        color = diskColor,
        indeterminateWhenUnknown = importing,
        percentOverride = if (importing) snapshot.importProgressPercent else null,
    )
}

@Composable
private fun GameJarTransferRail(
    @StringRes label: Int,
    bytes: Long?,
    total: Long?,
    color: Color,
    indeterminateWhenUnknown: Boolean,
    percentOverride: Int? = null,
) {
    val knownTotal = total?.takeIf { it > 0L }
    val clampedOverride = percentOverride?.coerceIn(0, 100)
    val fraction = when {
        clampedOverride != null -> clampedOverride / 100.0
        bytes != null && knownTotal != null -> (bytes.toDouble() / knownTotal).coerceIn(0.0, 1.0)
        else -> null
    }
    val detail = when {
        clampedOverride != null -> "$clampedOverride%"
        bytes == null -> "—"
        knownTotal == null -> formatTransferBytes(bytes)
        else -> "${formatTransferBytes(bytes)} / ${formatTransferBytes(knownTotal)} · ${((fraction ?: 0.0) * 100).toInt()}%"
    }
    val railState = when {
        fraction != null -> 2
        indeterminateWhenUnknown -> 1
        else -> 0
    }
    val displayed by animateFloatAsState(
        targetValue = (fraction ?: 0.0).toFloat(),
        animationSpec = tween(360, easing = LinearOutSlowInEasing),
        label = "gameJarTransferRail",
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(label), style = MaterialTheme.typography.labelSmall)
        Text(detail, style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"))
    }
    AnimatedContent(
        targetState = railState,
        transitionSpec = {
            fadeIn(tween(200, easing = FastOutSlowInEasing)) togetherWith
                fadeOut(tween(140, easing = FastOutSlowInEasing))
        },
        label = "gameJarTransferRailMode",
    ) { modeState ->
        when (modeState) {
            2 -> LinearProgressIndicator(
                progress = { displayed },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = color,
            )

            1 -> LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = color.copy(alpha = 0.78f),
                trackColor = MaterialTheme.colorScheme.outlineVariant,
            )

            else -> Spacer(
                Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp)),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GameJarDownloadTaskSheet(
    snapshot: GameJarDownloadSnapshot,
    onDismiss: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onSetWattAcceleration: (Boolean) -> Unit,
) {
    val activity = LocalActivity.current
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val view = LocalView.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    var pendingAccelerationEnabled by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val cover = rememberStsStoreCover()
    val coverAlpha by animateFloatAsState(
        targetValue = if (cover != null) 1f else 0f,
        animationSpec = tween(200),
        label = "gameJarSheetCoverAlpha",
    )
    val statusColor by animateColorAsState(
        targetValue = if (snapshot.isFailed) colors.error else colors.primary,
        animationSpec = WorkshopDownloadMotion.colorSpec,
        label = "gameJarSheetStatusColor",
    )
    val technicalArrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(240, easing = FastOutSlowInEasing),
        label = "gameJarSheetTechnicalChevron",
    )
    val exportLogLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val path = snapshot.logFilePath
        if (uri != null && !path.isNullOrBlank() && activity != null) {
            exportGameJarLog(activity, File(path), uri)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surfaceContainerLow,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .animateContentSize(animationSpec = WorkshopDownloadMotion.cardSizeSpring),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CardDefaults.shape),
                    ) {
                        StsCoverBackdrop(
                            cover = cover,
                            coverAlpha = coverAlpha,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        SlidingTextSwap(
                            text = snapshot.statusLabel(),
                            style = type.labelMedium,
                            color = statusColor,
                            maxLines = 1,
                        )
                        Text(
                            text = stringResource(R.string.game_jar_card_title),
                            style = type.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(painterResource(R.drawable.ic_close), stringResource(R.string.common_action_close))
                    }
                }

                AnimatedContent(
                    targetState = snapshot.isFailed,
                    transitionSpec = {
                        (fadeIn(tween(220, easing = FastOutSlowInEasing)) togetherWith
                            fadeOut(tween(150, easing = FastOutSlowInEasing)))
                            .using(SizeTransform(clip = false) { _, _ -> WorkshopDownloadMotion.cardSizeSpring })
                    },
                    label = "gameJarSheetBodyMode",
                ) { isFailed ->
                    if (isFailed) {
                        Surface(shape = RoundedCornerShape(16.dp), color = colors.errorContainer) {
                            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(stringResource(R.string.workshop_detail_error), style = type.labelMedium)
                                Text(
                                    text = snapshot.errorMessage?.resolve()
                                        ?: stringResource(R.string.workshop_download_task_message_failed),
                                    style = type.bodyMedium,
                                )
                            }
                        }
                    } else {
                        val latestSpeed = snapshot.trace.samples.lastOrNull()?.networkBytesPerSecond
                            ?.takeIf { snapshot.status == GameJarDownloadStatus.DOWNLOADING }
                        var lastSpeed by remember { mutableStateOf(latestSpeed) }
                        SideEffect {
                            if (latestSpeed != null) lastSpeed = latestSpeed
                        }
                        Surface(shape = RoundedCornerShape(16.dp), color = colors.surfaceContainer) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .animateContentSize(animationSpec = WorkshopDownloadMotion.cardSizeSpring)
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                GameJarProgressRails(snapshot)
                                AnimatedVisibility(
                                    visible = latestSpeed != null,
                                    enter = fadeIn(tween(200)) + expandVertically(
                                        animationSpec = WorkshopDownloadMotion.cardSizeSpring,
                                        expandFrom = Alignment.Top,
                                    ),
                                    exit = fadeOut(tween(140)) + shrinkVertically(
                                        animationSpec = WorkshopDownloadMotion.cardSizeSpring,
                                        shrinkTowards = Alignment.Top,
                                    ),
                                    label = "gameJarSheetLatestSpeedVisibility",
                                ) {
                                    (latestSpeed ?: lastSpeed)?.let { speed ->
                                        GameJarSheetFact(
                                            label = stringResource(R.string.transfer_network),
                                            value = stringResource(
                                                R.string.workshop_download_speed_format,
                                                formatTransferBytes(speed),
                                            ),
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = stringResource(R.string.quick_start_steam_acceleration_enabled_title),
                                            style = type.titleSmall,
                                        )
                                        Text(
                                            text = stringResource(R.string.quick_start_steam_acceleration_desc),
                                            style = type.bodySmall,
                                            color = colors.onSurfaceVariant,
                                        )
                                    }
                                    Switch(
                                        checked = snapshot.wattAccelerationEnabled,
                                        enabled = snapshot.accelerationSwitchEnabled && !snapshot.isPaused &&
                                            snapshot.status != GameJarDownloadStatus.IMPORTING,
                                        onCheckedChange = { enabled -> pendingAccelerationEnabled = enabled },
                                    )
                                }
                            }
                        }
                    }
                }

                Surface(shape = RoundedCornerShape(16.dp), color = colors.surfaceContainer) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { expanded = !expanded }
                                .heightIn(min = 52.dp)
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                        ) {
                            Icon(painterResource(R.drawable.ic_log), null, Modifier.size(18.dp))
                            Text(stringResource(R.string.transfer_technical), Modifier.weight(1f), style = type.titleSmall)
                            Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.rotate(technicalArrowRotation))
                        }
                        AnimatedVisibility(expanded) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                GameJarSheetFact(
                                    label = stringResource(R.string.game_jar_sheet_app_depot_label),
                                    value = snapshot.depotId?.let { "$STS_APP_ID / $it" } ?: STS_APP_ID,
                                )
                                GameJarSheetFact(
                                    label = stringResource(R.string.game_jar_sheet_source_label),
                                    value = stringResource(
                                        if (snapshot.mode == GameJarDownloadMode.AUTHENTICATED) {
                                            R.string.game_jar_sheet_source_steam
                                        } else {
                                            R.string.game_jar_sheet_source_auto
                                        },
                                    ),
                                )
                                snapshot.totalChunks?.let { total ->
                                    GameJarSheetFact(
                                        label = stringResource(R.string.workshop_detail_chunks),
                                        value = "${snapshot.completedChunks ?: 0} / $total",
                                    )
                                }
                                if (snapshot.errorClass.isNotBlank()) {
                                    GameJarSheetFact(
                                        label = stringResource(R.string.workshop_detail_type),
                                        value = snapshot.errorClass,
                                    )
                                }
                                Row {
                                    TextButton(
                                        onClick = {
                                            val logFile = snapshot.logFilePath?.let(::File)?.takeIf(File::isFile)
                                            if (logFile != null) {
                                                exportLogLauncher.launch(logFile.name)
                                            } else if (activity != null) {
                                                Toast.makeText(
                                                    activity,
                                                    R.string.game_jar_sheet_log_unavailable,
                                                    Toast.LENGTH_SHORT,
                                                ).show()
                                            }
                                        },
                                    ) {
                                        Text(stringResource(R.string.workshop_action_export_log))
                                    }
                                    TextButton(
                                        onClick = {
                                            val logFile = snapshot.logFilePath?.let(::File)?.takeIf(File::isFile)
                                            if (logFile != null && activity != null) {
                                                shareGameJarLog(activity, logFile)
                                            } else if (activity != null) {
                                                Toast.makeText(
                                                    activity,
                                                    R.string.game_jar_sheet_log_unavailable,
                                                    Toast.LENGTH_SHORT,
                                                ).show()
                                            }
                                        },
                                    ) {
                                        Text(stringResource(R.string.workshop_action_share_log))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            val primarySheetAction = when {
                snapshot.isFailed -> 0
                snapshot.isPaused -> 1
                snapshot.canPauseOrResume -> 2
                else -> 3
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AnimatedVisibility(
                    visible = snapshot.isActive || snapshot.isFailed,
                    enter = fadeIn(tween(180)),
                    exit = fadeOut(tween(140)),
                    label = "gameJarSheetCancelActionVisibility",
                ) {
                    TextButton(
                        onClick = {
                            WorkshopDownloadHaptics.onActionTap(view)
                            onCancel()
                            onDismiss()
                        },
                        enabled = snapshot.status != GameJarDownloadStatus.IMPORTING,
                    ) {
                        Text(stringResource(R.string.workshop_action_cancel_task), color = colors.error)
                    }
                }
                Spacer(Modifier.weight(1f))
                AnimatedContent(
                    targetState = primarySheetAction,
                    transitionSpec = {
                        fadeIn(tween(200, easing = FastOutSlowInEasing)) togetherWith
                            fadeOut(tween(130, easing = FastOutSlowInEasing)) using
                            SizeTransform(clip = false)
                    },
                    label = "gameJarSheetPrimaryAction",
                ) { action ->
                    when (action) {
                        0 -> Button(
                            onClick = {
                                WorkshopDownloadHaptics.onActionTap(view)
                                onRetry()
                            },
                        ) {
                            Text(stringResource(R.string.workshop_action_retry))
                        }

                        1 -> Button(
                            onClick = {
                                WorkshopDownloadHaptics.onActionTap(view)
                                onResume()
                            },
                        ) {
                            Text(stringResource(R.string.workshop_action_continue))
                        }

                        2 -> Button(
                            onClick = {
                                WorkshopDownloadHaptics.onActionTap(view)
                                onPause()
                            },
                        ) {
                            Text(stringResource(R.string.workshop_action_pause))
                        }

                        else -> FilledTonalButton(onClick = onDismiss) {
                            Text(stringResource(R.string.common_action_close))
                        }
                    }
                }
            }
        }
    }

    pendingAccelerationEnabled?.let { enabled ->
        AlertDialog(
            onDismissRequest = { pendingAccelerationEnabled = null },
            title = { Text(stringResource(R.string.quick_start_steam_acceleration_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        if (enabled) {
                            R.string.quick_start_steam_acceleration_confirm_enable_message
                        } else {
                            R.string.quick_start_steam_acceleration_confirm_disable_message
                        },
                    ),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingAccelerationEnabled = null
                        onSetWattAcceleration(enabled)
                    },
                ) {
                    Text(stringResource(R.string.quick_start_steam_acceleration_confirm_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingAccelerationEnabled = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun GameJarSheetFact(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            modifier = Modifier.weight(1.25f),
        )
    }
}

@Composable
private fun GameJarDownloadSnapshot.statusLabel(): String = when (status) {
    GameJarDownloadStatus.IDLE -> ""
    GameJarDownloadStatus.CONNECTING -> stringResource(R.string.quick_start_steam_download_connecting)
    GameJarDownloadStatus.RESOLVING -> stringResource(R.string.quick_start_steam_download_resolving)
    GameJarDownloadStatus.DOWNLOADING -> stringResource(R.string.workshop_download_task_message_downloading)
    GameJarDownloadStatus.PAUSED -> stringResource(R.string.quick_start_steam_download_paused)
    GameJarDownloadStatus.IMPORTING -> stringResource(R.string.quick_start_steam_importing_jar)
    GameJarDownloadStatus.FAILED -> stringResource(R.string.workshop_download_task_message_failed)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GameJarImportPickerSheet(
    steamLoggedIn: Boolean,
    onDismiss: () -> Unit,
    onStartAutoDownload: () -> Unit,
    onStartSteamDownload: () -> Unit,
    onImportLocalFile: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.game_jar_picker_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = stringResource(R.string.game_jar_picker_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }

            GameJarImportChoiceTile(
                title = stringResource(R.string.game_jar_picker_auto_title),
                subtitle = stringResource(R.string.game_jar_picker_auto_subtitle),
                highlighted = true,
                onClick = {
                    onDismiss()
                    onStartAutoDownload()
                },
            )

            GameJarImportChoiceTile(
                title = stringResource(R.string.game_jar_picker_steam_title),
                subtitle = stringResource(
                    if (steamLoggedIn) {
                        R.string.game_jar_picker_steam_logged_in_subtitle
                    } else {
                        R.string.game_jar_picker_steam_logged_out_subtitle
                    },
                ),
                highlighted = false,
                onClick = {
                    onDismiss()
                    onStartSteamDownload()
                },
            )

            GameJarImportChoiceTile(
                title = stringResource(R.string.game_jar_picker_local_title),
                subtitle = stringResource(R.string.game_jar_picker_local_subtitle),
                highlighted = false,
                onClick = {
                    onDismiss()
                    onImportLocalFile()
                },
            )

            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.game_jar_picker_later))
            }
        }
    }
}

@Composable
private fun GameJarImportChoiceTile(
    title: String,
    subtitle: String,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(onClick = onClick),
        shape = shape,
        color = if (highlighted) {
            lerp(colors.surfaceContainer, colors.primaryContainer, 0.35f)
        } else {
            colors.surfaceContainer
        },
        border = if (highlighted) {
            BorderStroke(1.dp, colors.primary.copy(alpha = 0.45f))
        } else {
            BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.4f))
        },
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun GameJarBackgroundMiniBar(
    snapshot: GameJarDownloadSnapshot,
    onClick: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val paused = snapshot.isPaused
    val importing = snapshot.status == GameJarDownloadStatus.IMPORTING
    val percent = if (importing) snapshot.importProgressPercent else snapshot.progressPercent
    val total = snapshot.totalBytes?.takeIf { it > 0L }
    val latestSpeed = snapshot.trace.samples.lastOrNull()?.networkBytesPerSecond
    val containerColor by animateColorAsState(
        targetValue = if (paused) {
            lerp(scheme.surfaceContainerHigh, scheme.surfaceContainerHighest, 0.35f)
        } else {
            lerp(scheme.surfaceContainerHigh, scheme.primaryContainer, 0.35f)
        },
        animationSpec = WorkshopDownloadMotion.colorSpec,
        label = "gameJarMiniBarContainerColor",
    )
    val borderColor by animateColorAsState(
        targetValue = if (paused) scheme.outlineVariant else scheme.primary.copy(alpha = 0.4f),
        animationSpec = WorkshopDownloadMotion.colorSpec,
        label = "gameJarMiniBarBorderColor",
    )
    val leadingTint by animateColorAsState(
        targetValue = if (paused) scheme.onSurfaceVariant else scheme.primary,
        animationSpec = WorkshopDownloadMotion.colorSpec,
        label = "gameJarMiniBarLeadingTint",
    )
    val actionTint by animateColorAsState(
        targetValue = if (paused) scheme.primary else scheme.onSurfaceVariant,
        animationSpec = WorkshopDownloadMotion.colorSpec,
        label = "gameJarMiniBarActionTint",
    )
    val progressColor by animateColorAsState(
        targetValue = if (paused) scheme.outline else scheme.primary,
        animationSpec = WorkshopDownloadMotion.colorSpec,
        label = "gameJarMiniBarProgressColor",
    )
    val hasDeterminateProgress = percent != null && (total != null || importing)
    val animatedProgress by animateFloatAsState(
        targetValue = ((percent ?: 0).coerceIn(0, 100) / 100f),
        animationSpec = WorkshopDownloadMotion.progressSpec,
        label = "gameJarMiniBarProgress",
    )
    val progressRailMode = when {
        hasDeterminateProgress -> 2
        !paused -> 1
        else -> 0
    }
    val leadingIconMode = when {
        importing -> 2
        paused -> 0
        else -> 1
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        border = BorderStroke(width = 1.dp, color = borderColor),
        shadowElevation = 6.dp,
    ) {
        Column(
            modifier = Modifier
                .animateContentSize(animationSpec = WorkshopDownloadMotion.cardSizeSpring)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AnimatedContent(
                    targetState = leadingIconMode,
                    transitionSpec = { WorkshopDownloadMotion.iconSwapTransition() },
                    label = "gameJarMiniBarLeadingIcon",
                ) { iconMode ->
                    when (iconMode) {
                        2 -> CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = leadingTint,
                        )

                        1 -> WorkshopAnimatedDownloadArrow(
                            color = leadingTint,
                            size = 18.dp,
                            animating = true,
                        )

                        else -> Icon(
                            imageVector = Icons.Download,
                            contentDescription = null,
                            tint = leadingTint,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    SlidingTextSwap(
                        text = when {
                            importing -> stringResource(R.string.game_jar_mini_bar_importing_title)
                            paused -> stringResource(R.string.game_jar_mini_bar_paused_title)
                            else -> stringResource(R.string.game_jar_mini_bar_downloading_title)
                        },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val subtitle = when {
                        importing -> "${snapshot.importProgressPercent ?: 0}%"
                        total != null && paused -> stringResource(
                            R.string.game_jar_mini_bar_paused_sub,
                            formatTransferBytes(snapshot.downloadedBytes),
                            formatTransferBytes(total),
                        )
                        total != null -> {
                            val speedStr = latestSpeed?.let {
                                stringResource(R.string.workshop_download_speed_format, formatTransferBytes(it))
                            } ?: (percent?.let { "$it%" } ?: "—")
                            stringResource(
                                R.string.game_jar_mini_bar_progress_sub,
                                formatTransferBytes(snapshot.downloadedBytes),
                                formatTransferBytes(total),
                                speedStr,
                            )
                        }
                        else -> stringResource(R.string.game_jar_mini_bar_connecting_sub)
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                AnimatedVisibility(
                    visible = snapshot.canPauseOrResume,
                    enter = fadeIn(tween(180)),
                    exit = fadeOut(tween(120)),
                    label = "gameJarMiniBarActionVisibility",
                ) {
                    IconButton(
                        onClick = { if (paused) onResume() else onPause() },
                        modifier = Modifier.size(34.dp),
                    ) {
                        AnimatedContent(
                            targetState = paused,
                            transitionSpec = { WorkshopDownloadMotion.iconSwapTransition() },
                            label = "gameJarMiniBarActionIcon",
                        ) { isPaused ->
                            Icon(
                                painter = painterResource(if (isPaused) R.drawable.ic_play_arrow else R.drawable.ic_pause),
                                contentDescription = stringResource(
                                    if (isPaused) R.string.workshop_action_continue else R.string.workshop_action_pause,
                                ),
                                tint = actionTint,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
            AnimatedContent(
                targetState = progressRailMode,
                transitionSpec = {
                    fadeIn(tween(200, easing = FastOutSlowInEasing)) togetherWith
                        fadeOut(tween(140, easing = FastOutSlowInEasing))
                },
                label = "gameJarMiniBarProgressRailMode",
            ) { railMode ->
                when (railMode) {
                    2 -> LinearProgressIndicator(
                        progress = { animatedProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = progressColor,
                    )

                    1 -> LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = progressColor,
                    )

                    else -> Spacer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .background(scheme.outlineVariant.copy(alpha = 0.55f), RoundedCornerShape(999.dp)),
                    )
                }
            }
        }
    }
}

@Composable
internal fun OptionalFirstRunSetupCard(
    onOpenWizard: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.game_jar_optional_setup_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(R.string.game_jar_optional_setup_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    onClick = onOpenWizard,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text(stringResource(R.string.game_jar_optional_setup_open))
                }
                OutlinedButton(
                    onClick = onDismiss,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text(stringResource(R.string.game_jar_optional_setup_dismiss))
                }
            }
        }
    }
}

private fun exportGameJarLog(activity: Activity, source: File, destinationUri: Uri) {
    runCatching {
        activity.contentResolver.openOutputStream(destinationUri)?.use { out ->
            source.inputStream().use { input -> input.copyTo(out) }
        } ?: error("Cannot open output stream")
    }.onSuccess {
        Toast.makeText(activity, R.string.game_jar_sheet_log_exported, Toast.LENGTH_SHORT).show()
    }.onFailure { error ->
        Toast.makeText(
            activity,
            activity.getString(R.string.game_jar_sheet_log_export_failed, error.message ?: error.javaClass.simpleName),
            Toast.LENGTH_LONG,
        ).show()
    }
}

private fun shareGameJarLog(activity: Activity, source: File) {
    runCatching {
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", source)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        activity.startActivity(
            Intent.createChooser(shareIntent, activity.getString(R.string.game_jar_sheet_log_share_title)),
        )
    }.onFailure { error ->
        Toast.makeText(
            activity,
            activity.getString(R.string.game_jar_sheet_log_export_failed, error.message ?: error.javaClass.simpleName),
            Toast.LENGTH_LONG,
        ).show()
    }
}

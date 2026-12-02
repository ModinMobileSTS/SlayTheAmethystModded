package io.stamethyst.ui.workshop

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import io.stamethyst.R
import io.stamethyst.backend.workshop.WorkshopPreviewCacheStore
import io.stamethyst.ui.RemoteBitmapCacheStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal data class WorkshopDownloadFlightPayload(
    val publishedFileId: ULong,
    val title: String,
    val previewUrl: String = "",
)

internal data class ActiveWorkshopDownloadFlight(
    val id: Long,
    val publishedFileId: ULong,
    val previewUrl: String,
    val startCenter: Offset,
    val targetCenter: Offset,
    val delayMillis: Long,
)

internal val LocalWorkshopDownloadFlightController =
    staticCompositionLocalOf<WorkshopDownloadFlightController?> { null }

@Stable
internal class WorkshopDownloadFlightController {
    private var nextFlightId = 1L
    private val targetAnchors = LinkedHashMap<String, Offset>()
    private val recentOrigins = LinkedHashMap<ULong, Offset>()
    private var lastTappedOrigin: Offset? = null

    val activeFlights = mutableStateListOf<ActiveWorkshopDownloadFlight>()
    var landingPulseVersion by mutableIntStateOf(0)
        private set

    fun registerTarget(key: String, centerInRoot: Offset) {
        if (!centerInRoot.isValidOffset()) return
        targetAnchors[key] = centerInRoot
    }

    fun unregisterTarget(key: String) {
        targetAnchors.remove(key)
    }

    fun recordOrigin(publishedFileId: ULong, centerInRoot: Offset) {
        if (!centerInRoot.isValidOffset()) return
        recentOrigins[publishedFileId] = centerInRoot
        lastTappedOrigin = centerInRoot
        if (recentOrigins.size > 48) {
            val oldest = recentOrigins.keys.firstOrNull()
            if (oldest != null) recentOrigins.remove(oldest)
        }
    }

    fun activeTargetCenter(): Offset? = targetAnchors.values.lastOrNull()

    /**
     * Launches one or more staggered flights towards the active Download Center anchor.
     * Returns true if an anchor was present and flights (or an immediate landing pulse) were triggered.
     */
    fun launchFlights(
        items: List<WorkshopDownloadFlightPayload>,
        animationsEnabled: Boolean = true,
    ): Boolean {
        val target = activeTargetCenter() ?: return false
        if (items.isEmpty()) return false
        if (!animationsEnabled) {
            notifyFlightLanded()
            return true
        }
        val batch = items.take(WorkshopDownloadMotion.MAX_STAGGERED_BATCH_FLIGHTS)
        var launched = false
        batch.forEachIndexed { index, item ->
            val start = recentOrigins[item.publishedFileId] ?: lastTappedOrigin ?: return@forEachIndexed
            if (activeFlights.size >= WorkshopDownloadMotion.MAX_CONCURRENT_FLIGHTS) {
                activeFlights.removeAt(0)
            }
            activeFlights.add(
                ActiveWorkshopDownloadFlight(
                    id = nextFlightId++,
                    publishedFileId = item.publishedFileId,
                    previewUrl = item.previewUrl,
                    startCenter = start,
                    targetCenter = target,
                    delayMillis = index * WorkshopDownloadMotion.FLIGHT_STAGGER_MS,
                ),
            )
            launched = true
        }
        if (!launched) {
            notifyFlightLanded()
        }
        return true
    }

    internal fun notifyFlightLanded() {
        landingPulseVersion++
    }

    internal fun finishFlight(flightId: Long) {
        activeFlights.removeAll { it.id == flightId }
    }
}

private fun Offset.isValidOffset(): Boolean =
    x.isFinite() && y.isFinite() && (x > 0f || y > 0f)

internal fun Modifier.registerDownloadCenterTarget(
    anchorKey: String,
    active: Boolean = true,
): Modifier = composed {
    val controller = LocalWorkshopDownloadFlightController.current
    DisposableEffect(controller, anchorKey, active) {
        if (!active) {
            controller?.unregisterTarget(anchorKey)
        }
        onDispose {
            controller?.unregisterTarget(anchorKey)
        }
    }
    if (!active) {
        this
    } else {
        this.onGloballyPositioned { coordinates ->
            if (coordinates.isAttached) {
                controller?.registerTarget(anchorKey, coordinates.boundsInRoot().center)
            }
        }
    }
}

internal fun Modifier.captureDownloadOrigin(
    onCenterChanged: (Offset) -> Unit,
): Modifier = this.onGloballyPositioned { coordinates ->
    if (coordinates.isAttached) {
        val center = coordinates.boundsInRoot().center
        if (center.isValidOffset()) {
            onCenterChanged(center)
        }
    }
}

internal fun computeFlightBezierPosition(
    start: Offset,
    target: Offset,
    fraction: Float,
    arcLiftPx: Float,
): Offset {
    val t = fraction.coerceIn(0f, 1f)
    val midX = (start.x + target.x) * 0.5f
    val horizontalBias = (target.x - start.x) * 0.14f
    val control = Offset(
        x = midX - horizontalBias,
        y = minOf(start.y, target.y) - arcLiftPx,
    )
    val oneMinusT = 1f - t
    val x = oneMinusT * oneMinusT * start.x + 2f * oneMinusT * t * control.x + t * t * target.x
    val y = oneMinusT * oneMinusT * start.y + 2f * oneMinusT * t * control.y + t * t * target.y
    return Offset(x, y)
}

@Composable
internal fun WorkshopDownloadFlightOverlay(
    controller: WorkshopDownloadFlightController,
    modifier: Modifier = Modifier,
) {
    var overlayOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    if (controller.activeFlights.isEmpty()) return
    Box(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coordinates ->
                if (coordinates.isAttached) {
                    overlayOriginInRoot = coordinates.positionInRoot()
                }
            },
    ) {
        controller.activeFlights.toList().forEach { flight ->
            androidx.compose.runtime.key(flight.id) {
                FlyingModToken(
                    flight = flight,
                    resolveTargetCenter = { controller.activeTargetCenter() ?: flight.targetCenter },
                    overlayOriginInRoot = overlayOriginInRoot,
                    onLanded = { controller.notifyFlightLanded() },
                    onFinished = { controller.finishFlight(flight.id) },
                )
            }
        }
    }
}

@Composable
private fun FlyingModToken(
    flight: ActiveWorkshopDownloadFlight,
    resolveTargetCenter: () -> Offset,
    overlayOriginInRoot: Offset,
    onLanded: () -> Unit,
    onFinished: () -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val tokenSize = 36.dp
    val halfTokenPx = with(density) { (tokenSize / 2).toPx() }
    val arcLiftPx = with(density) { 68.dp.toPx() }
    val progress = remember { Animatable(0f) }

    val cachedInMemory = remember(flight.previewUrl) {
        flight.previewUrl.takeIf(String::isNotBlank)?.let { RemoteBitmapCacheStore.peek(it) }
    }
    val thumbnail by produceState<Bitmap?>(cachedInMemory, flight.publishedFileId, flight.previewUrl) {
        if (value != null) return@produceState
        value = withContext(Dispatchers.IO) {
            WorkshopPreviewCacheStore.decodeCached(context.applicationContext, flight.publishedFileId)
                ?: flight.previewUrl.takeIf(String::isNotBlank)?.let { url ->
                    RemoteBitmapCacheStore.load(context.applicationContext, url)
                }
        }
    }

    LaunchedEffect(flight.id) {
        if (flight.delayMillis > 0L) {
            delay(flight.delayMillis)
        }
        var landedNotified = false
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = WorkshopDownloadMotion.FLIGHT_DURATION_MS,
                easing = FastOutSlowInEasing,
            ),
        ) {
            if (!landedNotified && value >= WorkshopDownloadMotion.FLIGHT_LANDING_THRESHOLD) {
                landedNotified = true
                onLanded()
            }
        }
        if (!landedNotified) {
            onLanded()
        }
        onFinished()
    }

    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier
            .size(tokenSize)
            .graphicsLayer {
                val p = progress.value
                val liveTarget = resolveTargetCenter()
                val pos = computeFlightBezierPosition(
                    start = flight.startCenter - overlayOriginInRoot,
                    target = liveTarget - overlayOriginInRoot,
                    fraction = p,
                    arcLiftPx = arcLiftPx,
                )
                translationX = pos.x - halfTokenPx
                translationY = pos.y - halfTokenPx
                val scale = when {
                    p < 0.22f -> 0.82f + (p / 0.22f) * 0.30f
                    else -> 1.12f - ((p - 0.22f) / 0.78f) * 0.78f
                }.coerceAtLeast(0.28f)
                scaleX = scale
                scaleY = scale
                alpha = when {
                    p < 0.08f -> p / 0.08f
                    p > 0.82f -> (1f - (p - 0.82f) / 0.18f).coerceIn(0f, 1f)
                    else -> 1f
                }
            },
        shape = CircleShape,
        color = scheme.primaryContainer,
        contentColor = scheme.onPrimaryContainer,
        shadowElevation = 6.dp,
        border = BorderStroke(1.5.dp, scheme.primary),
    ) {
        val bitmap = thumbnail
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(R.drawable.ic_workshop_download),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

package io.stamethyst.ui.workshop

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.stamethyst.R
import io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus
import io.stamethyst.backend.workshop.isActiveDownload
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun WorkshopDownloadCenterActionButton(
    activeDownloadTaskCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    anchorKey: String = "workshop-download-center",
    anchorActive: Boolean = true,
    aggregateProgress: Float? = null,
) {
    val controller = LocalWorkshopDownloadFlightController.current
    val view = LocalView.current
    val animationsEnabled = rememberDownloadAnimationsEnabled()
    val scheme = MaterialTheme.colorScheme

    val landingBounce = remember { Animatable(1f) }
    val pulseHalo = remember { Animatable(0f) }
    val landingVersion = controller?.landingPulseVersion ?: 0
    var handledLandingVersion by remember { mutableIntStateOf(landingVersion) }

    LaunchedEffect(landingVersion) {
        if (landingVersion <= handledLandingVersion) return@LaunchedEffect
        handledLandingVersion = landingVersion
        WorkshopDownloadHaptics.onFlightLanded(view)
        if (!animationsEnabled) return@LaunchedEffect
        launch {
            landingBounce.snapTo(1.22f)
            landingBounce.animateTo(1f, WorkshopDownloadMotion.landingBounceSpring)
        }
        launch {
            pulseHalo.snapTo(0f)
            pulseHalo.animateTo(1f, tween(420, easing = FastOutSlowInEasing))
            pulseHalo.snapTo(0f)
        }
    }

    val statusSnapshot = WorkshopDownloadCenterStore.taskStatuses.toMap()
    val preparingSnapshot = WorkshopDownloadCenterStore.preparingTaskIds.toMap()
    val trackedActiveIds = remember { mutableSetOf<ULong>() }
    var showAllCompletedCheck by remember { mutableStateOf(false) }

    LaunchedEffect(activeDownloadTaskCount, statusSnapshot, preparingSnapshot) {
        val currentActiveIds = statusSnapshot.entries
            .filter { (id, status) -> status.isActiveDownload() && id !in preparingSnapshot }
            .mapTo(HashSet()) { it.key }
        val completedFromTracked = trackedActiveIds.any { id ->
            statusSnapshot[id] == WorkshopDownloadTaskStatus.Completed
        }
        trackedActiveIds.clear()
        trackedActiveIds.addAll(currentActiveIds)

        if (activeDownloadTaskCount == 0 && completedFromTracked) {
            showAllCompletedCheck = true
            if (animationsEnabled) {
                launch {
                    pulseHalo.snapTo(0f)
                    pulseHalo.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
                    pulseHalo.snapTo(0f)
                }
            }
            delay(1300L)
            showAllCompletedCheck = false
        } else if (activeDownloadTaskCount > 0) {
            showAllCompletedCheck = false
        }
    }

    val animatedProgress by animateFloatAsState(
        targetValue = (aggregateProgress ?: 0f).coerceIn(0f, 1f),
        animationSpec = WorkshopDownloadMotion.progressSpec,
        label = "workshopHeaderDownloadAggregateProgress",
    )
    val indeterminateAngle = rememberIndeterminateSweepAngle(
        active = animationsEnabled && activeDownloadTaskCount > 0 && aggregateProgress == null,
    )

    val downloadCenterDescription = if (activeDownloadTaskCount > 0) {
        stringResource(R.string.workshop_download_center_with_active_tasks, activeDownloadTaskCount)
    } else {
        stringResource(R.string.workshop_download_center_title)
    }

    // Keep the outer layout strictly 48.dp so compact header tests and sibling alignment never shift.
    IconButton(
        onClick = onClick,
        modifier = modifier
            .size(48.dp)
            .registerDownloadCenterTarget(anchorKey = anchorKey, active = anchorActive),
    ) {
        val ringTrack = scheme.primary.copy(alpha = 0.16f)
        val ringActive = scheme.primary
        val badgeCutoutColor = scheme.surfaceContainerHigh
        Box(
            modifier = Modifier
                .size(40.dp)
                .drawBehind {
                    val halo = pulseHalo.value
                    if (halo > 0f && halo < 1f) {
                        val radius = 16.dp.toPx() + 6.5.dp.toPx() * halo
                        drawCircle(
                            color = ringActive.copy(alpha = (1f - halo) * 0.36f),
                            radius = radius,
                            style = Stroke(width = 2.dp.toPx() * (1f - halo * 0.4f)),
                        )
                    }
                    if (activeDownloadTaskCount > 0) {
                        drawProgressRing(
                            strokeWidthPx = 2.dp.toPx(),
                            trackColor = ringTrack,
                            progressColor = ringActive,
                            progress = if (aggregateProgress != null) animatedProgress else null,
                            indeterminateAngle = indeterminateAngle,
                            insetPx = 3.dp.toPx(),
                        )
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            BadgedBox(
                modifier = Modifier.graphicsLayer {
                    val s = landingBounce.value
                    scaleX = s
                    scaleY = s
                },
                badge = {
                    AnimatedVisibility(
                        visible = activeDownloadTaskCount > 0,
                        enter = scaleIn(
                            initialScale = 0.4f,
                            animationSpec = tween(180, easing = FastOutSlowInEasing),
                        ) + fadeIn(tween(160)),
                        exit = scaleOut(
                            targetScale = 0.4f,
                            animationSpec = tween(140, easing = FastOutSlowInEasing),
                        ) + fadeOut(tween(120)),
                    ) {
                        Badge(
                            modifier = Modifier.border(1.5.dp, badgeCutoutColor, CircleShape),
                        ) {
                            RollingCountText(count = activeDownloadTaskCount.coerceAtLeast(1))
                        }
                    }
                },
            ) {
                AnimatedContent(
                    targetState = showAllCompletedCheck,
                    transitionSpec = { WorkshopDownloadMotion.iconSwapTransition() },
                    label = "workshopHeaderDownloadIconState",
                ) { completedCheck ->
                    Icon(
                        painter = painterResource(
                            if (completedCheck) R.drawable.ic_workshop_installed else R.drawable.ic_workshop_download,
                        ),
                        contentDescription = downloadCenterDescription,
                        modifier = Modifier.size(22.dp),
                        tint = if (completedCheck) scheme.primary else LocalContentColor.current,
                    )
                }
            }
        }
    }
}

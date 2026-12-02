package io.stamethyst.ui.workshop

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.stamethyst.R
import io.stamethyst.ui.main.SlidingTextSwap
import kotlinx.coroutines.launch

private enum class DownloadButtonVisualMode {
    Preparing,
    NotDownloaded,
    UpdateAvailable,
    Queued,
    Downloading,
    Paused,
    Cancelling,
    DownloadFailed,
    Downloaded,
    UpdatePendingInstall,
    Unavailable,
}

private fun resolveVisualMode(
    state: WorkshopModDownloadState,
    preparing: Boolean,
): DownloadButtonVisualMode = if (preparing) {
    DownloadButtonVisualMode.Preparing
} else {
    when (state) {
        WorkshopModDownloadState.NotDownloaded -> DownloadButtonVisualMode.NotDownloaded
        WorkshopModDownloadState.UpdateAvailable -> DownloadButtonVisualMode.UpdateAvailable
        WorkshopModDownloadState.Queued -> DownloadButtonVisualMode.Queued
        WorkshopModDownloadState.Downloading -> DownloadButtonVisualMode.Downloading
        WorkshopModDownloadState.Paused -> DownloadButtonVisualMode.Paused
        WorkshopModDownloadState.Cancelling -> DownloadButtonVisualMode.Cancelling
        WorkshopModDownloadState.DownloadFailed -> DownloadButtonVisualMode.DownloadFailed
        WorkshopModDownloadState.Downloaded -> DownloadButtonVisualMode.Downloaded
        WorkshopModDownloadState.UpdatePendingInstall -> DownloadButtonVisualMode.UpdatePendingInstall
        WorkshopModDownloadState.Unavailable -> DownloadButtonVisualMode.Unavailable
    }
}

private fun DownloadButtonVisualMode.isInFlightTransfer(): Boolean =
    this == DownloadButtonVisualMode.Queued || this == DownloadButtonVisualMode.Downloading

private fun DownloadButtonVisualMode.isActiveOrPreparing(): Boolean =
    this == DownloadButtonVisualMode.Preparing ||
        this == DownloadButtonVisualMode.Queued ||
        this == DownloadButtonVisualMode.Downloading ||
        this == DownloadButtonVisualMode.Cancelling

private fun DownloadButtonVisualMode.iconDrawableRes(): Int = when (this) {
    DownloadButtonVisualMode.NotDownloaded,
    DownloadButtonVisualMode.Preparing,
    DownloadButtonVisualMode.Downloading -> R.drawable.ic_workshop_download
    DownloadButtonVisualMode.UpdateAvailable -> R.drawable.ic_workshop_update
    DownloadButtonVisualMode.Queued -> R.drawable.ic_workshop_queue
    DownloadButtonVisualMode.Paused -> R.drawable.ic_workshop_resume
    DownloadButtonVisualMode.Cancelling -> R.drawable.ic_workshop_cancelling
    DownloadButtonVisualMode.DownloadFailed -> R.drawable.ic_workshop_retry
    DownloadButtonVisualMode.Downloaded,
    DownloadButtonVisualMode.UpdatePendingInstall -> R.drawable.ic_workshop_installed
    DownloadButtonVisualMode.Unavailable -> R.drawable.ic_workshop_unavailable
}

@Composable
internal fun WorkshopDownloadActionButton(
    state: WorkshopModDownloadState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconOnly: Boolean = false,
    enabled: Boolean = state.canStartDownload,
    preparing: Boolean = false,
    progress: Float? = null,
    onOpenDownloadCenter: (() -> Unit)? = null,
) {
    val mode = resolveVisualMode(state, preparing)
    val canJumpToDownloadCenter = (mode.isInFlightTransfer() || mode == DownloadButtonVisualMode.Preparing) &&
        onOpenDownloadCenter != null
    val effectiveEnabled = when {
        canJumpToDownloadCenter -> true
        preparing -> false
        else -> enabled
    }
    val view = LocalView.current
    val effectiveOnClick: () -> Unit = {
        WorkshopDownloadHaptics.onActionTap(view)
        if (canJumpToDownloadCenter) {
            onOpenDownloadCenter()
        } else {
            onClick()
        }
    }

    if (iconOnly) {
        WorkshopIconOnlyDownloadButton(
            state = state,
            mode = mode,
            enabled = effectiveEnabled,
            progress = progress,
            onClick = effectiveOnClick,
            modifier = modifier,
        )
    } else {
        WorkshopCapsuleDownloadButton(
            state = state,
            mode = mode,
            enabled = effectiveEnabled,
            progress = progress,
            onClick = effectiveOnClick,
            modifier = modifier,
        )
    }
}

@Composable
private fun WorkshopIconOnlyDownloadButton(
    state: WorkshopModDownloadState,
    mode: DownloadButtonVisualMode,
    enabled: Boolean,
    progress: Float?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val view = LocalView.current
    val animationsEnabled = rememberDownloadAnimationsEnabled()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    var previousMode by remember { mutableStateOf(mode) }
    val celebrationProgress = remember { Animatable(0f) }
    val iconPopScale = remember { Animatable(1f) }
    val errorShakeOffset = remember { Animatable(0f) }

    LaunchedEffect(mode) {
        val wasActive = previousMode.isActiveOrPreparing()
        if (wasActive && (mode == DownloadButtonVisualMode.Downloaded || mode == DownloadButtonVisualMode.UpdatePendingInstall)) {
            WorkshopDownloadHaptics.onCompleted(view)
            if (animationsEnabled) {
                launch {
                    celebrationProgress.snapTo(0f)
                    celebrationProgress.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
                    celebrationProgress.snapTo(0f)
                }
                launch {
                    iconPopScale.snapTo(0.64f)
                    iconPopScale.animateTo(1f, WorkshopDownloadMotion.popInSpring)
                }
            }
        } else if (wasActive && mode == DownloadButtonVisualMode.DownloadFailed) {
            WorkshopDownloadHaptics.onFailed(view)
            if (animationsEnabled) {
                launch {
                    for (target in listOf(-4.5f, 4.5f, -3f, 2f, 0f)) {
                        errorShakeOffset.animateTo(target, tween(52, easing = FastOutSlowInEasing))
                    }
                }
            }
        }
        previousMode = mode
    }

    val pressScale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.90f else 1f,
        animationSpec = WorkshopDownloadMotion.pressScaleSpring,
        label = "workshopIconDownloadPressScale",
    )

    val containerColor by animateColorAsState(
        targetValue = when (mode) {
            DownloadButtonVisualMode.NotDownloaded -> scheme.primaryContainer.copy(alpha = if (enabled) 0.72f else 0.35f)
            DownloadButtonVisualMode.UpdateAvailable -> scheme.primaryContainer.copy(alpha = if (enabled) 0.88f else 0.4f)
            DownloadButtonVisualMode.Preparing -> scheme.secondaryContainer.copy(alpha = 0.65f)
            DownloadButtonVisualMode.Queued -> scheme.secondaryContainer.copy(alpha = 0.80f)
            DownloadButtonVisualMode.Downloading -> scheme.primaryContainer.copy(alpha = 0.42f)
            DownloadButtonVisualMode.Paused -> scheme.tertiaryContainer.copy(alpha = 0.62f)
            DownloadButtonVisualMode.Cancelling -> scheme.surfaceContainerHigh
            DownloadButtonVisualMode.DownloadFailed -> scheme.errorContainer.copy(alpha = 0.85f)
            DownloadButtonVisualMode.Downloaded,
            DownloadButtonVisualMode.UpdatePendingInstall -> scheme.surfaceContainerHighest.copy(alpha = 0.55f)
            DownloadButtonVisualMode.Unavailable -> scheme.surfaceContainerHigh.copy(alpha = 0.45f)
        },
        animationSpec = WorkshopDownloadMotion.colorSpec,
        label = "workshopIconDownloadContainer",
    )

    val contentColor by animateColorAsState(
        targetValue = when (mode) {
            DownloadButtonVisualMode.NotDownloaded,
            DownloadButtonVisualMode.UpdateAvailable,
            DownloadButtonVisualMode.Downloading -> scheme.primary
            DownloadButtonVisualMode.Preparing,
            DownloadButtonVisualMode.Queued -> scheme.onSecondaryContainer
            DownloadButtonVisualMode.Paused -> scheme.onTertiaryContainer
            DownloadButtonVisualMode.Cancelling -> scheme.onSurfaceVariant
            DownloadButtonVisualMode.DownloadFailed -> scheme.onErrorContainer
            DownloadButtonVisualMode.Downloaded,
            DownloadButtonVisualMode.UpdatePendingInstall -> scheme.primary.copy(alpha = 0.82f)
            DownloadButtonVisualMode.Unavailable -> scheme.onSurfaceVariant.copy(alpha = 0.55f)
        },
        animationSpec = WorkshopDownloadMotion.colorSpec,
        label = "workshopIconDownloadContent",
    )

    val ringTrackColor by animateColorAsState(
        targetValue = when (mode) {
            DownloadButtonVisualMode.Downloading,
            DownloadButtonVisualMode.Preparing -> scheme.primary.copy(alpha = 0.18f)
            DownloadButtonVisualMode.Paused -> scheme.tertiary.copy(alpha = 0.22f)
            else -> Color.Transparent
        },
        animationSpec = WorkshopDownloadMotion.colorSpec,
        label = "workshopIconDownloadRingTrack",
    )

    val ringActiveColor by animateColorAsState(
        targetValue = when (mode) {
            DownloadButtonVisualMode.Downloading,
            DownloadButtonVisualMode.Preparing -> scheme.primary
            DownloadButtonVisualMode.Paused -> scheme.tertiary
            else -> Color.Transparent
        },
        animationSpec = WorkshopDownloadMotion.colorSpec,
        label = "workshopIconDownloadRingActive",
    )

    val showRing = mode == DownloadButtonVisualMode.Downloading ||
        mode == DownloadButtonVisualMode.Preparing ||
        (mode == DownloadButtonVisualMode.Paused && progress != null)
    val isIndeterminateRing = animationsEnabled && (
        mode == DownloadButtonVisualMode.Preparing ||
            (mode == DownloadButtonVisualMode.Downloading && progress == null)
        )
    val indeterminateAngle = rememberIndeterminateSweepAngle(active = isIndeterminateRing)
    val animatedProgress by animateFloatAsState(
        targetValue = (progress ?: 0f).coerceIn(0f, 1f),
        animationSpec = WorkshopDownloadMotion.progressSpec,
        label = "workshopIconDownloadProgress",
    )

    val contentDescriptionText = when (mode) {
        DownloadButtonVisualMode.Preparing -> stringResource(R.string.workshop_status_checking_dependencies)
        else -> stringResource(state.actionLabelResId)
    }

    val celebrationColor = scheme.primary
    Box(
        modifier = modifier
            .size(48.dp)
            .semantics { contentDescription = contentDescriptionText }
            .drawBehind {
                val burst = celebrationProgress.value
                if (burst > 0f && burst < 1f) {
                    val baseRadius = 19.dp.toPx()
                    val radius = baseRadius + 5.5.dp.toPx() * burst
                    drawCircle(
                        color = celebrationColor.copy(alpha = (1f - burst) * 0.45f),
                        radius = radius,
                        style = Stroke(width = 2.dp.toPx() * (1f - burst * 0.45f)),
                    )
                }
            }
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = interactionSource,
                indication = ripple(bounded = false, radius = 24.dp),
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .size(38.dp)
                .graphicsLayer {
                    val scale = pressScale * iconPopScale.value
                    scaleX = scale
                    scaleY = scale
                    translationX = errorShakeOffset.value.dp.toPx()
                },
            shape = CircleShape,
            color = containerColor,
            contentColor = contentColor,
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                if (showRing) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawProgressRing(
                            strokeWidthPx = 2.4.dp.toPx(),
                            trackColor = ringTrackColor,
                            progressColor = ringActiveColor,
                            progress = if (isIndeterminateRing) null else animatedProgress,
                            indeterminateAngle = indeterminateAngle,
                            insetPx = 1.6.dp.toPx(),
                        )
                    }
                }
                AnimatedContent(
                    targetState = mode,
                    transitionSpec = { WorkshopDownloadMotion.iconSwapTransition() },
                    label = "workshopIconDownloadSwap",
                ) { targetMode ->
                    when (targetMode) {
                        DownloadButtonVisualMode.Downloading -> {
                            WorkshopAnimatedDownloadArrow(
                                color = contentColor,
                                size = 18.dp,
                                animating = animationsEnabled,
                            )
                        }
                        DownloadButtonVisualMode.Preparing -> {
                            Icon(
                                painter = painterResource(R.drawable.ic_workshop_download),
                                contentDescription = null,
                                modifier = Modifier
                                    .size(18.dp)
                                    .graphicsLayer { alpha = 0.72f },
                            )
                        }
                        else -> {
                            Icon(
                                painter = painterResource(targetMode.iconDrawableRes()),
                                contentDescription = null,
                                modifier = Modifier
                                    .size(20.dp)
                                    .graphicsLayer {
                                        if (pressed && enabled && targetMode == DownloadButtonVisualMode.NotDownloaded) {
                                            translationY = 1.5.dp.toPx()
                                        }
                                    },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkshopCapsuleDownloadButton(
    state: WorkshopModDownloadState,
    mode: DownloadButtonVisualMode,
    enabled: Boolean,
    progress: Float?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val view = LocalView.current
    val animationsEnabled = rememberDownloadAnimationsEnabled()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    var previousMode by remember { mutableStateOf(mode) }
    val completionFlash = remember { Animatable(0f) }
    val errorShakeOffset = remember { Animatable(0f) }

    LaunchedEffect(mode) {
        val wasActive = previousMode.isActiveOrPreparing()
        if (wasActive && (mode == DownloadButtonVisualMode.Downloaded || mode == DownloadButtonVisualMode.UpdatePendingInstall)) {
            WorkshopDownloadHaptics.onCompleted(view)
            if (animationsEnabled) {
                launch {
                    completionFlash.snapTo(1f)
                    completionFlash.animateTo(0f, tween(520, easing = FastOutSlowInEasing))
                }
            }
        } else if (wasActive && mode == DownloadButtonVisualMode.DownloadFailed) {
            WorkshopDownloadHaptics.onFailed(view)
            if (animationsEnabled) {
                launch {
                    for (target in listOf(-5f, 5f, -3.5f, 2f, 0f)) {
                        errorShakeOffset.animateTo(target, tween(52, easing = FastOutSlowInEasing))
                    }
                }
            }
        }
        previousMode = mode
    }

    val pressScale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.975f else 1f,
        animationSpec = WorkshopDownloadMotion.pressScaleSpring,
        label = "workshopCapsuleDownloadPressScale",
    )

    val isPrimaryFilled = mode == DownloadButtonVisualMode.NotDownloaded ||
        mode == DownloadButtonVisualMode.UpdateAvailable ||
        mode == DownloadButtonVisualMode.Paused ||
        mode == DownloadButtonVisualMode.DownloadFailed

    val containerColor by animateColorAsState(
        targetValue = when (mode) {
            DownloadButtonVisualMode.NotDownloaded,
            DownloadButtonVisualMode.UpdateAvailable -> if (enabled) scheme.primary else scheme.onSurface.copy(alpha = 0.12f)
            DownloadButtonVisualMode.Paused -> if (enabled) scheme.primary else scheme.secondaryContainer
            DownloadButtonVisualMode.DownloadFailed -> if (enabled) scheme.error else scheme.errorContainer
            DownloadButtonVisualMode.Downloading -> scheme.primaryContainer.copy(alpha = 0.34f)
            DownloadButtonVisualMode.Queued -> scheme.secondaryContainer.copy(alpha = 0.56f)
            DownloadButtonVisualMode.Preparing,
            DownloadButtonVisualMode.Cancelling -> scheme.surfaceContainerHigh.copy(alpha = 0.8f)
            DownloadButtonVisualMode.Downloaded,
            DownloadButtonVisualMode.UpdatePendingInstall -> scheme.surfaceContainerLow
            DownloadButtonVisualMode.Unavailable -> scheme.surfaceContainerLow.copy(alpha = 0.6f)
        },
        animationSpec = WorkshopDownloadMotion.colorSpec,
        label = "workshopCapsuleContainerColor",
    )

    val contentColor by animateColorAsState(
        targetValue = when (mode) {
            DownloadButtonVisualMode.NotDownloaded,
            DownloadButtonVisualMode.UpdateAvailable,
            DownloadButtonVisualMode.Paused -> if (enabled) scheme.onPrimary else scheme.onSurface.copy(alpha = 0.38f)
            DownloadButtonVisualMode.DownloadFailed -> if (enabled) scheme.onError else scheme.onErrorContainer
            DownloadButtonVisualMode.Downloading -> scheme.primary
            DownloadButtonVisualMode.Queued -> scheme.onSecondaryContainer
            DownloadButtonVisualMode.Preparing,
            DownloadButtonVisualMode.Cancelling -> scheme.onSurfaceVariant
            DownloadButtonVisualMode.Downloaded,
            DownloadButtonVisualMode.UpdatePendingInstall -> scheme.onSurfaceVariant
            DownloadButtonVisualMode.Unavailable -> scheme.onSurfaceVariant.copy(alpha = 0.55f)
        },
        animationSpec = WorkshopDownloadMotion.colorSpec,
        label = "workshopCapsuleContentColor",
    )

    val borderColor by animateColorAsState(
        targetValue = when {
            isPrimaryFilled -> Color.Transparent
            mode == DownloadButtonVisualMode.Downloading -> scheme.primary.copy(alpha = 0.55f)
            mode == DownloadButtonVisualMode.Queued -> scheme.secondary.copy(alpha = 0.45f)
            else -> scheme.outlineVariant
        },
        animationSpec = WorkshopDownloadMotion.colorSpec,
        label = "workshopCapsuleBorderColor",
    )

    val animatedProgress by animateFloatAsState(
        targetValue = when (mode) {
            DownloadButtonVisualMode.Downloading,
            DownloadButtonVisualMode.Paused -> (progress ?: 0f).coerceIn(0f, 1f)
            else -> 0f
        },
        animationSpec = WorkshopDownloadMotion.progressSpec,
        label = "workshopCapsuleLiquidProgress",
    )

    val shimmerActive = animationsEnabled && (
        mode == DownloadButtonVisualMode.Preparing ||
            mode == DownloadButtonVisualMode.Downloading
        )
    val shimmerFraction = rememberShimmerFraction(active = shimmerActive)

    val labelText = when (mode) {
        DownloadButtonVisualMode.Preparing -> stringResource(R.string.workshop_status_checking_dependencies)
        else -> stringResource(state.actionLabelResId)
    }

    val shape = RoundedCornerShape(24.dp)
    val fillBrushColor = scheme.primary
    val pausedFillColor = scheme.tertiary

    Surface(
        modifier = modifier
            .defaultMinSize(minWidth = 88.dp, minHeight = 44.dp)
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
                translationX = errorShakeOffset.value.dp.toPx()
            },
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
        border = if (borderColor.alpha > 0.01f) BorderStroke(1.dp, borderColor) else null,
    ) {
        Box(
            modifier = Modifier
                .clip(shape)
                .drawBehind {
                    val flash = completionFlash.value
                    if (flash > 0.01f) {
                        drawRect(color = fillBrushColor.copy(alpha = flash * 0.24f))
                    }
                    when (mode) {
                        DownloadButtonVisualMode.Downloading -> {
                            if (progress != null && animatedProgress > 0f) {
                                val fillWidth = size.width * animatedProgress
                                drawRect(
                                    brush = Brush.horizontalGradient(
                                        colors = listOf(
                                            fillBrushColor.copy(alpha = 0.16f),
                                            fillBrushColor.copy(alpha = 0.30f),
                                        ),
                                        startX = 0f,
                                        endX = fillWidth.coerceAtLeast(1f),
                                    ),
                                    size = Size(fillWidth, size.height),
                                )
                            }
                            if (shimmerActive) {
                                val bandWidth = size.width * 0.32f
                                val centerX = size.width * shimmerFraction
                                drawRect(
                                    brush = Brush.horizontalGradient(
                                        colors = listOf(
                                            Color.Transparent,
                                            fillBrushColor.copy(alpha = 0.14f),
                                            Color.Transparent,
                                        ),
                                        startX = centerX - bandWidth / 2f,
                                        endX = centerX + bandWidth / 2f,
                                    ),
                                )
                            }
                        }
                        DownloadButtonVisualMode.Paused -> {
                            if (progress != null && animatedProgress > 0f) {
                                drawRect(
                                    color = pausedFillColor.copy(alpha = 0.22f),
                                    size = Size(size.width * animatedProgress, size.height),
                                )
                            }
                        }
                        DownloadButtonVisualMode.Preparing -> {
                            if (shimmerActive) {
                                val bandWidth = size.width * 0.38f
                                val centerX = size.width * shimmerFraction
                                drawRect(
                                    brush = Brush.horizontalGradient(
                                        colors = listOf(
                                            Color.Transparent,
                                            fillBrushColor.copy(alpha = 0.12f),
                                            Color.Transparent,
                                        ),
                                        startX = centerX - bandWidth / 2f,
                                        endX = centerX + bandWidth / 2f,
                                    ),
                                )
                            }
                        }
                        else -> Unit
                    }
                }
                .clickable(
                    enabled = enabled,
                    role = Role.Button,
                    interactionSource = interactionSource,
                    indication = ripple(),
                    onClick = onClick,
                )
                .padding(PaddingValues(horizontal = 20.dp, vertical = 10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            CompositionLocalProvider(LocalContentColor provides contentColor) {
                Row(
                    modifier = Modifier.animateContentSize(animationSpec = WorkshopDownloadMotion.cardSizeSpring),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AnimatedContent(
                        targetState = mode,
                        transitionSpec = { WorkshopDownloadMotion.iconSwapTransition() },
                        label = "workshopCapsuleLeadingIcon",
                    ) { targetMode ->
                        when (targetMode) {
                            DownloadButtonVisualMode.Preparing -> {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = contentColor,
                                )
                            }
                            DownloadButtonVisualMode.Downloading -> {
                                WorkshopAnimatedDownloadArrow(
                                    color = contentColor,
                                    size = 18.dp,
                                    animating = animationsEnabled,
                                )
                            }
                            else -> {
                                Icon(
                                    painter = painterResource(targetMode.iconDrawableRes()),
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }

                    SlidingTextSwap(
                        text = labelText,
                        style = MaterialTheme.typography.labelLarge,
                        color = contentColor,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )

                    AnimatedVisibility(
                        visible = mode == DownloadButtonVisualMode.Downloading && progress != null,
                        enter = fadeIn(tween(180)) + expandHorizontally(tween(220)),
                        exit = fadeOut(tween(120)) + shrinkHorizontally(tween(180)),
                    ) {
                        val pct = ((progress ?: 0f) * 100f).toInt().coerceIn(0, 100)
                        Text(
                            text = "$pct%",
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = contentColor,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

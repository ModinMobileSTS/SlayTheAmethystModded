package io.stamethyst.ui.badge

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import dev.chrisbanes.haze.HazeState
import io.stamethyst.R
import io.stamethyst.navigation.Route
import io.stamethyst.ui.FrostedGlassChrome
import io.stamethyst.ui.LocalLauncherBlurDisabled
import io.stamethyst.ui.haptics.LauncherHaptics
import io.stamethyst.ui.main.RendererIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

internal const val BADGE_UNLOCK_OVERLAY_TAG = "badge_unlock_overlay"
internal const val BADGE_UNLOCK_DISPLAY_DURATION_MS = 3800
private const val BADGE_UNLOCK_EXIT_DURATION_MS = 240
private const val BADGE_UNLOCK_IMPACT_MS = 120f

private data class UnlockGlintMote(
    val angleRad: Float,
    val distanceDp: Float,
    val sizeDp: Float,
    val delayMs: Float,
    val durationMs: Float,
    val isFourPointStar: Boolean,
    val useSoftAccent: Boolean,
    val driftUpDp: Float,
)

private fun generateGlintMotes(event: BadgeUnlockEvent): List<UnlockGlintMote> {
    val seed = event.badgeId.hashCode().toLong() * 31L +
        event.tier.index * 997L +
        event.eventId * 7919L
    val random = Random(seed)
    val count = 11 + event.tier.index * 2
    return List(count) { index ->
        val baseAngle = (index.toFloat() / count.toFloat()) * (2f * PI.toFloat())
        val jitter = (random.nextFloat() - 0.5f) * (2f * PI.toFloat() / count.toFloat()) * 0.72f
        val isStar = index % 3 == 0
        UnlockGlintMote(
            angleRad = baseAngle + jitter,
            distanceDp = 34f + random.nextFloat() * 44f,
            sizeDp = if (isStar) 3.0f + random.nextFloat() * 2.2f else 1.5f + random.nextFloat() * 1.4f,
            delayMs = random.nextFloat() * 110f,
            durationMs = 560f + random.nextFloat() * 380f,
            isFourPointStar = isStar,
            useSoftAccent = random.nextBoolean(),
            driftUpDp = 4f + random.nextFloat() * 10f,
        )
    }
}

@Composable
internal fun BadgeUnlockOverlayHost(
    currentRoute: Route?,
    suppressed: Boolean,
    onInspectBadge: (String) -> Unit,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
) {
    BadgeStateSyncEffect()

    val context = LocalContext.current.applicationContext
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val pendingUnlocks by BadgeStateStore.pendingUnlocks.collectAsState()
    val activeEvent = if (lifecycleState.isAtLeast(Lifecycle.State.RESUMED) && !suppressed) {
        pendingUnlocks.firstOrNull()
    } else {
        null
    }

    if (activeEvent == null) return

    val activeDetail = currentRoute as? Route.BadgeDetail
    val isOnCurrentBadgeDetail = activeDetail?.badgeId == activeEvent.badgeId
    val onDarkMuseumStage = currentRoute is Route.BadgeDetail
    val topOffset = if (onDarkMuseumStage) 64.dp else 12.dp

    key(activeEvent.eventId) {
        BadgeUnlockCelebrationBanner(
            event = activeEvent,
            isOnCurrentBadgeDetail = isOnCurrentBadgeDetail,
            onDarkMuseumStage = onDarkMuseumStage,
            topOffset = topOffset,
            hazeState = hazeState,
            onTap = {
                BadgeStateStore.consumeUnlockEvent(context, activeEvent.eventId)
                if (!isOnCurrentBadgeDetail) {
                    onInspectBadge(activeEvent.badgeId)
                }
            },
            onDismiss = {
                BadgeStateStore.consumeUnlockEvent(context, activeEvent.eventId)
            },
            modifier = modifier,
        )
    }
}

@Composable
internal fun BadgeUnlockCelebrationBanner(
    event: BadgeUnlockEvent,
    isOnCurrentBadgeDetail: Boolean,
    onDarkMuseumStage: Boolean = isOnCurrentBadgeDetail,
    topOffset: Dp = 12.dp,
    hazeState: HazeState? = null,
    onTap: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val colorScheme = MaterialTheme.colorScheme
    val blurEnabled = hazeState != null && !LocalLauncherBlurDisabled.current && hazeState.blurEnabled

    val badge = event.badge
    val stagePalette = remember(badge.ringTheme) { stagePaletteFor(badge.ringTheme) }
    val motes = remember(event.eventId, badge.id, event.tier) { generateGlintMotes(event) }
    val assetPath = remember(badge.id, event.tier) { badge.previewAsset(event.tier) }
    val previewBitmap by produceState<ImageBitmap?>(
        initialValue = BadgeAssetBitmapCache.peek(assetPath),
        key1 = context,
        key2 = assetPath,
    ) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                BadgeAssetBitmapCache.load(context, assetPath)
            }
        }
    }

    // Adaptive color tokens that match the launcher's Material 3 theme on normal screens
    // and match BadgeShowcaseScreen's translucent dark museum glass on the 3D showcase stage.
    val isDarkSurface = onDarkMuseumStage || colorScheme.surface.luminance() < 0.45f
    val useFrostedChrome = hazeState != null && !onDarkMuseumStage
    val cardContainerColor = when {
        onDarkMuseumStage -> lerp(stagePalette.midDark, Color(0xFF141122), 0.50f).copy(alpha = 0.86f)
        useFrostedChrome && blurEnabled -> lerp(colorScheme.surfaceContainerHigh, colorScheme.surface, 0.35f)
            .copy(alpha = if (isDarkSurface) 0.78f else 0.84f)
        else -> lerp(colorScheme.surfaceContainerHigh, colorScheme.surface, 0.35f)
    }
    val cardBorderColor = when {
        onDarkMuseumStage -> Color.White.copy(alpha = 0.14f)
        isDarkSurface -> lerp(colorScheme.outlineVariant, stagePalette.accentSoft, 0.22f).copy(alpha = 0.42f)
        else -> lerp(colorScheme.outlineVariant, stagePalette.accent, 0.24f).copy(alpha = 0.45f)
    }
    val titleColor = if (onDarkMuseumStage) Color(0xFFF8F6FF) else colorScheme.onSurface
    val mutedTextColor = if (onDarkMuseumStage) {
        Color(0xFFD6D3E8).copy(alpha = 0.72f)
    } else {
        colorScheme.onSurfaceVariant
    }
    val accentTextColor = when {
        onDarkMuseumStage -> stagePalette.accentSoft
        isDarkSurface -> stagePalette.accentSoft
        else -> lerp(stagePalette.accent, colorScheme.onSurface, 0.20f)
    }
    val segmentIdleColor = if (onDarkMuseumStage) {
        Color.White.copy(alpha = 0.12f)
    } else {
        colorScheme.onSurface.copy(alpha = 0.10f)
    }
    val glassSheenColor = if (isDarkSurface) {
        Color.White.copy(alpha = 0.14f)
    } else {
        Color.White.copy(alpha = 0.46f)
    }

    val timelineMs = remember(event.eventId) { Animatable(0f) }
    val exitProgress = remember(event.eventId) { Animatable(0f) }
    var dragOffsetYPx by remember(event.eventId) { mutableFloatStateOf(0f) }
    var dismissalStarted by remember(event.eventId) { mutableStateOf(false) }
    var cardSize by remember { mutableStateOf(IntSize.Zero) }

    fun finishWithExit(invokeTap: Boolean) {
        if (dismissalStarted) return
        dismissalStarted = true
        scope.launch {
            exitProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = BADGE_UNLOCK_EXIT_DURATION_MS,
                    easing = FastOutSlowInEasing,
                ),
            )
            if (invokeTap) {
                onTap()
            } else {
                onDismiss()
            }
        }
    }

    LaunchedEffect(event.eventId) {
        launch {
            delay(BADGE_UNLOCK_IMPACT_MS.toLong())
            val hapticConstant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                HapticFeedbackConstants.CONFIRM
            } else {
                HapticFeedbackConstants.LONG_PRESS
            }
            LauncherHaptics.perform(view, hapticConstant)
        }
        timelineMs.animateTo(
            targetValue = BADGE_UNLOCK_DISPLAY_DURATION_MS.toFloat(),
            animationSpec = tween(
                durationMillis = BADGE_UNLOCK_DISPLAY_DURATION_MS,
                easing = LinearEasing,
            ),
        )
        finishWithExit(invokeTap = false)
    }

    val elapsed = timelineMs.value
    val exit = exitProgress.value

    // Smooth, restrained entrance & exit matching launcher motion physics
    val enterT = easeOutCubic((elapsed / 280f).coerceIn(0f, 1f))
    val enterAlpha = (elapsed / 180f).coerceIn(0f, 1f)
    val overallAlpha = (enterAlpha * (1f - exit)).coerceIn(0f, 1f)
    val cardScale = (0.95f + 0.05f * enterT) * (1f - 0.03f * exit)
    val translationYPx = with(density) {
        (-22.dp.toPx() * (1f - enterT)) + (-18.dp.toPx() * exit) + dragOffsetYPx
    }

    // Medallion 3D turn inside its miniature spotlight display case
    val coinT = ((elapsed - 20f) / 380f).coerceIn(0f, 1f)
    val medallionRotationY = -112f * (1f - easeOutBack(coinT, overshoot = 0.55f))
    val medallionScale = (0.70f + 0.30f * easeOutBack((elapsed / 320f).coerceIn(0f, 1f), overshoot = 0.95f))
        .coerceAtLeast(0.01f)
    val spotlightAlpha = easeOutCubic((elapsed / 320f).coerceIn(0f, 1f))

    // Single crisp glass specular glint sweeping once across the card
    val sheenProgress = if (elapsed in 260f..980f) (elapsed - 260f) / 720f else -1f

    // Newly earned tier segment fills smoothly after impact
    val activeSegmentFill = easeOutCubic(((elapsed - 180f) / 340f).coerceIn(0f, 1f))

    val particlePadTop = 20.dp
    val particlePadBottom = 38.dp
    val dismissDragThresholdPx = with(density) { 28.dp.toPx() }
    val cardShape = RoundedCornerShape(22.dp)

    Box(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(
            modifier = Modifier
                .padding(top = (topOffset - particlePadTop).coerceAtLeast(0.dp))
                .fillMaxWidth()
                .widthIn(max = 432.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            val topPaddingInsideStage = if (topOffset >= particlePadTop) particlePadTop else topOffset
            val stageHeightDp = with(density) {
                val measuredH = if (cardSize.height > 0) cardSize.height.toDp() else 78.dp
                topPaddingInsideStage + measuredH + particlePadBottom
            }

            // Subtle halo ripple behind the card centered on the medallion display case
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(stageHeightDp)
                    .graphicsLayer {
                        alpha = overallAlpha
                        translationY = translationYPx
                    },
            ) {
                val cardW = if (cardSize.width > 0) cardSize.width.toFloat() else (size.width - 32.dp.toPx()).coerceAtLeast(120f)
                val cardH = if (cardSize.height > 0) cardSize.height.toFloat() else 78.dp.toPx()
                val cardLeft = (size.width - cardW) * 0.5f
                val cardTop = topPaddingInsideStage.toPx()
                val caseCenter = Offset(
                    x = cardLeft + 40.dp.toPx(),
                    y = cardTop + cardH * 0.5f,
                )

                val rippleLocalMs = elapsed - BADGE_UNLOCK_IMPACT_MS
                if (rippleLocalMs in 0f..560f) {
                    val t = (rippleLocalMs / 560f).coerceIn(0f, 1f)
                    val eased = 1f - (1f - t).pow(2.4f)
                    val radius = 20.dp.toPx() + 42.dp.toPx() * eased
                    val ringAlpha = (1f - t).pow(1.8f) * (if (isDarkSurface) 0.48f else 0.36f)
                    drawCircle(
                        color = stagePalette.accent.copy(alpha = ringAlpha),
                        radius = radius,
                        center = caseCenter,
                        style = Stroke(width = (1.6.dp.toPx() * (1f - 0.55f * t)).coerceAtLeast(0.8f)),
                    )
                }
            }

            // Native Material 3 / FrostedGlassChrome card surface
            val cardModifier = Modifier
                .padding(
                    top = topPaddingInsideStage,
                    start = 16.dp,
                    end = 16.dp,
                )
                .fillMaxWidth()
                .widthIn(max = 396.dp)
                .testTag(BADGE_UNLOCK_OVERLAY_TAG)
                .onSizeChanged { cardSize = it }
                .graphicsLayer {
                    alpha = overallAlpha
                    scaleX = cardScale
                    scaleY = cardScale
                    translationY = translationYPx
                }
                .pointerInput(event.eventId) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            if (dragOffsetYPx < -dismissDragThresholdPx) {
                                finishWithExit(invokeTap = false)
                            } else {
                                dragOffsetYPx = 0f
                            }
                        },
                        onDragCancel = {
                            dragOffsetYPx = 0f
                        },
                        onVerticalDrag = { _, dragAmount ->
                            val nextOffset = (dragOffsetYPx + dragAmount).coerceIn(-110f, 14f)
                            dragOffsetYPx = nextOffset
                            if (nextOffset < -dismissDragThresholdPx * 1.45f) {
                                finishWithExit(invokeTap = false)
                            }
                        },
                    )
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { finishWithExit(invokeTap = true) },
                )

            val cardInnerContent: @Composable () -> Unit = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(cardContainerColor),
                ) {
                    // Subtle accent ambient wash + single glass specular sheen
                    Canvas(modifier = Modifier.matchParentSize()) {
                        drawRect(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    stagePalette.accent.copy(alpha = if (isDarkSurface) 0.14f else 0.08f),
                                    Color.Transparent,
                                ),
                                center = Offset(40.dp.toPx(), size.height * 0.5f),
                                radius = size.height * 1.35f,
                            ),
                        )

                        if (sheenProgress in 0f..1f) {
                            val sheenX = -size.width * 0.30f + size.width * 1.60f * easeOutCubic(sheenProgress)
                            val bandHalfW = size.width * 0.13f
                            val skew = size.height * 0.45f
                            val sheenPath = Path().apply {
                                moveTo(sheenX - bandHalfW + skew, 0f)
                                lineTo(sheenX + bandHalfW + skew, 0f)
                                lineTo(sheenX + bandHalfW - skew, size.height)
                                lineTo(sheenX - bandHalfW - skew, size.height)
                                close()
                            }
                            drawPath(
                                path = sheenPath,
                                brush = Brush.linearGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        glassSheenColor,
                                        Color.Transparent,
                                    ),
                                    start = Offset(sheenX - bandHalfW, 0f),
                                    end = Offset(sheenX + bandHalfW, size.height),
                                ),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        // Miniature museum display case (matches BadgeWallTile's exact display chamber)
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .drawBehind {
                                    drawRect(
                                        brush = Brush.radialGradient(
                                            colorStops = arrayOf(
                                                0.0f to stagePalette.centerGlow,
                                                0.62f to stagePalette.midDark,
                                                1.0f to stagePalette.deepEdge,
                                            ),
                                            center = Offset(size.width * 0.5f, size.height * 0.42f),
                                            radius = size.maxDimension * 0.74f,
                                        ),
                                    )
                                    if (spotlightAlpha > 0.01f) {
                                        val coneTopHalf = size.width * 0.16f
                                        val coneBottomHalf = size.width * 0.48f
                                        val coneHeight = size.height * 0.84f
                                        val cone = Path().apply {
                                            moveTo(size.width * 0.5f - coneTopHalf, 0f)
                                            lineTo(size.width * 0.5f + coneTopHalf, 0f)
                                            lineTo(size.width * 0.5f + coneBottomHalf, coneHeight)
                                            lineTo(size.width * 0.5f - coneBottomHalf, coneHeight)
                                            close()
                                        }
                                        drawPath(
                                            path = cone,
                                            brush = Brush.verticalGradient(
                                                colorStops = arrayOf(
                                                    0.0f to stagePalette.coneTop.copy(alpha = stagePalette.coneTop.alpha * spotlightAlpha),
                                                    0.62f to stagePalette.coneTop.copy(alpha = 0.04f * spotlightAlpha),
                                                    1.0f to Color.Transparent,
                                                ),
                                                startY = 0f,
                                                endY = coneHeight,
                                            ),
                                        )
                                        drawOval(
                                            brush = Brush.radialGradient(
                                                colors = listOf(
                                                    stagePalette.accent.copy(alpha = 0.36f * spotlightAlpha),
                                                    Color.Transparent,
                                                ),
                                                center = Offset(size.width * 0.5f, size.height * 0.90f),
                                                radius = size.width * 0.38f,
                                            ),
                                            topLeft = Offset(size.width * 0.14f, size.height * 0.80f),
                                            size = Size(size.width * 0.72f, size.height * 0.18f),
                                        )
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(6.dp)
                                    .graphicsLayer {
                                        scaleX = medallionScale
                                        scaleY = medallionScale
                                        rotationY = medallionRotationY
                                        cameraDistance = 14f * density.density
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (previewBitmap != null) {
                                    Image(
                                        bitmap = previewBitmap!!,
                                        contentDescription = stringResource(badge.nameResId),
                                        contentScale = ContentScale.Fit,
                                        filterQuality = FilterQuality.High,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    Icon(
                                        imageVector = RendererIcons.SpireBadge,
                                        contentDescription = stringResource(badge.nameResId),
                                        tint = stagePalette.accentSoft,
                                        modifier = Modifier.size(26.dp),
                                    )
                                }
                            }
                        }

                        // Text & clean segmented tier progress
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(accentTextColor),
                                )
                                Text(
                                    text = stringResource(
                                        if (event.isUpgrade) {
                                            R.string.badge_upgrade_eyebrow
                                        } else {
                                            R.string.badge_unlock_eyebrow
                                        },
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = accentTextColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            Text(
                                text = stringResource(badge.nameResId),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = titleColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (badge.milestones.size > 1) {
                                    UnlockTierSegments(
                                        total = badge.milestones.size,
                                        activeTierIndex = event.tier.index,
                                        activeFillFraction = activeSegmentFill,
                                        palette = stagePalette,
                                        idleColor = segmentIdleColor,
                                        modifier = Modifier.width(84.dp),
                                    )
                                }
                                Text(
                                    text = stringResource(
                                        if (isOnCurrentBadgeDetail) {
                                            R.string.badge_unlock_showcase_updated
                                        } else {
                                            R.string.badge_unlock_tap_inspect
                                        },
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = mutedTextColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }

                        if (!isOnCurrentBadgeDetail) {
                            Icon(
                                painter = painterResource(R.drawable.ic_chevron_right),
                                contentDescription = null,
                                tint = mutedTextColor,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            if (useFrostedChrome) {
                FrostedGlassChrome(
                    modifier = cardModifier,
                    hazeState = hazeState,
                    shape = cardShape,
                    contentPadding = PaddingValues(0.dp),
                    shadowElevation = 6.dp,
                    showBorder = false,
                ) {
                    Surface(
                        shape = cardShape,
                        color = Color.Transparent,
                        border = BorderStroke(1.dp, cardBorderColor),
                    ) {
                        cardInnerContent()
                    }
                }
            } else {
                Surface(
                    modifier = cardModifier,
                    shape = cardShape,
                    color = Color.Transparent,
                    border = BorderStroke(1.dp, cardBorderColor),
                    shadowElevation = if (onDarkMuseumStage) 8.dp else 6.dp,
                ) {
                    cardInnerContent()
                }
            }

            // Delicate non-interactive glint motes floating from the display case
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(stageHeightDp)
                    .graphicsLayer {
                        alpha = overallAlpha
                        translationY = translationYPx
                    },
            ) {
                val cardW = if (cardSize.width > 0) cardSize.width.toFloat() else (size.width - 32.dp.toPx()).coerceAtLeast(120f)
                val cardH = if (cardSize.height > 0) cardSize.height.toFloat() else 78.dp.toPx()
                val cardLeft = (size.width - cardW) * 0.5f
                val cardTop = topPaddingInsideStage.toPx()
                val caseCenter = Offset(
                    x = cardLeft + 40.dp.toPx(),
                    y = cardTop + cardH * 0.5f,
                )

                for (mote in motes) {
                    val localMs = elapsed - BADGE_UNLOCK_IMPACT_MS - mote.delayMs
                    if (localMs <= 0f || localMs >= mote.durationMs) continue
                    val t = (localMs / mote.durationMs).coerceIn(0f, 1f)
                    val travel = 1f - (1f - t).pow(2.5f)
                    val distPx = mote.distanceDp.dp.toPx() * travel
                    val px = caseCenter.x + cos(mote.angleRad) * distPx
                    val py = caseCenter.y + sin(mote.angleRad) * distPx - (mote.driftUpDp.dp.toPx() * t * t)

                    val fadeIn = (t / 0.18f).coerceIn(0f, 1f)
                    val fadeOut = (1f - ((t - 0.48f) / 0.52f).coerceIn(0f, 1f)).pow(1.5f)
                    val moteAlpha = (fadeIn * fadeOut * (if (isDarkSurface) 0.86f else 0.72f)).coerceIn(0f, 1f)
                    if (moteAlpha <= 0.01f) continue

                    val moteColor = if (mote.useSoftAccent) {
                        if (isDarkSurface) stagePalette.accentSoft else stagePalette.accent
                    } else {
                        stagePalette.accent
                    }
                    val sizePx = mote.sizeDp.dp.toPx() * (1f - 0.30f * t)
                    val pos = Offset(px, py)
                    if (mote.isFourPointStar) {
                        drawFourPointGlint(
                            center = pos,
                            radius = sizePx,
                            color = moteColor.copy(alpha = moteAlpha),
                        )
                    } else {
                        drawCircle(
                            color = moteColor.copy(alpha = moteAlpha * 0.85f),
                            radius = sizePx * 0.65f,
                            center = pos,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UnlockTierSegments(
    total: Int,
    activeTierIndex: Int,
    activeFillFraction: Float,
    palette: StagePalette,
    idleColor: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        repeat(total) { index ->
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(3.5.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(idleColor),
            ) {
                val fill = when {
                    index < activeTierIndex -> 1f
                    index == activeTierIndex -> activeFillFraction
                    else -> 0f
                }
                if (fill > 0.001f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fill)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                Brush.horizontalGradient(
                                    listOf(palette.accent, palette.accentSoft),
                                ),
                            ),
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawFourPointGlint(
    center: Offset,
    radius: Float,
    color: Color,
) {
    val inner = radius * 0.25f
    val path = Path().apply {
        moveTo(center.x, center.y - radius)
        quadraticTo(center.x + inner * 0.35f, center.y - inner * 0.35f, center.x + radius, center.y)
        quadraticTo(center.x + inner * 0.35f, center.y + inner * 0.35f, center.x, center.y + radius)
        quadraticTo(center.x - inner * 0.35f, center.y + inner * 0.35f, center.x - radius, center.y)
        quadraticTo(center.x - inner * 0.35f, center.y - inner * 0.35f, center.x, center.y - radius)
        close()
    }
    drawPath(path = path, color = color)
}

private fun easeOutCubic(t: Float): Float {
    val clamped = t.coerceIn(0f, 1f)
    return 1f - (1f - clamped).pow(3f)
}

private fun easeOutBack(t: Float, overshoot: Float = 1.2f): Float {
    val clamped = t.coerceIn(0f, 1f)
    val shifted = clamped - 1f
    return 1f + (overshoot + 1f) * shifted.pow(3f) + overshoot * shifted.pow(2f)
}

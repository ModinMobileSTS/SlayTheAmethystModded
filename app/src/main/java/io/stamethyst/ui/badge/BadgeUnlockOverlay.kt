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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import io.stamethyst.R
import io.stamethyst.navigation.Route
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
internal const val BADGE_UNLOCK_DISPLAY_DURATION_MS = 4500
private const val BADGE_UNLOCK_EXIT_DURATION_MS = 280
private const val BADGE_UNLOCK_IMPACT_MS = 120f

internal data class BadgeUnlockPalette(
    val surfaceTop: Color,
    val surfaceBottom: Color,
    val auraCenter: Color,
    val accent: Color,
    val accentSoft: Color,
    val gemGlow: Color,
    val alloyHighlight: Color,
    val alloyMid: Color,
    val alloyShadow: Color,
)

internal fun badgeUnlockPaletteFor(badge: BadgeDefinition): BadgeUnlockPalette {
    val (alloyHighlight, alloyMid, alloyShadow) = when (badge.alloy) {
        BadgeAlloy.CHAMPAGNE_GOLD -> Triple(
            Color(0xFFFFF2C2),
            Color(0xFFE5C170),
            Color(0xFF8F6C2B),
        )

        BadgeAlloy.ROSE_GOLD -> Triple(
            Color(0xFFFFE5DA),
            Color(0xFFE7A28B),
            Color(0xFF944F3E),
        )

        BadgeAlloy.PLATINUM_SILVER -> Triple(
            Color(0xFFFFFFFF),
            Color(0xFFD2DFF4),
            Color(0xFF6F84A3),
        )

        BadgeAlloy.OBSIDIAN_TITANIUM -> Triple(
            Color(0xFFE8EEF7),
            Color(0xFF96A5BC),
            Color(0xFF424C5E),
        )
    }

    return when (badge.ringTheme) {
        BadgeRingTheme.AMETHYST -> BadgeUnlockPalette(
            surfaceTop = Color(0xF5191033),
            surfaceBottom = Color(0xF70C071B),
            auraCenter = Color(0xFF6B3EF5),
            accent = Color(0xFFA77BFF),
            accentSoft = Color(0xFFE2D4FF),
            gemGlow = Color(0xFFF0A6FF),
            alloyHighlight = alloyHighlight,
            alloyMid = alloyMid,
            alloyShadow = alloyShadow,
        )

        BadgeRingTheme.SAPPHIRE -> BadgeUnlockPalette(
            surfaceTop = Color(0xF50B1D40),
            surfaceBottom = Color(0xF7060F24),
            auraCenter = Color(0xFF2874F0),
            accent = Color(0xFF59A8FF),
            accentSoft = Color(0xFFC7E4FF),
            gemGlow = Color(0xFF80F5FF),
            alloyHighlight = alloyHighlight,
            alloyMid = alloyMid,
            alloyShadow = alloyShadow,
        )

        BadgeRingTheme.CRIMSON -> BadgeUnlockPalette(
            surfaceTop = Color(0xF52C0D16),
            surfaceBottom = Color(0xF714060A),
            auraCenter = Color(0xFFD93B4E),
            accent = Color(0xFFFF6B57),
            accentSoft = Color(0xFFFFC9B8),
            gemGlow = Color(0xFFFFCF66),
            alloyHighlight = alloyHighlight,
            alloyMid = alloyMid,
            alloyShadow = alloyShadow,
        )
    }
}

private enum class UnlockParticleKind {
    FOUR_POINT_STAR,
    FACETED_DIAMOND,
    STARDUST_MOTE,
}

private data class UnlockBurstParticle(
    val angleRad: Float,
    val distanceDp: Float,
    val sizeDp: Float,
    val delayMs: Float,
    val durationMs: Float,
    val kind: UnlockParticleKind,
    val spinDeg: Float,
    val driftUpDp: Float,
    val useGemColor: Boolean,
    val twinkleFreq: Float,
    val twinklePhase: Float,
)

private data class AmbientStarSpec(
    val offsetXFraction: Float,
    val offsetYFraction: Float,
    val sizeDp: Float,
    val phaseOffset: Float,
    val speed: Float,
    val useAlloyColor: Boolean,
)

private fun generateBurstParticles(event: BadgeUnlockEvent): List<UnlockBurstParticle> {
    val seed = event.badgeId.hashCode().toLong() * 31L +
        event.tier.index * 997L +
        event.eventId * 7919L
    val random = Random(seed)
    val count = 20 + event.tier.index * 5
    val isEmber = event.badge.ringTheme == BadgeRingTheme.CRIMSON
    return List(count) { index ->
        val baseAngle = (index.toFloat() / count.toFloat()) * (2f * PI.toFloat())
        val angleJitter = (random.nextFloat() - 0.5f) * (2f * PI.toFloat() / count.toFloat()) * 0.85f
        val angle = baseAngle + angleJitter
        val kindRoll = random.nextFloat()
        val kind = when {
            kindRoll < 0.34f -> UnlockParticleKind.FOUR_POINT_STAR
            kindRoll < 0.64f -> UnlockParticleKind.FACETED_DIAMOND
            else -> UnlockParticleKind.STARDUST_MOTE
        }
        val tierScale = 1f + event.tier.index * 0.08f
        UnlockBurstParticle(
            angleRad = angle,
            distanceDp = (46f + random.nextFloat() * 76f) * tierScale,
            sizeDp = when (kind) {
                UnlockParticleKind.FOUR_POINT_STAR -> 4.2f + random.nextFloat() * 4.4f
                UnlockParticleKind.FACETED_DIAMOND -> 3.0f + random.nextFloat() * 3.0f
                UnlockParticleKind.STARDUST_MOTE -> 1.8f + random.nextFloat() * 2.2f
            },
            delayMs = random.nextFloat() * 140f,
            durationMs = 680f + random.nextFloat() * 540f,
            kind = kind,
            spinDeg = (random.nextFloat() - 0.5f) * 200f,
            driftUpDp = if (isEmber) 14f + random.nextFloat() * 24f else 4f + random.nextFloat() * 12f,
            useGemColor = random.nextFloat() < 0.48f,
            twinkleFreq = 2.5f + random.nextFloat() * 3.0f,
            twinklePhase = random.nextFloat() * (2f * PI.toFloat()),
        )
    }
}

private fun generateAmbientStars(event: BadgeUnlockEvent): List<AmbientStarSpec> {
    val seed = event.badgeId.hashCode().toLong() * 17L + event.tier.index * 53L + 1337L
    val random = Random(seed)
    val count = 6 + event.tier.index
    return List(count) { index ->
        val nearMedallion = index % 2 == 0
        AmbientStarSpec(
            offsetXFraction = if (nearMedallion) {
                0.04f + random.nextFloat() * 0.24f
            } else {
                0.30f + random.nextFloat() * 0.68f
            },
            offsetYFraction = 0.08f + random.nextFloat() * 0.84f,
            sizeDp = 2.6f + random.nextFloat() * 2.6f,
            phaseOffset = random.nextFloat() * (2f * PI.toFloat()),
            speed = 2.2f + random.nextFloat() * 1.8f,
            useAlloyColor = random.nextBoolean(),
        )
    }
}

@Composable
internal fun BadgeUnlockOverlayHost(
    currentRoute: Route?,
    suppressed: Boolean,
    onInspectBadge: (String) -> Unit,
    modifier: Modifier = Modifier,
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
    val topOffset = if (currentRoute is Route.BadgeDetail) 64.dp else 12.dp

    key(activeEvent.eventId) {
        BadgeUnlockCelebrationBanner(
            event = activeEvent,
            isOnCurrentBadgeDetail = isOnCurrentBadgeDetail,
            topOffset = topOffset,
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
    topOffset: Dp = 12.dp,
    onTap: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val badge = event.badge
    val palette = remember(badge.id) { badgeUnlockPaletteFor(badge) }
    val particles = remember(event.eventId, badge.id, event.tier) { generateBurstParticles(event) }
    val ambientStars = remember(event.eventId, badge.id, event.tier) { generateAmbientStars(event) }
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
            view.performHapticFeedback(hapticConstant)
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

    // Smooth enter + exit choreography driven purely by elapsed timeline & exit progress
    val enterSlideT = easeOutBack(((elapsed) / 340f).coerceIn(0f, 1f), overshoot = 1.15f)
    val enterAlpha = (elapsed / 160f).coerceIn(0f, 1f)
    val overallAlpha = (enterAlpha * (1f - exit)).coerceIn(0f, 1f)

    val bannerScale = (0.88f + 0.12f * enterSlideT) * (1f - 0.05f * exit)
    val baseTranslationYPx = with(density) {
        (-34.dp.toPx() * (1f - enterSlideT)) + (-28.dp.toPx() * exit) + dragOffsetYPx
    }

    // Medallion 3D coin flip + impact pop + subtle levitation
    val coinT = ((elapsed - 20f) / 420f).coerceIn(0f, 1f)
    val coinFlipEase = easeOutBack(coinT, overshoot = 0.85f)
    val medallionRotationY = -155f * (1f - coinFlipEase)
    val medallionPopT = ((elapsed) / 320f).coerceIn(0f, 1f)
    val medallionScale = (0.38f + 0.62f * easeOutBack(medallionPopT, overshoot = 1.65f)).coerceAtLeast(0.01f)
    val medallionAlpha = (elapsed / 110f).coerceIn(0f, 1f)
    val medallionFloatY = if (elapsed > 440f) {
        with(density) { sin(((elapsed - 440f) / 1000f) * 2.4f) * 1.4.dp.toPx() }
    } else {
        0f
    }
    val impactFlashAlpha = run {
        val flashT = ((elapsed - BADGE_UNLOCK_IMPACT_MS) / 280f).coerceIn(0f, 1f)
        if (elapsed < BADGE_UNLOCK_IMPACT_MS) 0f else (1f - flashT).pow(2f) * 0.78f
    }

    // Text staggered reveal
    val textRevealT = easeOutCubic(((elapsed - 110f) / 280f).coerceIn(0f, 1f))
    val textOffsetX = with(density) { 12.dp.toPx() * (1f - textRevealT) }

    // Dual diagonal metallic sheen sweeps
    val sheenProgress = when {
        elapsed in 360f..1140f -> (elapsed - 360f) / 780f
        elapsed in 2250f..3050f -> (elapsed - 2250f) / 800f
        else -> -1f
    }
    val sheenStrength = if (elapsed < 1500f) 1f else 0.58f

    // Remaining time progress hairline
    val remainingFraction = (1f - (elapsed / BADGE_UNLOCK_DISPLAY_DURATION_MS.toFloat())).coerceIn(0f, 1f)

    // Generous overflow padding around the card so burst particles & shockwaves escape the frame cleanly
    val particlePadTop = 26.dp
    val particlePadBottom = 64.dp
    val dismissDragThresholdPx = with(density) { 32.dp.toPx() }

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
                .widthIn(max = 448.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            val topPaddingInsideStage = if (topOffset >= particlePadTop) particlePadTop else topOffset

            // Layer 1 (Background): Ambient aura glow + celestial sunburst rays + shockwave rings
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(
                        with(density) {
                            val cardH = if (cardSize.height > 0) cardSize.height.toDp() else 84.dp
                            topPaddingInsideStage + cardH + particlePadBottom
                        },
                    )
                    .graphicsLayer {
                        alpha = overallAlpha
                        translationY = baseTranslationYPx
                    },
            ) {
                val cardW = if (cardSize.width > 0) cardSize.width.toFloat() else (size.width - 32.dp.toPx()).coerceAtLeast(120f)
                val cardH = if (cardSize.height > 0) cardSize.height.toFloat() else 84.dp.toPx()
                val cardLeft = (size.width - cardW) * 0.5f
                val cardTop = topPaddingInsideStage.toPx()
                val medallionCenter = Offset(
                    x = cardLeft + 45.dp.toPx(),
                    y = cardTop + cardH * 0.5f,
                )

                // Soft atmospheric halo behind banner
                val breath = 0.90f + 0.10f * sin(elapsed / 520f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to palette.auraCenter.copy(alpha = 0.42f * breath),
                            0.52f to palette.accent.copy(alpha = 0.14f * breath),
                            1.0f to Color.Transparent,
                        ),
                        center = medallionCenter,
                        radius = 104.dp.toPx(),
                    ),
                    radius = 104.dp.toPx(),
                    center = medallionCenter,
                )

                // Rotating celestial sunburst rays behind medallion
                if (elapsed >= BADGE_UNLOCK_IMPACT_MS - 30f) {
                    val rayIn = ((elapsed - (BADGE_UNLOCK_IMPACT_MS - 30f)) / 200f).coerceIn(0f, 1f)
                    val rayBurst = 1f - ((elapsed - BADGE_UNLOCK_IMPACT_MS) / 900f).coerceIn(0f, 1f)
                    val rayAlpha = rayIn * (0.20f + 0.34f * rayBurst.pow(1.6f))
                    val rayRotation = (elapsed - BADGE_UNLOCK_IMPACT_MS) * 0.012f
                    val rayOuter = (66.dp.toPx() + 26.dp.toPx() * rayBurst) * (1f + event.tier.index * 0.06f)
                    drawSunburstRays(
                        center = medallionCenter,
                        innerRadius = 18.dp.toPx(),
                        outerRadius = rayOuter,
                        rotationDeg = rayRotation,
                        primaryColor = palette.alloyHighlight.copy(alpha = rayAlpha),
                        secondaryColor = palette.accent.copy(alpha = rayAlpha * 0.78f),
                    )
                }

                // Dual expanding shockwave rings
                drawShockwaveRing(
                    center = medallionCenter,
                    elapsedMs = elapsed,
                    startMs = BADGE_UNLOCK_IMPACT_MS,
                    durationMs = 580f,
                    startRadius = 18.dp.toPx(),
                    endRadius = (86.dp.toPx()) * (1f + event.tier.index * 0.07f),
                    startStroke = 2.4.dp.toPx(),
                    color = palette.alloyHighlight,
                )
                drawShockwaveRing(
                    center = medallionCenter,
                    elapsedMs = elapsed,
                    startMs = BADGE_UNLOCK_IMPACT_MS + 75f,
                    durationMs = 640f,
                    startRadius = 14.dp.toPx(),
                    endRadius = (70.dp.toPx()) * (1f + event.tier.index * 0.07f),
                    startStroke = 4.2.dp.toPx(),
                    color = palette.gemGlow.copy(alpha = 0.75f),
                )
            }

            // Layer 2 (Interactive Prestige Capsule)
            val capsuleShape = RoundedCornerShape(22.dp)
            val borderShift = ((elapsed / 2600f) % 1f)
            val borderBrush = Brush.linearGradient(
                colorStops = arrayOf(
                    0.0f to palette.alloyShadow.copy(alpha = 0.72f),
                    (0.22f + 0.16f * sin(borderShift * 2f * PI.toFloat())).coerceIn(0.08f, 0.42f) to palette.alloyHighlight.copy(alpha = 0.96f),
                    0.58f to palette.alloyMid.copy(alpha = 0.85f),
                    0.85f to palette.accent.copy(alpha = 0.72f),
                    1.0f to palette.alloyShadow.copy(alpha = 0.78f),
                ),
            )

            Box(
                modifier = Modifier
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
                        scaleX = bannerScale
                        scaleY = bannerScale
                        translationY = baseTranslationYPx
                    }
                    .shadow(
                        elevation = 18.dp,
                        shape = capsuleShape,
                        ambientColor = palette.auraCenter,
                        spotColor = palette.auraCenter,
                    )
                    .clip(capsuleShape)
                    .background(
                        Brush.horizontalGradient(
                            colorStops = arrayOf(
                                0.0f to palette.surfaceTop,
                                0.42f to palette.surfaceBottom,
                                1.0f to palette.surfaceBottom,
                            ),
                        ),
                    )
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
                                val nextOffset = (dragOffsetYPx + dragAmount).coerceIn(-120f, 18f)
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
                    ),
            ) {
                // Inner metallic & jewel spotlight backdrop + sweeping diagonal sheen + chamfer border
                Canvas(modifier = Modifier.matchParentSize()) {
                    val medallionSpotlightCenter = Offset(45.dp.toPx(), size.height * 0.5f)
                    drawRect(
                        brush = Brush.radialGradient(
                            colorStops = arrayOf(
                                0.0f to palette.auraCenter.copy(alpha = 0.44f),
                                0.55f to palette.accent.copy(alpha = 0.10f),
                                1.0f to Color.Transparent,
                            ),
                            center = medallionSpotlightCenter,
                            radius = size.height * 1.45f,
                        ),
                    )

                    // Top subtle specular edge highlight
                    drawLine(
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                Color.Transparent,
                                palette.alloyHighlight.copy(alpha = 0.36f),
                                palette.accentSoft.copy(alpha = 0.20f),
                                Color.Transparent,
                            ),
                        ),
                        start = Offset(18.dp.toPx(), 1.dp.toPx()),
                        end = Offset(size.width - 18.dp.toPx(), 1.dp.toPx()),
                        strokeWidth = 1.dp.toPx(),
                    )

                    // Sweeping diagonal prismatic specular sheen
                    if (sheenProgress in 0f..1f) {
                        val sheenX = -size.width * 0.35f + (size.width * 1.70f) * easeOutCubic(sheenProgress)
                        val bandHalfW = size.width * 0.16f
                        val skew = size.height * 0.55f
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
                                    palette.alloyHighlight.copy(alpha = 0.24f * sheenStrength),
                                    Color.White.copy(alpha = 0.34f * sheenStrength),
                                    palette.gemGlow.copy(alpha = 0.18f * sheenStrength),
                                    Color.Transparent,
                                ),
                                start = Offset(sheenX - bandHalfW, 0f),
                                end = Offset(sheenX + bandHalfW, size.height),
                            ),
                            blendMode = BlendMode.Plus,
                        )
                    }

                    // Metallic bevel border
                    val strokePx = 1.25.dp.toPx()
                    val halfStroke = strokePx * 0.5f
                    drawRoundRect(
                        brush = borderBrush,
                        topLeft = Offset(halfStroke, halfStroke),
                        size = Size(size.width - strokePx, size.height - strokePx),
                        cornerRadius = CornerRadius(22.dp.toPx(), 22.dp.toPx()),
                        style = Stroke(width = strokePx),
                    )
                }

                // Foreground content row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 16.dp, top = 12.dp, bottom = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Medallion emblem chamber
                    Box(
                        modifier = Modifier.size(62.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val r = size.minDimension * 0.5f
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colorStops = arrayOf(
                                        0.0f to palette.auraCenter.copy(alpha = 0.65f),
                                        0.68f to palette.surfaceTop.copy(alpha = 0.90f),
                                        1.0f to Color.Transparent,
                                    ),
                                    center = center,
                                    radius = r,
                                ),
                                radius = r,
                            )
                            drawCircle(
                                brush = Brush.sweepGradient(
                                    colors = listOf(
                                        palette.alloyShadow.copy(alpha = 0.40f),
                                        palette.alloyHighlight.copy(alpha = 0.78f),
                                        palette.accent.copy(alpha = 0.50f),
                                        palette.alloyHighlight.copy(alpha = 0.68f),
                                        palette.alloyShadow.copy(alpha = 0.40f),
                                    ),
                                ),
                                radius = r - 1.5.dp.toPx(),
                                style = Stroke(width = 1.dp.toPx()),
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .graphicsLayer {
                                    alpha = medallionAlpha
                                    scaleX = medallionScale
                                    scaleY = medallionScale
                                    rotationY = medallionRotationY
                                    translationY = medallionFloatY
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
                                Surface(
                                    shape = CircleShape,
                                    color = palette.auraCenter.copy(alpha = 0.35f),
                                    border = BorderStroke(1.dp, palette.alloyMid.copy(alpha = 0.7f)),
                                    modifier = Modifier.size(46.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = RendererIcons.SpireBadge,
                                            contentDescription = stringResource(badge.nameResId),
                                            tint = palette.alloyHighlight,
                                            modifier = Modifier.size(24.dp),
                                        )
                                    }
                                }
                            }

                            // Brief golden-white flash right as medallion snaps face-forward
                            if (impactFlashAlpha > 0.01f) {
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    drawCircle(
                                        brush = Brush.radialGradient(
                                            colors = listOf(
                                                Color.White.copy(alpha = impactFlashAlpha),
                                                palette.alloyHighlight.copy(alpha = impactFlashAlpha * 0.65f),
                                                Color.Transparent,
                                            ),
                                            center = center,
                                            radius = size.minDimension * 0.55f,
                                        ),
                                        blendMode = BlendMode.Plus,
                                    )
                                }
                            }
                        }
                    }

                    // Title, eyebrow, tier badge, and diamond pips
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .graphicsLayer {
                                alpha = textRevealT
                                translationX = textOffsetX
                            },
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Canvas(modifier = Modifier.size(9.dp)) {
                                    drawFourPointStar(
                                        center = center,
                                        radius = size.minDimension * 0.5f,
                                        color = palette.alloyHighlight,
                                    )
                                }
                                Text(
                                    text = stringResource(
                                        if (event.isUpgrade) {
                                            R.string.badge_upgrade_eyebrow
                                        } else {
                                            R.string.badge_unlock_eyebrow
                                        },
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.alloyHighlight,
                                    letterSpacing = 0.7.sp,
                                    maxLines = 1,
                                )
                            }

                            val pillLabel = if (badge.milestones.size > 1) {
                                stringResource(event.tier.shortLabelResId())
                            } else {
                                stringResource(R.string.badge_unlock_commemorative)
                            }
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = palette.accent.copy(alpha = 0.22f),
                                border = BorderStroke(
                                    width = 0.9.dp,
                                    color = palette.alloyMid.copy(alpha = 0.68f),
                                ),
                            ) {
                                Text(
                                    text = pillLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.accentSoft,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }

                        Text(
                            text = stringResource(badge.nameResId),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFFAF8FF),
                            letterSpacing = 0.3.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            if (badge.milestones.size > 1) {
                                TierDiamondPips(
                                    totalTiers = badge.milestones.size,
                                    activeTierIndex = event.tier.index,
                                    elapsedMs = elapsed,
                                    palette = palette,
                                )
                            } else {
                                Spacer(Modifier.width(1.dp))
                            }

                            Text(
                                text = stringResource(
                                    if (isOnCurrentBadgeDetail) {
                                        R.string.badge_unlock_showcase_updated
                                    } else {
                                        R.string.badge_unlock_tap_inspect
                                    },
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.accentSoft.copy(alpha = 0.76f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // Bottom luminous hairline countdown progress bar
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(2.2.dp)
                        .background(Color.White.copy(alpha = 0.06f)),
                ) {
                    if (remainingFraction > 0.001f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(remainingFraction)
                                .fillMaxHeight()
                                .background(
                                    Brush.horizontalGradient(
                                        colors = listOf(
                                            palette.alloyMid,
                                            palette.accent,
                                            palette.gemGlow,
                                        ),
                                    ),
                                ),
                        )
                    }
                }
            }

            // Layer 3 (Foreground): Bursting 4-point stars, faceted gem diamonds, stardust & ambient sparkles
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(
                        with(density) {
                            val cardH = if (cardSize.height > 0) cardSize.height.toDp() else 84.dp
                            topPaddingInsideStage + cardH + particlePadBottom
                        },
                    )
                    .graphicsLayer {
                        alpha = overallAlpha
                        translationY = baseTranslationYPx
                    },
            ) {
                val cardW = if (cardSize.width > 0) cardSize.width.toFloat() else (size.width - 32.dp.toPx()).coerceAtLeast(120f)
                val cardH = if (cardSize.height > 0) cardSize.height.toFloat() else 84.dp.toPx()
                val cardLeft = (size.width - cardW) * 0.5f
                val cardTop = topPaddingInsideStage.toPx()
                val medallionCenter = Offset(
                    x = cardLeft + 45.dp.toPx(),
                    y = cardTop + cardH * 0.5f,
                )

                // Eruption particles
                for (p in particles) {
                    val localMs = elapsed - BADGE_UNLOCK_IMPACT_MS - p.delayMs
                    if (localMs <= 0f || localMs >= p.durationMs) continue
                    val t = (localMs / p.durationMs).coerceIn(0f, 1f)
                    val travel = 1f - (1f - t).pow(2.5f)
                    val distPx = p.distanceDp.dp.toPx() * travel
                    val px = medallionCenter.x + cos(p.angleRad) * distPx
                    val py = medallionCenter.y + sin(p.angleRad) * distPx - (p.driftUpDp.dp.toPx() * t * t)

                    val fadeIn = (t / 0.14f).coerceIn(0f, 1f)
                    val fadeOut = (1f - ((t - 0.52f) / 0.48f).coerceIn(0f, 1f)).pow(1.4f)
                    val twinkle = 0.72f + 0.28f * sin(t * p.twinkleFreq * 2f * PI.toFloat() + p.twinklePhase)
                    val pAlpha = (fadeIn * fadeOut * twinkle).coerceIn(0f, 1f)
                    if (pAlpha <= 0.01f) continue

                    val baseColor = if (p.useGemColor) palette.gemGlow else palette.alloyHighlight
                    val sizePx = p.sizeDp.dp.toPx() * (1f - 0.35f * t)
                    val pos = Offset(px, py)

                    when (p.kind) {
                        UnlockParticleKind.FOUR_POINT_STAR -> {
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(baseColor.copy(alpha = pAlpha * 0.45f), Color.Transparent),
                                    center = pos,
                                    radius = sizePx * 2.1f,
                                ),
                                radius = sizePx * 2.1f,
                                center = pos,
                            )
                            rotate(degrees = p.spinDeg * t, pivot = pos) {
                                drawFourPointStar(
                                    center = pos,
                                    radius = sizePx,
                                    color = Color.White.copy(alpha = pAlpha),
                                )
                            }
                        }

                        UnlockParticleKind.FACETED_DIAMOND -> {
                            rotate(degrees = p.spinDeg * 0.5f * t, pivot = pos) {
                                drawFacetedDiamond(
                                    center = pos,
                                    halfWidth = sizePx * 0.68f,
                                    halfHeight = sizePx,
                                    fillColor = baseColor.copy(alpha = pAlpha * 0.92f),
                                    coreColor = Color.White.copy(alpha = pAlpha * 0.85f),
                                )
                            }
                        }

                        UnlockParticleKind.STARDUST_MOTE -> {
                            drawCircle(
                                color = baseColor.copy(alpha = pAlpha * 0.88f),
                                radius = sizePx * 0.62f,
                                center = pos,
                            )
                        }
                    }
                }

                // Ambient living sparkles along the card during hold phase
                if (elapsed > 650f) {
                    val ambientIn = ((elapsed - 650f) / 450f).coerceIn(0f, 1f)
                    val timeSec = elapsed / 1000f
                    for (star in ambientStars) {
                        val pulse = ((sin(timeSec * star.speed + star.phaseOffset) + 1f) * 0.5f).pow(2.4f)
                        val starAlpha = ambientIn * pulse * 0.82f
                        if (starAlpha <= 0.03f) continue
                        val pos = Offset(
                            x = cardLeft + cardW * star.offsetXFraction,
                            y = cardTop + cardH * star.offsetYFraction - (pulse * 4.dp.toPx()),
                        )
                        val r = star.sizeDp.dp.toPx() * (0.65f + 0.45f * pulse)
                        val starColor = if (star.useAlloyColor) palette.alloyHighlight else palette.gemGlow
                        drawFourPointStar(
                            center = pos,
                            radius = r,
                            color = starColor.copy(alpha = starAlpha),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TierDiamondPips(
    totalTiers: Int,
    activeTierIndex: Int,
    elapsedMs: Float,
    palette: BadgeUnlockPalette,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (index in 0 until totalTiers) {
            val reached = index <= activeTierIndex
            val isCurrent = index == activeTierIndex
            val popDelay = 160f + index * 55f
            val popT = ((elapsedMs - popDelay) / 260f).coerceIn(0f, 1f)
            val pulseScale = if (isCurrent) {
                val settle = easeOutBack(popT, overshoot = 1.6f)
                val breath = if (elapsedMs > 500f) {
                    1f + 0.09f * sin((elapsedMs - 500f) / 340f)
                } else {
                    1f
                }
                settle * breath
            } else {
                0.75f + 0.25f * popT
            }

            Canvas(
                modifier = Modifier
                    .size(if (isCurrent) 11.dp else 9.dp)
                    .graphicsLayer {
                        scaleX = pulseScale.coerceAtLeast(0.01f)
                        scaleY = pulseScale.coerceAtLeast(0.01f)
                    },
            ) {
                val halfW = size.width * 0.36f
                val halfH = size.height * 0.46f
                if (reached) {
                    if (isCurrent) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(palette.gemGlow.copy(alpha = 0.55f), Color.Transparent),
                                center = center,
                                radius = size.maxDimension * 0.62f,
                            ),
                            radius = size.maxDimension * 0.62f,
                            center = center,
                        )
                    }
                    drawFacetedDiamond(
                        center = center,
                        halfWidth = halfW,
                        halfHeight = halfH,
                        fillColor = if (isCurrent) palette.gemGlow else palette.accentSoft.copy(alpha = 0.82f),
                        coreColor = Color.White.copy(alpha = if (isCurrent) 0.90f else 0.45f),
                    )
                } else {
                    val path = diamondPath(center, halfW, halfH)
                    drawPath(
                        path = path,
                        color = Color.White.copy(alpha = 0.24f),
                        style = Stroke(width = 1.dp.toPx()),
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawShockwaveRing(
    center: Offset,
    elapsedMs: Float,
    startMs: Float,
    durationMs: Float,
    startRadius: Float,
    endRadius: Float,
    startStroke: Float,
    color: Color,
) {
    val localMs = elapsedMs - startMs
    if (localMs <= 0f || localMs >= durationMs) return
    val t = (localMs / durationMs).coerceIn(0f, 1f)
    val eased = 1f - (1f - t).pow(2.4f)
    val radius = startRadius + (endRadius - startRadius) * eased
    val alpha = (1f - t).pow(1.7f) * 0.88f
    val stroke = (startStroke * (1f - 0.72f * t)).coerceAtLeast(0.8f)
    drawCircle(
        color = color.copy(alpha = alpha),
        radius = radius,
        center = center,
        style = Stroke(width = stroke),
    )
}

private fun DrawScope.drawSunburstRays(
    center: Offset,
    innerRadius: Float,
    outerRadius: Float,
    rotationDeg: Float,
    primaryColor: Color,
    secondaryColor: Color,
) {
    val rayCount = 8
    rotate(degrees = rotationDeg, pivot = center) {
        for (i in 0 until rayCount) {
            val angle = (i.toFloat() / rayCount.toFloat()) * (2f * PI.toFloat())
            val isPrimary = i % 2 == 0
            val length = if (isPrimary) outerRadius else outerRadius * 0.74f
            val halfSpread = if (isPrimary) 0.13f else 0.09f
            val tip = Offset(
                x = center.x + cos(angle) * length,
                y = center.y + sin(angle) * length,
            )
            val leftBase = Offset(
                x = center.x + cos(angle - halfSpread) * innerRadius,
                y = center.y + sin(angle - halfSpread) * innerRadius,
            )
            val rightBase = Offset(
                x = center.x + cos(angle + halfSpread) * innerRadius,
                y = center.y + sin(angle + halfSpread) * innerRadius,
            )
            val rayPath = Path().apply {
                moveTo(leftBase.x, leftBase.y)
                lineTo(tip.x, tip.y)
                lineTo(rightBase.x, rightBase.y)
                close()
            }
            val color = if (isPrimary) primaryColor else secondaryColor
            drawPath(
                path = rayPath,
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.0f to color,
                        0.55f to color.copy(alpha = color.alpha * 0.45f),
                        1.0f to Color.Transparent,
                    ),
                    center = center,
                    radius = length,
                ),
            )
        }
    }
}

private fun DrawScope.drawFourPointStar(
    center: Offset,
    radius: Float,
    color: Color,
) {
    val inner = radius * 0.24f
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

private fun diamondPath(center: Offset, halfWidth: Float, halfHeight: Float): Path = Path().apply {
    moveTo(center.x, center.y - halfHeight)
    lineTo(center.x + halfWidth, center.y)
    lineTo(center.x, center.y + halfHeight)
    lineTo(center.x - halfWidth, center.y)
    close()
}

private fun DrawScope.drawFacetedDiamond(
    center: Offset,
    halfWidth: Float,
    halfHeight: Float,
    fillColor: Color,
    coreColor: Color,
) {
    drawPath(path = diamondPath(center, halfWidth, halfHeight), color = fillColor)
    drawPath(path = diamondPath(center, halfWidth * 0.45f, halfHeight * 0.45f), color = coreColor)
}

private fun easeOutCubic(t: Float): Float {
    val clamped = t.coerceIn(0f, 1f)
    return 1f - (1f - clamped).pow(3f)
}

private fun easeOutBack(t: Float, overshoot: Float = 1.4f): Float {
    val clamped = t.coerceIn(0f, 1f)
    val shifted = clamped - 1f
    return 1f + (overshoot + 1f) * shifted.pow(3f) + overshoot * shifted.pow(2f)
}

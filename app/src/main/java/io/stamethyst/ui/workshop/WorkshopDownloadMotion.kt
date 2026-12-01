package io.stamethyst.ui.workshop

import android.os.Build
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.stamethyst.ui.haptics.LauncherHaptics

internal object WorkshopDownloadMotion {
    const val COLOR_TRANSITION_MS = 220
    const val ICON_ENTER_MS = 190
    const val ICON_EXIT_MS = 120
    const val PROGRESS_TWEEN_MS = 360
    const val FLIGHT_DURATION_MS = 430
    const val FLIGHT_LANDING_THRESHOLD = 0.86f
    const val FLIGHT_STAGGER_MS = 75L
    const val MAX_CONCURRENT_FLIGHTS = 4
    const val MAX_STAGGERED_BATCH_FLIGHTS = 3

    val colorSpec = tween<Color>(durationMillis = COLOR_TRANSITION_MS, easing = FastOutSlowInEasing)
    val progressSpec = tween<Float>(durationMillis = PROGRESS_TWEEN_MS, easing = LinearOutSlowInEasing)
    val pressScaleSpring = spring<Float>(
        dampingRatio = Spring.DampingRatioMediumBouncy,
        stiffness = 700f,
    )
    val landingBounceSpring = spring<Float>(
        dampingRatio = 0.46f,
        stiffness = 500f,
    )
    val popInSpring = spring<Float>(
        dampingRatio = 0.52f,
        stiffness = 520f,
    )
    val cardSizeSpring = spring<IntSize>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 420f,
    )
    val listPlacementSpring = spring<IntOffset>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 440f,
    )
    val listFadeInSpec = tween<Float>(durationMillis = 220, easing = FastOutSlowInEasing)
    val listFadeOutSpec = tween<Float>(durationMillis = 160, easing = FastOutSlowInEasing)

    fun iconSwapTransition(): ContentTransform = (
        fadeIn(tween(ICON_ENTER_MS, easing = FastOutSlowInEasing)) +
            scaleIn(
                initialScale = 0.72f,
                animationSpec = tween(ICON_ENTER_MS, easing = FastOutSlowInEasing),
            )
        ) togetherWith (
        fadeOut(tween(ICON_EXIT_MS, easing = FastOutSlowInEasing)) +
            scaleOut(
                targetScale = 0.72f,
                animationSpec = tween(ICON_EXIT_MS, easing = FastOutSlowInEasing),
            )
        )
}

@Composable
internal fun rememberDownloadAnimationsEnabled(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) > 0f
        }.getOrDefault(true)
    }
}

internal object WorkshopDownloadHaptics {
    fun onActionTap(view: View) {
        val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            HapticFeedbackConstants.CONTEXT_CLICK
        } else {
            HapticFeedbackConstants.KEYBOARD_TAP
        }
        LauncherHaptics.perform(view, constant)
    }

    fun onFlightLanded(view: View) {
        LauncherHaptics.perform(view, HapticFeedbackConstants.CLOCK_TICK)
    }

    fun onCompleted(view: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            LauncherHaptics.perform(view, HapticFeedbackConstants.CONFIRM)
        } else {
            LauncherHaptics.vibrateToggle(view.context)
        }
    }

    fun onFailed(view: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            LauncherHaptics.perform(view, HapticFeedbackConstants.REJECT)
        } else {
            LauncherHaptics.perform(view, HapticFeedbackConstants.CLOCK_TICK)
        }
    }
}

@Composable
internal fun RollingCountText(
    count: Int,
    modifier: Modifier = Modifier,
    format: (Int) -> String = { if (it > 99) "99+" else it.toString() },
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
) {
    val tabularStyle = remember(style) { style.copy(fontFeatureSettings = "tnum") }
    AnimatedContent(
        targetState = count,
        modifier = modifier,
        transitionSpec = {
            val increasing = targetState >= initialState
            val enterOffset: (Int) -> Int = { height -> if (increasing) height / 2 else -height / 2 }
            val exitOffset: (Int) -> Int = { height -> if (increasing) -height / 2 else height / 2 }
            (
                fadeIn(tween(180)) +
                    slideInVertically(tween(220, easing = FastOutSlowInEasing), initialOffsetY = enterOffset)
                ) togetherWith (
                fadeOut(tween(120)) +
                    slideOutVertically(tween(200, easing = FastOutSlowInEasing), targetOffsetY = exitOffset)
                ) using SizeTransform(clip = false)
        },
        label = "workshopRollingCountText",
    ) { targetCount ->
        Text(
            text = format(targetCount),
            style = tabularStyle,
            color = color,
            fontWeight = fontWeight,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
internal fun rememberIndeterminateSweepAngle(active: Boolean): Float {
    if (!active) return 0f
    val infinite = rememberInfiniteTransition(label = "workshopIndeterminateSweep")
    return infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1050, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "workshopIndeterminateAngle",
    ).value
}

@Composable
internal fun rememberShimmerFraction(active: Boolean): Float {
    if (!active) return 0f
    val infinite = rememberInfiniteTransition(label = "workshopShimmer")
    return infinite.animateFloat(
        initialValue = -0.35f,
        targetValue = 1.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "workshopShimmerFraction",
    ).value
}

internal fun DrawScope.drawProgressRing(
    strokeWidthPx: Float,
    trackColor: Color,
    progressColor: Color,
    progress: Float?,
    indeterminateAngle: Float,
    insetPx: Float = strokeWidthPx / 2f,
) {
    val diameter = minOf(size.width, size.height) - insetPx * 2f
    if (diameter <= 0f) return
    val topLeft = Offset(
        x = (size.width - diameter) / 2f,
        y = (size.height - diameter) / 2f,
    )
    val arcSize = Size(diameter, diameter)
    val stroke = Stroke(width = strokeWidthPx, cap = StrokeCap.Round)
    drawArc(
        color = trackColor,
        startAngle = 0f,
        sweepAngle = 360f,
        useCenter = false,
        topLeft = topLeft,
        size = arcSize,
        style = stroke,
    )
    if (progress != null) {
        val sweep = (progress.coerceIn(0f, 1f) * 360f).coerceAtLeast(if (progress > 0f) 6f else 0f)
        if (sweep > 0f) {
            drawArc(
                color = progressColor,
                startAngle = -90f,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = stroke,
            )
        }
    } else {
        drawArc(
            color = progressColor,
            startAngle = indeterminateAngle - 90f,
            sweepAngle = 108f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = stroke,
        )
    }
}

/**
 * 120Hz-native vector downloading glyph matching the 2dp rounded line-art language of
 * `ic_workshop_download` without drawing a redundant outer ring inside the progress ring.
 */
@Composable
internal fun WorkshopAnimatedDownloadArrow(
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
    animating: Boolean = true,
) {
    val cycle = if (animating) {
        val infinite = rememberInfiniteTransition(label = "workshopDownloadArrowCycle")
        infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1080, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "workshopDownloadArrowPhase",
        ).value
    } else {
        0.5f
    }

    Canvas(modifier = Modifier.size(size).then(modifier)) {
        val scale = this.size.minDimension / 24f
        val strokeWidth = 2f * scale
        val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)

        // Bottom tray bar (matches ic_workshop_download's M6,19H18).
        drawLine(
            color = color,
            start = Offset(6f * scale, 19f * scale),
            end = Offset(18f * scale, 19f * scale),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round,
        )

        // Clip above the tray so the descending arrow cleanly flows into the tray and re-enters from top.
        clipRect(left = 0f, top = 0f, right = this.size.width, bottom = 17.2f * scale) {
            fun drawArrowAt(phase: Float) {
                // phase in [0..1]: starts slightly above top, settles through center, exits toward tray.
                val yShift = (-10f + 20f * phase) * scale
                val alpha = when {
                    phase < 0.22f -> (phase / 0.22f).coerceIn(0f, 1f)
                    phase > 0.78f -> ((1f - phase) / 0.22f).coerceIn(0f, 1f)
                    else -> 1f
                }
                if (alpha <= 0.01f) return
                val arrowColor = color.copy(alpha = color.alpha * alpha)
                val cx = 12f * scale
                val topY = 4.5f * scale + yShift
                val tipY = 14.5f * scale + yShift
                val wingY = 10.6f * scale + yShift
                val wingDx = 4.1f * scale

                drawLine(
                    color = arrowColor,
                    start = Offset(cx, topY),
                    end = Offset(cx, tipY),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
                val chevron = Path().apply {
                    moveTo(cx - wingDx, wingY)
                    lineTo(cx, tipY)
                    lineTo(cx + wingDx, wingY)
                }
                drawPath(path = chevron, color = arrowColor, style = stroke)
            }

            if (animating) {
                drawArrowAt(cycle)
                drawArrowAt((cycle + 0.5f) % 1f)
            } else {
                drawArrowAt(0.5f)
            }
        }
    }
}

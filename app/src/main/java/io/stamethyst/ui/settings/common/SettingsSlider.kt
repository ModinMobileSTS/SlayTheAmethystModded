package io.stamethyst.ui.settings.common

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs

private val SettingsSliderTrackHeight = 6.dp
private val SettingsSliderThumbDiameter = 20.dp
private val SettingsSliderThumbRestingRadius = 10.dp
private val SettingsSliderThumbActiveRadius = 11.dp
private val SettingsSliderThumbRingRestingStroke = 2.5.dp
private val SettingsSliderThumbRingActiveStroke = 2.75.dp
private val SettingsSliderThumbHaloRadius = 17.dp
private val SettingsSliderThumbCenterDotRadius = 2.5.dp
private val SettingsSliderTrackEdgeInset = 0.5.dp
private val SettingsSliderTickRadius = 1.25.dp
private val SettingsSliderTouchHeight = 36.dp
private const val SettingsSliderMaxVisibleTickSteps = 8

/**
 * Quiet, inset-grouped slider tuned for launcher settings:
 * a slim 6dp pill track with a crisp surface-core ring thumb that aligns flush with row edges.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
    showTickMarks: Boolean = shouldShowSettingsSliderTicks(steps),
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    CompositionLocalProvider(
        LocalMinimumInteractiveComponentSize provides SettingsSliderTouchHeight,
    ) {
        Slider(
            value = value,
            onValueChange = onValueChange,
            modifier = modifier,
            enabled = enabled,
            onValueChangeFinished = onValueChangeFinished,
            interactionSource = interactionSource,
            steps = steps,
            valueRange = valueRange,
            thumb = { sliderState ->
                SettingsSliderThumb(
                    interactionSource = interactionSource,
                    sliderState = sliderState,
                    enabled = enabled,
                )
            },
            track = { sliderState ->
                SettingsSliderTrack(
                    sliderState = sliderState,
                    enabled = enabled,
                    showTickMarks = showTickMarks,
                )
            },
        )
    }
}

internal fun shouldShowSettingsSliderTicks(steps: Int): Boolean =
    steps in 1..SettingsSliderMaxVisibleTickSteps

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSliderTrack(
    sliderState: SliderState,
    enabled: Boolean,
    showTickMarks: Boolean,
) {
    val colorScheme = MaterialTheme.colorScheme
    val isLight = colorScheme.background.luminance() > 0.5f

    val inactiveTrackColor = if (enabled) {
        lerp(
            colorScheme.outlineVariant,
            colorScheme.secondaryContainer,
            if (isLight) 0.55f else 0.45f,
        )
    } else {
        colorScheme.onSurface.copy(alpha = 0.10f)
    }
    val activeTrackColor = if (enabled) {
        colorScheme.primary
    } else {
        colorScheme.onSurface.copy(alpha = 0.24f)
    }
    val activeTickColor = colorScheme.onPrimary.copy(alpha = if (enabled) 0.52f else 0.24f)
    val inactiveTickColor = colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 0.34f else 0.16f)

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(SettingsSliderTrackHeight),
    ) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas

        val isRtl = layoutDirection == LayoutDirection.Rtl
        val fraction = sliderState.coercedValueAsFraction.coerceIn(0f, 1f)
        val trackHeight = size.height
        val cornerRadius = CornerRadius(trackHeight / 2f, trackHeight / 2f)
        val thumbRadiusPx = SettingsSliderThumbRestingRadius.toPx()
        // Material Slider shrinks the track slot by thumbWidth so endpoints meet thumb centers.
        // Extending into the thumb radius keeps the pill visually flush with the row's text edges,
        // while the 0.5dp inset guarantees the rounded cap stays hidden behind the thumb at 0%/100%.
        val overhangPx = (thumbRadiusPx - SettingsSliderTrackEdgeInset.toPx()).coerceAtLeast(0f)
        val fullLeft = -overhangPx
        val fullRight = size.width + overhangPx
        val fullWidth = (fullRight - fullLeft).coerceAtLeast(0f)

        drawRoundRect(
            color = inactiveTrackColor,
            topLeft = Offset(fullLeft, 0f),
            size = Size(fullWidth, trackHeight),
            cornerRadius = cornerRadius,
        )

        val thumbCenterX = if (isRtl) {
            size.width * (1f - fraction)
        } else {
            size.width * fraction
        }

        if (fraction > 0.001f) {
            val activeLeft = if (isRtl) thumbCenterX else fullLeft
            val activeRight = if (isRtl) fullRight else thumbCenterX
            val activeWidth = (activeRight - activeLeft).coerceAtLeast(0f)
            if (activeWidth > 0f) {
                drawRoundRect(
                    color = activeTrackColor,
                    topLeft = Offset(activeLeft, 0f),
                    size = Size(activeWidth, trackHeight),
                    cornerRadius = cornerRadius,
                )
            }
        }

        val steps = sliderState.steps
        if (showTickMarks && steps > 0) {
            val tickRadiusPx = SettingsSliderTickRadius.toPx()
            val intervals = steps + 1
            val clearancePx = thumbRadiusPx + tickRadiusPx
            for (stepIndex in 1..steps) {
                val tickFraction = stepIndex.toFloat() / intervals
                val tickX = if (isRtl) {
                    size.width * (1f - tickFraction)
                } else {
                    size.width * tickFraction
                }
                if (abs(tickX - thumbCenterX) < clearancePx) continue
                drawCircle(
                    color = if (tickFraction <= fraction) activeTickColor else inactiveTickColor,
                    radius = tickRadiusPx,
                    center = Offset(tickX, center.y),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSliderThumb(
    interactionSource: MutableInteractionSource,
    sliderState: SliderState,
    enabled: Boolean,
) {
    val isPressed by interactionSource.collectIsPressedAsState()
    val isDragged by interactionSource.collectIsDraggedAsState()
    val isActive = enabled && (isPressed || isDragged || sliderState.isDragging)
    val activeProgress by animateFloatAsState(
        targetValue = if (isActive) 1f else 0f,
        animationSpec = spring(
            dampingRatio = 0.85f,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "settings_slider_thumb_active",
    )

    val colorScheme = MaterialTheme.colorScheme
    val isLight = colorScheme.background.luminance() > 0.5f
    val coreColor = settingsGroupContainerColor()
    // Blend to an opaque muted tone when disabled so the track never bleeds through the ring.
    val ringColor = if (enabled) {
        colorScheme.primary
    } else {
        lerp(coreColor, colorScheme.onSurface, 0.34f)
    }
    val haloColor = colorScheme.primary
    val shadowAlpha = when {
        !enabled -> 0.06f
        isLight -> 0.14f
        else -> 0.30f
    }

    Canvas(modifier = Modifier.size(SettingsSliderThumbDiameter)) {
        val progress = activeProgress.coerceIn(0f, 1f)
        val thumbRadiusPx = androidx.compose.ui.unit.lerp(
            SettingsSliderThumbRestingRadius,
            SettingsSliderThumbActiveRadius,
            progress,
        ).toPx()
        val ringStrokePx = androidx.compose.ui.unit.lerp(
            SettingsSliderThumbRingRestingStroke,
            SettingsSliderThumbRingActiveStroke,
            progress,
        ).toPx()

        if (progress > 0.01f) {
            val haloRadiusPx = thumbRadiusPx +
                (SettingsSliderThumbHaloRadius.toPx() - thumbRadiusPx) * progress
            drawCircle(
                color = haloColor.copy(alpha = 0.14f * progress),
                radius = haloRadiusPx,
                center = center,
            )
        }

        val shadowRadiusPx = thumbRadiusPx + 2.25.dp.toPx()
        val shadowCenter = Offset(center.x, center.y + 0.75.dp.toPx())
        drawCircle(
            brush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.55f to Color.Black.copy(alpha = shadowAlpha),
                    1.0f to Color.Transparent,
                ),
                center = shadowCenter,
                radius = shadowRadiusPx,
            ),
            radius = shadowRadiusPx,
            center = shadowCenter,
        )

        // Opaque core cleanly masks the track behind the knob.
        drawCircle(
            color = coreColor,
            radius = (thumbRadiusPx - ringStrokePx / 2f).coerceAtLeast(0f),
            center = center,
        )

        drawCircle(
            color = ringColor,
            radius = (thumbRadiusPx - ringStrokePx / 2f).coerceAtLeast(0f),
            center = center,
            style = Stroke(width = ringStrokePx),
        )

        if (enabled && progress > 0.01f) {
            drawCircle(
                color = ringColor.copy(alpha = progress),
                radius = SettingsSliderThumbCenterDotRadius.toPx() * progress,
                center = center,
            )
        }
    }
}

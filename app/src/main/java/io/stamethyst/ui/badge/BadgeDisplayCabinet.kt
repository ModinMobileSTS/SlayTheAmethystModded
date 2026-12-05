package io.stamethyst.ui.badge

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils

internal object CabinetDimensions {
    val OuterCornerRadius: Dp = 20.dp
    val CrownHeight: Dp = 20.dp
    val PlinthHeight: Dp = 20.dp
    val PillarWidth: Dp = 9.dp
    val InnerWallDepth: Dp = 11.dp
    val SlotHorizontalInset: Dp = PillarWidth + InnerWallDepth
    val SlotSpacing: Dp = 12.dp
    val StageHeight: Dp = 186.dp
    val SoffitDepth: Dp = 14.dp
    val ShelfDeckDepth: Dp = 34.dp
    val MedallionBottomPadding: Dp = 13.dp
    val MedallionMaxSize: Dp = 124.dp
    val FrontLipBottomPadding: Dp = 10.dp
    val ShelfLipMinHeight: Dp = 36.dp
}

@Immutable
internal data class CabinetPalette(
    val isDark: Boolean,
    val outerBorder: Color,
    val crownTop: Color,
    val crownMid: Color,
    val crownBottom: Color,
    val crownHighlight: Color,
    val pillarOuter: Color,
    val pillarMid: Color,
    val pillarInner: Color,
    val sideWallTop: Color,
    val sideWallBottom: Color,
    val sideWallBounce: Color,
    val soffitFront: Color,
    val soffitBack: Color,
    val backWallTop: Color,
    val backWallBottom: Color,
    val backWallFluteHighlight: Color,
    val backWallFluteShadow: Color,
    val alcoveDividerLine: Color,
    val shelfTopBack: Color,
    val shelfTopFront: Color,
    val shelfEdgeCatchLight: Color,
    val shelfEdgeLitHotspot: Color,
    val shelfFrontTop: Color,
    val shelfFrontBottom: Color,
    val grainLight: Color,
    val grainDark: Color,
    val shadowDeep: Color,
    val shadowSoft: Color,
    val glassGlint: Color,
    val downlightBezelOuter: Color,
    val downlightBezelHighlight: Color,
    val downlightCoreLit: Color,
    val downlightCoreOff: Color,
    val downlightCeilingBloom: Color,
    val downlightWallWash: Color,
    val downlightWallHalo: Color,
    val downlightShelfPool: Color,
    val downlightShelfSpecular: Color,
    val medalRimHalo: Color,
    val standHighlight: Color,
    val standMid: Color,
    val standSkirt: Color,
    val standShadow: Color,
    val standLockedFill: Color,
    val lockedSlotHalo: Color,
    val lockedSlotInnerHalo: Color,
    val plinthTop: Color,
    val plinthStep: Color,
    val plinthBottom: Color,
)

@Composable
internal fun rememberCabinetPalette(
    colorScheme: ColorScheme = MaterialTheme.colorScheme,
): CabinetPalette = remember(colorScheme) {
    val isDark = colorScheme.background.luminance() < 0.5f
    if (isDark) {
        val warmGalleryLight = blendColor(colorScheme.primaryContainer, Color(0xFFFFF8EE), 0.72f)
        CabinetPalette(
            isDark = true,
            outerBorder = colorScheme.outlineVariant.copy(alpha = 0.48f),
            crownTop = blendColor(colorScheme.surfaceContainerHighest, Color.White, 0.05f),
            crownMid = colorScheme.surfaceContainerHigh,
            crownBottom = blendColor(colorScheme.surfaceContainer, Color.Black, 0.14f),
            crownHighlight = Color.White.copy(alpha = 0.14f),
            pillarOuter = blendColor(colorScheme.surfaceContainerHigh, Color.White, 0.03f),
            pillarMid = colorScheme.surfaceContainerHigh,
            pillarInner = blendColor(colorScheme.surfaceContainer, Color.Black, 0.22f),
            sideWallTop = blendColor(colorScheme.surfaceContainerLow, Color.Black, 0.38f),
            sideWallBottom = blendColor(colorScheme.surfaceContainerLow, Color.Black, 0.16f),
            sideWallBounce = warmGalleryLight.copy(alpha = 0.10f),
            soffitFront = blendColor(colorScheme.surfaceContainer, Color.Black, 0.34f),
            soffitBack = blendColor(colorScheme.surfaceContainerLowest, Color.Black, 0.42f),
            backWallTop = blendColor(colorScheme.surfaceContainerLowest, Color.Black, 0.34f),
            backWallBottom = blendColor(colorScheme.surfaceContainerLowest, Color.Black, 0.12f),
            backWallFluteHighlight = Color.White.copy(alpha = 0.034f),
            backWallFluteShadow = Color.Black.copy(alpha = 0.22f),
            alcoveDividerLine = Color.Black.copy(alpha = 0.30f),
            shelfTopBack = blendColor(colorScheme.surfaceContainerLow, Color.Black, 0.32f),
            shelfTopFront = blendColor(colorScheme.surfaceContainerHigh, colorScheme.primary, 0.08f),
            shelfEdgeCatchLight = blendColor(colorScheme.primaryContainer, Color.White, 0.40f).copy(alpha = 0.24f),
            shelfEdgeLitHotspot = warmGalleryLight.copy(alpha = 0.56f),
            shelfFrontTop = colorScheme.surfaceContainer,
            shelfFrontBottom = blendColor(colorScheme.surfaceContainerLow, Color.Black, 0.28f),
            grainLight = Color.White.copy(alpha = 0.036f),
            grainDark = Color.Black.copy(alpha = 0.12f),
            shadowDeep = Color.Black.copy(alpha = 0.68f),
            shadowSoft = Color.Black.copy(alpha = 0.36f),
            glassGlint = Color.White.copy(alpha = 0.028f),
            downlightBezelOuter = Color.Black.copy(alpha = 0.72f),
            downlightBezelHighlight = Color.White.copy(alpha = 0.16f),
            downlightCoreLit = Color(0xFFFFFCF6),
            downlightCoreOff = colorScheme.outlineVariant.copy(alpha = 0.20f),
            downlightCeilingBloom = warmGalleryLight.copy(alpha = 0.24f),
            downlightWallWash = warmGalleryLight.copy(alpha = 0.22f),
            downlightWallHalo = blendColor(colorScheme.primary, warmGalleryLight, 0.55f).copy(alpha = 0.14f),
            downlightShelfPool = warmGalleryLight.copy(alpha = 0.24f),
            downlightShelfSpecular = blendColor(colorScheme.primaryContainer, Color.White, 0.58f).copy(alpha = 0.18f),
            medalRimHalo = warmGalleryLight.copy(alpha = 0.14f),
            standHighlight = blendColor(colorScheme.surfaceContainerHighest, Color.White, 0.34f),
            standMid = blendColor(colorScheme.surfaceContainerHigh, colorScheme.primary, 0.14f),
            standSkirt = blendColor(colorScheme.surfaceContainerLow, Color.Black, 0.24f),
            standShadow = blendColor(colorScheme.surfaceContainerLowest, Color.Black, 0.52f),
            standLockedFill = blendColor(colorScheme.surfaceContainer, Color.Black, 0.34f),
            lockedSlotHalo = colorScheme.outlineVariant.copy(alpha = 0.18f),
            lockedSlotInnerHalo = colorScheme.outlineVariant.copy(alpha = 0.09f),
            plinthTop = colorScheme.surfaceContainerLow,
            plinthStep = colorScheme.surfaceContainer,
            plinthBottom = blendColor(colorScheme.surfaceContainerLowest, Color.Black, 0.24f),
        )
    } else {
        val warmGalleryLight = blendColor(colorScheme.primaryContainer, Color.White, 0.78f)
        CabinetPalette(
            isDark = false,
            outerBorder = colorScheme.outlineVariant.copy(alpha = 0.58f),
            crownTop = colorScheme.surfaceContainerLowest,
            crownMid = colorScheme.surfaceContainerLow,
            crownBottom = colorScheme.surfaceContainer,
            crownHighlight = Color.White.copy(alpha = 0.90f),
            pillarOuter = colorScheme.surfaceContainerLowest,
            pillarMid = colorScheme.surfaceContainerLow,
            pillarInner = colorScheme.surfaceContainerHigh,
            sideWallTop = blendColor(colorScheme.surfaceContainerHighest, colorScheme.onSurface, 0.09f),
            sideWallBottom = blendColor(colorScheme.surfaceContainerHigh, colorScheme.onSurface, 0.04f),
            sideWallBounce = Color.White.copy(alpha = 0.38f),
            soffitFront = blendColor(colorScheme.surfaceContainerHigh, colorScheme.onSurface, 0.07f),
            soffitBack = blendColor(colorScheme.surfaceContainerHighest, colorScheme.onSurface, 0.10f),
            backWallTop = blendColor(colorScheme.surfaceContainerHigh, colorScheme.onSurface, 0.07f),
            backWallBottom = colorScheme.surfaceContainerLow,
            backWallFluteHighlight = Color.White.copy(alpha = 0.45f),
            backWallFluteShadow = colorScheme.onSurface.copy(alpha = 0.045f),
            alcoveDividerLine = colorScheme.onSurface.copy(alpha = 0.06f),
            shelfTopBack = blendColor(colorScheme.surfaceContainerHigh, colorScheme.onSurface, 0.06f),
            shelfTopFront = colorScheme.surfaceContainerLowest,
            shelfEdgeCatchLight = Color.White.copy(alpha = 0.78f),
            shelfEdgeLitHotspot = Color.White,
            shelfFrontTop = colorScheme.surfaceContainerLowest,
            shelfFrontBottom = colorScheme.surfaceContainer,
            grainLight = Color.White.copy(alpha = 0.52f),
            grainDark = colorScheme.onSurface.copy(alpha = 0.036f),
            shadowDeep = colorScheme.onSurface.copy(alpha = 0.22f),
            shadowSoft = colorScheme.onSurface.copy(alpha = 0.10f),
            glassGlint = Color.White.copy(alpha = 0.16f),
            downlightBezelOuter = colorScheme.onSurface.copy(alpha = 0.24f),
            downlightBezelHighlight = Color.White.copy(alpha = 0.70f),
            downlightCoreLit = Color.White,
            downlightCoreOff = colorScheme.onSurfaceVariant.copy(alpha = 0.22f),
            downlightCeilingBloom = Color.White.copy(alpha = 0.56f),
            downlightWallWash = Color.White.copy(alpha = 0.68f),
            downlightWallHalo = warmGalleryLight.copy(alpha = 0.50f),
            downlightShelfPool = Color.White.copy(alpha = 0.72f),
            downlightShelfSpecular = colorScheme.primaryContainer.copy(alpha = 0.38f),
            medalRimHalo = Color.White.copy(alpha = 0.42f),
            standHighlight = Color.White.copy(alpha = 0.90f),
            standMid = blendColor(colorScheme.surfaceContainerHigh, colorScheme.primary, 0.16f),
            standSkirt = blendColor(colorScheme.surfaceContainerHighest, colorScheme.onSurface, 0.12f),
            standShadow = blendColor(colorScheme.surfaceContainerHighest, colorScheme.onSurface, 0.22f),
            standLockedFill = blendColor(colorScheme.surfaceContainerHigh, colorScheme.onSurface, 0.09f),
            lockedSlotHalo = colorScheme.onSurface.copy(alpha = 0.12f),
            lockedSlotInnerHalo = colorScheme.onSurface.copy(alpha = 0.06f),
            plinthTop = colorScheme.surfaceContainer,
            plinthStep = colorScheme.surfaceContainerLow,
            plinthBottom = colorScheme.surfaceContainerHigh,
        )
    }
}

@Composable
internal fun CabinetCrown(
    palette: CabinetPalette,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(CabinetDimensions.CrownHeight),
    ) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val pillarW = CabinetDimensions.PillarWidth.toPx()

        // Multi-step architectural cornice molding
        drawRect(
            brush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0.0f to palette.crownTop,
                    0.52f to palette.crownMid,
                    1.0f to palette.crownBottom,
                ),
            ),
        )
        // Top bevel specular highlight
        drawLine(
            color = palette.crownHighlight,
            start = Offset(0f, 1.dp.toPx()),
            end = Offset(w, 1.dp.toPx()),
            strokeWidth = 1.2.dp.toPx(),
        )
        // Stepped molding reveal groove + lower brow catch-light
        val stepY = h * 0.62f
        drawLine(
            color = palette.grainDark,
            start = Offset(pillarW, stepY),
            end = Offset(w - pillarW, stepY),
            strokeWidth = 1.dp.toPx(),
        )
        drawLine(
            color = palette.grainLight,
            start = Offset(pillarW, stepY + 1.2.dp.toPx()),
            end = Offset(w - pillarW, stepY + 1.2.dp.toPx()),
            strokeWidth = 0.8.dp.toPx(),
        )
        // Subtle 45-degree corner miter joins into the side pillars
        drawLine(
            color = palette.shadowSoft.copy(alpha = palette.shadowSoft.alpha * 0.65f),
            start = Offset(0f, 0f),
            end = Offset(pillarW, h),
            strokeWidth = 0.8.dp.toPx(),
        )
        drawLine(
            color = palette.shadowSoft.copy(alpha = palette.shadowSoft.alpha * 0.65f),
            start = Offset(w, 0f),
            end = Offset(w - pillarW, h),
            strokeWidth = 0.8.dp.toPx(),
        )
        // Overhang underside shadow edge
        drawLine(
            color = palette.shadowDeep,
            start = Offset(0f, h - 0.8.dp.toPx()),
            end = Offset(w, h - 0.8.dp.toPx()),
            strokeWidth = 1.6.dp.toPx(),
        )
    }
}

@Composable
internal fun CabinetBasePlinth(
    palette: CabinetPalette,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(CabinetDimensions.PlinthHeight),
    ) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val pillarW = CabinetDimensions.PillarWidth.toPx()

        drawRect(
            brush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0.0f to palette.plinthTop,
                    0.38f to palette.plinthStep,
                    1.0f to palette.plinthBottom,
                ),
            ),
        )
        // Deep recessed shadow reveal under the bottom shelf beam
        val revealH = 7.dp.toPx()
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    palette.shadowDeep.copy(alpha = palette.shadowDeep.alpha * 0.80f),
                    Color.Transparent,
                ),
                startY = 0f,
                endY = revealH,
            ),
            size = Size(w, revealH),
        )
        // Stepped architectural plinth molding lip
        val stepY = h * 0.42f
        drawLine(
            color = palette.crownHighlight.copy(alpha = palette.crownHighlight.alpha * 0.85f),
            start = Offset(pillarW * 0.6f, stepY),
            end = Offset(w - pillarW * 0.6f, stepY),
            strokeWidth = 1.dp.toPx(),
        )
        drawLine(
            color = palette.grainDark,
            start = Offset(pillarW * 0.6f, stepY + 1.2.dp.toPx()),
            end = Offset(w - pillarW * 0.6f, stepY + 1.2.dp.toPx()),
            strokeWidth = 0.8.dp.toPx(),
        )
        // Subtle corner miter lines into the base plinth
        drawLine(
            color = palette.shadowSoft.copy(alpha = palette.shadowSoft.alpha * 0.55f),
            start = Offset(pillarW, 0f),
            end = Offset(0f, h),
            strokeWidth = 0.8.dp.toPx(),
        )
        drawLine(
            color = palette.shadowSoft.copy(alpha = palette.shadowSoft.alpha * 0.55f),
            start = Offset(w - pillarW, 0f),
            end = Offset(w, h),
            strokeWidth = 0.8.dp.toPx(),
        )
    }
}

internal fun DrawScope.drawShelfBayBackdrop(
    palette: CabinetPalette,
    columns: Int,
    slotUnlocked: List<Boolean>,
    slotHasBadge: List<Boolean>,
    stageHeight: Dp,
) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f || columns <= 0) return

    val pillarW = CabinetDimensions.PillarWidth.toPx()
    val insetX = CabinetDimensions.SlotHorizontalInset.toPx()
    val spacingPx = CabinetDimensions.SlotSpacing.toPx()
    val stageH = stageHeight.toPx().coerceAtMost(h)
    val soffitDepth = CabinetDimensions.SoffitDepth.toPx()
    val shelfDeckDepth = CabinetDimensions.ShelfDeckDepth.toPx()
    val shelfBackY = (stageH - shelfDeckDepth).coerceAtLeast(soffitDepth)

    val backWidth = (w - insetX * 2f).coerceAtLeast(0f)
    val backHeight = (shelfBackY - soffitDepth).coerceAtLeast(0f)
    val contentWidth = (w - insetX * 2f).coerceAtLeast(1f)
    val slotW = ((contentWidth - spacingPx * (columns - 1)) / columns).coerceAtLeast(1f)

    // 1. Recessed architectural fluted backboard (bounded cleanly by the 4 interior corners)
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(palette.backWallTop, palette.backWallBottom),
            startY = soffitDepth,
            endY = shelfBackY,
        ),
        topLeft = Offset(insetX, soffitDepth),
        size = Size(backWidth, backHeight),
    )

    // Tactile paired-rib architectural fluting (shadow trough + highlight ridge)
    val fluteStep = 9.dp.toPx()
    var fx = insetX + fluteStep * 0.5f
    val fluteMaxX = w - insetX
    while (fx < fluteMaxX) {
        drawLine(
            color = palette.backWallFluteShadow,
            start = Offset(fx, soffitDepth),
            end = Offset(fx, shelfBackY),
            strokeWidth = 1.dp.toPx(),
        )
        drawLine(
            color = palette.backWallFluteHighlight,
            start = Offset(fx + 1.dp.toPx(), soffitDepth),
            end = Offset(fx + 1.dp.toPx(), shelfBackY),
            strokeWidth = 0.8.dp.toPx(),
        )
        fx += fluteStep
    }

    // Subtle recessed architectural bay dividers separating adjacent alcoves
    if (columns > 1) {
        for (dividerIndex in 0 until columns - 1) {
            val dividerX = insetX + (dividerIndex + 1) * slotW + dividerIndex * spacingPx + spacingPx * 0.5f
            drawLine(
                color = palette.alcoveDividerLine,
                start = Offset(dividerX, soffitDepth),
                end = Offset(dividerX, shelfBackY),
                strokeWidth = 1.dp.toPx(),
            )
            drawLine(
                color = palette.backWallFluteHighlight,
                start = Offset(dividerX + 1.dp.toPx(), soffitDepth),
                end = Offset(dividerX + 1.dp.toPx(), shelfBackY),
                strokeWidth = 0.8.dp.toPx(),
            )
        }
    }

    // 2. Perspective ceiling soffit (underside overhang of crown / upper shelf)
    val ceilingSoffitPath = Path().apply {
        moveTo(pillarW, 0f)
        lineTo(w - pillarW, 0f)
        lineTo(w - insetX, soffitDepth)
        lineTo(insetX, soffitDepth)
        close()
    }
    drawPath(
        path = ceilingSoffitPath,
        brush = Brush.verticalGradient(
            colors = listOf(palette.soffitFront, palette.soffitBack),
            startY = 0f,
            endY = soffitDepth,
        ),
    )

    // 3. 3D perspective angled inner side walls with bounce light from adjacent lit bays
    val leftWallPath = Path().apply {
        moveTo(pillarW, 0f)
        lineTo(insetX, soffitDepth)
        lineTo(insetX, shelfBackY)
        lineTo(pillarW, stageH)
        close()
    }
    drawPath(
        path = leftWallPath,
        brush = Brush.verticalGradient(
            colors = listOf(palette.sideWallTop, palette.sideWallBottom),
            startY = 0f,
            endY = stageH,
        ),
    )
    if (slotUnlocked.firstOrNull() == true) {
        clipPath(leftWallPath) {
            val bounceRadius = (stageH * 0.55f).coerceAtLeast(1f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(palette.sideWallBounce, Color.Transparent),
                    center = Offset(insetX, stageH * 0.42f),
                    radius = bounceRadius,
                ),
                radius = bounceRadius,
                center = Offset(insetX, stageH * 0.42f),
            )
        }
    }

    val rightWallPath = Path().apply {
        moveTo(w - pillarW, 0f)
        lineTo(w - insetX, soffitDepth)
        lineTo(w - insetX, shelfBackY)
        lineTo(w - pillarW, stageH)
        close()
    }
    drawPath(
        path = rightWallPath,
        brush = Brush.verticalGradient(
            colors = listOf(palette.sideWallTop, palette.sideWallBottom),
            startY = 0f,
            endY = stageH,
        ),
    )
    if (slotUnlocked.lastOrNull() == true) {
        clipPath(rightWallPath) {
            val bounceRadius = (stageH * 0.55f).coerceAtLeast(1f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(palette.sideWallBounce, Color.Transparent),
                    center = Offset(w - insetX, stageH * 0.42f),
                    radius = bounceRadius,
                ),
                radius = bounceRadius,
                center = Offset(w - insetX, stageH * 0.42f),
            )
        }
    }

    // Interior architectural corner crease hairlines
    drawLine(
        color = palette.shadowSoft,
        start = Offset(insetX, soffitDepth),
        end = Offset(w - insetX, soffitDepth),
        strokeWidth = 1.dp.toPx(),
    )
    drawLine(
        color = palette.shadowSoft,
        start = Offset(insetX, soffitDepth),
        end = Offset(insetX, shelfBackY),
        strokeWidth = 1.dp.toPx(),
    )
    drawLine(
        color = palette.shadowSoft,
        start = Offset(w - insetX, soffitDepth),
        end = Offset(w - insetX, shelfBackY),
        strokeWidth = 1.dp.toPx(),
    )

    // Side-wall ambient occlusion bleeding softly onto the backboard
    val aoWidth = 18.dp.toPx().coerceAtMost(backWidth * 0.5f)
    drawRect(
        brush = Brush.horizontalGradient(
            colors = listOf(palette.shadowSoft, Color.Transparent),
            startX = insetX,
            endX = insetX + aoWidth,
        ),
        topLeft = Offset(insetX, soffitDepth),
        size = Size(aoWidth, backHeight),
    )
    drawRect(
        brush = Brush.horizontalGradient(
            colors = listOf(Color.Transparent, palette.shadowSoft),
            startX = w - insetX - aoWidth,
            endX = w - insetX,
        ),
        topLeft = Offset(w - insetX - aoWidth, soffitDepth),
        size = Size(aoWidth, backHeight),
    )

    // Ceiling soffit cast shadow falling onto the upper backboard
    val soffitShadowH = 26.dp.toPx().coerceAtMost(backHeight)
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(
                palette.shadowDeep.copy(alpha = palette.shadowDeep.alpha * 0.88f),
                palette.shadowSoft.copy(alpha = palette.shadowSoft.alpha * 0.35f),
                Color.Transparent,
            ),
            startY = soffitDepth,
            endY = soffitDepth + soffitShadowH,
        ),
        topLeft = Offset(insetX, soffitDepth),
        size = Size(backWidth, soffitShadowH),
    )

    // 4. Per-slot volumetric gallery light washes, rim halos & back-wall medallion cast shadows
    clipRect(left = insetX, top = soffitDepth, right = w - insetX, bottom = shelfBackY) {
        for (index in 0 until columns) {
            val unlocked = slotUnlocked.getOrElse(index) { false }
            val hasBadge = slotHasBadge.getOrElse(index) { false }
            val slotLeft = insetX + index * (slotW + spacingPx)
            val cx = slotLeft + slotW * 0.5f
            val medalSize = minOf(slotW - 16.dp.toPx(), CabinetDimensions.MedallionMaxSize.toPx())
                .coerceAtLeast(48.dp.toPx())
            val medalCenterY = stageH - CabinetDimensions.MedallionBottomPadding.toPx() - medalSize * 0.5f

            if (unlocked) {
                // Grazing overhead light cone softly illuminating the fluted backboard
                val topWashW = slotW * 1.18f
                val topWashH = backHeight * 1.05f
                drawOval(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to palette.downlightWallWash,
                            0.42f to palette.downlightWallHalo,
                            1.0f to Color.Transparent,
                        ),
                        center = Offset(cx, soffitDepth + 4.dp.toPx()),
                        radius = (topWashW * 0.54f).coerceAtLeast(1f),
                    ),
                    topLeft = Offset(cx - topWashW * 0.5f, soffitDepth - topWashH * 0.25f),
                    size = Size(topWashW, topWashH),
                )

                // Soft ambient backlight aura framing the earned medallion
                val auraR = (medalSize * 0.68f).coerceAtLeast(1f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(palette.medalRimHalo, Color.Transparent),
                        center = Offset(cx, medalCenterY - 4.dp.toPx()),
                        radius = auraR,
                    ),
                    radius = auraR,
                    center = Offset(cx, medalCenterY - 4.dp.toPx()),
                )

                // Grounded back-wall shadow cast slightly downward behind the standing medallion
                val shadowCenterY = medalCenterY + 8.dp.toPx()
                val shadowR = (medalSize * 0.50f).coerceAtLeast(1f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to palette.shadowDeep.copy(alpha = palette.shadowDeep.alpha * 0.72f),
                            0.68f to palette.shadowSoft.copy(alpha = palette.shadowSoft.alpha * 0.44f),
                            1.0f to Color.Transparent,
                        ),
                        center = Offset(cx, shadowCenterY),
                        radius = shadowR,
                    ),
                    radius = shadowR,
                    center = Offset(cx, shadowCenterY),
                )
            } else if (hasBadge) {
                // Heirloom engraved circular niche recess behind locked medallion
                val outerR = (medalSize * 0.49f).coerceAtLeast(1f)
                val innerR = (medalSize * 0.43f).coerceAtLeast(1f)
                drawCircle(
                    color = palette.lockedSlotHalo,
                    radius = outerR,
                    center = Offset(cx, medalCenterY),
                    style = Stroke(width = 1.dp.toPx()),
                )
                drawCircle(
                    color = palette.lockedSlotInnerHalo,
                    radius = innerR,
                    center = Offset(cx, medalCenterY),
                    style = Stroke(width = 0.8.dp.toPx()),
                )
                // Four crisp cardinal alignment ticks at 12, 3, 6, 9 o'clock
                val tickLen = 4.dp.toPx()
                drawLine(
                    color = palette.lockedSlotHalo,
                    start = Offset(cx, medalCenterY - outerR - tickLen),
                    end = Offset(cx, medalCenterY - outerR),
                    strokeWidth = 1.dp.toPx(),
                )
                drawLine(
                    color = palette.lockedSlotHalo,
                    start = Offset(cx, medalCenterY + outerR),
                    end = Offset(cx, medalCenterY + outerR + tickLen),
                    strokeWidth = 1.dp.toPx(),
                )
                drawLine(
                    color = palette.lockedSlotHalo,
                    start = Offset(cx - outerR - tickLen, medalCenterY),
                    end = Offset(cx - outerR, medalCenterY),
                    strokeWidth = 1.dp.toPx(),
                )
                drawLine(
                    color = palette.lockedSlotHalo,
                    start = Offset(cx + outerR, medalCenterY),
                    end = Offset(cx + outerR + tickLen, medalCenterY),
                    strokeWidth = 1.dp.toPx(),
                )
            }
        }

        // Ultra-subtle diagonal vitrine glass glint across the recessed interior
        val glintPath = Path().apply {
            moveTo(insetX + backWidth * 0.08f, soffitDepth)
            lineTo(insetX + backWidth * 0.24f, soffitDepth)
            lineTo(insetX + backWidth * 0.06f, shelfBackY)
            lineTo(insetX, shelfBackY)
            close()
        }
        drawPath(
            path = glintPath,
            brush = Brush.verticalGradient(
                colors = listOf(palette.glassGlint, Color.Transparent),
                startY = soffitDepth,
                endY = shelfBackY,
            ),
        )
    }

    // Physical recessed LED ceiling puck fixtures mounted flush inside the perspective ceiling soffit
    clipPath(ceilingSoffitPath) {
        for (index in 0 until columns) {
            val unlocked = slotUnlocked.getOrElse(index) { false }
            val slotLeft = insetX + index * (slotW + spacingPx)
            val cx = slotLeft + slotW * 0.5f
            val puckCenterY = soffitDepth * 0.52f

            if (unlocked) {
                // Soft LED lens bloom spreading gently onto the ceiling soffit around the lit lamp
                val bloomR = 26.dp.toPx()
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(palette.downlightCeilingBloom, Color.Transparent),
                        center = Offset(cx, puckCenterY),
                        radius = bloomR,
                    ),
                    radius = bloomR,
                    center = Offset(cx, puckCenterY),
                )
            }

            val puckW = 26.dp.toPx()
            val puckH = 5.4.dp.toPx()
            val puckTop = puckCenterY - puckH * 0.5f
            // Outer recessed metallic housing bezel
            drawOval(
                color = palette.downlightBezelOuter,
                topLeft = Offset(cx - puckW * 0.5f, puckTop),
                size = Size(puckW, puckH),
            )
            // Subtle bottom bezel specular ring
            drawOval(
                color = palette.downlightBezelHighlight,
                topLeft = Offset(cx - puckW * 0.46f, puckTop + 0.5.dp.toPx()),
                size = Size(puckW * 0.92f, puckH * 0.84f),
                style = Stroke(width = 0.7.dp.toPx()),
            )
            // Inner diffuser lens
            val coreW = 15.dp.toPx()
            val coreH = 3.dp.toPx()
            drawOval(
                color = if (unlocked) palette.downlightCoreLit else palette.downlightCoreOff,
                topLeft = Offset(cx - coreW * 0.5f, puckCenterY - coreH * 0.5f),
                size = Size(coreW, coreH),
            )
        }
    }

    // 5. 3D perspective trapezoid shelf top deck
    val shelfDeckPath = Path().apply {
        moveTo(insetX, shelfBackY)
        lineTo(w - insetX, shelfBackY)
        lineTo(w - pillarW, stageH)
        lineTo(pillarW, stageH)
        close()
    }
    drawPath(
        path = shelfDeckPath,
        brush = Brush.verticalGradient(
            colors = listOf(palette.shelfTopBack, palette.shelfTopFront),
            startY = shelfBackY,
            endY = stageH,
        ),
    )

    // Back-wall contact crease along rear edge of shelf deck
    drawLine(
        color = palette.shadowDeep,
        start = Offset(insetX, shelfBackY),
        end = Offset(w - insetX, shelfBackY),
        strokeWidth = 1.5.dp.toPx(),
    )

    // Surface grain, shelf light pools, reflections, cast shadows & 3D pedestal bases
    clipPath(shelfDeckPath) {
        val grainRows = 5
        for (row in 1..grainRows) {
            val gy = shelfBackY + shelfDeckDepth * (row.toFloat() / (grainRows + 1))
            drawLine(
                color = if (row % 2 == 0) palette.grainLight else palette.grainDark,
                start = Offset(pillarW, gy),
                end = Offset(w - pillarW, gy),
                strokeWidth = 0.8.dp.toPx(),
            )
        }

        // Subtle recessed divider groove extending forward along the perspective shelf deck
        if (columns > 1) {
            val deckCenterX = w * 0.5f
            for (dividerIndex in 0 until columns - 1) {
                val backDivX = insetX + (dividerIndex + 1) * slotW + dividerIndex * spacingPx + spacingPx * 0.5f
                val frontScale = (w - pillarW * 2f) / backWidth.coerceAtLeast(1f)
                val frontDivX = deckCenterX + (backDivX - deckCenterX) * frontScale
                drawLine(
                    color = palette.alcoveDividerLine,
                    start = Offset(backDivX, shelfBackY),
                    end = Offset(frontDivX, stageH),
                    strokeWidth = 0.9.dp.toPx(),
                )
            }
        }

        val standCenterY = stageH - 14.dp.toPx()
        for (index in 0 until columns) {
            val unlocked = slotUnlocked.getOrElse(index) { false }
            val hasBadge = slotHasBadge.getOrElse(index) { false }
            if (!hasBadge) continue

            val slotLeft = insetX + index * (slotW + spacingPx)
            val cx = slotLeft + slotW * 0.5f
            val medalSize = minOf(slotW - 16.dp.toPx(), CabinetDimensions.MedallionMaxSize.toPx())
                .coerceAtLeast(48.dp.toPx())

            if (unlocked) {
                // Overhead gallery light pool illuminating the shelf deck around the stand
                val poolW = slotW * 0.94f
                val poolH = 28.dp.toPx()
                drawOval(
                    brush = Brush.radialGradient(
                        colors = listOf(palette.downlightShelfPool, Color.Transparent),
                        center = Offset(cx, standCenterY),
                        radius = (poolW * 0.5f).coerceAtLeast(1f),
                    ),
                    topLeft = Offset(cx - poolW * 0.5f, standCenterY - poolH * 0.5f),
                    size = Size(poolW, poolH),
                )

                // Soft mirrored satin sheen reflection cast forward on the shelf surface
                val sheenW = medalSize * 0.62f
                val sheenH = 10.dp.toPx()
                val sheenY = standCenterY + 8.dp.toPx()
                drawOval(
                    brush = Brush.radialGradient(
                        colors = listOf(palette.downlightShelfSpecular, Color.Transparent),
                        center = Offset(cx, sheenY),
                        radius = (sheenW * 0.5f).coerceAtLeast(1f),
                    ),
                    topLeft = Offset(cx - sheenW * 0.5f, sheenY - sheenH * 0.5f),
                    size = Size(sheenW, sheenH),
                )
            }

            // Diffused ambient shadow sprawling beneath the pedestal on the horizontal shelf plane
            val ambientShadowW = medalSize * (if (unlocked) 0.78f else 0.58f)
            val ambientShadowH = 13.dp.toPx()
            drawOval(
                brush = Brush.radialGradient(
                    colors = listOf(
                        if (unlocked) palette.shadowDeep else palette.shadowSoft,
                        Color.Transparent,
                    ),
                    center = Offset(cx, standCenterY + 3.dp.toPx()),
                    radius = (ambientShadowW * 0.5f).coerceAtLeast(1f),
                ),
                topLeft = Offset(cx - ambientShadowW * 0.5f, standCenterY + 3.dp.toPx() - ambientShadowH * 0.5f),
                size = Size(ambientShadowW, ambientShadowH),
            )

            // Razor-tight contact occlusion shadow right under the pedestal skirt
            val contactW = medalSize * 0.52f
            val contactH = 5.5.dp.toPx()
            drawOval(
                color = palette.shadowDeep.copy(alpha = if (unlocked) palette.shadowDeep.alpha else palette.shadowSoft.alpha),
                topLeft = Offset(cx - contactW * 0.5f, standCenterY + 2.2.dp.toPx()),
                size = Size(contactW, contactH),
            )

            // Two-tier physical elliptical display pedestal (3D vertical skirt + beveled upper deck)
            val standW = medalSize * 0.48f
            val standDeckH = 6.5.dp.toPx()
            val standSkirtH = 3.2.dp.toPx()
            val standTop = standCenterY - standDeckH * 0.5f

            // Lower cylindrical plinth skirt for real 3D thickness
            drawOval(
                color = if (unlocked) palette.standShadow else palette.standLockedFill,
                topLeft = Offset(cx - standW * 0.5f, standTop + standSkirtH),
                size = Size(standW, standDeckH),
            )
            drawRect(
                color = if (unlocked) palette.standSkirt else palette.standLockedFill,
                topLeft = Offset(cx - standW * 0.5f, standTop + standDeckH * 0.5f),
                size = Size(standW, standSkirtH),
            )

            // Upper beveled pedestal deck face
            if (unlocked) {
                drawOval(
                    brush = Brush.verticalGradient(
                        colors = listOf(palette.standHighlight.copy(alpha = 0.72f), palette.standMid, palette.standShadow),
                        startY = standTop,
                        endY = standTop + standDeckH,
                    ),
                    topLeft = Offset(cx - standW * 0.5f, standTop),
                    size = Size(standW, standDeckH),
                )
                drawOval(
                    color = palette.standHighlight.copy(alpha = if (palette.isDark) 0.42f else 0.85f),
                    topLeft = Offset(cx - standW * 0.46f, standTop + 0.6.dp.toPx()),
                    size = Size(standW * 0.92f, standDeckH * 0.64f),
                    style = Stroke(width = 0.9.dp.toPx()),
                )
            } else {
                drawOval(
                    color = palette.standLockedFill,
                    topLeft = Offset(cx - standW * 0.5f, standTop),
                    size = Size(standW, standDeckH),
                )
                drawOval(
                    color = palette.outerBorder.copy(alpha = 0.28f),
                    topLeft = Offset(cx - standW * 0.46f, standTop + 0.6.dp.toPx()),
                    size = Size(standW * 0.92f, standDeckH * 0.62f),
                    style = Stroke(width = 0.8.dp.toPx()),
                )
            }
        }
    }

    // Subtle twin rear easel support arms rising from each pedestal behind the lower medallion rim
    val standCenterY = stageH - 14.dp.toPx()
    for (index in 0 until columns) {
        val hasBadge = slotHasBadge.getOrElse(index) { false }
        if (!hasBadge) continue
        val unlocked = slotUnlocked.getOrElse(index) { false }
        val slotLeft = insetX + index * (slotW + spacingPx)
        val cx = slotLeft + slotW * 0.5f
        val medalSize = minOf(slotW - 16.dp.toPx(), CabinetDimensions.MedallionMaxSize.toPx())
            .coerceAtLeast(48.dp.toPx())
        val armOffset = medalSize * 0.21f
        val armTopY = standCenterY - 11.dp.toPx()
        val armColor = if (unlocked) palette.standMid else palette.standLockedFill
        val strokeW = 2.2.dp.toPx()
        drawLine(
            color = armColor,
            start = Offset(cx - armOffset, standCenterY),
            end = Offset(cx - armOffset * 0.86f, armTopY),
            strokeWidth = strokeW,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = armColor,
            start = Offset(cx + armOffset, standCenterY),
            end = Offset(cx + armOffset * 0.86f, armTopY),
            strokeWidth = strokeW,
            cap = StrokeCap.Round,
        )
    }

    // 6. Solid architectural front shelf edge (slim physical plank profile)
    val beamH = (h - stageH).coerceAtLeast(0f)
    if (beamH > 0f) {
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(palette.shelfFrontTop, palette.shelfFrontBottom),
                startY = stageH,
                endY = h,
            ),
            topLeft = Offset(pillarW, stageH),
            size = Size((w - pillarW * 2f).coerceAtLeast(0f), beamH),
        )

        // Subtle horizontal brushed/wood grain across the front shelf edge
        val beamGrainSteps = 3
        for (i in 1..beamGrainSteps) {
            val gy = stageH + beamH * (i.toFloat() / (beamGrainSteps + 1))
            drawLine(
                color = if (i % 2 == 0) palette.grainLight else palette.grainDark,
                start = Offset(pillarW, gy),
                end = Offset(w - pillarW, gy),
                strokeWidth = 0.8.dp.toPx(),
            )
        }

        // Base front chamfer catch-light along the full shelf lip
        val lipY = stageH + 0.85.dp.toPx()
        drawLine(
            color = palette.shelfEdgeCatchLight,
            start = Offset(pillarW, lipY),
            end = Offset(w - pillarW, lipY),
            strokeWidth = 1.6.dp.toPx(),
        )

        // Brighter specular lip catch-light directly underneath each LIT overhead gallery lamp
        for (index in 0 until columns) {
            if (!slotUnlocked.getOrElse(index) { false }) continue
            val slotLeft = insetX + index * (slotW + spacingPx)
            val cx = slotLeft + slotW * 0.5f
            val hotspotHalfW = slotW * 0.44f
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        Color.Transparent,
                        palette.shelfEdgeLitHotspot,
                        Color.Transparent,
                    ),
                    startX = cx - hotspotHalfW,
                    endX = cx + hotspotHalfW,
                ),
                start = Offset((cx - hotspotHalfW).coerceAtLeast(pillarW), lipY),
                end = Offset((cx + hotspotHalfW).coerceAtMost(w - pillarW), lipY),
                strokeWidth = 1.8.dp.toPx(),
            )
        }

        // Bottom edge underside shadow lip
        drawLine(
            color = palette.shadowDeep,
            start = Offset(pillarW, h - 0.8.dp.toPx()),
            end = Offset(w - pillarW, h - 0.8.dp.toPx()),
            strokeWidth = 1.6.dp.toPx(),
        )
    }

    // 7. Continuous left & right architectural cabinet pillars (stiles)
    drawRect(
        brush = Brush.horizontalGradient(
            colorStops = arrayOf(
                0.0f to palette.pillarOuter,
                0.45f to palette.pillarMid,
                1.0f to palette.pillarInner,
            ),
            startX = 0f,
            endX = pillarW,
        ),
        topLeft = Offset.Zero,
        size = Size(pillarW, h),
    )
    drawRect(
        brush = Brush.horizontalGradient(
            colorStops = arrayOf(
                0.0f to palette.pillarInner,
                0.55f to palette.pillarMid,
                1.0f to palette.pillarOuter,
            ),
            startX = w - pillarW,
            endX = w,
        ),
        topLeft = Offset(w - pillarW, 0f),
        size = Size(pillarW, h),
    )

    // Subtle vertical chamfer highlight along outer cabinet stile edges
    drawLine(
        color = palette.crownHighlight.copy(alpha = palette.crownHighlight.alpha * 0.70f),
        start = Offset(1.dp.toPx(), 0f),
        end = Offset(1.dp.toPx(), h),
        strokeWidth = 0.8.dp.toPx(),
    )
    drawLine(
        color = palette.crownHighlight.copy(alpha = palette.crownHighlight.alpha * 0.55f),
        start = Offset(w - 1.dp.toPx(), 0f),
        end = Offset(w - 1.dp.toPx(), h),
        strokeWidth = 0.8.dp.toPx(),
    )

    // Crisp mortise joint shadow & highlight lines where shelf meets pillars
    drawLine(
        color = palette.shadowSoft,
        start = Offset(pillarW + 0.5.dp.toPx(), stageH),
        end = Offset(pillarW + 0.5.dp.toPx(), h),
        strokeWidth = 1.dp.toPx(),
    )
    drawLine(
        color = palette.shadowSoft,
        start = Offset(w - pillarW - 0.5.dp.toPx(), stageH),
        end = Offset(w - pillarW - 0.5.dp.toPx(), h),
        strokeWidth = 1.dp.toPx(),
    )
    drawLine(
        color = palette.crownHighlight.copy(alpha = palette.crownHighlight.alpha * 0.75f),
        start = Offset(pillarW - 0.5.dp.toPx(), 0f),
        end = Offset(pillarW - 0.5.dp.toPx(), h),
        strokeWidth = 0.8.dp.toPx(),
    )
    drawLine(
        color = palette.crownHighlight.copy(alpha = palette.crownHighlight.alpha * 0.75f),
        start = Offset(w - pillarW + 0.5.dp.toPx(), 0f),
        end = Offset(w - pillarW + 0.5.dp.toPx(), h),
        strokeWidth = 0.8.dp.toPx(),
    )
}

/**
 * Sculpted crescent front retaining saddle drawn over the bottom rim of the medallion
 * so each coin physically nests inside its shelf stand without obscuring the tier numeral.
 */
@Composable
internal fun MedallionFrontCradleLip(
    unlocked: Boolean,
    palette: CabinetPalette,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        val cx = w * 0.5f
        val halfSpan = w * 0.25f
        val leftX = cx - halfSpan
        val rightX = cx + halfSpan
        val tipY = h * 0.26f
        val centerTopY = h * 0.56f
        val centerBottomY = h * 0.94f
        val edgeBottomY = h * 0.70f

        val saddlePath = Path().apply {
            moveTo(leftX, tipY)
            quadraticTo(cx, centerTopY + 1.5.dp.toPx(), rightX, tipY)
            lineTo(rightX - 1.dp.toPx(), edgeBottomY)
            quadraticTo(cx, centerBottomY + 1.dp.toPx(), leftX + 1.dp.toPx(), edgeBottomY)
            close()
        }

        // Tiny underside cast shadow grounding the front lip onto the pedestal deck
        drawLine(
            color = palette.shadowDeep.copy(alpha = palette.shadowDeep.alpha * 0.70f),
            start = Offset(leftX + 3.dp.toPx(), centerBottomY),
            end = Offset(rightX - 3.dp.toPx(), centerBottomY),
            strokeWidth = 1.6.dp.toPx(),
            cap = StrokeCap.Round,
        )

        drawPath(
            path = saddlePath,
            brush = Brush.verticalGradient(
                colors = if (unlocked) {
                    listOf(palette.standHighlight, palette.standMid, palette.standShadow)
                } else {
                    listOf(palette.standLockedFill, palette.standShadow)
                },
                startY = tipY,
                endY = centerBottomY,
            ),
        )

        if (unlocked) {
            // Crisp specular catch-light tracing the upper curve of the crescent cradle
            val rimCurve = Path().apply {
                moveTo(leftX + 1.5.dp.toPx(), tipY + 0.6.dp.toPx())
                quadraticTo(cx, centerTopY + 1.8.dp.toPx(), rightX - 1.5.dp.toPx(), tipY + 0.6.dp.toPx())
            }
            drawPath(
                path = rimCurve,
                color = palette.standHighlight.copy(alpha = if (palette.isDark) 0.62f else 0.92f),
                style = Stroke(
                    width = 1.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
        }
    }
}

private fun blendColor(start: Color, end: Color, amount: Float): Color = Color(
    ColorUtils.blendARGB(
        start.toArgb(),
        end.toArgb(),
        amount.coerceIn(0f, 1f),
    ),
)

package io.stamethyst.ui.badge

import android.app.Activity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import io.stamethyst.R
import io.stamethyst.ui.Icons
import io.stamethyst.ui.icon.ArrowBack

internal data class StagePalette(
    val topGlow: Color,
    val centerGlow: Color,
    val midDark: Color,
    val deepEdge: Color,
    val coneTop: Color,
    val accent: Color,
    val accentSoft: Color,
)

internal fun stagePaletteFor(theme: BadgeRingTheme): StagePalette = when (theme) {
    BadgeRingTheme.AMETHYST -> StagePalette(
        topGlow = Color(0x6B7E5EEE),
        centerGlow = Color(0xFF1A123A),
        midDark = Color(0xFF09071C),
        deepEdge = Color(0xFF05040E),
        coneTop = Color(0x36CCB8FF),
        accent = Color(0xFF8356FF),
        accentSoft = Color(0xFFD2C0FF),
    )

    BadgeRingTheme.SAPPHIRE -> StagePalette(
        topGlow = Color(0x703880F5),
        centerGlow = Color(0xFF0B224B),
        midDark = Color(0xFF051129),
        deepEdge = Color(0xFF030916),
        coneTop = Color(0x3696C8FF),
        accent = Color(0xFF3A82F6),
        accentSoft = Color(0xFFA8D0FF),
    )

    BadgeRingTheme.CRIMSON -> StagePalette(
        topGlow = Color(0x66D4485C),
        centerGlow = Color(0xFF2B101B),
        midDark = Color(0xFF14070D),
        deepEdge = Color(0xFF090407),
        coneTop = Color(0x36FFAEB8),
        accent = Color(0xFFD9465F),
        accentSoft = Color(0xFFFFB5C0),
    )

    BadgeRingTheme.EMERALD -> StagePalette(
        topGlow = Color(0x6B1ED98A),
        centerGlow = Color(0xFF0A2B20),
        midDark = Color(0xFF051510),
        deepEdge = Color(0xFF030B08),
        coneTop = Color(0x3696FFD0),
        accent = Color(0xFF1CC87E),
        accentSoft = Color(0xFFA2F5CE),
    )

    BadgeRingTheme.AMBER -> StagePalette(
        topGlow = Color(0x70F5A623),
        centerGlow = Color(0xFF2B1C08),
        midDark = Color(0xFF140D04),
        deepEdge = Color(0xFF0A0602),
        coneTop = Color(0x38FFE09E),
        accent = Color(0xFFE8A230),
        accentSoft = Color(0xFFFFDF9B),
    )
}

@Composable
internal fun BadgeShowcaseScreen(
    badgeId: String,
    onBack: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current

    // Keep system bar icons crisp white over the dark museum spotlight stage, then restore on exit.
    DisposableEffect(view) {
        val window = (context as? Activity)?.window
        val insetsController = window?.let { WindowCompat.getInsetsController(it, view) }
        val previousLightStatus = insetsController?.isAppearanceLightStatusBars
        val previousLightNav = insetsController?.isAppearanceLightNavigationBars
        insetsController?.isAppearanceLightStatusBars = false
        insetsController?.isAppearanceLightNavigationBars = false
        onDispose {
            if (previousLightStatus != null) {
                insetsController.isAppearanceLightStatusBars = previousLightStatus
            }
            if (previousLightNav != null) {
                insetsController.isAppearanceLightNavigationBars = previousLightNav
            }
        }
    }

    val userState = badgeUserState()
    val badge = BadgeCatalog.findById(badgeId)
    val count = userState.count(badge)
    val tier = userState.tier(badge)
    val tierOverride = userState.activeTierOverride(badge)
    val acquiredDate = if (tier != null) userState.date(badge) else ""
    val palette = stagePaletteFor(badge.ringTheme)
    val isMultiTier = badge.milestones.size > 1
    val progressFraction = if (tierOverride != null) {
        if (tier == null) 0f else (tier.index + 1f) / badge.milestones.size.toFloat()
    } else {
        badge.segmentedProgress(count)
    }

    val controller = rememberBadgeMedallionController(
        initialTier = tier,
        initialAlloy = badge.alloy,
        initialRingTheme = badge.ringTheme,
    )

    var lastObservedTier by remember(badge.id) { mutableStateOf(tier) }
    var lastObservedOverride by remember(badge.id) { mutableStateOf(tierOverride) }
    LaunchedEffect(badge.id, tier, tierOverride) {
        val changed = tier != lastObservedTier || tierOverride != lastObservedOverride
        if (changed && tier != null) {
            controller.playShowcaseSpin()
        }
        lastObservedTier = tier
        lastObservedOverride = tierOverride
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(palette.deepEdge),
    ) {
        // Museum radial atmosphere + overhead spotlight cone + subtle pedestal halo
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.0f to palette.centerGlow,
                        0.55f to palette.midDark,
                        1.0f to palette.deepEdge,
                    ),
                    center = Offset(size.width * 0.5f, size.height * 0.36f),
                    radius = size.maxDimension * 0.78f,
                ),
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(palette.topGlow, Color.Transparent),
                    center = Offset(size.width * 0.5f, 0f),
                    radius = size.width * 0.85f,
                ),
            )
            val coneTopHalf = size.width * 0.16f
            val coneBottomHalf = size.width * 0.46f
            val coneHeight = size.height * 0.48f
            val conePath = Path().apply {
                moveTo(size.width * 0.5f - coneTopHalf, 0f)
                lineTo(size.width * 0.5f + coneTopHalf, 0f)
                lineTo(size.width * 0.5f + coneBottomHalf, coneHeight)
                lineTo(size.width * 0.5f - coneBottomHalf, coneHeight)
                close()
            }
            drawPath(
                path = conePath,
                brush = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to palette.coneTop,
                        0.58f to palette.coneTop.copy(alpha = 0.06f),
                        1.0f to Color.Transparent,
                    ),
                    startY = 0f,
                    endY = coneHeight,
                ),
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(palette.accent.copy(alpha = 0.14f), Color.Transparent),
                    center = Offset(size.width * 0.5f, size.height * 0.50f),
                    radius = size.width * 0.58f,
                ),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(24.dp))

            // Live 3D OpenGL ES 2.0 Medallion Hero Stage
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(344.dp),
                contentAlignment = Alignment.Center,
            ) {
                key(badge.id, tier, acquiredDate) {
                    BadgeMedallionGlView(
                        badge = badge,
                        acquiredDate = acquiredDate,
                        controller = controller,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // Medallion title
            Text(
                text = stringResource(badge.nameResId),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = Color(0xFFF8F6FF),
                textAlign = TextAlign.Center,
                letterSpacing = 0.8.sp,
            )

            // Tier / lock status pill & acquired date
            val showTierPill = tier != null && isMultiTier
            val showLockedPill = tier == null
            if (showTierPill || showLockedPill || acquiredDate.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (showTierPill) {
                        StatusPill(
                            label = stringResource(R.string.badge_tier_label, tier.romanNumeral),
                            containerColor = palette.accent.copy(alpha = 0.22f),
                            borderColor = palette.accentSoft.copy(alpha = 0.45f),
                            contentColor = palette.accentSoft,
                        )
                    } else if (showLockedPill) {
                        StatusPill(
                            label = stringResource(R.string.badge_level_locked),
                            containerColor = Color.White.copy(alpha = 0.06f),
                            borderColor = Color.White.copy(alpha = 0.14f),
                            contentColor = Color(0xFFC8C4DA).copy(alpha = 0.72f),
                        )
                    }
                    if (acquiredDate.isNotBlank()) {
                        Text(
                            text = stringResource(R.string.badge_detail_acquired_on, acquiredDate),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFD6D3E8).copy(alpha = 0.62f),
                            letterSpacing = 0.3.sp,
                        )
                    }
                }
            }

            Spacer(Modifier.height(24.dp))

            // Softly fading hairline separating the hero medallion from open exhibition notes
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 360.dp)
                    .height(1.dp)
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.White.copy(alpha = 0.16f),
                                Color.Transparent,
                            ),
                        ),
                    ),
            )

            Spacer(Modifier.height(20.dp))

            // Open, card-free acquisition method & tier progression directly over the dark stage
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 380.dp)
                    .padding(horizontal = 4.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.badge_how_to_earn),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = palette.accentSoft.copy(alpha = 0.86f),
                            letterSpacing = 0.6.sp,
                        )
                        if (isMultiTier) {
                            Text(
                                text = badge.compactProgressLabel(count),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFeatureSettings = "tnum",
                                ),
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFFF3F0FC),
                            )
                        }
                    }
                    Text(
                        text = stringResource(badge.methodResId),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFEAE6F6).copy(alpha = 0.90f),
                        lineHeight = 20.sp,
                    )
                }

                if (isMultiTier) {
                    // Open hairline progression track
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.5.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.White.copy(alpha = 0.10f)),
                    ) {
                        if (progressFraction > 0f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(progressFraction)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(
                                        Brush.horizontalGradient(
                                            colors = listOf(palette.accent, palette.accentSoft),
                                        ),
                                    ),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        badge.milestones.forEachIndexed { index, goal ->
                            val stepTier = BadgeTier.fromIndex(index)
                            val reached = tier != null && index <= tier.index
                            val current = tier != null && index == tier.index
                            TierMilestoneStep(
                                roman = stepTier.romanNumeral,
                                threshold = badge.milestoneLabel(goal),
                                reached = reached,
                                current = current,
                                accent = palette.accent,
                                accentSoft = palette.accentSoft,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(32.dp))
        }

        // Top-left floating back button
        Surface(
            onClick = onBack,
            shape = CircleShape,
            color = Color(0xFF141122).copy(alpha = 0.56f),
            contentColor = Color(0xFFF6F4FC),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
            shadowElevation = 6.dp,
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(start = 16.dp, top = 12.dp)
                .size(44.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.ArrowBack,
                    contentDescription = stringResource(R.string.common_content_desc_back),
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        // Top-right developer tier override control (only when enabled in developer settings)
        if (userState.tierEditingEnabled) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(end = 16.dp, top = 12.dp),
            ) {
                BadgeTierPicker(badge, tierOverride) { level ->
                    BadgeStateStore.setTierOverride(context, badge, level)
                }
            }
        }
    }
}

@Composable
private fun StatusPill(
    label: String,
    containerColor: Color,
    borderColor: Color,
    contentColor: Color,
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
            letterSpacing = 0.4.sp,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun TierMilestoneStep(
    roman: String,
    threshold: String,
    reached: Boolean,
    current: Boolean,
    accent: Color,
    accentSoft: Color,
    modifier: Modifier = Modifier,
) {
    val pipColor = when {
        current -> accentSoft
        reached -> accent
        else -> Color.White.copy(alpha = 0.22f)
    }
    val romanColor = when {
        current -> Color.White
        reached -> accentSoft
        else -> Color.White.copy(alpha = 0.36f)
    }
    val thresholdColor = when {
        current -> Color(0xFFF4F1FF)
        reached -> Color(0xFFDAD5EC).copy(alpha = 0.82f)
        else -> Color.White.copy(alpha = 0.32f)
    }

    Column(
        modifier = modifier.padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Canvas(modifier = Modifier.size(6.dp)) {
            val cx = size.width * 0.5f
            val cy = size.height * 0.5f
            val r = size.minDimension * 0.5f
            val diamond = Path().apply {
                moveTo(cx, cy - r)
                lineTo(cx + r, cy)
                lineTo(cx, cy + r)
                lineTo(cx - r, cy)
                close()
            }
            drawPath(path = diamond, color = pipColor)
        }
        Text(
            text = roman,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = if (current) FontWeight.Bold else if (reached) FontWeight.SemiBold else FontWeight.Medium,
            color = romanColor,
            maxLines = 1,
        )
        Text(
            text = threshold,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFeatureSettings = "tnum",
            ),
            color = thresholdColor,
            maxLines = 1,
        )
        Box(
            modifier = Modifier
                .width(16.dp)
                .height(2.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(if (current) accentSoft else Color.Transparent),
        )
    }
}

@Composable
private fun BadgeTierPicker(
    badge: BadgeDefinition,
    selectedLevel: Int?,
    onSelectLevel: (Int?) -> Unit,
) {
    var expanded by remember(badge.id) { mutableStateOf(false) }
    Box {
        Surface(
            onClick = { expanded = true },
            shape = RoundedCornerShape(999.dp),
            color = Color(0xFF141122).copy(alpha = 0.56f),
            contentColor = Color(0xFFEAE3FF),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
            shadowElevation = 6.dp,
            modifier = Modifier.height(44.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.padding(horizontal = 14.dp),
            ) {
                Text(
                    text = stringResource(R.string.badge_edit_tier),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            for (level in listOf<Int?>(null) + (0..badge.milestones.size)) {
                DropdownMenuItem(
                    text = {
                        Text(
                            if (level == null) {
                                stringResource(R.string.badge_level_automatic)
                            } else {
                                badgeLevelLabel(level)
                            },
                        )
                    },
                    leadingIcon = { RadioButton(selected = selectedLevel == level, onClick = null) },
                    onClick = {
                        expanded = false
                        onSelectLevel(level)
                    },
                )
            }
        }
    }
}

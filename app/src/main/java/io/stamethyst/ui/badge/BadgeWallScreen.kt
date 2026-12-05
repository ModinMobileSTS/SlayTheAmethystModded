package io.stamethyst.ui.badge

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.stamethyst.R
import io.stamethyst.config.LauncherThemeColor
import io.stamethyst.config.LauncherThemeMode
import io.stamethyst.ui.Icons
import io.stamethyst.ui.LauncherTopAppBar
import io.stamethyst.ui.haptics.LauncherHaptics
import io.stamethyst.ui.icon.ArrowBack
import io.stamethyst.ui.main.RendererIcons
import io.stamethyst.ui.theme.LauncherTheme

/** Desaturates locked previews so earned medallions read as the lit ones on the display shelf. */
private val LockedPreviewFilter = ColorFilter.colorMatrix(
    ColorMatrix().apply { setToSaturation(0.06f) },
)

@Composable
internal fun BadgeWallScreen(
    onBack: () -> Unit,
    onOpenBadge: (BadgeDefinition) -> Unit,
    modifier: Modifier = Modifier,
) {
    val userState = badgeUserState()
    BadgeWallContent(
        userState = userState,
        onBack = onBack,
        onOpenBadge = onOpenBadge,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BadgeWallContent(
    userState: BadgeUserState,
    onBack: () -> Unit,
    onOpenBadge: (BadgeDefinition) -> Unit,
    modifier: Modifier = Modifier,
) {
    val badges = userState.visibleBadges
    val cabinetPalette = rememberCabinetPalette()

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            LauncherTopAppBar(
                title = { Text(stringResource(R.string.badge_wall_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.ArrowBack,
                            contentDescription = stringResource(R.string.common_content_desc_back),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val horizontalInset = 16.dp
            val cabinetInnerWidth = (maxWidth - horizontalInset * 2 - CabinetDimensions.SlotHorizontalInset * 2)
                .coerceAtLeast(1.dp)
            val columns = (cabinetInnerWidth / 156.dp).toInt().coerceIn(2, 4)
            val shelfRows = remember(badges, columns) { badges.chunked(columns) }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = horizontalInset,
                    top = innerPadding.calculateTopPadding() + 8.dp,
                    end = horizontalInset,
                    bottom = innerPadding.calculateBottomPadding() + 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item(key = "badge_wall_summary") {
                    BadgeWallSummaryCard(
                        badges = badges,
                        userState = userState,
                    )
                }

                if (shelfRows.isNotEmpty()) {
                    item(key = "badge_display_cabinet") {
                        BadgeDisplayCabinet(
                            shelfRows = shelfRows,
                            columns = columns,
                            userState = userState,
                            palette = cabinetPalette,
                            onOpenBadge = onOpenBadge,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BadgeWallSummaryCard(
    badges: List<BadgeDefinition>,
    userState: BadgeUserState,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.background.luminance() < 0.5f
    val total = badges.size
    val collected = badges.count { userState.tier(it) != null }

    val cardContainer = if (isDark) {
        colorScheme.surfaceContainerLow
    } else {
        colorScheme.surfaceContainerLowest
    }
    val cardBorder = colorScheme.outlineVariant.copy(alpha = if (isDark) 0.42f else 0.48f)
    val accentWash = colorScheme.primaryContainer.copy(alpha = if (isDark) 0.22f else 0.40f)
    val topSheen = Color.White.copy(alpha = if (isDark) 0.08f else 0.85f)

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(CabinetDimensions.OuterCornerRadius),
        color = cardContainer,
        border = BorderStroke(1.dp, cardBorder),
        shadowElevation = if (isDark) 0.dp else 1.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(accentWash, Color.Transparent),
                            center = Offset(size.width * 0.92f, size.height * 0.12f),
                            radius = size.width * 0.68f,
                        ),
                    )
                    drawLine(
                        color = topSheen,
                        start = Offset(20.dp.toPx(), 1.dp.toPx()),
                        end = Offset(size.width - 20.dp.toPx(), 1.dp.toPx()),
                        strokeWidth = 1.dp.toPx(),
                    )
                }
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = colorScheme.primaryContainer,
                contentColor = colorScheme.onPrimaryContainer,
                modifier = Modifier.size(44.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = RendererIcons.SpireBadge,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = stringResource(R.string.badge_wall_collected_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = colorScheme.onSurfaceVariant,
                )
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = collected.toString(),
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontFeatureSettings = "tnum",
                        ),
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.onSurface,
                        modifier = Modifier.alignByBaseline(),
                    )
                    Text(
                        text = " / $total",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontFeatureSettings = "tnum",
                        ),
                        fontWeight = FontWeight.Medium,
                        color = colorScheme.onSurfaceVariant.copy(alpha = 0.76f),
                        modifier = Modifier.alignByBaseline(),
                    )
                }
            }
        }
    }
}

@Composable
private fun BadgeDisplayCabinet(
    shelfRows: List<List<BadgeDefinition>>,
    columns: Int,
    userState: BadgeUserState,
    palette: CabinetPalette,
    onOpenBadge: (BadgeDefinition) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(CabinetDimensions.OuterCornerRadius),
        color = palette.backWallBottom,
        border = BorderStroke(1.dp, palette.outerBorder),
        shadowElevation = if (palette.isDark) 5.dp else 2.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            CabinetCrown(palette = palette)

            shelfRows.forEach { rowBadges ->
                BadgeShelfRow(
                    rowBadges = rowBadges,
                    columns = columns,
                    userState = userState,
                    palette = palette,
                    onOpenBadge = onOpenBadge,
                )
            }

            CabinetBasePlinth(palette = palette)
        }
    }
}

@Composable
private fun BadgeShelfRow(
    rowBadges: List<BadgeDefinition>,
    columns: Int,
    userState: BadgeUserState,
    palette: CabinetPalette,
    onOpenBadge: (BadgeDefinition) -> Unit,
) {
    val slotUnlocked = remember(rowBadges, userState, columns) {
        List(columns) { index ->
            val badge = rowBadges.getOrNull(index)
            badge != null && userState.tier(badge) != null
        }
    }
    val slotHasBadge = remember(rowBadges, columns) {
        List(columns) { index -> index < rowBadges.size }
    }

    Box(modifier = Modifier.fillMaxWidth()) {
        // Continuous architectural shelf bay, lighting, shadows, pedestals & front shelf edge.
        Canvas(modifier = Modifier.matchParentSize()) {
            drawShelfBayBackdrop(
                palette = palette,
                columns = columns,
                slotUnlocked = slotUnlocked,
                slotHasBadge = slotHasBadge,
                stageHeight = CabinetDimensions.StageHeight,
            )
        }

        // Medallions resting in their stands + engraved title directly on the shelf front edge.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CabinetDimensions.SlotHorizontalInset),
            horizontalArrangement = Arrangement.spacedBy(CabinetDimensions.SlotSpacing),
        ) {
            for (slotIndex in 0 until columns) {
                val badge = rowBadges.getOrNull(slotIndex)
                if (badge != null) {
                    BadgeShelfSlot(
                        badge = badge,
                        userState = userState,
                        palette = palette,
                        onClick = { onOpenBadge(badge) },
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun BadgeShelfSlot(
    badge: BadgeDefinition,
    userState: BadgeUserState,
    palette: CabinetPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val colorScheme = MaterialTheme.colorScheme

    val tier = userState.tier(badge)
    val unlocked = tier != null
    val asset = badge.previewAsset(tier)
    val previewBitmap = remember(asset) {
        BadgeAssetBitmapCache.load(context, asset)
    }

    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.965f else 1f,
        animationSpec = spring(
            dampingRatio = 0.72f,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "badge_shelf_press_scale_${badge.id}",
    )
    val pressLiftPx by animateFloatAsState(
        targetValue = if (pressed) with(density) { -3.dp.toPx() } else 0f,
        animationSpec = spring(
            dampingRatio = 0.72f,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "badge_shelf_press_lift_${badge.id}",
    )

    Column(
        modifier = modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            role = Role.Button,
            onClick = {
                LauncherHaptics.perform(view, HapticFeedbackConstants.CONTEXT_CLICK)
                onClick()
            },
        ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Upper bay: 3D medallion physically nestled inside its display cradle on the shelf deck.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(CabinetDimensions.StageHeight),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(
                        start = 8.dp,
                        end = 8.dp,
                        bottom = CabinetDimensions.MedallionBottomPadding,
                    )
                    .sizeIn(
                        maxWidth = CabinetDimensions.MedallionMaxSize,
                        maxHeight = CabinetDimensions.MedallionMaxSize,
                    )
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .graphicsLayer {
                        scaleX = pressScale
                        scaleY = pressScale
                        translationY = pressLiftPx
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (previewBitmap != null) {
                    Image(
                        bitmap = previewBitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        filterQuality = FilterQuality.High,
                        alpha = if (unlocked) 1f else if (palette.isDark) 0.34f else 0.42f,
                        colorFilter = if (unlocked) null else LockedPreviewFilter,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = RendererIcons.SpireBadge,
                        contentDescription = null,
                        tint = if (unlocked) {
                            colorScheme.primary
                        } else {
                            colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                        },
                        modifier = Modifier.size(44.dp),
                    )
                }
            }

            // Sculpted crescent front retaining saddle drawn over the medallion's bottom rim.
            MedallionFrontCradleLip(
                unlocked = unlocked,
                palette = palette,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(
                        start = 8.dp,
                        end = 8.dp,
                        bottom = CabinetDimensions.FrontLipBottomPadding,
                    )
                    .sizeIn(maxWidth = CabinetDimensions.MedallionMaxSize)
                    .fillMaxWidth()
                    .height(12.dp),
            )
        }

        // Front shelf edge: clean engraved badge title directly on the shelf plank (no card).
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = CabinetDimensions.ShelfLipMinHeight)
                .padding(horizontal = 6.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(badge.nameResId),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (unlocked) FontWeight.SemiBold else FontWeight.Medium,
                letterSpacing = 0.4.sp,
                color = when {
                    pressed -> colorScheme.primary
                    unlocked -> colorScheme.onSurface
                    else -> colorScheme.onSurfaceVariant.copy(alpha = 0.68f)
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Preview(name = "Badge Shelf - Dark Colorless", showBackground = true, widthDp = 392, heightDp = 820)
@Composable
private fun BadgeWallDarkColorlessPreview() {
    LauncherTheme(
        themeMode = LauncherThemeMode.DARK,
        themeColor = LauncherThemeColor.COLORLESS,
    ) {
        BadgeWallContent(
            userState = BadgeUserState(
                editorTokens = 0,
                launchCount = 1,
                launchDate = "2026-09-01",
                workshopIds = setOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13", "14", "15", "16", "17", "18", "19", "20"),
                downloadDate = "2026-09-04",
            ),
            onBack = {},
            onOpenBadge = {},
        )
    }
}

@Preview(name = "Badge Shelf - Light Colorless", showBackground = true, widthDp = 392, heightDp = 820)
@Composable
private fun BadgeWallLightColorlessPreview() {
    LauncherTheme(
        themeMode = LauncherThemeMode.LIGHT,
        themeColor = LauncherThemeColor.COLORLESS,
    ) {
        BadgeWallContent(
            userState = BadgeUserState(
                editorTokens = 1_500_000,
                editorDate = "2026-10-12",
                launchCount = 12,
                launchDate = "2026-09-01",
                workshopIds = setOf("1", "2", "3", "4", "5", "6"),
                downloadDate = "2026-09-04",
            ),
            onBack = {},
            onOpenBadge = {},
        )
    }
}

@Preview(name = "Badge Shelf - Dark Zhanshige", showBackground = true, widthDp = 392, heightDp = 820)
@Composable
private fun BadgeWallDarkZhanshigePreview() {
    LauncherTheme(
        themeMode = LauncherThemeMode.DARK,
        themeColor = LauncherThemeColor.ZHANSHIGE,
    ) {
        BadgeWallContent(
            userState = BadgeUserState(
                editorTokens = 1_500_000,
                editorDate = "2026-10-12",
                launchCount = 0,
                workshopIds = emptySet(),
                crashDate = "2026-11-20",
            ),
            onBack = {},
            onOpenBadge = {},
        )
    }
}

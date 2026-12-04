package io.stamethyst.ui.badge

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.stamethyst.R
import io.stamethyst.ui.Icons
import io.stamethyst.ui.LauncherTopAppBar
import io.stamethyst.ui.icon.ArrowBack
import io.stamethyst.ui.icon.Lock
import io.stamethyst.ui.main.RendererIcons
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

private object BadgePreviewBitmapCache {
    private val cache = ConcurrentHashMap<String, ImageBitmap>()

    fun load(context: Context, assetPath: String): ImageBitmap? {
        cache[assetPath]?.let { return it }
        return runCatching {
            val opts = BitmapFactory.Options().apply { inScaled = false }
            context.applicationContext.assets.open(assetPath).use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)?.asImageBitmap()
            }
        }.getOrNull()?.also { bmp ->
            cache.putIfAbsent(assetPath, bmp)
        }
    }
}

private val HeroPalette = stagePaletteFor(BadgeRingTheme.AMETHYST)
private val HeroTitleColor = Color(0xFFF8F6FF)
private val HeroMutedColor = Color(0xFFD6D3E8)
private val TrackColor = Color.White.copy(alpha = 0.10f)

/** Desaturates locked previews so earned medallions read as the lit ones on the wall. */
private val LockedPreviewFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0.2f) })

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BadgeWallScreen(
    onBack: () -> Unit,
    onOpenBadge: (BadgeDefinition) -> Unit,
    modifier: Modifier = Modifier,
) {
    val userState = badgeUserState()
    val badges = userState.visibleBadges

    Scaffold(
        modifier = modifier.fillMaxSize(),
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
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 156.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "badge_wall_summary") {
                BadgeWallHero(
                    badges = badges,
                    userState = userState,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }

            items(badges, key = { it.id }) { badge ->
                BadgeWallTile(
                    badge = badge,
                    userState = userState,
                    onClick = { onOpenBadge(badge) },
                )
            }
        }
    }
}

/** Museum-style banner: collection count, completion ring and one lit segment per earned badge. */
@Composable
private fun BadgeWallHero(
    badges: List<BadgeDefinition>,
    userState: BadgeUserState,
    modifier: Modifier = Modifier,
) {
    val total = badges.size
    val collected = badges.count { userState.tier(it) != null }
    val fraction = if (total == 0) 0f else collected.toFloat() / total.toFloat()

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = HeroPalette.deepEdge,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
        shadowElevation = 2.dp,
    ) {
        Box(
            modifier = Modifier.drawBehind {
                drawRect(
                    brush = Brush.linearGradient(
                        colorStops = arrayOf(
                            0.0f to HeroPalette.centerGlow,
                            0.6f to HeroPalette.midDark,
                            1.0f to HeroPalette.deepEdge,
                        ),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height),
                    ),
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(HeroPalette.topGlow, Color.Transparent),
                        center = Offset(size.width * 0.86f, 0f),
                        radius = size.width * 0.62f,
                    ),
                )
            },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.badge_wall_collected_label),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = HeroPalette.accentSoft.copy(alpha = 0.9f),
                            letterSpacing = 0.6.sp,
                        )
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                text = collected.toString(),
                                style = MaterialTheme.typography.displaySmall,
                                fontWeight = FontWeight.Bold,
                                color = HeroTitleColor,
                                modifier = Modifier.alignByBaseline(),
                            )
                            Text(
                                text = " / $total",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Medium,
                                color = HeroTitleColor.copy(alpha = 0.5f),
                                modifier = Modifier.alignByBaseline(),
                            )
                        }
                        Text(
                            text = stringResource(R.string.badge_wall_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = HeroMutedColor.copy(alpha = 0.66f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    CollectionRing(fraction = fraction)
                }

                if (badges.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        badges.forEach { badge ->
                            val lit = userState.tier(badge) != null
                            val palette = stagePaletteFor(badge.ringTheme)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(
                                        if (lit) {
                                            Brush.horizontalGradient(listOf(palette.accent, palette.accentSoft))
                                        } else {
                                            Brush.horizontalGradient(listOf(TrackColor, TrackColor))
                                        },
                                    ),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CollectionRing(fraction: Float) {
    val animated by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 700),
        label = "badge_wall_collection_ring",
    )
    Box(
        modifier = Modifier.size(84.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeWidth = 7.dp.toPx()
            val inset = strokeWidth / 2f
            val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(HeroPalette.accent.copy(alpha = 0.22f), Color.Transparent),
                ),
                radius = size.minDimension / 2f,
            )
            drawArc(
                color = TrackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokeWidth),
            )
            if (animated > 0f) {
                drawArc(
                    brush = Brush.sweepGradient(
                        colors = listOf(HeroPalette.accent, HeroPalette.accentSoft, HeroPalette.accent),
                    ),
                    startAngle = -90f,
                    sweepAngle = 360f * animated,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = RendererIcons.SpireBadge,
                contentDescription = null,
                tint = Color(0xFFE5CA86),
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = "${(fraction * 100f).roundToInt()}%",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = HeroTitleColor,
            )
        }
    }
}

@Composable
private fun BadgeWallTile(
    badge: BadgeDefinition,
    userState: BadgeUserState,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val count = userState.count(badge)
    val tier = userState.tier(badge)
    val tierOverride = userState.activeTierOverride(badge)
    val acquiredDate = userState.date(badge)
    val palette = stagePaletteFor(badge.ringTheme)
    val unlocked = tier != null
    val isMultiTier = badge.milestones.size > 1
    val asset = badge.previewAsset(tier)
    val previewBitmap = remember(asset) {
        BadgePreviewBitmapCache.load(context, asset)
    }
    val caption = when {
        tierOverride != null -> stringResource(R.string.badge_manual_level, badgeLevelLabel(tierOverride))
        isMultiTier || count == 0L -> badge.progressLabel(count)
        acquiredDate.isNotBlank() -> stringResource(R.string.badge_detail_acquired_on, acquiredDate)
        else -> null
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        border = BorderStroke(
            1.dp,
            if (unlocked) {
                palette.accent.copy(alpha = 0.28f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.24f)
            },
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Miniature display case: themed spotlight cone over a softly lit pedestal.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .drawBehind {
                        drawRect(
                            brush = Brush.radialGradient(
                                colorStops = arrayOf(
                                    0.0f to palette.centerGlow,
                                    0.6f to palette.midDark,
                                    1.0f to palette.deepEdge,
                                ),
                                center = Offset(size.width * 0.5f, size.height * 0.42f),
                                radius = size.maxDimension * 0.72f,
                            ),
                        )
                        if (unlocked) {
                            val coneTopHalf = size.width * 0.14f
                            val coneBottomHalf = size.width * 0.48f
                            val coneHeight = size.height * 0.82f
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
                                        0.0f to palette.coneTop,
                                        0.6f to palette.coneTop.copy(alpha = 0.04f),
                                        1.0f to Color.Transparent,
                                    ),
                                    startY = 0f,
                                    endY = coneHeight,
                                ),
                            )
                            drawOval(
                                brush = Brush.radialGradient(
                                    colors = listOf(palette.accent.copy(alpha = 0.38f), Color.Transparent),
                                    center = Offset(size.width * 0.5f, size.height * 0.9f),
                                    radius = size.width * 0.36f,
                                ),
                                topLeft = Offset(size.width * 0.14f, size.height * 0.82f),
                                size = Size(size.width * 0.72f, size.height * 0.16f),
                            )
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (previewBitmap != null) {
                    Image(
                        bitmap = previewBitmap,
                        contentDescription = stringResource(badge.nameResId),
                        contentScale = ContentScale.Fit,
                        filterQuality = FilterQuality.High,
                        alpha = if (unlocked) 1f else 0.58f,
                        colorFilter = if (unlocked) null else LockedPreviewFilter,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                    )
                } else {
                    Icon(
                        imageVector = RendererIcons.SpireBadge,
                        contentDescription = stringResource(badge.nameResId),
                        tint = Color(0xFFE5CA86),
                        modifier = Modifier.size(48.dp),
                    )
                }

                if (!unlocked) {
                    LockedChip(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp),
                    )
                } else if (isMultiTier && tier != null) {
                    TierChip(
                        roman = tier.romanNumeral,
                        palette = palette,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp),
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 6.dp, top = 10.dp, end = 6.dp, bottom = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = stringResource(badge.nameResId),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (unlocked) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                if (isMultiTier) {
                    TierSegments(
                        total = badge.milestones.size,
                        reached = tier?.let { it.index + 1 } ?: 0,
                        palette = palette,
                        modifier = Modifier.padding(horizontal = 10.dp),
                    )
                }
                if (caption != null) {
                    Text(
                        text = caption,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
private fun TierSegments(
    total: Int,
    reached: Int,
    palette: StagePalette,
    modifier: Modifier = Modifier,
) {
    val idle = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        repeat(total) { index ->
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (index < reached) palette.accent else idle),
            )
        }
    }
}

@Composable
private fun TierChip(
    roman: String,
    palette: StagePalette,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = palette.accent.copy(alpha = 0.30f),
        border = BorderStroke(1.dp, palette.accentSoft.copy(alpha = 0.5f)),
    ) {
        Text(
            text = roman,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            letterSpacing = 0.4.sp,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun LockedChip(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = Color.Black.copy(alpha = 0.38f),
        contentColor = Color(0xFFC8C4DA),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
    ) {
        Row(
            modifier = Modifier.padding(start = 7.dp, end = 9.dp, top = 3.dp, bottom = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = Icons.Lock,
                contentDescription = null,
                modifier = Modifier.size(11.dp),
            )
            Text(
                text = stringResource(R.string.badge_level_locked),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

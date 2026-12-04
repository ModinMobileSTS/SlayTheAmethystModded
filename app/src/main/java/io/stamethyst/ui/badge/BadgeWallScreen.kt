package io.stamethyst.ui.badge

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.stamethyst.R
import io.stamethyst.ui.Icons
import io.stamethyst.ui.LauncherTopAppBar
import io.stamethyst.ui.icon.ArrowBack
import io.stamethyst.ui.main.GameCardAccents
import io.stamethyst.ui.main.RendererIcons
import io.stamethyst.ui.main.accentTileColor
import java.util.concurrent.ConcurrentHashMap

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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BadgeWallScreen(
    onBack: () -> Unit,
    onOpenBadge: (BadgeDefinition) -> Unit,
    modifier: Modifier = Modifier,
) {
    val userState = badgeUserState()
    val badges = userState.visibleBadges
    val badgeAccent = GameCardAccents.badges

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
            columns = GridCells.Fixed(2),
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "badge_wall_summary") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                    ),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.24f),
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = accentTileColor(badgeAccent),
                            contentColor = badgeAccent,
                        ) {
                            Box(
                                modifier = Modifier.padding(10.dp).size(24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = RendererIcons.SpireBadge,
                                    contentDescription = null,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.badge_wall_collected_count,
                                    userState.collectedCount,
                                    badges.size,
                                ),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = stringResource(R.string.badge_wall_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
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
    val asset = badge.previewAsset(tier)
    val previewBitmap = remember(asset) {
        BadgePreviewBitmapCache.load(context, asset)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.24f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Miniature museum spotlight chamber framing the 3D-rendered badge preview
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        Brush.radialGradient(
                            colorStops = arrayOf(
                                0.0f to Color(0xFF23184E),
                                0.62f to Color(0xFF0E0A26),
                                1.0f to Color(0xFF060412),
                            ),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (previewBitmap != null) {
                    Image(
                        bitmap = previewBitmap,
                        contentDescription = stringResource(badge.nameResId),
                        contentScale = ContentScale.Fit,
                        filterQuality = FilterQuality.High,
                        alpha = if (tier != null) 1f else 0.62f,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(14.dp),
                    )
                } else {
                    Icon(
                        imageVector = RendererIcons.SpireBadge,
                        contentDescription = stringResource(badge.nameResId),
                        tint = Color(0xFFE5CA86),
                        modifier = Modifier.size(48.dp),
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = badge.title(tier),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                if (tierOverride != null || acquiredDate.isNotBlank() || badge.milestones.size > 1 || count == 0L) {
                    Text(
                        text = when {
                            tierOverride != null -> stringResource(R.string.badge_manual_level, badgeLevelLabel(tierOverride))
                            badge.milestones.size > 1 || count == 0L -> badge.progressLabel(count)
                            else -> stringResource(R.string.badge_detail_acquired_on, acquiredDate)
                        },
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

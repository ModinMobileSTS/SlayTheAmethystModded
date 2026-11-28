package io.stamethyst.ui.main

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.stamethyst.R
import io.stamethyst.backend.workshop.WorkshopPreviewCacheStore
import io.stamethyst.model.ModItemUi
import io.stamethyst.model.WorkshopModState
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ModCardBodyContent(
    mod: ModItemUi,
    isExpanded: Boolean,
    showModFileName: Boolean,
    compact: Boolean = false,
    modSuggestionText: String? = null,
    suggestionUnread: Boolean = false,
    suggestionBadgeEnabled: Boolean = true,
    onSuggestionClick: () -> Unit = {},
    importPatchBadgeEnabled: Boolean = true,
    onImportPatchClick: () -> Unit = {},
    associationBadge: ModAssociationBadgeUi? = null,
    associationBadgeEnabled: Boolean = true,
    onAssociationBadgeClick: () -> Unit = {},
    updateBadgeEnabled: Boolean = true,
    onUpdateBadgeClick: () -> Unit = {},
    onOpenWorkshopDetails: (ModItemUi) -> Unit = {},
    workshopBadgeEnabled: Boolean = true,
    agentPatchMods: List<io.stamethyst.model.AgentPatchModUi> = emptyList(),
    onSetAgentPatchEnabled: (io.stamethyst.model.AgentPatchModUi, Boolean) -> Unit = { _, _ -> },
    onOpenAgentPatchCatalogue: () -> Unit = {},
    onAgentPatchExport: (io.stamethyst.model.AgentPatchModUi) -> Unit = {},
    onAgentPatchShare: (io.stamethyst.model.AgentPatchModUi) -> Unit = {},
    onAgentPatchUpload: (io.stamethyst.model.AgentPatchModUi) -> Unit = {},
    onOpenAgentPatchContributions: () -> Unit = {},
    onAgentPatchRename: (io.stamethyst.model.AgentPatchModUi, String) -> Unit = { _, _ -> },
    headerLeading: @Composable RowScope.() -> Unit = {},
    headerTrailing: @Composable RowScope.() -> Unit
) {
    val resolvedName = resolveModDisplayName(mod, showModFileName = showModFileName)
    val resolvedVersion = mod.version.ifBlank { stringResource(R.string.main_mod_unknown_version) }
    val resolvedFileSize = formatModFileSize(mod.fileSizeBytes)
    val resolvedDescription = mod.description.ifBlank { stringResource(R.string.main_mod_no_description) }
    val dependencies = mod.dependencies
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()

    Row(verticalAlignment = Alignment.CenterVertically) {
        headerLeading()
        ModCardLeadingImage(mod, size = 48.dp)
        Spacer(modifier = Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = resolvedName,
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (compact) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = resolvedVersion,
                        modifier = Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (resolvedFileSize != null) {
                        Text(
                            text = resolvedFileSize,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
            ModCardBadges(
                mod = mod,
                modSuggestionText = modSuggestionText,
                suggestionUnread = suggestionUnread,
                suggestionBadgeEnabled = suggestionBadgeEnabled,
                onSuggestionClick = onSuggestionClick,
                importPatchBadgeEnabled = importPatchBadgeEnabled,
                onImportPatchClick = onImportPatchClick,
                associationBadge = associationBadge,
                associationBadgeEnabled = associationBadgeEnabled,
                onAssociationBadgeClick = onAssociationBadgeClick,
                updateBadgeEnabled = updateBadgeEnabled,
                onUpdateBadgeClick = onUpdateBadgeClick,
                workshopBadgeEnabled = workshopBadgeEnabled,
                onWorkshopBadgeClick = { onOpenWorkshopDetails(mod) },
                onOpenAgentPatchCatalogue = onOpenAgentPatchCatalogue,
                onOpenAgentPatchContributions = onOpenAgentPatchContributions,
            )
        }
        headerTrailing()
    }

    if (!compact) {
        Spacer(modifier = Modifier.height(2.dp))
        ModCardMetadataRow(
            version = resolvedVersion,
            fileSize = resolvedFileSize
        )
        Text(
            text = resolvedDescription,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
            maxLines = if (isExpanded) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis
        )
    }
    val workshopStatus = mod.workshop
        ?.takeUnless {
            it.state == WorkshopModState.ImportedPatched ||
                it.state == WorkshopModState.ContentPackageInstalled
        }
        ?.statusText
        .orEmpty()
    if (workshopStatus.isNotBlank()) {
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = workshopStatus,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary
        )
    }
    if (isExpanded && dependencies.isNotEmpty()) {
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = stringResource(R.string.main_mod_dependencies_format, dependencies.joinToString(", ")),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary
        )
    }
}

@Composable
internal fun ModCardMetadataRow(
    version: String,
    fileSize: String?,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        ModCardMetadataItem(
            iconResId = R.drawable.ic_mod_version,
            text = version,
            accessibilityText = stringResource(R.string.main_mod_version_format, version),
            modifier = Modifier.weight(1f, fill = false)
        )
        if (!fileSize.isNullOrBlank()) {
            ModCardMetadataItem(
                iconResId = R.drawable.ic_mod_size,
                text = fileSize,
                accessibilityText = stringResource(R.string.main_mod_file_size_format, fileSize)
            )
        }
    }
}

@Composable
private fun ModCardMetadataItem(
    @DrawableRes iconResId: Int,
    text: String,
    accessibilityText: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.clearAndSetSemantics {
            contentDescription = accessibilityText
        },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Icon(
            painter = painterResource(iconResId),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = text,
            modifier = Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

internal fun formatModFileSize(bytes: Long): String? {
    if (bytes <= 0L) return null
    val units = arrayOf("B", "KB", "MB", "GB")
    var value = bytes.toDouble()
    var unitIndex = 0
    while (value >= 1024.0 && unitIndex < units.lastIndex) {
        value /= 1024.0
        unitIndex++
    }
    return if (unitIndex == 0) {
        "$bytes ${units[unitIndex]}"
    } else {
        "${String.format(Locale.US, "%.1f", value)} ${units[unitIndex]}"
    }
}

@Composable
internal fun ModCardLeadingImage(mod: ModItemUi, size: androidx.compose.ui.unit.Dp = 48.dp) {
    val bitmap = rememberModPreviewBitmap(mod).value
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(12.dp))
        )
    } else {
        Icon(
            painter = painterResource(R.drawable.ic_image_mod),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(size)
        )
    }
}

/** Shared image resolution keeps card thumbnails and the details backdrop in sync. */
@Composable
internal fun rememberModPreviewBitmap(mod: ModItemUi): androidx.compose.runtime.State<Bitmap?> {
    val context = LocalContext.current
    val publishedFileId = mod.workshop?.publishedFileId
    val imagePath = mod.workshop?.localPreviewImagePath.orEmpty()
    return produceState<Bitmap?>(initialValue = null, key1 = publishedFileId, key2 = imagePath) {
        value = withContext(Dispatchers.IO) {
            publishedFileId?.let { WorkshopPreviewCacheStore.decodeCached(context.applicationContext, it) }
                ?: imagePath.takeIf { it.isNotBlank() }?.let(ModCardPreviewImageLoader::load)
        }
    }
}

private object ModCardPreviewImageLoader {
    fun load(path: String): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            val options = BitmapFactory.Options().apply {
                inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, TARGET_SIZE_PX, TARGET_SIZE_PX)
            }
            BitmapFactory.decodeFile(path, options)
        }.getOrNull()
    }

    private fun calculateInSampleSize(width: Int, height: Int, targetWidth: Int, targetHeight: Int): Int {
        if (width <= 0 || height <= 0) return 1
        var sampleSize = 1
        var halfWidth = width / 2
        var halfHeight = height / 2
        while (halfWidth / sampleSize >= targetWidth && halfHeight / sampleSize >= targetHeight) {
            sampleSize *= 2
        }
        return sampleSize.coerceAtLeast(1)
    }

    private const val TARGET_SIZE_PX = 144
}

@Composable
private fun ModCardBadges(
    mod: ModItemUi,
    modSuggestionText: String?,
    suggestionUnread: Boolean,
    suggestionBadgeEnabled: Boolean,
    onSuggestionClick: () -> Unit,
    importPatchBadgeEnabled: Boolean,
    onImportPatchClick: () -> Unit,
    associationBadge: ModAssociationBadgeUi?,
    associationBadgeEnabled: Boolean,
    onAssociationBadgeClick: () -> Unit,
    updateBadgeEnabled: Boolean,
    onUpdateBadgeClick: () -> Unit,
    workshopBadgeEnabled: Boolean,
    onWorkshopBadgeClick: () -> Unit,
    onOpenAgentPatchCatalogue: () -> Unit,
    onOpenAgentPatchContributions: () -> Unit,
) {
    val showSuggestion = !modSuggestionText.isNullOrBlank()
    val showImportPatch = !mod.importPatchDetails.isNullOrBlank() || mod.importPatches.isNotEmpty()
    val showUpdate = mod.workshop?.state == WorkshopModState.UpdateAvailable
    // States that already communicate themselves through the dedicated action row (a button or
    // a progress bar) are suppressed here to avoid saying the same thing twice. Queued and
    // Cancelling render no action control, so they keep their badge.
    val workshopBadgeState = mod.workshop?.state?.takeIf {
        it != WorkshopModState.ImportedUnpatched &&
            it != WorkshopModState.UpdatePendingInstall &&
            it != WorkshopModState.DownloadFailed &&
            it != WorkshopModState.Downloading &&
            it != WorkshopModState.DownloadPaused &&
            it != WorkshopModState.FileMissing &&
            it != WorkshopModState.UpdateAvailable
    }
    val effectivePriority = mod.effectivePriority
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (mod.agentPatchMods.isNotEmpty()) {
            ModContributionBadge(
                mod = mod,
                enabled = importPatchBadgeEnabled,
                onClick = onOpenAgentPatchContributions,
            )
        }
        if (mod.hasAgentPatchCatalogueEntries) {
            ModCardLabelBadge(
                iconResId = R.drawable.ic_code,
                text = stringResource(R.string.main_mod_agent_patch_badge),
                contentDescription = stringResource(R.string.main_mod_agent_patch_github_tab),
                enabled = true,
                onClick = onOpenAgentPatchCatalogue,
            )
        }
        if (showSuggestion) {
            ModSuggestionBadge(
                enabled = suggestionBadgeEnabled,
                unread = suggestionUnread,
                onClick = onSuggestionClick
            )
        }
        if (showImportPatch) {
            ModImportPatchBadge(
                outdated = mod.needsImportPatchUpdate,
                enabled = importPatchBadgeEnabled,
                onClick = onImportPatchClick
            )
        }
        associationBadge?.let { badge ->
            ModAssociationBadge(
                badge = badge,
                enabled = associationBadgeEnabled,
                onClick = onAssociationBadgeClick
            )
        }
        if (showUpdate) {
            WorkshopUpdateBadge(
                enabled = updateBadgeEnabled,
                onClick = onUpdateBadgeClick
            )
        }
        if (mod.favorite) {
            FavoriteBadge()
        }
        if (mod.newlyImported) {
            NewImportBadge()
        }
        workshopBadgeState?.let { state ->
            if (state == WorkshopModState.ImportedPatched || state == WorkshopModState.ContentPackageInstalled) {
                WorkshopBadge(enabled = workshopBadgeEnabled, onClick = onWorkshopBadgeClick)
            } else {
                WorkshopStateBadge(state)
            }
        }
        if (effectivePriority != null) {
            PriorityLoadBadge(priority = effectivePriority)
        }
    }
}

@Composable
private fun ModAssociationBadge(
    badge: ModAssociationBadgeUi,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val containerColor = Color(badge.colorArgb)
    ModCardLabelBadge(
        iconResId = R.drawable.ic_link,
        text = badge.associatedCount.toString(),
        contentDescription = stringResource(R.string.main_mod_association_badge_content_description),
        enabled = enabled,
        onClick = onClick,
        containerColor = containerColor,
        contentColor = associationBadgeContentColor(containerColor, enabled)
    )
}

private const val SUGGESTION_UNREAD_RIPPLE_MS = 3400
private const val SUGGESTION_UNREAD_RIPPLE_COUNT = 2
private const val SUGGESTION_UNREAD_RIPPLE_START_SCALE = 0.55f
private const val SUGGESTION_UNREAD_RIPPLE_END_SCALE = 1.7f
private const val SUGGESTION_UNREAD_PILL_RADIUS_DP = 10f
private const val SUGGESTION_UNREAD_RIPPLE_STROKE_DP = 1.4f

private val SuggestionGoldDark = Color(0xFFE9C74E)
private val SuggestionGoldLight = Color(0xFF8A6D00)

@Composable
private fun ModSuggestionBadge(
    enabled: Boolean,
    unread: Boolean,
    onClick: () -> Unit,
) {
    if (unread) {
        val scheme = MaterialTheme.colorScheme
        val useLight = remember(scheme.surface) { scheme.surface.luminance() > 0.5f }
        val gold = if (useLight) SuggestionGoldLight else SuggestionGoldDark
        val transition = rememberInfiniteTransition(label = "mod_suggestion_ripple")
        val phase by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = SUGGESTION_UNREAD_RIPPLE_MS,
                    easing = LinearEasing
                )
            ),
            label = "mod_suggestion_ripple_phase"
        )
        ModCardBadgeSurface(
            enabled = enabled,
            onClick = onClick
        ) {
            Box(
                modifier = Modifier.padding(4.dp).size(12.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val strokeWidth = SUGGESTION_UNREAD_RIPPLE_STROKE_DP.dp.toPx()
                    val baseRadius = SUGGESTION_UNREAD_PILL_RADIUS_DP.dp.toPx()
                    repeat(SUGGESTION_UNREAD_RIPPLE_COUNT) { index ->
                        var local = phase + index.toFloat() / SUGGESTION_UNREAD_RIPPLE_COUNT
                        if (local > 1f) {
                            local -= 1f
                        }
                        val eased = 1f - (1f - local) * (1f - local) * (1f - local)
                        val radius = baseRadius * (
                            SUGGESTION_UNREAD_RIPPLE_START_SCALE +
                                (SUGGESTION_UNREAD_RIPPLE_END_SCALE - SUGGESTION_UNREAD_RIPPLE_START_SCALE) * eased
                            )
                        val alpha = (1f - local) * 0.7f
                        drawCircle(
                            color = gold.copy(alpha = alpha),
                            radius = radius,
                            center = center,
                            style = Stroke(width = strokeWidth)
                        )
                    }
                }
                Icon(
                    painter = painterResource(R.drawable.ic_error_outline),
                    contentDescription = null,
                    tint = gold,
                    modifier = Modifier.size(12.dp)
                )
            }
        }
    } else {
        ModCardIconBadge(
            iconResId = R.drawable.ic_error_outline,
            contentDescription = null,
            enabled = enabled,
            onClick = onClick
        )
    }
}

@Composable
internal fun ModSuggestionInfoButton(
    enabled: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(999.dp))
            .clickable(
                enabled = enabled,
                onClickLabel = contentDescription,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        ModCardIconBadge(
            iconResId = R.drawable.ic_error_outline,
            contentDescription = null,
            enabled = enabled,
        )
    }
}

@Composable
private fun WorkshopUpdateBadge(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    ModCardLabelBadge(
        iconResId = R.drawable.ic_workshop_update,
        text = stringResource(R.string.workshop_action_update),
        contentDescription = stringResource(R.string.main_mod_update_available),
        enabled = enabled,
        onClick = onClick
    )
}

@Composable
private fun ModImportPatchBadge(
    outdated: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    ModCardIconBadge(
        iconResId = R.drawable.ic_build,
        contentDescription = stringResource(
            if (outdated) R.string.main_mod_patch_badge_attention_content_description
            else R.string.main_mod_patch_badge_content_description
        ),
        enabled = enabled,
        onClick = onClick,
        containerColor = if (outdated) {
            MaterialTheme.colorScheme.errorContainer
        } else {
            MaterialTheme.colorScheme.secondaryContainer
        },
        contentColor = if (outdated) {
            MaterialTheme.colorScheme.onErrorContainer
        } else if (enabled) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.outline
        }
    )
}

@Composable
private fun FavoriteBadge() {
    ModCardIconBadge(
        iconResId = R.drawable.ic_favorite_heart,
        contentDescription = stringResource(R.string.main_mod_favorite_badge_content_description)
    )
}

@Composable
private fun WorkshopBadge(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    ModCardIconBadge(
        iconResId = R.drawable.ic_settings_market,
        contentDescription = stringResource(R.string.main_mod_workshop_badge_content_description),
        enabled = enabled,
        onClick = onClick
    )
}

@Composable
private fun NewImportBadge() {
    ModCardTextBadge(text = stringResource(R.string.main_mod_new_import_badge))
}

@Composable
private fun WorkshopStateBadge(state: WorkshopModState) {
    ModCardTextBadge(text = workshopStateBadgeText(state))
}

@Composable
internal fun workshopStateBadgeText(state: WorkshopModState): String =
    when (state) {
        WorkshopModState.NotDownloaded -> stringResource(R.string.workshop_download_state_not_downloaded)
        WorkshopModState.ImportedUnpatched -> stringResource(R.string.main_mod_workshop_state_needs_patch)
        WorkshopModState.UpdatePendingInstall -> stringResource(R.string.workshop_download_state_pending_install)
        WorkshopModState.ImportedPatched -> stringResource(R.string.main_mod_workshop_state_workshop)
        WorkshopModState.Queued -> stringResource(R.string.workshop_download_state_queued)
        WorkshopModState.Downloading -> stringResource(R.string.main_mod_workshop_state_downloading)
        WorkshopModState.Cancelling -> stringResource(R.string.workshop_download_state_cancelling)
        WorkshopModState.DownloadPaused -> stringResource(R.string.main_mod_workshop_state_paused)
        WorkshopModState.DownloadFailed -> stringResource(R.string.main_mod_workshop_state_failed)
        WorkshopModState.ContentPackageInstalled -> stringResource(R.string.main_mod_workshop_state_content_package)
        WorkshopModState.UpdateAvailable -> stringResource(R.string.main_mod_workshop_state_update_available)
        WorkshopModState.FileMissing -> stringResource(R.string.main_mod_workshop_state_file_missing)
    }

@Composable
private fun PriorityLoadBadge(priority: Int) {
    ModCardTextBadge(text = stringResource(R.string.main_mod_priority_badge_format, priority))
}

@Composable
internal fun ModCardIconBadge(
    iconResId: Int,
    contentDescription: String?,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    containerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor: Color = if (enabled) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.outline
    },
) {
    ModCardBadgeSurface(
        enabled = enabled,
        onClick = onClick,
        containerColor = containerColor,
        contentColor = contentColor
    ) {
        Icon(
            painter = painterResource(iconResId),
            contentDescription = contentDescription,
            modifier = Modifier.padding(4.dp).size(12.dp)
        )
    }
}

@Composable
private fun ModCardTextBadge(text: String) {
    ModCardBadgeSurface {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            maxLines = 1
        )
    }
}

@Composable
private fun ModCardLabelBadge(
    iconResId: Int,
    text: String,
    contentDescription: String?,
    enabled: Boolean,
    onClick: () -> Unit,
    containerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor: Color = if (enabled) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.outline
    },
) {
    ModCardBadgeSurface(
        enabled = enabled,
        onClick = onClick,
        containerColor = containerColor,
        contentColor = contentColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(
                painter = painterResource(iconResId),
                contentDescription = contentDescription,
                modifier = Modifier.size(12.dp)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1
            )
        }
    }
}

@Composable
internal fun ModCardBadgeSurface(
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    containerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor: Color = if (enabled) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.outline
    },
    content: @Composable () -> Unit,
) {
    val surfaceModifier = if (onClick != null && enabled) {
        Modifier.clickable(onClick = onClick)
    } else {
        Modifier
    }
    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(999.dp)
    ) {
        Box(modifier = surfaceModifier) {
            content()
        }
    }
}

private fun associationBadgeContentColor(containerColor: Color, enabled: Boolean): Color {
    if (!enabled) {
        return Color.White.copy(alpha = 0.72f)
    }
    return if (containerColor.luminance() > 0.48f) {
        Color.Black
    } else {
        Color.White
    }
}

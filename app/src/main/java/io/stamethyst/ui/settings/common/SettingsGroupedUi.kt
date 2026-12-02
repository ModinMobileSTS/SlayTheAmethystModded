package io.stamethyst.ui.settings.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.stamethyst.R
import io.stamethyst.ui.LauncherAlertDialog as AlertDialog
import io.stamethyst.ui.LauncherSwitch as Switch

internal enum class SettingsRowContainer {
    STANDALONE,
    IN_CARD,
    IN_GROUP,
}

internal val LocalSettingsRowContainer = compositionLocalOf { SettingsRowContainer.STANDALONE }

internal class SettingsGroupScope {
    internal val items = mutableListOf<@Composable () -> Unit>()

    fun item(content: @Composable () -> Unit) {
        items += content
    }
}

@Composable
internal fun settingsGroupContainerColor(): Color {
    val colorScheme = MaterialTheme.colorScheme
    return if (colorScheme.background.luminance() > 0.5f) {
        colorScheme.surfaceContainerLowest
    } else {
        colorScheme.surfaceContainerLow
    }
}

@Composable
internal fun settingsGroupBorderColor(): Color {
    val colorScheme = MaterialTheme.colorScheme
    val alpha = if (colorScheme.background.luminance() > 0.5f) 0.55f else 0.45f
    return colorScheme.outlineVariant.copy(alpha = alpha)
}

@Composable
internal fun settingsGroupDividerColor(): Color {
    val colorScheme = MaterialTheme.colorScheme
    val alpha = if (colorScheme.background.luminance() > 0.5f) 0.45f else 0.35f
    return colorScheme.outlineVariant.copy(alpha = alpha)
}

@Composable
internal fun SettingsGroupHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailingAction: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = if (trailingAction != null) 4.dp else 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge.copy(
                fontWeight = FontWeight.SemiBold,
            ),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        trailingAction?.invoke()
    }
}

@Composable
internal fun SettingsGroupSurface(
    modifier: Modifier = Modifier,
    containerColor: Color = settingsGroupContainerColor(),
    borderColor: Color = settingsGroupBorderColor(),
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            content = content,
        )
    }
}

@Composable
internal fun SettingsGroupDivider(
    startIndent: Dp = 16.dp,
) {
    HorizontalDivider(
        modifier = Modifier.padding(start = startIndent),
        thickness = 1.dp,
        color = settingsGroupDividerColor(),
    )
}

/**
 * Inset-grouped settings container:
 * section label outside, single shadow-free rounded surface, hairline row dividers.
 */
@Composable
internal fun SettingsGroup(
    title: String? = null,
    modifier: Modifier = Modifier,
    topSpacing: Dp = 8.dp,
    dividerStartIndent: Dp = 50.dp,
    trailingAction: (@Composable () -> Unit)? = null,
    description: String? = null,
    content: SettingsGroupScope.() -> Unit,
) {
    val scope = SettingsGroupScope().apply(content)
    if (scope.items.isEmpty()) return

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = topSpacing),
    ) {
        if (!title.isNullOrBlank()) {
            SettingsGroupHeader(
                title = title,
                trailingAction = trailingAction,
            )
        }
        if (!description.isNullOrBlank()) {
            Text(
                text = description,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        SettingsGroupSurface {
            CompositionLocalProvider(LocalSettingsRowContainer provides SettingsRowContainer.IN_GROUP) {
                scope.items.forEachIndexed { index, itemContent ->
                    if (index > 0) {
                        SettingsGroupDivider(startIndent = dividerStartIndent)
                    }
                    itemContent()
                }
            }
        }
    }
}

@Composable
internal fun SettingsGroupedRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleColor: Color? = null,
    subtitleMaxLines: Int = 2,
    leadingIcon: ImageVector? = null,
    leadingContent: (@Composable () -> Unit)? = null,
    trailingText: String? = null,
    trailingContent: (@Composable () -> Unit)? = null,
    showChevron: Boolean = false,
    hideSubtitleWhileLoading: Boolean = false,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    val actionGate = LocalSettingsActionGate.current
    val controlEnabled = settingsControlEnabled(enabled)
    val dependenciesReady = LocalSettingsControlsEnabled.current
    val contentAlpha = if (controlEnabled) 1f else 0.38f
    val headlineColor = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha)
    val resolvedSubtitleColor = (subtitleColor ?: MaterialTheme.colorScheme.onSurfaceVariant)
        .copy(alpha = contentAlpha)
    val trailingColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha)

    val rowModifier = if (onClick != null) {
        modifier
            .fillMaxWidth()
            .hapticClickable(
                enabled = controlEnabled,
                onClick = { if (actionGate != null) actionGate(onClick) else onClick() },
            )
    } else {
        modifier.fillMaxWidth()
    }

    Row(
        modifier = rowModifier
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (leadingContent != null) {
            leadingContent()
        } else if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
                modifier = Modifier.size(20.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = headlineColor,
            )
            if (!subtitle.isNullOrBlank()) {
                val visibleSubtitle = if (hideSubtitleWhileLoading && !dependenciesReady) {
                    ""
                } else {
                    subtitle
                }
                if (visibleSubtitle.isNotEmpty()) {
                    Text(
                        text = visibleSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = resolvedSubtitleColor,
                        maxLines = subtitleMaxLines,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        val hasTrailing = !trailingText.isNullOrEmpty() || trailingContent != null || showChevron
        if (hasTrailing) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (!trailingText.isNullOrEmpty()) {
                    val visibleTrailing = trailingText.takeIf { dependenciesReady }.orEmpty()
                    if (visibleTrailing.isNotEmpty()) {
                        Text(
                            text = visibleTrailing,
                            style = MaterialTheme.typography.bodyMedium,
                            color = trailingColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.End,
                            modifier = Modifier.widthIn(max = 156.dp),
                        )
                    }
                }
                trailingContent?.invoke()
                if (showChevron) {
                    Icon(
                        painter = painterResource(R.drawable.ic_chevron_right),
                        contentDescription = null,
                        tint = trailingColor.copy(alpha = trailingColor.alpha * 0.8f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun <T> SettingsGroupedChoiceRow(
    spec: SettingsChoiceSpec<T>,
    leadingIcon: ImageVector? = null,
    subtitleOverride: String? = spec.description,
    hideSubtitleWhileLoading: Boolean = false,
) {
    var showDialog by rememberSaveable(spec.title) { mutableStateOf(false) }

    SettingsGroupedRow(
        title = spec.title,
        subtitle = subtitleOverride,
        leadingIcon = leadingIcon,
        trailingText = spec.valueText,
        showChevron = true,
        hideSubtitleWhileLoading = hideSubtitleWhileLoading,
        enabled = spec.enabled,
        onClick = { showDialog = true },
    )

    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text(spec.dialogTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    spec.options.forEach { option ->
                        val optionIsEnabled = spec.enabled && spec.optionEnabled(option)
                        SettingsRadioOptionRow(
                            selected = spec.selectedValue == option,
                            enabled = optionIsEnabled,
                            text = spec.optionLabel(option),
                            description = spec.optionDescription?.invoke(option),
                            onSelect = {
                                spec.onOptionSelected(option)
                                showDialog = false
                            },
                        )
                    }
                    spec.dialogDescription?.let { description ->
                        Text(
                            text = description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                HapticTextButton(onClick = { showDialog = false }) {
                    Text(stringResource(R.string.main_folder_dialog_confirm))
                }
            },
        )
    }
}

@Composable
internal fun SettingsGroupedSwitchRow(
    spec: SettingsSwitchSpec,
    leadingIcon: ImageVector? = null,
) {
    val actionGate = LocalSettingsActionGate.current
    val controlEnabled = settingsControlEnabled(spec.enabled)
    val contentAlpha = if (controlEnabled) 1f else 0.38f

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .hapticToggleable(
                value = spec.checked,
                enabled = spec.enabled,
                role = Role.Switch,
                onValueChange = { changed ->
                    val action = { spec.onCheckedChange(changed) }
                    if (actionGate != null) actionGate(action) else action()
                },
            )
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
                modifier = Modifier.size(20.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (spec.chipText == null) {
                Text(
                    text = spec.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha),
                )
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = spec.title,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha),
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    SettingsMetadataChip(text = spec.chipText)
                }
            }
            spec.description?.takeIf { it.isNotBlank() }?.let { value ->
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
                )
            }
        }
        Switch(
            checked = spec.checked,
            enabled = controlEnabled,
            onCheckedChange = null,
        )
    }
}

@Composable
internal fun SettingsGroupedSliderRow(
    title: String,
    valueText: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    enabled: Boolean,
    leadingIcon: ImageVector? = null,
    description: String? = null,
) {
    val controlEnabled = settingsControlEnabled(enabled)
    val contentAlpha = if (controlEnabled) 1f else 0.38f

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
                    modifier = Modifier.size(20.dp),
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha),
                modifier = Modifier.weight(1f),
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum",
                ),
                color = MaterialTheme.colorScheme.primary.copy(alpha = contentAlpha),
            )
        }
        if (!description.isNullOrBlank()) {
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
                modifier = Modifier.padding(start = if (leadingIcon != null) 34.dp else 0.dp),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = if (leadingIcon != null) 34.dp else 0.dp),
        ) {
            SettingsSlider(
                value = value,
                onValueChange = onValueChange,
                onValueChangeFinished = onValueChangeFinished,
                valueRange = valueRange,
                steps = steps,
                enabled = controlEnabled,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

package io.stamethyst.ui.settings.common

import io.stamethyst.ui.settings.baidu.*
import io.stamethyst.ui.settings.core.*
import io.stamethyst.ui.settings.files.*
import io.stamethyst.ui.settings.first_run.*
import io.stamethyst.ui.settings.mobileglues.*
import io.stamethyst.ui.settings.native_library.*
import io.stamethyst.ui.settings.sections.*
import io.stamethyst.ui.settings.services.*
import io.stamethyst.ui.settings.steamcloud.*

import android.view.HapticFeedbackConstants
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import io.stamethyst.ui.LauncherAlertDialog as AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import io.stamethyst.ui.LauncherSwitch as Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.stamethyst.R
import io.stamethyst.ui.haptics.LauncherHaptics
import io.stamethyst.ui.resolve


internal data class SettingsSwitchSpec(
    val checked: Boolean,
    val enabled: Boolean,
    val title: String,
    val description: String? = null,
    val chipText: String? = null,
    val leadingIcon: ImageVector? = null,
    val onCheckedChange: (Boolean) -> Unit,
)


internal data class SettingsChoiceSpec<T>(
    val title: String,
    val valueText: String,
    val enabled: Boolean,
    val selectedValue: T,
    val options: List<T>,
    val optionLabel: @Composable (T) -> String,
    val onOptionSelected: (T) -> Unit,
    val description: String? = null,
    val dialogTitle: String = title,
    val dialogDescription: String? = description,
    val optionEnabled: (T) -> Boolean = { true },
    val optionDescription: (@Composable (T) -> String?)? = null,
    val leadingIcon: ImageVector? = null,
)


@Composable
internal fun SettingsBusyIndicator(
    uiState: SettingsScreenViewModel.UiState
) {
    if (!uiState.busy || uiState.busyOperation.locksInteraction(uiState.busy)) {
        return
    }
    val progressFraction = uiState.busyProgressPercent
        ?.coerceIn(0, 100)
        ?.div(100f)
    if (progressFraction != null) {
        val animatedProgress by animateFloatAsState(
            targetValue = progressFraction,
            animationSpec = tween(durationMillis = 360),
            label = "settings_busy_progress"
        )
        LinearProgressIndicator(
            progress = { animatedProgress },
            modifier = Modifier.fillMaxWidth()
        )
    } else {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
    uiState.busyMessage?.let {
        Text(text = it.resolve(), style = MaterialTheme.typography.bodyMedium)
    }
}


@Composable
internal fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    SettingsSectionCard(title = title, iconResId = null, trailingAction = null, content = content)
}


@Composable
internal fun SettingsSectionCard(
    title: String,
    @DrawableRes iconResId: Int?,
    content: @Composable () -> Unit,
) {
    SettingsSectionCard(title = title, iconResId = iconResId, trailingAction = null, content = content)
}


@Composable
internal fun SettingsSectionCard(
    title: String,
    trailingAction: (@Composable () -> Unit)?,
    content: @Composable () -> Unit,
) {
    SettingsSectionCard(title = title, iconResId = null, trailingAction = trailingAction, content = content)
}


@Composable
internal fun SettingsSectionCard(
    title: String,
    @DrawableRes iconResId: Int? = null,
    trailingAction: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    // iconResId kept for source compatibility; Inset-Grouped headers use clean outer primary labels.
    @Suppress("UNUSED_VARIABLE")
    val unusedIcon = iconResId
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
    ) {
        SettingsGroupHeader(
            title = title,
            trailingAction = trailingAction,
        )
        SettingsGroupSurface {
            CompositionLocalProvider(LocalSettingsRowContainer provides SettingsRowContainer.IN_CARD) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    content()
                }
            }
        }
    }
}


@Composable
internal fun SettingsSwitchItem(spec: SettingsSwitchSpec) {
    SwitchSettingRow(
        checked = spec.checked,
        enabled = spec.enabled,
        title = spec.title,
        description = spec.description,
        onCheckedChange = spec.onCheckedChange,
        chipText = spec.chipText,
        leadingIcon = spec.leadingIcon,
    )
}


@Composable
internal fun <T> SettingsChoiceDialogItem(spec: SettingsChoiceSpec<T>) {
    var showDialog by rememberSaveable(spec.title) { mutableStateOf(false) }

    SettingsActionListItem(
        title = spec.title,
        supportingText = spec.description,
        trailingText = spec.valueText,
        leadingIcon = spec.leadingIcon,
        enabled = spec.enabled,
        onClick = { showDialog = true }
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
                            }
                        )
                    }
                    spec.dialogDescription?.let { description ->
                        Text(
                            text = description,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                HapticTextButton(onClick = { showDialog = false }) {
                    Text(stringResource(R.string.main_folder_dialog_confirm))
                }
            }
        )
    }
}


@Composable
internal fun SwitchSettingRow(
    checked: Boolean,
    enabled: Boolean,
    title: String,
    description: String?,
    onCheckedChange: (Boolean) -> Unit,
    chipText: String? = null,
    leadingIcon: ImageVector? = null,
) {
    val actionGate = LocalSettingsActionGate.current
    val controlEnabled = settingsControlEnabled(enabled)
    val contentAlpha = if (controlEnabled) 1f else 0.38f
    val rowContainer = LocalSettingsRowContainer.current
    val rowModifier = when (rowContainer) {
        SettingsRowContainer.IN_GROUP -> Modifier
            .fillMaxWidth()
            .hapticToggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = { changed ->
                    val action = { onCheckedChange(changed) }
                    if (actionGate != null) actionGate(action) else action()
                }
            )
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp)
        SettingsRowContainer.IN_CARD -> Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .hapticToggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = { changed ->
                    val action = { onCheckedChange(changed) }
                    if (actionGate != null) actionGate(action) else action()
                }
            )
            .heightIn(min = 48.dp)
            .padding(horizontal = 2.dp, vertical = 6.dp)
        SettingsRowContainer.STANDALONE -> Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .hapticToggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = { changed ->
                    val action = { onCheckedChange(changed) }
                    if (actionGate != null) actionGate(action) else action()
                }
            )
            .heightIn(min = 48.dp)
            .padding(vertical = 6.dp)
    }
    Row(
        modifier = rowModifier,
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
            if (chipText == null) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha),
                )
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha),
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    SettingsMetadataChip(text = chipText)
                }
            }
            description?.takeIf { it.isNotBlank() }?.let { value ->
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
                )
            }
        }
        Switch(
            checked = checked,
            enabled = controlEnabled,
            onCheckedChange = null,
        )
    }
}


@Composable
internal fun SettingsMetadataChip(text: String) {
    Surface(
        shape = RoundedCornerShape(percent = 50),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}


@Composable
internal fun SettingsActionListItem(
    title: String,
    supportingText: String? = null,
    enabled: Boolean,
    onClick: () -> Unit,
    trailingText: String? = null,
    supportingTextColor: Color? = null,
    supportingTextMaxLines: Int = Int.MAX_VALUE,
    leadingIcon: ImageVector? = null,
) {
    val actionGate = LocalSettingsActionGate.current
    val controlEnabled = settingsControlEnabled(enabled)
    val dependenciesReady = LocalSettingsControlsEnabled.current
    val contentAlpha = if (controlEnabled) 1f else 0.38f
    val headlineColor = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha)
    val resolvedSupportingColor = (supportingTextColor ?: MaterialTheme.colorScheme.onSurfaceVariant)
        .copy(alpha = contentAlpha)
    val trailingColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha)
    val rowContainer = LocalSettingsRowContainer.current

    val rowContent: @Composable (Modifier) -> Unit = { contentModifier ->
        Row(
            modifier = contentModifier,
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
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = headlineColor,
                )
                if (!supportingText.isNullOrEmpty()) {
                    Text(
                        text = supportingText.takeIf { dependenciesReady }.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = resolvedSupportingColor,
                        maxLines = supportingTextMaxLines,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (!trailingText.isNullOrEmpty()) {
                    Text(
                        text = trailingText.takeIf { dependenciesReady }.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = trailingColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End,
                        modifier = Modifier.widthIn(max = 156.dp),
                    )
                }
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_right),
                    contentDescription = null,
                    tint = trailingColor.copy(alpha = trailingColor.alpha * 0.8f),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }

    when (rowContainer) {
        SettingsRowContainer.IN_GROUP -> {
            rowContent(
                Modifier
                    .fillMaxWidth()
                    .hapticClickable(
                        enabled = controlEnabled,
                        onClick = { if (actionGate != null) actionGate(onClick) else onClick() },
                    )
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            )
        }
        SettingsRowContainer.IN_CARD -> {
            rowContent(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .hapticClickable(
                        enabled = controlEnabled,
                        onClick = { if (actionGate != null) actionGate(onClick) else onClick() },
                    )
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 2.dp, vertical = 8.dp)
            )
        }
        SettingsRowContainer.STANDALONE -> {
            Surface(
                color = settingsGroupContainerColor(),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, settingsGroupBorderColor()),
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .hapticClickable(
                        enabled = controlEnabled,
                        onClick = { if (actionGate != null) actionGate(onClick) else onClick() },
                    ),
            ) {
                rowContent(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 54.dp)
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                )
            }
        }
    }
}


@Composable
internal fun SettingsDangerActionListItem(
    title: String,
    supportingText: String? = null,
    enabled: Boolean,
    onClick: () -> Unit,
    leadingIcon: ImageVector? = null,
) {
    val actionGate = LocalSettingsActionGate.current
    val controlEnabled = settingsControlEnabled(enabled)
    val contentAlpha = if (controlEnabled) 1f else 0.38f
    val errorColor = MaterialTheme.colorScheme.error.copy(alpha = contentAlpha)
    val supportingColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha)
    val rowContainer = LocalSettingsRowContainer.current

    val rowContent: @Composable (Modifier) -> Unit = { contentModifier ->
        Row(
            modifier = contentModifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = errorColor,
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
                    color = errorColor,
                )
                if (!supportingText.isNullOrEmpty()) {
                    Text(
                        text = supportingText,
                        style = MaterialTheme.typography.bodySmall,
                        color = supportingColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Icon(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                tint = errorColor.copy(alpha = errorColor.alpha * 0.85f),
                modifier = Modifier.size(18.dp),
            )
        }
    }

    when (rowContainer) {
        SettingsRowContainer.IN_GROUP -> {
            rowContent(
                Modifier
                    .fillMaxWidth()
                    .hapticClickable(
                        enabled = controlEnabled,
                        onClick = { if (actionGate != null) actionGate(onClick) else onClick() },
                    )
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            )
        }
        SettingsRowContainer.IN_CARD -> {
            rowContent(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .hapticClickable(
                        enabled = controlEnabled,
                        onClick = { if (actionGate != null) actionGate(onClick) else onClick() },
                    )
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 2.dp, vertical = 8.dp)
            )
        }
        SettingsRowContainer.STANDALONE -> {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.25f)),
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .hapticClickable(
                        enabled = controlEnabled,
                        onClick = { if (actionGate != null) actionGate(onClick) else onClick() },
                    ),
            ) {
                rowContent(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 54.dp)
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                )
            }
        }
    }
}


@Composable
internal fun SettingsRadioOptionRow(
    selected: Boolean,
    enabled: Boolean,
    text: String,
    onSelect: () -> Unit,
    description: String? = null,
    descriptionColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    val controlEnabled = settingsControlEnabled(enabled)
    val contentAlpha = if (controlEnabled) 1f else 0.38f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .hapticToggleable(
                value = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onValueChange = { onSelect() }
            )
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = text,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha),
            )
            description?.takeIf { it.isNotBlank() }?.let { value ->
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodySmall,
                    color = descriptionColor.copy(alpha = contentAlpha),
                )
            }
        }
        RadioButton(
            selected = selected,
            onClick = null,
            enabled = controlEnabled,
        )
    }
}


@Composable
internal fun <T> SettingsDropdownField(
    label: String,
    valueText: String,
    enabled: Boolean,
    supportingText: String? = null,
    supportingTextColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    options: List<T>,
    optionEnabled: (T) -> Boolean = { true },
    optionLabel: @Composable (T) -> String,
    optionDescription: (@Composable (T) -> String?)? = null,
    leadingIcon: ImageVector? = null,
    onOptionSelected: (T) -> Unit,
) {
    var showDialog by rememberSaveable(label) { mutableStateOf(false) }

    SettingsActionListItem(
        title = label,
        supportingText = supportingText,
        trailingText = valueText,
        supportingTextColor = supportingTextColor,
        leadingIcon = leadingIcon,
        enabled = enabled,
        onClick = { showDialog = true }
    )

    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text(label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    options.forEach { option ->
                        val optionIsEnabled = enabled && optionEnabled(option)
                        SettingsRadioOptionRow(
                            selected = valueText == optionLabel(option),
                            enabled = optionIsEnabled,
                            text = optionLabel(option),
                            description = optionDescription?.invoke(option),
                            onSelect = {
                                onOptionSelected(option)
                                showDialog = false
                            }
                        )
                    }
                    supportingText?.let { description ->
                        Text(
                            text = description,
                            color = supportingTextColor,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                HapticTextButton(onClick = { showDialog = false }) {
                    Text(stringResource(R.string.main_folder_dialog_confirm))
                }
            }
        )
    }
}


@Composable
internal fun HapticIconButton(
    onClick: () -> Unit,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val view = LocalView.current
    IconButton(
        onClick = {
            performTapHapticFeedback(view)
            onClick()
        },
        enabled = settingsControlEnabled(enabled),
        content = content
    )
}


@Composable
internal fun HapticTextButton(
    onClick: () -> Unit,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val view = LocalView.current
    TextButton(
        onClick = {
            performTapHapticFeedback(view)
            onClick()
        },
        enabled = settingsControlEnabled(enabled),
        content = content
    )
}


internal fun Modifier.hapticClickable(
    enabled: Boolean,
    onClick: () -> Unit,
): Modifier = composed {
    val view = LocalView.current
    clickable(
        enabled = settingsControlEnabled(enabled),
        onClick = {
            performTapHapticFeedback(view)
            onClick()
        }
    )
}


internal fun Modifier.hapticToggleable(
    value: Boolean,
    enabled: Boolean,
    role: Role? = null,
    onValueChange: (Boolean) -> Unit,
): Modifier = composed {
    val view = LocalView.current
    toggleable(
        value = value,
        enabled = settingsControlEnabled(enabled),
        role = role,
        onValueChange = { changed ->
            performTapHapticFeedback(view)
            onValueChange(changed)
        }
    )
}


internal fun performTapHapticFeedback(view: android.view.View) {
    performHapticFeedback(view, HapticFeedbackConstants.KEYBOARD_TAP)
}


internal fun performHapticFeedback(view: android.view.View, feedbackConstant: Int) {
    LauncherHaptics.perform(view, feedbackConstant)
}

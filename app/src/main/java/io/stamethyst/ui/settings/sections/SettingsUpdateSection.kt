package io.stamethyst.ui.settings.sections

import io.stamethyst.ui.settings.baidu.*
import io.stamethyst.ui.settings.common.*
import io.stamethyst.ui.settings.core.*
import io.stamethyst.ui.settings.files.*
import io.stamethyst.ui.settings.first_run.*
import io.stamethyst.ui.settings.mobileglues.*
import io.stamethyst.ui.settings.native_library.*
import io.stamethyst.ui.settings.services.*
import io.stamethyst.ui.settings.steamcloud.*

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.stamethyst.R
import io.stamethyst.backend.update.LauncherUpdateVersioning
import io.stamethyst.backend.update.UpdateSource
import io.stamethyst.config.LauncherIconMode
import io.stamethyst.ui.Icons
import io.stamethyst.ui.LauncherAlertDialog as AlertDialog
import io.stamethyst.ui.LauncherNavigationIcons
import io.stamethyst.ui.SimpleMarkdownCard
import io.stamethyst.ui.icon.Download
import io.stamethyst.ui.icon.Refresh


internal data class UpdateSettingsActions(
    val onAutoCheckUpdatesChanged: (Boolean) -> Unit,
    val onPreferredUpdateMirrorChanged: (UpdateSource) -> Unit,
    val onManualCheckUpdates: () -> Unit,
    val onShowUpdatePrompt: () -> Unit = {},
    val onOpenReleaseHistory: () -> Unit,
    val onDismissReleaseHistoryDialog: () -> Unit,
    val onCheckSlingBreakUpdates: () -> Unit = {},
    val onInstallSlingBreakUpdate: () -> Unit = {},
)

private enum class UpdateComponentState {
    AVAILABLE,
    LATEST,
    CHECKING,
    FAILED,
    UNCHECKED,
    UNINSTALLED,
}

private fun resolveLauncherComponentState(
    uiState: SettingsScreenViewModel.UiState,
): UpdateComponentState = when {
    uiState.updateCheckInProgress -> UpdateComponentState.CHECKING
    !uiState.updateLastErrorSummary.isNullOrBlank() -> UpdateComponentState.FAILED
    uiState.availableUpdatePromptState != null || uiState.updateHasStoredUpdateAvailable ->
        UpdateComponentState.AVAILABLE
    !uiState.updateLastCheckedAtText.isNullOrBlank() -> UpdateComponentState.LATEST
    else -> UpdateComponentState.UNCHECKED
}

private fun resolveLauncherRemoteTag(
    uiState: SettingsScreenViewModel.UiState,
): String? = uiState.availableUpdatePromptState?.latestVersion
    ?.takeIf { it.isNotBlank() }
    ?: uiState.updateLastKnownRemoteTag?.takeIf { it.isNotBlank() }

private fun resolveSlingBreakRemoteTag(
    uiState: SettingsScreenViewModel.UiState,
): String? = uiState.slingBreakUpdateRelease?.rawTagName
    ?.takeIf { it.isNotBlank() }
    ?: uiState.slingBreakLastKnownRemoteTag?.takeIf { it.isNotBlank() }

private fun hasSlingBreakUpdateAvailable(
    uiState: SettingsScreenViewModel.UiState,
): Boolean {
    if (uiState.slingBreakUpdateAvailable) return true
    if (!uiState.slingBreakLastErrorSummary.isNullOrBlank()) return false
    val installed = uiState.slingBreakInstalledVersion
    val storedRemote = uiState.slingBreakLastKnownRemoteTag ?: return false
    if (installed.isBlank()) return false
    return storedRemote != installed &&
        LauncherUpdateVersioning.isRemoteNewer(installed, storedRemote)
}

private fun resolveSlingBreakComponentState(
    uiState: SettingsScreenViewModel.UiState,
): UpdateComponentState = when {
    uiState.slingBreakUpdateChecking -> UpdateComponentState.CHECKING
    !uiState.slingBreakLastErrorSummary.isNullOrBlank() -> UpdateComponentState.FAILED
    hasSlingBreakUpdateAvailable(uiState) -> UpdateComponentState.AVAILABLE
    uiState.slingBreakInstalledVersion.isBlank() -> UpdateComponentState.UNINSTALLED
    !uiState.slingBreakLastCheckedAtText.isNullOrBlank() -> UpdateComponentState.LATEST
    else -> UpdateComponentState.UNCHECKED
}

private fun formatDisplayVersion(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    return if (trimmed.startsWith("v", ignoreCase = true)) trimmed else "v$trimmed"
}

@Composable
internal fun UpdateSectionHeaderBadge(
    uiState: SettingsScreenViewModel.UiState,
) {
    val launcherState = resolveLauncherComponentState(uiState)
    val godotState = resolveSlingBreakComponentState(uiState)
    val updateCount = (if (launcherState == UpdateComponentState.AVAILABLE) 1 else 0) +
        (if (godotState == UpdateComponentState.AVAILABLE) 1 else 0)
    val hasError = launcherState == UpdateComponentState.FAILED ||
        godotState == UpdateComponentState.FAILED
    val isChecking = launcherState == UpdateComponentState.CHECKING ||
        godotState == UpdateComponentState.CHECKING ||
        uiState.releaseHistoryLoading

    val (containerColor, contentColor, label) = when {
        updateCount > 0 -> Triple(
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
            stringResource(R.string.update_header_updates_available_count, updateCount),
        )
        hasError -> Triple(
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            stringResource(R.string.update_header_check_error),
        )
        isChecking -> Triple(
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
            stringResource(R.string.update_header_checking),
        )
        else -> Triple(
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
            formatDisplayVersion(uiState.currentVersionText),
        )
    }

    Surface(
        shape = RoundedCornerShape(percent = 50),
        color = containerColor,
        contentColor = contentColor,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
internal fun LauncherUpdateGroup(
    uiState: SettingsScreenViewModel.UiState,
    actions: UpdateSettingsActions,
) {
    UpdateSectionGroupedContent(
        uiState = uiState,
        actions = actions,
        groupTitle = stringResource(R.string.update_section_title),
        includePreferences = true,
    )
}

@Composable
internal fun SettingsUpdateSection(
    uiState: SettingsScreenViewModel.UiState,
    actions: UpdateSettingsActions,
    settingTitleResId: Int? = null,
) {
    if (settingTitleResId == R.string.update_auto_check_enabled) {
        SettingsAutoCheckUpdatesSetting(uiState, actions)
        return
    }
    UpdateSectionGroupedContent(
        uiState = uiState,
        actions = actions,
        groupTitle = null,
        includePreferences = settingTitleResId == null,
    )
}

@Composable
private fun UpdateSectionGroupedContent(
    uiState: SettingsScreenViewModel.UiState,
    actions: UpdateSettingsActions,
    groupTitle: String?,
    includePreferences: Boolean,
) {
    val controlsEnabled =
        !uiState.busy && !uiState.updateCheckInProgress && !uiState.releaseHistoryLoading
    val godotControlsEnabled =
        !uiState.busy && !uiState.slingBreakUpdateChecking && uiState.slingBreakDependencyProgress == null

    val launcherState = resolveLauncherComponentState(uiState)
    val launcherRemoteTag = resolveLauncherRemoteTag(uiState)
    val launcherRemoteFormatted = launcherRemoteTag?.let(::formatDisplayVersion)
    val godotState = resolveSlingBreakComponentState(uiState)
    val godotRemoteTag = resolveSlingBreakRemoteTag(uiState)
    val godotRemoteFormatted = godotRemoteTag?.let(::formatDisplayVersion)
    val godotCurrentLabel = uiState.slingBreakInstalledVersion
        .takeIf { it.isNotBlank() }
        ?.let(::formatDisplayVersion)
        ?: stringResource(R.string.godot_not_installed)

    var showGodotDetailDialog by remember { mutableStateOf(false) }
    var showGodotConfirmDialog by remember { mutableStateOf(false) }

    val appIconRes = when (uiState.launcherIconMode) {
        LauncherIconMode.AMETHYST -> R.mipmap.ic_launcher_amethyst
        LauncherIconMode.WATCHER -> R.mipmap.ic_launcher_watcher
    }

    SettingsGroup(
        title = groupTitle,
        topSpacing = if (groupTitle != null) 8.dp else 0.dp,
    ) {
        // 1. Launcher update hero row (uses actual app icon)
        item {
            LauncherUpdateHeroRow(
                appIconRes = appIconRes,
                componentState = launcherState,
                currentVersionText = formatDisplayVersion(uiState.currentVersionText),
                remoteVersionText = launcherRemoteFormatted,
                isChecking = uiState.updateCheckInProgress,
                lastCheckedAtText = uiState.updateLastCheckedAtText,
                errorSummary = uiState.updateLastErrorSummary,
                enabled = controlsEnabled,
                onCheckUpdates = actions.onManualCheckUpdates,
                onOpenUpdatePrompt = {
                    if (uiState.availableUpdatePromptState != null) {
                        actions.onShowUpdatePrompt()
                    } else {
                        actions.onManualCheckUpdates()
                    }
                },
            )
        }

        // 2. Godot minigame row
        item {
            GodotUpdateRow(
                componentState = godotState,
                currentVersionLabel = godotCurrentLabel,
                remoteVersionText = godotRemoteFormatted,
                isChecking = uiState.slingBreakUpdateChecking,
                enabled = godotControlsEnabled,
                onClick = { showGodotDetailDialog = true },
            )
        }

        // 3. Release history row
        item {
            SettingsGroupedRow(
                title = stringResource(R.string.update_action_history),
                leadingIcon = SettingsLauncherIcons.History,
                trailingContent = if (uiState.releaseHistoryLoading) {
                    {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                } else {
                    null
                },
                showChevron = !uiState.releaseHistoryLoading,
                enabled = controlsEnabled,
                onClick = actions.onOpenReleaseHistory,
            )
        }

        // 4 & 5. Auto check & Mirror source
        if (includePreferences) {
            item {
                SettingsAutoCheckUpdatesSetting(uiState, actions)
            }
            item {
                SettingsUpdateMirrorSetting(uiState, actions)
            }
        }
    }

    if (showGodotDetailDialog) {
        GodotUpdateDetailDialog(
            componentState = godotState,
            currentVersionLabel = godotCurrentLabel,
            remoteVersionText = godotRemoteFormatted,
            remoteRawTag = godotRemoteTag,
            lastCheckedAtText = uiState.slingBreakLastCheckedAtText,
            metadataSourceText = uiState.slingBreakLastMetadataSourceDisplayName,
            errorSummary = uiState.slingBreakLastErrorSummary,
            isChecking = uiState.slingBreakUpdateChecking,
            enabled = godotControlsEnabled,
            onCheckUpdates = actions.onCheckSlingBreakUpdates,
            onRequestInstall = {
                showGodotDetailDialog = false
                showGodotConfirmDialog = true
            },
            onDismiss = { showGodotDetailDialog = false },
        )
    }

    if (showGodotConfirmDialog) {
        val confirmTag = godotRemoteTag ?: godotRemoteFormatted.orEmpty()
        AlertDialog(
            onDismissRequest = { showGodotConfirmDialog = false },
            title = { Text(stringResource(R.string.godot_install_version, confirmTag)) },
            text = { Text(stringResource(R.string.godot_update_confirmation)) },
            confirmButton = {
                HapticTextButton(
                    onClick = {
                        showGodotConfirmDialog = false
                        actions.onInstallSlingBreakUpdate()
                    }
                ) {
                    Text(stringResource(R.string.settings_sling_break_download_yes))
                }
            },
            dismissButton = {
                HapticTextButton(onClick = { showGodotConfirmDialog = false }) {
                    Text(stringResource(R.string.common_action_close))
                }
            },
        )
    }

    uiState.releaseHistoryDialogState?.let { dialogState ->
        AlertDialog(
            scrollableText = false,
            onDismissRequest = actions.onDismissReleaseHistoryDialog,
            title = { Text(stringResource(R.string.update_history_dialog_title)) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = stringResource(
                            R.string.update_history_dialog_source,
                            dialogState.metadataSourceDisplayName
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (dialogState.entries.isEmpty()) {
                        Text(
                            text = stringResource(R.string.update_history_dialog_empty),
                            style = MaterialTheme.typography.bodySmall
                        )
                    } else {
                        dialogState.entries.forEach { entry ->
                            UpdateHistoryEntryCard(entry = entry)
                        }
                    }
                }
            },
            confirmButton = {
                HapticTextButton(onClick = actions.onDismissReleaseHistoryDialog) {
                    Text(stringResource(R.string.common_action_close))
                }
            }
        )
    }
}

@Composable
private fun LauncherUpdateHeroRow(
    appIconRes: Int,
    componentState: UpdateComponentState,
    currentVersionText: String,
    remoteVersionText: String?,
    isChecking: Boolean,
    lastCheckedAtText: String?,
    errorSummary: String?,
    enabled: Boolean,
    onCheckUpdates: () -> Unit,
    onOpenUpdatePrompt: () -> Unit,
) {
    val view = LocalView.current
    val actionGate = LocalSettingsActionGate.current
    val controlEnabled = settingsControlEnabled(enabled)
    val contentAlpha = if (controlEnabled) 1f else 0.38f
    val colorScheme = MaterialTheme.colorScheme
    val isUpdateAvailable = componentState == UpdateComponentState.AVAILABLE && !isChecking

    val onRowClick = if (isUpdateAvailable) onOpenUpdatePrompt else onCheckUpdates

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .hapticClickable(
                enabled = controlEnabled,
                onClick = { if (actionGate != null) actionGate(onRowClick) else onRowClick() },
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Image(
                painter = painterResource(appIconRes),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(11.dp)),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.update_component_launcher_title),
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = colorScheme.onSurface.copy(alpha = contentAlpha),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    UpdateStatusPill(state = componentState)
                }

                val subtitle = buildAnnotatedString {
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) {
                        append(currentVersionText)
                    }
                    when {
                        isUpdateAvailable && !remoteVersionText.isNullOrBlank() -> {
                            append(" → ")
                            withStyle(
                                SpanStyle(
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colorScheme.primary.copy(alpha = contentAlpha),
                                )
                            ) {
                                append(remoteVersionText)
                            }
                        }
                        isChecking -> {
                            append(" · ")
                            append(stringResource(R.string.update_status_badge_checking))
                        }
                        !lastCheckedAtText.isNullOrBlank() -> {
                            append(" · ")
                            append(stringResource(R.string.update_last_checked_short, lastCheckedAtText))
                        }
                        componentState == UpdateComponentState.FAILED -> {
                            append(" · ")
                            append(stringResource(R.string.update_status_result_failed))
                        }
                        else -> {
                            append(" · ")
                            append(stringResource(R.string.update_status_badge_unchecked))
                        }
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Surface(
                onClick = {
                    performTapHapticFeedback(view)
                    if (actionGate != null) actionGate(onCheckUpdates) else onCheckUpdates()
                },
                enabled = controlEnabled,
                shape = CircleShape,
                color = colorScheme.secondaryContainer,
                contentColor = colorScheme.onSecondaryContainer.copy(alpha = contentAlpha),
                modifier = Modifier.size(36.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (isChecking) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = LocalContentColor.current,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Refresh,
                            contentDescription = stringResource(R.string.update_action_recheck),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }

        if (isUpdateAvailable) {
            Button(
                onClick = {
                    performTapHapticFeedback(view)
                    if (actionGate != null) actionGate(onOpenUpdatePrompt) else onOpenUpdatePrompt()
                },
                enabled = controlEnabled,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 68.dp, end = 16.dp, bottom = 12.dp)
                    .heightIn(min = 38.dp),
            ) {
                Icon(
                    imageVector = Icons.Download,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.update_action_view_and_update),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else if (componentState == UpdateComponentState.FAILED &&
            !errorSummary.isNullOrBlank() &&
            !isChecking
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                shape = RoundedCornerShape(10.dp),
                color = colorScheme.errorContainer.copy(alpha = 0.72f),
            ) {
                SelectionContainer {
                    Text(
                        text = errorSummary,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                        ),
                        color = colorScheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun GodotUpdateRow(
    componentState: UpdateComponentState,
    currentVersionLabel: String,
    remoteVersionText: String?,
    isChecking: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val subtitle = when {
        componentState == UpdateComponentState.AVAILABLE && !remoteVersionText.isNullOrBlank() ->
            "$currentVersionLabel → $remoteVersionText"
        componentState == UpdateComponentState.CHECKING ->
            "$currentVersionLabel · ${stringResource(R.string.update_status_badge_checking)}"
        componentState == UpdateComponentState.FAILED ->
            "$currentVersionLabel · ${stringResource(R.string.update_status_result_failed)}"
        componentState == UpdateComponentState.UNINSTALLED ->
            currentVersionLabel
        componentState == UpdateComponentState.LATEST ->
            "$currentVersionLabel · ${stringResource(R.string.update_status_badge_latest)}"
        else ->
            "$currentVersionLabel · ${stringResource(R.string.update_status_badge_unchecked)}"
    }

    val showStatusBadge =
        componentState == UpdateComponentState.AVAILABLE ||
            componentState == UpdateComponentState.FAILED

    SettingsGroupedRow(
        title = stringResource(R.string.godot_settings_title),
        subtitle = subtitle,
        subtitleColor = if (componentState == UpdateComponentState.AVAILABLE) {
            MaterialTheme.colorScheme.primary
        } else {
            null
        },
        leadingIcon = LauncherNavigationIcons.Game,
        trailingContent = when {
            isChecking -> {
                {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                    )
                }
            }
            showStatusBadge -> {
                { UpdateStatusPill(state = componentState) }
            }
            else -> null
        },
        showChevron = !isChecking,
        enabled = enabled,
        onClick = onClick,
    )
}

@Composable
private fun GodotUpdateDetailDialog(
    componentState: UpdateComponentState,
    currentVersionLabel: String,
    remoteVersionText: String?,
    remoteRawTag: String?,
    lastCheckedAtText: String?,
    metadataSourceText: String?,
    errorSummary: String?,
    isChecking: Boolean,
    enabled: Boolean,
    onCheckUpdates: () -> Unit,
    onRequestInstall: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val view = LocalView.current
    val controlEnabled = settingsControlEnabled(enabled) && !isChecking
    val canInstall =
        componentState == UpdateComponentState.AVAILABLE &&
            !isChecking &&
            !remoteVersionText.isNullOrBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.godot_settings_title),
                    modifier = Modifier.weight(1f, fill = false),
                )
                UpdateStatusPill(state = componentState)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (componentState == UpdateComponentState.UNINSTALLED) {
                        currentVersionLabel
                    } else {
                        stringResource(R.string.update_current_version, currentVersionLabel)
                    },
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = FontFamily.Monospace,
                    ),
                )
                if (!lastCheckedAtText.isNullOrBlank()) {
                    val meta = buildString {
                        append(stringResource(R.string.update_last_checked_short, lastCheckedAtText))
                        if (!metadataSourceText.isNullOrBlank()) {
                            append(" · ")
                            append(metadataSourceText)
                        }
                    }
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        text = stringResource(R.string.update_not_checked_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant,
                    )
                }
                if (componentState == UpdateComponentState.FAILED &&
                    !errorSummary.isNullOrBlank() &&
                    !isChecking
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = colorScheme.errorContainer.copy(alpha = 0.72f),
                    ) {
                        SelectionContainer {
                            Text(
                                text = errorSummary,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                ),
                                color = colorScheme.onErrorContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
                if (canInstall) {
                    val installTag = remoteRawTag ?: remoteVersionText.orEmpty()
                    Button(
                        onClick = {
                            performTapHapticFeedback(view)
                            onRequestInstall()
                        },
                        enabled = controlEnabled,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = Icons.Download,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(R.string.godot_install_version, installTag))
                    }
                }
                FilledTonalButton(
                    onClick = {
                        performTapHapticFeedback(view)
                        onCheckUpdates()
                    },
                    enabled = controlEnabled,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = colorScheme.secondaryContainer,
                        contentColor = colorScheme.onSecondaryContainer,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (isChecking) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = LocalContentColor.current,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isChecking) {
                            stringResource(R.string.update_manual_check_running)
                        } else {
                            stringResource(R.string.godot_check_updates)
                        },
                    )
                }
            }
        },
        confirmButton = {
            HapticTextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_action_close))
            }
        },
    )
}

@Composable
private fun UpdateStatusPill(state: UpdateComponentState) {
    val colorScheme = MaterialTheme.colorScheme
    val isLight = colorScheme.background.luminance() > 0.5f
    val (containerColor, contentColor, label) = when (state) {
        UpdateComponentState.AVAILABLE -> Triple(
            colorScheme.primaryContainer,
            colorScheme.onPrimaryContainer,
            stringResource(R.string.update_status_result_available),
        )
        UpdateComponentState.LATEST -> Triple(
            if (isLight) Color(0xFFD4EDDA) else Color(0xFF1E3A2A),
            if (isLight) Color(0xFF1E5631) else Color(0xFF9BE2B0),
            stringResource(R.string.update_status_badge_latest),
        )
        UpdateComponentState.CHECKING -> Triple(
            colorScheme.secondaryContainer,
            colorScheme.onSecondaryContainer,
            stringResource(R.string.update_status_badge_checking),
        )
        UpdateComponentState.FAILED -> Triple(
            colorScheme.errorContainer,
            colorScheme.onErrorContainer,
            stringResource(R.string.update_status_result_failed),
        )
        UpdateComponentState.UNINSTALLED -> Triple(
            colorScheme.surfaceContainerHighest,
            colorScheme.onSurfaceVariant,
            stringResource(R.string.godot_not_installed),
        )
        UpdateComponentState.UNCHECKED -> Triple(
            colorScheme.surfaceContainerHighest,
            colorScheme.onSurfaceVariant,
            stringResource(R.string.update_status_badge_unchecked),
        )
    }

    Surface(
        shape = RoundedCornerShape(percent = 50),
        color = containerColor,
        contentColor = contentColor,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.SemiBold,
            ),
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun SettingsAutoCheckUpdatesSetting(
    uiState: SettingsScreenViewModel.UiState,
    actions: UpdateSettingsActions,
) {
    SettingsGroupedSwitchRow(
        spec = SettingsSwitchSpec(
            checked = uiState.autoCheckUpdatesEnabled,
            enabled = !uiState.busy,
            title = stringResource(R.string.update_auto_check_enabled),
            onCheckedChange = actions.onAutoCheckUpdatesChanged,
        ),
        leadingIcon = SettingsLauncherIcons.AutoCheckUpdates,
    )
}

@Composable
internal fun UpdateHistoryEntryCard(
    entry: SettingsScreenViewModel.UpdateHistoryEntryState,
) {
    SettingsGroupSurface {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.update_history_dialog_entry_title, entry.version),
                style = MaterialTheme.typography.titleSmall
            )
            Text(
                text = stringResource(
                    R.string.update_history_dialog_published_at,
                    entry.publishedAtText
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SimpleMarkdownCard(
                title = stringResource(R.string.update_dialog_notes_title),
                markdown = entry.notesText
            )
        }
    }
}

@Composable
internal fun SettingsUpdateMirrorSetting(
    uiState: SettingsScreenViewModel.UiState,
    actions: UpdateSettingsActions,
) {
    SettingsGroupedChoiceRow(
        spec = SettingsChoiceSpec(
            title = stringResource(R.string.update_mirror_title),
            valueText = uiState.preferredUpdateMirror.displayName,
            enabled = !uiState.busy && !uiState.updateCheckInProgress && !uiState.releaseHistoryLoading,
            selectedValue = uiState.preferredUpdateMirror,
            options = uiState.availableUpdateMirrors,
            optionLabel = { source -> source.displayName },
            onOptionSelected = actions.onPreferredUpdateMirrorChanged,
            description = stringResource(R.string.update_mirror_short_desc),
            dialogDescription = stringResource(R.string.update_mirror_desc),
        ),
        leadingIcon = SettingsLauncherIcons.Mirror,
    )
}

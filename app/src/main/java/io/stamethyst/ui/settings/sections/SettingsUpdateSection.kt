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

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import io.stamethyst.ui.main.RendererIcons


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
internal fun SettingsUpdateSection(
    uiState: SettingsScreenViewModel.UiState,
    actions: UpdateSettingsActions,
    settingTitleResId: Int? = null,
) {
    if (settingTitleResId == R.string.update_auto_check_enabled) {
        SettingsAutoCheckUpdatesSetting(uiState, actions)
        return
    }
    val controlsEnabled =
        !uiState.busy && !uiState.updateCheckInProgress && !uiState.releaseHistoryLoading
    val godotControlsEnabled =
        !uiState.busy && !uiState.slingBreakUpdateChecking && uiState.slingBreakDependencyProgress == null

    val launcherState = resolveLauncherComponentState(uiState)
    val launcherRemoteTag = resolveLauncherRemoteTag(uiState)
    val godotState = resolveSlingBreakComponentState(uiState)
    val godotRemoteTag = resolveSlingBreakRemoteTag(uiState)
    val godotRemoteFormatted = godotRemoteTag?.let(::formatDisplayVersion)

    var showGodotConfirmDialog by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // 1. Launcher update card
        val appIconRes = when (uiState.launcherIconMode) {
            LauncherIconMode.AMETHYST -> R.mipmap.ic_launcher_amethyst
            LauncherIconMode.WATCHER -> R.mipmap.ic_launcher_watcher
        }
        UpdateComponentCard(
            title = stringResource(R.string.update_component_launcher_title),
            componentState = launcherState,
            currentVersionText = formatDisplayVersion(uiState.currentVersionText),
            remoteVersionText = launcherRemoteTag?.let(::formatDisplayVersion),
            isChecking = uiState.updateCheckInProgress,
            lastCheckedAtText = uiState.updateLastCheckedAtText,
            metadataSourceText = uiState.updateLastMetadataSourceDisplayName,
            errorSummary = uiState.updateLastErrorSummary,
            icon = {
                Image(
                    painter = painterResource(appIconRes),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp)),
                )
            },
            actions = {
                if (launcherState == UpdateComponentState.AVAILABLE && !uiState.updateCheckInProgress) {
                    UpdateCardPrimaryButton(
                        text = stringResource(R.string.update_action_view_and_update),
                        enabled = controlsEnabled,
                        onClick = {
                            if (uiState.availableUpdatePromptState != null) {
                                actions.onShowUpdatePrompt()
                            } else {
                                actions.onManualCheckUpdates()
                            }
                        },
                        modifier = Modifier.weight(1.3f),
                        icon = {
                            Icon(
                                imageVector = Icons.Download,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                    )
                    UpdateCardSubtleButton(
                        text = stringResource(
                            if (uiState.releaseHistoryLoading) {
                                R.string.update_header_checking
                            } else {
                                R.string.update_action_history_short
                            }
                        ),
                        enabled = controlsEnabled,
                        loading = uiState.releaseHistoryLoading,
                        onClick = actions.onOpenReleaseHistory,
                        modifier = Modifier.weight(0.85f),
                        icon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_settings_update),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                    )
                    UpdateCardIconActionButton(
                        enabled = controlsEnabled,
                        onClick = actions.onManualCheckUpdates,
                        icon = {
                            Icon(
                                imageVector = Icons.Refresh,
                                contentDescription = stringResource(R.string.update_action_recheck),
                                modifier = Modifier.size(20.dp),
                            )
                        },
                    )
                } else {
                    UpdateCardTonalButton(
                        text = stringResource(
                            when {
                                uiState.updateCheckInProgress -> R.string.update_manual_check_running
                                launcherState == UpdateComponentState.FAILED -> R.string.update_action_retry
                                else -> R.string.update_action_check
                            }
                        ),
                        enabled = controlsEnabled,
                        loading = uiState.updateCheckInProgress,
                        onClick = actions.onManualCheckUpdates,
                        modifier = Modifier.weight(1.1f),
                        icon = {
                            Icon(
                                imageVector = Icons.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                    )
                    UpdateCardSubtleButton(
                        text = stringResource(
                            if (uiState.releaseHistoryLoading) {
                                R.string.update_history_loading
                            } else {
                                R.string.update_action_history
                            }
                        ),
                        enabled = controlsEnabled,
                        loading = uiState.releaseHistoryLoading,
                        onClick = actions.onOpenReleaseHistory,
                        modifier = Modifier.weight(1f),
                        icon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_settings_update),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                    )
                }
            },
        )

        // 2. Godot minigame update card (unified visual anatomy with launcher card)
        val godotCurrentLabel = uiState.slingBreakInstalledVersion
            .takeIf { it.isNotBlank() }
            ?.let(::formatDisplayVersion)
            ?: stringResource(R.string.godot_not_installed)

        UpdateComponentCard(
            title = stringResource(R.string.godot_settings_title),
            componentState = godotState,
            currentVersionText = godotCurrentLabel,
            remoteVersionText = godotRemoteFormatted,
            isChecking = uiState.slingBreakUpdateChecking,
            lastCheckedAtText = uiState.slingBreakLastCheckedAtText,
            metadataSourceText = uiState.slingBreakLastMetadataSourceDisplayName,
            errorSummary = uiState.slingBreakLastErrorSummary,
            icon = {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = LauncherNavigationIcons.Game,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(24.dp),
                    )
                }
            },
            actions = {
                if (godotState == UpdateComponentState.AVAILABLE &&
                    !uiState.slingBreakUpdateChecking &&
                    !godotRemoteFormatted.isNullOrBlank()
                ) {
                    UpdateCardPrimaryButton(
                        text = stringResource(
                            R.string.update_action_download_and_update,
                            godotRemoteFormatted,
                        ),
                        enabled = godotControlsEnabled,
                        onClick = { showGodotConfirmDialog = true },
                        modifier = Modifier.weight(1f),
                        icon = {
                            Icon(
                                imageVector = Icons.Download,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                    )
                    UpdateCardIconActionButton(
                        enabled = godotControlsEnabled,
                        onClick = actions.onCheckSlingBreakUpdates,
                        icon = {
                            Icon(
                                imageVector = Icons.Refresh,
                                contentDescription = stringResource(R.string.update_action_recheck),
                                modifier = Modifier.size(20.dp),
                            )
                        },
                    )
                } else {
                    UpdateCardTonalButton(
                        text = stringResource(
                            when {
                                uiState.slingBreakUpdateChecking -> R.string.update_manual_check_running
                                godotState == UpdateComponentState.FAILED -> R.string.update_action_retry
                                else -> R.string.update_action_check
                            }
                        ),
                        enabled = godotControlsEnabled,
                        loading = uiState.slingBreakUpdateChecking,
                        onClick = actions.onCheckSlingBreakUpdates,
                        modifier = Modifier.weight(1f),
                        icon = {
                            Icon(
                                imageVector = Icons.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                    )
                }
            },
        )

        // 3. Standard settings options (matching other settings items)
        if (settingTitleResId == null) {
            SettingsAutoCheckUpdatesSetting(uiState, actions)
            SettingsUpdateMirrorSetting(uiState, actions)
        }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UpdateComponentCard(
    title: String,
    componentState: UpdateComponentState,
    currentVersionText: String,
    remoteVersionText: String?,
    isChecking: Boolean,
    lastCheckedAtText: String?,
    metadataSourceText: String?,
    errorSummary: String?,
    icon: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val containerColor = when {
        isChecking -> colorScheme.surfaceContainerHigh
        componentState == UpdateComponentState.AVAILABLE ->
            lerp(colorScheme.surfaceContainerHigh, colorScheme.primaryContainer, 0.34f)
        componentState == UpdateComponentState.FAILED ->
            lerp(colorScheme.surfaceContainerHigh, colorScheme.errorContainer, 0.24f)
        else -> colorScheme.surfaceContainerHigh
    }
    val borderStroke = when {
        isChecking -> null
        componentState == UpdateComponentState.AVAILABLE ->
            BorderStroke(1.dp, colorScheme.primary.copy(alpha = 0.42f))
        componentState == UpdateComponentState.FAILED ->
            BorderStroke(1.dp, colorScheme.error.copy(alpha = 0.36f))
        else -> null
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(2.dp, RoundedCornerShape(12.dp), clip = false),
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        border = borderStroke,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                icon()
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        UpdateStatusPill(state = componentState)
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val showVersionArrow =
                            componentState == UpdateComponentState.AVAILABLE &&
                                !isChecking &&
                                !remoteVersionText.isNullOrBlank()
                        if (showVersionArrow) {
                            Text(
                                text = currentVersionText,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontFamily = FontFamily.Monospace,
                                ),
                                color = colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Icon(
                                imageVector = RendererIcons.Arrow,
                                contentDescription = null,
                                tint = colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = remoteVersionText,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else {
                            Text(
                                text = if (componentState == UpdateComponentState.UNINSTALLED) {
                                    currentVersionText
                                } else {
                                    stringResource(R.string.update_current_version, currentVersionText)
                                },
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontFamily = FontFamily.Monospace,
                                ),
                                color = colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            // Metadata strip (Last checked time + source, unified across both components)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = colorScheme.surfaceContainerLow.copy(alpha = 0.78f),
            ) {
                if (!lastCheckedAtText.isNullOrBlank()) {
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = RendererIcons.Clock,
                                contentDescription = null,
                                tint = colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = stringResource(R.string.update_last_checked_short, lastCheckedAtText),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colorScheme.onSurfaceVariant,
                            )
                        }
                        if (!metadataSourceText.isNullOrBlank()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = RendererIcons.Network,
                                    contentDescription = null,
                                    tint = colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = metadataSourceText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                } else {
                    Text(
                        text = stringResource(R.string.update_not_checked_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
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
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = actions,
            )
        }
    }
}

@Composable
private fun UpdateStatusPill(state: UpdateComponentState) {
    val colorScheme = MaterialTheme.colorScheme
    val (containerColor, contentColor, label) = when (state) {
        UpdateComponentState.AVAILABLE -> Triple(
            colorScheme.primary,
            colorScheme.onPrimary,
            stringResource(R.string.update_status_result_available),
        )
        UpdateComponentState.LATEST -> Triple(
            colorScheme.secondaryContainer.copy(alpha = 0.88f),
            colorScheme.onSecondaryContainer,
            stringResource(R.string.update_status_badge_latest),
        )
        UpdateComponentState.CHECKING -> Triple(
            colorScheme.primaryContainer,
            colorScheme.onPrimaryContainer,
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
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(contentColor),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun UpdateCardPrimaryButton(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
    icon: (@Composable () -> Unit)? = null,
) {
    val view = LocalView.current
    val actionGate = LocalSettingsActionGate.current
    val controlEnabled = settingsControlEnabled(enabled) && !loading
    val disabledAlpha = if (loading) 0.78f else 0.38f
    Button(
        onClick = {
            performTapHapticFeedback(view)
            if (actionGate != null) actionGate(onClick) else onClick()
        },
        enabled = controlEnabled,
        colors = ButtonDefaults.buttonColors(
            disabledContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = disabledAlpha),
            disabledContentColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = disabledAlpha),
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        modifier = modifier.heightIn(min = 42.dp),
    ) {
        UpdateCardButtonContent(text = text, loading = loading, icon = icon)
    }
}

@Composable
private fun UpdateCardTonalButton(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
    icon: (@Composable () -> Unit)? = null,
) {
    val view = LocalView.current
    val actionGate = LocalSettingsActionGate.current
    val controlEnabled = settingsControlEnabled(enabled) && !loading
    val disabledAlpha = if (loading) 0.78f else 0.38f
    FilledTonalButton(
        onClick = {
            performTapHapticFeedback(view)
            if (actionGate != null) actionGate(onClick) else onClick()
        },
        enabled = controlEnabled,
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            disabledContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = disabledAlpha),
            disabledContentColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = disabledAlpha),
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        modifier = modifier.heightIn(min = 42.dp),
    ) {
        UpdateCardButtonContent(text = text, loading = loading, icon = icon)
    }
}

@Composable
private fun UpdateCardSubtleButton(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
    icon: (@Composable () -> Unit)? = null,
) {
    val view = LocalView.current
    val actionGate = LocalSettingsActionGate.current
    val controlEnabled = settingsControlEnabled(enabled) && !loading
    val disabledAlpha = if (loading) 0.78f else 0.38f
    OutlinedButton(
        onClick = {
            performTapHapticFeedback(view)
            if (actionGate != null) actionGate(onClick) else onClick()
        },
        enabled = controlEnabled,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (controlEnabled || loading) 0.9f else 0.4f),
        ),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = MaterialTheme.colorScheme.onSurface,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = disabledAlpha),
            disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = disabledAlpha),
        ),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        modifier = modifier.heightIn(min = 42.dp),
    ) {
        UpdateCardButtonContent(text = text, loading = loading, icon = icon)
    }
}

@Composable
private fun RowScope.UpdateCardButtonContent(
    text: String,
    loading: Boolean,
    icon: (@Composable () -> Unit)?,
) {
    if (loading) {
        CircularProgressIndicator(
            modifier = Modifier.size(18.dp),
            strokeWidth = 2.2.dp,
            color = LocalContentColor.current,
        )
        Spacer(modifier = Modifier.width(8.dp))
    } else if (icon != null) {
        icon()
        Spacer(modifier = Modifier.width(8.dp))
    }
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun UpdateCardIconActionButton(
    enabled: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    val view = LocalView.current
    val actionGate = LocalSettingsActionGate.current
    val controlEnabled = settingsControlEnabled(enabled)
    Surface(
        onClick = {
            performTapHapticFeedback(view)
            if (actionGate != null) actionGate(onClick) else onClick()
        },
        enabled = controlEnabled,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(
            alpha = if (controlEnabled) 1f else 0.38f,
        ),
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (controlEnabled) 0.9f else 0.4f),
        ),
        modifier = Modifier.size(42.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            icon()
        }
    }
}


@Composable
private fun SettingsAutoCheckUpdatesSetting(
    uiState: SettingsScreenViewModel.UiState,
    actions: UpdateSettingsActions,
) {
    SettingsSwitchItem(
        SettingsSwitchSpec(
            checked = uiState.autoCheckUpdatesEnabled,
            enabled = !uiState.busy,
            title = stringResource(R.string.update_auto_check_enabled),
            onCheckedChange = actions.onAutoCheckUpdatesChanged,
        )
    )
}

@Composable
internal fun UpdateHistoryEntryCard(
    entry: SettingsScreenViewModel.UpdateHistoryEntryState,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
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
                style = MaterialTheme.typography.bodySmall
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
    SettingsChoiceDialogItem(
        SettingsChoiceSpec(
            title = stringResource(R.string.update_mirror_title),
            valueText = uiState.preferredUpdateMirror.displayName,
            enabled = !uiState.busy && !uiState.updateCheckInProgress && !uiState.releaseHistoryLoading,
            selectedValue = uiState.preferredUpdateMirror,
            options = uiState.availableUpdateMirrors,
            optionLabel = { source -> source.displayName },
            onOptionSelected = actions.onPreferredUpdateMirrorChanged,
            description = stringResource(R.string.update_mirror_desc),
            dialogDescription = stringResource(R.string.update_mirror_desc),
        )
    )
}

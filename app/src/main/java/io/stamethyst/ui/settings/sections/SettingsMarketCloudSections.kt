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

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import io.stamethyst.ui.LauncherAlertDialog as AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.stamethyst.R
import io.stamethyst.backend.easytier.EasyTierNetworkMode
import io.stamethyst.backend.steamcloud.SteamCloudAvatarCacheStore
import io.stamethyst.backend.steamcloud.SteamCloudConflict
import io.stamethyst.backend.steamcloud.SteamCloudConflictKind
import io.stamethyst.backend.steamcloud.SteamCloudManifestEntry
import io.stamethyst.backend.steamcloud.SteamCloudRemoteOnlyChange
import io.stamethyst.backend.steamcloud.SteamCloudRemoteOnlyChangeKind
import io.stamethyst.backend.steamcloud.SteamCloudUploadCandidate
import io.stamethyst.backend.steamcloud.SteamCloudUploadCandidateKind
import io.stamethyst.backend.workshop.SteamLanguagePreference
import io.stamethyst.backend.workshop.WorkshopBrowseSort
import io.stamethyst.config.SteamCloudSaveMode
import io.stamethyst.config.RichPresenceDisplayPreferences
import io.stamethyst.config.RichPresencePrefix
import io.stamethyst.ui.preferences.LauncherPreferences
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext


internal data class SteamCloudSettingsActions(
    val onOpenSteamCloudLogin: () -> Unit,
    val onSteamCloudWattAccelerationChanged: (Boolean) -> Unit,
    val onSteamCloudAutoLaunchAfterSyncChanged: (Boolean) -> Unit,
    val onSteamCloudSyncDisabledChanged: (Boolean) -> Unit,
    val onSteamGamePresenceChanged: (Boolean) -> Unit,
    val onRichPresenceDisplayPreferencesChanged: (RichPresenceDisplayPreferences) -> Unit,
    val onSteamAchievementSyncChanged: (Boolean) -> Unit,
    val onAchievementUnlockNotificationChanged: (Boolean) -> Unit,
    val onSteamLeaderboardUploadChanged: (Boolean) -> Unit,
    val onOpenSteamCloudSaveSettings: () -> Unit,
    val onClearSteamCloudCredentials: () -> Unit,
    val onClearSteamCloudNetworkCache: () -> Unit,
)


internal data class MarketSettingsActions(
    val onWorkshopMaxConcurrentDownloadsChanged: (Int) -> Unit,
    val onWorkshopDownloadThreadsChanged: (Int) -> Unit,
    val onWorkshopWattAccelerationChanged: (Boolean) -> Unit,
    val onWorkshopSteamLanguageChanged: (SteamLanguagePreference) -> Unit,
    val onWorkshopDefaultSortChanged: (WorkshopBrowseSort) -> Unit,
    val onWorkshopAutoImportChanged: (Boolean) -> Unit,
    val onOpenBaiduTranslationCredentials: () -> Unit,
)


@Composable
internal fun SettingsEasyTierSection(
    uiState: SettingsScreenViewModel.UiState,
) = SettingsDependencyContent(uiState, SettingsLoadDomain.EASYTIER) {
    val settings = uiState.easyTierSettings
    val statusText = when {
        settings.canConnect -> stringResource(R.string.settings_easytier_status_ready)
        else -> stringResource(R.string.settings_easytier_status_config_missing)
    }
    val sharedNetworkText = if (settings.allowSharedCommunityNetwork) {
        stringResource(R.string.settings_easytier_shared_network_allowed)
    } else {
        stringResource(R.string.settings_easytier_shared_network_blocked)
    }
    val missingValueText = stringResource(R.string.settings_easytier_value_missing)

    Text(
        text = stringResource(R.string.settings_easytier_intro),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(modifier = Modifier.size(8.dp))
    EasyTierSettingsInfoCard(
        title = stringResource(R.string.settings_easytier_status_title),
        value = statusText,
    )
    EasyTierSettingsInfoCard(
        title = stringResource(R.string.settings_easytier_mode_title),
        value = easyTierSettingsModeLabel(settings.defaultMode),
    )
    EasyTierSettingsInfoCard(
        title = stringResource(R.string.settings_easytier_shared_network_title),
        value = sharedNetworkText,
    )
    EasyTierSettingsInfoCard(
        title = stringResource(R.string.settings_easytier_entry_node_title),
        value = settings.entryNodeUrl.ifBlank { missingValueText },
    )
    EasyTierSettingsInfoCard(
        title = stringResource(R.string.settings_easytier_room_api_title),
        value = settings.roomApiBaseUrl.ifBlank { missingValueText },
    )
    EasyTierSettingsInfoCard(
        title = stringResource(R.string.settings_easytier_config_server_title),
        value = settings.configServerUrl.ifBlank { missingValueText },
    )
    EasyTierSettingsInfoCard(
        title = stringResource(R.string.settings_easytier_polling_title),
        value = stringResource(
            R.string.settings_easytier_polling_summary,
            settings.connectTimeoutSeconds,
            settings.statusPollIntervalSeconds,
        ),
    )
    Text(
        text = stringResource(R.string.settings_easytier_vpn_notice),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}


@Composable
private fun EasyTierSettingsInfoCard(
    title: String,
    value: String,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, settingsGroupBorderColor()),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SelectionContainer {
                Text(
                    text = value.takeIf { settingsControlEnabled() }.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}


@Composable
private fun easyTierSettingsModeLabel(mode: EasyTierNetworkMode): String {
    return when (mode) {
        EasyTierNetworkMode.Room -> stringResource(R.string.main_easytier_mode_room)
        EasyTierNetworkMode.Community -> stringResource(R.string.main_easytier_mode_community)
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsSteamCloudSection(
    uiState: SettingsScreenViewModel.UiState,
    actions: SteamCloudSettingsActions,
    settingTitleResId: Int? = null,
    groupTitle: String? = null,
    trailingHeader: (@Composable () -> Unit)? = null,
) {
    val currentSaveModeText = steamCloudSaveModeDisplayName(uiState.steamCloudSaveMode)

    if (settingTitleResId == null) {
        SettingsGroup(
            title = groupTitle,
            dividerStartIndent = 50.dp,
            trailingAction = trailingHeader,
        ) {
            item {
                Text(
                    text = stringResource(R.string.settings_steam_cloud_intro),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
            item {
                SettingsDependencyContent(uiState, SettingsLoadDomain.STEAM_SAVES) {
                    SettingsActionListItem(
                        title = stringResource(R.string.settings_steam_cloud_save_settings_title),
                        trailingText = currentSaveModeText,
                        leadingIcon = SettingsLauncherIcons.Cloud,
                        enabled = !uiState.busy,
                        onClick = actions.onOpenSteamCloudSaveSettings,
                    )
                }
            }
            item {
                SettingsSwitchItem(
                    SettingsSwitchSpec(
                        checked = uiState.steamCloudSyncDisabled,
                        enabled = !uiState.busy,
                        title = stringResource(R.string.settings_steam_cloud_sync_disabled_title),
                        description = stringResource(R.string.settings_steam_cloud_sync_disabled_desc),
                        leadingIcon = SettingsLauncherIcons.CloudOff,
                        onCheckedChange = actions.onSteamCloudSyncDisabledChanged,
                    )
                )
            }
            item {
                SettingsSwitchItem(
                    SettingsSwitchSpec(
                        checked = uiState.steamCloudAutoLaunchAfterSyncEnabled,
                        enabled = !uiState.busy && !uiState.steamCloudSyncDisabled,
                        title = stringResource(R.string.settings_steam_cloud_auto_launch_after_sync_title),
                        description = stringResource(R.string.settings_steam_cloud_auto_launch_after_sync_desc),
                        leadingIcon = SettingsLauncherIcons.Tutorial,
                        onCheckedChange = actions.onSteamCloudAutoLaunchAfterSyncChanged,
                    )
                )
            }
        }
        return
    }

    if (settingTitleResId == R.string.settings_steam_cloud_sync_disabled_title) {
        SettingsSwitchItem(
            SettingsSwitchSpec(
                checked = uiState.steamCloudSyncDisabled,
                enabled = !uiState.busy,
                title = stringResource(R.string.settings_steam_cloud_sync_disabled_title),
                description = stringResource(R.string.settings_steam_cloud_sync_disabled_desc),
                leadingIcon = SettingsLauncherIcons.CloudOff,
                onCheckedChange = actions.onSteamCloudSyncDisabledChanged,
            )
        )
    }

    if (settingTitleResId == R.string.settings_steam_cloud_auto_launch_after_sync_title) {
        SettingsSwitchItem(
            SettingsSwitchSpec(
                checked = uiState.steamCloudAutoLaunchAfterSyncEnabled,
                enabled = !uiState.busy && !uiState.steamCloudSyncDisabled,
                title = stringResource(R.string.settings_steam_cloud_auto_launch_after_sync_title),
                description = stringResource(R.string.settings_steam_cloud_auto_launch_after_sync_desc),
                leadingIcon = SettingsLauncherIcons.Tutorial,
                onCheckedChange = actions.onSteamCloudAutoLaunchAfterSyncChanged,
            )
        )
    }
}



@Composable
internal fun SteamNetworkSection(
    uiState: SettingsScreenViewModel.UiState,
    actions: SteamCloudSettingsActions,
    settingTitleResId: Int? = null,
    groupTitle: String? = null,
) {
    if (settingTitleResId == null) {
        SettingsGroup(
            title = groupTitle,
            dividerStartIndent = 50.dp,
        ) {
            item {
                SettingsSwitchItem(
                    SettingsSwitchSpec(
                        checked = uiState.steamCloudWattAccelerationEnabled,
                        enabled = !uiState.busy,
                        title = stringResource(R.string.settings_steam_cloud_watt_acceleration_enabled_title),
                        description = stringResource(R.string.settings_steam_cloud_watt_acceleration_desc),
                        leadingIcon = SettingsLauncherIcons.Zap,
                        onCheckedChange = actions.onSteamCloudWattAccelerationChanged,
                    )
                )
            }
            item {
                SettingsActionListItem(
                    title = stringResource(R.string.settings_steam_cloud_clear_network_cache_title),
                    supportingText = stringResource(R.string.settings_steam_cloud_clear_network_cache_desc),
                    leadingIcon = SettingsLauncherIcons.Trash,
                    enabled = !uiState.busy,
                    onClick = actions.onClearSteamCloudNetworkCache,
                )
            }
        }
        return
    }

    if (settingTitleResId == R.string.settings_steam_cloud_watt_acceleration_enabled_title) SettingsSwitchItem(
        SettingsSwitchSpec(
            checked = uiState.steamCloudWattAccelerationEnabled,
            enabled = !uiState.busy,
            title = stringResource(R.string.settings_steam_cloud_watt_acceleration_enabled_title),
            description = stringResource(R.string.settings_steam_cloud_watt_acceleration_desc),
            leadingIcon = SettingsLauncherIcons.Zap,
            onCheckedChange = actions.onSteamCloudWattAccelerationChanged,
        )
    )

    if (settingTitleResId == R.string.settings_steam_cloud_clear_network_cache_title) {
        SettingsActionListItem(
            title = stringResource(R.string.settings_steam_cloud_clear_network_cache_title),
            supportingText = stringResource(R.string.settings_steam_cloud_clear_network_cache_desc),
            leadingIcon = SettingsLauncherIcons.Trash,
            enabled = !uiState.busy,
            onClick = actions.onClearSteamCloudNetworkCache,
        )
    }
}



@Composable
internal fun SteamAccountSection(
    uiState: SettingsScreenViewModel.UiState,
    actions: SteamCloudSettingsActions,
) = SettingsDependencyContent(uiState, SettingsLoadDomain.STEAM_ACCOUNT) {
    var showLogoutConfirmDialog by rememberSaveable { mutableStateOf(false) }
    val accountName = uiState.steamCloudAccountName.ifBlank {
        stringResource(R.string.settings_steam_cloud_account_unknown)
    }
    val accountDisplayName = uiState.steamCloudPersonaName.ifBlank { accountName }

    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsGroupHeader(title = stringResource(R.string.settings_steam_services_account_section_title))
        SettingsGroupSurface {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SteamCloudAvatarImage(
                    loggedIn = uiState.steamCloudRefreshTokenConfigured,
                    avatarUrl = uiState.steamCloudAvatarUrl,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = if (!settingsControlEnabled()) ""
                               else if (uiState.steamCloudRefreshTokenConfigured) accountDisplayName
                               else stringResource(R.string.settings_steam_cloud_account_not_signed_in),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (!settingsControlEnabled()) ""
                               else if (uiState.steamCloudRefreshTokenConfigured)
                                   stringResource(R.string.settings_steam_cloud_account_signed_in)
                               else stringResource(R.string.settings_steam_cloud_account_login_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (uiState.steamCloudRefreshTokenConfigured) {
                    HapticTextButton(
                        enabled = !uiState.busy,
                        onClick = { showLogoutConfirmDialog = true },
                    ) {
                        Text(
                            text = stringResource(R.string.settings_steam_cloud_logout_action),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                } else {
                    Button(
                        enabled = settingsControlEnabled(!uiState.busy),
                        onClick = actions.onOpenSteamCloudLogin,
                    ) {
                        Text(stringResource(R.string.settings_steam_cloud_login_action))
                    }
                }
            }
        }
    }

    if (showLogoutConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutConfirmDialog = false },
            title = { Text(stringResource(R.string.settings_steam_cloud_logout_confirm_title)) },
            text = {
                Text(
                    text = stringResource(R.string.settings_steam_cloud_logout_confirm_desc),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                HapticTextButton(
                    enabled = !uiState.busy,
                    onClick = {
                        showLogoutConfirmDialog = false
                        actions.onClearSteamCloudCredentials()
                    }
                ) {
                    Text(stringResource(R.string.settings_steam_cloud_logout_action))
                }
            },
            dismissButton = {
                HapticTextButton(
                    enabled = !uiState.busy,
                    onClick = { showLogoutConfirmDialog = false }
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }
}


@Composable
internal fun SteamGamePresenceSection(
    uiState: SettingsScreenViewModel.UiState,
    actions: SteamCloudSettingsActions,
    groupTitle: String? = null,
    trailingHeader: (@Composable () -> Unit)? = null,
) {
    var showRiskWarning by rememberSaveable { mutableStateOf(false) }
    var showRichPresenceEditor by rememberSaveable { mutableStateOf(false) }

    SettingsGroup(
        title = groupTitle,
        dividerStartIndent = 50.dp,
        trailingAction = trailingHeader,
    ) {
        item {
            SettingsDependencyContent(uiState, SettingsLoadDomain.STEAM_ACCOUNT) {
                SettingsSwitchItem(
                    SettingsSwitchSpec(
                        checked = uiState.steamGamePresenceEnabled,
                        enabled = !uiState.busy && uiState.steamCloudRefreshTokenConfigured,
                        title = stringResource(R.string.settings_steam_services_presence_enabled_title),
                        description = stringResource(R.string.settings_steam_services_presence_desc),
                        leadingIcon = SettingsLauncherIcons.Radio,
                        onCheckedChange = { enabled ->
                            if (enabled) showRiskWarning = true
                            else actions.onSteamGamePresenceChanged(false)
                        },
                    )
                )
            }
        }
        item {
            SettingsActionListItem(
                title = stringResource(R.string.settings_steam_services_rich_presence_display_title),
                supportingText = richPresenceDisplaySummary(uiState.richPresenceDisplayPreferences),
                leadingIcon = SettingsLauncherIcons.Sliders,
                enabled = !uiState.busy && uiState.steamGamePresenceEnabled,
                onClick = { showRichPresenceEditor = true },
            )
        }
    }

    if (showRichPresenceEditor) {
        RichPresenceDisplayEditorDialog(
            initialSettings = uiState.richPresenceDisplayPreferences,
            onDismiss = { showRichPresenceEditor = false },
            onSave = { settings ->
                actions.onRichPresenceDisplayPreferencesChanged(settings)
                showRichPresenceEditor = false
            },
        )
    }

    if (showRiskWarning && uiState.loadState(SettingsLoadDomain.STEAM_ACCOUNT) == SettingsLoadState.READY) {
        AlertDialog(
            onDismissRequest = { showRiskWarning = false },
            title = { Text(stringResource(R.string.settings_steam_services_risk_warning_title)) },
            text = {
                Text(
                    text = stringResource(R.string.settings_steam_services_risk_warning_body),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                HapticTextButton(onClick = {
                    showRiskWarning = false
                    actions.onSteamGamePresenceChanged(true)
                }) {
                    Text(stringResource(R.string.settings_steam_services_risk_warning_confirm))
                }
            },
            dismissButton = {
                HapticTextButton(onClick = { showRiskWarning = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }
}

@Composable
private fun RichPresenceDisplayEditorDialog(
    initialSettings: RichPresenceDisplayPreferences,
    onDismiss: () -> Unit,
    onSave: (RichPresenceDisplayPreferences) -> Unit,
) {
    var settings by remember(initialSettings) { mutableStateOf(initialSettings) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_steam_services_rich_presence_display_title)) },
        scrollableText = false,
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.settings_steam_services_rich_presence_prefix_title),
                    style = MaterialTheme.typography.titleSmall,
                )
                RichPresencePrefix.entries.forEach { prefix ->
                    SettingsRadioOptionRow(
                        selected = settings.prefix == prefix,
                        enabled = true,
                        text = richPresencePrefixLabel(prefix),
                        onSelect = { settings = settings.copy(prefix = prefix) },
                    )
                }
                SettingsSwitchItem(
                    SettingsSwitchSpec(
                        checked = settings.showCharacter,
                        enabled = true,
                        title = stringResource(R.string.settings_steam_services_rich_presence_show_character),
                        description = stringResource(R.string.settings_steam_services_rich_presence_show_character_desc),
                        onCheckedChange = { settings = settings.copy(showCharacter = it) },
                    ),
                )
                SettingsSwitchItem(
                    SettingsSwitchSpec(
                        checked = settings.showFloor,
                        enabled = true,
                        title = stringResource(R.string.settings_steam_services_rich_presence_show_floor),
                        description = stringResource(R.string.settings_steam_services_rich_presence_show_floor_desc),
                        onCheckedChange = { settings = settings.copy(showFloor = it) },
                    ),
                )
                SettingsSwitchItem(
                    SettingsSwitchSpec(
                        checked = settings.showAscension,
                        enabled = true,
                        title = stringResource(R.string.settings_steam_services_rich_presence_show_ascension),
                        description = stringResource(R.string.settings_steam_services_rich_presence_show_ascension_desc),
                        onCheckedChange = { settings = settings.copy(showAscension = it) },
                    ),
                )
                SettingsSwitchItem(
                    SettingsSwitchSpec(
                        checked = settings.showAct,
                        enabled = true,
                        title = stringResource(R.string.settings_steam_services_rich_presence_show_act),
                        description = stringResource(R.string.settings_steam_services_rich_presence_show_act_desc),
                        onCheckedChange = { settings = settings.copy(showAct = it) },
                    ),
                )
                Text(
                    text = stringResource(R.string.settings_steam_services_rich_presence_restart_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            HapticTextButton(onClick = { onSave(settings) }) {
                Text(stringResource(android.R.string.ok))
            }
        },
        dismissButton = {
            HapticTextButton(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )
}

@Composable
private fun richPresenceDisplaySummary(settings: RichPresenceDisplayPreferences): String {
    val parts = buildList {
        add(richPresencePrefixLabel(settings.prefix))
        if (settings.showCharacter) add(stringResource(R.string.settings_steam_services_rich_presence_summary_character))
        if (settings.showFloor) add(stringResource(R.string.settings_steam_services_rich_presence_summary_floor))
        if (settings.showAscension) add(stringResource(R.string.settings_steam_services_rich_presence_summary_ascension))
        if (settings.showAct) add(stringResource(R.string.settings_steam_services_rich_presence_summary_act))
    }
    return parts.joinToString(" · ")
}

@Composable
private fun richPresencePrefixLabel(prefix: RichPresencePrefix): String = when (prefix) {
    RichPresencePrefix.GAME -> stringResource(R.string.settings_steam_services_rich_presence_prefix_game)
    RichPresencePrefix.DEVICE -> stringResource(R.string.settings_steam_services_rich_presence_prefix_device)
    RichPresencePrefix.NONE -> stringResource(R.string.settings_steam_services_rich_presence_prefix_none)
}


@Composable
internal fun SteamAchievementSection(
    uiState: SettingsScreenViewModel.UiState,
    actions: SteamCloudSettingsActions,
    groupTitle: String? = null,
    trailingHeader: (@Composable () -> Unit)? = null,
) {
    var showRiskWarning by rememberSaveable { mutableStateOf(false) }

    SettingsGroup(
        title = groupTitle,
        dividerStartIndent = 50.dp,
        trailingAction = trailingHeader,
    ) {
        item {
            SettingsDependencyContent(uiState, SettingsLoadDomain.STEAM_ACCOUNT) {
                SettingsSwitchItem(
                    SettingsSwitchSpec(
                        checked = uiState.steamAchievementSyncEnabled,
                        enabled = !uiState.busy && uiState.steamCloudRefreshTokenConfigured,
                        title = stringResource(R.string.settings_steam_services_achievement_enabled_title),
                        description = stringResource(R.string.settings_steam_services_achievement_desc),
                        leadingIcon = SettingsLauncherIcons.Trophy,
                        onCheckedChange = { enabled ->
                            if (enabled) showRiskWarning = true
                            else actions.onSteamAchievementSyncChanged(false)
                        },
                    )
                )
            }
        }
        item {
            SettingsSwitchItem(
                SettingsSwitchSpec(
                    checked = uiState.achievementUnlockNotificationEnabled,
                    enabled = !uiState.busy,
                    title = stringResource(R.string.settings_steam_services_achievement_notification_enabled_title),
                    description = stringResource(R.string.settings_steam_services_achievement_notification_desc),
                    leadingIcon = SettingsLauncherIcons.AutoCheckUpdates,
                    onCheckedChange = actions.onAchievementUnlockNotificationChanged,
                )
            )
        }
    }

    if (showRiskWarning && uiState.loadState(SettingsLoadDomain.STEAM_ACCOUNT) == SettingsLoadState.READY) {
        AlertDialog(
            onDismissRequest = { showRiskWarning = false },
            title = { Text(stringResource(R.string.settings_steam_services_risk_warning_title)) },
            text = {
                Text(
                    text = stringResource(R.string.settings_steam_services_risk_warning_body),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                HapticTextButton(onClick = {
                    showRiskWarning = false
                    actions.onSteamAchievementSyncChanged(true)
                }) {
                    Text(stringResource(R.string.settings_steam_services_risk_warning_confirm))
                }
            },
            dismissButton = {
                HapticTextButton(onClick = { showRiskWarning = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }
}

@Composable
internal fun SteamLeaderboardSection(
    uiState: SettingsScreenViewModel.UiState,
    actions: SteamCloudSettingsActions,
    groupTitle: String? = null,
    trailingHeader: (@Composable () -> Unit)? = null,
) {
    var showRiskWarning by rememberSaveable { mutableStateOf(false) }

    SettingsGroup(
        title = groupTitle,
        dividerStartIndent = 50.dp,
        trailingAction = trailingHeader,
    ) {
        item {
            SettingsDependencyContent(uiState, SettingsLoadDomain.STEAM_ACCOUNT) {
                SettingsSwitchItem(
                    SettingsSwitchSpec(
                        checked = uiState.steamLeaderboardUploadEnabled,
                        enabled = !uiState.busy && uiState.steamCloudRefreshTokenConfigured,
                        title = stringResource(R.string.settings_steam_services_leaderboard_upload_enabled_title),
                        description = stringResource(R.string.settings_steam_services_leaderboard_upload_desc),
                        leadingIcon = SettingsLauncherIcons.Activity,
                        onCheckedChange = { enabled ->
                            if (enabled) showRiskWarning = true
                            else actions.onSteamLeaderboardUploadChanged(false)
                        },
                    )
                )
            }
        }
    }

    if (showRiskWarning && uiState.loadState(SettingsLoadDomain.STEAM_ACCOUNT) == SettingsLoadState.READY) {
        AlertDialog(
            onDismissRequest = { showRiskWarning = false },
            title = { Text(stringResource(R.string.settings_steam_services_risk_warning_title)) },
            text = {
                Text(
                    text = stringResource(R.string.settings_steam_services_risk_warning_body),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                HapticTextButton(onClick = {
                    showRiskWarning = false
                    actions.onSteamLeaderboardUploadChanged(true)
                }) {
                    Text(stringResource(R.string.settings_steam_services_risk_warning_confirm))
                }
            },
            dismissButton = {
                HapticTextButton(onClick = { showRiskWarning = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }
}



@Composable
internal fun SettingsMarketSection(
    uiState: SettingsScreenViewModel.UiState,
    actions: MarketSettingsActions,
    settingTitleResId: Int? = null,
    groupTitle: String? = null,
) {
    if (settingTitleResId == null) {
        SettingsGroup(
            title = groupTitle,
            dividerStartIndent = 50.dp,
        ) {
            item {
                NumberStepperSettingRow(
                    title = stringResource(R.string.settings_market_concurrent_downloads_title),
                    value = uiState.workshopMaxConcurrentDownloads,
                    minValue = LauncherPreferences.MIN_WORKSHOP_MAX_CONCURRENT_DOWNLOADS,
                    maxValue = LauncherPreferences.MAX_WORKSHOP_MAX_CONCURRENT_DOWNLOADS,
                    description = stringResource(R.string.settings_market_concurrent_downloads_desc),
                    leadingIcon = SettingsLauncherIcons.Download,
                    enabled = !uiState.busy,
                    onValueChange = actions.onWorkshopMaxConcurrentDownloadsChanged,
                )
            }
            item {
                NumberStepperSettingRow(
                    title = stringResource(R.string.settings_market_download_threads_title),
                    value = uiState.workshopDownloadThreads,
                    minValue = LauncherPreferences.MIN_WORKSHOP_DOWNLOAD_THREADS,
                    maxValue = LauncherPreferences.MAX_WORKSHOP_DOWNLOAD_THREADS,
                    description = stringResource(R.string.settings_market_download_threads_desc),
                    leadingIcon = SettingsLauncherIcons.Zap,
                    enabled = !uiState.busy,
                    onValueChange = actions.onWorkshopDownloadThreadsChanged,
                )
            }
            item { SettingsWorkshopLanguageSetting(uiState, actions) }
            item {
                SettingsDropdownField(
                    label = stringResource(R.string.settings_market_workshop_default_sort_title),
                    valueText = workshopBrowseSortDisplayName(uiState.workshopDefaultSort),
                    enabled = !uiState.busy,
                    options = WorkshopBrowseSort.entries,
                    optionLabel = { workshopBrowseSortDisplayName(it) },
                    leadingIcon = SettingsLauncherIcons.Sort,
                    onOptionSelected = actions.onWorkshopDefaultSortChanged,
                )
            }
            item {
                SettingsSwitchItem(
                    SettingsSwitchSpec(
                        checked = uiState.workshopAutoImportEnabled,
                        enabled = !uiState.busy,
                        title = stringResource(R.string.settings_market_workshop_auto_import_enabled_title),
                        leadingIcon = SettingsLauncherIcons.Package,
                        onCheckedChange = actions.onWorkshopAutoImportChanged,
                    )
                )
            }
            item {
                SettingsDependencyContent(uiState, SettingsLoadDomain.TRANSLATION) {
                    SettingsActionListItem(
                        title = stringResource(R.string.settings_baidu_translation_credentials_title),
                        supportingText = stringResource(
                            if (uiState.baiduTranslationCredentialsConfigured) {
                                R.string.settings_baidu_translation_credentials_configured
                            } else {
                                R.string.settings_baidu_translation_credentials_not_configured
                            }
                        ),
                        leadingIcon = SettingsLauncherIcons.Languages,
                        enabled = !uiState.busy,
                        onClick = actions.onOpenBaiduTranslationCredentials,
                    )
                }
            }
        }
        return
    }

    when (settingTitleResId) {
        R.string.settings_market_concurrent_downloads_title -> NumberStepperSettingRow(
            title = stringResource(R.string.settings_market_concurrent_downloads_title),
            value = uiState.workshopMaxConcurrentDownloads,
            minValue = LauncherPreferences.MIN_WORKSHOP_MAX_CONCURRENT_DOWNLOADS,
            maxValue = LauncherPreferences.MAX_WORKSHOP_MAX_CONCURRENT_DOWNLOADS,
            description = stringResource(R.string.settings_market_concurrent_downloads_desc),
            leadingIcon = SettingsLauncherIcons.Download,
            enabled = !uiState.busy,
            onValueChange = actions.onWorkshopMaxConcurrentDownloadsChanged,
        )
        R.string.settings_market_download_threads_title -> NumberStepperSettingRow(
            title = stringResource(R.string.settings_market_download_threads_title),
            value = uiState.workshopDownloadThreads,
            minValue = LauncherPreferences.MIN_WORKSHOP_DOWNLOAD_THREADS,
            maxValue = LauncherPreferences.MAX_WORKSHOP_DOWNLOAD_THREADS,
            description = stringResource(R.string.settings_market_download_threads_desc),
            leadingIcon = SettingsLauncherIcons.Zap,
            enabled = !uiState.busy,
            onValueChange = actions.onWorkshopDownloadThreadsChanged,
        )
        R.string.settings_market_workshop_language_title ->
            SettingsWorkshopLanguageSetting(uiState, actions)
        R.string.settings_market_workshop_default_sort_title -> SettingsDropdownField(
            label = stringResource(R.string.settings_market_workshop_default_sort_title),
            valueText = workshopBrowseSortDisplayName(uiState.workshopDefaultSort),
            enabled = !uiState.busy,
            options = WorkshopBrowseSort.entries,
            optionLabel = { workshopBrowseSortDisplayName(it) },
            leadingIcon = SettingsLauncherIcons.Sort,
            onOptionSelected = actions.onWorkshopDefaultSortChanged,
        )
        R.string.settings_market_workshop_acceleration_enabled_title -> SettingsSwitchItem(
            SettingsSwitchSpec(
                checked = uiState.workshopWattAccelerationEnabled,
                enabled = !uiState.busy,
                title = stringResource(R.string.settings_market_workshop_acceleration_enabled_title),
                description = stringResource(R.string.settings_market_workshop_acceleration_desc),
                leadingIcon = SettingsLauncherIcons.Zap,
                onCheckedChange = actions.onWorkshopWattAccelerationChanged,
            )
        )
        R.string.settings_market_workshop_auto_import_enabled_title -> SettingsSwitchItem(
            SettingsSwitchSpec(
                checked = uiState.workshopAutoImportEnabled,
                enabled = !uiState.busy,
                title = stringResource(R.string.settings_market_workshop_auto_import_enabled_title),
                leadingIcon = SettingsLauncherIcons.Package,
                onCheckedChange = actions.onWorkshopAutoImportChanged,
            )
        )
    }
}



@Composable
internal fun SettingsWorkshopLanguageSetting(
    uiState: SettingsScreenViewModel.UiState,
    actions: MarketSettingsActions,
) {
    SettingsDropdownField(
        label = stringResource(R.string.settings_market_workshop_language_title),
        valueText = uiState.workshopSteamLanguage.displayName,
        enabled = !uiState.busy,
        options = SteamLanguagePreference.entries,
        optionLabel = { it.displayName },
        leadingIcon = SettingsLauncherIcons.Languages,
        onOptionSelected = actions.onWorkshopSteamLanguageChanged,
    )
}

@Composable
private fun workshopBrowseSortDisplayName(sort: WorkshopBrowseSort): String = when (sort) {
    WorkshopBrowseSort.MostPopular -> stringResource(R.string.workshop_sort_most_popular)
    WorkshopBrowseSort.MostRecent -> stringResource(R.string.workshop_sort_most_recent)
    WorkshopBrowseSort.LastUpdated -> stringResource(R.string.workshop_sort_last_updated)
    WorkshopBrowseSort.MostSubscribed -> stringResource(R.string.workshop_sort_most_subscribed)
}


@Composable
internal fun NumberStepperSettingRow(
    title: String,
    value: Int,
    minValue: Int,
    maxValue: Int,
    description: String,
    enabled: Boolean,
    onValueChange: (Int) -> Unit,
    leadingIcon: ImageVector? = null,
) {
    val view = LocalView.current
    val inGroup = LocalSettingsRowContainer.current == SettingsRowContainer.IN_GROUP
    val contentAlpha = if (settingsControlEnabled(enabled)) 1f else 0.38f
    val rowModifier = if (inGroup) {
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    } else {
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(vertical = 6.dp)
    }
    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.size(4.dp))
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        HapticIconButton(
            enabled = enabled && value > minValue,
            onClick = {
                onValueChange((value - 1).coerceAtLeast(minValue))
                performTapHapticFeedback(view)
            }
        ) { Text("-") }
        Text(text = value.toString(), style = MaterialTheme.typography.titleMedium)
        HapticIconButton(
            enabled = enabled && value < maxValue,
            onClick = {
                onValueChange((value + 1).coerceAtMost(maxValue))
                performTapHapticFeedback(view)
            }
        ) { Text("+") }
    }
}



@Composable
internal fun steamCloudSaveModeDisplayName(mode: SteamCloudSaveMode): String {
    return when (mode) {
        SteamCloudSaveMode.INDEPENDENT ->
            stringResource(R.string.settings_steam_cloud_save_mode_independent_title)

        SteamCloudSaveMode.STEAM_CLOUD ->
            stringResource(R.string.settings_steam_cloud_save_mode_cloud_title)
    }
}



@Composable
internal fun SteamCloudAccountCard(
    loggedIn: Boolean,
    accountName: String,
    avatarUrl: String,
    busy: Boolean,
    onLogin: () -> Unit,
    onLogout: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SteamCloudAvatarImage(
            loggedIn = loggedIn,
            avatarUrl = avatarUrl,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = if (!settingsControlEnabled()) "" else if (loggedIn) {
                    accountName
                } else {
                    stringResource(R.string.settings_steam_cloud_account_not_signed_in)
                },
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (!settingsControlEnabled()) "" else if (loggedIn) {
                    stringResource(R.string.settings_steam_cloud_account_signed_in)
                } else {
                    stringResource(R.string.settings_steam_cloud_account_login_hint)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (loggedIn) {
            HapticTextButton(
                enabled = !busy,
                onClick = onLogout
            ) {
                Text(stringResource(R.string.settings_steam_cloud_logout_action))
            }
        } else {
            Button(
                enabled = settingsControlEnabled(!busy),
                onClick = onLogin
            ) {
                Text(stringResource(R.string.settings_steam_cloud_login_action))
            }
        }
    }
}



@Composable
internal fun SteamCloudAvatarImage(
    loggedIn: Boolean,
    avatarUrl: String,
) {
    val context = LocalContext.current.applicationContext
    val avatarBitmap by produceState<Bitmap?>(initialValue = null, loggedIn, avatarUrl) {
        value = if (loggedIn && avatarUrl.isNotBlank()) {
            withContext(Dispatchers.IO) {
                SteamCloudAvatarCacheStore.load(context, avatarUrl)
            }
        } else {
            null
        }
    }

    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center
    ) {
        if (loggedIn && avatarBitmap != null) {
            Image(
                bitmap = requireNotNull(avatarBitmap).asImageBitmap(),
                contentDescription = stringResource(R.string.settings_steam_cloud_account_avatar_content_desc),
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            Icon(
                painter = painterResource(R.drawable.ic_account_circle),
                contentDescription = stringResource(R.string.settings_steam_cloud_account_default_icon_content_desc),
                modifier = Modifier.size(30.dp),
                tint = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }
}



@Composable
internal fun SteamCloudUploadCandidateCard(candidate: SteamCloudUploadCandidate) {
    SteamCloudPlanRowCard(
        title = candidate.localRelativePath,
        subtitle = stringResource(
            when (candidate.kind) {
                SteamCloudUploadCandidateKind.NEW_FILE ->
                    R.string.settings_steam_cloud_upload_candidate_new
                SteamCloudUploadCandidateKind.MODIFIED_FILE ->
                    R.string.settings_steam_cloud_upload_candidate_modified
            },
            formatSteamCloudBytes(candidate.fileSize)
        )
    )
}



@Composable
internal fun SteamCloudConflictCard(conflict: SteamCloudConflict) {
    SteamCloudPlanRowCard(
        title = conflict.localRelativePath,
        subtitle = stringResource(
            when (conflict.kind) {
                SteamCloudConflictKind.BASELINE_REQUIRED ->
                    R.string.settings_steam_cloud_conflict_baseline_required
                SteamCloudConflictKind.BOTH_CHANGED ->
                    R.string.settings_steam_cloud_conflict_both_changed
            }
        )
    )
}



@Composable
internal fun SteamCloudRemoteOnlyChangeCard(change: SteamCloudRemoteOnlyChange) {
    SteamCloudPlanRowCard(
        title = change.localRelativePath,
        subtitle = stringResource(
            when (change.kind) {
                SteamCloudRemoteOnlyChangeKind.NEW_REMOTE_FILE ->
                    R.string.settings_steam_cloud_remote_only_new
                SteamCloudRemoteOnlyChangeKind.MODIFIED_REMOTE_FILE ->
                    R.string.settings_steam_cloud_remote_only_modified
                SteamCloudRemoteOnlyChangeKind.REMOTE_FILE_DELETED ->
                    R.string.settings_steam_cloud_remote_only_deleted
            }
        )
    )
}



@Composable
internal fun SteamCloudPlanRowCard(
    title: String,
    subtitle: String,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, settingsGroupBorderColor()),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            SelectionContainer {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}



@Composable
internal fun SteamCloudManifestEntryCard(entry: SteamCloudManifestEntry) {
    val timestampText = remember(entry.timestamp) {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(entry.timestamp))
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, settingsGroupBorderColor()),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            SelectionContainer {
                Text(
                    text = entry.remotePath,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            Text(
                text = entry.localRelativePath,
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                text = stringResource(
                    R.string.settings_steam_cloud_manifest_entry_meta,
                    entry.rawSize,
                    timestampText,
                    entry.persistState
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}



internal fun formatSteamCloudBytes(bytes: Long): String {
    val kib = 1024.0
    val mib = kib * 1024.0
    return when {
        bytes >= mib -> String.format(Locale.US, "%.1f MiB", bytes / mib)
        bytes >= kib -> String.format(Locale.US, "%.1f KiB", bytes / kib)
        else -> "$bytes B"
    }
}

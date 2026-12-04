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

import android.content.Context
import android.content.Intent
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.text.selection.SelectionContainer
import io.stamethyst.ui.LauncherAlertDialog as AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.stamethyst.R
import io.stamethyst.BuildConfig
import io.stamethyst.backend.network.AccelerationStrategy
import io.stamethyst.backend.render.RendererBackend
import io.stamethyst.backend.render.RendererSelectionMode
import io.stamethyst.config.GpuResourceGuardianMode
import io.stamethyst.config.RenderSurfaceBackend
import io.stamethyst.config.RamSaverOptimization
import io.stamethyst.config.CardArtPlaceholder
import io.stamethyst.ui.badge.BadgeStateStore
import io.stamethyst.ui.preferences.LauncherPreferences
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext


internal data class DeveloperRuntimeSettingsActions(
    val onGpuResourceDiagChanged: (Boolean) -> Unit,
    val onArthasAnalysisChanged: (Boolean) -> Unit,
    val onSharePerformanceLogs: () -> Unit,
    val onExportPerformanceLogs: () -> Unit,
    val onInstallArthasResource: () -> Unit,
    val onRepairResourcePack: () -> Unit,
    val onManualDismissBootOverlayChanged: (Boolean) -> Unit,
    val onSustainedPerformanceModeChanged: (Boolean) -> Unit,
    val onCompendiumUpgradeTouchFixEnabledChanged: (Boolean) -> Unit,
)

internal data class TogetherInSpireSettingsActions(
    val onRouteLockEnabledChanged: (Boolean) -> Unit,
    val onEasyTierAutofillEnabledChanged: (Boolean) -> Unit,
)


internal data class AccelerationSettingsActions(
    val onAccelerationStrategyChanged: (AccelerationStrategy) -> Unit,
)


internal data class AdvancedRenderSettingsActions(
    val onRendererSelectionModeChanged: (RendererSelectionMode) -> Unit,
    val onManualRendererBackendChanged: (RendererBackend) -> Unit,
    val onOpenMobileGluesSettings: () -> Unit,
    val onRenderSurfaceBackendChanged: (RenderSurfaceBackend) -> Unit,
    val onGpuResourceGuardianModeChanged: (GpuResourceGuardianMode) -> Unit,
    val onGpuResourceGuardianPressureDownscaleChanged: (Boolean) -> Unit,
    val onJvmHeapMaxSelected: (Int) -> Unit,
    val onJvmTieredStopAtLevelChanged: (Int) -> Unit,
    val onJvmCompressedPointersChanged: (Boolean) -> Unit,
    val onJvmStringDeduplicationChanged: (Boolean) -> Unit,
)


internal data class StatusSettingsActions(
    val onLwjglDebugChanged: (Boolean) -> Unit,
    val onPreloadAllJreLibrariesChanged: (Boolean) -> Unit,
    val onLogcatCaptureChanged: (Boolean) -> Unit,
    val onLauncherLogcatCaptureChanged: (Boolean) -> Unit,
    val onJvmLogcatMirrorChanged: (Boolean) -> Unit,
    val onGdxPadCursorDebugChanged: (Boolean) -> Unit,
    val onGlBridgeSwapHeartbeatDebugChanged: (Boolean) -> Unit,
    val onClearJunkFiles: () -> Unit,
    val onExportAgentWorkspace: () -> Unit,
)


@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LauncherDeveloperSettingsScreenContent(
    modifier: Modifier = Modifier,
    uiState: SettingsScreenViewModel.UiState,
    onGoBack: () -> Unit = {},
    onManualDismissBootOverlayChanged: (Boolean) -> Unit = {},
    onSustainedPerformanceModeChanged: (Boolean) -> Unit = {},
    onCompendiumUpgradeTouchFixEnabledChanged: (Boolean) -> Unit = {},
    onRamSaverOptimizationChanged: (RamSaverOptimization, Boolean) -> Unit = { _, _ -> },
    onCardArtStyle: (CardArtPlaceholder) -> Unit = {},
    onPickCardArt: () -> Unit = {},
    onTogetherInSpireRouteLockEnabledChanged: (Boolean) -> Unit = {},
    onTogetherInSpireEasyTierAutofillEnabledChanged: (Boolean) -> Unit = {},
    onAccelerationStrategyChanged: (AccelerationStrategy) -> Unit = {},
    onLocalTestCloudControlEnabledChanged: (Boolean) -> Unit = {},
    onSteamAchievementDebugModeEnabledChanged: (Boolean) -> Unit = {},
    onSlingBreakAudioDebugModeChanged: (Boolean) -> Unit = {},
    onLocalTestEndpointsChanged: (String, String, String) -> Boolean = { _, _, _ -> false },
    onRendererSelectionModeChanged: (RendererSelectionMode) -> Unit = {},
    onManualRendererBackendChanged: (RendererBackend) -> Unit = {},
    onOpenMobileGluesSettings: () -> Unit = {},
    onRenderSurfaceBackendChanged: (RenderSurfaceBackend) -> Unit = {},
    onGpuResourceGuardianModeChanged: (GpuResourceGuardianMode) -> Unit = {},
    onGpuResourceGuardianPressureDownscaleChanged: (Boolean) -> Unit = {},
    onJvmHeapMaxSelected: (Int) -> Unit = {},
    onJvmTieredStopAtLevelChanged: (Int) -> Unit = {},
    onJvmCompressedPointersChanged: (Boolean) -> Unit = {},
    onJvmStringDeduplicationChanged: (Boolean) -> Unit = {},
    onOpenCompatibility: () -> Unit = {},
    onLwjglDebugChanged: (Boolean) -> Unit = {},
    onPreloadAllJreLibrariesChanged: (Boolean) -> Unit = {},
    onLogcatCaptureChanged: (Boolean) -> Unit = {},
    onLauncherLogcatCaptureChanged: (Boolean) -> Unit = {},
    onJvmLogcatMirrorChanged: (Boolean) -> Unit = {},
    onGpuResourceDiagChanged: (Boolean) -> Unit = {},
    onArthasAnalysisChanged: (Boolean) -> Unit = {},
    onSharePerformanceLogs: () -> Unit = {},
    onExportPerformanceLogs: () -> Unit = {},
    onInstallArthasResource: () -> Unit = {},
    onRepairResourcePack: () -> Unit = {},
    onOpenSlingBreak: () -> Unit = {},
    onClearSlingBreakData: () -> Unit = {},
    onGdxPadCursorDebugChanged: (Boolean) -> Unit = {},
    onGlBridgeSwapHeartbeatDebugChanged: (Boolean) -> Unit = {},
    onClearJunkFiles: () -> Unit = {},
    onExportAgentWorkspace: () -> Unit = {},
    onRollbackLegacyModMigration: () -> Unit = {},
    onOpenFirstRunSetup: () -> Unit = {},
    onApplyModFileNameAliases: () -> Unit = {},
    onOpenWorkshopAutoImportDefaults: () -> Unit = {},
    onClearWorkshopPreviewCache: () -> Unit = {},
    onResetLauncherSettingsToDefaults: () -> Unit = {},
) {
    val context = LocalContext.current
    var showWarningDialog by rememberSaveable {
        mutableStateOf(!LauncherPreferences.isDeveloperSettingsWarningDismissed(context))
    }
    var warningRemainingSeconds by rememberSaveable { mutableIntStateOf(5) }
    var localTestOnlineServiceBaseUrl by rememberSaveable(uiState.localTestOnlineServiceBaseUrl) {
        mutableStateOf(uiState.localTestOnlineServiceBaseUrl)
    }
    var localTestConfigServerUrl by rememberSaveable(uiState.localTestConfigServerUrl) {
        mutableStateOf(uiState.localTestConfigServerUrl)
    }
    var localTestEntryNodeUrl by rememberSaveable(uiState.localTestEntryNodeUrl) {
        mutableStateOf(uiState.localTestEntryNodeUrl)
    }
    var localTestEndpointInputInvalid by rememberSaveable { mutableStateOf(false) }
    var showModConfigDialog by rememberSaveable { mutableStateOf(false) }
    var showModMigrationRollback by rememberSaveable { mutableStateOf(false) }

    if (showModConfigDialog) {
        DeveloperModConfigDialog(
            controlsEnabled = !uiState.busy,
            onDismiss = { showModConfigDialog = false },
        )
    }

    if (showModMigrationRollback) {
        AlertDialog(
            onDismissRequest = { showModMigrationRollback = false },
            title = { Text(stringResource(R.string.settings_mod_migration_rollback_title)) },
            text = { Text(stringResource(R.string.settings_mod_migration_rollback_description)) },
            confirmButton = {
                TextButton(enabled = !uiState.busy, onClick = {
                    showModMigrationRollback = false
                    onRollbackLegacyModMigration()
                }) { Text(stringResource(R.string.common_action_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showModMigrationRollback = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }

    LaunchedEffect(showWarningDialog) {
        if (showWarningDialog) {
            warningRemainingSeconds = 5
            while (warningRemainingSeconds > 0) {
                delay(1000L)
                warningRemainingSeconds -= 1
            }
        }
    }

    SettingsRouteScaffold(
        modifier = modifier,
        uiState = uiState,
        spec = SettingsDeveloperRouteSpec,
        onGoBack = onGoBack,
    ) {
        item {
            SettingsSectionCard(title = stringResource(R.string.settings_developer_runtime_title)) {
                SettingsDeveloperRuntimeSection(
                    uiState = uiState,
                    actions = DeveloperRuntimeSettingsActions(
                        onGpuResourceDiagChanged = onGpuResourceDiagChanged,
                        onArthasAnalysisChanged = onArthasAnalysisChanged,
                        onSharePerformanceLogs = onSharePerformanceLogs,
                        onExportPerformanceLogs = onExportPerformanceLogs,
                        onInstallArthasResource = onInstallArthasResource,
                        onRepairResourcePack = onRepairResourcePack,
                        onManualDismissBootOverlayChanged = onManualDismissBootOverlayChanged,
                        onSustainedPerformanceModeChanged = onSustainedPerformanceModeChanged,
                        onCompendiumUpgradeTouchFixEnabledChanged =
                            onCompendiumUpgradeTouchFixEnabledChanged,
                    ),
                )
            }
        }

        item {
            SettingsSectionCard(title = stringResource(R.string.settings_ram_saver_experiments_title)) {
                Text(
                    text = stringResource(R.string.settings_ram_saver_experiments_desc),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(16.dp),
                )
                RamSaverOptimization.entries.forEach { optimization ->
                    SettingsRamSaverOptimizationSetting(uiState, optimization, onRamSaverOptimizationChanged)
                }
                SettingsCardArtStyle(uiState, onCardArtStyle, onPickCardArt)
            }
        }

        item {
            SettingsSectionCard(
                title = stringResource(R.string.settings_together_in_spire_title)
            ) {
                SettingsTogetherInSpireSection(
                    uiState = uiState,
                    actions = TogetherInSpireSettingsActions(
                        onRouteLockEnabledChanged =
                            onTogetherInSpireRouteLockEnabledChanged,
                        onEasyTierAutofillEnabledChanged =
                            onTogetherInSpireEasyTierAutofillEnabledChanged,
                    ),
                )
            }
        }

        item {
            SettingsSectionCard(title = stringResource(R.string.settings_easytier_title)) {
                SettingsEasyTierSection(uiState = uiState)
            }
        }

        item {
            SettingsSectionCard(title = stringResource(R.string.settings_cloud_control_test_title)) {
                SettingsLocalTestCloudControlSetting(uiState, onLocalTestCloudControlEnabledChanged)
                AnimatedVisibility(
                    visible = uiState.localTestCloudControlEnabled,
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            modifier = Modifier.fillMaxWidth(),
                            value = localTestOnlineServiceBaseUrl,
                            onValueChange = {
                                localTestOnlineServiceBaseUrl = it
                                localTestEndpointInputInvalid = false
                            },
                            singleLine = true,
                            enabled = settingsControlEnabled(!uiState.busy),
                            isError = localTestEndpointInputInvalid,
                            label = { Text(stringResource(R.string.settings_cloud_control_test_online_service_label)) },
                        )
                        OutlinedTextField(
                            modifier = Modifier.fillMaxWidth(),
                            value = localTestConfigServerUrl,
                            onValueChange = {
                                localTestConfigServerUrl = it
                                localTestEndpointInputInvalid = false
                            },
                            singleLine = true,
                            enabled = settingsControlEnabled(!uiState.busy),
                            isError = localTestEndpointInputInvalid,
                            label = { Text(stringResource(R.string.settings_cloud_control_test_config_server_label)) },
                        )
                        OutlinedTextField(
                            modifier = Modifier.fillMaxWidth(),
                            value = localTestEntryNodeUrl,
                            onValueChange = {
                                localTestEntryNodeUrl = it
                                localTestEndpointInputInvalid = false
                            },
                            singleLine = true,
                            enabled = settingsControlEnabled(!uiState.busy),
                            isError = localTestEndpointInputInvalid,
                            label = { Text(stringResource(R.string.settings_cloud_control_test_entry_node_label)) },
                            supportingText = if (localTestEndpointInputInvalid) {
                                { Text(stringResource(R.string.settings_cloud_control_test_endpoint_error)) }
                            } else {
                                null
                            },
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            HapticTextButton(
                                enabled = !uiState.busy,
                                onClick = {
                                    localTestEndpointInputInvalid = !onLocalTestEndpointsChanged(
                                        localTestOnlineServiceBaseUrl,
                                        localTestConfigServerUrl,
                                        localTestEntryNodeUrl,
                                    )
                                },
                            ) {
                                Text(stringResource(R.string.settings_cloud_control_test_save_endpoints))
                            }
                        }
                    }
                }
            }
        }

        item {
            SettingsSectionCard(title = stringResource(R.string.settings_developer_acceleration_title)) {
                SettingsAccelerationSection(
                    uiState = uiState,
                    actions = AccelerationSettingsActions(
                        onAccelerationStrategyChanged = onAccelerationStrategyChanged,
                    ),
                )
            }
        }

        item {
            SettingsSectionCard(title = stringResource(R.string.settings_developer_render_title)) {
                SettingsAdvancedRenderSection(
                    uiState = uiState,
                    actions = AdvancedRenderSettingsActions(
                        onRendererSelectionModeChanged = onRendererSelectionModeChanged,
                        onManualRendererBackendChanged = onManualRendererBackendChanged,
                        onOpenMobileGluesSettings = onOpenMobileGluesSettings,
                        onRenderSurfaceBackendChanged = onRenderSurfaceBackendChanged,
                        onGpuResourceGuardianModeChanged = onGpuResourceGuardianModeChanged,
                        onGpuResourceGuardianPressureDownscaleChanged =
                            onGpuResourceGuardianPressureDownscaleChanged,
                        onJvmHeapMaxSelected = onJvmHeapMaxSelected,
                        onJvmTieredStopAtLevelChanged = onJvmTieredStopAtLevelChanged,
                        onJvmCompressedPointersChanged = onJvmCompressedPointersChanged,
                        onJvmStringDeduplicationChanged = onJvmStringDeduplicationChanged,
                    ),
                )
            }
        }

        item {
            SettingsSectionCard(title = stringResource(R.string.compat_settings_title)) {
                SettingsCompatibilitySection(
                    busy = uiState.busy,
                    onOpenCompatibility = onOpenCompatibility,
                )
            }
        }

        item {
            SettingsSectionCard(title = stringResource(R.string.settings_section_status_logs)) {
                SettingsStatusSection(
                    uiState = uiState,
                    actions = StatusSettingsActions(
                        onLwjglDebugChanged = onLwjglDebugChanged,
                        onPreloadAllJreLibrariesChanged = onPreloadAllJreLibrariesChanged,
                        onLogcatCaptureChanged = onLogcatCaptureChanged,
                        onLauncherLogcatCaptureChanged = onLauncherLogcatCaptureChanged,
                        onJvmLogcatMirrorChanged = onJvmLogcatMirrorChanged,
                        onGdxPadCursorDebugChanged = onGdxPadCursorDebugChanged,
                        onGlBridgeSwapHeartbeatDebugChanged = onGlBridgeSwapHeartbeatDebugChanged,
                        onClearJunkFiles = onClearJunkFiles,
                        onExportAgentWorkspace = onExportAgentWorkspace,
                    ),
                )
            }
        }

        item {
            SettingsGroup(
                title = stringResource(R.string.settings_steam_achievement_debug_mode_title),
                dividerStartIndent = 50.dp,
            ) {
                item {
                    SettingsSwitchItem(
                        SettingsSwitchSpec(
                            checked = uiState.steamAchievementDebugModeEnabled,
                            enabled = !uiState.busy,
                            title = stringResource(R.string.settings_steam_achievement_debug_mode_enabled),
                            description = stringResource(R.string.settings_steam_achievement_debug_mode_desc),
                            leadingIcon = SettingsLauncherIcons.Trophy,
                            onCheckedChange = onSteamAchievementDebugModeEnabledChanged,
                        )
                    )
                }
            }
        }

        item {
            SettingsGroup(
                title = stringResource(R.string.settings_developer_experiments_title),
                dividerStartIndent = 50.dp,
            ) {
                item {
                    SettingsActionListItem(
                        title = stringResource(R.string.mod_config_developer_title),
                        supportingText = stringResource(R.string.mod_config_developer_description),
                        leadingIcon = SettingsLauncherIcons.Sliders,
                        enabled = !uiState.busy,
                        onClick = { showModConfigDialog = true },
                    )
                }
                item {
                    SettingsActionListItem(
                        title = stringResource(R.string.settings_mod_migration_rollback_title),
                        supportingText = stringResource(R.string.settings_mod_migration_rollback_description),
                        leadingIcon = SettingsLauncherIcons.Back,
                        enabled = !uiState.busy,
                        onClick = { showModMigrationRollback = true },
                    )
                }
                item {
                    SettingsActionListItem(
                        title = stringResource(R.string.settings_developer_slingbreak_title),
                        supportingText = stringResource(R.string.godot_standalone_summary),
                        leadingIcon = SettingsLauncherIcons.Gamepad,
                        enabled = !uiState.busy,
                        onClick = onOpenSlingBreak,
                    )
                }
            }
        }

        item {
            SettingsGroup(
                title = stringResource(R.string.settings_developer_launcher_tools_title),
                dividerStartIndent = 50.dp,
            ) {
                item {
                    SettingsActionListItem(
                        title = stringResource(R.string.settings_first_run_reopen_action),
                        leadingIcon = SettingsLauncherIcons.Compass,
                        enabled = !uiState.busy,
                        onClick = onOpenFirstRunSetup,
                    )
                }
                item {
                    SettingsApplyModFileNameAliasesAction(uiState.busy, onApplyModFileNameAliases)
                }
                item {
                    SettingsBadgeTierEditingSwitch(uiState.busy)
                }
            }
        }

        item {
            SettingsGroup(
                title = stringResource(R.string.settings_market_section_title),
                dividerStartIndent = 50.dp,
            ) {
                item {
                    SettingsActionListItem(
                        title = stringResource(R.string.settings_market_workshop_auto_import_defaults_title),
                        supportingText = if (uiState.workshopAutoImportAtlasDownscaleEnabled) {
                            stringResource(
                                R.string.settings_market_workshop_auto_import_defaults_summary_enabled,
                                uiState.workshopAutoImportAtlasDownscaleMaxEdgePx,
                            )
                        } else {
                            stringResource(R.string.settings_market_workshop_auto_import_defaults_summary_disabled)
                        },
                        leadingIcon = SettingsLauncherIcons.Sliders,
                        enabled = !uiState.busy,
                        onClick = onOpenWorkshopAutoImportDefaults,
                    )
                }
                item {
                    SettingsClearWorkshopPreviewCacheAction(uiState.busy, onClearWorkshopPreviewCache)
                }
            }
        }

        item {
            SettingsGroup(
                title = stringResource(R.string.settings_reset_defaults_section_title),
                dividerStartIndent = 50.dp,
            ) {
                item {
                    SettingsResetDefaultsSection(
                        busy = uiState.busy,
                        onResetLauncherSettingsToDefaults = onResetLauncherSettingsToDefaults
                    )
                }
            }
        }
    }

    if (showWarningDialog) {
        DeveloperSettingsWarningDialog(
            remainingSeconds = warningRemainingSeconds,
            onDismissPermanently = {
                LauncherPreferences.setDeveloperSettingsWarningDismissed(context, true)
                showWarningDialog = false
            },
            onConfirm = {
                showWarningDialog = false
            },
        )
    }
}

@Composable
private fun SettingsBadgeTierEditingSwitch(busy: Boolean) {
    val context = LocalContext.current.applicationContext
    val badgeState by BadgeStateStore.state.collectAsState()
    LaunchedEffect(context) {
        withContext(Dispatchers.IO) { BadgeStateStore.ensureLoaded(context) }
    }
    SettingsSwitchItem(
        SettingsSwitchSpec(
            checked = badgeState.tierEditingEnabled,
            enabled = !busy,
            title = stringResource(R.string.badge_edit_tier),
            description = stringResource(R.string.settings_badge_edit_tier_desc),
            leadingIcon = SettingsLauncherIcons.Trophy,
            onCheckedChange = { BadgeStateStore.setTierEditingEnabled(context, it) },
        )
    )
}

@Composable
internal fun SettingsApplyModFileNameAliasesAction(
    busy: Boolean,
    onApplyModFileNameAliases: () -> Unit,
) {
    var showApplyModFileNameAliasesDialog by rememberSaveable { mutableStateOf(false) }

    SettingsDangerActionListItem(
        title = stringResource(R.string.settings_mod_alias_apply_file_names_action),
        supportingText = stringResource(R.string.settings_mod_alias_apply_file_names_desc),
        leadingIcon = SettingsLauncherIcons.Package,
        enabled = !busy,
        onClick = { showApplyModFileNameAliasesDialog = true },
    )

    if (showApplyModFileNameAliasesDialog) {
        AlertDialog(
            onDismissRequest = { showApplyModFileNameAliasesDialog = false },
            title = { Text(stringResource(R.string.settings_mod_alias_apply_file_names_confirm_title)) },
            text = { Text(stringResource(R.string.settings_mod_alias_apply_file_names_confirm_message)) },
            confirmButton = {
                TextButton(
                    enabled = settingsControlEnabled(!busy),
                    onClick = {
                        showApplyModFileNameAliasesDialog = false
                        onApplyModFileNameAliases()
                    }
                ) {
                    Text(
                        text = stringResource(R.string.settings_mod_alias_apply_file_names_confirm_action),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showApplyModFileNameAliasesDialog = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }
}

@Composable
internal fun SettingsClearWorkshopPreviewCacheAction(
    busy: Boolean,
    onClearWorkshopPreviewCache: () -> Unit,
) {
    SettingsActionListItem(
        title = stringResource(R.string.settings_market_clear_preview_cache_title),
        supportingText = stringResource(R.string.settings_market_clear_preview_cache_desc),
        leadingIcon = SettingsLauncherIcons.Trash,
        enabled = !busy,
        onClick = onClearWorkshopPreviewCache,
    )
}

@Composable
internal fun SettingsRamSaverOptimizationSetting(
    uiState: SettingsScreenViewModel.UiState,
    optimization: RamSaverOptimization,
    onChanged: (RamSaverOptimization, Boolean) -> Unit,
) {
    val (title, description) = when (optimization) {
        RamSaverOptimization.SHARED_RELEASE_BUDGET -> R.string.settings_ram_saver_shared_release to R.string.settings_ram_saver_shared_release_desc
        RamSaverOptimization.BACKGROUND_DECODE -> R.string.settings_ram_saver_background_decode to R.string.settings_ram_saver_background_decode_desc
        RamSaverOptimization.VISUAL_RELEASE_DEBUG -> R.string.settings_ram_saver_visual_debug to R.string.settings_ram_saver_visual_debug_desc
        RamSaverOptimization.ASYNC_CARD_ART -> R.string.settings_ram_saver_async_card_art to R.string.settings_ram_saver_async_card_art_desc
    }
    val icon = when (optimization) {
        RamSaverOptimization.SHARED_RELEASE_BUDGET -> SettingsLauncherIcons.Memory
        RamSaverOptimization.BACKGROUND_DECODE -> SettingsLauncherIcons.Zap
        RamSaverOptimization.VISUAL_RELEASE_DEBUG -> SettingsLauncherIcons.Bug
        RamSaverOptimization.ASYNC_CARD_ART -> SettingsLauncherIcons.CustomImage
    }
    SettingsSwitchItem(
        SettingsSwitchSpec(
            checked = uiState.ramSaverOptimizations[optimization] ?: optimization.defaultEnabled,
            enabled = !uiState.busy,
            title = stringResource(title),
            description = stringResource(description),
            leadingIcon = icon,
            onCheckedChange = { onChanged(optimization, it) },
        )
    )
}

@Composable
internal fun SettingsCardArtStyle(
    uiState: SettingsScreenViewModel.UiState,
    onStyle: (CardArtPlaceholder) -> Unit,
    onPick: () -> Unit,
) {
    val enabled = !uiState.busy && !uiState.importingCardArt && uiState.ramSaverEnabled &&
        (uiState.ramSaverOptimizations[RamSaverOptimization.ASYNC_CARD_ART] ?: RamSaverOptimization.ASYNC_CARD_ART.defaultEnabled)
    fun label(style: CardArtPlaceholder) = when (style) {
        CardArtPlaceholder.CARD_BG -> R.string.card_art_card_bg
        CardArtPlaceholder.BUILTIN -> R.string.card_art_builtin
        CardArtPlaceholder.BLACK -> R.string.card_art_black
        CardArtPlaceholder.CUSTOM -> R.string.card_art_custom
    }
    SettingsChoiceDialogItem(SettingsChoiceSpec(
        title = stringResource(R.string.card_art_placeholder),
        valueText = stringResource(label(uiState.cardArtPlaceholder)),
        enabled = enabled,
        selectedValue = uiState.cardArtPlaceholder,
        options = CardArtPlaceholder.entries,
        optionLabel = { stringResource(label(it)) },
        leadingIcon = SettingsLauncherIcons.CustomImage,
        onOptionSelected = onStyle,
    ))
    SettingsActionListItem(
        title = stringResource(R.string.card_art_import),
        supportingText = stringResource(R.string.card_art_import_desc),
        leadingIcon = SettingsLauncherIcons.Download,
        enabled = enabled,
        onClick = onPick,
    )
}

@Composable
internal fun SettingsLocalTestCloudControlSetting(
    uiState: SettingsScreenViewModel.UiState,
    onChanged: (Boolean) -> Unit,
) {
    SettingsSwitchItem(
        SettingsSwitchSpec(
            checked = uiState.localTestCloudControlEnabled,
            enabled = !uiState.busy,
            title = stringResource(R.string.settings_cloud_control_test_enabled),
            description = stringResource(R.string.settings_cloud_control_test_desc),
            leadingIcon = SettingsLauncherIcons.Cloud,
            onCheckedChange = onChanged,
        )
    )
}

@Composable
internal fun SettingsTogetherInSpireSection(
    uiState: SettingsScreenViewModel.UiState,
    actions: TogetherInSpireSettingsActions,
) {
    SettingsSwitchItem(
        SettingsSwitchSpec(
            checked = uiState.togetherInSpireRouteLockEnabled,
            enabled = !uiState.busy,
            title = stringResource(R.string.settings_together_in_spire_route_lock_enabled),
            description = stringResource(R.string.settings_together_in_spire_route_lock_desc),
            leadingIcon = SettingsLauncherIcons.Shield,
            onCheckedChange = actions.onRouteLockEnabledChanged,
        )
    )

    SettingsSwitchItem(
        SettingsSwitchSpec(
            checked = uiState.togetherInSpireEasyTierAutofillEnabled,
            enabled = !uiState.busy,
            title = stringResource(R.string.settings_together_in_spire_autofill_enabled),
            description = stringResource(R.string.settings_together_in_spire_autofill_desc),
            leadingIcon = SettingsLauncherIcons.Link,
            onCheckedChange = actions.onEasyTierAutofillEnabledChanged,
        )
    )
}


@Composable
internal fun SettingsAccelerationSection(
    uiState: SettingsScreenViewModel.UiState,
    actions: AccelerationSettingsActions,
) {
    SettingsChoiceDialogItem(
        SettingsChoiceSpec(
            title = stringResource(R.string.settings_developer_acceleration_strategy_title),
            valueText = accelerationStrategyDisplayName(uiState.accelerationStrategy),
            enabled = !uiState.busy,
            selectedValue = uiState.accelerationStrategy,
            options = AccelerationStrategy.entries,
            optionLabel = { strategy -> accelerationStrategyDisplayName(strategy) },
            optionDescription = { strategy -> accelerationStrategyDescription(strategy) },
            onOptionSelected = actions.onAccelerationStrategyChanged,
            description = stringResource(R.string.settings_developer_acceleration_strategy_desc),
            dialogDescription = null,
            leadingIcon = SettingsLauncherIcons.Zap,
        )
    )
}


@Composable
internal fun accelerationStrategyDisplayName(strategy: AccelerationStrategy): String {
    return stringResource(
        when (strategy) {
            AccelerationStrategy.RMBGAME_FIRST ->
                R.string.settings_developer_acceleration_strategy_rmbgame_first
            AccelerationStrategy.BEST_PATH ->
                R.string.settings_developer_acceleration_strategy_best_path
        }
    )
}


@Composable
internal fun accelerationStrategyDescription(strategy: AccelerationStrategy): String {
    return stringResource(
        when (strategy) {
            AccelerationStrategy.RMBGAME_FIRST ->
                R.string.settings_developer_acceleration_strategy_rmbgame_first_desc
            AccelerationStrategy.BEST_PATH ->
                R.string.settings_developer_acceleration_strategy_best_path_desc
        }
    )
}


@Composable
internal fun DeveloperSettingsWarningDialog(
    remainingSeconds: Int,
    onDismissPermanently: () -> Unit,
    onConfirm: () -> Unit,
) {
    val actionsEnabled = remainingSeconds <= 0

    AlertDialog(
        onDismissRequest = {},
        title = { Text(text = stringResource(R.string.settings_developer_warning_title)) },
        text = { Text(text = stringResource(R.string.settings_developer_warning_message)) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = actionsEnabled,
            ) {
                Text(text = stringResource(R.string.settings_developer_warning_confirm))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismissPermanently,
                enabled = actionsEnabled,
            ) {
                Text(text = stringResource(R.string.settings_developer_warning_dont_remind))
            }
        },
    )
}


@Composable
internal fun SettingsResetDefaultsSection(
    busy: Boolean,
    onResetLauncherSettingsToDefaults: () -> Unit,
) {
    var showConfirmDialog by rememberSaveable { mutableStateOf(false) }

    SettingsActionListItem(
        title = stringResource(R.string.settings_reset_defaults_title),
        supportingText = stringResource(R.string.settings_reset_defaults_summary),
        leadingIcon = SettingsLauncherIcons.Refresh,
        enabled = !busy,
        onClick = { showConfirmDialog = true }
    )

    if (showConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showConfirmDialog = false },
            title = { Text(stringResource(R.string.settings_reset_defaults_confirm_title)) },
            text = {
                Text(
                    text = stringResource(R.string.settings_reset_defaults_confirm_message),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                HapticTextButton(
                    enabled = !busy,
                    onClick = {
                        showConfirmDialog = false
                        onResetLauncherSettingsToDefaults()
                    }
                ) {
                    Text(stringResource(R.string.settings_reset_defaults_confirm_action))
                }
            },
            dismissButton = {
                HapticTextButton(
                    enabled = !busy,
                    onClick = { showConfirmDialog = false }
                ) {
                    Text(stringResource(R.string.main_folder_dialog_cancel))
                }
            }
        )
    }
}


@Composable
internal fun SettingsDeveloperEntrySection(
    busy: Boolean,
    onOpenDeveloperSettings: () -> Unit,
) {
    SettingsActionListItem(
        title = stringResource(R.string.settings_developer_open),
        supportingText = stringResource(R.string.settings_developer_summary),
        leadingIcon = SettingsLauncherIcons.Wrench,
        enabled = !busy,
        onClick = onOpenDeveloperSettings
    )
}


@Composable
internal fun SettingsDeveloperRuntimeSection(
    uiState: SettingsScreenViewModel.UiState,
    actions: DeveloperRuntimeSettingsActions,
    settingTitleResId: Int? = null,
) {
    var showPerformanceLogsDialog by rememberSaveable { mutableStateOf(false) }

    if (settingTitleResId == null) SettingsDependencyContent(uiState, SettingsLoadDomain.RESOURCES) {
        SettingsActionListItem(
            title = stringResource(R.string.settings_resource_pack_title),
            supportingText = if (uiState.resourcePackReady) {
                stringResource(
                    R.string.settings_resource_pack_ready,
                    uiState.resourcePackVersion.ifBlank { "unknown" },
                    uiState.resourcePackId.take(12).ifBlank { "unknown" }
                )
            } else {
                stringResource(
                    R.string.settings_resource_pack_invalid,
                    uiState.resourcePackIssues.ifBlank { "unknown" }
                )
            },
            leadingIcon = SettingsLauncherIcons.Package,
            enabled = !uiState.busy,
            onClick = actions.onRepairResourcePack
        )
    }

    if (settingTitleResId == null || settingTitleResId == R.string.settings_gpu_resource_diag_enabled) SettingsDependencyContent(uiState, SettingsLoadDomain.RESOURCES) {
        SettingsSwitchItem(
            SettingsSwitchSpec(
                checked = uiState.gpuResourceDiagEnabled,
                enabled = !uiState.busy,
                title = stringResource(R.string.settings_gpu_resource_diag_enabled),
                description = stringResource(R.string.settings_gpu_resource_diag_desc),
                leadingIcon = SettingsLauncherIcons.Activity,
                onCheckedChange = actions.onGpuResourceDiagChanged
            )
        )
        if (uiState.gpuResourceDiagEnabled) {
            if (!uiState.arthasResourceInstalled) {
                SettingsActionListItem(
                    title = stringResource(R.string.settings_arthas_resource_title),
                    supportingText = stringResource(R.string.settings_arthas_resource_install_summary),
                    leadingIcon = SettingsLauncherIcons.Download,
                    enabled = !uiState.busy,
                    onClick = actions.onInstallArthasResource
                )
            } else {
                SettingsSwitchItem(
                    SettingsSwitchSpec(
                        checked = uiState.arthasAnalysisEnabled,
                        enabled = !uiState.busy,
                        title = stringResource(R.string.settings_arthas_analysis_enabled),
                        description = stringResource(R.string.settings_arthas_analysis_desc),
                        leadingIcon = SettingsLauncherIcons.Bug,
                        onCheckedChange = actions.onArthasAnalysisChanged
                    )
                )
            }
        }
    }
    if (settingTitleResId == null && uiState.gpuResourceDiagEnabled) {
        SettingsActionListItem(
            title = stringResource(R.string.settings_performance_logs_title),
            supportingText = stringResource(R.string.settings_performance_logs_desc),
            leadingIcon = SettingsLauncherIcons.FileText,
            enabled = !uiState.busy,
            onClick = { showPerformanceLogsDialog = true }
        )
    }

    if (settingTitleResId == null || settingTitleResId == R.string.settings_sustained_performance_enabled) SettingsSwitchItem(
        SettingsSwitchSpec(
            checked = uiState.sustainedPerformanceModeEnabled,
            enabled = !uiState.busy,
            title = stringResource(R.string.settings_sustained_performance_enabled),
            description = stringResource(R.string.settings_sustained_performance_desc),
            leadingIcon = SettingsLauncherIcons.Zap,
            onCheckedChange = actions.onSustainedPerformanceModeChanged
        )
    )

    if (settingTitleResId == null || settingTitleResId == R.string.settings_system_game_mode_title) SettingsDependencyContent(uiState, SettingsLoadDomain.GAME_MODE) {
        SettingsSystemGameModeSetting(uiState)
    }

    if (settingTitleResId == null || settingTitleResId == R.string.settings_boot_overlay_manual_enabled) SettingsSwitchItem(
        SettingsSwitchSpec(
            checked = uiState.manualDismissBootOverlay,
            enabled = !uiState.busy,
            title = stringResource(R.string.settings_boot_overlay_manual_enabled),
            description = stringResource(R.string.settings_boot_overlay_manual_desc),
            leadingIcon = SettingsLauncherIcons.BootOverlayStyle,
            onCheckedChange = actions.onManualDismissBootOverlayChanged
        )
    )

    if (settingTitleResId == null || settingTitleResId == R.string.settings_compendium_upgrade_touch_fix_enabled) SettingsSwitchItem(
        SettingsSwitchSpec(
            checked = uiState.compendiumUpgradeTouchFixEnabled,
            enabled = !uiState.busy,
            title = stringResource(R.string.settings_compendium_upgrade_touch_fix_enabled),
            description = stringResource(R.string.settings_compendium_upgrade_touch_fix_desc),
            leadingIcon = SettingsLauncherIcons.Touch,
            onCheckedChange = actions.onCompendiumUpgradeTouchFixEnabledChanged
        )
    )

    if (showPerformanceLogsDialog) {
        AlertDialog(
            onDismissRequest = { showPerformanceLogsDialog = false },
            title = { Text(stringResource(R.string.settings_performance_logs_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsActionListItem(
                        title = stringResource(R.string.settings_performance_logs_share),
                        enabled = !uiState.busy,
                        onClick = {
                            showPerformanceLogsDialog = false
                            actions.onSharePerformanceLogs()
                        }
                    )
                    SettingsActionListItem(
                        title = stringResource(R.string.settings_performance_logs_export),
                        enabled = !uiState.busy,
                        onClick = {
                            showPerformanceLogsDialog = false
                            actions.onExportPerformanceLogs()
                        }
                    )
                }
            },
            confirmButton = {
                HapticTextButton(onClick = { showPerformanceLogsDialog = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }

}


@Composable
internal fun SettingsAdvancedRenderSection(
    uiState: SettingsScreenViewModel.UiState,
    actions: AdvancedRenderSettingsActions,
    settingTitleResId: Int? = null,
) {
    val context = LocalContext.current
    val view = LocalView.current
    var heapSliderValue by remember(uiState.selectedJvmHeapMaxMb) {
        mutableFloatStateOf(uiState.selectedJvmHeapMaxMb.toFloat())
    }
    var lastHeapStep by remember(
        uiState.selectedJvmHeapMaxMb,
        uiState.jvmHeapMinMb,
        uiState.jvmHeapStepMb,
    ) {
        mutableIntStateOf(
            heapSliderToStep(
                value = uiState.selectedJvmHeapMaxMb.toFloat(),
                min = uiState.jvmHeapMinMb,
                step = uiState.jvmHeapStepMb,
            )
        )
    }

    if (settingTitleResId == null || settingTitleResId == R.string.settings_renderer_backend_title) {
        Text(
            text = stringResource(R.string.settings_renderer_backend_title),
            style = MaterialTheme.typography.bodyMedium
        )
        SettingsDependencyContent(uiState, SettingsLoadDomain.RENDERER) {
            SettingsSwitchItem(
                SettingsSwitchSpec(
                    checked = uiState.rendererSelectionMode == RendererSelectionMode.AUTO,
                    enabled = !uiState.busy,
                    title = stringResource(R.string.settings_renderer_auto_enabled),
                    description = if (uiState.rendererSelectionMode == RendererSelectionMode.AUTO) {
                        stringResource(
                            R.string.settings_renderer_auto_current,
                            uiState.autoSelectedRendererBackend.displayName,
                            uiState.autoSelectedRendererBackend.briefProsCons(context)
                        )
                    } else {
                        stringResource(
                            R.string.settings_renderer_manual_current,
                            uiState.manualRendererBackend.displayName,
                            uiState.manualRendererBackend.briefProsCons(context)
                        )
                    },
                    leadingIcon = SettingsLauncherIcons.Memory,
                    onCheckedChange = { checked ->
                        actions.onRendererSelectionModeChanged(
                            if (checked) RendererSelectionMode.AUTO else RendererSelectionMode.MANUAL
                        )
                    }
                )
            )
            uiState.rendererFallbackText?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (uiState.rendererSelectionMode == RendererSelectionMode.MANUAL) {
                SettingsManualRendererSetting(uiState, actions)
            }

            if (settingTitleResId == null && uiState.effectiveRendererBackend == RendererBackend.OPENGL_ES_MOBILEGLUES) {
                SettingsActionListItem(
                    title = stringResource(R.string.settings_mobileglues_entry_title),
                    supportingText = stringResource(
                        R.string.settings_mobileglues_entry_summary,
                        uiState.mobileGluesAnglePolicy.displayName(context),
                        uiState.mobileGluesMultidrawMode.displayName(context),
                        uiState.mobileGluesCustomGlVersion.displayName(context)
                    ),
                    leadingIcon = SettingsLauncherIcons.Sliders,
                    enabled = !uiState.busy,
                    onClick = actions.onOpenMobileGluesSettings
                )
            }

            if (settingTitleResId == null) {
                Text(
                    text = stringResource(R.string.settings_render_surface_backend_title),
                    style = MaterialTheme.typography.bodyMedium
                )
                SettingsRenderSurfaceBackendSetting(uiState, actions)
            }
        }
    }

    if (settingTitleResId == null || settingTitleResId == R.string.settings_gpu_resource_guardian_title) {
        SettingsGpuResourceGuardianSetting(uiState, actions)
    }

    if (settingTitleResId == null) SettingsSwitchItem(
        SettingsSwitchSpec(
            checked = uiState.gpuResourceGuardianPressureDownscaleEnabled,
            enabled = !uiState.busy &&
                uiState.gpuResourceGuardianMode != GpuResourceGuardianMode.OFF &&
                uiState.gpuResourceGuardianMode != GpuResourceGuardianMode.LEGACY,
            title = stringResource(
                R.string.settings_gpu_resource_guardian_pressure_downscale_enabled
            ),
            description = stringResource(
                R.string.settings_gpu_resource_guardian_pressure_downscale_desc
            ),
            leadingIcon = SettingsLauncherIcons.Maximize,
            onCheckedChange = actions.onGpuResourceGuardianPressureDownscaleChanged
        )
    )

    if (settingTitleResId == null) {
        val heapEnabled = settingsControlEnabled(!uiState.busy)
        val heapAlpha = if (heapEnabled) 1f else 0.38f
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_jvm_heap_title),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = heapAlpha),
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.settings_jvm_heap_value_mb, heapSliderValue.roundToInt()),
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum",
                ),
                color = MaterialTheme.colorScheme.primary.copy(alpha = heapAlpha),
            )
        }
        Text(
            text = stringResource(R.string.settings_jvm_heap_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = heapAlpha),
        )
        SettingsSlider(
            value = heapSliderValue,
            onValueChange = { value ->
                heapSliderValue = value
                val step = heapSliderToStep(
                    value = value,
                    min = uiState.jvmHeapMinMb,
                    step = uiState.jvmHeapStepMb,
                )
                if (step != lastHeapStep) {
                    lastHeapStep = step
                    performHapticFeedback(view, HapticFeedbackConstants.CLOCK_TICK)
                }
            },
            onValueChangeFinished = { actions.onJvmHeapMaxSelected(heapSliderValue.roundToInt()) },
            valueRange = uiState.jvmHeapMinMb.toFloat()..uiState.jvmHeapMaxMb.toFloat(),
            steps = ((uiState.jvmHeapMaxMb - uiState.jvmHeapMinMb) / uiState.jvmHeapStepMb - 1)
                .coerceAtLeast(0),
            enabled = heapEnabled,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    if (settingTitleResId == null || settingTitleResId == R.string.settings_jvm_tiered_stop_at_level_title) {
        SettingsJvmTieredStopAtLevelSetting(uiState, actions)
    }

    if (settingTitleResId == null || settingTitleResId == R.string.settings_jvm_compressed_pointers_enabled) SettingsSwitchItem(
        SettingsSwitchSpec(
            checked = uiState.compressedPointersEnabled,
            enabled = !uiState.busy,
            title = stringResource(R.string.settings_jvm_compressed_pointers_enabled),
            description = stringResource(R.string.settings_jvm_compressed_pointers_desc),
            leadingIcon = SettingsLauncherIcons.Memory,
            onCheckedChange = actions.onJvmCompressedPointersChanged
        )
    )

    if (settingTitleResId == null || settingTitleResId == R.string.settings_jvm_string_dedup_enabled) SettingsSwitchItem(
        SettingsSwitchSpec(
            checked = uiState.stringDeduplicationEnabled,
            enabled = !uiState.busy,
            title = stringResource(R.string.settings_jvm_string_dedup_enabled),
            description = stringResource(R.string.settings_jvm_string_dedup_desc),
            leadingIcon = SettingsLauncherIcons.FileText,
            onCheckedChange = actions.onJvmStringDeduplicationChanged
        )
    )
}


@Composable
internal fun SettingsManualRendererSetting(
    uiState: SettingsScreenViewModel.UiState,
    actions: AdvancedRenderSettingsActions,
) {
    val context = LocalContext.current
    SettingsDropdownField(
        label = stringResource(R.string.settings_renderer_manual_label),
        valueText = uiState.manualRendererBackend.displayName,
        enabled = !uiState.busy,
        supportingText = stringResource(
            R.string.settings_renderer_manual_supporting,
            uiState.manualRendererBackend.displayName,
            uiState.manualRendererBackend.briefProsCons(context)
        ),
        options = uiState.rendererBackendOptions,
        optionEnabled = { option -> option.available },
        optionLabel = { option -> option.backend.displayName },
        optionDescription = { option ->
            buildList {
                add(option.backend.briefProsCons(context))
                option.reasonText?.let(::add)
            }.joinToString("  ")
        },
        leadingIcon = SettingsLauncherIcons.Memory,
        onOptionSelected = { option -> actions.onManualRendererBackendChanged(option.backend) }
    )
}

@Composable
internal fun SettingsRenderSurfaceBackendSetting(
    uiState: SettingsScreenViewModel.UiState,
    actions: AdvancedRenderSettingsActions,
) {
    val context = LocalContext.current
    SettingsDropdownField(
        label = stringResource(R.string.settings_render_surface_backend_title),
        valueText = uiState.renderSurfaceBackend.displayName(context),
        enabled = !uiState.busy,
        supportingText = if (uiState.surfaceBackendForcedByRenderer) {
            stringResource(
                R.string.settings_renderer_surface_forced,
                uiState.effectiveRenderSurfaceBackend.displayName(context)
            )
        } else {
            stringResource(R.string.settings_render_surface_backend_desc)
        },
        supportingTextColor = if (uiState.surfaceBackendForcedByRenderer) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        options = RenderSurfaceBackend.entries,
        optionLabel = { backend -> backend.displayName(context) },
        leadingIcon = SettingsLauncherIcons.Blur,
        onOptionSelected = actions.onRenderSurfaceBackendChanged
    )
}

@Composable
internal fun SettingsGpuResourceGuardianSetting(
    uiState: SettingsScreenViewModel.UiState,
    actions: AdvancedRenderSettingsActions,
) {
    SettingsChoiceDialogItem(
        SettingsChoiceSpec(
            title = stringResource(R.string.settings_gpu_resource_guardian_title),
            valueText = gpuResourceGuardianModeDisplayName(uiState.gpuResourceGuardianMode),
            enabled = !uiState.busy,
            selectedValue = uiState.gpuResourceGuardianMode,
            options = GpuResourceGuardianMode.entries,
            optionLabel = { mode -> gpuResourceGuardianModeDisplayName(mode) },
            optionDescription = { mode -> gpuResourceGuardianModeDescription(mode) },
            onOptionSelected = actions.onGpuResourceGuardianModeChanged,
            description = stringResource(R.string.settings_gpu_resource_guardian_desc),
            dialogDescription = null,
            leadingIcon = SettingsLauncherIcons.Shield,
        )
    )
}

@Composable
internal fun SettingsJvmTieredStopAtLevelSetting(
    uiState: SettingsScreenViewModel.UiState,
    actions: AdvancedRenderSettingsActions,
) {
    SettingsChoiceDialogItem(
        SettingsChoiceSpec(
            title = stringResource(R.string.settings_jvm_tiered_stop_at_level_title),
            valueText = if (uiState.jvmTieredStopAtLevel == 4) {
                stringResource(R.string.settings_jvm_tiered_stop_at_level_default, 4)
            } else {
                stringResource(R.string.settings_jvm_tiered_stop_at_level_value, uiState.jvmTieredStopAtLevel)
            },
            enabled = !uiState.busy,
            selectedValue = uiState.jvmTieredStopAtLevel,
            options = listOf(1, 2, 3, 4),
            optionLabel = { level ->
                if (level == 4) {
                    stringResource(R.string.settings_jvm_tiered_stop_at_level_default, level)
                } else {
                    stringResource(R.string.settings_jvm_tiered_stop_at_level_value, level)
                }
            },
            onOptionSelected = actions.onJvmTieredStopAtLevelChanged,
            description = stringResource(R.string.settings_jvm_tiered_stop_at_level_desc),
            dialogDescription = null,
            leadingIcon = SettingsLauncherIcons.Zap,
        )
    )
}

@Composable
internal fun SettingsSystemGameModeSetting(uiState: SettingsScreenViewModel.UiState) {
    var showDialog by rememberSaveable { mutableStateOf(false) }
    SettingsActionListItem(
        title = stringResource(R.string.settings_system_game_mode_title),
        supportingText = uiState.systemGameModeDescription,
        trailingText = uiState.systemGameModeDisplayName,
        leadingIcon = SettingsLauncherIcons.Gamepad,
        enabled = !uiState.busy,
        onClick = { showDialog = true },
    )
    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text(stringResource(R.string.settings_system_game_mode_title)) },
            text = {
                Text(
                    listOf(
                        stringResource(R.string.settings_system_game_mode_dialog_current, uiState.systemGameModeDisplayName),
                        uiState.systemGameModeDescription,
                        stringResource(R.string.settings_system_game_mode_dialog_control),
                        stringResource(R.string.settings_system_game_mode_dialog_panel),
                        stringResource(R.string.settings_system_game_mode_dialog_support),
                    ).joinToString("\n\n")
                )
            },
            confirmButton = {
                TextButton(onClick = { showDialog = false }) {
                    Text(stringResource(R.string.settings_system_game_mode_acknowledge))
                }
            },
        )
    }
}

internal fun heapSliderToStep(value: Float, min: Int, step: Int): Int {
    val safeStep = step.coerceAtLeast(1)
    return ((value - min.toFloat()) / safeStep.toFloat()).roundToInt()
}


@Composable
internal fun SettingsCompatibilitySection(
    busy: Boolean,
    onOpenCompatibility: () -> Unit,
) {
    SettingsActionListItem(
        title = stringResource(R.string.compat_settings_open),
        leadingIcon = SettingsLauncherIcons.Shield,
        enabled = !busy,
        onClick = onOpenCompatibility
    )
}


@Composable
internal fun SettingsStatusSection(
    uiState: SettingsScreenViewModel.UiState,
    actions: StatusSettingsActions,
    settingTitleResId: Int? = null,
) {
    val statusPreview = remember(uiState.statusText) {
        uiState.statusText
            .lineSequence()
            .take(3)
            .joinToString("\n")
    }

    if (settingTitleResId == null) SettingsDependencyContent(uiState, SettingsLoadDomain.DIAGNOSTICS,
        SettingsLoadDomain.RENDERER, SettingsLoadDomain.GAME_MODE) {
        Text(
            text = statusPreview,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
    }

    if (settingTitleResId == null || settingTitleResId == R.string.settings_lwjgl_debug_enabled) SettingsSwitchItem(
        SettingsSwitchSpec(
            checked = uiState.lwjglDebugEnabled,
            enabled = !uiState.busy,
            title = stringResource(R.string.settings_lwjgl_debug_enabled),
            description = stringResource(R.string.settings_lwjgl_debug_desc),
            leadingIcon = SettingsLauncherIcons.Bug,
            onCheckedChange = actions.onLwjglDebugChanged
        )
    )
    if (settingTitleResId == null || settingTitleResId == R.string.settings_preload_all_jre_enabled) SettingsSwitchItem(
        SettingsSwitchSpec(
            checked = uiState.preloadAllJreLibrariesEnabled,
            enabled = !uiState.busy,
            title = stringResource(R.string.settings_preload_all_jre_enabled),
            description = stringResource(R.string.settings_preload_all_jre_desc),
            leadingIcon = SettingsLauncherIcons.Memory,
            onCheckedChange = actions.onPreloadAllJreLibrariesChanged
        )
    )
    if (settingTitleResId == null || settingTitleResId == R.string.settings_logcat_capture_enabled) SettingsSwitchItem(
        SettingsSwitchSpec(
            checked = uiState.logcatCaptureEnabled,
            enabled = !uiState.busy,
            title = stringResource(R.string.settings_logcat_capture_enabled),
            description = stringResource(R.string.settings_logcat_capture_desc),
            leadingIcon = SettingsLauncherIcons.FileText,
            onCheckedChange = actions.onLogcatCaptureChanged
        )
    )
    if (settingTitleResId == null || settingTitleResId == R.string.settings_launcher_logcat_capture_enabled) SettingsSwitchItem(
        SettingsSwitchSpec(
            checked = uiState.launcherLogcatCaptureEnabled,
            enabled = !uiState.busy,
            title = stringResource(R.string.settings_launcher_logcat_capture_enabled),
            description = stringResource(R.string.settings_launcher_logcat_capture_desc),
            leadingIcon = SettingsLauncherIcons.FileText,
            onCheckedChange = actions.onLauncherLogcatCaptureChanged
        )
    )
    if (settingTitleResId == null || settingTitleResId == R.string.settings_jvm_logcat_mirror_enabled) SettingsSwitchItem(
        SettingsSwitchSpec(
            checked = uiState.jvmLogcatMirrorEnabled,
            enabled = !uiState.busy,
            title = stringResource(R.string.settings_jvm_logcat_mirror_enabled),
            description = stringResource(R.string.settings_jvm_logcat_mirror_desc),
            leadingIcon = SettingsLauncherIcons.FileText,
            onCheckedChange = actions.onJvmLogcatMirrorChanged
        )
    )
    if (settingTitleResId == null) SettingsSwitchItem(
        SettingsSwitchSpec(
            checked = uiState.gdxPadCursorDebugEnabled,
            enabled = !uiState.busy,
            title = stringResource(R.string.settings_gdx_pad_cursor_debug_enabled),
            description = stringResource(R.string.settings_gdx_pad_cursor_debug_desc),
            leadingIcon = SettingsLauncherIcons.Mouse,
            onCheckedChange = actions.onGdxPadCursorDebugChanged
        )
    )
    if (settingTitleResId == null) SettingsSwitchItem(
        SettingsSwitchSpec(
            checked = uiState.glBridgeSwapHeartbeatDebugEnabled,
            enabled = !uiState.busy,
            title = stringResource(R.string.settings_glbridge_swap_heartbeat_enabled),
            description = stringResource(R.string.settings_glbridge_swap_heartbeat_desc),
            leadingIcon = SettingsLauncherIcons.Activity,
            onCheckedChange = actions.onGlBridgeSwapHeartbeatDebugChanged
        )
    )

    if (settingTitleResId == null) SettingsGroupDivider(startIndent = 0.dp)

    SettingsStatusDialogActions(uiState, settingTitleResId)

    if (settingTitleResId == null || settingTitleResId == R.string.refresh_diagnostics_title ||
        settingTitleResId == R.string.refresh_diagnostics_latest) {
        RefreshRateDiagnosticsSetting(uiState, settingTitleResId)
    }

    if (settingTitleResId == null || settingTitleResId == R.string.settings_agent_workspace_export_title) SettingsActionListItem(
        title = stringResource(R.string.settings_agent_workspace_export_title),
        supportingText = stringResource(R.string.settings_agent_workspace_export_desc),
        leadingIcon = SettingsLauncherIcons.Archive,
        enabled = !uiState.busy,
        onClick = actions.onExportAgentWorkspace,
    )
    if (settingTitleResId == null || settingTitleResId == R.string.settings_developer_clear_junk_files_title) SettingsActionListItem(
        title = stringResource(R.string.settings_developer_clear_junk_files_title),
        supportingText = stringResource(R.string.settings_developer_clear_junk_files_desc),
        leadingIcon = SettingsLauncherIcons.Trash,
        enabled = !uiState.busy,
        onClick = actions.onClearJunkFiles,
    )
}

@Composable
internal fun SettingsStatusDialogActions(
    uiState: SettingsScreenViewModel.UiState,
    settingTitleResId: Int? = null,
) {
    var showStatusDialog by rememberSaveable { mutableStateOf(false) }
    var showLogDialog by rememberSaveable { mutableStateOf(false) }
    var showUnplayableModsDialog by rememberSaveable { mutableStateOf(false) }

    if (settingTitleResId == null || settingTitleResId == R.string.settings_view_full_status) {
        SettingsDependencyContent(uiState, SettingsLoadDomain.DIAGNOSTICS,
            SettingsLoadDomain.RENDERER, SettingsLoadDomain.GAME_MODE) {
            SettingsActionListItem(
                title = stringResource(R.string.settings_view_full_status),
                leadingIcon = SettingsLauncherIcons.FileText,
                enabled = uiState.statusText.isNotBlank(),
                onClick = { showStatusDialog = true }
            )
        }
    }
    if (settingTitleResId == null || settingTitleResId == R.string.settings_view_log_paths) {
        SettingsDependencyContent(uiState, SettingsLoadDomain.DIAGNOSTICS) {
            SettingsActionListItem(
                title = stringResource(R.string.settings_view_log_paths),
                leadingIcon = SettingsLauncherIcons.Archive,
                enabled = uiState.logPathText.isNotBlank(),
                onClick = { showLogDialog = true }
            )
        }
    }
    if (settingTitleResId == null || settingTitleResId == R.string.settings_unplayable_mods_entry_title) {
        SettingsActionListItem(
            title = stringResource(R.string.settings_unplayable_mods_entry_title),
            leadingIcon = SettingsLauncherIcons.Bug,
            enabled = true,
            onClick = { showUnplayableModsDialog = true }
        )
    }

    if (showStatusDialog) {
        val emptyStatusInfo = stringResource(R.string.settings_status_info_empty)
        AlertDialog(
            onDismissRequest = { showStatusDialog = false },
            title = { Text(stringResource(R.string.settings_status_info_title)) },
            text = {
                SettingsDependencyContent(uiState, SettingsLoadDomain.DIAGNOSTICS,
                    SettingsLoadDomain.RENDERER, SettingsLoadDomain.GAME_MODE) {
                    SelectionContainer {
                        Text(
                            text = uiState.statusText.ifBlank { emptyStatusInfo },
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                HapticTextButton(onClick = { showStatusDialog = false }) {
                    Text(stringResource(R.string.common_action_close))
                }
            }
        )
    }

    if (showLogDialog) {
        val emptyLogPaths = stringResource(R.string.settings_log_paths_empty)
        AlertDialog(
            onDismissRequest = { showLogDialog = false },
            title = { Text(stringResource(R.string.settings_log_paths_title)) },
            text = {
                SettingsDependencyContent(uiState, SettingsLoadDomain.DIAGNOSTICS) {
                    SelectionContainer {
                        Text(
                            text = uiState.logPathText.ifBlank { emptyLogPaths },
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                HapticTextButton(onClick = { showLogDialog = false }) {
                    Text(stringResource(R.string.common_action_close))
                }
            }
        )
    }

    if (showUnplayableModsDialog) {
        AlertDialog(
            onDismissRequest = { showUnplayableModsDialog = false },
            title = { Text(stringResource(R.string.settings_unplayable_mods_dialog_title)) },
            text = {
                Text(
                    text = stringResource(R.string.settings_unplayable_mods_dialog_message),
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                HapticTextButton(onClick = { showUnplayableModsDialog = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }
}


@Composable
internal fun gpuResourceGuardianModeDisplayName(mode: GpuResourceGuardianMode): String {
    return stringResource(
        when (mode) {
            GpuResourceGuardianMode.OFF -> R.string.settings_gpu_resource_guardian_mode_off
            GpuResourceGuardianMode.SAFE -> R.string.settings_gpu_resource_guardian_mode_safe
            GpuResourceGuardianMode.AGGRESSIVE -> R.string.settings_gpu_resource_guardian_mode_aggressive
            GpuResourceGuardianMode.ULTRA_AGGRESSIVE ->
                R.string.settings_gpu_resource_guardian_mode_ultra_aggressive
            GpuResourceGuardianMode.LEGACY -> R.string.settings_gpu_resource_guardian_mode_legacy
        }
    )
}


@Composable
internal fun gpuResourceGuardianModeDescription(mode: GpuResourceGuardianMode): String {
    return stringResource(
        when (mode) {
            GpuResourceGuardianMode.OFF -> R.string.settings_gpu_resource_guardian_mode_off_desc
            GpuResourceGuardianMode.SAFE -> R.string.settings_gpu_resource_guardian_mode_safe_desc
            GpuResourceGuardianMode.AGGRESSIVE ->
                R.string.settings_gpu_resource_guardian_mode_aggressive_desc
            GpuResourceGuardianMode.ULTRA_AGGRESSIVE ->
                R.string.settings_gpu_resource_guardian_mode_ultra_aggressive_desc
            GpuResourceGuardianMode.LEGACY -> R.string.settings_gpu_resource_guardian_mode_legacy_desc
        }
    )
}


internal fun RenderSurfaceBackend.displayName(context: Context): String {
    return when (this) {
        RenderSurfaceBackend.SURFACE_VIEW ->
            context.getString(R.string.settings_render_surface_backend_surface_view_short)
        RenderSurfaceBackend.TEXTURE_VIEW ->
            context.getString(R.string.settings_render_surface_backend_texture_view_short)
    }
}


internal fun RendererBackend.briefProsCons(context: Context): String {
    return when (this) {
        RendererBackend.OPENGL_ES_MOBILEGLUES ->
            context.getString(R.string.settings_renderer_pros_cons_mobileglues)
        RendererBackend.OPENGL_ES2_NATIVE ->
            context.getString(R.string.settings_renderer_pros_cons_native)
        RendererBackend.OPENGL_ES2_GL4ES ->
            context.getString(R.string.settings_renderer_pros_cons_gl4es)
        RendererBackend.OPENGL_ES3_DESKTOPGL_ZINK_KOPPER ->
            context.getString(R.string.settings_renderer_pros_cons_kopper)
        RendererBackend.VULKAN_ZINK ->
            context.getString(R.string.settings_renderer_pros_cons_vulkan_zink)
    }
}

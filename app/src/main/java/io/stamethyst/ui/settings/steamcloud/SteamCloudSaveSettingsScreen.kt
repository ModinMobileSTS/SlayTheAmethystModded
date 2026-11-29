package io.stamethyst.ui.settings.steamcloud

import io.stamethyst.ui.settings.baidu.*
import io.stamethyst.ui.settings.common.*
import io.stamethyst.ui.settings.core.*
import io.stamethyst.ui.settings.files.*
import io.stamethyst.ui.settings.first_run.*
import io.stamethyst.ui.settings.mobileglues.*
import io.stamethyst.ui.settings.native_library.*
import io.stamethyst.ui.settings.sections.*
import io.stamethyst.ui.settings.services.*

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import io.stamethyst.ui.LauncherAlertDialog as AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import io.stamethyst.ui.LauncherTopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import io.stamethyst.R
import io.stamethyst.config.SteamCloudSaveMode
import io.stamethyst.navigation.Route
import io.stamethyst.navigation.currentNavigator
import io.stamethyst.ui.Icons
import io.stamethyst.ui.icon.ArrowBack
import kotlinx.coroutines.delay

private const val FORCE_OVERWRITE_CONFIRM_COUNTDOWN_SECONDS = 3

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LauncherSteamCloudSaveSettingsScreen(
    viewModel: SettingsScreenViewModel,
    modifier: Modifier = Modifier,
) {
    val activity = requireNotNull(LocalActivity.current)
    val navigator = currentNavigator
    val uiState = viewModel.uiState

    LaunchedEffect(activity) {
        viewModel.bind(activity)
    }

    Scaffold(
        topBar = {
            LauncherTopAppBar(
                title = { Text(stringResource(R.string.settings_steam_cloud_save_settings_title)) },
                navigationIcon = {
                    IconButton(
                        onClick = navigator::goBack,
                        enabled = !uiState.busy,
                    ) {
                        Icon(
                            imageVector = Icons.ArrowBack,
                            contentDescription = stringResource(R.string.common_content_desc_back),
                        )
                    }
                },
            )
        },
    ) { paddingValues ->
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SteamCloudSaveSettingsCards(
                uiState = uiState,
                onSteamCloudSaveModeChanged = { mode ->
                    viewModel.onSteamCloudSaveModeChanged(activity, mode)
                },
                onOpenSteamCloudSyncBlacklistSettings = {
                    navigator.push(Route.SteamCloudSyncBlacklistSettings)
                },
                onForceIndependentSaveOverwriteCloud = {
                    viewModel.onForceIndependentSaveOverwriteCloud(activity)
                },
            )
        }
    }
}

@Composable
internal fun SteamCloudSaveSettingsCards(
    uiState: SettingsScreenViewModel.UiState,
    onSteamCloudSaveModeChanged: (SteamCloudSaveMode) -> Unit,
    onOpenSteamCloudSyncBlacklistSettings: () -> Unit,
    onForceIndependentSaveOverwriteCloud: () -> Unit,
) = SettingsDependencyContent(
    uiState, SettingsLoadDomain.CONFIGURATION, SettingsLoadDomain.STEAM_ACCOUNT, SettingsLoadDomain.STEAM_SAVES,
) {
    val loggedIn = uiState.steamCloudRefreshTokenConfigured
    var showForceOverwriteConfirmDialog by rememberSaveable { mutableStateOf(false) }
    var overwriteConfirmCountdownSeconds by rememberSaveable { mutableStateOf(0) }

    LaunchedEffect(showForceOverwriteConfirmDialog) {
        if (!showForceOverwriteConfirmDialog) {
            overwriteConfirmCountdownSeconds = 0
            return@LaunchedEffect
        }
        overwriteConfirmCountdownSeconds = FORCE_OVERWRITE_CONFIRM_COUNTDOWN_SECONDS
        while (overwriteConfirmCountdownSeconds > 0) {
            delay(1_000L)
            overwriteConfirmCountdownSeconds -= 1
        }
    }
    val overwriteConfirmEnabled =
        !uiState.busy && !uiState.steamCloudSyncDisabled && overwriteConfirmCountdownSeconds <= 0

    SettingsSectionCard(title = stringResource(R.string.settings_steam_cloud_save_settings_title)) {
        SteamCloudSaveSettingsContent(
            uiState = uiState,
            onSteamCloudSaveModeChanged = onSteamCloudSaveModeChanged,
            onOpenSteamCloudSyncBlacklistSettings = onOpenSteamCloudSyncBlacklistSettings,
        )
    }

    if (loggedIn && uiState.steamCloudSaveMode == SteamCloudSaveMode.STEAM_CLOUD) {
        SteamCloudHistorySyncNoticeCard()
        SettingsSectionCard(
            title = stringResource(
                R.string.settings_steam_cloud_force_independent_override_card_title
            )
        ) {
            SteamCloudForceIndependentOverwritePanel(
                busy = uiState.busy || uiState.steamCloudSyncDisabled,
                onClick = { showForceOverwriteConfirmDialog = true },
            )
        }
    }

    if (showForceOverwriteConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showForceOverwriteConfirmDialog = false },
            title = {
                Text(stringResource(R.string.settings_steam_cloud_force_independent_override_confirm_title))
            },
            text = {
                Text(
                    text = stringResource(R.string.settings_steam_cloud_force_independent_override_confirm_desc),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                Button(
                    enabled = settingsControlEnabled(overwriteConfirmEnabled),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    onClick = {
                        showForceOverwriteConfirmDialog = false
                        onForceIndependentSaveOverwriteCloud()
                    },
                ) {
                    Text(
                        if (overwriteConfirmCountdownSeconds <= 0) {
                            stringResource(R.string.settings_steam_cloud_force_independent_override_confirm_action)
                        } else {
                            stringResource(
                                R.string.settings_steam_cloud_force_independent_override_confirm_action_countdown,
                                overwriteConfirmCountdownSeconds,
                            )
                        }
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !uiState.busy,
                    onClick = { showForceOverwriteConfirmDialog = false },
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
}

@Composable
internal fun SteamCloudSaveSettingsContent(
    uiState: SettingsScreenViewModel.UiState,
    onSteamCloudSaveModeChanged: (SteamCloudSaveMode) -> Unit,
    onOpenSteamCloudSyncBlacklistSettings: () -> Unit,
) {
    val loggedIn = uiState.steamCloudRefreshTokenConfigured

    Text(
        text = stringResource(R.string.settings_steam_cloud_save_settings_desc),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    SteamCloudSaveModeOptionRow(
        selected = uiState.steamCloudSaveMode == SteamCloudSaveMode.INDEPENDENT,
        enabled = !uiState.busy,
        title = stringResource(R.string.settings_steam_cloud_save_mode_independent_title),
        description = stringResource(R.string.settings_steam_cloud_save_mode_independent_desc),
        leadingIcon = SettingsLauncherIcons.Archive,
        onSelect = { onSteamCloudSaveModeChanged(SteamCloudSaveMode.INDEPENDENT) },
    )
    SteamCloudSaveModeOptionRow(
        selected = uiState.steamCloudSaveMode == SteamCloudSaveMode.STEAM_CLOUD,
        enabled = !uiState.busy && loggedIn,
        title = stringResource(R.string.settings_steam_cloud_save_mode_cloud_title),
        description = if (loggedIn) {
            stringResource(R.string.settings_steam_cloud_save_mode_cloud_desc)
        } else {
            stringResource(R.string.settings_steam_cloud_save_mode_cloud_disabled_desc)
        },
        leadingIcon = SettingsLauncherIcons.Cloud,
        onSelect = { onSteamCloudSaveModeChanged(SteamCloudSaveMode.STEAM_CLOUD) },
    )
    if (uiState.steamCloudSaveMode == SteamCloudSaveMode.STEAM_CLOUD) {
        SettingsActionListItem(
            title = stringResource(R.string.settings_steam_cloud_sync_blacklist_title),
            supportingText = stringResource(
                R.string.settings_steam_cloud_sync_blacklist_summary,
                uiState.steamCloudSyncBlacklistPaths.size,
            ),
            leadingIcon = SettingsLauncherIcons.EyeOff,
            enabled = !uiState.busy,
            onClick = onOpenSteamCloudSyncBlacklistSettings,
        )
    }
}

@Composable
private fun SteamCloudSaveModeOptionRow(
    selected: Boolean,
    enabled: Boolean,
    title: String,
    description: String,
    leadingIcon: ImageVector,
    onSelect: () -> Unit,
) {
    val controlEnabled = settingsControlEnabled(enabled)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(enabled = controlEnabled, onClick = onSelect)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = leadingIcon,
            contentDescription = null,
            tint = if (controlEnabled) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
            },
            modifier = Modifier.size(20.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = if (controlEnabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                },
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = if (controlEnabled) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                },
            )
        }
        RadioButton(
            selected = selected,
            enabled = controlEnabled,
            onClick = null,
        )
    }
}

@Composable
private fun SteamCloudHistorySyncNoticeCard() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "ⓘ",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.clearAndSetSemantics { },
            )
            Text(
                text = stringResource(R.string.settings_steam_cloud_history_sync_notice),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun SteamCloudForceIndependentOverwritePanel(
    busy: Boolean,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.errorContainer)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(R.string.settings_steam_cloud_force_independent_override_warning),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onErrorContainer,
        )
        Button(
            enabled = settingsControlEnabled(!busy),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
            ),
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.settings_steam_cloud_force_independent_override_action))
        }
    }
}

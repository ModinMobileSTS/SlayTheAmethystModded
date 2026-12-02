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
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import io.stamethyst.ui.LauncherAlertDialog as AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.stamethyst.R
import io.stamethyst.backend.render.GameResolutionDraft
import io.stamethyst.config.BackBehavior
import io.stamethyst.config.CardPlayOptimizationMode
import io.stamethyst.config.FramePacingMode
import io.stamethyst.config.LauncherConfig
import io.stamethyst.config.SpecialKeyInputMode
import io.stamethyst.config.TouchMouseInteractionMode
import io.stamethyst.config.TouchscreenInputMode
import io.stamethyst.ui.preferences.LauncherPreferences
import io.stamethyst.ui.main.ModSuggestionInfoButton
import kotlin.math.roundToInt


internal data class PerformanceSettingsActions(
    val onGameResolutionSaved: (GameResolutionDraft) -> Unit,
    val onTargetFpsSelected: (Float) -> Unit,
    val onFramePacingModeChanged: (FramePacingMode) -> Unit,
    val onRamSaverEnabledChanged: (Boolean) -> Unit,
    val onMtsPatchCacheEnabledChanged: (Boolean) -> Unit,
    val onOpenMtsCacheOptimizations: () -> Unit = {},
    val onOpenPerformanceOverlay: () -> Unit = {},
)


internal data class GameplayDisplaySettingsActions(
    val onHideEnemyPanelWhileTargetingChanged: (Boolean) -> Unit = {},
    val onGameplayFontScaleChanged: (Float) -> Unit,
    val onGameplayLargerUiChanged: (Boolean) -> Unit,
    val onKeepScreenOnTimeoutSelected: (Int) -> Unit,
)


internal data class InputSettingsActions(
    val onBackBehaviorChanged: (BackBehavior) -> Unit,
    val onTouchscreenInputModeChanged: (TouchscreenInputMode) -> Unit,
    val onCardPlayOptimizationModeChanged: (CardPlayOptimizationMode) -> Unit,
    val onTouchIndicatorEnabledChanged: (Boolean) -> Unit,
    val onSpecialKeyInputModeChanged: (SpecialKeyInputMode) -> Unit,
    val onTouchMouseInteractionModeChanged: (TouchMouseInteractionMode) -> Unit,
    val onTouchDoubleClickAsRightClickChanged: (Boolean) -> Unit,
    val onIgnoreLongPressRightClickWhilePlayingCardChanged: (Boolean) -> Unit,
    val onBuiltInSoftKeyboardChanged: (Boolean) -> Unit,
    val onAutoPopupKeyboardChanged: (Boolean) -> Unit,
    val onFloatingToolButtonChanged: (String, Boolean) -> Unit,
    val onHapticFeedbackChanged: (Boolean) -> Unit,
    val onAutoSwitchLeftAfterRightClickChanged: (Boolean) -> Unit,
)


internal data class InputBasicsSettingsActions(
    val onBackBehaviorChanged: (BackBehavior) -> Unit,
    val onTouchscreenInputModeChanged: (TouchscreenInputMode) -> Unit,
    val onTouchIndicatorEnabledChanged: (Boolean) -> Unit,
    val onIgnoreLongPressRightClickWhilePlayingCardChanged: (Boolean) -> Unit,
    val onHapticFeedbackChanged: (Boolean) -> Unit,
)


internal data class FloatingMouseSettingsActions(
    val onSpecialKeyInputModeChanged: (SpecialKeyInputMode) -> Unit,
    val onTouchMouseInteractionModeChanged: (TouchMouseInteractionMode) -> Unit,
    val onBuiltInSoftKeyboardChanged: (Boolean) -> Unit,
    val onAutoPopupKeyboardChanged: (Boolean) -> Unit,
    val onFloatingToolButtonChanged: (String, Boolean) -> Unit,
    val onAutoSwitchLeftAfterRightClickChanged: (Boolean) -> Unit,
)


@Composable
internal fun SettingsPerformanceSection(
    uiState: SettingsScreenViewModel.UiState,
    actions: PerformanceSettingsActions,
    settingTitleResId: Int? = null,
    groupTitle: String? = null,
) {
    val context = LocalContext.current
    var targetFpsSliderValue by remember(uiState.selectedTargetFps) {
        mutableFloatStateOf(targetFpsToSliderValue(uiState.selectedTargetFps))
    }
    var showFpsRecommendationDialog by rememberSaveable { mutableStateOf(false) }
    var displayRefreshRateHz by remember(context) {
        mutableFloatStateOf(readDefaultDisplayRefreshRateHz(context))
    }
    val displayManager = remember(context, settingTitleResId) {
        if (settingTitleResId == null || settingTitleResId == R.string.settings_target_fps_title) {
            context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        } else {
            null
        }
    }

    DisposableEffect(displayManager, context) {
        if (displayManager == null) {
            onDispose { }
        } else {
            val listener = object : DisplayManager.DisplayListener {
                override fun onDisplayAdded(displayId: Int) = Unit
                override fun onDisplayRemoved(displayId: Int) = Unit
                override fun onDisplayChanged(displayId: Int) {
                    if (displayId == Display.DEFAULT_DISPLAY) {
                        displayRefreshRateHz = readDefaultDisplayRefreshRateHz(context)
                    }
                }
            }
            displayManager.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
            onDispose { displayManager.unregisterDisplayListener(listener) }
        }
    }

    val targetFpsControl: @Composable () -> Unit = {
        val sliderTargetFps = targetFpsFromSliderValue(targetFpsSliderValue)
        val targetFpsDescription = if (sliderTargetFps == LauncherConfig.UNLIMITED_TARGET_FPS) {
            stringResource(R.string.settings_target_fps_unlimited)
        } else {
            stringResource(R.string.settings_target_fps_option, sliderTargetFps)
        }
        val controlEnabled = settingsControlEnabled(!uiState.busy)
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
                Icon(
                    imageVector = SettingsLauncherIcons.Gauge,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
                    modifier = Modifier.size(20.dp),
                )
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.settings_target_fps_title),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha),
                    )
                    ModSuggestionInfoButton(
                        enabled = !uiState.busy && displayRefreshRateHz > 0f,
                        contentDescription = stringResource(R.string.settings_target_fps_recommendation_button),
                        onClick = { showFpsRecommendationDialog = true },
                    )
                }
                Text(
                    text = targetFpsDescription,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum",
                    ),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = contentAlpha),
                )
            }
            Box(modifier = Modifier.fillMaxWidth().padding(start = 34.dp)) {
                SettingsDiscreteSlider(
                    value = targetFpsSliderValue,
                    onValueChange = { targetFpsSliderValue = it },
                    onValueChangeFinished = {
                        actions.onTargetFpsSelected(targetFpsFromSliderValue(targetFpsSliderValue).toFloat())
                    },
                    valueRange = 0f..LauncherConfig.MAX_TARGET_FPS.toFloat(),
                    steps = LauncherConfig.MAX_TARGET_FPS / LauncherConfig.TARGET_FPS_STEP - 1,
                    enabled = controlEnabled,
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics {
                            stateDescription = targetFpsDescription
                        },
                )
            }
        }
    }

    if (settingTitleResId == null) {
        SettingsGroup(
            title = groupTitle,
            topSpacing = 0.dp,
            dividerStartIndent = 50.dp,
        ) {
            item {
                SettingsSwitchItem(
                    SettingsSwitchSpec(
                        checked = uiState.ramSaverEnabled,
                        enabled = !uiState.busy,
                        title = stringResource(R.string.settings_ram_saver_title),
                        description = stringResource(R.string.settings_ram_saver_desc),
                        onCheckedChange = actions.onRamSaverEnabledChanged,
                        chipText = stringResource(R.string.settings_ram_saver_experimental_chip),
                        leadingIcon = SettingsLauncherIcons.Memory,
                    )
                )
            }
            item {
                SettingsSwitchItem(
                    SettingsSwitchSpec(
                        checked = uiState.mtsPatchCacheEnabled,
                        enabled = !uiState.busy,
                        title = stringResource(R.string.settings_mts_patch_cache_title),
                        description = stringResource(R.string.settings_mts_patch_cache_desc),
                        onCheckedChange = actions.onMtsPatchCacheEnabledChanged,
                        chipText = stringResource(R.string.settings_ram_saver_experimental_chip),
                        leadingIcon = SettingsLauncherIcons.Zap,
                    )
                )
            }
            if (uiState.mtsPatchCacheEnabled) {
                item {
                    SettingsActionListItem(
                        title = stringResource(R.string.settings_mts_cache_optimizations_title),
                        supportingText = stringResource(R.string.settings_mts_cache_optimizations_entry_desc),
                        leadingIcon = SettingsLauncherIcons.Sliders,
                        enabled = !uiState.busy,
                        onClick = actions.onOpenMtsCacheOptimizations,
                    )
                }
            }
            item {
                ForceHighRefreshRateSetting(enabled = !uiState.busy)
            }
            item {
                GameResolutionSetting(uiState, actions.onGameResolutionSaved)
            }
            item {
                targetFpsControl()
            }
            item {
                SettingsChoiceDialogItem(
                    SettingsChoiceSpec(
                        title = stringResource(R.string.settings_frame_pacing_mode_title),
                        valueText = framePacingModeDisplayName(uiState.framePacingMode),
                        enabled = !uiState.busy,
                        selectedValue = uiState.framePacingMode,
                        options = FramePacingMode.entries,
                        optionLabel = { mode -> framePacingModeDisplayName(mode) },
                        onOptionSelected = actions.onFramePacingModeChanged,
                        description = stringResource(R.string.settings_frame_pacing_mode_hint),
                        dialogDescription = null,
                        leadingIcon = SettingsLauncherIcons.Activity,
                    )
                )
            }
            item {
                SettingsActionListItem(
                    enabled = !uiState.busy,
                    title = stringResource(R.string.settings_performance_overlay_enabled),
                    supportingText = stringResource(R.string.performance_overlay_entry_desc),
                    leadingIcon = SettingsLauncherIcons.Gauge,
                    onClick = actions.onOpenPerformanceOverlay,
                )
            }
        }
    } else {
        when (settingTitleResId) {
            R.string.settings_ram_saver_title -> SettingsSwitchItem(
                SettingsSwitchSpec(
                    checked = uiState.ramSaverEnabled,
                    enabled = !uiState.busy,
                    title = stringResource(R.string.settings_ram_saver_title),
                    description = stringResource(R.string.settings_ram_saver_desc),
                    onCheckedChange = actions.onRamSaverEnabledChanged,
                    chipText = stringResource(R.string.settings_ram_saver_experimental_chip),
                    leadingIcon = SettingsLauncherIcons.Memory,
                )
            )
            R.string.settings_mts_patch_cache_title -> SettingsSwitchItem(
                SettingsSwitchSpec(
                    checked = uiState.mtsPatchCacheEnabled,
                    enabled = !uiState.busy,
                    title = stringResource(R.string.settings_mts_patch_cache_title),
                    description = stringResource(R.string.settings_mts_patch_cache_desc),
                    onCheckedChange = actions.onMtsPatchCacheEnabledChanged,
                    chipText = stringResource(R.string.settings_ram_saver_experimental_chip),
                    leadingIcon = SettingsLauncherIcons.Zap,
                )
            )
            R.string.settings_force_high_refresh_rate_title ->
                ForceHighRefreshRateSetting(enabled = !uiState.busy)
            R.string.settings_game_resolution_title ->
                GameResolutionSetting(uiState, actions.onGameResolutionSaved)
            R.string.settings_target_fps_title -> targetFpsControl()
            R.string.settings_frame_pacing_mode_title -> SettingsChoiceDialogItem(
                SettingsChoiceSpec(
                    title = stringResource(R.string.settings_frame_pacing_mode_title),
                    valueText = framePacingModeDisplayName(uiState.framePacingMode),
                    enabled = !uiState.busy,
                    selectedValue = uiState.framePacingMode,
                    options = FramePacingMode.entries,
                    optionLabel = { mode -> framePacingModeDisplayName(mode) },
                    onOptionSelected = actions.onFramePacingModeChanged,
                    description = stringResource(R.string.settings_frame_pacing_mode_hint),
                    dialogDescription = null,
                    leadingIcon = SettingsLauncherIcons.Activity,
                )
            )
            R.string.settings_performance_overlay_enabled -> SettingsActionListItem(
                enabled = !uiState.busy,
                title = stringResource(R.string.settings_performance_overlay_enabled),
                supportingText = stringResource(R.string.performance_overlay_entry_desc),
                leadingIcon = SettingsLauncherIcons.Gauge,
                onClick = actions.onOpenPerformanceOverlay,
            )
        }
    }

    if (showFpsRecommendationDialog) {
        val recommendedTargetFps = recommendTargetFps(displayRefreshRateHz)
        AlertDialog(
            onDismissRequest = { showFpsRecommendationDialog = false },
            title = { Text(stringResource(R.string.settings_target_fps_recommendation_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.settings_target_fps_recommendation_message,
                        displayRefreshRateHz,
                        recommendedTargetFps,
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        actions.onTargetFpsSelected(recommendedTargetFps.toFloat())
                        showFpsRecommendationDialog = false
                    }
                ) {
                    Text(stringResource(R.string.settings_target_fps_set_recommended))
                }
            },
            dismissButton = {
                TextButton(onClick = { showFpsRecommendationDialog = false }) {
                    Text(stringResource(R.string.settings_target_fps_recommendation_confirm))
                }
            },
        )
    }
}

@Composable
internal fun SettingsKeepScreenOnTimeoutSetting(
    uiState: SettingsScreenViewModel.UiState,
    actions: GameplayDisplaySettingsActions,
) {
    SettingsDropdownField(
        label = stringResource(R.string.settings_keep_screen_on_timeout_title),
        valueText = keepScreenOnTimeoutDisplayName(uiState.keepScreenOnTimeoutMinutes),
        enabled = !uiState.busy,
        options = uiState.keepScreenOnTimeoutMinuteOptions,
        optionLabel = { timeoutMinutes -> keepScreenOnTimeoutDisplayName(timeoutMinutes) },
        leadingIcon = SettingsLauncherIcons.Sun,
        onOptionSelected = actions.onKeepScreenOnTimeoutSelected,
    )
}

@Composable
internal fun SettingsCardPlayOptimizationSetting(
    uiState: SettingsScreenViewModel.UiState,
    actions: InputSettingsActions,
) {
    SettingsDropdownField(
        label = stringResource(R.string.settings_card_play_optimization_title),
        valueText = uiState.cardPlayOptimizationMode.displayName(),
        enabled = !uiState.busy && uiState.touchscreenInputMode.touchscreenEnabled,
        options = CardPlayOptimizationMode.entries,
        optionLabel = { mode -> mode.displayName() },
        optionDescription = { mode -> mode.description() },
        leadingIcon = SettingsLauncherIcons.Touch,
        onOptionSelected = actions.onCardPlayOptimizationModeChanged,
    )
}

@Composable
internal fun SettingsBackBehaviorSetting(
    uiState: SettingsScreenViewModel.UiState,
    onChanged: (BackBehavior) -> Unit,
) {
    SettingsChoiceDialogItem(
        SettingsChoiceSpec(
            title = stringResource(R.string.settings_back_behavior_title),
            valueText = backBehaviorDisplayName(uiState.backBehavior),
            enabled = !uiState.busy,
            selectedValue = uiState.backBehavior,
            options = BackBehavior.entries,
            optionLabel = { behavior -> backBehaviorDisplayName(behavior) },
            onOptionSelected = onChanged,
            dialogDescription = stringResource(R.string.settings_back_behavior_desc),
            leadingIcon = SettingsLauncherIcons.Back,
        )
    )
}

@Composable
internal fun SettingsTouchscreenInputModeSetting(
    uiState: SettingsScreenViewModel.UiState,
    onChanged: (TouchscreenInputMode) -> Unit,
) {
    SettingsDropdownField(
        label = stringResource(R.string.settings_touchscreen_mode_title),
        valueText = uiState.touchscreenInputMode.displayName(),
        enabled = !uiState.busy,
        options = TouchscreenInputMode.entries,
        optionLabel = { mode -> mode.displayName() },
        optionDescription = { mode -> mode.description() },
        leadingIcon = SettingsLauncherIcons.Touch,
        onOptionSelected = onChanged,
    )
}

@Composable
internal fun SettingsSpecialKeyInputModeSetting(
    uiState: SettingsScreenViewModel.UiState,
    onChanged: (SpecialKeyInputMode) -> Unit,
) {
    SettingsDropdownField(
        label = stringResource(R.string.settings_special_key_input_mode_title),
        valueText = uiState.specialKeyInputMode.displayName(),
        enabled = !uiState.busy,
        supportingText = stringResource(R.string.settings_special_key_input_mode_desc),
        options = SpecialKeyInputMode.entries,
        optionLabel = { mode -> mode.displayName() },
        optionDescription = { mode -> mode.description() },
        leadingIcon = SettingsLauncherIcons.Gamepad,
        onOptionSelected = onChanged,
    )
}

@Composable
internal fun SettingsTouchMouseInteractionSetting(
    uiState: SettingsScreenViewModel.UiState,
    onChanged: (TouchMouseInteractionMode) -> Unit,
) {
    SettingsDropdownField(
        label = stringResource(R.string.settings_touch_mouse_interaction_label),
        valueText = uiState.touchMouseInteractionMode.displayName(),
        enabled = !uiState.busy && uiState.specialKeyInputMode == SpecialKeyInputMode.LEGACY_FLOATING_WINDOW,
        supportingText = stringResource(R.string.settings_touch_mouse_interaction_desc),
        options = TouchMouseInteractionMode.entries,
        optionLabel = { mode -> mode.displayName() },
        optionDescription = { mode -> mode.description() },
        leadingIcon = SettingsLauncherIcons.Mouse,
        onOptionSelected = onChanged,
    )
}

internal fun targetFpsToSliderValue(targetFps: Float): Float {
    return if (targetFps <= 0f) {
        LauncherConfig.MAX_TARGET_FPS.toFloat()
    } else {
        (targetFps - LauncherConfig.MIN_TARGET_FPS)
            .coerceIn(0f, (LauncherConfig.MAX_TARGET_FPS - LauncherConfig.TARGET_FPS_STEP).toFloat())
    }
}

internal fun targetFpsFromSliderValue(sliderValue: Float): Int {
    val snappedValue = (sliderValue / LauncherConfig.TARGET_FPS_STEP).roundToInt() *
        LauncherConfig.TARGET_FPS_STEP
    return if (snappedValue >= LauncherConfig.MAX_TARGET_FPS) {
        LauncherConfig.UNLIMITED_TARGET_FPS
    } else {
        snappedValue + LauncherConfig.MIN_TARGET_FPS
    }
}

internal fun recommendTargetFps(refreshRateHz: Float): Int {
    val steppedRecommendation = (refreshRateHz * 1.5f / LauncherConfig.TARGET_FPS_STEP)
        .roundToInt() * LauncherConfig.TARGET_FPS_STEP
    return steppedRecommendation.coerceIn(LauncherConfig.MIN_TARGET_FPS, LauncherConfig.MAX_TARGET_FPS)
}

private fun readDefaultDisplayRefreshRateHz(context: Context): Float {
    return runCatching {
        val manager = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        @Suppress("DEPRECATION")
        manager?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate
    }.getOrNull()?.takeIf { it > 0f && !it.isNaN() } ?: 0f
}


@Composable
internal fun SettingsGameplayDisplaySection(
    uiState: SettingsScreenViewModel.UiState,
    actions: GameplayDisplaySettingsActions,
    settingTitleResId: Int? = null,
    groupTitle: String? = null,
) {
    var gameplayFontScaleSliderValue by remember(uiState.gameplayFontScale) {
        mutableFloatStateOf(uiState.gameplayFontScale)
    }

    val fontScaleControl: @Composable () -> Unit = {
        val controlEnabled = settingsControlEnabled(!uiState.busy)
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
                Icon(
                    imageVector = SettingsLauncherIcons.Type,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(R.string.settings_gameplay_font_scale_title),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha),
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = stringResource(
                        R.string.settings_gameplay_font_scale_value,
                        GameplaySettingsService.formatFontScale(gameplayFontScaleSliderValue),
                    ),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum",
                    ),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = contentAlpha),
                )
            }
            Text(
                text = stringResource(R.string.settings_gameplay_font_scale_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
                modifier = Modifier.padding(start = 34.dp),
            )
            Box(modifier = Modifier.fillMaxWidth().padding(start = 34.dp)) {
                SettingsDiscreteSlider(
                    value = gameplayFontScaleSliderValue,
                    onValueChange = { value ->
                        gameplayFontScaleSliderValue = GameplaySettingsService.normalizeFontScale(value)
                    },
                    onValueChangeFinished = { actions.onGameplayFontScaleChanged(gameplayFontScaleSliderValue) },
                    valueRange = GameplaySettingsService.MIN_FONT_SCALE..GameplaySettingsService.MAX_FONT_SCALE,
                    steps = (
                        (GameplaySettingsService.MAX_FONT_SCALE - GameplaySettingsService.MIN_FONT_SCALE) /
                            GameplaySettingsService.FONT_SCALE_STEP
                        ).roundToInt() - 1,
                    enabled = controlEnabled,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    if (settingTitleResId == null) {
        SettingsGroup(
            title = groupTitle,
            dividerStartIndent = 50.dp,
        ) {
            item {
                SettingsSwitchItem(
                    SettingsSwitchSpec(
                        checked = uiState.hideEnemyPanelWhileTargeting,
                        enabled = !uiState.busy,
                        title = stringResource(R.string.settings_hide_enemy_panel_while_targeting),
                        description = stringResource(R.string.settings_hide_enemy_panel_while_targeting_desc),
                        leadingIcon = SettingsLauncherIcons.EyeOff,
                        onCheckedChange = actions.onHideEnemyPanelWhileTargetingChanged,
                    )
                )
            }
            item {
                SettingsSwitchItem(
                    SettingsSwitchSpec(
                        checked = uiState.gameplayLargerUiEnabled,
                        enabled = !uiState.busy,
                        title = stringResource(R.string.settings_gameplay_larger_ui_enabled),
                        description = stringResource(R.string.settings_gameplay_larger_ui_desc),
                        leadingIcon = SettingsLauncherIcons.Maximize,
                        onCheckedChange = actions.onGameplayLargerUiChanged,
                    )
                )
            }
            item { fontScaleControl() }
            item { SettingsKeepScreenOnTimeoutSetting(uiState, actions) }
        }
    } else {
        when (settingTitleResId) {
            R.string.settings_hide_enemy_panel_while_targeting -> SettingsSwitchItem(
                SettingsSwitchSpec(
                    checked = uiState.hideEnemyPanelWhileTargeting,
                    enabled = !uiState.busy,
                    title = stringResource(R.string.settings_hide_enemy_panel_while_targeting),
                    description = stringResource(R.string.settings_hide_enemy_panel_while_targeting_desc),
                    leadingIcon = SettingsLauncherIcons.EyeOff,
                    onCheckedChange = actions.onHideEnemyPanelWhileTargetingChanged,
                )
            )
            R.string.settings_gameplay_larger_ui_enabled -> SettingsSwitchItem(
                SettingsSwitchSpec(
                    checked = uiState.gameplayLargerUiEnabled,
                    enabled = !uiState.busy,
                    title = stringResource(R.string.settings_gameplay_larger_ui_enabled),
                    description = stringResource(R.string.settings_gameplay_larger_ui_desc),
                    leadingIcon = SettingsLauncherIcons.Maximize,
                    onCheckedChange = actions.onGameplayLargerUiChanged,
                )
            )
            R.string.settings_gameplay_font_scale_title -> fontScaleControl()
            R.string.settings_keep_screen_on_timeout_title ->
                SettingsKeepScreenOnTimeoutSetting(uiState, actions)
        }
    }
}

@Composable
internal fun SettingsPlayerNameAction(
    uiState: SettingsScreenViewModel.UiState,
    onPlayerNameChanged: (String) -> Boolean,
) {
    var showPlayerNameDialog by rememberSaveable { mutableStateOf(false) }
    var pendingPlayerName by rememberSaveable { mutableStateOf(uiState.playerName) }

    SettingsActionListItem(
        title = stringResource(R.string.settings_player_name_dialog_title),
        trailingText = uiState.playerName,
        leadingIcon = SettingsLauncherIcons.User,
        enabled = !uiState.busy,
        onClick = {
            pendingPlayerName = uiState.playerName
            showPlayerNameDialog = true
        }
    )

    if (showPlayerNameDialog) {
        AlertDialog(
            onDismissRequest = { showPlayerNameDialog = false },
            title = { Text(stringResource(R.string.settings_player_name_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pendingPlayerName,
                        onValueChange = { pendingPlayerName = it },
                        singleLine = true,
                        enabled = settingsControlEnabled(!uiState.busy),
                        label = { Text(stringResource(R.string.settings_player_name_hint)) }
                    )
                    Text(
                        text = stringResource(R.string.settings_player_name_dialog_message),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                HapticTextButton(
                    onClick = {
                        if (onPlayerNameChanged(pendingPlayerName)) {
                            showPlayerNameDialog = false
                        }
                    }
                ) {
                    Text(stringResource(R.string.main_folder_dialog_confirm))
                }
            },
            dismissButton = {
                HapticTextButton(onClick = { showPlayerNameDialog = false }) {
                    Text(stringResource(R.string.main_folder_dialog_cancel))
                }
            }
        )
    }
}


@Composable
internal fun SettingsInputSection(
    uiState: SettingsScreenViewModel.UiState,
    actions: InputSettingsActions,
    settingTitleResId: Int? = null,
    groupTitle: String? = null,
) {
    if (settingTitleResId == null) {
        val useLegacyFloatingWindow =
            uiState.specialKeyInputMode == SpecialKeyInputMode.LEGACY_FLOATING_WINDOW
        val useBuiltInTools =
            uiState.specialKeyInputMode == SpecialKeyInputMode.BUILT_IN_MOD
        val toolsEnabled = !uiState.busy && (useLegacyFloatingWindow || useBuiltInTools)
        var showFloatingToolButtonDialog by rememberSaveable { mutableStateOf(false) }

        SettingsGroup(
            title = groupTitle ?: stringResource(R.string.settings_input_basic_title),
            dividerStartIndent = 50.dp,
        ) {
            item { SettingsCardPlayOptimizationSetting(uiState, actions) }
            item {
                SettingsSwitchItem(
                    SettingsSwitchSpec(
                        checked = uiState.touchDoubleClickAsRightClick,
                        enabled = !uiState.busy,
                        title = stringResource(R.string.settings_touch_double_click_as_right_click_enabled),
                        leadingIcon = SettingsLauncherIcons.Mouse,
                        onCheckedChange = actions.onTouchDoubleClickAsRightClickChanged,
                    )
                )
            }
            if (uiState.touchDoubleClickAsRightClick) {
                item {
                    SettingsSwitchItem(
                        SettingsSwitchSpec(
                            checked = uiState.ignoreLongPressRightClickWhilePlayingCard,
                            enabled = !uiState.busy && uiState.touchDoubleClickAsRightClick,
                            title = stringResource(R.string.settings_ignore_long_press_right_click_while_playing_card_enabled),
                            description = stringResource(R.string.settings_ignore_long_press_right_click_while_playing_card_desc),
                            leadingIcon = SettingsLauncherIcons.Touch,
                            onCheckedChange = actions.onIgnoreLongPressRightClickWhilePlayingCardChanged
                        )
                    )
                }
            }
            item { SettingsSpecialKeyInputModeSetting(uiState, actions.onSpecialKeyInputModeChanged) }
            if (useLegacyFloatingWindow) {
                item { SettingsTouchMouseInteractionSetting(uiState, actions.onTouchMouseInteractionModeChanged) }
            }
            if (useLegacyFloatingWindow || useBuiltInTools) {
                item {
                    SettingsSwitchItem(
                        SettingsSwitchSpec(
                            checked = uiState.builtInSoftKeyboardEnabled,
                            enabled = toolsEnabled,
                            title = stringResource(R.string.settings_built_in_soft_keyboard_enabled),
                            description = stringResource(R.string.settings_built_in_soft_keyboard_desc),
                            leadingIcon = SettingsLauncherIcons.Keyboard,
                            onCheckedChange = actions.onBuiltInSoftKeyboardChanged
                        )
                    )
                }
                item {
                    SettingsSwitchItem(
                        SettingsSwitchSpec(
                            checked = uiState.autoPopupKeyboardEnabled,
                            enabled = toolsEnabled,
                            title = stringResource(R.string.settings_auto_popup_keyboard_enabled),
                            description = stringResource(R.string.settings_auto_popup_keyboard_desc),
                            leadingIcon = SettingsLauncherIcons.Keyboard,
                            onCheckedChange = actions.onAutoPopupKeyboardChanged
                        )
                    )
                }
                item {
                    SettingsSwitchItem(
                        SettingsSwitchSpec(
                            checked = uiState.autoSwitchLeftAfterRightClick,
                            enabled = toolsEnabled,
                            title = stringResource(R.string.settings_auto_switch_left_enabled),
                            leadingIcon = SettingsLauncherIcons.Mouse,
                            onCheckedChange = actions.onAutoSwitchLeftAfterRightClickChanged
                        )
                    )
                }
            }
            if (useBuiltInTools) {
                item {
                    SettingsActionListItem(
                        title = stringResource(R.string.settings_floating_tool_buttons_title),
                        leadingIcon = SettingsLauncherIcons.Sliders,
                        enabled = !uiState.busy,
                        onClick = { showFloatingToolButtonDialog = true },
                    )
                }
            }
            item { SettingsBackBehaviorSetting(uiState, actions.onBackBehaviorChanged) }
            item { SettingsTouchscreenInputModeSetting(uiState, actions.onTouchscreenInputModeChanged) }
            item {
                SettingsSwitchItem(
                    SettingsSwitchSpec(
                        checked = uiState.touchIndicatorEnabled,
                        enabled = !uiState.busy && uiState.touchscreenInputMode.touchscreenEnabled,
                        title = stringResource(R.string.settings_touch_indicator_enabled),
                        description = stringResource(R.string.settings_touch_indicator_desc),
                        leadingIcon = SettingsLauncherIcons.Touch,
                        onCheckedChange = actions.onTouchIndicatorEnabledChanged
                    )
                )
            }
            item {
                SettingsSwitchItem(
                    SettingsSwitchSpec(
                        checked = uiState.hapticFeedbackEnabled,
                        enabled = !uiState.busy,
                        title = stringResource(R.string.settings_haptic_feedback_enabled),
                        description = stringResource(R.string.settings_haptic_feedback_desc),
                        leadingIcon = SettingsLauncherIcons.Vibrate,
                        onCheckedChange = actions.onHapticFeedbackChanged
                    )
                )
            }
        }

        if (showFloatingToolButtonDialog) {
            FloatingToolButtonsDialog(
                uiState = uiState,
                onFloatingToolButtonChanged = actions.onFloatingToolButtonChanged,
                onDismiss = { showFloatingToolButtonDialog = false },
            )
        }
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (settingTitleResId == R.string.settings_card_play_optimization_title) {
            SettingsCardPlayOptimizationSetting(uiState, actions)
        }
        if (settingTitleResId == R.string.settings_touch_double_click_as_right_click_enabled) {
            SettingsSwitchItem(
                SettingsSwitchSpec(
                    checked = uiState.touchDoubleClickAsRightClick,
                    enabled = !uiState.busy,
                    title = stringResource(R.string.settings_touch_double_click_as_right_click_enabled),
                    leadingIcon = SettingsLauncherIcons.Touch,
                    onCheckedChange = actions.onTouchDoubleClickAsRightClickChanged,
                )
            )
        }
        if (settingTitleResId == R.string.settings_ignore_long_press_right_click_while_playing_card_enabled) {
            SettingsSwitchItem(
                SettingsSwitchSpec(
                    checked = uiState.ignoreLongPressRightClickWhilePlayingCard,
                    enabled = !uiState.busy && uiState.touchDoubleClickAsRightClick,
                    title = stringResource(R.string.settings_ignore_long_press_right_click_while_playing_card_enabled),
                    description = stringResource(R.string.settings_ignore_long_press_right_click_while_playing_card_desc),
                    leadingIcon = SettingsLauncherIcons.EyeOff,
                    onCheckedChange = actions.onIgnoreLongPressRightClickWhilePlayingCardChanged
                )
            )
        }
        SettingsFloatingMouseSection(
            uiState = uiState,
            settingTitleResId = settingTitleResId,
            actions = FloatingMouseSettingsActions(
                onSpecialKeyInputModeChanged = actions.onSpecialKeyInputModeChanged,
                onTouchMouseInteractionModeChanged = actions.onTouchMouseInteractionModeChanged,
                onBuiltInSoftKeyboardChanged = actions.onBuiltInSoftKeyboardChanged,
                onAutoPopupKeyboardChanged = actions.onAutoPopupKeyboardChanged,
                onFloatingToolButtonChanged = actions.onFloatingToolButtonChanged,
                onAutoSwitchLeftAfterRightClickChanged = actions.onAutoSwitchLeftAfterRightClickChanged,
            ),
        )
        SettingsInputBasicsSection(
            uiState = uiState,
            settingTitleResId = settingTitleResId,
            actions = InputBasicsSettingsActions(
                onBackBehaviorChanged = actions.onBackBehaviorChanged,
                onTouchscreenInputModeChanged = actions.onTouchscreenInputModeChanged,
                onTouchIndicatorEnabledChanged = actions.onTouchIndicatorEnabledChanged,
                onIgnoreLongPressRightClickWhilePlayingCardChanged =
                    actions.onIgnoreLongPressRightClickWhilePlayingCardChanged,
                onHapticFeedbackChanged = actions.onHapticFeedbackChanged,
            ),
        )
    }
}

@Composable
private fun FloatingToolButtonsDialog(
    uiState: SettingsScreenViewModel.UiState,
    onFloatingToolButtonChanged: (String, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val optionalButtons = LauncherConfig.FLOATING_TOOL_BUTTON_IDS.map { buttonId ->
        buttonId to requireNotNull(FLOATING_TOOL_BUTTON_LABELS[buttonId]) {
            "Missing label for floating tool button id '$buttonId'"
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_floating_tool_buttons_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                optionalButtons.forEach { (buttonId, labelRes) ->
                    SettingsSwitchItem(
                        SettingsSwitchSpec(
                            checked = buttonId in uiState.floatingToolButtons,
                            enabled = !uiState.busy,
                            title = stringResource(labelRes),
                            onCheckedChange = { enabled ->
                                onFloatingToolButtonChanged(buttonId, enabled)
                            },
                        )
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(android.R.string.ok))
            }
        },
    )
}


@Composable
internal fun SettingsInputBasicsSection(
    uiState: SettingsScreenViewModel.UiState,
    actions: InputBasicsSettingsActions,
    settingTitleResId: Int? = null,
) {
    if (settingTitleResId == null || settingTitleResId == R.string.settings_back_behavior_title) {
        SettingsBackBehaviorSetting(uiState, actions.onBackBehaviorChanged)
    }

    if (settingTitleResId == null || settingTitleResId == R.string.settings_touchscreen_mode_title) {
        SettingsTouchscreenInputModeSetting(uiState, actions.onTouchscreenInputModeChanged)
    }


    if (settingTitleResId == null || settingTitleResId == R.string.settings_touch_indicator_enabled) SettingsSwitchItem(
        SettingsSwitchSpec(
            checked = uiState.touchIndicatorEnabled,
            enabled = !uiState.busy && uiState.touchscreenInputMode.touchscreenEnabled,
            title = stringResource(R.string.settings_touch_indicator_enabled),
            description = stringResource(R.string.settings_touch_indicator_desc),
            leadingIcon = SettingsLauncherIcons.Touch,
            onCheckedChange = actions.onTouchIndicatorEnabledChanged
        )
    )

    if (settingTitleResId == null || settingTitleResId == R.string.settings_haptic_feedback_enabled) SettingsSwitchItem(
        SettingsSwitchSpec(
            checked = uiState.hapticFeedbackEnabled,
            enabled = !uiState.busy,
            title = stringResource(R.string.settings_haptic_feedback_enabled),
            description = stringResource(R.string.settings_haptic_feedback_desc),
            leadingIcon = SettingsLauncherIcons.Vibrate,
            onCheckedChange = actions.onHapticFeedbackChanged
        )
    )

}


@Composable
internal fun SettingsFloatingMouseSection(
    uiState: SettingsScreenViewModel.UiState,
    actions: FloatingMouseSettingsActions,
    settingTitleResId: Int? = null,
) {
    if (settingTitleResId == null || settingTitleResId == R.string.settings_special_key_input_mode_title) {
        SettingsSpecialKeyInputModeSetting(uiState, actions.onSpecialKeyInputModeChanged)
    }

    val useLegacyFloatingWindow =
        uiState.specialKeyInputMode == SpecialKeyInputMode.LEGACY_FLOATING_WINDOW
    val useBuiltInTools =
        uiState.specialKeyInputMode == SpecialKeyInputMode.BUILT_IN_MOD

    if ((settingTitleResId == null && useLegacyFloatingWindow) ||
        settingTitleResId == R.string.settings_touch_mouse_interaction_label) {
        SettingsTouchMouseInteractionSetting(uiState, actions.onTouchMouseInteractionModeChanged)
    }

    if (settingTitleResId != null || useLegacyFloatingWindow || useBuiltInTools) {
        val toolsEnabled = !uiState.busy && (useLegacyFloatingWindow || useBuiltInTools)
        if (settingTitleResId == null || settingTitleResId == R.string.settings_built_in_soft_keyboard_enabled) SettingsSwitchItem(
            SettingsSwitchSpec(
                checked = uiState.builtInSoftKeyboardEnabled,
                enabled = toolsEnabled,
                title = stringResource(R.string.settings_built_in_soft_keyboard_enabled),
                description = stringResource(R.string.settings_built_in_soft_keyboard_desc),
                leadingIcon = SettingsLauncherIcons.Keyboard,
                onCheckedChange = actions.onBuiltInSoftKeyboardChanged
            )
        )

        if (settingTitleResId == null || settingTitleResId == R.string.settings_auto_popup_keyboard_enabled) SettingsSwitchItem(
            SettingsSwitchSpec(
                checked = uiState.autoPopupKeyboardEnabled,
                enabled = toolsEnabled,
                title = stringResource(R.string.settings_auto_popup_keyboard_enabled),
                description = stringResource(R.string.settings_auto_popup_keyboard_desc),
                leadingIcon = SettingsLauncherIcons.Keyboard,
                onCheckedChange = actions.onAutoPopupKeyboardChanged
            )
        )

        if (settingTitleResId == null || settingTitleResId == R.string.settings_auto_switch_left_enabled) SettingsSwitchItem(
            SettingsSwitchSpec(
                checked = uiState.autoSwitchLeftAfterRightClick,
                enabled = toolsEnabled,
                title = stringResource(R.string.settings_auto_switch_left_enabled),
                leadingIcon = SettingsLauncherIcons.Mouse,
                onCheckedChange = actions.onAutoSwitchLeftAfterRightClickChanged
            )
        )

    }

    if (settingTitleResId == null && useBuiltInTools) {
        var showFloatingToolButtonDialog by rememberSaveable { mutableStateOf(false) }
        val optionalButtons = LauncherConfig.FLOATING_TOOL_BUTTON_IDS.map { buttonId ->
            buttonId to requireNotNull(FLOATING_TOOL_BUTTON_LABELS[buttonId]) {
                "Missing label for floating tool button id '$buttonId'"
            }
        }
        SettingsActionListItem(
            title = stringResource(R.string.settings_floating_tool_buttons_title),
            leadingIcon = SettingsLauncherIcons.Sliders,
            enabled = !uiState.busy,
            onClick = { showFloatingToolButtonDialog = true },
        )
        if (showFloatingToolButtonDialog) {
            AlertDialog(
                onDismissRequest = { showFloatingToolButtonDialog = false },
                title = { Text(stringResource(R.string.settings_floating_tool_buttons_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        optionalButtons.forEach { (buttonId, labelRes) ->
                            SettingsSwitchItem(
                                SettingsSwitchSpec(
                                    checked = buttonId in uiState.floatingToolButtons,
                                    enabled = !uiState.busy,
                                    title = stringResource(labelRes),
                                    onCheckedChange = { enabled ->
                                        actions.onFloatingToolButtonChanged(buttonId, enabled)
                                    },
                                )
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showFloatingToolButtonDialog = false }) {
                        Text(stringResource(android.R.string.ok))
                    }
                },
            )
        }
    }
}


/**
 * Labels for [LauncherConfig.FLOATING_TOOL_BUTTON_IDS]. Kept in sync by
 * FloatingToolButtonLabelsTest, since a missing entry would otherwise drop a toggle at runtime.
 */
internal val FLOATING_TOOL_BUTTON_LABELS: Map<String, Int> = mapOf(
    "ctrl" to R.string.settings_floating_tool_button_ctrl,
    "shift" to R.string.settings_floating_tool_button_shift,
    "tab" to R.string.settings_floating_tool_button_tab,
    "alt" to R.string.settings_floating_tool_button_alt,
    "lock" to R.string.settings_floating_tool_button_lock,
    "wheel" to R.string.settings_floating_tool_button_wheel,
)


@Composable
private fun framePacingModeDisplayName(mode: FramePacingMode): String {
    return stringResource(
        when (mode) {
            FramePacingMode.BUILT_IN -> R.string.settings_frame_pacing_mode_built_in
            FramePacingMode.SWAPPY -> R.string.settings_frame_pacing_mode_swappy
            FramePacingMode.OFF -> R.string.settings_frame_pacing_mode_off
        }
    )
}


@Composable
private fun backBehaviorDisplayName(behavior: BackBehavior): String {
    return when (behavior) {
        BackBehavior.EXIT_TO_LAUNCHER ->
            stringResource(R.string.settings_back_behavior_exit)
        BackBehavior.SEND_ESCAPE ->
            stringResource(R.string.settings_back_behavior_escape)
        BackBehavior.NONE ->
            stringResource(R.string.settings_back_behavior_none)
    }
}


@Composable
private fun TouchscreenInputMode.displayName(): String {
    return stringResource(
        when (this) {
            TouchscreenInputMode.DESKTOP -> R.string.settings_touchscreen_mode_desktop
            TouchscreenInputMode.HYBRID -> R.string.settings_touchscreen_mode_hybrid
            TouchscreenInputMode.MOBILE -> R.string.settings_touchscreen_mode_mobile
        }
    )
}


@Composable
private fun TouchscreenInputMode.description(): String {
    return stringResource(
        when (this) {
            TouchscreenInputMode.DESKTOP -> R.string.settings_touchscreen_mode_desktop_desc
            TouchscreenInputMode.HYBRID -> R.string.settings_touchscreen_mode_hybrid_desc
            TouchscreenInputMode.MOBILE -> R.string.settings_touchscreen_mode_mobile_desc
        }
    )
}


@Composable
private fun CardPlayOptimizationMode.displayName(): String {
    return stringResource(
        when (this) {
            CardPlayOptimizationMode.RELEASE_POP_BACK ->
                R.string.settings_card_play_optimization_release_pop_back
            CardPlayOptimizationMode.RELEASE_KEEP_OPEN ->
                R.string.settings_card_play_optimization_release_keep_open
            CardPlayOptimizationMode.TAP_CARD_THEN_TARGET ->
                R.string.settings_card_play_optimization_tap_then_target
            CardPlayOptimizationMode.VANILLA ->
                R.string.settings_card_play_optimization_vanilla
        }
    )
}


@Composable
private fun CardPlayOptimizationMode.description(): String {
    return stringResource(
        when (this) {
            CardPlayOptimizationMode.RELEASE_POP_BACK ->
                R.string.settings_card_play_optimization_release_pop_back_desc
            CardPlayOptimizationMode.RELEASE_KEEP_OPEN ->
                R.string.settings_card_play_optimization_release_keep_open_desc
            CardPlayOptimizationMode.TAP_CARD_THEN_TARGET ->
                R.string.settings_card_play_optimization_tap_then_target_desc
            CardPlayOptimizationMode.VANILLA ->
                R.string.settings_card_play_optimization_vanilla_desc
        }
    )
}


@Composable
internal fun keepScreenOnTimeoutDisplayName(timeoutMinutes: Int): String {
    return if (timeoutMinutes == LauncherPreferences.KEEP_SCREEN_ON_TIMEOUT_ALWAYS_MINUTES) {
        stringResource(R.string.settings_keep_screen_on_timeout_always)
    } else {
        stringResource(R.string.settings_keep_screen_on_timeout_minutes, timeoutMinutes)
    }
}


@Composable
private fun TouchMouseInteractionMode.displayName(): String {
    return stringResource(
        when (this) {
            TouchMouseInteractionMode.OPEN_MENU_ON_TAP ->
                R.string.settings_touch_mouse_interaction_mode_open_menu
            TouchMouseInteractionMode.TOGGLE_BUTTON_ON_TAP ->
                R.string.settings_touch_mouse_interaction_mode_toggle_button
        }
    )
}


@Composable
private fun TouchMouseInteractionMode.description(): String {
    return stringResource(
        when (this) {
            TouchMouseInteractionMode.OPEN_MENU_ON_TAP ->
                R.string.settings_touch_mouse_interaction_mode_open_menu_desc
            TouchMouseInteractionMode.TOGGLE_BUTTON_ON_TAP ->
                R.string.settings_touch_mouse_interaction_mode_toggle_button_desc
        }
    )
}


@Composable
private fun SpecialKeyInputMode.displayName(): String {
    return stringResource(
        when (this) {
            SpecialKeyInputMode.LEGACY_FLOATING_WINDOW ->
                R.string.settings_special_key_input_mode_legacy_floating_window
            SpecialKeyInputMode.BUILT_IN_MOD ->
                R.string.settings_special_key_input_mode_built_in_mod
            SpecialKeyInputMode.DISABLED ->
                R.string.settings_special_key_input_mode_disabled
        }
    )
}


@Composable
private fun SpecialKeyInputMode.description(): String {
    return stringResource(
        when (this) {
            SpecialKeyInputMode.LEGACY_FLOATING_WINDOW ->
                R.string.settings_special_key_input_mode_legacy_floating_window_desc
            SpecialKeyInputMode.BUILT_IN_MOD ->
                R.string.settings_special_key_input_mode_built_in_mod_desc
            SpecialKeyInputMode.DISABLED ->
                R.string.settings_special_key_input_mode_disabled_desc
        }
    )
}

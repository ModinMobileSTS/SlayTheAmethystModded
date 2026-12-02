package io.stamethyst.ui.settings.first_run

import io.stamethyst.ui.settings.baidu.*
import io.stamethyst.ui.settings.common.*
import io.stamethyst.ui.settings.core.*
import io.stamethyst.ui.settings.files.*
import io.stamethyst.ui.settings.mobileglues.*
import io.stamethyst.ui.settings.native_library.*
import io.stamethyst.ui.settings.sections.*
import io.stamethyst.ui.settings.services.*
import io.stamethyst.ui.settings.steamcloud.*

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.lerp
import io.stamethyst.ui.main.SlidingTextSwap
import io.stamethyst.ui.workshop.WorkshopDownloadMotion
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import io.stamethyst.ui.LauncherAlertDialog as AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import io.stamethyst.ui.LauncherTopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.stamethyst.R
import io.stamethyst.backend.update.UpdateSource
import io.stamethyst.config.LauncherThemeColor
import io.stamethyst.config.SpecialKeyInputMode
import io.stamethyst.config.TouchMouseInteractionMode
import io.stamethyst.config.TouchscreenInputMode
import io.stamethyst.navigation.Route
import io.stamethyst.navigation.currentNavigator
import io.stamethyst.ui.Icons
import io.stamethyst.ui.haptics.LauncherHaptics
import io.stamethyst.ui.icon.ArrowBack
import io.stamethyst.ui.preferences.LauncherPreferences
import io.stamethyst.ui.SimpleMarkdownCard
import kotlin.math.roundToInt

private enum class FirstRunSetupStep {
    APPEARANCE,
    RENDER,
    INPUT,
    UPDATES,
    STEAM_CLOUD,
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LauncherFirstRunSetupScreen(
    viewModel: SettingsScreenViewModel,
    modifier: Modifier = Modifier,
) {
    val activity = requireNotNull(LocalActivity.current)
    val navigator = currentNavigator
    val uiState = viewModel.uiState
    val steps = FirstRunSetupStep.entries
    var currentStepIndex by rememberSaveable { mutableIntStateOf(0) }
    val currentStep = steps[currentStepIndex]
    val blockingInteractionLocked = uiState.busyOperation.locksInteraction(uiState.busy)
    val previousRoute = navigator.backStack.getOrNull(navigator.backStack.lastIndex - 1)
    val canExitToPreviousRoute =
        navigator.backStack.lastIndex > 0 &&
            (previousRoute == Route.Main ||
                previousRoute == Route.Settings ||
                previousRoute == Route.SettingsLauncher)
    var pendingPlayerName by rememberSaveable { mutableStateOf(uiState.playerName) }
    var pendingPlayerNameDirty by rememberSaveable { mutableStateOf(false) }
    val scrollState = rememberScrollState()

    LaunchedEffect(activity) {
        viewModel.bind(activity)
    }

    LaunchedEffect(currentStepIndex) {
        if (scrollState.value > 0) {
            scrollState.animateScrollTo(0)
        }
    }

    LaunchedEffect(uiState.playerName) {
        if (!pendingPlayerNameDirty) {
            pendingPlayerName = uiState.playerName
        }
    }

    fun savePendingPlayerNameIfNeeded(): Boolean {
        if (!pendingPlayerNameDirty) {
            return true
        }
        val normalizedPlayerName = LauncherPreferences.normalizePlayerName(pendingPlayerName)
        if (!viewModel.onPlayerNameChanged(activity, pendingPlayerName)) {
            return false
        }
        pendingPlayerName = normalizedPlayerName
        pendingPlayerNameDirty = false
        return true
    }

    fun goPrevious() {
        if (blockingInteractionLocked) {
            return
        }
        if (currentStepIndex > 0) {
            currentStepIndex--
        } else if (canExitToPreviousRoute) {
            navigator.goBack()
        }
    }

    fun finishSetup() {
        if (blockingInteractionLocked) {
            return
        }
        LauncherPreferences.setFirstRunSetupCompleted(activity, true)
        if (canExitToPreviousRoute) {
            navigator.goBack()
        } else {
            navigator.resetRoot(Route.Main)
        }
    }

    BackHandler(enabled = true) {
        goPrevious()
    }

    Scaffold(
        topBar = {
            LauncherTopAppBar(
                title = { Text(stringResource(R.string.settings_first_run_title)) },
                navigationIcon = {
                    IconButton(
                        onClick = ::goPrevious,
                        enabled = (currentStepIndex > 0 || canExitToPreviousRoute) &&
                            !blockingInteractionLocked
                    ) {
                        Icon(
                            imageVector = Icons.ArrowBack,
                            contentDescription = stringResource(R.string.common_content_desc_back)
                        )
                    }
                }
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TextButton(
                        onClick = ::goPrevious,
                        enabled = (currentStepIndex > 0 || canExitToPreviousRoute) &&
                            !blockingInteractionLocked,
                    ) {
                        Text(stringResource(R.string.settings_first_run_action_back))
                    }
                    Button(
                        onClick = {
                            if (currentStep == FirstRunSetupStep.INPUT &&
                                !savePendingPlayerNameIfNeeded()
                            ) {
                                return@Button
                            }
                            if (currentStepIndex == steps.lastIndex) {
                                finishSetup()
                            } else {
                                currentStepIndex++
                            }
                        },
                        enabled = !blockingInteractionLocked &&
                            uiState.loadState(SettingsLoadDomain.CONFIGURATION) == SettingsLoadState.READY,
                        modifier = Modifier.weight(1f)
                    ) {
                        SlidingTextSwap(
                            text = stringResource(
                                if (currentStepIndex == steps.lastIndex) {
                                    R.string.settings_first_run_action_finish
                                } else {
                                    R.string.settings_first_run_action_next
                                }
                            ),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    ) { paddingValues ->
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            SettingsBusyIndicator(uiState = uiState)
            SettingsDependencyContent(uiState, SettingsLoadDomain.CONFIGURATION) {
                FirstRunSetupProgressBar(
                    currentStepIndex = currentStepIndex,
                    totalSteps = steps.size,
                )
                AnimatedContent(
                    targetState = currentStepIndex,
                    transitionSpec = {
                        val isForward = targetState > initialState
                        (
                            slideInHorizontally(
                                animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
                                initialOffsetX = { fullWidth ->
                                    if (isForward) fullWidth / 3 else -fullWidth / 3
                                }
                            ) + fadeIn(animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing))
                            ).togetherWith(
                            slideOutHorizontally(
                                animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
                                targetOffsetX = { fullWidth ->
                                    if (isForward) -fullWidth / 4 else fullWidth / 4
                                }
                            ) + fadeOut(animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing))
                        ).using(SizeTransform(clip = false))
                    },
                    label = "firstRunSetupStepTransition",
                ) { stepIndex ->
                    val animatedStep = steps[stepIndex]
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        FirstRunSetupHeader(step = animatedStep)
                        when (animatedStep) {
                            FirstRunSetupStep.APPEARANCE -> {
                                FirstRunAppearanceStep(
                                    uiState = uiState,
                                    onThemeColorChanged = { themeColor ->
                                        viewModel.onThemeColorChanged(activity, themeColor)
                                    },
                                )
                            }

                            FirstRunSetupStep.RENDER -> {
                                FirstRunRenderStep(
                                    uiState = uiState,
                                    onGameResolutionSaved = { draft ->
                                        viewModel.onGameResolutionSaved(activity, draft)
                                    },
                                    onGameplayFontScaleChanged = { value ->
                                        viewModel.onGameplayFontScaleChanged(activity, value)
                                    },
                                    onGameplayLargerUiChanged = { enabled ->
                                        viewModel.onGameplayLargerUiChanged(activity, enabled)
                                    },
                                )
                            }

                            FirstRunSetupStep.INPUT -> {
                                FirstRunInputStep(
                                    uiState = uiState,
                                    playerName = pendingPlayerName,
                                    playerNameDirty = pendingPlayerNameDirty,
                                    onPlayerNameChanged = { name ->
                                        pendingPlayerName = name
                                        pendingPlayerNameDirty = name != uiState.playerName
                                    },
                                    onSavePlayerName = ::savePendingPlayerNameIfNeeded,
                                    onTouchscreenInputModeChanged = { mode ->
                                        viewModel.onTouchscreenInputModeChanged(activity, mode)
                                    },
                                    onSpecialKeyInputModeChanged = { mode ->
                                        viewModel.onSpecialKeyInputModeChanged(activity, mode)
                                    },
                                    onTouchMouseInteractionModeChanged = { mode ->
                                        viewModel.onTouchMouseInteractionModeChanged(activity, mode)
                                    },
                                    onTouchDoubleClickAsRightClickChanged = { enabled ->
                                        viewModel.onTouchDoubleClickAsRightClickChanged(activity, enabled)
                                    },
                                )
                            }

                            FirstRunSetupStep.UPDATES -> {
                                FirstRunUpdatesStep(
                                    uiState = uiState,
                                    onAutoCheckUpdatesChanged = { enabled ->
                                        viewModel.onAutoCheckUpdatesChanged(activity, enabled)
                                    },
                                    onPreferredUpdateMirrorChanged = { source ->
                                        viewModel.onPreferredUpdateMirrorChanged(activity, source)
                                    },
                                    onManualCheckUpdates = {
                                        viewModel.onManualCheckUpdates(activity)
                                    },
                                    onOpenReleaseHistory = {
                                        viewModel.onOpenReleaseHistory(activity)
                                    },
                                    onDismissReleaseHistoryDialog = viewModel::dismissReleaseHistoryDialog,
                                )
                            }

                            FirstRunSetupStep.STEAM_CLOUD -> {
                                FirstRunSetupSteamCloudStep(
                                    uiState = uiState,
                                    onOpenSteamCloudLogin = { navigator.push(Route.SteamCloudLogin) },
                                    onClearSteamCloudCredentials = {
                                        viewModel.onClearSteamCloudCredentials(activity)
                                    },
                                    onSteamCloudWattAccelerationChanged = { enabled ->
                                        viewModel.onSteamCloudWattAccelerationChanged(activity, enabled)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FirstRunSetupProgressBar(
    currentStepIndex: Int,
    totalSteps: Int,
) {
    val animatedProgress by animateFloatAsState(
        targetValue = (currentStepIndex + 1) / totalSteps.toFloat(),
        animationSpec = tween(durationMillis = 340, easing = FastOutSlowInEasing),
        label = "firstRunSetupProgress",
    )
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(
                R.string.settings_first_run_progress,
                currentStepIndex + 1,
                totalSteps,
            ),
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.primary,
        )
        LinearProgressIndicator(
            progress = { animatedProgress },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun FirstRunSetupHeader(
    step: FirstRunSetupStep,
) {
    val titleRes = when (step) {
        FirstRunSetupStep.APPEARANCE -> R.string.settings_first_run_step_appearance_title
        FirstRunSetupStep.RENDER -> R.string.settings_first_run_step_render_title
        FirstRunSetupStep.INPUT -> R.string.settings_first_run_step_input_title
        FirstRunSetupStep.UPDATES -> R.string.settings_first_run_step_updates_title
        FirstRunSetupStep.STEAM_CLOUD -> R.string.settings_first_run_step_steam_cloud_title
    }
    val descriptionRes = when (step) {
        FirstRunSetupStep.APPEARANCE -> R.string.settings_first_run_welcome_desc
        FirstRunSetupStep.RENDER -> R.string.settings_first_run_render_intro_desc
        FirstRunSetupStep.INPUT -> R.string.settings_first_run_input_intro_desc
        FirstRunSetupStep.UPDATES -> R.string.settings_first_run_updates_intro_desc
        FirstRunSetupStep.STEAM_CLOUD -> R.string.settings_first_run_steam_cloud_intro_desc
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = stringResource(titleRes),
            style = MaterialTheme.typography.headlineSmall
        )
        Text(
            text = stringResource(descriptionRes),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun FirstRunAppearanceStep(
    uiState: SettingsScreenViewModel.UiState,
    onThemeColorChanged: (LauncherThemeColor) -> Unit,
) {
    SettingsSectionCard(
        title = stringResource(R.string.settings_theme_color_title)
    ) {
        FirstRunSupportingText(stringResource(R.string.settings_first_run_appearance_theme_color_desc))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LauncherThemeColor.entries.forEach { themeColor ->
                FirstRunThemeColorOption(
                    themeColor = themeColor,
                    selected = uiState.themeColor == themeColor,
                    enabled = !uiState.busy,
                    onSelect = { onThemeColorChanged(themeColor) },
                )
            }
        }
    }
}

@Composable
private fun FirstRunThemeColorOption(
    themeColor: LauncherThemeColor,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    val scheme = MaterialTheme.colorScheme
    val borderColor by animateColorAsState(
        targetValue = if (selected) scheme.primary else scheme.outline.copy(alpha = 0.4f),
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "firstRunThemeOptionBorderColor",
    )
    val borderWidth by animateDpAsState(
        targetValue = if (selected) 1.5.dp else 1.dp,
        animationSpec = tween(200, easing = FastOutSlowInEasing),
        label = "firstRunThemeOptionBorderWidth",
    )
    val containerColor by animateColorAsState(
        targetValue = if (selected) {
            lerp(scheme.surfaceContainerHigh, scheme.primaryContainer, 0.32f)
        } else {
            scheme.surfaceContainerHigh
        },
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "firstRunThemeOptionContainerColor",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(containerColor)
            .border(width = borderWidth, color = borderColor, shape = shape)
            .clickable(enabled = settingsControlEnabled(enabled), onClick = onSelect)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(themeColor.seedColor)
                .border(
                    width = 2.dp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                    shape = CircleShape,
                )
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = themeColorDisplayName(themeColor),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(12.dp))
        RadioButton(
            selected = selected,
            onClick = null,
            enabled = settingsControlEnabled(enabled),
        )
    }
}

@Composable
private fun FirstRunRenderStep(
    uiState: SettingsScreenViewModel.UiState,
    onGameResolutionSaved: (io.stamethyst.backend.render.GameResolutionDraft) -> Unit,
    onGameplayFontScaleChanged: (Float) -> Unit,
    onGameplayLargerUiChanged: (Boolean) -> Unit,
) {
    val view = LocalView.current
    var gameplayFontScaleSliderValue by remember(uiState.gameplayFontScale) {
        mutableFloatStateOf(uiState.gameplayFontScale)
    }
    var lastGameplayFontScaleStep by remember(uiState.gameplayFontScale) {
        mutableIntStateOf(gameplayFontScaleToStep(uiState.gameplayFontScale))
    }

    SettingsSectionCard(
        title = stringResource(R.string.settings_section_render)
    ) {
        GameResolutionSetting(uiState, onGameResolutionSaved)

        SettingsSwitchItem(
            SettingsSwitchSpec(
                checked = uiState.gameplayLargerUiEnabled,
                enabled = !uiState.busy,
                title = stringResource(R.string.settings_gameplay_larger_ui_enabled),
                description = stringResource(R.string.settings_first_run_render_larger_ui_desc),
                leadingIcon = SettingsLauncherIcons.Maximize,
                onCheckedChange = onGameplayLargerUiChanged,
            )
        )

        val fontScaleEnabled = settingsControlEnabled(!uiState.busy)
        val fontScaleAlpha = if (fontScaleEnabled) 1f else 0.38f
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_gameplay_font_scale_title),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = fontScaleAlpha),
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(
                    R.string.settings_gameplay_font_scale_value,
                    GameplaySettingsService.formatFontScale(gameplayFontScaleSliderValue)
                ),
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum",
                ),
                color = MaterialTheme.colorScheme.primary.copy(alpha = fontScaleAlpha),
            )
        }
        FirstRunSupportingText(stringResource(R.string.settings_first_run_render_font_scale_desc))
        SettingsSlider(
            value = gameplayFontScaleSliderValue,
            onValueChange = { value ->
                val normalized = GameplaySettingsService.normalizeFontScale(value)
                gameplayFontScaleSliderValue = normalized
                val step = gameplayFontScaleToStep(normalized)
                if (step != lastGameplayFontScaleStep) {
                    lastGameplayFontScaleStep = step
                    LauncherHaptics.perform(view, HapticFeedbackConstants.CLOCK_TICK)
                }
            },
            onValueChangeFinished = {
                onGameplayFontScaleChanged(gameplayFontScaleSliderValue)
            },
            valueRange = GameplaySettingsService.MIN_FONT_SCALE..GameplaySettingsService.MAX_FONT_SCALE,
            steps = (
                (GameplaySettingsService.MAX_FONT_SCALE - GameplaySettingsService.MIN_FONT_SCALE) /
                    GameplaySettingsService.FONT_SCALE_STEP
                ).roundToInt() - 1,
            enabled = fontScaleEnabled,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun FirstRunInputStep(
    uiState: SettingsScreenViewModel.UiState,
    playerName: String,
    playerNameDirty: Boolean,
    onPlayerNameChanged: (String) -> Unit,
    onSavePlayerName: () -> Boolean,
    onTouchscreenInputModeChanged: (TouchscreenInputMode) -> Unit,
    onSpecialKeyInputModeChanged: (SpecialKeyInputMode) -> Unit,
    onTouchMouseInteractionModeChanged: (TouchMouseInteractionMode) -> Unit,
    onTouchDoubleClickAsRightClickChanged: (Boolean) -> Unit,
) {
    SettingsSectionCard(
        title = stringResource(R.string.settings_player_name_title)
    ) {
        OutlinedTextField(
            value = playerName,
            onValueChange = onPlayerNameChanged,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            enabled = settingsControlEnabled(!uiState.busy),
            label = { Text(stringResource(R.string.settings_player_name_hint)) },
        )
        FirstRunSupportingText(stringResource(R.string.settings_player_name_desc))
        FirstRunSupportingText(stringResource(R.string.settings_player_name_dialog_message))
        Button(
            onClick = { onSavePlayerName() },
            enabled = settingsControlEnabled(!uiState.busy && playerNameDirty),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(stringResource(R.string.common_action_save))
        }
    }

    SettingsSectionCard(
        title = stringResource(R.string.settings_section_input)
    ) {
        SettingsDropdownField(
            label = stringResource(R.string.settings_touchscreen_mode_title),
            valueText = uiState.touchscreenInputMode.displayName(),
            enabled = !uiState.busy,
            supportingText = stringResource(R.string.settings_first_run_render_touchscreen_desc),
            options = TouchscreenInputMode.entries,
            optionLabel = { mode -> mode.displayName() },
            optionDescription = { mode -> mode.description() },
            leadingIcon = SettingsLauncherIcons.Touch,
            onOptionSelected = onTouchscreenInputModeChanged,
        )
        HorizontalDivider()
        Text(
            text = stringResource(R.string.settings_special_key_input_mode_title),
            style = MaterialTheme.typography.titleSmall,
        )
        SettingsDropdownField(
            label = stringResource(R.string.settings_special_key_input_mode_title),
            valueText = uiState.specialKeyInputMode.displayName(),
            enabled = !uiState.busy,
            supportingText = stringResource(R.string.settings_special_key_input_mode_desc),
            options = SpecialKeyInputMode.entries,
            optionLabel = { mode -> mode.displayName() },
            optionDescription = { mode -> mode.description() },
            leadingIcon = SettingsLauncherIcons.Gamepad,
            onOptionSelected = onSpecialKeyInputModeChanged,
        )
        SettingsSwitchItem(
            SettingsSwitchSpec(
                checked = uiState.touchDoubleClickAsRightClick,
                enabled = !uiState.busy,
                title = stringResource(R.string.settings_touch_double_click_as_right_click_enabled),
                description = stringResource(R.string.settings_first_run_input_double_click_desc),
                leadingIcon = SettingsLauncherIcons.Touch,
                onCheckedChange = onTouchDoubleClickAsRightClickChanged,
            )
        )
        AnimatedVisibility(
            visible = uiState.specialKeyInputMode == SpecialKeyInputMode.LEGACY_FLOATING_WINDOW,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SettingsDropdownField(
                    label = stringResource(R.string.settings_touch_mouse_interaction_label),
                    valueText = uiState.touchMouseInteractionMode.displayName(),
                    enabled = !uiState.busy,
                    supportingText = stringResource(R.string.settings_first_run_input_mouse_interaction_desc),
                    options = TouchMouseInteractionMode.entries,
                    optionLabel = { mode -> mode.displayName() },
                    optionDescription = { mode -> mode.description() },
                    leadingIcon = SettingsLauncherIcons.Mouse,
                    onOptionSelected = onTouchMouseInteractionModeChanged,
                )
            }
        }
    }
}

@Composable
private fun FirstRunUpdatesStep(
    uiState: SettingsScreenViewModel.UiState,
    onAutoCheckUpdatesChanged: (Boolean) -> Unit,
    onPreferredUpdateMirrorChanged: (UpdateSource) -> Unit,
    onManualCheckUpdates: () -> Unit,
    onOpenReleaseHistory: () -> Unit,
    onDismissReleaseHistoryDialog: () -> Unit,
) {
    val controlsEnabled =
        !uiState.busy && !uiState.updateCheckInProgress && !uiState.releaseHistoryLoading

    SettingsSectionCard(
        title = stringResource(R.string.update_section_title)
    ) {
        SettingsSwitchItem(
            SettingsSwitchSpec(
                checked = uiState.autoCheckUpdatesEnabled,
                enabled = !uiState.busy,
                title = stringResource(R.string.update_auto_check_enabled),
                description = stringResource(R.string.settings_first_run_updates_mirror_required_desc),
                leadingIcon = SettingsLauncherIcons.AutoCheckUpdates,
                onCheckedChange = onAutoCheckUpdatesChanged,
            )
        )

        SettingsDropdownField(
            label = stringResource(R.string.update_mirror_title),
            valueText = uiState.preferredUpdateMirror.displayName,
            enabled = controlsEnabled,
            supportingText = stringResource(R.string.settings_first_run_updates_mirror_switch_desc),
            options = uiState.availableUpdateMirrors,
            optionLabel = { it.displayName },
            leadingIcon = SettingsLauncherIcons.Mirror,
            onOptionSelected = onPreferredUpdateMirrorChanged,
        )

        AnimatedVisibility(
            visible = uiState.updateCheckInProgress || uiState.releaseHistoryLoading,
            enter = fadeIn(tween(200, easing = FastOutSlowInEasing)) +
                expandVertically(
                    animationSpec = WorkshopDownloadMotion.cardSizeSpring,
                    expandFrom = Alignment.Top,
                ),
            exit = fadeOut(tween(140, easing = FastOutSlowInEasing)) +
                shrinkVertically(
                    animationSpec = WorkshopDownloadMotion.cardSizeSpring,
                    shrinkTowards = Alignment.Top,
                ),
            label = "firstRunUpdatesProgressVisibility",
        ) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        SettingsActionListItem(
            title = stringResource(
                if (uiState.updateCheckInProgress) {
                    R.string.update_manual_check_running
                } else {
                    R.string.update_manual_check_title
                }
            ),
            leadingIcon = SettingsLauncherIcons.Refresh,
            enabled = controlsEnabled,
            onClick = onManualCheckUpdates,
        )

        SettingsActionListItem(
            title = stringResource(
                if (uiState.releaseHistoryLoading) {
                    R.string.update_history_loading
                } else {
                    R.string.update_history_title
                }
            ),
            leadingIcon = SettingsLauncherIcons.History,
            enabled = controlsEnabled,
            onClick = onOpenReleaseHistory,
        )

        Text(
            text = stringResource(R.string.update_current_version, uiState.currentVersionText),
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            text = stringResource(R.string.update_status_title),
            style = MaterialTheme.typography.bodyMedium,
        )
        SelectionContainer {
            Text(
                text = uiState.updateStatusSummary.ifBlank {
                    stringResource(R.string.update_status_not_checked)
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }

    uiState.releaseHistoryDialogState?.let { dialogState ->
        AlertDialog(
            scrollableText = false,
            onDismissRequest = onDismissReleaseHistoryDialog,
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
                            FirstRunUpdateHistoryEntryCard(entry = entry)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismissReleaseHistoryDialog) {
                    Text(stringResource(R.string.common_action_close))
                }
            }
        )
    }
}

@Composable
private fun FirstRunUpdateHistoryEntryCard(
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
private fun FirstRunSetupSteamCloudStep(
    uiState: SettingsScreenViewModel.UiState,
    onOpenSteamCloudLogin: () -> Unit,
    onClearSteamCloudCredentials: () -> Unit,
    onSteamCloudWattAccelerationChanged: (Boolean) -> Unit,
) {
    var showLogoutConfirmDialog by rememberSaveable { mutableStateOf(false) }
    val accountName = uiState.steamCloudAccountName.ifBlank {
        stringResource(R.string.settings_steam_cloud_account_unknown)
    }
    val accountDisplayName = uiState.steamCloudPersonaName.ifBlank { accountName }

    SettingsSectionCard(
        title = stringResource(R.string.settings_steam_cloud_title)
    ) {
        FirstRunSupportingText(stringResource(R.string.settings_first_run_steam_cloud_login_desc))
        SettingsDependencyContent(uiState, SettingsLoadDomain.STEAM_ACCOUNT) {
            FirstRunSteamCloudAccountCard(
                loggedIn = uiState.steamCloudRefreshTokenConfigured,
                accountName = accountDisplayName,
                busy = uiState.busy,
                onLogin = onOpenSteamCloudLogin,
                onLogout = { showLogoutConfirmDialog = true },
            )
        }
        SettingsSwitchItem(
            SettingsSwitchSpec(
                checked = uiState.steamCloudWattAccelerationEnabled,
                enabled = !uiState.busy,
                title = stringResource(R.string.settings_steam_cloud_watt_acceleration_enabled_title),
                description = stringResource(R.string.settings_first_run_steam_cloud_acceleration_desc),
                leadingIcon = SettingsLauncherIcons.Zap,
                onCheckedChange = onSteamCloudWattAccelerationChanged,
            )
        )
    }

    if (showLogoutConfirmDialog && uiState.loadState(SettingsLoadDomain.STEAM_ACCOUNT) == SettingsLoadState.READY) {
        AlertDialog(
            onDismissRequest = { showLogoutConfirmDialog = false },
            title = { Text(stringResource(R.string.settings_first_run_steam_cloud_logout_title)) },
            text = {
                Text(
                    text = stringResource(R.string.settings_first_run_steam_cloud_logout_desc),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                Button(
                    enabled = settingsControlEnabled(!uiState.busy),
                    onClick = {
                        showLogoutConfirmDialog = false
                        onClearSteamCloudCredentials()
                    }
                ) {
                    Text(stringResource(R.string.settings_steam_cloud_logout_action))
                }
            },
            dismissButton = {
                TextButton(
                    enabled = settingsControlEnabled(!uiState.busy),
                    onClick = { showLogoutConfirmDialog = false }
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }
}

@Composable
private fun FirstRunSteamCloudAccountCard(
    loggedIn: Boolean,
    accountName: String,
    busy: Boolean,
    onLogin: () -> Unit,
    onLogout: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val avatarText = if (loggedIn) {
        accountName.take(1).ifBlank { "S" }
    } else {
        "S"
    }
    val avatarContainerColor by animateColorAsState(
        targetValue = if (loggedIn) scheme.primaryContainer else scheme.surfaceContainerHighest,
        animationSpec = tween(240, easing = FastOutSlowInEasing),
        label = "firstRunSteamAvatarContainer",
    )
    val avatarTextColor by animateColorAsState(
        targetValue = if (loggedIn) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
        animationSpec = tween(240, easing = FastOutSlowInEasing),
        label = "firstRunSteamAvatarText",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(scheme.surfaceContainerHigh)
            .animateContentSize(animationSpec = WorkshopDownloadMotion.cardSizeSpring)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(avatarContainerColor),
            contentAlignment = Alignment.Center,
        ) {
            SlidingTextSwap(
                text = avatarText,
                style = MaterialTheme.typography.titleMedium,
                color = avatarTextColor,
                maxLines = 1,
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            SlidingTextSwap(
                text = if (!settingsControlEnabled()) "" else if (loggedIn) {
                    accountName
                } else {
                    stringResource(R.string.settings_steam_cloud_account_not_signed_in)
                },
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        AnimatedContent(
            targetState = loggedIn,
            transitionSpec = {
                fadeIn(tween(200, easing = FastOutSlowInEasing)) togetherWith
                    fadeOut(tween(130, easing = FastOutSlowInEasing)) using
                    SizeTransform(clip = false)
            },
            label = "firstRunSteamAccountAction",
        ) { isLoggedIn ->
            if (isLoggedIn) {
                TextButton(
                    enabled = settingsControlEnabled(!busy),
                    onClick = onLogout,
                ) {
                    Text(stringResource(R.string.settings_steam_cloud_logout_action))
                }
            } else {
                Button(
                    enabled = settingsControlEnabled(!busy),
                    onClick = onLogin,
                ) {
                    Text(stringResource(R.string.settings_steam_cloud_login_action))
                }
            }
        }
    }
}

@Composable
private fun FirstRunSupportingText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun themeColorDisplayName(themeColor: LauncherThemeColor): String {
    return when (themeColor) {
        LauncherThemeColor.ZHANSHIGE ->
            stringResource(R.string.settings_theme_color_zhanshige)
        LauncherThemeColor.LIEBAO ->
            stringResource(R.string.settings_theme_color_liebao)
        LauncherThemeColor.JIBAO ->
            stringResource(R.string.settings_theme_color_jibao)
        LauncherThemeColor.GUANJIE ->
            stringResource(R.string.settings_theme_color_guanjie)
        LauncherThemeColor.COLORLESS ->
            stringResource(R.string.settings_theme_color_colorless)
    }
}

private fun gameplayFontScaleToStep(value: Float): Int {
    return (
        (GameplaySettingsService.normalizeFontScale(value) - GameplaySettingsService.MIN_FONT_SCALE) /
            GameplaySettingsService.FONT_SCALE_STEP
        ).roundToInt()
}

package io.stamethyst.ui.settings.mobileglues

import io.stamethyst.ui.settings.baidu.*
import io.stamethyst.ui.settings.common.*
import io.stamethyst.ui.settings.core.*
import io.stamethyst.ui.settings.files.*
import io.stamethyst.ui.settings.first_run.*
import io.stamethyst.ui.settings.native_library.*
import io.stamethyst.ui.settings.sections.*
import io.stamethyst.ui.settings.services.*
import io.stamethyst.ui.settings.steamcloud.*

import android.content.Context
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import io.stamethyst.ui.LauncherAlertDialog as AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.stamethyst.R
import io.stamethyst.backend.render.MobileGluesAngleDepthClearFixMode
import io.stamethyst.backend.render.MobileGluesAnglePolicy
import io.stamethyst.backend.render.MobileGluesCustomGlVersion
import io.stamethyst.backend.render.MobileGluesFsr1QualityPreset
import io.stamethyst.backend.render.MobileGluesGlslCacheSizePreset
import io.stamethyst.backend.render.MobileGluesMultidrawMode
import io.stamethyst.backend.render.MobileGluesNoErrorPolicy
import io.stamethyst.backend.render.MobileGluesPreset
import io.stamethyst.backend.render.MobileGluesSettings
import io.stamethyst.navigation.currentNavigator
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LauncherMobileGluesSettingsScreen(
    viewModel: SettingsScreenViewModel,
    modifier: Modifier = Modifier,
    embedded: Boolean = false,
) {
    val activity = requireNotNull(LocalActivity.current)
    val navigator = if (embedded) null else currentNavigator
    val uiState = viewModel.uiState
    var showWarningDialog by rememberSaveable { mutableStateOf(!embedded) }
    var warningAccepted by rememberSaveable { mutableStateOf(false) }
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val parentActionGate = LocalSettingsActionGate.current
    val actionGate: (() -> Unit) -> Unit = { action ->
        val afterDeveloperWarning = {
            if (warningAccepted) action() else {
                pendingAction = action
                showWarningDialog = true
            }
        }
        if (parentActionGate != null) parentActionGate(afterDeveloperWarning) else afterDeveloperWarning()
    }
    var showCustomSettings by rememberSaveable { mutableStateOf(false) }
    val currentSettings = currentMobileGluesSettings(uiState)
    val exactPreset = MobileGluesPreset.entries.firstOrNull { it.settings == currentSettings }
    val nearestPreset = exactPreset ?: MobileGluesPreset.closestTo(currentSettings)
    var presetSliderValue by rememberSaveable { mutableFloatStateOf(nearestPreset.ordinal.toFloat()) }
    val selectedPreset = MobileGluesPreset.fromSliderIndex(presetSliderValue.roundToInt())

    LaunchedEffect(Unit) {
        viewModel.bind(activity)
    }

    LaunchedEffect(
        uiState.mobileGluesAnglePolicy,
        uiState.mobileGluesNoErrorPolicy,
        uiState.mobileGluesMultidrawMode,
        uiState.mobileGluesExtComputeShaderEnabled,
        uiState.mobileGluesExtTimerQueryEnabled,
        uiState.mobileGluesExtDirectStateAccessEnabled,
        uiState.mobileGluesGlslCacheSizePreset,
        uiState.mobileGluesAngleDepthClearFixMode,
        uiState.mobileGluesCustomGlVersion,
        uiState.mobileGluesFsr1QualityPreset
    ) {
        presetSliderValue = nearestPreset.ordinal.toFloat()
    }

    CompositionLocalProvider(LocalSettingsActionGate provides actionGate) {
        SettingsDetailLayout(
            embedded = embedded,
            modifier = modifier,
            title = stringResource(R.string.settings_mobileglues_entry_title),
            onGoBack = { navigator?.goBack() },
        ) {
            if (!embedded) SettingsBusyIndicator(uiState = uiState)

            SettingsDependencyContent(uiState, SettingsLoadDomain.CONFIGURATION) {
                SettingsSectionCard(title = stringResource(R.string.mobileglues_section_info_title)) {
                    Text(
                        text = stringResource(R.string.mobileglues_info_body),
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                SettingsSectionCard(title = stringResource(R.string.mobileglues_section_preset_title)) {
                    Text(
                        text = if (exactPreset != null) {
                            stringResource(
                                R.string.mobileglues_preset_current_exact,
                                exactPreset.title(activity)
                            )
                        } else {
                            stringResource(
                                R.string.mobileglues_preset_current_custom,
                                nearestPreset.title(activity)
                            )
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = stringResource(R.string.mobileglues_preset_intro),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.mobileglues_preset_slider_left),
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        Text(
                            text = stringResource(R.string.mobileglues_preset_slider_right),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Slider(
                        value = presetSliderValue,
                        onValueChange = { presetSliderValue = it },
                        onValueChangeFinished = {
                            val preset = MobileGluesPreset.fromSliderIndex(presetSliderValue.roundToInt())
                            actionGate { viewModel.onApplyMobileGluesPreset(activity, preset) }
                        },
                        valueRange = 0f..MobileGluesPreset.entries.lastIndex.toFloat(),
                        steps = (MobileGluesPreset.entries.size - 2).coerceAtLeast(0),
                        enabled = settingsControlEnabled(!uiState.busy),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = stringResource(
                            R.string.mobileglues_preset_slider_position,
                            MobileGluesPreset.fromSliderIndex(
                                presetSliderValue.roundToInt()
                            ).title(activity)
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "${selectedPreset.shortLabel(activity)} | ${selectedPreset.title(activity)}",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                    Text(
                        text = selectedPreset.description(activity),
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                SettingsSectionCard(title = stringResource(R.string.mobileglues_section_current_params_title)) {
                    currentMobileGluesParameterLines(activity, currentSettings).forEach { line ->
                        Text(
                            text = line,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(bottom = 4.dp)
                        )
                    }
                    SettingsSwitchItem(
                        SettingsSwitchSpec(
                            checked = showCustomSettings,
                            enabled = !uiState.busy,
                            title = stringResource(R.string.mobileglues_custom_settings_enabled),
                            description = stringResource(R.string.mobileglues_custom_settings_desc),
                            leadingIcon = SettingsLauncherIcons.Sliders,
                            onCheckedChange = { showCustomSettings = it }
                        )
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End,
                    ) {
                        TextButton(
                            onClick = { actionGate { viewModel.onResetMobileGluesSettings(activity) } },
                            enabled = settingsControlEnabled(!uiState.busy)
                        ) {
                            Text(stringResource(R.string.mobileglues_reset_defaults))
                        }
                    }
                }

                if (showCustomSettings) {
                    SettingsGroup(
                        title = stringResource(R.string.mobileglues_section_driver_title),
                        dividerStartIndent = 50.dp,
                    ) {
                        item {
                            SettingsDropdownField(
                                label = stringResource(R.string.mobileglues_field_angle_policy_label),
                                valueText = uiState.mobileGluesAnglePolicy.displayName(activity),
                                enabled = !uiState.busy,
                                supportingText = stringResource(
                                    R.string.mobileglues_field_angle_policy_supporting
                                ),
                                options = MobileGluesAnglePolicy.entries,
                                optionLabel = { it.displayName(activity) },
                                optionDescription = { it.description(activity) },
                                leadingIcon = SettingsLauncherIcons.Sliders,
                                onOptionSelected = { viewModel.onMobileGluesAnglePolicyChanged(activity, it) }
                            )
                        }
                        item {
                            SettingsDropdownField(
                                label = stringResource(R.string.mobileglues_field_multidraw_label),
                                valueText = uiState.mobileGluesMultidrawMode.displayName(activity),
                                enabled = !uiState.busy,
                                supportingText = stringResource(
                                    R.string.mobileglues_field_multidraw_supporting
                                ),
                                options = MobileGluesMultidrawMode.entries,
                                optionLabel = { it.displayName(activity) },
                                optionDescription = { it.description(activity) },
                                leadingIcon = SettingsLauncherIcons.Blur,
                                onOptionSelected = { viewModel.onMobileGluesMultidrawModeChanged(activity, it) }
                            )
                        }
                        item {
                            SettingsDropdownField(
                                label = stringResource(R.string.mobileglues_field_no_error_label),
                                valueText = uiState.mobileGluesNoErrorPolicy.displayName(activity),
                                enabled = !uiState.busy,
                                supportingText = stringResource(
                                    R.string.mobileglues_field_no_error_supporting
                                ),
                                options = MobileGluesNoErrorPolicy.entries,
                                optionLabel = { it.displayName(activity) },
                                optionDescription = { it.description(activity) },
                                leadingIcon = SettingsLauncherIcons.Shield,
                                onOptionSelected = { viewModel.onMobileGluesNoErrorPolicyChanged(activity, it) }
                            )
                        }
                        item {
                            SettingsDropdownField(
                                label = stringResource(R.string.mobileglues_field_custom_gl_label),
                                valueText = uiState.mobileGluesCustomGlVersion.displayName(activity),
                                enabled = !uiState.busy,
                                supportingText = stringResource(
                                    R.string.mobileglues_field_custom_gl_supporting
                                ),
                                options = MobileGluesCustomGlVersion.entries,
                                optionLabel = { it.displayName(activity) },
                                optionDescription = { it.description(activity) },
                                leadingIcon = SettingsLauncherIcons.Memory,
                                onOptionSelected = { viewModel.onMobileGluesCustomGlVersionChanged(activity, it) }
                            )
                        }
                    }

                    SettingsGroup(
                        title = stringResource(R.string.mobileglues_section_extension_title),
                        dividerStartIndent = 50.dp,
                    ) {
                        item {
                            SettingsSwitchItem(
                                SettingsSwitchSpec(
                                    checked = uiState.mobileGluesExtComputeShaderEnabled,
                                    enabled = !uiState.busy,
                                    title = stringResource(R.string.mobileglues_compute_shader_enabled),
                                    description = stringResource(R.string.mobileglues_compute_shader_desc),
                                    leadingIcon = SettingsLauncherIcons.Memory,
                                    onCheckedChange = {
                                        viewModel.onMobileGluesExtComputeShaderChanged(activity, it)
                                    }
                                )
                            )
                        }
                        item {
                            SettingsSwitchItem(
                                SettingsSwitchSpec(
                                    checked = uiState.mobileGluesExtTimerQueryEnabled,
                                    enabled = !uiState.busy,
                                    title = stringResource(R.string.mobileglues_timer_query_enabled),
                                    description = stringResource(R.string.mobileglues_timer_query_desc),
                                    leadingIcon = SettingsLauncherIcons.Clock,
                                    onCheckedChange = {
                                        viewModel.onMobileGluesExtTimerQueryChanged(activity, it)
                                    }
                                )
                            )
                        }
                        item {
                            SettingsSwitchItem(
                                SettingsSwitchSpec(
                                    checked = uiState.mobileGluesExtDirectStateAccessEnabled,
                                    enabled = !uiState.busy,
                                    title = stringResource(
                                        R.string.mobileglues_direct_state_access_enabled
                                    ),
                                    description = stringResource(R.string.mobileglues_direct_state_access_desc),
                                    leadingIcon = SettingsLauncherIcons.Zap,
                                    onCheckedChange = {
                                        viewModel.onMobileGluesExtDirectStateAccessChanged(activity, it)
                                    }
                                )
                            )
                        }
                        item {
                            SettingsDropdownField(
                                label = stringResource(R.string.mobileglues_field_angle_depth_clear_label),
                                valueText = uiState.mobileGluesAngleDepthClearFixMode.displayName(activity),
                                enabled = !uiState.busy,
                                supportingText = stringResource(
                                    R.string.mobileglues_field_angle_depth_clear_supporting
                                ),
                                options = MobileGluesAngleDepthClearFixMode.entries,
                                optionLabel = { it.displayName(activity) },
                                optionDescription = { it.description(activity) },
                                leadingIcon = SettingsLauncherIcons.Wrench,
                                onOptionSelected = {
                                    viewModel.onMobileGluesAngleDepthClearFixModeChanged(activity, it)
                                }
                            )
                        }
                    }

                    SettingsGroup(
                        title = stringResource(R.string.mobileglues_section_cache_image_title),
                        dividerStartIndent = 50.dp,
                    ) {
                        item {
                            SettingsDropdownField(
                                label = stringResource(R.string.mobileglues_field_glsl_cache_label),
                                valueText = uiState.mobileGluesGlslCacheSizePreset.displayName(activity),
                                enabled = !uiState.busy,
                                supportingText = stringResource(
                                    R.string.mobileglues_field_glsl_cache_supporting
                                ),
                                options = MobileGluesGlslCacheSizePreset.entries,
                                optionLabel = { it.displayName(activity) },
                                optionDescription = { it.description(activity) },
                                leadingIcon = SettingsLauncherIcons.Archive,
                                onOptionSelected = {
                                    viewModel.onMobileGluesGlslCacheSizePresetChanged(activity, it)
                                }
                            )
                        }
                        item {
                            SettingsDropdownField(
                                label = stringResource(R.string.mobileglues_field_fsr1_label),
                                valueText = uiState.mobileGluesFsr1QualityPreset.displayName(activity),
                                enabled = !uiState.busy,
                                supportingText = stringResource(R.string.mobileglues_field_fsr1_supporting),
                                options = MobileGluesFsr1QualityPreset.entries,
                                optionLabel = { it.displayName(activity) },
                                optionDescription = { it.description(activity) },
                                leadingIcon = SettingsLauncherIcons.Maximize,
                                onOptionSelected = {
                                    viewModel.onMobileGluesFsr1QualityPresetChanged(activity, it)
                                }
                            )
                        }
                    }
                }

                SettingsDependencyContent(uiState, SettingsLoadDomain.RENDERER) {
                    Text(
                        text = stringResource(
                            R.string.mobileglues_effective_renderer,
                            uiState.effectiveRendererBackend.displayName
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }

    if (showWarningDialog) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.mobileglues_warning_title)) },
            text = {
                Text(
                    text = stringResource(R.string.mobileglues_warning_message),
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    warningAccepted = true
                    showWarningDialog = false
                    val action = pendingAction
                    pendingAction = null
                    action?.invoke()
                }) {
                    Text(stringResource(R.string.common_action_acknowledge))
                }
            }
        )
    }
}

private fun currentMobileGluesSettings(
    uiState: SettingsScreenViewModel.UiState
): MobileGluesSettings {
    return MobileGluesSettings(
        anglePolicy = uiState.mobileGluesAnglePolicy,
        noErrorPolicy = uiState.mobileGluesNoErrorPolicy,
        multidrawMode = uiState.mobileGluesMultidrawMode,
        extComputeShaderEnabled = uiState.mobileGluesExtComputeShaderEnabled,
        extTimerQueryEnabled = uiState.mobileGluesExtTimerQueryEnabled,
        extDirectStateAccessEnabled = uiState.mobileGluesExtDirectStateAccessEnabled,
        glslCacheSizePreset = uiState.mobileGluesGlslCacheSizePreset,
        angleDepthClearFixMode = uiState.mobileGluesAngleDepthClearFixMode,
        customGlVersion = uiState.mobileGluesCustomGlVersion,
        fsr1QualityPreset = uiState.mobileGluesFsr1QualityPreset,
    )
}

private fun currentMobileGluesParameterLines(
    context: Context,
    settings: MobileGluesSettings
): List<String> {
    val enabledText = context.getString(R.string.settings_status_enabled)
    val disabledText = context.getString(R.string.settings_status_disabled)
    fun state(enabled: Boolean): String = if (enabled) enabledText else disabledText
    return listOf(
        context.getString(
            R.string.mobileglues_param_angle_policy,
            settings.anglePolicy.displayName(context)
        ),
        context.getString(
            R.string.mobileglues_param_multidraw_mode,
            settings.multidrawMode.displayName(context)
        ),
        context.getString(
            R.string.mobileglues_param_no_error_policy,
            settings.noErrorPolicy.displayName(context)
        ),
        context.getString(
            R.string.mobileglues_param_custom_gl_version,
            settings.customGlVersion.displayName(context)
        ),
        context.getString(
            R.string.mobileglues_param_compute_shader,
            state(settings.extComputeShaderEnabled)
        ),
        context.getString(
            R.string.mobileglues_param_timer_query,
            state(settings.extTimerQueryEnabled)
        ),
        context.getString(
            R.string.mobileglues_param_direct_state_access,
            state(settings.extDirectStateAccessEnabled)
        ),
        context.getString(
            R.string.mobileglues_param_angle_depth_clear,
            settings.angleDepthClearFixMode.displayName(context)
        ),
        context.getString(
            R.string.mobileglues_param_glsl_cache,
            settings.glslCacheSizePreset.displayName(context)
        ),
        context.getString(
            R.string.mobileglues_param_fsr1,
            settings.fsr1QualityPreset.displayName(context)
        ),
    )
}

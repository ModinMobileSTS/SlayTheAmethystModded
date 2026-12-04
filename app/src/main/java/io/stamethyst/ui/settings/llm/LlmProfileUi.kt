package io.stamethyst.ui.settings.llm

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.stamethyst.R
import io.stamethyst.backend.llm.LlmConfigProfile
import io.stamethyst.backend.llm.LlmEndpoint
import io.stamethyst.backend.llm.LlmSettings
import io.stamethyst.ui.LauncherAlertDialog as AlertDialog
import io.stamethyst.ui.settings.common.HapticTextButton
import io.stamethyst.ui.settings.common.SettingsGroupHeader
import io.stamethyst.ui.settings.common.SettingsGroupSurface
import io.stamethyst.ui.settings.common.performTapHapticFeedback
import io.stamethyst.ui.settings.common.settingsControlEnabled
import io.stamethyst.ui.settings.common.settingsGroupBorderColor
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal enum class LlmProfileCreatePreset(@param:StringRes val labelResId: Int) {
    BLANK(R.string.llm_profile_preset_blank),
    CLONE_CURRENT(R.string.llm_profile_preset_clone),
    DEEPSEEK(R.string.llm_tutorial_provider_deepseek),
    AIHUB(R.string.llm_tutorial_provider_aihub),
    AGENTROUTER(R.string.llm_tutorial_provider_agentrouter),
    SILICONFLOW(R.string.llm_tutorial_provider_siliconflow),
}

internal fun buildProfileSettingsForPreset(
    preset: LlmProfileCreatePreset,
    currentSettings: LlmSettings,
): LlmSettings = when (preset) {
    LlmProfileCreatePreset.BLANK -> LlmSettings(
        apiKey = "",
        baseUrl = "",
        modelName = "",
        models = emptyList(),
    )
    LlmProfileCreatePreset.CLONE_CURRENT -> currentSettings
    LlmProfileCreatePreset.DEEPSEEK -> LlmSettings(
        apiKey = "",
        baseUrl = "https://api.deepseek.com/v1",
        modelName = "",
        models = emptyList(),
        endpoint = LlmEndpoint.CHAT_COMPLETIONS,
        supportsImageInput = false,
    )
    LlmProfileCreatePreset.AIHUB -> LlmSettings(
        apiKey = "",
        baseUrl = "https://api.aihub8.top/v1",
        modelName = "",
        models = emptyList(),
        endpoint = LlmEndpoint.RESPONSES,
        supportsImageInput = true,
    )
    LlmProfileCreatePreset.AGENTROUTER -> LlmSettings(
        apiKey = "",
        baseUrl = "https://agentrouter.org/v1",
        modelName = "",
        models = emptyList(),
        endpoint = LlmEndpoint.RESPONSES,
        supportsImageInput = true,
    )
    LlmProfileCreatePreset.SILICONFLOW -> LlmSettings(
        apiKey = "",
        baseUrl = "https://api.siliconflow.cn/v1",
        modelName = "",
        models = emptyList(),
        endpoint = LlmEndpoint.CHAT_COMPLETIONS,
        supportsImageInput = false,
    )
}

@Composable
internal fun LlmConfigProfile.displayName(): String =
    name.ifBlank { stringResource(R.string.llm_profile_default_name) }

private fun hostLabel(baseUrl: String): String {
    val trimmed = baseUrl.trim()
    if (trimmed.isEmpty()) return ""
    return trimmed.toHttpUrlOrNull()?.host ?: trimmed
}

@Composable
internal fun LlmProfileSwitcherSection(
    profiles: List<LlmConfigProfile>,
    activeProfileId: String,
    enabled: Boolean,
    onSelectProfile: (String) -> Unit,
    onCreateClick: () -> Unit,
    onManageClick: () -> Unit,
) {
    val controlEnabled = settingsControlEnabled(enabled)
    val listState = rememberLazyListState()
    val view = LocalView.current
    val activeIndex = profiles.indexOfFirst { it.id == activeProfileId }

    LaunchedEffect(activeProfileId, profiles.size) {
        if (activeIndex >= 0) {
            listState.animateScrollToItem(activeIndex)
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsGroupHeader(
            title = stringResource(R.string.llm_profiles),
            trailingAction = {
                HapticTextButton(
                    onClick = onManageClick,
                    enabled = controlEnabled,
                ) {
                    Text(stringResource(R.string.llm_profiles_manage))
                }
            },
        )
        SettingsGroupSurface {
            LazyRow(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("llm-profile-switcher-row"),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(profiles, key = { it.id }) { profile ->
                    val selected = profile.id == activeProfileId
                    val label = profile.displayName()
                    FilterChip(
                        selected = selected,
                        enabled = controlEnabled,
                        onClick = {
                            if (!selected) {
                                performTapHapticFeedback(view)
                                onSelectProfile(profile.id)
                            }
                        },
                        label = {
                            Text(
                                text = label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leadingIcon = if (selected) {
                            {
                                Icon(
                                    painter = painterResource(R.drawable.ic_check_circle),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        } else {
                            null
                        },
                        modifier = Modifier.testTag("llm-profile-chip-${profile.id}"),
                    )
                }
                item(key = "add_profile_chip") {
                    AssistChip(
                        enabled = controlEnabled,
                        onClick = {
                            performTapHapticFeedback(view)
                            onCreateClick()
                        },
                        label = { Text(stringResource(R.string.llm_profile_new)) },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_add_circle),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        modifier = Modifier.testTag("llm-profile-add-chip"),
                    )
                }
            }
        }
    }
}

@Composable
internal fun LlmManageProfilesDialog(
    profiles: List<LlmConfigProfile>,
    activeProfileId: String,
    onDismiss: () -> Unit,
    onSelectProfile: (String) -> Unit,
    onCreateClick: () -> Unit,
    onRenameClick: (LlmConfigProfile) -> Unit,
    onDuplicateClick: (LlmConfigProfile) -> Unit,
    onDeleteClick: (LlmConfigProfile) -> Unit,
) {
    var expandedMenuProfileId by rememberSaveable { mutableStateOf<String?>(null) }
    val canDelete = profiles.size > 1

    AlertDialog(
        scrollableText = false,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.llm_profiles_manage_title, profiles.size)) },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.llm_done))
            }
        },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "create_button") {
                    OutlinedButton(
                        onClick = onCreateClick,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(painterResource(R.drawable.ic_add_circle), null, Modifier.size(18.dp))
                        Text(
                            text = stringResource(R.string.llm_profile_create_action),
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
                items(profiles, key = { it.id }) { profile ->
                    val selected = profile.id == activeProfileId
                    val displayName = profile.displayName()
                    val host = hostLabel(profile.settings.baseUrl).ifBlank {
                        stringResource(R.string.llm_profile_no_url)
                    }
                    val model = profile.settings.modelName.ifBlank {
                        stringResource(R.string.llm_profile_no_model)
                    }
                    val hasKey = profile.settings.apiKey.isNotBlank()

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        },
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (selected) MaterialTheme.colorScheme.primary else settingsGroupBorderColor(),
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    onClick = { onSelectProfile(profile.id) },
                                )
                                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = displayName,
                                        style = MaterialTheme.typography.bodyLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (!hasKey) {
                                        Surface(
                                            shape = RoundedCornerShape(percent = 50),
                                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                        ) {
                                            Text(
                                                text = stringResource(R.string.llm_profile_no_key),
                                                style = MaterialTheme.typography.labelSmall,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = "$host · $model",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Box {
                                IconButton(
                                    onClick = { expandedMenuProfileId = profile.id },
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_more_vert),
                                        contentDescription = stringResource(R.string.llm_profile_actions_desc, displayName),
                                    )
                                }
                                DropdownMenu(
                                    expanded = expandedMenuProfileId == profile.id,
                                    onDismissRequest = { expandedMenuProfileId = null },
                                ) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.llm_profile_rename)) },
                                        leadingIcon = {
                                            Icon(painterResource(R.drawable.ic_edit), null, Modifier.size(18.dp))
                                        },
                                        onClick = {
                                            expandedMenuProfileId = null
                                            onRenameClick(profile)
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.llm_profile_duplicate)) },
                                        leadingIcon = {
                                            Icon(painterResource(R.drawable.ic_content_copy), null, Modifier.size(18.dp))
                                        },
                                        onClick = {
                                            expandedMenuProfileId = null
                                            onDuplicateClick(profile)
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = stringResource(R.string.llm_profile_delete),
                                                color = if (canDelete) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_delete),
                                                contentDescription = null,
                                                tint = if (canDelete) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        },
                                        enabled = canDelete,
                                        onClick = {
                                            expandedMenuProfileId = null
                                            onDeleteClick(profile)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LlmCreateProfileDialog(
    activeProfileName: String,
    currentSettings: LlmSettings,
    onDismiss: () -> Unit,
    onCreate: (name: String, settings: LlmSettings) -> Unit,
) {
    var nameInput by rememberSaveable { mutableStateOf("") }
    var nameCustomized by rememberSaveable { mutableStateOf(false) }
    var selectedPreset by rememberSaveable { mutableStateOf(LlmProfileCreatePreset.BLANK) }

    val cloneSuggestedName = stringResource(R.string.llm_profile_copy_suffix, activeProfileName)
    val deepseekName = stringResource(R.string.llm_tutorial_provider_deepseek)
    val aihubName = stringResource(R.string.llm_tutorial_provider_aihub)
    val agentrouterName = stringResource(R.string.llm_tutorial_provider_agentrouter)
    val siliconflowName = stringResource(R.string.llm_tutorial_provider_siliconflow)

    fun suggestedNameFor(preset: LlmProfileCreatePreset): String = when (preset) {
        LlmProfileCreatePreset.BLANK -> ""
        LlmProfileCreatePreset.CLONE_CURRENT -> cloneSuggestedName
        LlmProfileCreatePreset.DEEPSEEK -> deepseekName
        LlmProfileCreatePreset.AIHUB -> aihubName
        LlmProfileCreatePreset.AGENTROUTER -> agentrouterName
        LlmProfileCreatePreset.SILICONFLOW -> siliconflowName
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.llm_profile_create_action)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = {
                        nameInput = it
                        nameCustomized = it.isNotBlank()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.llm_profile_name_label)) },
                    singleLine = true,
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.llm_profile_initial_content),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        LlmProfileCreatePreset.entries.forEach { preset ->
                            val checked = selectedPreset == preset
                            FilterChip(
                                selected = checked,
                                onClick = {
                                    selectedPreset = preset
                                    val suggested = suggestedNameFor(preset)
                                    if (!nameCustomized || nameInput.isBlank()) {
                                        nameInput = suggested
                                        nameCustomized = false
                                    }
                                },
                                label = { Text(stringResource(preset.labelResId)) },
                                leadingIcon = if (checked) {
                                    {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_check_circle),
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_action_close))
            }
        },
        confirmButton = {
            TextButton(
                enabled = nameInput.isNotBlank(),
                onClick = {
                    val trimmed = nameInput.trim()
                    if (trimmed.isNotEmpty()) {
                        onCreate(trimmed, buildProfileSettingsForPreset(selectedPreset, currentSettings))
                    }
                },
            ) {
                Text(stringResource(R.string.llm_profile_create_confirm))
            }
        },
    )
}

@Composable
internal fun LlmRenameProfileDialog(
    initialName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var nameInput by rememberSaveable(initialName) { mutableStateOf(initialName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.llm_profile_rename_title)) },
        text = {
            OutlinedTextField(
                value = nameInput,
                onValueChange = { nameInput = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.llm_profile_name_label)) },
                singleLine = true,
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_action_close))
            }
        },
        confirmButton = {
            TextButton(
                enabled = nameInput.isNotBlank(),
                onClick = {
                    val trimmed = nameInput.trim()
                    if (trimmed.isNotEmpty()) onConfirm(trimmed)
                },
            ) {
                Text(stringResource(R.string.common_action_save))
            }
        },
    )
}

@Composable
internal fun LlmDeleteProfileDialog(
    profileName: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.llm_profile_delete_title)) },
        text = { Text(stringResource(R.string.llm_profile_delete_message, profileName)) },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_action_close))
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = stringResource(R.string.llm_profile_delete),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
    )
}

package io.stamethyst.ui.settings.llm

import android.content.Context
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import io.stamethyst.ui.LauncherAlertDialog as AlertDialog
import androidx.compose.runtime.remember
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import io.stamethyst.R
import io.stamethyst.navigation.Route
import io.stamethyst.backend.llm.LlmConfigProfile
import io.stamethyst.backend.llm.LlmEndpoint
import io.stamethyst.backend.llm.LlmProfileState
import io.stamethyst.backend.llm.LlmSettings
import io.stamethyst.backend.llm.LlmSettingsRepository
import io.stamethyst.backend.llm.LlmSettingsEdit
import io.stamethyst.backend.llm.LlmSettingsPatch
import io.stamethyst.backend.network.BatteryOptimization
import io.stamethyst.backend.llm.LlmReasoningEffort
import io.stamethyst.backend.llm.LlmModelTestService
import io.stamethyst.backend.llm.OpenAiCompatibleModelConfig
import io.stamethyst.backend.llm.NewApiModel
import io.stamethyst.backend.llm.NewApiModelService
import io.stamethyst.backend.llm.llmSettingsErrorDetail
import io.stamethyst.backend.llm.isValidLlmBaseUrl
import io.stamethyst.backend.llm.DEFAULT_LLM_REQUEST_TIMEOUT_SECONDS
import io.stamethyst.backend.llm.MAX_LLM_REQUEST_TIMEOUT_SECONDS
import io.stamethyst.navigation.currentNavigator
import io.stamethyst.ui.settings.common.SettingsDetailRouteLayout
import io.stamethyst.ui.settings.common.settingsControlEnabled
import io.stamethyst.ui.settings.common.SettingsLlmRouteSpec
import io.stamethyst.ui.settings.common.SettingsGroup
import io.stamethyst.ui.settings.common.SettingsLauncherIcons
import io.stamethyst.ui.settings.common.SettingsSectionCard
import io.stamethyst.ui.settings.common.SettingsActionListItem
import io.stamethyst.ui.settings.common.SettingsDropdownField
import io.stamethyst.ui.settings.common.SwitchSettingRow
import io.stamethyst.ui.settings.core.SettingsScreenViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class LlmSettingsViewModel(
    private val repository: LlmSettingsRepository,
    writeDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val awaitDebounce: suspend () -> Unit = { delay(350) },
    private val fetchModels: suspend (String, String) -> List<NewApiModel> = { baseUrl, apiKey ->
        NewApiModelService().fetchModels(baseUrl, apiKey)
    },
    private val cacheCatalog: (String, List<NewApiModel>) -> Unit = { _, _ -> },
) : ViewModel() {
    var profileState by mutableStateOf(repository.getProfileState())
        private set
    val profiles: List<LlmConfigProfile>
        get() = profileState.profiles
    val activeProfileId: String
        get() = profileState.activeProfile.id
    val settings: LlmSettings
        get() = profileState.activeProfile.settings
    var refreshingModels by mutableStateOf(false)
        private set
    var modelFetchError by mutableStateOf<String?>(null)
        private set
    var remoteModelsEmpty by mutableStateOf(false)
        private set
    var saveError by mutableStateOf(false)
        private set
    var testingModel by mutableStateOf(false)
        private set
    var modelTestResult by mutableStateOf<String?>(null)
        private set
    var modelTestError by mutableStateOf<String?>(null)
        private set
    var showModelTestResult by mutableStateOf(false)
        private set

    // Drain queued edits even when navigation clears this ViewModel.
    // Conflate wakeups, not edits: a timeout change must not drop a queued key/model change.
    private val writes = Channel<Unit>(Channel.CONFLATED)
    private val pendingEdits = mutableListOf<LlmSettingsEdit>()
    private val ioMutex = Mutex()
    private val writeScope = CoroutineScope(SupervisorJob() + writeDispatcher)

    init {
        writeScope.launch {
            try {
                for (ignored in writes) {
                    awaitDebounce()
                    while (writes.tryReceive().isSuccess) Unit
                    ioMutex.withLock {
                        val edits = pendingEdits.toList()
                        runCatching {
                            withContext(ioDispatcher) { repository.updateState(edits) }
                        }.onSuccess { persisted ->
                            pendingEdits.removeAll(edits.toSet())
                            // Edits received during IO remain visible and queued for the next write.
                            profileState = repository.previewState(persisted, pendingEdits)
                            saveError = false
                        }.onFailure { saveError = true }
                    }
                }
            } finally {
                ioMutex.withLock {}
                writeScope.cancel()
            }
        }
    }

    fun edit(patch: LlmSettingsPatch, expectedProfileId: String? = null): Boolean {
        if (patch.apiKey != null && patch.apiKey.isBlank()) {
            repository.discardPendingApiKey(pendingEdits)
            refreshSettings()
        }
        val edit = repository.newEdit(patch, expectedProfileId) ?: return false
        pendingEdits += edit
        profileState = profileState.withActiveSettings(edit.patch.applyTo(settings))
        writes.trySend(Unit)
        return true
    }

    fun retrySave() {
        writes.trySend(Unit)
    }

    fun refreshSettings() {
        profileState = repository.previewState(repository.getProfileState(), pendingEdits)
    }

    fun selectProfile(profileId: String) {
        if (profileId == activeProfileId) return
        runProfileAction(flushPendingFirst = true, clearPendingAfter = false) {
            repository.selectProfile(profileId)
        }
    }

    fun createProfile(name: String, initialSettings: LlmSettings = LlmSettings()) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        runProfileAction(flushPendingFirst = true, clearPendingAfter = false) {
            repository.createProfile(name = trimmed, settings = initialSettings, activate = true)
        }
    }

    fun duplicateProfile(sourceProfileId: String, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        runProfileAction(flushPendingFirst = true, clearPendingAfter = false) {
            repository.duplicateProfile(sourceProfileId = sourceProfileId, name = trimmed, activate = true)
        }
    }

    fun renameProfile(profileId: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        runProfileAction(flushPendingFirst = true, clearPendingAfter = false) {
            repository.renameProfile(profileId = profileId, newName = trimmed)
        }
    }

    fun deleteProfile(profileId: String) {
        val deletingActive = profileId == activeProfileId
        runProfileAction(flushPendingFirst = !deletingActive, clearPendingAfter = deletingActive) {
            repository.deleteProfile(profileId)
        }
    }

    private fun runProfileAction(
        flushPendingFirst: Boolean,
        clearPendingAfter: Boolean,
        action: () -> LlmProfileState,
    ) {
        writeScope.launch {
            ioMutex.withLock {
                val edits = if (flushPendingFirst) pendingEdits.toList() else emptyList()
                val snapshotToClear = if (clearPendingAfter) pendingEdits.toList() else emptyList()
                runCatching {
                    withContext(ioDispatcher) {
                        if (edits.isNotEmpty()) {
                            repository.updateState(edits)
                        }
                        action()
                    }
                }.onSuccess { updated ->
                    if (edits.isNotEmpty()) {
                        pendingEdits.removeAll(edits.toSet())
                    }
                    if (snapshotToClear.isNotEmpty()) {
                        pendingEdits.removeAll(snapshotToClear.toSet())
                    }
                    profileState = repository.previewState(updated, pendingEdits)
                    saveError = false
                }.onFailure { saveError = true }
            }
        }
    }

    fun clearTransientModelErrors() {
        modelFetchError = null
        remoteModelsEmpty = false
    }

    fun addModels(modelIds: List<String>) {
        refreshSettings()
        val merged = (settings.models + modelIds).map(String::trim).filter(String::isNotEmpty).distinct()
        edit(LlmSettingsPatch(
            models = merged,
            modelName = if (settings.modelName.isBlank()) merged.firstOrNull().orEmpty() else null,
        ))
    }

    fun replaceModels(modelIds: List<String>, expectedProfileId: String? = null): Boolean {
        refreshSettings()
        if (expectedProfileId != null && activeProfileId != expectedProfileId) return false
        val models = modelIds.map(String::trim).filter(String::isNotEmpty).distinct()
        return edit(
            LlmSettingsPatch(
                models = models,
                modelName = settings.modelName.takeIf { it in models } ?: models.firstOrNull().orEmpty(),
            ),
            expectedProfileId = expectedProfileId,
        )
    }

    fun removeModel(model: String) {
        refreshSettings()
        val remaining = settings.models - model
        edit(LlmSettingsPatch(
            models = remaining,
            modelName = if (settings.modelName == model) remaining.firstOrNull().orEmpty() else null,
        ))
    }

    override fun onCleared() {
        writes.close()
        super.onCleared()
    }

    fun refreshModels(baseUrl: String, apiKey: String) {
        if (refreshingModels || baseUrl.isBlank() || apiKey.isBlank()) return
        val targetProfileId = activeProfileId
        refreshingModels = true
        modelFetchError = null
        remoteModelsEmpty = false
        viewModelScope.launch {
            runCatching { withContext(ioDispatcher) {
                fetchModels(baseUrl, apiKey).also { models ->
                    cacheCatalog(baseUrl, models)
                }
            } }
                .onSuccess { models ->
                    if (activeProfileId == targetProfileId &&
                        replaceModels(models.map { it.id }, expectedProfileId = targetProfileId)
                    ) {
                        remoteModelsEmpty = models.isEmpty()
                    }
                }
                .onFailure { error ->
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    refreshSettings()
                    if (activeProfileId == targetProfileId) {
                        modelFetchError = llmSettingsErrorDetail(error, apiKey)
                    }
                }
            refreshingModels = false
        }
    }

    fun testModel(config: OpenAiCompatibleModelConfig) {
        if (testingModel) return
        testingModel = true
        modelTestResult = null
        modelTestError = null
        showModelTestResult = true
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { LlmModelTestService().test(config) } }
                .onSuccess { modelTestResult = it }
                .onFailure { error ->
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    modelTestError = llmSettingsErrorDetail(error, config.apiKey)
                }
            testingModel = false
        }
    }

    fun dismissModelTestResult() {
        showModelTestResult = false
    }

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    LlmSettingsViewModel(LlmSettingsRepository(context.applicationContext)) { baseUrl, models ->
                        io.stamethyst.ui.aimod.AiContextLimits.cacheCatalog(context.applicationContext, baseUrl, models)
                    } as T
            }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LauncherLlmSettingsScreen(
    modifier: Modifier = Modifier,
    uiState: SettingsScreenViewModel.UiState,
) {
    val navigator = currentNavigator
    LlmSettingsContent(
        modifier = modifier,
        uiState = uiState,
        onGoBack = navigator::goBack,
        onOpenTutorial = { navigator.push(Route.SettingsLlmTutorial) },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LlmSettingsContent(
    modifier: Modifier = Modifier,
    uiState: SettingsScreenViewModel.UiState,
    embedded: Boolean = false,
    onGoBack: () -> Unit = {},
    onOpenTutorial: () -> Unit,
    settingsViewModel: LlmSettingsViewModel? = null,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var batteryExempt by remember(context) { mutableStateOf(BatteryOptimization.isExempt(context)) }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                batteryExempt = BatteryOptimization.isExempt(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val viewModel: LlmSettingsViewModel = settingsViewModel ?: viewModel(factory = LlmSettingsViewModel.factory(context))
    DisposableEffect(viewModel, lifecycleOwner) {
        viewModel.refreshSettings()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshSettings()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val profiles = viewModel.profiles
    val activeProfileId = viewModel.activeProfileId
    val current = viewModel.settings
    var apiKey by remember { mutableStateOf("") }
    var baseUrl by rememberSaveable { mutableStateOf(current.baseUrl) }
    var syncedProfileId by rememberSaveable { mutableStateOf(activeProfileId) }
    val modelName = current.modelName
    val endpoint = current.endpoint
    val requestTimeoutSeconds = current.requestTimeoutSeconds
    val supportsImageInput = current.supportsImageInput
    val models = current.models
    var customModelInput by rememberSaveable { mutableStateOf("") }
    var showModels by rememberSaveable { mutableStateOf(false) }
    var showAddCustomModel by rememberSaveable { mutableStateOf(false) }
    var modelQuery by rememberSaveable { mutableStateOf("") }
    var showManageProfiles by rememberSaveable { mutableStateOf(false) }
    var showCreateProfile by rememberSaveable { mutableStateOf(false) }
    var renamingProfileId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingProfileId by rememberSaveable { mutableStateOf<String?>(null) }
    val effectiveKey = apiKey.trim().ifEmpty { current.apiKey }
    fun validBaseUrl(value: String) = isValidLlmBaseUrl(value)
    LaunchedEffect(activeProfileId) {
        if (syncedProfileId != activeProfileId) {
            syncedProfileId = activeProfileId
            baseUrl = viewModel.settings.baseUrl
            apiKey = ""
            modelQuery = ""
            viewModel.clearTransientModelErrors()
        }
    }
    LaunchedEffect(current.baseUrl) {
        // Keep raw typing (notably a trailing slash) while reflecting another editor's saved URL.
        if ((baseUrl.isBlank() || validBaseUrl(baseUrl)) && baseUrl.trim().trimEnd('/') != current.baseUrl) {
            baseUrl = current.baseUrl
        }
    }
    LaunchedEffect(current.apiKey) {
        if (apiKey.isNotBlank() && apiKey.trim() != current.apiKey) apiKey = ""
    }
    val validUrl = validBaseUrl(baseUrl)
    val showUrlError = baseUrl.isNotBlank() && !validUrl
    val draft = current.copy(
        apiKey = effectiveKey,
        baseUrl = if (validUrl) baseUrl.trim().trimEnd('/') else current.baseUrl,
    )
    SettingsDetailRouteLayout(
        embedded = embedded,
        modifier = modifier.imePadding(),
        uiState = uiState,
        spec = SettingsLlmRouteSpec,
        onGoBack = onGoBack,
    ) {
        LlmProfileSwitcherSection(
            profiles = profiles,
            activeProfileId = activeProfileId,
            enabled = !uiState.busy,
            onSelectProfile = viewModel::selectProfile,
            onCreateClick = { showCreateProfile = true },
            onManageClick = { showManageProfiles = true },
        )
        SettingsGroup(
            topSpacing = 0.dp,
            dividerStartIndent = 50.dp,
        ) {
            item {
                SettingsActionListItem(
                    title = stringResource(R.string.llm_tutorial_title),
                    supportingText = stringResource(R.string.llm_tutorial_entry_hint),
                    leadingIcon = SettingsLauncherIcons.Tutorial,
                    enabled = true,
                    onClick = onOpenTutorial,
                )
            }
            item {
                // Doze suspends network access and ignores wake locks; the allowlist is the only
                // documented way to keep a background run reachable, so make it discoverable here.
                SettingsActionListItem(
                    title = stringResource(R.string.llm_battery_exemption_title),
                    supportingText = stringResource(
                        if (batteryExempt) R.string.llm_battery_exemption_granted
                        else R.string.llm_battery_exemption_summary,
                    ),
                    leadingIcon = SettingsLauncherIcons.Battery,
                    enabled = true,
                    onClick = {
                        val intent = if (BatteryOptimization.isExempt(context)) {
                            // Android requires the user to remove the exemption in system settings.
                            BatteryOptimization.fallbackIntent(context)
                        } else {
                            BatteryOptimization.requestIntent(context)
                        }
                        intent?.let {
                            runCatching { context.startActivity(it) }
                        }
                    },
                )
            }
        }
        if (viewModel.saveError) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(R.string.llm_save_failed),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = viewModel::retrySave) { Text(stringResource(R.string.llm_retry)) }
            }
        }
        Column {
            SettingsSectionCard(title = stringResource(R.string.llm_connection), iconResId = R.drawable.ic_link) {
                OutlinedTextField(
                    value = baseUrl,
                    enabled = settingsControlEnabled(!uiState.busy),
                    onValueChange = {
                        baseUrl = it
                        if (validBaseUrl(it)) viewModel.edit(LlmSettingsPatch(baseUrl = it))
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.settings_llm_base_url)) },
                    supportingText = {
                        Text(stringResource(if (showUrlError) R.string.llm_invalid_url else R.string.settings_llm_base_url_hint))
                    },
                    isError = showUrlError,
                    singleLine = true,
                )
            }
        }
        Column {
            SettingsSectionCard(title = stringResource(R.string.llm_credentials), iconResId = R.drawable.ic_lan_room_key) {
                OutlinedTextField(
                    value = apiKey,
                    enabled = settingsControlEnabled(!uiState.busy),
                    onValueChange = {
                        apiKey = it
                        viewModel.edit(LlmSettingsPatch(apiKey = it))
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.settings_llm_api_key)) },
                    supportingText = {
                        Text(
                            stringResource(
                                if (effectiveKey.isNotBlank()) R.string.llm_key_saved_hint
                                else R.string.llm_key_empty_hint,
                            ),
                        )
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                )
            }
        }
        Column {
            SettingsSectionCard(title = stringResource(R.string.llm_models), iconResId = R.drawable.ic_llm_support) {
                SettingsActionListItem(
                    title = stringResource(R.string.llm_manage_models, models.size),
                    supportingText = if (modelName.isBlank()) stringResource(R.string.llm_models_empty)
                        else stringResource(R.string.llm_active_model, modelName),
                    leadingIcon = SettingsLauncherIcons.Memory,
                    enabled = true,
                    onClick = { showModels = true },
                )
                OutlinedButton(
                    onClick = {
                        viewModel.testModel(
                            OpenAiCompatibleModelConfig(
                                baseUrl = draft.baseUrl,
                                apiKey = draft.apiKey,
                                modelName = draft.modelName,
                                endpoint = draft.endpoint,
                                requestTimeoutSeconds = draft.requestTimeoutSeconds,
                                reasoningEffort = draft.reasoningEffort,
                            ),
                        )
                    },
                    enabled = settingsControlEnabled(
                        !viewModel.testingModel && effectiveKey.isNotBlank() && validUrl && modelName.isNotBlank(),
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(painterResource(R.drawable.ic_play_arrow), null, Modifier.size(18.dp))
                    Text(stringResource(R.string.llm_test_model), Modifier.padding(start = 8.dp))
                }
                if (viewModel.refreshingModels) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        Column {
            SettingsSectionCard(title = stringResource(R.string.llm_request_options), iconResId = R.drawable.ic_settings_other) {
                SettingsDropdownField(
                    label = stringResource(R.string.settings_llm_endpoint),
                    valueText = stringResource(if (endpoint == LlmEndpoint.CHAT_COMPLETIONS) R.string.settings_llm_chat_completions else R.string.settings_llm_responses),
                    enabled = true,
                    options = LlmEndpoint.entries,
                    optionLabel = { stringResource(if (it == LlmEndpoint.CHAT_COMPLETIONS) R.string.settings_llm_chat_completions else R.string.settings_llm_responses) },
                    leadingIcon = SettingsLauncherIcons.Link,
                    onOptionSelected = { viewModel.edit(LlmSettingsPatch(endpoint = it)) },
                )
                SettingsDropdownField(
                    label = stringResource(R.string.settings_llm_timeout),
                    valueText = stringResource(R.string.settings_llm_timeout_value, requestTimeoutSeconds / 60),
                    enabled = true,
                    options = listOf(60, 180, DEFAULT_LLM_REQUEST_TIMEOUT_SECONDS, 600, MAX_LLM_REQUEST_TIMEOUT_SECONDS),
                    optionLabel = { stringResource(R.string.settings_llm_timeout_value, it / 60) },
                    leadingIcon = SettingsLauncherIcons.Clock,
                    onOptionSelected = { viewModel.edit(LlmSettingsPatch(requestTimeoutSeconds = it)) },
                )
                LlmReasoningOptions(current.availableReasoningEfforts) {
                    viewModel.edit(LlmSettingsPatch(availableReasoningEfforts = it))
                }
                SwitchSettingRow(
                    checked = supportsImageInput,
                    enabled = true,
                    title = stringResource(R.string.settings_llm_image_input),
                    description = stringResource(R.string.settings_llm_image_input_hint),
                    leadingIcon = SettingsLauncherIcons.CustomImage,
                    onCheckedChange = { viewModel.edit(LlmSettingsPatch(supportsImageInput = it)) },
                )
            }
        }
    }

    if (showModels) {
        AlertDialog(
            scrollableText = false,
            onDismissRequest = { showModels = false },
            title = { Text(stringResource(R.string.llm_manage_models, models.size)) },
            confirmButton = {
                TextButton(onClick = { showModels = false }) { Text(stringResource(R.string.llm_done)) }
            },
            text = {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = { showAddCustomModel = true },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(painterResource(R.drawable.ic_add_circle), null, Modifier.size(18.dp))
                                Text(
                                    stringResource(R.string.llm_add_custom_model),
                                    Modifier.padding(start = 8.dp),
                                )
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { viewModel.refreshModels(baseUrl, effectiveKey) },
                                    enabled = !viewModel.refreshingModels && effectiveKey.isNotBlank() && validUrl,
                                ) {
                                    Icon(painterResource(R.drawable.ic_cloud_sync), null, Modifier.size(18.dp))
                                    Text(stringResource(R.string.llm_fetch_models), Modifier.padding(start = 8.dp))
                                }
                                TextButton(enabled = models.isNotEmpty(), onClick = {
                                    viewModel.edit(LlmSettingsPatch(models = emptyList(), modelName = ""))
                                }) {
                                    Icon(painterResource(R.drawable.ic_delete), null, Modifier.size(18.dp))
                                    Text(stringResource(R.string.llm_clear_models), Modifier.padding(start = 8.dp))
                                }
                            }
                            if (viewModel.refreshingModels) LinearProgressIndicator(Modifier.fillMaxWidth())
                            if (viewModel.remoteModelsEmpty) Text(stringResource(R.string.llm_remote_empty))
                            viewModel.modelFetchError?.let {
                                SelectionContainer {
                                    Text(stringResource(R.string.llm_fetch_failed, it), color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                    item {
                        OutlinedTextField(
                            value = modelQuery,
                            onValueChange = { modelQuery = it },
                            label = { Text(stringResource(R.string.llm_search_models)) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                    }
                    val visibleModels = models.filter { it.contains(modelQuery.trim(), ignoreCase = true) }
                    if (visibleModels.isEmpty()) {
                        item { Text(stringResource(if (models.isEmpty()) R.string.llm_models_empty else R.string.llm_no_matches)) }
                    }
                    items(visibleModels, key = { it }) { model ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Row(
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                    .selectable(selected = modelName == model, role = Role.RadioButton, onClick = {
                                        viewModel.edit(LlmSettingsPatch(modelName = model))
                                    }),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(model, Modifier.weight(1f).padding(end = 8.dp))
                                RadioButton(selected = modelName == model, onClick = null)
                            }
                            IconButton(onClick = {
                                viewModel.removeModel(model)
                            }) {
                                Icon(painterResource(R.drawable.ic_close), stringResource(R.string.llm_remove_model, model))
                            }
                        }
                    }
                }
            }
        )
    }

    if (showAddCustomModel) {
        AlertDialog(
            onDismissRequest = {
                showAddCustomModel = false
                customModelInput = ""
            },
            title = { Text(stringResource(R.string.llm_add_custom_model)) },
            text = {
                OutlinedTextField(
                    value = customModelInput,
                    onValueChange = { customModelInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.llm_custom_model_id)) },
                    singleLine = true,
                )
            },
            dismissButton = {
                TextButton(onClick = {
                    showAddCustomModel = false
                    customModelInput = ""
                }) { Text(stringResource(R.string.common_action_close)) }
            },
            confirmButton = {
                TextButton(
                    enabled = customModelInput.isNotBlank(),
                    onClick = {
                        val model = customModelInput.trim()
                        if (model.isNotEmpty()) {
                            viewModel.addModels(listOf(model))
                        }
                        showAddCustomModel = false
                        customModelInput = ""
                    },
                ) { Text(stringResource(R.string.common_action_save)) }
            },
        )
    }

    if (viewModel.showModelTestResult) {
        AlertDialog(
            onDismissRequest = { if (!viewModel.testingModel) viewModel.dismissModelTestResult() },
            title = { Text(stringResource(R.string.llm_test_model)) },
            confirmButton = {
                TextButton(
                    enabled = !viewModel.testingModel,
                    onClick = { viewModel.dismissModelTestResult() },
                ) { Text(stringResource(R.string.llm_done)) }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    when {
                        viewModel.testingModel -> {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text(stringResource(R.string.llm_test_model_running))
                        }
                        viewModel.modelTestError != null -> {
                            SelectionContainer {
                                Text(
                                    stringResource(R.string.llm_test_model_failed, viewModel.modelTestError.orEmpty()),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                        else -> {
                            Text(stringResource(R.string.llm_test_model_success))
                            Text(viewModel.modelTestResult.orEmpty())
                        }
                    }
                }
            },
        )
    }

    if (showManageProfiles) {
        val resources = LocalResources.current
        LlmManageProfilesDialog(
            profiles = profiles,
            activeProfileId = activeProfileId,
            onDismiss = { showManageProfiles = false },
            onSelectProfile = viewModel::selectProfile,
            onCreateClick = { showCreateProfile = true },
            onRenameClick = { profile -> renamingProfileId = profile.id },
            onDuplicateClick = { profile ->
                val baseName = profile.name.ifBlank { resources.getString(R.string.llm_profile_default_name) }
                viewModel.duplicateProfile(
                    sourceProfileId = profile.id,
                    name = resources.getString(R.string.llm_profile_copy_suffix, baseName),
                )
            },
            onDeleteClick = { profile -> deletingProfileId = profile.id },
        )
    }

    if (showCreateProfile) {
        val activeProfileName = viewModel.profileState.activeProfile.displayName()
        LlmCreateProfileDialog(
            activeProfileName = activeProfileName,
            currentSettings = draft,
            onDismiss = { showCreateProfile = false },
            onCreate = { name, initialSettings ->
                showCreateProfile = false
                showManageProfiles = false
                viewModel.createProfile(name = name, initialSettings = initialSettings)
            },
        )
    }

    profiles.firstOrNull { it.id == renamingProfileId }?.let { profile ->
        LlmRenameProfileDialog(
            initialName = profile.displayName(),
            onDismiss = { renamingProfileId = null },
            onConfirm = { newName ->
                renamingProfileId = null
                viewModel.renameProfile(profile.id, newName)
            },
        )
    }

    profiles.firstOrNull { it.id == deletingProfileId }?.let { profile ->
        LlmDeleteProfileDialog(
            profileName = profile.displayName(),
            onDismiss = { deletingProfileId = null },
            onConfirm = {
                deletingProfileId = null
                viewModel.deleteProfile(profile.id)
            },
        )
    }
}

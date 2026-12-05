package io.stamethyst.backend.llm

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.util.UUID
import java.util.WeakHashMap

private const val DEFAULT_LLM_BASE_URL = "https://api.deepseek.com/v1"
private const val DEFAULT_LLM_MODEL_NAME = "deepseek-flash"
const val DEFAULT_LLM_PROFILE_ID = "default"

data class LlmConfigProfile(
    val id: String = DEFAULT_LLM_PROFILE_ID,
    val name: String = "",
    val settings: LlmSettings = LlmSettings(),
)

data class LlmProfileState(
    val profiles: List<LlmConfigProfile> = listOf(LlmConfigProfile()),
    val activeProfileId: String = DEFAULT_LLM_PROFILE_ID,
) {
    val activeProfile: LlmConfigProfile
        get() = profiles.firstOrNull { it.id == activeProfileId } ?: profiles.first()

    internal fun withActiveSettings(settings: LlmSettings): LlmProfileState {
        val activeId = activeProfile.id
        return copy(
            profiles = profiles.map { profile ->
                if (profile.id == activeId) profile.copy(settings = settings) else profile
            },
            activeProfileId = activeId,
        )
    }
}

data class LlmSettings(
    val apiKey: String = "",
    val baseUrl: String = DEFAULT_LLM_BASE_URL,
    val modelName: String = DEFAULT_LLM_MODEL_NAME,
    val endpoint: LlmEndpoint = LlmEndpoint.CHAT_COMPLETIONS,
    val requestTimeoutSeconds: Int = DEFAULT_LLM_REQUEST_TIMEOUT_SECONDS,
    val reasoningEffort: LlmReasoningEffort = LlmReasoningEffort.LOW,
    val models: List<String> = listOf(modelName),
    /**
     * Whether the endpoint accepts image content parts. The agent sends screenshots as images only
     * when this is on; otherwise it describes them in text so a text-only model still answers.
     */
    val supportsImageInput: Boolean = true,
    val availableReasoningEfforts: List<LlmReasoningEffort> = LlmReasoningEffort.defaults,
) {
    fun isConfigured(): Boolean = apiKey.isNotBlank() && modelName.isNotBlank() && baseUrl.isNotBlank()
}

enum class LlmReasoningEffort {
    OFF,
    NONE,
    MINIMAL,
    LOW,
    MEDIUM,
    HIGH,
    XHIGH,
    MAX;

    companion object {
        val selectable = listOf(NONE, MINIMAL, LOW, MEDIUM, HIGH, XHIGH, MAX)
        val defaults = listOf(LOW, MEDIUM, HIGH, XHIGH, MAX)

        fun fromStored(value: String?): LlmReasoningEffort = entries.firstOrNull { it.name == value } ?: LOW

        fun normalize(options: List<LlmReasoningEffort>): List<LlmReasoningEffort> =
            selectable.filter { it in options }.ifEmpty { listOf(LOW) }
    }
}

/** Null means untouched, including an empty API-key input (which keeps the saved key). */
data class LlmSettingsPatch(
    val apiKey: String? = null,
    val baseUrl: String? = null,
    val modelName: String? = null,
    val endpoint: LlmEndpoint? = null,
    val requestTimeoutSeconds: Int? = null,
    val reasoningEffort: LlmReasoningEffort? = null,
    val models: List<String>? = null,
    val supportsImageInput: Boolean? = null,
    val availableReasoningEfforts: List<LlmReasoningEffort>? = null,
) {
    internal fun normalized() = copy(
        apiKey = apiKey?.trim()?.takeIf(String::isNotEmpty),
        baseUrl = baseUrl?.trim()?.trimEnd('/'),
        modelName = modelName?.trim(),
        requestTimeoutSeconds = requestTimeoutSeconds?.coerceIn(
            MIN_LLM_REQUEST_TIMEOUT_SECONDS, MAX_LLM_REQUEST_TIMEOUT_SECONDS,
        ),
        models = models?.map(String::trim)?.filter(String::isNotEmpty)?.distinct(),
        availableReasoningEfforts = availableReasoningEfforts?.let(LlmReasoningEffort::normalize),
    )

    // Stable field positions are only used by this process's edit-order fence, never persisted.
    internal fun applyTo(settings: LlmSettings, include: (Int) -> Boolean = { true }): LlmSettings {
        fun <T> field(index: Int, value: T?, current: T): T =
            if (value != null && include(index)) value else current
        val optionsChanged = availableReasoningEfforts != null && include(8)
        val options = LlmReasoningEffort.normalize(
            if (optionsChanged) availableReasoningEfforts!! else settings.availableReasoningEfforts,
        )
        val effort = field(5, reasoningEffort, settings.reasoningEffort)
        return settings.copy(
            apiKey = field(0, apiKey, settings.apiKey),
            baseUrl = field(1, baseUrl, settings.baseUrl),
            modelName = field(2, modelName, settings.modelName),
            endpoint = field(3, endpoint, settings.endpoint),
            requestTimeoutSeconds = field(4, requestTimeoutSeconds, settings.requestTimeoutSeconds),
            reasoningEffort = if (effort !in options && (effort != LlmReasoningEffort.OFF || optionsChanged))
                options.first() else effort,
            models = field(6, models, settings.models),
            supportsImageInput = field(7, supportsImageInput, settings.supportsImageInput),
            availableReasoningEfforts = options,
        )
    }
}

internal data class LlmSettingsEdit(
    val patch: LlmSettingsPatch,
    val revision: Long,
    val profileId: String? = null,
)

class LlmSettingsRepository(context: Context) {
    private val appContext = context.applicationContext
    private val encryptedPrefs by lazy { createEncryptedPrefsOrNull(appContext) }
    private val fallbackPrefs by lazy {
        appContext.getSharedPreferences(FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun get(): LlmSettings = getProfileState().activeProfile.settings

    fun getProfileState(): LlmProfileState = synchronized(editLock) {
        val preferEncrypted = runCatching {
            fallbackPrefs.getString(KEY_ACTIVE_STORE, null) == STORE_ENCRYPTED
        }.getOrElse { error ->
            Log.w(TAG, "Unable to read LLM storage selection.", error)
            false
        }
        // Legacy versions cleared fallback after a successful encrypted save. A populated legacy
        // fallback therefore represents recovery data, not an empty/default encrypted snapshot.
        if (preferEncrypted) {
            readState(encryptedPrefs) ?: readState(fallbackPrefs) ?: defaultProfileState()
        } else {
            readState(fallbackPrefs) ?: readState(encryptedPrefs) ?: defaultProfileState()
        }
    }

    fun set(settings: LlmSettings) = synchronized(editLock) {
        val order = editOrder()
        order.unpersistedFields.addAll(order.latest.indices)
        val currentState = getProfileState()
        persist(currentState.withActiveSettings(settings))
        // An explicit whole-settings replacement also supersedes older queued editor writes.
        order.latest.fill(++order.revision)
    }

    fun selectProfile(profileId: String): LlmProfileState = synchronized(editLock) {
        val currentState = getProfileState()
        if (profileId == currentState.activeProfile.id) return@synchronized currentState
        if (currentState.profiles.none { it.id == profileId }) return@synchronized currentState
        val updated = currentState.copy(activeProfileId = profileId)
        val order = editOrder()
        order.unpersistedFields.addAll(order.latest.indices)
        persist(updated)
        order.latest.fill(++order.revision)
        updated
    }

    fun createProfile(
        name: String,
        settings: LlmSettings = LlmSettings(),
        activate: Boolean = true,
    ): LlmProfileState = synchronized(editLock) {
        val currentState = getProfileState()
        val newProfile = LlmConfigProfile(
            id = UUID.randomUUID().toString(),
            name = name.trim(),
            settings = normalizeSettings(settings),
        )
        val updated = currentState.copy(
            profiles = currentState.profiles + newProfile,
            activeProfileId = if (activate) newProfile.id else currentState.activeProfile.id,
        )
        val order = editOrder()
        if (activate) {
            order.unpersistedFields.addAll(order.latest.indices)
        }
        persist(updated)
        if (activate) {
            order.latest.fill(++order.revision)
        }
        updated
    }

    fun duplicateProfile(
        sourceProfileId: String,
        name: String,
        activate: Boolean = true,
    ): LlmProfileState = synchronized(editLock) {
        val currentState = getProfileState()
        val source = currentState.profiles.firstOrNull { it.id == sourceProfileId }
            ?: currentState.activeProfile
        createProfile(name = name, settings = source.settings, activate = activate)
    }

    fun renameProfile(profileId: String, newName: String): LlmProfileState = synchronized(editLock) {
        val trimmed = newName.trim()
        val currentState = getProfileState()
        if (trimmed.isEmpty()) return@synchronized currentState
        val target = currentState.profiles.firstOrNull { it.id == profileId }
            ?: return@synchronized currentState
        if (target.name == trimmed) return@synchronized currentState
        val updated = currentState.copy(
            profiles = currentState.profiles.map { profile ->
                if (profile.id == profileId) profile.copy(name = trimmed) else profile
            },
        )
        persist(updated)
        updated
    }

    fun deleteProfile(profileId: String): LlmProfileState = synchronized(editLock) {
        val currentState = getProfileState()
        if (currentState.profiles.size <= 1) return@synchronized currentState
        val removeIndex = currentState.profiles.indexOfFirst { it.id == profileId }
        if (removeIndex < 0) return@synchronized currentState
        val remaining = currentState.profiles.filterNot { it.id == profileId }
        val switchingActive = currentState.activeProfile.id == profileId
        val nextActiveId = if (switchingActive) {
            remaining[(removeIndex - 1).coerceAtLeast(0)].id
        } else {
            currentState.activeProfile.id
        }
        val updated = currentState.copy(
            profiles = remaining,
            activeProfileId = nextActiveId,
        )
        val order = editOrder()
        if (switchingActive) {
            order.unpersistedFields.addAll(order.latest.indices)
        }
        persist(updated)
        if (switchingActive) {
            order.latest.fill(++order.revision)
        }
        updated
    }

    internal fun newEdit(
        patch: LlmSettingsPatch,
        expectedProfileId: String? = null,
    ): LlmSettingsEdit? = synchronized(editLock) {
        val currentActiveProfileId = getProfileState().activeProfile.id
        if (expectedProfileId != null && currentActiveProfileId != expectedProfileId) {
            return@synchronized null
        }
        val normalized = patch.normalized()
        val order = editOrder()
        val revision = ++order.revision
        var changed = false
        normalized.applyTo(LlmSettings()) { field ->
            order.latest[field] = revision
            changed = true
            true
        }
        if (changed) LlmSettingsEdit(normalized, revision, profileId = currentActiveProfileId) else null
    }

    internal fun discardPendingApiKey(edits: List<LlmSettingsEdit>) = synchronized(editLock) {
        val order = editOrder()
        // Clearing the input before debounce keeps the saved key. Do not cancel another
        // editor's newer key, nor replay a superseded key when this editor later retries.
        if (edits.any { it.patch.apiKey != null && it.revision == order.latest[0] }) {
            order.latest[0] = ++order.revision
        }
    }

    internal fun preview(settings: LlmSettings, edits: List<LlmSettingsEdit>): LlmSettings =
        synchronized(editLock) { mergeEdits(settings, edits) }

    internal fun previewState(state: LlmProfileState, edits: List<LlmSettingsEdit>): LlmProfileState =
        synchronized(editLock) {
            state.withActiveSettings(mergeEdits(state.activeProfile.settings, edits, state.activeProfile.id))
        }

    // Callers hold editLock; only fields still owned by these edits participate in retries.
    private fun mergeEdits(
        settings: LlmSettings,
        edits: List<LlmSettingsEdit>,
        activeProfileId: String? = null,
        appliedFields: MutableSet<Int>? = null,
    ): LlmSettings {
        val latest = editOrder().latest
        return edits.fold(settings) { current, edit ->
            if (activeProfileId != null && edit.profileId != null && edit.profileId != activeProfileId) {
                return@fold current
            }
            edit.patch.applyTo(current) { field ->
                (latest[field] == edit.revision).also { applied ->
                    if (applied) appliedFields?.add(field)
                }
            }
        }
    }

    /** Read/merge/write is atomic across both editor repositories, including their IO workers. */
    internal fun update(edits: List<LlmSettingsEdit>): LlmSettings =
        updateState(edits).activeProfile.settings

    internal fun updateState(edits: List<LlmSettingsEdit>): LlmProfileState = synchronized(editLock) {
        val currentState = getProfileState()
        val current = currentState.activeProfile.settings
        val order = editOrder()
        val appliedFields = mutableSetOf<Int>()
        val merged = mergeEdits(current, edits, currentState.activeProfile.id, appliedFields)
        // A failed SharedPreferences commit can already have changed its in-memory values.
        // Equality is only sufficient when these fields have no unconfirmed disk write.
        val nextState = currentState.withActiveSettings(merged)
        if (merged != current || appliedFields.any { it in order.unpersistedFields }) {
            order.unpersistedFields.addAll(appliedFields)
            persist(nextState)
        }
        nextState
    }

    private fun editOrder(): EditOrder = editOrders.getOrPut(appContext) { EditOrder() }

    private fun normalizeSettings(settings: LlmSettings): LlmSettings = settings.copy(
        apiKey = settings.apiKey.trim(),
        baseUrl = settings.baseUrl.trim().trimEnd('/'),
        modelName = settings.modelName.trim(),
        models = settings.models.map(String::trim).filter(String::isNotEmpty).distinct(),
        requestTimeoutSeconds = settings.requestTimeoutSeconds.coerceIn(
            MIN_LLM_REQUEST_TIMEOUT_SECONDS,
            MAX_LLM_REQUEST_TIMEOUT_SECONDS,
        ),
        availableReasoningEfforts = LlmReasoningEffort.normalize(settings.availableReasoningEfforts),
    )

    private fun normalizeProfileState(state: LlmProfileState): LlmProfileState {
        val normalizedProfiles = state.profiles.map { profile ->
            profile.copy(
                id = profile.id.trim().ifEmpty { DEFAULT_LLM_PROFILE_ID },
                name = profile.name.trim(),
                settings = normalizeSettings(profile.settings),
            )
        }.distinctBy { it.id }.ifEmpty { defaultProfileState().profiles }
        val activeId = normalizedProfiles.firstOrNull { it.id == state.activeProfileId }?.id
            ?: normalizedProfiles.first().id
        return LlmProfileState(
            profiles = normalizedProfiles,
            activeProfileId = activeId,
        )
    }

    private fun persist(state: LlmProfileState) {
        val normalized = normalizeProfileState(state)
        val savedEncrypted = encryptedPrefs?.let { write(it, normalized) } == true
        if (savedEncrypted) {
            // Commit the selection and remove the old plaintext snapshot atomically. An async
            // clear could resurrect it after restart, and a failed commit must remain retryable.
            check(selectEncryptedStore()) { "Unable to save LLM storage selection" }
        } else {
            check(write(fallbackPrefs, normalized, STORE_FALLBACK)) { "Unable to save LLM settings" }
        }
        // Every successful write persists a whole snapshot, including other editors' dirty fields.
        editOrder().unpersistedFields.clear()
    }

    private fun readState(prefs: SharedPreferences?): LlmProfileState? = prefs?.let {
        runCatching {
            // EncryptedSharedPreferences may contain only crypto metadata. That is not a saved
            // settings snapshot and must not hide a real snapshot in the other store.
            if (SETTINGS_KEYS.none(it::contains)) return@runCatching null
            val storedProfiles = it.getString(KEY_PROFILES, null)?.let(::parseProfilesJson)
            if (!storedProfiles.isNullOrEmpty()) {
                val activeId = it.getString(KEY_ACTIVE_PROFILE_ID, null)
                    ?.takeIf { candidate -> storedProfiles.any { profile -> profile.id == candidate } }
                    ?: storedProfiles.first().id
                return@runCatching LlmProfileState(
                    profiles = storedProfiles,
                    activeProfileId = activeId,
                )
            }
            if (LEGACY_SETTINGS_KEYS.none(it::contains)) return@runCatching null
            val legacy = readLegacySettings(it)
            LlmProfileState(
                profiles = listOf(LlmConfigProfile(id = DEFAULT_LLM_PROFILE_ID, name = "", settings = legacy)),
                activeProfileId = DEFAULT_LLM_PROFILE_ID,
            )
        }.getOrElse { error ->
            Log.w(TAG, "Unable to read LLM settings.", error)
            null
        }
    }

    private fun readLegacySettings(prefs: SharedPreferences): LlmSettings = LlmSettings(
        apiKey = prefs.getString(KEY_API_KEY, "").orEmpty(),
        baseUrl = prefs.getString(KEY_BASE_URL, DEFAULT_LLM_BASE_URL).orEmpty(),
        modelName = prefs.getString(KEY_MODEL_NAME, DEFAULT_LLM_MODEL_NAME).orEmpty(),
        models = prefs.getString(KEY_MODELS, null)?.let { value ->
            val array = org.json.JSONArray(value)
            List(array.length()) { index -> array.getString(index) }
        } ?: listOf(prefs.getString(KEY_MODEL_NAME, DEFAULT_LLM_MODEL_NAME).orEmpty()),
        endpoint = prefs.getString(KEY_ENDPOINT, LlmEndpoint.CHAT_COMPLETIONS.name)
            ?.let { value -> runCatching { LlmEndpoint.valueOf(value) }.getOrDefault(LlmEndpoint.CHAT_COMPLETIONS) }
            ?: LlmEndpoint.CHAT_COMPLETIONS,
        requestTimeoutSeconds = prefs.getInt(
            KEY_REQUEST_TIMEOUT_SECONDS,
            DEFAULT_LLM_REQUEST_TIMEOUT_SECONDS,
        ).coerceIn(MIN_LLM_REQUEST_TIMEOUT_SECONDS, MAX_LLM_REQUEST_TIMEOUT_SECONDS),
        reasoningEffort = LlmReasoningEffort.fromStored(prefs.getString(KEY_REASONING_EFFORT, null)),
        supportsImageInput = prefs.getBoolean(KEY_SUPPORTS_IMAGE_INPUT, true),
        availableReasoningEfforts = prefs.getString(KEY_REASONING_OPTIONS, null)?.let { value ->
            val array = org.json.JSONArray(value)
            LlmReasoningEffort.normalize(List(array.length()) { index ->
                LlmReasoningEffort.entries.firstOrNull { entry -> entry.name == array.optString(index) }
            }.filterNotNull())
        } ?: LlmReasoningEffort.defaults,
    )

    private fun parseProfilesJson(raw: String): List<LlmConfigProfile>? = runCatching {
        val array = org.json.JSONArray(raw)
        val result = ArrayList<LlmConfigProfile>(array.length())
        val seenIds = HashSet<String>()
        for (index in 0 until array.length()) {
            val obj = array.optJSONObject(index) ?: continue
            val id = obj.optString(JSON_ID, "").trim().ifEmpty { continue }
            if (!seenIds.add(id)) continue
            val name = obj.optString(JSON_NAME, "").trim()
            val modelName = obj.optString(KEY_MODEL_NAME, DEFAULT_LLM_MODEL_NAME)
            val modelsArray = obj.optJSONArray(KEY_MODELS)
            val models = if (modelsArray != null) {
                List(modelsArray.length()) { i -> modelsArray.optString(i, "") }
                    .map(String::trim)
                    .filter(String::isNotEmpty)
                    .distinct()
            } else {
                listOf(modelName).filter(String::isNotEmpty)
            }
            val optionsArray = obj.optJSONArray(KEY_REASONING_OPTIONS)
            val options = if (optionsArray != null) {
                LlmReasoningEffort.normalize(List(optionsArray.length()) { i ->
                    LlmReasoningEffort.entries.firstOrNull { entry -> entry.name == optionsArray.optString(i) }
                }.filterNotNull())
            } else {
                LlmReasoningEffort.defaults
            }
            val settings = LlmSettings(
                apiKey = obj.optString(KEY_API_KEY, ""),
                baseUrl = obj.optString(KEY_BASE_URL, DEFAULT_LLM_BASE_URL),
                modelName = modelName,
                models = models,
                endpoint = obj.optString(KEY_ENDPOINT, LlmEndpoint.CHAT_COMPLETIONS.name)
                    .let { value -> runCatching { LlmEndpoint.valueOf(value) }.getOrDefault(LlmEndpoint.CHAT_COMPLETIONS) },
                requestTimeoutSeconds = obj.optInt(
                    KEY_REQUEST_TIMEOUT_SECONDS,
                    DEFAULT_LLM_REQUEST_TIMEOUT_SECONDS,
                ).coerceIn(MIN_LLM_REQUEST_TIMEOUT_SECONDS, MAX_LLM_REQUEST_TIMEOUT_SECONDS),
                reasoningEffort = LlmReasoningEffort.fromStored(obj.optString(KEY_REASONING_EFFORT, "")),
                supportsImageInput = obj.optBoolean(KEY_SUPPORTS_IMAGE_INPUT, true),
                availableReasoningEfforts = options,
            )
            result += LlmConfigProfile(id = id, name = name, settings = settings)
        }
        result.takeIf { it.isNotEmpty() }
    }.getOrElse { error ->
        Log.w(TAG, "Unable to parse LLM profiles JSON.", error)
        null
    }

    private fun encodeProfilesJson(profiles: List<LlmConfigProfile>): String {
        val array = org.json.JSONArray()
        profiles.forEach { profile ->
            val s = profile.settings
            val obj = org.json.JSONObject()
                .put(JSON_ID, profile.id)
                .put(JSON_NAME, profile.name)
                .put(KEY_API_KEY, s.apiKey)
                .put(KEY_BASE_URL, s.baseUrl)
                .put(KEY_MODEL_NAME, s.modelName)
                .put(KEY_MODELS, org.json.JSONArray(s.models))
                .put(KEY_ENDPOINT, s.endpoint.name)
                .put(
                    KEY_REQUEST_TIMEOUT_SECONDS,
                    s.requestTimeoutSeconds.coerceIn(
                        MIN_LLM_REQUEST_TIMEOUT_SECONDS,
                        MAX_LLM_REQUEST_TIMEOUT_SECONDS,
                    ),
                )
                .put(KEY_REASONING_EFFORT, s.reasoningEffort.name)
                .put(KEY_SUPPORTS_IMAGE_INPUT, s.supportsImageInput)
                .put(KEY_REASONING_OPTIONS, org.json.JSONArray(s.availableReasoningEfforts.map { it.name }))
            array.put(obj)
        }
        return array.toString()
    }

    private fun selectEncryptedStore(): Boolean = runCatching {
        val editor = fallbackPrefs.edit()
        SETTINGS_KEYS.forEach { editor.remove(it) }
        editor.putString(KEY_ACTIVE_STORE, STORE_ENCRYPTED).commit()
    }.getOrElse { error ->
        Log.w(TAG, "Unable to save LLM storage selection.", error)
        false
    }

    private fun write(
        prefs: SharedPreferences,
        state: LlmProfileState,
        activeStore: String? = null,
    ): Boolean = runCatching {
        val settings = state.activeProfile.settings
        prefs.edit()
            .putString(KEY_API_KEY, settings.apiKey)
            .putString(KEY_BASE_URL, settings.baseUrl)
            .putString(KEY_MODEL_NAME, settings.modelName)
            .putString(KEY_MODELS, org.json.JSONArray(settings.models).toString())
            .putString(KEY_ENDPOINT, settings.endpoint.name)
            .putInt(
                KEY_REQUEST_TIMEOUT_SECONDS,
                settings.requestTimeoutSeconds.coerceIn(
                    MIN_LLM_REQUEST_TIMEOUT_SECONDS,
                    MAX_LLM_REQUEST_TIMEOUT_SECONDS,
                ),
            )
            .putString(KEY_REASONING_EFFORT, settings.reasoningEffort.name)
            .putBoolean(KEY_SUPPORTS_IMAGE_INPUT, settings.supportsImageInput)
            .putString(KEY_REASONING_OPTIONS, org.json.JSONArray(settings.availableReasoningEfforts.map { it.name }).toString())
            .putString(KEY_PROFILES, encodeProfilesJson(state.profiles))
            .putString(KEY_ACTIVE_PROFILE_ID, state.activeProfileId)
            .apply { if (activeStore != null) putString(KEY_ACTIVE_STORE, activeStore) }
            .commit()
    }.getOrElse { error ->
        Log.w(TAG, "Unable to save LLM settings.", error)
        false
    }

    private fun defaultProfileState(): LlmProfileState = LlmProfileState(
        profiles = listOf(LlmConfigProfile(id = DEFAULT_LLM_PROFILE_ID, name = "", settings = LlmSettings())),
        activeProfileId = DEFAULT_LLM_PROFILE_ID,
    )

    companion object {
        private class EditOrder(
            var revision: Long = 0,
            val latest: LongArray = LongArray(9),
            val unpersistedFields: MutableSet<Int> = mutableSetOf(),
        )
        private val editLock = Any()
        private val editOrders = WeakHashMap<Context, EditOrder>()
        private const val ENCRYPTED_PREFS_NAME = "llm_settings"
        private const val FALLBACK_PREFS_NAME = "llm_settings_fallback"
        // This non-secret marker is stored beside fallback data and changes in the same commit.
        private const val KEY_ACTIVE_STORE = "active_store"
        private const val STORE_ENCRYPTED = "encrypted"
        private const val STORE_FALLBACK = "fallback"
        private const val KEY_API_KEY = "api_key"
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_MODEL_NAME = "model_name"
        private const val KEY_MODELS = "models"
        private const val KEY_ENDPOINT = "endpoint"
        private const val KEY_REQUEST_TIMEOUT_SECONDS = "request_timeout_seconds"
        private const val KEY_REASONING_EFFORT = "reasoning_effort"
        private const val KEY_REASONING_OPTIONS = "reasoning_options"
        private const val KEY_SUPPORTS_IMAGE_INPUT = "supports_image_input"
        private const val KEY_PROFILES = "profiles"
        private const val KEY_ACTIVE_PROFILE_ID = "active_profile_id"
        private const val JSON_ID = "id"
        private const val JSON_NAME = "name"
        private val LEGACY_SETTINGS_KEYS = listOf(
            KEY_API_KEY, KEY_BASE_URL, KEY_MODEL_NAME, KEY_MODELS, KEY_ENDPOINT,
            KEY_REQUEST_TIMEOUT_SECONDS, KEY_REASONING_EFFORT, KEY_SUPPORTS_IMAGE_INPUT,
            KEY_REASONING_OPTIONS,
        )
        private val SETTINGS_KEYS = LEGACY_SETTINGS_KEYS + listOf(
            KEY_PROFILES, KEY_ACTIVE_PROFILE_ID,
        )
        private const val TAG = "LlmSettings"
    }
}

const val DEFAULT_LLM_REQUEST_TIMEOUT_SECONDS = 300
const val MIN_LLM_REQUEST_TIMEOUT_SECONDS = 60
const val MAX_LLM_REQUEST_TIMEOUT_SECONDS = 1200

private fun createEncryptedPrefsOrNull(context: Context): SharedPreferences? = runCatching {
    val masterKey = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()
    EncryptedSharedPreferences.create(
        context,
        "llm_settings",
        masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )
}.getOrElse { error ->
    Log.w("LlmSettings", "Encrypted storage unavailable; using fallback storage.", error)
    null
}

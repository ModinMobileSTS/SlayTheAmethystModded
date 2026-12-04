package io.stamethyst.backend.llm

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test

class LlmSettingsRepositoryTest {
    @Test fun availablePresetsAndSelectionSurviveRestart() {
        val encrypted = Preferences()
        val fallback = Preferences()
        val repository = repository(encrypted, fallback)
        val expected = LlmSettings(reasoningEffort = LlmReasoningEffort.XHIGH,
            availableReasoningEfforts = listOf(LlmReasoningEffort.MEDIUM, LlmReasoningEffort.XHIGH))
        repository.set(expected)
        assertEquals(expected, repository(encrypted.reopen(), fallback.reopen()).get())
    }

    @Test fun queuedEffortCannotReintroduceAnUnselectedPreset() {
        val repository = repository(Preferences(), Preferences())
        val oldEffort = repository.newEdit(LlmSettingsPatch(reasoningEffort = LlmReasoningEffort.MAX))!!
        val options = repository.newEdit(LlmSettingsPatch(availableReasoningEfforts = listOf(LlmReasoningEffort.MEDIUM)))!!
        repository.update(listOf(options))
        val actual = repository.update(listOf(oldEffort))
        assertEquals(listOf(LlmReasoningEffort.MEDIUM), actual.availableReasoningEfforts)
        assertEquals(LlmReasoningEffort.MEDIUM, actual.reasoningEffort)
    }

    private val old = LlmSettings(
        apiKey = "old-key", baseUrl = "https://old.invalid/v1", modelName = "old-model",
        models = listOf("old-model", "another"), endpoint = LlmEndpoint.RESPONSES,
        requestTimeoutSeconds = 600, reasoningEffort = LlmReasoningEffort.HIGH, supportsImageInput = false,
    )
    private val updated = old.copy(apiKey = "new-key", baseUrl = "https://new.invalid/v1")

    @Test fun emptyEncryptedStoreDoesNotHidePopulatedFallback() {
        val encrypted = Preferences()
        val fallback = saved(old)
        assertEquals(old, repository(encrypted, fallback).get())
        assertEquals(old, repository(encrypted.reopen(), fallback.reopen()).get())
    }

    @Test fun encryptedMetadataOnlyDoesNotCountAsSettings() {
        val encrypted = Preferences(mutableMapOf("crypto-keyset" to "not-LLM-settings"))
        assertEquals(old, repository(encrypted, saved(old)).get())
    }

    @Test fun emptyStoresReturnDefaultsWithoutWriting() {
        val encrypted = Preferences()
        val fallback = Preferences()
        assertEquals(LlmSettings(), repository(encrypted, fallback).get())
        assertEquals(0, encrypted.commits + fallback.commits)
    }

    @Test fun legacyEncryptedSettingsRemainReadableAndKeepAllFields() {
        val encrypted = saved(old)
        val fallback = Preferences()
        assertEquals(old, repository(encrypted, fallback).get())
        assertEquals(0, encrypted.commits + fallback.commits)
    }

    @Test fun legacyFallbackSnapshotTakesPrecedenceOverOldEncryptedSnapshot() {
        assertEquals(updated, repository(saved(old), saved(updated)).get())
    }

    @Test fun failedEncryptedWriteUsesFallbackAcrossReadersAndRestart() {
        val encrypted = saved(old).apply { throwOnWrite = true }
        val fallback = Preferences()
        val repository = repository(encrypted, fallback)
        repository.set(updated)

        assertEquals(updated, repository.get())
        assertEquals(updated, repository(encrypted, fallback).get())
        assertEquals(updated, repository(encrypted.reopen(), fallback.reopen()).get())
        assertEquals("old-key", encrypted.disk["api_key"])
        assertEquals("new-key", fallback.disk["api_key"])
    }

    @Test fun encryptedCommitFailureUpdatingMemoryStillPersistsFallbackForRestart() {
        val encrypted = saved(old).apply { failCommits = true }
        val fallback = Preferences()
        repository(encrypted, fallback).set(updated)
        assertEquals("new-key", encrypted.value.getString("api_key", null))
        assertEquals("old-key", encrypted.disk["api_key"])
        assertEquals(updated, repository(encrypted.reopen(), fallback.reopen()).get())
    }

    @Test fun recoveringEncryptedStoreDoesNotResurrectItsOldSnapshot() {
        val encrypted = saved(old).apply { throwOnWrite = true }
        val fallback = Preferences()
        repository(encrypted, fallback).set(updated)
        encrypted.throwOnWrite = false

        val recovered = repository(encrypted.reopen(), fallback.reopen())
        assertEquals(updated, recovered.get())
        val edit = recovered.newEdit(LlmSettingsPatch(requestTimeoutSeconds = 1200))!!
        val expected = updated.copy(requestTimeoutSeconds = 1200)
        assertEquals(expected, recovered.update(listOf(edit)))
        assertEquals(expected, repository(encrypted.reopen(), fallback.reopen()).get())
        assertFalse("A successful encrypted save removes the plaintext key", fallback.disk.containsKey("api_key"))
        assertFalse(fallback.disk.containsKey("base_url"))
    }

    @Test fun successfulEncryptedSaveClearsOnlyFallbackSettingsAndSurvivesReload() {
        val encrypted = saved(old)
        val fallback = saved(updated)
        fallback.disk["unrelated"] = "keep"
        val actualFallback = fallback.reopen()
        repository(encrypted, actualFallback).set(old)

        assertEquals(old, repository(encrypted.reopen(), actualFallback.reopen()).get())
        assertFalse(actualFallback.disk.containsKey("api_key"))
        assertEquals("keep", actualFallback.disk["unrelated"])
    }

    @Test fun fallbackSelectionSurvivesEncryptedStorageBecomingAvailableLater() {
        val encrypted = saved(old)
        val fallback = Preferences()
        repository(null, fallback).set(updated)
        assertEquals(updated, repository(encrypted, fallback.reopen()).get())
    }

    @Test fun selectorCommitFailureIsReportedAndRetryPersistsTheSwitch() {
        val encrypted = saved(old)
        val fallback = Preferences()
        repository(null, fallback).set(updated)
        val repository = repository(encrypted, fallback)
        fallback.failCommits = true
        val edit = repository.newEdit(LlmSettingsPatch(requestTimeoutSeconds = 1200))!!
        assertThrows(IllegalStateException::class.java) { repository.update(listOf(edit)) }
        // The old selector remains on disk, so a failed save must not be reported as successful.
        assertEquals(updated, repository(encrypted.reopen(), fallback.reopen()).get())

        fallback.failCommits = false
        val expected = updated.copy(requestTimeoutSeconds = 1200)
        assertEquals(expected, repository.update(listOf(edit)))
        assertEquals(expected, repository(encrypted.reopen(), fallback.reopen()).get())
    }

    @Test fun selectorWriteExceptionKeepsOldFallbackReadableAndRetryWorks() {
        val encrypted = saved(old)
        val fallback = Preferences()
        repository(null, fallback).set(updated)
        val repository = repository(encrypted, fallback)
        fallback.throwOnWrite = true
        assertThrows(IllegalStateException::class.java) { repository.set(old) }
        assertEquals(updated, repository.get())

        fallback.throwOnWrite = false
        repository.set(old)
        assertEquals(old, repository(encrypted.reopen(), fallback.reopen()).get())
    }

    @Test fun bothWritesFailWithoutReportingSuccessOrLosingDiskSnapshot() {
        val encrypted = saved(old).apply { throwOnWrite = true }
        val fallback = Preferences().apply { failCommits = true }
        assertThrows(IllegalStateException::class.java) { repository(encrypted, fallback).set(updated) }
        assertEquals(old, repository(encrypted.reopen(), fallback.reopen()).get())
    }

    @Test fun unreadableEncryptedSnapshotFallsBackToReadableSettings() {
        assertEquals(updated, repository(saved(old).apply { throwOnRead = true }, saved(updated)).get())
    }

    @Test fun unreadableFallbackDoesNotPreventReadingEncryptedSettings() {
        assertEquals(old, repository(saved(old), saved(updated).apply { throwOnRead = true }).get())
    }

    @Test fun explicitEncryptedSelectionWinsOverResidualFallbackFields() {
        val encrypted = saved(old)
        val fallback = Preferences()
        repository(encrypted, fallback).set(updated)
        val durable = fallback.reopen()
        durable.value.edit().putString("api_key", "stale-recovery-key").commit()

        assertEquals(updated, repository(encrypted.reopen(), durable.reopen()).get())
    }

    @Test fun encryptedSelectionStillRecoversWhenEncryptedSnapshotCannotBeRead() {
        val encrypted = saved(old)
        val fallback = Preferences()
        repository(encrypted, fallback).set(updated)
        fallback.value.edit().putString("api_key", "recovery-key").commit()
        encrypted.throwOnRead = true

        assertEquals("recovery-key", repository(encrypted, fallback).get().apiKey)
    }

    @Test fun unrecognizedSelectionKeepsLegacyFallbackRecoveryBehaviour() {
        val fallback = saved(updated)
        fallback.value.edit().putString("active_store", "unrecognized-future-value").commit()
        assertEquals(updated, repository(saved(old), fallback.reopen()).get())
    }

    @Test fun partialLegacySettingsRetainDefaultsForMissingFields() {
        val encrypted = Preferences(mutableMapOf("api_key" to "legacy-key", "model_name" to "legacy-model"))
        assertEquals(LlmSettings(
            apiKey = "legacy-key", modelName = "legacy-model", models = listOf("legacy-model"),
        ), repository(encrypted, Preferences()).get())
    }

    @Test fun legacySingleSettingsAppearAsDefaultProfileWithoutWriting() {
        val encrypted = saved(old)
        val fallback = Preferences()
        val state = repository(encrypted, fallback).getProfileState()
        assertEquals(1, state.profiles.size)
        assertEquals(DEFAULT_LLM_PROFILE_ID, state.activeProfileId)
        assertEquals("", state.activeProfile.name)
        assertEquals(old, state.activeProfile.settings)
        assertEquals(0, encrypted.commits + fallback.commits)
    }

    @Test fun profilesCanBeCreatedSwitchedDuplicatedRenamedDeletedAndSurviveRestart() {
        val encrypted = Preferences()
        val fallback = Preferences()
        val repo = repository(encrypted, fallback)
        repo.set(old)

        val relaySettings = LlmSettings(
            apiKey = "relay-key",
            baseUrl = "https://relay.invalid/v1/",
            modelName = "gpt-5.4",
            models = listOf("gpt-5.4", "gpt-5.4-mini"),
            endpoint = LlmEndpoint.RESPONSES,
            requestTimeoutSeconds = 180,
            reasoningEffort = LlmReasoningEffort.MEDIUM,
            supportsImageInput = true,
            availableReasoningEfforts = listOf(LlmReasoningEffort.LOW, LlmReasoningEffort.MEDIUM),
        )
        val afterCreate = repo.createProfile("Relay", relaySettings)
        assertEquals(2, afterCreate.profiles.size)
        val relayId = afterCreate.activeProfileId
        assertNotEquals(DEFAULT_LLM_PROFILE_ID, relayId)
        assertEquals(relaySettings.copy(baseUrl = "https://relay.invalid/v1"), repo.get())

        // Duplicate preserves independent copy.
        val afterDup = repo.duplicateProfile(relayId, "Relay Copy")
        assertEquals(3, afterDup.profiles.size)
        val copyId = afterDup.activeProfileId
        assertNotEquals(relayId, copyId)
        assertEquals("Relay Copy", afterDup.activeProfile.name)
        assertEquals("relay-key", repo.get().apiKey)

        // Rename updates only the target profile name.
        val afterRename = repo.renameProfile(copyId, "Backup Relay")
        assertEquals("Backup Relay", afterRename.profiles.first { it.id == copyId }.name)

        // Switch back to default profile and verify all fields are restored.
        val afterSelect = repo.selectProfile(DEFAULT_LLM_PROFILE_ID)
        assertEquals(DEFAULT_LLM_PROFILE_ID, afterSelect.activeProfileId)
        assertEquals(old, repo.get())

        // Restart preserves every profile and active selection.
        val reopened = repository(encrypted.reopen(), fallback.reopen())
        val reloadedState = reopened.getProfileState()
        assertEquals(3, reloadedState.profiles.size)
        assertEquals(DEFAULT_LLM_PROFILE_ID, reloadedState.activeProfileId)
        assertEquals(old, reopened.get())
        assertEquals("https://relay.invalid/v1", reloadedState.profiles.first { it.id == relayId }.settings.baseUrl)
        assertEquals("Backup Relay", reloadedState.profiles.first { it.id == copyId }.name)

        // Deleting active profile selects a remaining profile; cannot delete the last profile.
        val afterDeleteDefault = reopened.deleteProfile(DEFAULT_LLM_PROFILE_ID)
        assertEquals(2, afterDeleteDefault.profiles.size)
        assertEquals(relayId, afterDeleteDefault.activeProfileId)
        val afterDeleteCopy = reopened.deleteProfile(copyId)
        assertEquals(1, afterDeleteCopy.profiles.size)
        val afterDeleteLast = reopened.deleteProfile(relayId)
        assertEquals(1, afterDeleteLast.profiles.size)
        assertEquals(relayId, afterDeleteLast.activeProfileId)
    }

    @Test fun blankProfilePreservesEmptyUrlKeyAndModelsAcrossRestart() {
        val encrypted = Preferences()
        val fallback = Preferences()
        val repo = repository(encrypted, fallback)
        val blank = LlmSettings(apiKey = "", baseUrl = "", modelName = "", models = emptyList())
        val state = repo.createProfile("Blank", blank)
        val reloaded = repository(encrypted.reopen(), fallback.reopen()).getProfileState()
        assertEquals(state.activeProfileId, reloaded.activeProfileId)
        assertEquals(blank, reloaded.activeProfile.settings)
    }

    @Test fun recoveringEncryptedStoreClearsFallbackProfilesJsonAndActiveId() {
        val encrypted = Preferences().apply { throwOnWrite = true }
        val fallback = Preferences()
        repository(encrypted, fallback).createProfile("Relay", updated)
        assertTrue(fallback.disk.containsKey("profiles"))
        assertTrue(fallback.disk.containsKey("active_profile_id"))

        encrypted.throwOnWrite = false
        val recovered = repository(encrypted.reopen(), fallback.reopen())
        recovered.renameProfile(recovered.getProfileState().activeProfileId, "Relay Encrypted")
        assertFalse(fallback.disk.containsKey("profiles"))
        assertFalse(fallback.disk.containsKey("active_profile_id"))
        assertFalse(fallback.disk.containsKey("api_key"))
        val reloaded = repository(encrypted.reopen(), fallback.reopen()).getProfileState()
        assertEquals("Relay Encrypted", reloaded.activeProfile.name)
        assertEquals(updated, reloaded.activeProfile.settings)
    }

    @Test fun corruptedProfilesJsonFallsBackToLegacyFlatFields() {
        val encrypted = saved(old).apply { disk["profiles"] = "{not-json"; value.edit().putString("profiles", "{not-json").commit() }
        val state = repository(encrypted, Preferences()).getProfileState()
        assertEquals(1, state.profiles.size)
        assertEquals(old, state.activeProfile.settings)
    }

    private fun repository(encrypted: Preferences?, fallback: Preferences): LlmSettingsRepository {
        val context = object : ContextWrapper(Application()) {
            override fun getApplicationContext(): Context = this
        }
        return LlmSettingsRepository(context).also { repository ->
            // Inject at the preference boundary; no fake Android Keystore behaviour is required.
            mapOf("encryptedPrefs\$delegate" to encrypted?.value, "fallbackPrefs\$delegate" to fallback.value)
                .forEach { (field, prefs) ->
                    LlmSettingsRepository::class.java.getDeclaredField(field).apply { isAccessible = true }
                        .set(repository, lazyOf(prefs))
                }
        }
    }

    private fun saved(settings: LlmSettings) = Preferences(mutableMapOf(
        "api_key" to settings.apiKey, "base_url" to settings.baseUrl, "model_name" to settings.modelName,
        "models" to org.json.JSONArray(settings.models).toString(), "endpoint" to settings.endpoint.name,
        "request_timeout_seconds" to settings.requestTimeoutSeconds, "reasoning_effort" to settings.reasoningEffort.name,
        "supports_image_input" to settings.supportsImageInput,
    ))

    /** Models commit's memory-before-disk behaviour; reopening shares only the durable snapshot. */
    private class Preferences(val disk: MutableMap<String, Any?> = mutableMapOf()) {
        private val values = disk.toMutableMap()
        var throwOnRead = false
        var throwOnWrite = false
        var failCommits = false
        var commits = 0
        fun reopen() = Preferences(disk)
        private fun editor(): SharedPreferences.Editor {
            check(!throwOnWrite) { "Simulated preference write failure" }
            val staged = mutableMapOf<String, Any?>()
            var clear = false
            lateinit var editor: SharedPreferences.Editor
            editor = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { _, method, args ->
                when {
                    method.name.startsWith("put") -> { staged[args[0] as String] = args[1]; editor }
                    method.name == "clear" -> { clear = true; editor }
                    method.name == "remove" -> { staged[args[0] as String] = null; editor }
                    method.name == "commit" || method.name == "apply" -> {
                        if (clear) values.clear()
                        staged.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
                        commits++
                        if (failCommits) false else { disk.clear(); disk.putAll(values); true }
                    }
                    else -> null
                }
            } as SharedPreferences.Editor
            return editor
        }
        val value = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences::class.java)) { _, method, args ->
            when (method.name) {
                "edit" -> editor()
                "getAll" -> { check(!throwOnRead); values.toMap() }
                "contains" -> { check(!throwOnRead); values.containsKey(args[0]) }
                "getString", "getInt", "getLong", "getBoolean", "getFloat", "getStringSet" -> {
                    check(!throwOnRead)
                    values[args[0]] ?: args[1]
                }
                else -> null
            }
        } as SharedPreferences
    }
}

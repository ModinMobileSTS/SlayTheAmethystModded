package io.stamethyst.ui.main

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import io.stamethyst.R
import io.stamethyst.backend.mods.ModManager
import io.stamethyst.backend.mods.OptionalModStorageCoordinator
import io.stamethyst.backend.mods.OptionalModMetadataIndex
import io.stamethyst.backend.workshop.WorkshopContentPackageSelectionStore
import io.stamethyst.backend.workshop.WorkshopInstalledContentKind
import io.stamethyst.backend.workshop.WorkshopInstalledModRecord
import io.stamethyst.backend.workshop.WorkshopMetadataStore
import io.stamethyst.backend.workshop.WorkshopModCardState
import io.stamethyst.config.RuntimePaths
import io.stamethyst.ui.UiBusyOperation
import io.stamethyst.ui.UiText
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONArray
import org.json.JSONObject

/** Exercises the production profile controller and refresh pipeline. */
class ModLaunchProfileLoadingDiagnosisTest {
    @Test
    fun undoDisablesOnlyNewPrerequisitesIncludingTransitiveOnesAndAutosaves() = withFixture { host, controller ->
        seedMods(host, 6, dependencies = mapOf(
            0 to listOf("diagnosis_1", "diagnosis_2", "diagnosis_3"),
            2 to listOf("diagnosis_4"),
        ))
        val alreadyEnabled = setOf(jarPath(host, 1))
        ModManager.replaceEnabledOptionalModIds(host, alreadyEnabled)
        controller.refresh(host, storageAccessible = true)
        val mods = controller.snapshot().optionalMods.associateBy { it.storagePath }
        val root = mods.getValue(jarPath(host, 0))
        // Diagnosis 2 can be reached as an association as well as a prerequisite;
        // Diagnosis 5 can only be reached as an association.
        ModAssociationStore().apply {
            associate(host, root, mods.getValue(jarPath(host, 2)))
            associate(host, mods.getValue(jarPath(host, 2)), mods.getValue(jarPath(host, 5)))
        }
        controller.refresh(host, storageAccessible = true)

        controller.onToggleMod(host, root, true)

        val dialog = host.effects.filterIsInstance<MainScreenViewModel.Effect.ShowAutoEnabledDependenciesDialog>().single()
        assertEquals("Diagnosis 0", dialog.rootModName)
        assertEquals(setOf("Diagnosis 2", "Diagnosis 3", "Diagnosis 4"), dialog.dependencyNames.toSet())
        assertEquals((0..5).map { jarPath(host, it) }.toSet(), controller.enabledSelection())
        dialog.onUndo()
        val retained = alreadyEnabled + setOf(jarPath(host, 0), jarPath(host, 5))
        assertEquals(retained, controller.enabledSelection())
        assertEquals(retained, ModManager.listEnabledOptionalModFiles(host).map { it.absolutePath }.toSet())
        assertEquals(retained, ModLaunchProfileStore().readOnly(host).activeProfile?.enabledModKeys)
    }

    @Test
    fun batchUndoPreservesAllExplicitSelectionsAndDoesNotSaveManualProfile() = withFixture { host, controller ->
        seedMods(host, 3, dependencies = mapOf(0 to listOf("diagnosis_1", "diagnosis_2")))
        controller.refresh(host, storageAccessible = true)
        controller.setModLaunchProfileAutoSave(host, false)
        val explicit = setOf(jarPath(host, 0), jarPath(host, 1))
        val mods = controller.snapshot().optionalMods.associateBy { it.storagePath }

        controller.setModsSelected(host, explicit.map(mods::getValue), true)

        val dialog = host.effects.filterIsInstance<MainScreenViewModel.Effect.ShowAutoEnabledDependenciesDialog>().single()
        assertEquals(null, dialog.rootModName)
        assertEquals(listOf("Diagnosis 2"), dialog.dependencyNames)
        dialog.onUndo()
        assertEquals(explicit, controller.enabledSelection())
        assertEquals(explicit, ModManager.listEnabledOptionalModFiles(host).map { it.absolutePath }.toSet())
        assertEquals(emptySet<String>(), ModLaunchProfileStore().readOnly(host).activeProfile?.enabledModKeys)
        assertTrue(controller.snapshot().modLaunchProfileDirty)
    }

    @Test
    fun missingPrerequisitesRemainReportedWithoutBeingOfferedForUndo() = withFixture { host, controller ->
        seedMods(host, 2, dependencies = mapOf(0 to listOf("diagnosis_1", "missing_library")))
        controller.refresh(host, storageAccessible = true)
        val root = controller.snapshot().optionalMods.single { it.storagePath == jarPath(host, 0) }
        controller.onToggleMod(host, root, true)

        val dialog = host.effects.filterIsInstance<MainScreenViewModel.Effect.ShowAutoEnabledDependenciesDialog>().single()
        assertEquals(listOf("Diagnosis 1"), dialog.dependencyNames)
        assertEquals(UiText.StringResource(R.string.main_missing_dependencies_title), dialog.missingDependenciesDialog?.title)
        assertTrue((dialog.missingDependenciesDialog?.message as UiText.StringResource).args.contains("- missing_library"))
        assertTrue(host.effects.none { it is MainScreenViewModel.Effect.ShowDialog })

        host.effects.clear()
        controller.onToggleMod(host, root, true)
        assertTrue(host.effects.none { it is MainScreenViewModel.Effect.ShowAutoEnabledDependenciesDialog })
        assertEquals(dialog.missingDependenciesDialog, host.effects.filterIsInstance<MainScreenViewModel.Effect.ShowDialog>().single())
    }

    @Test
    fun failedUndoKeepsWorkingAndSavedSelectionsAndFailedEnableOffersNoUndo() = withFixture { host, controller ->
        seedMods(host, 2, dependencies = mapOf(0 to listOf("diagnosis_1")))
        controller.refresh(host, storageAccessible = true)
        val root = controller.snapshot().optionalMods.single { it.storagePath == jarPath(host, 0) }
        val config = RuntimePaths.enabledModsConfig(host)
        assertTrue(!config.exists() || config.delete())
        assertTrue(config.mkdir())

        controller.onToggleMod(host, root, true)
        assertEquals(emptySet<String>(), controller.enabledSelection())
        assertTrue(host.effects.none { it is MainScreenViewModel.Effect.ShowAutoEnabledDependenciesDialog })

        assertTrue(config.delete())
        controller.onToggleMod(host, root, true)
        val dialog = host.effects.filterIsInstance<MainScreenViewModel.Effect.ShowAutoEnabledDependenciesDialog>().single()
        val before = controller.enabledSelection()
        assertEquals(2, before.size)
        assertTrue(config.delete())
        assertTrue(config.mkdir())
        host.effects.clear()

        dialog.onUndo()
        assertEquals(before, controller.enabledSelection())
        assertEquals(before, ModLaunchProfileStore().readOnly(host).activeProfile?.enabledModKeys)
        val message = host.effects.filterIsInstance<MainScreenViewModel.Effect.ShowSnackbar>().single().message
        assertEquals(R.string.main_mod_toggle_failed, (message as UiText.StringResource).resId)
    }

    @Test
    fun legacySelectionSeedsDefaultAndTogglesStillAutosave() = withFixture { host, controller ->
        seedMods(host, 2)
        val first = jarPath(host, 0)
        host.getSharedPreferences("ModLaunchProfiles", Context.MODE_PRIVATE).edit().clear().apply()
        ModManager.replaceEnabledOptionalModIds(host, setOf(first))

        controller.refresh(host, storageAccessible = true)
        assertTrue(controller.snapshot().modLaunchProfileAutoSave)
        assertEquals(setOf(first), controller.savedSelection("default"))

        controller.onToggleMod(host, controller.snapshot().optionalMods.single { it.storagePath == first }, false)
        assertFalse(controller.snapshot().modLaunchProfileDirty)
        assertEquals(emptySet<String>(), ModLaunchProfileStore().readOnly(host).activeProfile?.enabledModKeys)
        assertEquals(emptySet<String>(), controller.enabledSelection())
    }

    @Test
    fun manualSelectionSurvivesRefreshRecreationAndLaunchUntilSavedOrRestored() = withFixture { host, controller ->
        seedMods(host, 2, dependencies = mapOf(1 to listOf("diagnosis_0")))
        controller.refresh(host, storageAccessible = true)
        assertTrue(controller.snapshot().modLaunchProfileAutoSave) // Existing preferences have no autosave key.
        controller.setModLaunchProfileAutoSave(host, false)
        val working = setOf(jarPath(host, 0), jarPath(host, 1))
        val writesBeforeToggle = host.profileWrites.get()
        val dependent = controller.snapshot().optionalMods.single { it.storagePath == jarPath(host, 1) }
        controller.onToggleMod(host, dependent, true)
        assertEquals(working, controller.enabledSelection())
        assertEquals(writesBeforeToggle, host.profileWrites.get())
        controller.refresh(host, storageAccessible = true)
        assertTrue(controller.snapshot().modLaunchProfileDirty)

        val recreated = newController(host)
        try {
            recreated.refresh(host, storageAccessible = true)
            assertFalse(recreated.snapshot().modLaunchProfileAutoSave)
            assertTrue(recreated.snapshot().modLaunchProfileDirty)
            assertEquals(working, recreated.enabledSelection())
            recreated.applyPendingSelection(host) // Used by the ViewModel immediately before launch.
            assertEquals(working, ModManager.listEnabledOptionalModFiles(host).map { it.absolutePath }.toSet())
            assertEquals(emptySet<String>(), ModLaunchProfileStore().readOnly(host).activeProfile?.enabledModKeys)

            recreated.setModLaunchProfileAutoSave(host, true)
            assertFalse(recreated.snapshot().modLaunchProfileAutoSave)
            assertEquals(working, recreated.enabledSelection())
            assertEquals(emptySet<String>(), recreated.savedSelection("saved"))

            recreated.restoreModLaunchProfileSelection(host)
            assertEquals(emptySet<String>(), recreated.enabledSelection())
            assertTrue(ModManager.listEnabledOptionalModFiles(host).isEmpty())
            assertFalse(recreated.snapshot().modLaunchProfileDirty)
            recreated.onToggleMod(host, dependent, true)
            recreated.saveModLaunchProfileSelection(host)
            assertEquals(working, ModLaunchProfileStore().readOnly(host).activeProfile?.enabledModKeys)
            assertFalse(recreated.snapshot().modLaunchProfileDirty)
            recreated.setModLaunchProfileAutoSave(host, true)
            assertTrue(ModLaunchProfileStore().readOnly(host).autoSave)
        } finally {
            recreated.shutdown()
        }
    }

    @Test
    fun manualRenameCreateDeleteAndSwitchDoNotOverwriteOtherProfiles() = withFixture { host, controller ->
        seedMods(host, 2)
        controller.refresh(host, storageAccessible = true)
        val working = setOf(jarPath(host, 0))
        controller.setModLaunchProfileAutoSave(host, false)
        controller.onToggleMod(host, controller.snapshot().optionalMods.first(), true)

        controller.renameModLaunchProfile(host, "saved", "Renamed")
        assertEquals("Renamed", ModLaunchProfileStore().readOnly(host).activeProfile?.name)
        assertEquals(emptySet<String>(), controller.savedSelection("saved"))
        controller.selectModLaunchProfile(host, "default")
        controller.deleteModLaunchProfile(host, "saved")
        assertEquals("saved", controller.snapshot().activeModLaunchProfileId)
        assertEquals(working, controller.enabledSelection())

        controller.addModLaunchProfile(host, "New")
        val newProfileId = controller.snapshot().activeModLaunchProfileId
        assertEquals(emptySet<String>(), controller.savedSelection("saved"))
        assertEquals(working, controller.savedSelection(newProfileId))
        assertFalse(controller.snapshot().modLaunchProfileAutoSave)
        assertFalse(controller.snapshot().modLaunchProfileDirty)

        controller.selectModLaunchProfile(host, "saved") // Clean; confirmation not required.
        assertEquals("saved", controller.snapshot().activeModLaunchProfileId)
        controller.onToggleMod(host, controller.snapshot().optionalMods.first(), true)
        controller.deleteModLaunchProfile(host, newProfileId) // Inactive; keep the draft.
        assertTrue(controller.snapshot().modLaunchProfileDirty)
        assertEquals(emptySet<String>(), controller.savedSelection("saved"))
        controller.selectModLaunchProfile(host, "default", discardUnsaved = true)
        assertEquals(emptySet<String>(), controller.enabledSelection())
        assertFalse(controller.snapshot().modLaunchProfileDirty)
        assertEquals(emptySet<String>(), controller.savedSelection("saved"))
    }

    @Test
    fun delayedDependencyDisableRespectsManualModeAndDoesNotEditAnotherProfile() = withFixture { host, controller ->
        seedMods(host, 2, dependencies = mapOf(1 to listOf("diagnosis_0")))
        controller.refresh(host, storageAccessible = true)
        val dependency = controller.snapshot().optionalMods.single { it.storagePath == jarPath(host, 0) }
        val dependent = controller.snapshot().optionalMods.single { it.storagePath == jarPath(host, 1) }
        controller.onToggleMod(host, dependent, true)
        val saved = setOf(dependency.storagePath, dependent.storagePath)
        controller.onToggleMod(host, dependency, false)
        val earlierDialog = host.effects.filterIsInstance<MainScreenViewModel.Effect.ShowBlockedModDisableDialog>().last()

        controller.setModLaunchProfileAutoSave(host, false)
        val writes = host.profileWrites.get()
        earlierDialog.onDisableDependents()
        assertEquals(emptySet<String>(), controller.enabledSelection())
        assertEquals(saved, controller.savedSelection("saved"))
        assertEquals(writes, host.profileWrites.get())

        controller.restoreModLaunchProfileSelection(host)
        controller.onToggleMod(host, dependency, false)
        val staleDialog = host.effects.filterIsInstance<MainScreenViewModel.Effect.ShowBlockedModDisableDialog>().last()
        controller.addModLaunchProfile(host, "Another")
        controller.setModLaunchProfileAutoSave(host, true)
        staleDialog.onForceDisable()
        assertEquals(saved, controller.enabledSelection())
        assertEquals(saved, ModLaunchProfileStore().readOnly(host).activeProfile?.enabledModKeys)
    }

    private fun MainModManagementController.enabledSelection() =
        snapshot().optionalMods.filter { it.enabled }.map { it.storagePath }.toSet()

    private fun MainModManagementController.savedSelection(profileId: String) =
        snapshot().modLaunchProfiles.single { it.id == profileId }.enabledModKeys

    private fun jarPath(host: TestActivity, index: Int) =
        File(RuntimePaths.optionalModsLibraryDir(host), "Diagnosis%03d.jar".format(index)).absolutePath

    @Test
    fun catalogueAvailabilityUpdateDoesNotScanModsOrRewriteProfiles() = withFixture { host, controller ->
        seedMods(host, 2)
        controller.refresh(host, storageAccessible = true)
        val before = controller.snapshot()
        val writes = host.profileWrites.get()
        // A catalogue refresh must not notice local filesystem changes or rebuild the cards.
        val first = before.optionalMods.first()
        assertTrue(File(first.storagePath).delete())

        controller.refreshAgentPatchCatalogueAvailability(setOf(first.manifestModId.lowercase()))

        val after = controller.snapshot()
        assertEquals(before.copy(optionalMods = before.optionalMods.map {
            it.copy(hasAgentPatchCatalogueEntries = it.storagePath == first.storagePath)
        }), after)
        assertEquals(writes, host.profileWrites.get())
    }

    @Test
    fun updateRetainsEnabledStateInRunningControllerAndSavedProfiles() = withFixture { host, controller ->
        seedMods(host, 2)
        val library = RuntimePaths.optionalModsLibraryDir(host)
        val oldJar = File(library, "Diagnosis000.jar")
        val disabledJar = File(library, "Diagnosis001.jar")
        ModManager.replaceEnabledOptionalModIds(host, listOf(oldJar.absolutePath))
        host.getSharedPreferences("ModLaunchProfiles", Context.MODE_PRIVATE).edit()
            .putString("profiles", """[{"id":"default","name":"Default","enabledModKeys":["${oldJar.absolutePath}"]},{"id":"saved","name":"Saved","enabledModKeys":["${oldJar.absolutePath}"]}]""")
            .apply()
        controller.refresh(host, storageAccessible = true)
        assertTrue(controller.snapshot().optionalMods.single { it.storagePath == oldJar.absolutePath }.enabled)
        val updatedJar = File(library, "Diagnosis000_1.jar")
        oldJar.copyTo(updatedJar)
        ModManager.removeExistingOptionalModsForImport(host, "diagnosis_0", "diagnosis_0", updatedJar.absolutePath)

        controller.refresh(host, storageAccessible = true)

        val snapshot = controller.snapshot()
        assertTrue(snapshot.optionalMods.single { it.storagePath == updatedJar.absolutePath }.enabled)
        assertFalse(snapshot.optionalMods.single { it.storagePath == disabledJar.absolutePath }.enabled)
        assertTrue(snapshot.modLaunchProfiles.all { it.enabledModKeys == setOf(updatedJar.absolutePath) })
        controller.applyPendingSelection(host)
        assertEquals(setOf(updatedJar.absolutePath), RuntimePaths.enabledModsConfig(host).readLines().toSet())
    }

    @Test
    fun warmScan_skipsImportCleanupLockAndUnchangedProfileWrites() = withFixture { host, controller ->
        seedMods(host, 3)
        controller.refresh(host, storageAccessible = true)
        val writes = host.profileWrites.get()
        val pool = Executors.newSingleThreadExecutor()
        try {
            OptionalModStorageCoordinator.withImportArtifactLock {
                pool.submit { controller.refresh(host, storageAccessible = true) }.get(2, TimeUnit.SECONDS)
            }
            assertEquals("Unchanged profiles must not be persisted again", writes, host.profileWrites.get())
            assertEquals(3, controller.snapshot().optionalMods.size)
        } finally {
            pool.shutdownNow()
            pool.awaitTermination(5, TimeUnit.SECONDS)
        }
    }

    @Test
    fun index_reusesPersistedEntriesAndRebuildsOnlyChangedJar() = withFixture { host, _ ->
        seedMods(host, 3)
        val coldStart = System.nanoTime()
        assertEquals(3, OptionalModMetadataIndex.listOptionalMods(host).size)
        val coldMs = (System.nanoTime() - coldStart) / 1_000_000.0
        val index = RuntimePaths.optionalModIndexFile(host)
        val json = JSONObject(index.readText())
        val entries = json.getJSONArray("entries")
        // Tag cached names. Reopening unchanged manifests would erase these tags.
        repeat(entries.length()) { entries.getJSONObject(it).put("name", "persisted-$it") }
        index.writeText(json.toString())
        clearRuntimeIndexCache()
        val diskStart = System.nanoTime()
        val fromDisk = OptionalModMetadataIndex.listOptionalMods(host)
        val diskMs = (System.nanoTime() - diskStart) / 1_000_000.0
        assertEquals(listOf("persisted-0", "persisted-1", "persisted-2"), fromDisk.map { it.name })
        val changed = fromDisk[1].jarFile
        assertTrue(changed.setLastModified(changed.lastModified() + 10_000))
        val refreshed = OptionalModMetadataIndex.listOptionalMods(host)
        assertEquals(listOf("persisted-0", "Diagnosis 1", "persisted-2"), refreshed.map { it.name })
        OptionalModMetadataIndex.invalidate(host, refreshed[0].jarFile)
        assertEquals(listOf("Diagnosis 0", "Diagnosis 1", "persisted-2"),
            OptionalModMetadataIndex.listOptionalMods(host).map { it.name })
        println("INDEX_DIAG 3 small JARs: cold=${coldMs}ms disk-index=${diskMs}ms; unchanged entries reused")
    }

    @Test
    fun index_explicitInvalidationHandlesSameSizeAndTimestampReplacement() = withFixture { host, _ ->
        seedMods(host, 1)
        val original = OptionalModMetadataIndex.listOptionalMods(host).single()
        val jar = original.jarFile
        val originalSize = jar.length()
        val originalTime = jar.lastModified()
        // A different same-size ZIP with exactly the cached timestamp.
        val bytes = jar.readBytes()
        bytes.fill(0)
        jar.writeBytes(bytes)
        assertEquals(originalSize, jar.length())
        assertTrue(jar.setLastModified(originalTime))
        clearRuntimeIndexCache()
        assertEquals("Fingerprint cannot detect same-size/time replacements", original.name,
            OptionalModMetadataIndex.listOptionalMods(host).single().name)
        OptionalModMetadataIndex.invalidate(host)
        // CRC mismatch or malformed header: rebuilding must not return the stale cached name.
        assertTrue(OptionalModMetadataIndex.listOptionalMods(host).none { it.name == original.name })
    }

    @Test
    fun index_malformedDiskIndexRecoversByRebuilding() = withFixture { host, _ ->
        seedMods(host, 3)
        OptionalModMetadataIndex.listOptionalMods(host)
        val index = RuntimePaths.optionalModIndexFile(host)
        index.writeText("{truncated")
        clearRuntimeIndexCache()
        assertEquals(3, OptionalModMetadataIndex.listOptionalMods(host).size)
        assertEquals(3, JSONObject(index.readText()).getJSONArray("entries").length())
    }

    private fun clearRuntimeIndexCache() {
        // Simulate a fresh process while leaving the on-disk index intact.
        OptionalModMetadataIndex::class.java.getDeclaredField("runtimeCache").apply {
            isAccessible = true
            set(null, null)
        }
    }

    @Test
    fun warmMetadataCache_storageRootLookupsDoNotScaleWithModCount() = withFixture { host, _ ->
        seedMods(host, 20)
        ModManager.listInstalledMods(host)
        host.storageCalls.set(0)
        val small = ModManager.listInstalledMods(host)
        val smallCalls = host.storageCalls.get()
        seedMods(host, 260)
        ModManager.listInstalledMods(host)
        val index = RuntimePaths.optionalModIndexFile(host)
        val indexBefore = index.readBytes()
        host.storageCalls.set(0)
        val start = System.nanoTime()
        val large = ModManager.listInstalledMods(host)
        val elapsedMs = (System.nanoTime() - start) / 1_000_000.0
        val largeCalls = host.storageCalls.get()

        assertEquals(20, small.count { !it.required })
        assertEquals(260, large.count { !it.required })
        assertTrue("Warm index should not be rewritten", indexBefore.contentEquals(index.readBytes()))
        assertEquals("Storage root lookups must be constant", smallCalls, largeCalls)
        println("PROFILE_DIAG warm listInstalledMods: 20mods=$smallCalls storage calls; " +
            "260mods=$largeCalls storage calls, ${elapsedMs}ms (host JVM, no injected delay)")
    }

    @Test
    fun warmScan_enabledAndPriorityPathsUseBatchNormalization() = withFixture { host, _ ->
        seedMods(host, 260)
        val mods = ModManager.listInstalledMods(host).filterNot { it.required }
        host.storageCalls.set(0)
        ModManager.listInstalledMods(host)
        val emptySelectionCalls = host.storageCalls.get()
        RuntimePaths.enabledModsConfig(host).writeText(mods.joinToString("\n") { it.jarFile.absolutePath })
        RuntimePaths.priorityModsConfig(host).writeText(mods.joinToString("\n") { "${it.jarFile.absolutePath}\t0" })
        host.storageCalls.set(0)
        val enabled = ModManager.listInstalledMods(host).filterNot { it.required }
        val selectedCalls = host.storageCalls.get()
        assertEquals(260, enabled.count { it.enabled })
        assertEquals(260, enabled.count { it.explicitPriority == 0 })
        assertTrue("Selection normalization must resolve roots once per batch", selectedCalls - emptySelectionCalls <= 4)
        println("INDEX_DIAG warm 260 mods: empty selections=$emptySelectionCalls storage calls; " +
            "all enabled + priority=$selectedCalls calls")
    }

    @Test
    fun workshopMissingFileChecks_skipStorageLookupsForMissingRecords() = withFixture { host, _ ->
        val store = WorkshopMetadataStore(host)
        fun seed(count: Int) {
            store.save((0 until count).map { i ->
                WorkshopInstalledModRecord(
                    appId = 646570u,
                    publishedFileId = (i + 1).toULong(),
                    title = "Diagnosis $i",
                    description = "",
                    previewUrl = "",
                    versionText = "1",
                    updatedAtMillis = 0,
                    installedAtMillis = 0,
                    localJarPath = "mods/Diagnosis$i.jar",
                )
            })
            // Missing records remain in the index on subsequent launcher starts.
            store.markMissingFiles()
        }
        seed(20)
        host.storageCalls.set(0)
        store.markMissingFiles()
        val smallCalls = host.storageCalls.get()
        seed(260)
        host.storageCalls.set(0)
        host.injectStorageDelay = true
        val start = System.nanoTime()
        try {
            store.markMissingFiles()
        } finally {
            host.injectStorageDelay = false
        }
        val elapsedMs = (System.nanoTime() - start) / 1_000_000.0
        val largeCalls = host.storageCalls.get()
        val records = store.list()
        assertEquals(260, records.size)
        assertTrue(records.all { it.cardState == WorkshopModCardState.FileMissing })
        assertEquals("Missing records must not resolve storage paths", 0, smallCalls)
        assertEquals("Storage lookups must not grow with missing record count", 0, largeCalls)
        println("WORKSHOP_DIAG warm markMissingFiles: 20 records=$smallCalls storage calls; " +
            "260 records=$largeCalls calls, ${elapsedMs}ms with injected 1ms/call; NOT device timing")
    }

    @Test
    fun workshopMissingFileChecks_preserveInactiveStatesWithoutStorageAccess() = withFixture { host, _ ->
        val states = listOf(
            WorkshopModCardState.Downloading,
            WorkshopModCardState.DownloadPaused,
            WorkshopModCardState.DownloadFailed,
            WorkshopModCardState.FileMissing,
        )
        val store = WorkshopMetadataStore(host)
        val records = states.mapIndexed { i, state ->
            WorkshopInstalledModRecord(
                appId = 646570u,
                publishedFileId = (i + 1).toULong(),
                title = "Inactive $i",
                description = "",
                previewUrl = "",
                versionText = "1",
                updatedAtMillis = 0,
                installedAtMillis = 0,
                localJarPath = "mods/missing-$i.jar",
                cardState = state,
            )
        }
        store.save(records)
        host.storageCalls.set(0)
        store.markMissingFiles()
        assertEquals(0, host.storageCalls.get())
        assertEquals(records.toSet(), store.list().toSet())
    }

    @Test
    fun workshopMissingFileChecks_stillDetectMissingInstalledContent() = withFixture { host, _ ->
        val states = listOf(
            WorkshopModCardState.ImportedPatched,
            WorkshopModCardState.ImportedUnpatched,
            WorkshopModCardState.ContentPackageInstalled,
            WorkshopModCardState.UpdateAvailable,
        )
        val store = WorkshopMetadataStore(host)
        val records = states.mapIndexed { i, state ->
            val path = "content"
            val file = File(RuntimePaths.workshopItemDir(host, 646570u, (i + 1).toULong()), path)
            file.parentFile!!.mkdirs()
            if (state == WorkshopModCardState.ContentPackageInstalled) file.mkdirs() else file.writeText("installed")
            WorkshopInstalledModRecord(
                appId = 646570u,
                publishedFileId = (i + 1).toULong(),
                title = "Installed $i",
                description = "",
                previewUrl = "",
                versionText = "1",
                updatedAtMillis = 0,
                installedAtMillis = 0,
                localJarPath = path,
                cardState = state,
            )
        }
        store.save(records)
        store.markMissingFiles()
        assertEquals("Existing content must retain its state", records.toSet(), store.list().toSet())
        records.forEach { record ->
            assertTrue(File(RuntimePaths.workshopItemDir(host, record.appId, record.publishedFileId), record.localJarPath).delete())
        }
        store.markMissingFiles()
        assertTrue(store.list().all { it.cardState == WorkshopModCardState.FileMissing })
    }

    @Test
    fun nonJarContentPackageSupportsToggleProfilesAndAssociations() = withFixture { host, controller ->
        seedMods(host, 1)
        val jarStoragePath = jarPath(host, 0)
        // Initialize the store empty so a newly downloaded content package starts disabled by default.
        WorkshopContentPackageSelectionStore.initializeIfNeeded(host, emptyList())

        val contentDir = File(RuntimePaths.steamWorkshopContentDir(host), "646570/987654").apply {
            mkdirs()
            File(this, "images/skin.png").apply {
                parentFile!!.mkdirs()
                writeBytes(ByteArray(256) { 7 })
            }
        }
        val contentKey = WorkshopContentPackageSelectionStore.keyOf(646570u, 987654uL)
        WorkshopMetadataStore(host).upsert(
            WorkshopInstalledModRecord(
                appId = 646570u,
                publishedFileId = 987654uL,
                title = "Skin Pack",
                description = "Pure texture pack",
                previewUrl = "",
                versionText = "1",
                updatedAtMillis = 1_700_000_000_000L,
                installedAtMillis = 1_700_000_000_000L,
                localJarPath = contentDir.absolutePath,
                contentKind = WorkshopInstalledContentKind.ContentPackage,
                contentPath = contentDir.absolutePath,
                cardState = WorkshopModCardState.ContentPackageInstalled,
            )
        )

        controller.refresh(host, storageAccessible = true)
        val initialPack = controller.snapshot().optionalMods.single { it.storagePath == contentKey }
        val jarMod = controller.snapshot().optionalMods.single { it.storagePath == jarStoragePath }
        assertFalse(initialPack.installed)
        assertTrue(initialPack.isToggleableContentPackage)
        assertFalse(initialPack.enabled)
        assertEquals(256L, initialPack.fileSizeBytes)

        // Toggle content package on: persists to its own config file without polluting enabled_mods.txt.
        controller.onToggleMod(host, initialPack, true)
        assertTrue(controller.snapshot().optionalMods.single { it.storagePath == contentKey }.enabled)
        assertEquals(setOf(contentKey), WorkshopContentPackageSelectionStore.readEnabledKeys(host))
        assertEquals(emptyList<File>(), ModManager.listEnabledOptionalModFiles(host))
        assertTrue(contentKey in ModLaunchProfileStore().readOnly(host).activeProfile!!.enabledModKeys)

        // Switching to default profile disables it; switching back re-enables it.
        controller.selectModLaunchProfile(host, DEFAULT_MOD_LAUNCH_PROFILE_ID)
        assertFalse(controller.snapshot().optionalMods.single { it.storagePath == contentKey }.enabled)
        assertEquals(emptySet<String>(), WorkshopContentPackageSelectionStore.readEnabledKeys(host))
        controller.selectModLaunchProfile(host, "saved")
        assertTrue(controller.snapshot().optionalMods.single { it.storagePath == contentKey }.enabled)
        assertEquals(setOf(contentKey), WorkshopContentPackageSelectionStore.readEnabledKeys(host))

        // Associating content package with a JAR mod enables/disables both together and survives refresh.
        ModAssociationStore().associate(host, jarMod, initialPack)
        controller.refresh(host, storageAccessible = true)
        val refreshedPack = controller.snapshot().optionalMods.single { it.storagePath == contentKey }
        val refreshedJar = controller.snapshot().optionalMods.single { it.storagePath == jarStoragePath }
        assertTrue(controller.snapshot().modAssociationState.associatedModKeysFor(refreshedJar).contains(contentKey))

        controller.onToggleMod(host, refreshedPack, false)
        assertFalse(controller.snapshot().optionalMods.single { it.storagePath == contentKey }.enabled)
        assertFalse(controller.snapshot().optionalMods.single { it.storagePath == jarStoragePath }.enabled)

        controller.onToggleMod(host, refreshedJar, true)
        assertTrue(controller.snapshot().optionalMods.single { it.storagePath == contentKey }.enabled)
        assertTrue(controller.snapshot().optionalMods.single { it.storagePath == jarStoragePath }.enabled)
        assertEquals(setOf(contentKey), WorkshopContentPackageSelectionStore.readEnabledKeys(host))
        assertEquals(setOf(jarStoragePath), ModManager.listEnabledOptionalModFiles(host).map { it.absolutePath }.toSet())
    }

    @Test
    fun fullRefresh_storageLatencyAccumulatesBeforeProfilesAreRead() = withFixture { host, controller ->
        seedMods(host, 260)
        controller.refresh(host, storageAccessible = true)
        val baselineStart = System.nanoTime()
        controller.refresh(host, storageAccessible = true)
        val baselineMs = (System.nanoTime() - baselineStart) / 1_000_000.0
        val profileStart = System.nanoTime()
        assertEquals("saved", ModLaunchProfileStore().load(host, emptySet()).activeProfileId)
        val profileOnlyMs = (System.nanoTime() - profileStart) / 1_000_000.0
        host.storageCalls.set(0)
        host.profileReads.set(0)
        host.storageCallsBeforeProfileRead = -1
        host.injectStorageDelay = true
        val start = System.nanoTime()
        controller.refresh(host, storageAccessible = true)
        val elapsedMs = (System.nanoTime() - start) / 1_000_000.0
        host.injectStorageDelay = false

        assertEquals("Saved profile must actually be loaded", "saved", controller.snapshot().activeModLaunchProfileId)
        assertTrue(host.profileReads.get() > 0)
        assertTrue("Warm refresh must use bounded root lookups", host.storageCalls.get() < 80)
        assertTrue("Each storage call injects >=1ms; refresh must pay that cost before returning",
            elapsedMs >= host.storageCalls.get().toDouble())
        println("PROFILE_DIAG full warm refresh: ${elapsedMs}ms; ${host.storageCalls.get()} storage calls; " +
            "${host.storageCallsBeforeProfileRead} calls BEFORE profile read; " +
            "injected 1ms/call (causal sensitivity test, NOT device timing); " +
            "baseline=${baselineMs}ms; profile only=${profileOnlyMs}ms (in-memory preferences)")
    }

    @Test
    fun importCommitLock_doesNotBlockSnapshotOrReadOnlyPreview() = withFixture { host, controller ->
        seedMods(host, 1)
        val pool = Executors.newFixedThreadPool(4)
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val enteredScan = CountDownLatch(1)
        host.onStorageCall = {
            if (Thread.currentThread().stackTrace.any { it.className.endsWith("OptionalModMetadataIndex") }) {
                enteredScan.countDown()
            }
        }
        try {
            val holder = pool.submit {
                OptionalModStorageCoordinator.withImportArtifactLock {
                    locked.countDown()
                    check(release.await(10, TimeUnit.SECONDS))
                }
            }
            assertTrue(locked.await(5, TimeUnit.SECONDS))
            val refresh = pool.submit { controller.refresh(host, storageAccessible = true) }
            assertTrue("Production refresh must reach metadata scan", enteredScan.await(5, TimeUnit.SECONDS))
            val snapshotStarted = CountDownLatch(1)
            val snapshot = pool.submit<MainModManagementController.Snapshot> {
                snapshotStarted.countDown()
                controller.snapshot()
            }
            assertTrue(snapshotStarted.await(5, TimeUnit.SECONDS))
            assertEquals("Profiles have not even been read while scan waits on import lock", 0, host.profileReads.get())
            assertFalse("Refresh waits for the import commit lock", refresh.isDone)
            assertTrue("Last snapshot remains available during a blocked scan",
                snapshot.get(2, TimeUnit.SECONDS).optionalMods.isEmpty())
            val writesBeforePreview = host.profileWrites.get()
            val preview = pool.submit<ModLaunchProfileStore.State> { ModLaunchProfileStore().readOnly(host) }
                .get(2, TimeUnit.SECONDS)
            assertEquals("saved", preview.activeProfileId)
            assertEquals(listOf("default", "saved"), preview.profiles.map { it.id })
            assertEquals("Read-only preview must not persist or sanitize", writesBeforePreview, host.profileWrites.get())
            assertEquals(setOf("not-scanned-yet.jar"), preview.profiles.last().enabledModKeys)
            assertFalse("Preview must finish while scan is still blocked", refresh.isDone)
            release.countDown()
            holder.get(5, TimeUnit.SECONDS)
            refresh.get(5, TimeUnit.SECONDS)
            assertEquals("saved", controller.snapshot().activeModLaunchProfileId)
            assertTrue(host.profileReads.get() > 0)
        } finally {
            release.countDown()
            pool.shutdownNow()
            pool.awaitTermination(5, TimeUnit.SECONDS)
        }
    }

    private fun withFixture(block: (TestActivity, MainModManagementController) -> Unit) {
        val base = File(System.getProperty("user.dir"), "../agent-tmp/profile-loading-tests").apply { mkdirs() }
        val root = Files.createTempDirectory(base.toPath(), "fixture-").toFile()
        val host = TestActivity(root)
        val controller = newController(host)
        try {
            block(host, controller)
        } finally {
            controller.shutdown()
            root.deleteRecursively()
        }
    }

    private fun newController(host: TestActivity): MainModManagementController {
        // android.jar's final Context.getString() is a null-returning JVM stub. Exclude
        // unrelated localized patch labels only; storage/index/refresh/profile code stays real.
        return MainModManagementController(object : MainModManagementController.Host {
            override fun canEditMainScreenState() = true
            override fun isBusy() = false
            override fun setBusy(busy: Boolean, message: UiText?, operation: UiBusyOperation, progressPercent: Int?) = Unit
            override fun republish(host: Activity) = Unit
            override fun emitEffect(effect: MainScreenViewModel.Effect) {
                host.effects.add(effect)
            }
        }, loadImportPatchStates = { emptyList() })
    }

    private fun seedMods(host: TestActivity, count: Int, dependencies: Map<Int, List<String>> = emptyMap()) {
        RuntimePaths.optionalModsLibraryDir(host).mkdirs()
        repeat(count) { i ->
            val jar = File(jarPath(host, i))
            if (!jar.exists()) ZipOutputStream(jar.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("ModTheSpire.json"))
                val manifest = JSONObject()
                    .put("modid", "diagnosis_$i")
                    .put("name", "Diagnosis $i")
                    .put("version", "1.0")
                dependencies[i]?.let { manifest.put("dependencies", JSONArray(it)) }
                zip.write(manifest.toString().toByteArray())
                zip.closeEntry()
            }
        }
    }

    private class TestActivity(root: File) : Activity() {
        private val internal = File(root, "internal").apply { mkdirs() }
        private val external = File(root, "external").apply { mkdirs() }
        private val preferences = HashMap<String, SharedPreferences>()
        val effects = ArrayList<MainScreenViewModel.Effect>()
        val storageCalls = AtomicInteger()
        val profileReads = AtomicInteger()
        val profileWrites = AtomicInteger()
        var storageCallsBeforeProfileRead = -1
        var injectStorageDelay = false
        var onStorageCall: (() -> Unit)? = null

        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = internal
        override fun getPackageName() = "io.stamethyst.test.profilediagnosis"
        override fun getExternalFilesDir(type: String?): File {
            storageCalls.incrementAndGet()
            onStorageCall?.invoke()
            if (injectStorageDelay) Thread.sleep(1)
            return external
        }
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            if (name == "ModLaunchProfiles") {
                profileReads.incrementAndGet()
                if (storageCallsBeforeProfileRead < 0) storageCallsBeforeProfileRead = storageCalls.get()
            }
            return preferences.getOrPut(name) {
                memoryPreferences(if (name == "ModLaunchProfiles") mutableMapOf(
                    "profiles" to """[{"id":"default","name":"Default","enabledModKeys":[]},{"id":"saved","name":"Saved","enabledModKeys":["not-scanned-yet.jar"]}]""",
                    "active_profile_id" to "saved",
                ) else mutableMapOf(), onEdit = { if (name == "ModLaunchProfiles") profileWrites.incrementAndGet() })
            }
        }
    }

    companion object {
        private fun memoryPreferences(values: MutableMap<String, Any?>, onEdit: () -> Unit): SharedPreferences {
            fun proxy(type: Class<*>, call: (String, Array<out Any?>) -> Any?): Any =
                Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
                    call(method.name, args ?: emptyArray())
                }
            lateinit var editor: SharedPreferences.Editor
            editor = proxy(SharedPreferences.Editor::class.java) { method, args ->
                when {
                    method.startsWith("put") -> { values[args[0] as String] = args[1]; editor }
                    method == "remove" -> { values.remove(args[0]); editor }
                    method == "clear" -> { values.clear(); editor }
                    method == "commit" -> true
                    else -> null
                }
            } as SharedPreferences.Editor
            return proxy(SharedPreferences::class.java) { method, args ->
                when {
                    method == "edit" -> { onEdit(); editor }
                    method == "getAll" -> values.toMap()
                    method == "contains" -> values.containsKey(args[0])
                    method.startsWith("get") -> values[args[0]] ?: args[1]
                    else -> null
                }
            } as SharedPreferences
        }
    }
}

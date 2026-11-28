package io.stamethyst.ui.main

import androidx.compose.ui.state.ToggleableState
import io.stamethyst.model.ModItemUi
import io.stamethyst.model.WorkshopModState
import io.stamethyst.model.WorkshopModUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModFolderUiHelpersTest {
    @Test
    fun resolveAssignmentKeyCandidates_includesLegacyExternalPathsForInternalStoragePath() {
        val mod = createMod(
            storagePath = "/data/user/0/io.stamethyst/files/sts/mods/TestMod.jar"
        )

        val candidates = resolveAssignmentKeyCandidates(mod)

        assertTrue(
            candidates.contains(
                "/storage/emulated/0/Android/data/io.stamethyst/files/sts/mods/TestMod.jar"
            )
        )
        assertTrue(
            candidates.contains(
                "/sdcard/Android/data/io.stamethyst/files/sts/mods/TestMod.jar"
            )
        )
    }

    @Test
    fun resolveAssignmentKeyCandidates_includesLegacyInternalPathsForExternalStoragePath() {
        val mod = createMod(
            storagePath = "/storage/emulated/0/Android/data/io.stamethyst/files/sts/mods/TestMod.jar"
        )

        val candidates = resolveAssignmentKeyCandidates(mod)

        assertTrue(
            candidates.contains(
                "/data/user/0/io.stamethyst/files/sts/mods/TestMod.jar"
            )
        )
        assertTrue(
            candidates.contains(
                "/data/data/io.stamethyst/files/sts/mods/TestMod.jar"
            )
        )
    }

    @Test
    fun resolveAssignmentKeyCandidates_includesLegacyModsPathForLibraryStoragePath() {
        val mod = createMod(
            storagePath = "/storage/emulated/0/Android/data/io.stamethyst/files/sts/mods_library/TestMod.jar"
        )

        val candidates = resolveAssignmentKeyCandidates(mod)

        assertTrue(
            candidates.contains(
                "/storage/emulated/0/Android/data/io.stamethyst/files/sts/mods/TestMod.jar"
            )
        )
        assertTrue(
            candidates.contains(
                "/data/user/0/io.stamethyst/files/sts/mods/TestMod.jar"
            )
        )
    }

    @Test
    fun resolveExistingModStoragePath_prefersDirectStoragePathWhenPresent() {
        val storagePath = "/storage/emulated/0/Android/data/io.stamethyst/files/sts/mods_library/TestMod.jar"

        val resolved = resolveExistingModStoragePath(storagePath) { candidate ->
            candidate == storagePath
        }

        assertEquals(storagePath, resolved)
    }

    @Test
    fun resolveExistingModStoragePath_fallsBackToSiblingRuntimePath() {
        val storagePath = "/storage/emulated/0/Android/data/io.stamethyst/files/sts/mods_library/TestMod.jar"
        val runtimePath = "/storage/emulated/0/Android/data/io.stamethyst/files/sts/mods/TestMod.jar"

        val resolved = resolveExistingModStoragePath(storagePath) { candidate ->
            candidate == runtimePath
        }

        assertEquals(runtimePath, resolved)
    }

    @Test
    fun resolveExistingModStoragePath_fallsBackToLegacyInternalLibraryPath() {
        val storagePath = "/storage/emulated/0/Android/data/io.stamethyst/files/sts/mods_library/TestMod.jar"
        val legacyInternalPath = "/data/user/0/io.stamethyst/files/sts/mods_library/TestMod.jar"

        val resolved = resolveExistingModStoragePath(storagePath) { candidate ->
            candidate == legacyInternalPath
        }

        assertEquals(legacyInternalPath, resolved)
    }

    @Test
    fun resolveModSuggestionReadKey_prefersManifestModIdAndHashesSuggestionContent() {
        val mod = createMod(
            storagePath = "/storage/emulated/0/Android/data/io.stamethyst/files/sts/mods/TestMod.jar"
        )

        val readKey = resolveModSuggestionReadKey(mod, "This mod needs a compatibility patch.")
        val updatedReadKey = resolveModSuggestionReadKey(mod, "This mod needs a restart.")

        assertTrue(readKey?.startsWith("manifest:testmod|") == true)
        assertTrue(readKey != updatedReadKey)
    }

    @Test
    fun resolveModSuggestionReadKey_fallsBackToStoragePathWhenIdsMissing() {
        val mod = createMod(
            storagePath = "C:\\mods\\TestMod.jar",
            modId = "",
            manifestModId = ""
        )

        val readKey = resolveModSuggestionReadKey(mod, "Read me.")

        assertEquals(
            true,
            readKey?.startsWith("path:C:/mods/TestMod.jar|")
        )
    }

    @Test
    fun resolveModDisplayName_prefersAliasOverOriginalNameAndFileName() {
        val mod = createMod(
            storagePath = "C:\\mods\\FileName.jar"
        ).copy(alias = "Custom Alias")

        assertEquals("Custom Alias", resolveModDisplayName(mod))
        assertEquals("Custom Alias", resolveModDisplayName(mod, showModFileName = true))
    }

    @Test
    fun resolveModDisplayName_ignoresLegacyFileNameDisplayFlagWithoutAlias() {
        val mod = createMod(
            storagePath = "C:\\mods\\FileName.jar"
        )

        assertEquals("Test Mod", resolveModDisplayName(mod, showModFileName = true))
    }

    @Test
    fun resolveModExportFileName_usesAliasAsJarFileName() {
        val mod = createMod(
            storagePath = "C:\\mods\\Original.jar"
        ).copy(alias = "Custom Alias")

        assertEquals("Custom Alias.jar", resolveModExportFileName(mod, fallbackFileName = "Original.jar"))
    }

    @Test
    fun resolveModExportFileName_sanitizesAliasPathSeparators() {
        val mod = createMod(
            storagePath = "C:\\mods\\Original.jar"
        ).copy(alias = "Folder/Custom")

        assertEquals("Folder_Custom.jar", resolveModExportFileName(mod, fallbackFileName = "Original.jar"))
    }

    @Test
    fun collectEnabledUnreadSuggestionModDisplayNames_onlyReturnsEnabledUnreadMods() {
        val alpha = createMod(
            storagePath = "C:\\mods\\Alpha.jar",
            modId = "alpha",
            manifestModId = "alpha"
        )
        val beta = createMod(
            storagePath = "C:\\mods\\Beta.jar",
            modId = "beta",
            manifestModId = "beta"
        ).copy(enabled = false)
        val gamma = createMod(
            storagePath = "C:\\mods\\Gamma.jar",
            modId = "gamma",
            manifestModId = "gamma"
        )
        val suggestions = mapOf(
            "alpha" to "Alpha notice",
            "beta" to "Beta notice",
            "gamma" to "Gamma notice"
        )
        val readKeys = setOfNotNull(resolveModSuggestionReadKey(gamma, "Gamma notice"))

        val unreadNames = collectEnabledUnreadSuggestionModDisplayNames(
            mods = listOf(alpha, beta, gamma),
            suggestions = suggestions,
            readSuggestionKeys = readKeys
        )

        assertEquals(listOf("Test Mod"), unreadNames)
    }

    @Test
    fun buildFolderUiModels_buildsEmptyFolderModel() {
        val models = buildFolderUiModels(
            displayFolderTargetIds = listOf("folder-a"),
            foldersById = mapOf("folder-a" to MainScreenViewModel.ModFolder("folder-a", "Alpha")),
            modsByFolderId = emptyMap(),
            folderCollapsed = emptyMap(),
            unassignedCollapsed = false,
            unassignedFolderName = "未分类"
        )

        assertEquals("Alpha", models.single().folderName)
        assertTrue(models.single().mods.isEmpty())
    }

    @Test
    fun buildFolderUiModels_buildsUnassignedEmptyFolderModel() {
        val models = buildFolderUiModels(
            displayFolderTargetIds = listOf(UNASSIGNED_FOLDER_ID),
            foldersById = emptyMap(),
            modsByFolderId = emptyMap(),
            folderCollapsed = emptyMap(),
            unassignedCollapsed = false,
            unassignedFolderName = "未分类"
        )

        assertEquals("未分类", models.single().folderName)
        assertTrue(models.single().isUnassigned)
    }

    @Test
    fun buildFolderUiModels_ignoresUnimportedWorkshopCardsForFolderSelectionState() {
        val installedMod = createMod(
            storagePath = "C:\\mods\\Installed.jar",
            enabled = true
        )
        val unimportedWorkshopMod = createMod(
            storagePath = "workshop:646570:1234",
            modId = "workshop:1234",
            manifestModId = "workshop:1234",
            installed = false,
            enabled = false,
            workshop = WorkshopModUi(
                appId = 646570U,
                publishedFileId = 1234UL,
                state = WorkshopModState.ImportedUnpatched
            )
        )

        val models = buildFolderUiModels(
            displayFolderTargetIds = listOf("folder-a"),
            foldersById = mapOf("folder-a" to MainScreenViewModel.ModFolder("folder-a", "Alpha")),
            modsByFolderId = mapOf("folder-a" to listOf(installedMod, unimportedWorkshopMod)),
            folderCollapsed = emptyMap(),
            unassignedCollapsed = false,
            unassignedFolderName = "未分类"
        )

        val model = models.single()
        assertEquals(2, model.mods.size)
        assertEquals(1, model.selectedCount)
        assertEquals(1, model.selectableCount)
        assertEquals(ToggleableState.On, model.toggleState)
    }

    @Test
    fun canUseFolderOrganization_returnsTrueForInstalledContentPackageWorkshopCard() {
        val contentPackage = createMod(
            storagePath = "workshop:646570:4321",
            modId = "workshop:4321",
            manifestModId = "workshop:4321",
            installed = false,
            enabled = false,
            workshop = WorkshopModUi(
                appId = 646570U,
                publishedFileId = 4321UL,
                state = WorkshopModState.ContentPackageInstalled
            )
        )

        assertTrue(contentPackage.canUseFolderOrganization())
        assertTrue(
            contentPackage.copy(
                workshop = contentPackage.workshop?.copy(state = WorkshopModState.UpdateAvailable)
            ).canUseFolderOrganization()
        )
    }

    @Test
    fun canUseFolderSelection_includesInstalledContentPackageAndExcludesUninstalledWorkshopStates() {
        val contentPackage = createMod(
            storagePath = "workshop:646570:4321",
            modId = "workshop:4321",
            manifestModId = "workshop:4321",
            installed = false,
            enabled = false,
            workshop = WorkshopModUi(
                appId = 646570U,
                publishedFileId = 4321UL,
                state = WorkshopModState.ContentPackageInstalled,
                isContentPackage = true,
            )
        )

        assertTrue(contentPackage.canUseFolderSelection())
        assertTrue(
            contentPackage.copy(
                workshop = contentPackage.workshop?.copy(state = WorkshopModState.UpdateAvailable)
            ).canUseFolderSelection()
        )
        assertFalse(
            contentPackage.copy(
                workshop = contentPackage.workshop?.copy(state = WorkshopModState.FileMissing)
            ).canUseFolderSelection()
        )
        assertFalse(
            contentPackage.copy(
                workshop = contentPackage.workshop?.copy(
                    state = WorkshopModState.UpdateAvailable,
                    isContentPackage = false,
                )
            ).canUseFolderSelection()
        )
    }

    private fun createMod(
        storagePath: String,
        modId: String = "testmod",
        manifestModId: String = "testmod",
        installed: Boolean = true,
        enabled: Boolean = true,
        workshop: WorkshopModUi? = null
    ): ModItemUi {
        return ModItemUi(
            modId = modId,
            manifestModId = manifestModId,
            storagePath = storagePath,
            name = "Test Mod",
            version = "1.0.0",
            description = "",
            dependencies = emptyList(),
            required = false,
            installed = installed,
            enabled = enabled,
            explicitPriority = null,
            effectivePriority = null,
            workshop = workshop
        )
    }
}

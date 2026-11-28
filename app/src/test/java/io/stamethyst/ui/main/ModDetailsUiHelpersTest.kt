package io.stamethyst.ui.main

import io.stamethyst.model.ModItemUi
import io.stamethyst.model.WorkshopModState
import io.stamethyst.model.WorkshopModUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModDetailsUiHelpersTest {
    private val mod = ModItemUi(
        modId = "test", manifestModId = "test", storagePath = "/test.jar", name = "Test",
        version = "1.0", description = "Description", dependencies = emptyList(), required = false,
        installed = true, enabled = true, explicitPriority = null, effectivePriority = null,
    )

    @Test fun localInstalledModsHaveEnableControl() {
        assertTrue(mod.showsEnableControl())
        assertFalse(mod.copy(installed = false).showsEnableControl())
    }

    @Test fun workshopEnableControlMatchesOnlyRunnableStates() {
        WorkshopModState.entries.forEach { state ->
            val item = mod.copy(workshop = WorkshopModUi(646570u, 1uL, state))
            assertEquals(state.name,
                state in setOf(WorkshopModState.ImportedPatched, WorkshopModState.UpdateAvailable),
                item.showsEnableControl())
        }
        assertTrue(mod.copy(installed = false,
            workshop = WorkshopModUi(646570u, 1uL, WorkshopModState.ContentPackageInstalled, isContentPackage = true)).showsEnableControl())
        assertTrue(mod.copy(installed = false,
            workshop = WorkshopModUi(646570u, 1uL, WorkshopModState.UpdateAvailable, isContentPackage = true)).showsEnableControl())
        assertFalse(mod.copy(installed = false,
            workshop = WorkshopModUi(646570u, 1uL, WorkshopModState.UpdateAvailable, isContentPackage = false)).showsEnableControl())
        assertFalse(mod.copy(installed = false,
            workshop = WorkshopModUi(646570u, 1uL, WorkshopModState.FileMissing, isContentPackage = true)).showsEnableControl())
    }

    @Test fun pendingInstallationReplacesRatherThanAccompaniesTheEnableControl() {
        assertFalse(mod.showsInstallControl())
        assertFalse(mod.copy(installed = false).showsInstallControl())
        for (installed in listOf(false, true)) {
            WorkshopModState.entries.forEach { state ->
                val item = mod.copy(installed = installed, workshop = WorkshopModUi(646570u, 1uL, state))
                assertEquals("$state installed=$installed", state in setOf(WorkshopModState.ImportedUnpatched, WorkshopModState.UpdatePendingInstall),
                    item.showsInstallControl())
                assertFalse("Header controls must be mutually exclusive for $state",
                    item.showsInstallControl() && item.showsEnableControl())
            }
        }
    }

    @Test fun unknownSizesStayUnknownAndSizesUseBinaryUnits() {
        assertNull(formatModFileSize(0))
        assertNull(formatModFileSize(-1))
        assertEquals("512 B", formatModFileSize(512))
        assertEquals("1.0 KB", formatModFileSize(1024))
        assertEquals("1.5 MB", formatModFileSize(1572864))
    }

    @Test fun successfulInstallSummariesAreHidden() {
        assertNull(mod.copy(workshop = WorkshopModUi(646570u, 1uL, WorkshopModState.ImportedPatched,
            statusText = "已安装 Test")).detailsStatusText())
        assertNull(mod.copy(installed = false, workshop = WorkshopModUi(646570u, 1uL, WorkshopModState.ContentPackageInstalled,
            statusText = "已安装到创意工坊目录", isContentPackage = true)).detailsStatusText())
        assertNull(mod.detailsStatusText())
    }

    @Test fun actionableWorkshopStatusIsPreserved() {
        listOf(WorkshopModState.DownloadFailed, WorkshopModState.FileMissing,
            WorkshopModState.ImportedUnpatched).forEach { state ->
            assertEquals("Action required", mod.copy(workshop = WorkshopModUi(646570u, 1uL, state,
                statusText = " Action required ")).detailsStatusText())
        }
        assertNull(mod.copy(workshop = WorkshopModUi(646570u, 1uL, WorkshopModState.Downloading,
            statusText = "  ")).detailsStatusText())
    }

    @Test fun visibleDependenciesAreTrimmedUniqueAndInManifestOrder() {
        assertEquals(listOf("SharedLibrary", "CardsPack"), mod.copy(
            dependencies = listOf(" SharedLibrary ", "", "CardsPack", "sharedlibrary", "  "),
        ).detailsDependencies())
        assertTrue(mod.copy(dependencies = listOf(" ", "")).detailsDependencies().isEmpty())
        assertTrue(mod.detailsDependencies().isEmpty())
    }

    @Test fun dependencyDetailsHideOnlyTheThreeCorePrerequisites() {
        assertEquals(listOf("RamSaver", "amethyst-runtime-compat", "basemod-extra", "stslib-addon"), mod.copy(
            dependencies = listOf(" mts ", "ModTheSpire", " BaseMod ", "StSLib", "stsblib",
                "RamSaver", "amethyst-runtime-compat", "basemod-extra", "stslib-addon"),
        ).detailsDependencies())
        assertTrue(mod.copy(dependencies = listOf("MTS", "basemod", "stslib")).detailsDependencies().isEmpty())
    }

    @Test fun technicalPathUsesLocalStorageBeforeWorkshopFallback() {
        val workshop = WorkshopModUi(646570u, 1uL, WorkshopModState.ImportedPatched, localJarPath = "/workshop/mod.jar")
        assertEquals("/test.jar", mod.copy(workshop = workshop).detailsStoragePath())
        assertEquals("/workshop/mod.jar", mod.copy(storagePath = " ", workshop = workshop).detailsStoragePath())
        assertNull(mod.copy(storagePath = "").detailsStoragePath())
        assertNull(mod.copy(storagePath = "", workshop = workshop.copy(localJarPath = " ")).detailsStoragePath())
        val contentPkg = mod.copy(
            installed = false,
            storagePath = "workshop:646570:1",
            workshop = WorkshopModUi(646570u, 1uL, WorkshopModState.ContentPackageInstalled, localJarPath = "/sts/steamapps/workshop/content/646570/1", isContentPackage = true),
        )
        assertEquals("/sts/steamapps/workshop/content/646570/1", contentPkg.detailsStoragePath())
    }
}

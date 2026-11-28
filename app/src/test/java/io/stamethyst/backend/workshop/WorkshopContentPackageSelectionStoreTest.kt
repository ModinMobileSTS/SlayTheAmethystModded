package io.stamethyst.backend.workshop

import android.content.Context
import android.content.ContextWrapper
import io.stamethyst.config.RuntimePaths
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkshopContentPackageSelectionStoreTest {
    @Test
    fun parseKeyValidatesFormatAndIds() {
        assertEquals(646570u to 222222uL, WorkshopContentPackageSelectionStore.parseKey("workshop:646570:222222"))
        assertTrue(WorkshopContentPackageSelectionStore.isContentPackageKey(" workshop:646570:1 "))
        assertNull(WorkshopContentPackageSelectionStore.parseKey("/sts/mods_library/foo.jar"))
        assertNull(WorkshopContentPackageSelectionStore.parseKey("workshop:0:123"))
        assertNull(WorkshopContentPackageSelectionStore.parseKey("workshop:646570:0"))
        assertNull(WorkshopContentPackageSelectionStore.parseKey("workshop:646570:abc"))
    }

    @Test
    fun initializeIfNeededRunsOnceAndLeavesFuturePackagesDisabledByDefault() {
        val context = createTestContext()
        assertFalse(WorkshopContentPackageSelectionStore.isInitialized(context))
        assertEquals(emptySet<String>(), WorkshopContentPackageSelectionStore.readEnabledKeys(context))

        val preExisting = WorkshopContentPackageSelectionStore.keyOf(646570u, 111uL)
        val newlyDownloaded = WorkshopContentPackageSelectionStore.keyOf(646570u, 222uL)

        val migrated = WorkshopContentPackageSelectionStore.initializeIfNeeded(context, listOf(preExisting))
        assertTrue(WorkshopContentPackageSelectionStore.isInitialized(context))
        assertEquals(setOf(preExisting), migrated)
        assertTrue(WorkshopContentPackageSelectionStore.isEnabled(context, 646570u, 111uL))
        assertFalse(WorkshopContentPackageSelectionStore.isEnabled(context, 646570u, 222uL))

        // Subsequent initialization calls must not auto-enable newly downloaded packages.
        val second = WorkshopContentPackageSelectionStore.initializeIfNeeded(context, listOf(preExisting, newlyDownloaded))
        assertEquals(setOf(preExisting), second)
        assertFalse(WorkshopContentPackageSelectionStore.isEnabled(context, 646570u, 222uL))
    }

    @Test
    fun setReplaceAndRemovePersistOnlyValidKeys() {
        val context = createTestContext()
        WorkshopContentPackageSelectionStore.setEnabled(context, 646570u, 100uL, true)
        WorkshopContentPackageSelectionStore.setEnabled(context, 646570u, 200uL, true)
        WorkshopContentPackageSelectionStore.setEnabled(context, 999u, 300uL, true)
        assertEquals(
            setOf(100uL, 200uL),
            WorkshopContentPackageSelectionStore.readEnabledPublishedFileIds(context, 646570u)
        )

        WorkshopContentPackageSelectionStore.setEnabled(context, 646570u, 100uL, false)
        assertEquals(
            setOf(200uL),
            WorkshopContentPackageSelectionStore.readEnabledPublishedFileIds(context, 646570u)
        )

        WorkshopContentPackageSelectionStore.replaceEnabledKeys(
            context,
            listOf(
                "/sts/mods_library/ignored.jar",
                WorkshopContentPackageSelectionStore.keyOf(646570u, 400uL),
                "invalid",
            )
        )
        assertEquals(
            setOf(WorkshopContentPackageSelectionStore.keyOf(646570u, 400uL)),
            WorkshopContentPackageSelectionStore.readEnabledKeys(context)
        )

        WorkshopContentPackageSelectionStore.remove(context, 646570u, 400uL)
        assertEquals(emptySet<String>(), WorkshopContentPackageSelectionStore.readEnabledKeys(context))
        assertTrue(RuntimePaths.enabledWorkshopContentPackagesConfig(context).isFile)
    }

    private fun createTestContext(): Context {
        val root = Files.createTempDirectory("content-pkg-selection-test").toFile()
        val internal = File(root, "internal").apply { mkdirs() }
        val external = File(root, "external").apply { mkdirs() }
        return object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = internal
            override fun getExternalFilesDir(type: String?): File = external
            override fun getPackageName(): String = "io.stamethyst.test.contentpkg"
        }
    }
}

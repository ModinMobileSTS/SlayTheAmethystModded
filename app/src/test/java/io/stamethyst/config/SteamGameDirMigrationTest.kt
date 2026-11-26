package io.stamethyst.config

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import io.stamethyst.backend.workshop.WorkshopInstalledContentKind
import io.stamethyst.backend.workshop.WorkshopInstalledModRecord
import io.stamethyst.backend.workshop.WorkshopMetadataStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.LinkedHashMap
import java.util.LinkedHashSet

class SteamGameDirMigrationTest {
    @Test
    fun migratesLegacyGameFilesPreservesLauncherFilesAndAlignsRelativeWorkshopPath() {
        val roots = TestRoots.create("steam-game-dir-migration")
        val context = roots.context
        val stsRoot = RuntimePaths.stsRoot(context).apply { mkdirs() }

        // Legacy game files previously stored directly under sts/
        File(stsRoot, "desktop-1.0.jar").writeText("desktop-jar")
        File(stsRoot, "ModTheSpire.jar").writeText("mts-jar")
        File(stsRoot, "info.displayconfig").writeText("1920\n1080\n")
        File(stsRoot, "autoplay.properties").writeText("amethyst.autoplay.enabled=false\n")
        File(stsRoot, "preferences/STSPlayer").apply { parentFile!!.mkdirs(); writeText("{\"NAME\":\"Player\"}") }
        File(stsRoot, "saves/IRONCLAD.autosave").apply { parentFile!!.mkdirs(); writeText("save-data") }
        File(stsRoot, "runs/IRONCLAD/1.run").apply { parentFile!!.mkdirs(); writeText("run-data") }
        File(stsRoot, "sendToDevs/logs/SlayTheSpire.log").apply { parentFile!!.mkdirs(); writeText("log") }
        File(stsRoot, "mods/custom_data.txt").apply { parentFile!!.mkdirs(); writeText("mod-data") }
        File(stsRoot, "texPacks/999/images/card.png").apply { parentFile!!.mkdirs(); writeText("tex") }
        File(stsRoot, "jre/bin/java").apply { parentFile!!.mkdirs(); writeText("#!/bin/sh\n") }
        File(stsRoot, "custom_mod_data/state.json").apply { parentFile!!.mkdirs(); writeText("{}") }

        // Launcher-owned files and directories that MUST stay in sts/
        val workshopItemDir = File(RuntimePaths.steamWorkshopContentDir(context), "646570/123456").apply {
            mkdirs()
            File(this, "WorkshopMod.jar").writeText("workshop-jar")
        }
        val homeConfig = File(stsRoot, "home/.config/ModTheSpire/texturereplacer/pack_order.json").apply {
            parentFile!!.mkdirs()
            writeText("[]")
        }
        val legacyMod = File(stsRoot, "mods_library/Legacy.jar").apply {
            parentFile!!.mkdirs()
            writeText("legacy-jar")
        }
        val localPkg = File(stsRoot, "mod_packages/local/abc/package.json").apply {
            parentFile!!.mkdirs()
            writeText("{}")
        }
        val requiredMod = File(stsRoot, "required_mods/BaseMod.jar").apply {
            parentFile!!.mkdirs()
            writeText("basemod")
        }
        val enabledMods = File(stsRoot, "enabled_mods.txt").apply { writeText(legacyMod.absolutePath) }
        val latestLog = File(stsRoot, "latest.log").apply { writeText("latest") }
        val ipcMarker = File(stsRoot, ".mts_mod_file_list").apply { writeText(legacyMod.absolutePath) }
        val debugFlag = File(stsRoot, "compat_xint.flag").apply { writeText("1") }
        val crashReport = File(stsRoot, "sts-launcher-crash-20260101.txt").apply { writeText("crash") }

        val oldTexPackPath = File(stsRoot, "texPacks/999").absolutePath
        val metadataStore = WorkshopMetadataStore(context)
        metadataStore.save(
            listOf(
                WorkshopInstalledModRecord(
                    appId = 646570u,
                    publishedFileId = 999uL,
                    title = "Legacy Texture Pack",
                    previewUrl = "",
                    description = "",
                    versionText = "1",
                    updatedAtMillis = 1000L,
                    installedAtMillis = 1000L,
                    localJarPath = oldTexPackPath,
                    contentKind = WorkshopInstalledContentKind.TexturePack,
                    texturePackPath = oldTexPackPath,
                ),
                WorkshopInstalledModRecord(
                    appId = 646570u,
                    publishedFileId = 123456uL,
                    title = "Steam Layout Mod",
                    previewUrl = "",
                    description = "",
                    versionText = "1",
                    updatedAtMillis = 2000L,
                    installedAtMillis = 2000L,
                    localJarPath = File(workshopItemDir, "WorkshopMod.jar").absolutePath,
                    localJarPaths = listOf(File(workshopItemDir, "WorkshopMod.jar").absolutePath),
                ),
            )
        )

        val result = SteamGameDirMigration.migrateIfNeeded(context)
        assertNotNull(result)
        assertEquals(1, result?.rewrittenTexturePackRecords)

        val gameDir = RuntimePaths.gameDir(context)
        assertEquals(File(stsRoot, "steamapps/common/SlayTheSpire"), gameDir)
        assertEquals(
            workshopItemDir.canonicalFile,
            File(gameDir, "../../workshop/content/646570/123456").canonicalFile
        )

        // All game & custom mod files moved cleanly into gameDir
        assertEquals("desktop-jar", RuntimePaths.importedStsJar(context).readText())
        assertEquals("mts-jar", RuntimePaths.importedMtsJar(context).readText())
        assertEquals("1920\n1080\n", RuntimePaths.displayConfigFile(context).readText())
        assertEquals("{\"NAME\":\"Player\"}", File(RuntimePaths.preferencesDir(context), "STSPlayer").readText())
        assertEquals("save-data", File(gameDir, "saves/IRONCLAD.autosave").readText())
        assertEquals("run-data", File(gameDir, "runs/IRONCLAD/1.run").readText())
        assertEquals("log", File(gameDir, "sendToDevs/logs/SlayTheSpire.log").readText())
        assertEquals("mod-data", File(RuntimePaths.modsDir(context), "custom_data.txt").readText())
        assertEquals("tex", File(RuntimePaths.texturePackDir(context, 999uL), "images/card.png").readText())
        assertEquals("#!/bin/sh\n", RuntimePaths.mtsLocalJavaShim(context).readText())
        assertEquals("{}", File(gameDir, "custom_mod_data/state.json").readText())

        // Old top-level game locations under sts/ are gone
        assertFalse(File(stsRoot, "desktop-1.0.jar").exists())
        assertFalse(File(stsRoot, "preferences").exists())
        assertFalse(File(stsRoot, "saves").exists())
        assertFalse(File(stsRoot, "texPacks").exists())
        assertFalse(File(stsRoot, "custom_mod_data").exists())

        // All launcher-owned files & directories stayed untouched in sts/
        assertTrue(File(workshopItemDir, "WorkshopMod.jar").isFile)
        assertTrue(homeConfig.isFile)
        assertTrue(legacyMod.isFile)
        assertTrue(localPkg.isFile)
        assertTrue(requiredMod.isFile)
        assertTrue(enabledMods.isFile)
        assertTrue(latestLog.isFile)
        assertTrue(ipcMarker.isFile)
        assertTrue(debugFlag.isFile)
        assertTrue(crashReport.isFile)

        // Legacy texPack metadata rewritten; workshop content path untouched
        val migratedTexPack = metadataStore.findByPublishedFileId(646570u, 999uL)
        assertEquals(RuntimePaths.texturePackDir(context, 999uL).absolutePath, migratedTexPack?.texturePackPath)
        val steamMod = metadataStore.findByPublishedFileId(646570u, 123456uL)
        assertEquals(File(workshopItemDir, "WorkshopMod.jar").absolutePath, steamMod?.localJarPath)

        // Second invocation is an idempotent no-op
        assertNull(SteamGameDirMigration.migrateIfNeeded(context))
    }

    @Test
    fun mergesDirectoriesCleanlyWhenGameDirAlreadyHasPartialEntries() {
        val roots = TestRoots.create("steam-game-dir-merge")
        val context = roots.context
        val stsRoot = RuntimePaths.stsRoot(context).apply { mkdirs() }
        val gameDir = RuntimePaths.gameDir(context).apply { mkdirs() }

        // Pre-existing empty dir and one existing file in gameDir
        File(gameDir, "jre/bin").mkdirs()
        File(gameDir, "preferences/ExistingPref").apply { parentFile!!.mkdirs(); writeText("keep") }

        // Unmigrated files still under sts/
        File(stsRoot, "jre/bin/java").apply { parentFile!!.mkdirs(); writeText("shim") }
        File(stsRoot, "preferences/STSPlayer").apply { parentFile!!.mkdirs(); writeText("player") }

        val result = SteamGameDirMigration.migrateIfNeeded(context)
        assertNotNull(result)
        assertEquals("shim", RuntimePaths.mtsLocalJavaShim(context).readText())
        assertEquals("keep", File(RuntimePaths.preferencesDir(context), "ExistingPref").readText())
        assertEquals("player", File(RuntimePaths.preferencesDir(context), "STSPlayer").readText())
        assertFalse(File(stsRoot, "jre").exists())
        assertFalse(File(stsRoot, "preferences").exists())
    }

    @Test
    fun legacyInternalStorageMigrationChainsIntoSteamGameDirLayout() {
        val roots = TestRoots.create("steam-game-dir-chained-internal")
        val context = roots.context
        val internalSts = RuntimePaths.legacyInternalStsRoot(context)

        File(internalSts, "desktop-1.0.jar").apply { parentFile!!.mkdirs(); writeText("internal-desktop") }
        File(internalSts, "saves/SILENT.autosave").apply { parentFile!!.mkdirs(); writeText("silent-save") }
        File(internalSts, "mods_library/ModA.jar").apply { parentFile!!.mkdirs(); writeText("mod-a") }

        val internalResult = LegacyStsStorageMigration.migrateIfNeeded(context)
        assertNotNull(internalResult)

        assertEquals("internal-desktop", RuntimePaths.importedStsJar(context).readText())
        assertEquals("silent-save", File(RuntimePaths.gameDir(context), "saves/SILENT.autosave").readText())
        assertEquals("mod-a", File(RuntimePaths.optionalModsLibraryDir(context), "ModA.jar").readText())
        assertFalse(File(RuntimePaths.stsRoot(context), "desktop-1.0.jar").exists())
        assertFalse(File(RuntimePaths.stsRoot(context), "saves").exists())
    }

    private class TestRoots private constructor(
        val rootDir: File,
        val context: Context,
    ) {
        companion object {
            fun create(prefix: String): TestRoots {
                val rootDir = Files.createTempDirectory(prefix).toFile()
                val filesDir = File(rootDir, "internal-files").apply { mkdirs() }
                val externalFilesDir = File(rootDir, "external-files").apply { mkdirs() }
                val prefs = LinkedHashMap<String, InMemorySharedPreferences>()
                return TestRoots(
                    rootDir = rootDir,
                    context = object : ContextWrapper(Application()) {
                        override fun getFilesDir(): File = filesDir
                        override fun getExternalFilesDir(type: String?): File = externalFilesDir
                        override fun getApplicationContext(): Context = this
                        override fun getPackageName(): String = "io.stamethyst.test"
                        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                            prefs.getOrPut(name) { InMemorySharedPreferences() }
                    }
                )
            }
        }
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val values = LinkedHashMap<String, Any?>()
        override fun getAll(): MutableMap<String, *> = synchronized(values) { LinkedHashMap(values) }
        override fun getString(key: String, defValue: String?): String? = synchronized(values) { values[key] as? String ?: defValue }
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
            synchronized(values) { (values[key] as? Set<String>)?.toMutableSet() ?: defValues }
        override fun getInt(key: String, defValue: Int): Int = synchronized(values) { values[key] as? Int ?: defValue }
        override fun getLong(key: String, defValue: Long): Long = synchronized(values) { values[key] as? Long ?: defValue }
        override fun getFloat(key: String, defValue: Float): Float = synchronized(values) { values[key] as? Float ?: defValue }
        override fun getBoolean(key: String, defValue: Boolean): Boolean = synchronized(values) { values[key] as? Boolean ?: defValue }
        override fun contains(key: String): Boolean = synchronized(values) { values.containsKey(key) }
        override fun edit(): SharedPreferences.Editor = Editor()
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        private inner class Editor : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private val removals = LinkedHashSet<String>()
            private var clear = false
            override fun putString(key: String, value: String?): SharedPreferences.Editor = apply { pending[key] = value }
            override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor =
                apply { pending[key] = values?.toMutableSet() }
            override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply { pending[key] = value }
            override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply { pending[key] = value }
            override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply { pending[key] = value }
            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply { pending[key] = value }
            override fun remove(key: String): SharedPreferences.Editor = apply { removals += key }
            override fun clear(): SharedPreferences.Editor = apply { clear = true }
            override fun commit(): Boolean {
                synchronized(values) {
                    if (clear) values.clear()
                    removals.forEach(values::remove)
                    pending.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
                }
                return true
            }
            override fun apply() { commit() }
        }
    }
}

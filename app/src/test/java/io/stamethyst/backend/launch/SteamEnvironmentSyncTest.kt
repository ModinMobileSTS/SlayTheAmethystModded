package io.stamethyst.backend.launch

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import io.stamethyst.backend.mods.InstalledModPackages
import io.stamethyst.backend.mods.OptionalModStorageCoordinator
import io.stamethyst.backend.workshop.WorkshopContentPackageSelectionStore
import io.stamethyst.backend.workshop.WorkshopInstalledContentKind
import io.stamethyst.backend.workshop.WorkshopInstalledModRecord
import io.stamethyst.backend.workshop.WorkshopMetadataStore
import io.stamethyst.config.RuntimePaths
import io.stamethyst.ui.settings.files.SettingsFileService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Base64
import java.util.LinkedHashMap
import java.util.LinkedHashSet

class SteamEnvironmentSyncTest {
    @Test
    fun syncForLaunchCreatesStandardSteamMetadataAndLibraryDiscoveryFiles() {
        val roots = TestRoots.create("steam-env-sync")
        val context = roots.context
        val stsRoot = RuntimePaths.stsRoot(context).apply { mkdirs() }
        val desktopJar = RuntimePaths.importedStsJar(context).apply {
            parentFile!!.mkdirs()
            writeBytes(ByteArray(4096) { 0x5A })
            setLastModified(1_700_000_000_000L)
        }

        // Steam-layout JAR + sidecar workshop package
        val jarStageSource = File(roots.rootDir, "stage-jar").apply { mkdirs() }
        val modJarSrc = File(jarStageSource, "SteamMod.jar").apply { writeBytes(ByteArray(512) { 1 }) }
        val sidecarSrcDir = File(jarStageSource, "assets").apply {
            mkdirs()
            File(this, "config.json").writeText("{\"ok\":true}")
        }
        val steamJarPkg = InstalledModPackages.begin(
            context,
            InstalledModPackages.WorkshopSource(
                appId = 646570u,
                id = 111111uL,
                title = "Steam Mod",
                tags = listOf("Character"),
                updatedAt = 1_710_000_000_000L,
            ),
        ).use { stage ->
            stage.copyTree(sidecarSrcDir)
            stage.putJar("SteamMod.jar", modJarSrc)
            stage.publish()
        }

        // Steam-layout pure texture pack
        val texSrcDir = File(roots.rootDir, "stage-tex").apply {
            mkdirs()
            File(this, "images/card.png").apply {
                parentFile!!.mkdirs()
                writeBytes(ByteArray(256) { 2 })
            }
        }
        val steamTexPkg = InstalledModPackages.begin(
            context,
            InstalledModPackages.WorkshopSource(
                appId = 646570u,
                id = 222222uL,
                title = "Steam Texture Pack",
                tags = listOf("texture pack"),
                updatedAt = 1_720_000_000_000L,
            ),
        ).use { stage ->
            stage.copyTree(texSrcDir)
            stage.publish()
        }
        WorkshopContentPackageSelectionStore.setEnabled(context, 646570u, 222222uL, true)

        // Unmigrated legacy entries that must remain untouched and must not be forged into appworkshop
        File(RuntimePaths.optionalModsLibraryDir(context), "LegacyFlat.jar").apply {
            parentFile!!.mkdirs()
            writeText("legacy-flat")
        }
        val legacyWorkshopContent = File(
            RuntimePaths.installedModPackagesDir(context),
            "workshop/646570/333333/legacy-uuid/content",
        ).apply {
            mkdirs()
            File(this, "LegacyPkg.jar").writeText("legacy-pkg")
        }
        InstalledModPackages.writeManifest(
            directory = legacyWorkshopContent.parentFile!!,
            jars = listOf("LegacyPkg.jar"),
            workshop = InstalledModPackages.WorkshopSource(
                appId = 646570u,
                id = 333333uL,
                title = "Legacy Workshop Package",
                tags = listOf("Utility"),
                updatedAt = 1_705_000_000_000L,
            ),
            sidecars = false,
        )
        File(RuntimePaths.texturePackDir(context, 444444uL), "images/legacy.png").apply {
            parentFile!!.mkdirs()
            writeText("legacy-tex")
        }

        val firstSync = SteamEnvironmentSync.syncForLaunch(context)
        assertEquals(desktopJar.length(), firstSync.appSizeOnDiskBytes)
        assertEquals(2, firstSync.workshopItemCount)
        assertTrue(firstSync.writtenFiles.isNotEmpty())

        // 1. steam_appid.txt
        assertEquals("646570\n", RuntimePaths.steamAppIdFile(context).readText())

        // 2. appmanifest_646570.acf
        val appManifestText = RuntimePaths.steamAppManifestFile(context).readText()
        assertTrue(appManifestText.contains("\"appid\"\t\t\"646570\""))
        assertTrue(appManifestText.contains("\"installdir\"\t\t\"SlayTheSpire\""))
        assertTrue(appManifestText.contains("\"StateFlags\"\t\t\"4\""))
        assertTrue(appManifestText.contains("\"SizeOnDisk\"\t\t\"4096\""))
        assertTrue(appManifestText.contains("\"LastUpdated\"\t\t\"1700000000\""))

        // 3. libraryfolders.vdf across all standard roots (regular files, never symlinks)
        val expectedPathLine = "\t\t\"path\"\t\t\"${stsRoot.absolutePath}\""
        val vdfTargets = listOf(
            RuntimePaths.steamLibraryFoldersFile(context),
            RuntimePaths.stsHomeSteamLibraryFoldersFile(context),
            RuntimePaths.stsHomeSteamConfigLibraryFoldersFile(context),
            RuntimePaths.stsHomeLocalShareSteamLibraryFoldersFile(context),
            File(RuntimePaths.stsHome(context), ".local/share/Steam/steamapps/libraryfolders.vdf"),
        )
        vdfTargets.forEach { file ->
            assertTrue("Missing ${file.absolutePath}", file.isFile)
            assertFalse("Must not use symlink: ${file.absolutePath}", Files.isSymbolicLink(file.toPath()))
            val text = file.readText()
            assertTrue("Expected tab-delimited path line in ${file.absolutePath}", text.contains(expectedPathLine))
            assertTrue(text.contains("\"646570\"\t\t\"4096\""))
        }

        // 4. appworkshop_646570.acf lists only physical Steam-layout workshop directories
        val workshopAcf = RuntimePaths.steamWorkshopManifestFile(context).readText()
        val expectedItem1Size = 512L + "{\"ok\":true}".toByteArray(StandardCharsets.UTF_8).size.toLong()
        assertTrue(workshopAcf.contains("\t\t\"111111\"\n"))
        assertTrue(workshopAcf.contains("\t\t\t\"size\"\t\t\"$expectedItem1Size\""))
        assertTrue(workshopAcf.contains("\t\t\t\"timeupdated\"\t\t\"1710000000\""))
        assertTrue(workshopAcf.contains("\t\t\"222222\"\n"))
        assertTrue(workshopAcf.contains("\t\t\t\"size\"\t\t\"256\""))
        assertTrue(workshopAcf.contains("\t\t\t\"timeupdated\"\t\t\"1720000000\""))
        assertTrue(workshopAcf.contains("\"TimeLastUpdated\"\t\t\"1720000000\""))
        assertFalse(workshopAcf.contains("\"333333\""))
        assertFalse(workshopAcf.contains("\"444444\""))

        // 4b. Runtime SteamUGC catalog includes Steam-layout and legacy workshop packages
        val runtimeCatalog = parseRuntimeCatalog(RuntimePaths.steamRuntimeWorkshopCatalogFile(context))
        assertEquals(steamJarPkg.content.absolutePath, runtimeCatalog["111111"])
        assertEquals(steamTexPkg.content.absolutePath, runtimeCatalog["222222"])
        assertEquals(legacyWorkshopContent.absolutePath, runtimeCatalog["333333"])

        // 4c. Steam JVM properties include app id, build id, workshop catalog, and fallback identity
        val jvmArgs = ArrayList<String>()
        SteamEnvironmentSync.appendSteamJvmProperties(context, jvmArgs)
        assertTrue(jvmArgs.contains("-Damethyst.steam.app_id=646570"))
        assertTrue(jvmArgs.contains("-Damethyst.steam.build_id=10130779"))
        assertTrue(jvmArgs.contains("-Damethyst.steam.game_dir=${RuntimePaths.gameDir(context).absolutePath}"))
        assertTrue(jvmArgs.contains("-Damethyst.steam.sts_root=${stsRoot.absolutePath}"))
        assertTrue(
            jvmArgs.contains(
                "-Damethyst.steam.workshop_catalog=${RuntimePaths.steamRuntimeWorkshopCatalogFile(context).absolutePath}"
            )
        )
        assertTrue(
            jvmArgs.contains(
                "-Damethyst.steam.friends_catalog=${RuntimePaths.steamRuntimeFriendsCatalogFile(context).absolutePath}"
            )
        )
        assertTrue(
            jvmArgs.contains(
                "-Damethyst.steam.avatar_dir=${RuntimePaths.steamFriendAvatarCacheDir(context).absolutePath}"
            )
        )
        assertTrue(
            jvmArgs.contains(
                "-Damethyst.steam.avatar_request_path=${RuntimePaths.steamFriendAvatarRequestFile(context).absolutePath}"
            )
        )
        assertTrue(
            jvmArgs.contains(
                "-Damethyst.steam.userstats_request_path=${RuntimePaths.steamUserStatsRequestFile(context).absolutePath}"
            )
        )
        assertTrue(
            jvmArgs.contains(
                "-Damethyst.steam.userstats_response_dir=${RuntimePaths.steamUserStatsResponseDir(context).absolutePath}"
            )
        )
        assertTrue(
            jvmArgs.contains(
                "-Damethyst.steam.leaderboard_upload_enabled=false"
            )
        )
        assertTrue(jvmArgs.any { it.startsWith("-Damethyst.steam.steam_id=") })
        assertTrue(jvmArgs.any { it.startsWith("-Damethyst.steam.persona_name=") })

        // 5. Idempotent second sync performs zero writes
        val secondSync = SteamEnvironmentSync.syncForLaunch(context)
        assertEquals(2, secondSync.workshopItemCount)
        assertTrue("Second sync should skip unchanged files", secondSync.writtenFiles.isEmpty())

        // 6. Removing one Steam-layout workshop item updates appworkshop_646570.acf and runtime catalog
        assertTrue(InstalledModPackages.deletePackage(steamTexPkg))
        val thirdSync = SteamEnvironmentSync.syncForLaunch(context)
        assertEquals(1, thirdSync.workshopItemCount)
        assertEquals(
            setOf(
                RuntimePaths.steamWorkshopManifestFile(context),
                RuntimePaths.steamRuntimeWorkshopCatalogFile(context),
            ),
            thirdSync.writtenFiles.toSet(),
        )
        val updatedWorkshopAcf = RuntimePaths.steamWorkshopManifestFile(context).readText()
        assertTrue(updatedWorkshopAcf.contains("\"111111\""))
        assertFalse(updatedWorkshopAcf.contains("\"222222\""))
        val updatedRuntimeCatalog = parseRuntimeCatalog(RuntimePaths.steamRuntimeWorkshopCatalogFile(context))
        assertTrue(updatedRuntimeCatalog.containsKey("111111"))
        assertFalse(updatedRuntimeCatalog.containsKey("222222"))
        assertTrue(steamJarPkg.content.isDirectory)
    }

    @Test
    fun legacyAndSteamLayoutModsCoexistInWorkshopCatalogAndSaveExportFilter() {
        val roots = TestRoots.create("steam-env-legacy-compat")
        val context = roots.context

        // Legacy flat JAR in mods_library/
        val legacyFlatJar = File(RuntimePaths.optionalModsLibraryDir(context), "LegacyFlat.jar").apply {
            parentFile!!.mkdirs()
            writeText("legacy-flat")
        }

        // Legacy intermediate workshop package in mod_packages/workshop/
        val legacyPkgDir = File(
            RuntimePaths.installedModPackagesDir(context),
            "workshop/646570/333333/legacy-uuid",
        )
        val legacyPkgJar = File(legacyPkgDir, "content/LegacyWorkshop.jar").apply {
            parentFile!!.mkdirs()
            writeText("legacy-workshop")
        }
        InstalledModPackages.writeManifest(
            directory = legacyPkgDir,
            jars = listOf("LegacyWorkshop.jar"),
            workshop = InstalledModPackages.WorkshopSource(
                appId = 646570u,
                id = 333333uL,
                title = "Legacy Workshop Mod",
                tags = listOf("Utility"),
                updatedAt = 1_700_000_000_000L,
            ),
            sidecars = false,
        )

        // Duplicate workshop ID 555555 present in both legacy mod_packages/workshop/ and steamapps/
        val dupLegacyDir = File(
            RuntimePaths.installedModPackagesDir(context),
            "workshop/646570/555555/old-uuid",
        )
        val dupLegacyJar = File(dupLegacyDir, "content/Dup.jar").apply {
            parentFile!!.mkdirs()
            writeText("dup-old")
        }
        InstalledModPackages.writeManifest(
            directory = dupLegacyDir,
            jars = listOf("Dup.jar"),
            workshop = InstalledModPackages.WorkshopSource(
                appId = 646570u,
                id = 555555uL,
                title = "Dup Mod",
                tags = listOf("Cards"),
                updatedAt = 1_715_000_000_000L,
            ),
            sidecars = false,
        )
        val dupSteamSrc = File(roots.rootDir, "dup-src.jar").apply { writeText("dup-new") }
        val dupSteamPkg = InstalledModPackages.begin(
            context,
            InstalledModPackages.WorkshopSource(
                appId = 646570u,
                id = 555555uL,
                title = "Dup Mod",
                tags = listOf("Cards"),
                updatedAt = 1_715_000_000_000L,
            ),
        ).use { stage ->
            stage.putJar("DupSteam.jar", dupSteamSrc)
            stage.publish()
        }

        // Steam-layout pure texture pack registered in WorkshopMetadataStore
        val texSrc = File(roots.rootDir, "tex-src").apply {
            mkdirs()
            File(this, "images/a.png").apply { parentFile!!.mkdirs(); writeText("png") }
        }
        val steamTexPkg = InstalledModPackages.begin(
            context,
            InstalledModPackages.WorkshopSource(
                appId = 646570u,
                id = 222222uL,
                title = "Pure Tex Pack",
                tags = listOf("texture pack"),
                updatedAt = 1_720_000_000_000L,
            ),
        ).use { stage ->
            stage.copyTree(texSrc)
            stage.publish()
        }
        WorkshopMetadataStore(context).upsert(
            WorkshopInstalledModRecord(
                appId = 646570u,
                publishedFileId = 222222uL,
                title = "Pure Tex Pack",
                previewUrl = "",
                description = "",
                versionText = "1",
                updatedAtMillis = 1_720_000_000_000L,
                installedAtMillis = 1_720_000_000_000L,
                localJarPath = steamTexPkg.content.absolutePath,
                contentKind = WorkshopInstalledContentKind.ContentPackage,
                contentPath = steamTexPkg.content.absolutePath,
            )
        )

        // Disabled Steam-layout package with sidecars: must appear in full Workshop catalog,
        // yet MUST NOT disable MtsPatchCache when it is not in the selected mod list.
        val disabledSidecarSrc = File(roots.rootDir, "disabled-sidecar-src").apply {
            mkdirs()
            File(this, "assets/data.txt").apply { parentFile!!.mkdirs(); writeText("sidecar") }
        }
        val disabledSidecarJar = File(roots.rootDir, "disabled-sidecar.jar").apply { writeText("disabled-jar") }
        val disabledSidecarPkg = InstalledModPackages.begin(
            context,
            InstalledModPackages.WorkshopSource(
                appId = 646570u,
                id = 666666uL,
                title = "Disabled Sidecar Mod",
                tags = listOf("Character"),
                updatedAt = 1_725_000_000_000L,
            ),
        ).use { stage ->
            stage.copyTree(disabledSidecarSrc)
            stage.putJar("DisabledSidecar.jar", disabledSidecarJar)
            stage.publish()
        }

        // Raw physical Steam workshop directory without a package.json manifest
        val rawSteamWorkshopDir = File(
            RuntimePaths.steamWorkshopContentDir(context),
            "646570/777777",
        ).apply {
            mkdirs()
            File(this, "README.txt").writeText("raw-workshop")
        }

        // Disabled pure content packages are omitted from SteamUGC, MTS Workshop catalog, and appworkshop ACF
        // while JAR workshop mods (including disabled ones) and unmanaged raw directories stay visible.
        SteamEnvironmentSync.syncForLaunch(context)
        val disabledContentList = File(roots.rootDir, "disabled-content.list")
        OptionalModStorageCoordinator.writeMtsModFileList(disabledContentList, listOf(legacyFlatJar, legacyPkgJar))
        val disabledContentArgs = ArrayList<String>()
        WorkshopLaunchCatalog.append(context, disabledContentArgs, disabledContentList)
        val disabledContentCatalog = parseWorkshopCatalog(
            File(disabledContentList.parentFile, "${disabledContentList.name}.workshop")
        )
        assertFalse(disabledContentCatalog.containsKey("222222"))
        assertFalse(parseRuntimeCatalog(RuntimePaths.steamRuntimeWorkshopCatalogFile(context)).containsKey("222222"))
        assertFalse(RuntimePaths.steamWorkshopManifestFile(context).readText().contains("\"222222\""))
        assertEquals(disabledSidecarPkg.content.absolutePath, disabledContentCatalog["666666"])
        assertEquals(rawSteamWorkshopDir.absolutePath, disabledContentCatalog["777777"])

        // Enabling the content package exposes it across all three catalogs.
        WorkshopContentPackageSelectionStore.setEnabled(context, 646570u, 222222uL, true)
        SteamEnvironmentSync.syncForLaunch(context)

        // Legacy-only selection exposes the FULL installed Workshop catalog (including disabled
        // Steam-layout JAR packages, enabled content packages, and raw workshop directories).
        val legacyOnlyList = File(roots.rootDir, "legacy-only.list")
        OptionalModStorageCoordinator.writeMtsModFileList(legacyOnlyList, listOf(legacyFlatJar, legacyPkgJar))
        val legacyOnlyArgs = ArrayList<String>()
        WorkshopLaunchCatalog.append(context, legacyOnlyArgs, legacyOnlyList)
        val legacyCatalog = parseWorkshopCatalog(File(legacyOnlyList.parentFile, "${legacyOnlyList.name}.workshop"))
        assertEquals(
            mapOf(
                "222222" to steamTexPkg.content.absolutePath,
                "333333" to legacyPkgJar.parentFile!!.absolutePath,
                "555555" to dupSteamPkg.content.absolutePath,
                "666666" to disabledSidecarPkg.content.absolutePath,
                "777777" to rawSteamWorkshopDir.absolutePath,
            ),
            legacyCatalog,
        )
        assertTrue(RuntimePaths.steamWorkshopManifestFile(context).readText().contains("\"222222\""))

        // Selecting a sidecar package still publishes the full catalog and stays eligible for in-place cache
        val sidecarSelectedList = File(roots.rootDir, "sidecar-selected.list")
        OptionalModStorageCoordinator.writeMtsModFileList(
            sidecarSelectedList,
            listOf(legacyFlatJar, disabledSidecarPkg.jars.single()),
        )
        val sidecarArgs = ArrayList<String>()
        WorkshopLaunchCatalog.append(context, sidecarArgs, sidecarSelectedList)
        assertTrue(sidecarArgs.any { it.startsWith("-Damethyst.mts.workshop_catalog=") })

        // Mixed selection prefers Steam-layout path when workshop IDs tie on updatedAt
        val mixedList = File(roots.rootDir, "mixed.list")
        OptionalModStorageCoordinator.writeMtsModFileList(
            mixedList,
            listOf(legacyFlatJar, legacyPkgJar, dupLegacyJar, dupSteamPkg.jars.single()),
        )
        val mixedArgs = ArrayList<String>()
        WorkshopLaunchCatalog.append(context, mixedArgs, mixedList)
        val mixedCatalog = parseWorkshopCatalog(File(mixedList.parentFile, "${mixedList.name}.workshop"))
        assertEquals(dupSteamPkg.content.absolutePath, mixedCatalog["555555"])
        assertEquals(legacyPkgJar.parentFile!!.absolutePath, mixedCatalog["333333"])
        assertEquals(steamTexPkg.content.absolutePath, mixedCatalog["222222"])
        assertEquals(disabledSidecarPkg.content.absolutePath, mixedCatalog["666666"])
        assertEquals(rawSteamWorkshopDir.absolutePath, mixedCatalog["777777"])

        // Save export filter excludes generated Steam discovery files under home/ while keeping mod configs
        val stsHome = RuntimePaths.stsHome(context)
        assertTrue(
            SettingsFileService.isGeneratedSteamDiscoveryFile(
                stsHome,
                RuntimePaths.stsHomeSteamLibraryFoldersFile(context),
            )
        )
        assertTrue(
            SettingsFileService.isGeneratedSteamDiscoveryFile(
                stsHome,
                RuntimePaths.stsHomeSteamConfigLibraryFoldersFile(context),
            )
        )
        assertTrue(
            SettingsFileService.isGeneratedSteamDiscoveryFile(
                stsHome,
                RuntimePaths.stsHomeLocalShareSteamLibraryFoldersFile(context),
            )
        )
        assertTrue(
            SettingsFileService.isGeneratedSteamDiscoveryFile(
                stsHome,
                File(stsHome, ".local/share/Steam/steamapps/libraryfolders.vdf"),
            )
        )
        assertFalse(
            SettingsFileService.isGeneratedSteamDiscoveryFile(
                stsHome,
                File(stsHome, ".config/ModTheSpire/texturereplacer/pack_order.json"),
            )
        )
        assertFalse(
            SettingsFileService.isGeneratedSteamDiscoveryFile(
                stsHome,
                File(stsHome, ".local/share/custom-mod/settings.json"),
            )
        )
    }

    @Test
    fun syncForLaunchCachesWorkshopDirectorySizesAcrossUnchangedLaunches() {
        val roots = TestRoots.create("steam-env-size-cache")
        val context = roots.context

        val item1Src = File(roots.rootDir, "item1.jar").apply { writeBytes(ByteArray(300) { 1 }) }
        val item1Pkg = InstalledModPackages.begin(
            context,
            InstalledModPackages.WorkshopSource(
                appId = 646570u,
                id = 101010uL,
                title = "Item One",
                tags = listOf("Cards"),
                updatedAt = 1_710_000_000_000L,
            ),
        ).use { stage ->
            stage.putJar("Item1.jar", item1Src)
            stage.publish()
        }

        val item2TexSrc = File(roots.rootDir, "item2-tex").apply {
            mkdirs()
            File(this, "images/a.png").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(700) { 2 }) }
        }
        val item2Pkg = InstalledModPackages.begin(
            context,
            InstalledModPackages.WorkshopSource(
                appId = 646570u,
                id = 202020uL,
                title = "Item Two Texture",
                tags = listOf("texture pack"),
                updatedAt = 1_720_000_000_000L,
            ),
        ).use { stage ->
            stage.copyTree(item2TexSrc)
            stage.publish()
        }
        WorkshopContentPackageSelectionStore.setEnabled(context, 646570u, 202020uL, true)

        val legacyPkgDir = File(
            RuntimePaths.installedModPackagesDir(context),
            "workshop/646570/303030/legacy-uuid",
        )
        File(legacyPkgDir, "content/Legacy.jar").apply {
            parentFile!!.mkdirs()
            writeBytes(ByteArray(150) { 3 })
        }
        InstalledModPackages.writeManifest(
            directory = legacyPkgDir,
            jars = listOf("Legacy.jar"),
            workshop = InstalledModPackages.WorkshopSource(
                appId = 646570u,
                id = 303030uL,
                title = "Legacy Cached",
                tags = listOf("Utility"),
                updatedAt = 1_705_000_000_000L,
            ),
            sidecars = false,
        )

        val measuredDirs = ArrayList<File>()
        fun countingMeasure(dir: File): Long {
            measuredDirs += dir
            return dir.walkTopDown().filter(File::isFile).sumOf(File::length)
        }

        // First sync walks each directory once (2 Steam-layout + 1 legacy)
        SteamEnvironmentSync.syncForLaunch(context, ::countingMeasure)
        assertEquals(3, measuredDirs.size)
        assertTrue(RuntimePaths.steamWorkshopManifestFile(context).readText().contains("\"size\"\t\t\"300\""))
        assertTrue(RuntimePaths.steamWorkshopManifestFile(context).readText().contains("\"size\"\t\t\"700\""))

        // Second sync hits cache completely: zero recursive walks
        measuredDirs.clear()
        val secondResult = SteamEnvironmentSync.syncForLaunch(context, ::countingMeasure)
        assertTrue("Expected zero directory walks on cached sync, walked: $measuredDirs", measuredDirs.isEmpty())
        assertTrue(secondResult.writtenFiles.isEmpty())

        // Republishing Item One with a larger payload and newer updatedAt re-measures ONLY Item One
        val item1UpdatedSrc = File(roots.rootDir, "item1-v2.jar").apply { writeBytes(ByteArray(950) { 4 }) }
        InstalledModPackages.begin(
            context,
            InstalledModPackages.WorkshopSource(
                appId = 646570u,
                id = 101010uL,
                title = "Item One",
                tags = listOf("Cards"),
                updatedAt = 1_730_000_000_000L,
            ),
        ).use { stage ->
            stage.putJar("Item1.jar", item1UpdatedSrc)
            stage.publish()
        }

        measuredDirs.clear()
        SteamEnvironmentSync.syncForLaunch(context, ::countingMeasure)
        assertEquals(listOf(item1Pkg.content.absolutePath), measuredDirs.map(File::getAbsolutePath))
        assertTrue(RuntimePaths.steamWorkshopManifestFile(context).readText().contains("\"size\"\t\t\"950\""))
        assertTrue(RuntimePaths.steamWorkshopManifestFile(context).readText().contains("\"size\"\t\t\"700\""))

        // Deleting Item Two prunes it cleanly without re-measuring remaining directories
        assertTrue(InstalledModPackages.deletePackage(item2Pkg))
        measuredDirs.clear()
        SteamEnvironmentSync.syncForLaunch(context, ::countingMeasure)
        assertTrue("Deleting one item must not re-walk unchanged items: $measuredDirs", measuredDirs.isEmpty())
        assertFalse(RuntimePaths.steamWorkshopManifestFile(context).readText().contains("\"202020\""))
        assertTrue(RuntimePaths.steamWorkshopManifestFile(context).readText().contains("\"size\"\t\t\"950\""))
    }

    private fun parseWorkshopCatalog(file: File): Map<String, String> {
        if (!file.isFile) return emptyMap()
        val result = LinkedHashMap<String, String>()
        file.readLines(StandardCharsets.UTF_8).forEach { line ->
            if (line.isBlank()) return@forEach
            val columns = line.split('\t').map { String(Base64.getDecoder().decode(it), StandardCharsets.UTF_8) }
            if (columns.size == 5) {
                result[columns[0]] = columns[2]
            }
        }
        return result
    }

    private fun parseRuntimeCatalog(file: File): Map<String, String> {
        if (!file.isFile) return emptyMap()
        val result = LinkedHashMap<String, String>()
        file.readLines(StandardCharsets.UTF_8).forEach { line ->
            if (line.isBlank()) return@forEach
            val columns = line.split('\t').map { String(Base64.getDecoder().decode(it), StandardCharsets.UTF_8) }
            if (columns.size >= 6) {
                result[columns[0]] = columns[2]
            }
        }
        return result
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
                    },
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
            override fun clear(): SharedPreferences.Editor = apply { clear = true; pending.clear(); removals.clear() }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                synchronized(values) {
                    if (clear) values.clear()
                    removals.forEach(values::remove)
                    values.putAll(pending)
                }
            }
        }
    }
}

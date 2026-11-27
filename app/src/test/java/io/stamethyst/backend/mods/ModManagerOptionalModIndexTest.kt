package io.stamethyst.backend.mods

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.res.Resources
import io.stamethyst.config.LauncherConfig
import io.stamethyst.config.RuntimePaths
import io.stamethyst.config.SpecialKeyInputMode
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ModManagerOptionalModIndexTest {
    @Test
    fun onlineMigrationAcceptsKnownIdWithoutOldReceiptAndInstallsLatestExactTree() {
        val context = TestRoots.create("online-migration").context
        val library = RuntimePaths.optionalModsLibraryDir(context)
        val old = writeOptionalModJar(File(library, "Renamed.jar"), "example", "Old name", lastModified = 1000L)
        val local = writeOptionalModJar(File(library, "Local.jar"), "local", "Local", lastModified = 1000L)
        val blocked = writeOptionalModJar(File(library, "Conflict.jar"), "other", "Other", lastModified = 1000L)
        ModManager.replaceEnabledOptionalModIds(context, listOf(old.absolutePath))
        ModManager.setOptionalModPriority(context, old.absolutePath, 7)
        io.stamethyst.ui.main.ModAliasStore.setAlias(context, old.absolutePath, "My alias")
        io.stamethyst.ui.main.FavoriteModStore.setFavorite(context, old.absolutePath, true)
        val store = io.stamethyst.backend.workshop.WorkshopMetadataStore(context)
        store.save(listOf(123uL to old, 456uL to blocked).map { (id, file) ->
            io.stamethyst.backend.workshop.WorkshopInstalledModRecord(
                646570u, id, "Known item", "", "", "2000", 2000, 1000, file.absolutePath,
            )
        })
        val unowned = File(RuntimePaths.steamWorkshopContentDir(context), "646570/456/Existing.txt").apply {
            parentFile!!.mkdirs()
            writeText("Do not overwrite")
        }
        val list = WorkshopLegacyMigration.list(context)
        val entry = list.single { it.jars == listOf(old) }
        assertNull(entry.skip)
        assertEquals(WorkshopLegacyMigration.Skip.NoWorkshopId, list.single { it.jars == listOf(local) }.skip)
        assertEquals(WorkshopLegacyMigration.Skip.Conflict, list.single { it.jars == listOf(blocked) }.skip)

        val stage = File(RuntimePaths.installedModPackagesDir(context), ".test-online")
        val payload = File(stage, "payload")
        val jar = writeOptionalModJar(File(payload, "Nested/Exact Case.jar"), "example", "Latest name", lastModified = 3000L)
        val asset = File(payload, "download.log").apply { writeText("actual publisher file") }
        val empty = File(payload, "EMPTY").apply { mkdir() }
        val download = top.apricityx.workshop.workshop.DownloadEvent.Completed(listOf(jar, asset).map {
            top.apricityx.workshop.workshop.DownloadedFileInfo(it.relativeTo(payload).path, it.length(), it.lastModified())
        }, listOf("EMPTY/", "Nested"))
        WorkshopLegacyMigration.verifyPayload(payload, download)
        File(payload, ".chunks").mkdir()
        assertThrows(java.io.IOException::class.java) { WorkshopLegacyMigration.verifyPayload(payload, download) }
        File(payload, ".chunks").delete()
        assertTrue(empty.isDirectory)
        val details = io.stamethyst.backend.workshop.WorkshopItemDetails(
            io.stamethyst.backend.workshop.WorkshopItemSummary(
                123uL, 646570u, "New title", "", "", updatedAtMillis = 4000L,
            ),
        )
        val plan = io.stamethyst.backend.mods.importing.ModImportPlanner.planWorkshopMigration(context, listOf(jar))
        assertTrue(plan.duplicateConflicts.isEmpty())
        assertEquals("example", plan.importableItems.single().launchModId)
        val patches = try {
            io.stamethyst.backend.mods.importing.ModImportExecutor.prepareMigrationJars(context, plan) {}
        } finally {
            io.stamethyst.backend.mods.importing.ModImportPlanner.cleanup(plan.session)
        }
        val target = entry.destination!!
        File(target, "Unrelated.txt").apply { parentFile!!.mkdirs(); writeText("conflict appeared after planning") }
        assertThrows(LegacyModLibraryMigration.PlanChanged::class.java) {
            WorkshopLegacyMigration.publish(context, entry, details, stage, payload, patches, mapOf("example" to jar), true, checkIdle = {})
        }
        assertTrue(old.isFile)
        assertTrue(File(target, "Unrelated.txt").isFile)
        File(target, "Unrelated.txt").delete()
        target.delete()
        assertThrows(java.io.IOException::class.java) {
            WorkshopLegacyMigration.publish(context, entry, details, stage, payload, patches, mapOf("different-mod" to jar), true, checkIdle = {})
        }
        assertTrue(old.isFile)
        WorkshopLegacyMigration.publish(context, entry, details, stage, payload, patches, mapOf("example" to jar), true, checkIdle = {})
        val expected = File(target, "Nested/Exact Case.jar")
        assertFalse(old.exists())
        assertFalse(stage.exists())
        assertTrue(local.isFile)
        assertEquals("Do not overwrite", unowned.readText())
        assertEquals("actual publisher file", File(target, "download.log").readText())
        assertTrue(File(target, "EMPTY").isDirectory)
        assertFalse(File(target, "package.json").exists())
        val installed = ModManager.listInstalledMods(context).single { it.jarFile == expected }
        assertTrue(installed.enabled)
        assertEquals(7, installed.explicitPriority)
        assertEquals(4000L, store.findByPublishedFileId(646570u, 123uL)?.updatedAtMillis)
        assertEquals("My alias", io.stamethyst.ui.main.ModAliasStore.resolveAlias(context, expected.absolutePath))
        assertTrue(expected.absolutePath in io.stamethyst.ui.main.FavoriteModStore.loadFavoriteKeys(context))

        // If a known legacy copy and a launcher-managed destination coexist, replace only
        // a verified target tree. Never delete a file subsequently added by someone else.
        val legacyAgain = writeOptionalModJar(old, "example", "Legacy copy", lastModified = 5000L)
        val installedRecord = store.findByPublishedFileId(646570u, 123uL)!!
        store.upsert(installedRecord.copy(localJarPath = old.absolutePath, localJarPaths = listOf(old.absolutePath)))
        val extra = File(target, "manual-notes.txt").apply { writeText("user file") }
        assertEquals(WorkshopLegacyMigration.Skip.Conflict, WorkshopLegacyMigration.list(context).single { it.jars == listOf(old) }.skip)
        extra.delete()
        val replacementEntry = WorkshopLegacyMigration.list(context).single { it.jars == listOf(old) }
        assertNull(replacementEntry.skip)
        val replacement = writeOptionalModJar(File(payload, "Next.jar"), "example", "Next", lastModified = 7000L)
        WorkshopLegacyMigration.publish(context, replacementEntry, details.copy(summary = details.summary.copy(updatedAtMillis = 6000L)),
            stage, payload, mapOf(replacement to patches.getValue(jar)), mapOf("example" to replacement),
            false, checkIdle = {})
        assertFalse(legacyAgain.exists())
        assertFalse(expected.exists())
        assertFalse(File(target, "download.log").exists())
        assertTrue(File(target, "Next.jar").isFile)
        assertFalse(stage.exists())
    }

    @Test
    fun onlineMigrationRevalidatesOnlyItsOwnSourcesAndRejectsNewClaims() {
        val context = TestRoots.create("migration-batch-targeted-check").context
        val library = RuntimePaths.optionalModsLibraryDir(context)
        val oldFiles = (1..50).map { id ->
            writeOptionalModJar(File(library, "Old-$id.jar"), "mod-$id", "Old $id", lastModified = 1000L)
        }
        val records = oldFiles.mapIndexed { index, file ->
            io.stamethyst.backend.workshop.WorkshopInstalledModRecord(
                646570u, (index + 1).toULong(), "Workshop ${index + 1}", "", "", "2000", 2000, 1000, file.absolutePath,
            )
        }
        val store = io.stamethyst.backend.workshop.WorkshopMetadataStore(context)
        store.save(records)
        val entries = WorkshopLegacyMigration.list(context)
        assertEquals(50, entries.count { it.skip == null })
        val old = oldFiles.first()
        val entry = entries.single { it.jars == listOf(old) }
        val details = io.stamethyst.backend.workshop.WorkshopItemDetails(
            io.stamethyst.backend.workshop.WorkshopItemSummary(
                1uL, 646570u, "New title", "", "", updatedAtMillis = 4000L,
            ),
        )
        val stage = File(RuntimePaths.installedModPackagesDir(context), ".targeted-test")
        val payload = File(stage, "payload")
        val newJar = writeOptionalModJar(File(payload, "Replacement.jar"), "mod-1", "New 1", lastModified = 3000L)
        val plan = io.stamethyst.backend.mods.importing.ModImportPlanner.planWorkshopMigration(context, listOf(newJar))
        val patches = try {
            io.stamethyst.backend.mods.importing.ModImportExecutor.prepareMigrationJars(context, plan) {}
        } finally {
            io.stamethyst.backend.mods.importing.ModImportPlanner.cleanup(plan.session)
        }
        val target = entry.destination!!
        fun publish() = WorkshopLegacyMigration.publish(
            context, entry, details, stage, payload, patches, mapOf("mod-1" to newJar), false, checkIdle = {},
        )

        assertTrue(old.setLastModified(6000))
        assertThrows(LegacyModLibraryMigration.PlanChanged::class.java) { publish() }
        assertTrue(old.setLastModified(1000))
        store.save(records + records[1].copy(publishedFileId = 99uL, localJarPath = old.absolutePath))
        assertThrows(LegacyModLibraryMigration.PlanChanged::class.java) { publish() }
        store.save(records + records[1].copy(publishedFileId = 99uL, localJarPath = File(target, "Other.jar").absolutePath))
        assertThrows(LegacyModLibraryMigration.PlanChanged::class.java) { publish() }
        store.save(records + records[1].copy(publishedFileId = records.first().publishedFileId))
        assertEquals(WorkshopLegacyMigration.Skip.Ambiguous,
            WorkshopLegacyMigration.list(context).single { it.workshop == entry.workshop }.skip)
        assertThrows(LegacyModLibraryMigration.PlanChanged::class.java) { publish() }
        assertTrue(old.isFile)
        assertFalse(target.exists())

        // Unrelated changes must not invalidate this entry's snapshot.
        store.save(records.dropLast(1))
        assertTrue(oldFiles.last().delete())
        publish()
        assertFalse(old.exists())
        assertTrue(File(target, "Replacement.jar").isFile)
        assertTrue(oldFiles.drop(1).dropLast(1).all(File::isFile))
    }

    @Test
    fun batchInvalidationPreservesUnrelatedEntriesAndDoesNotRewriteAnUnchangedIndex() {
        val context = TestRoots.create("migration-index-batch").context
        val library = RuntimePaths.optionalModsLibraryDir(context)
        val jars = (1..3).map { id ->
            writeOptionalModJar(File(library, "Mod-$id.jar"), "mod-$id", "Mod $id", lastModified = 1000L)
        }
        ModManager.listInstalledMods(context)
        val index = RuntimePaths.optionalModIndexFile(context)
        fun paths(): Set<String> {
            val entries = JSONObject(index.readText()).getJSONArray("entries")
            return (0 until entries.length()).map { entries.getJSONObject(it).getString("storagePath") }.toSet()
        }
        assertEquals(jars.map(File::getAbsolutePath).toSet(), paths())
        OptionalModMetadataIndex.invalidateFiles(context, jars.take(2))
        assertEquals(setOf(jars.last().absolutePath), paths())
        assertTrue(index.setLastModified(5000))
        OptionalModMetadataIndex.invalidateFiles(context, jars.take(2))
        assertEquals(5000L, index.lastModified())
    }

    @Test
    fun migrateLegacyLibraryPreservesUserSettingsAndWorkshopIdentity() {
        val roots = TestRoots.create("mod-migration-integrated")
        val context = roots.context
        val library = RuntimePaths.optionalModsLibraryDir(context)
        val old = writeOptionalModJar(File(library, "Old.jar"), "old-skin", "Old Skin", lastModified = 1000L)
        val local = writeOptionalModJar(File(library, "Local.jar"), "local-only", "Local", lastModified = 1000L)
        val missingLayout = writeOptionalModJar(File(library, "MissingLayout.jar"), "unknown-layout", "Unknown", lastModified = 1000L)
        val reserved = File(library, "BaseMod.jar").apply { writeText("reserved") }
        val invalid = File(library, "Invalid.jar").apply { writeText("not a JAR") }
        val note = File(library, "notes.txt").apply { writeText("leave in place") }
        val oldKey = old.absolutePath
        ModManager.replaceEnabledOptionalModIds(context, listOf(oldKey))
        ModManager.setOptionalModPriority(context, oldKey, 7)
        io.stamethyst.ui.main.ModAliasStore.setAlias(context, oldKey, "My skin")
        io.stamethyst.ui.main.FavoriteModStore.setFavorite(context, oldKey, true)
        io.stamethyst.ui.main.MainFolderStateStore().apply {
            ensureLoaded(context)
            assignments[oldKey] = "skin-folder"
            persist(context, synchronous = true)
        }
        io.stamethyst.ui.main.NewlyImportedModHighlightStore.mark(context, listOf(oldKey))
        val workshop = io.stamethyst.backend.workshop.WorkshopMetadataStore(context)
        workshop.upsert(io.stamethyst.backend.workshop.WorkshopInstalledModRecord(
            646570u, 123uL, "Workshop skin", "", "", "1", 2000L, 1000L, oldKey,
            cardState = io.stamethyst.backend.workshop.WorkshopModCardState.ImportedPatched,
        ))
        workshop.upsert(io.stamethyst.backend.workshop.WorkshopInstalledModRecord(
            646570u, 456uL, "Workshop item without receipt", "", "", "1", 2000L, 1000L, missingLayout.absolutePath,
        ))
        val details = io.stamethyst.backend.workshop.WorkshopItemDetails(
            summary = io.stamethyst.backend.workshop.WorkshopItemSummary(
                publishedFileId = 123uL, appId = 646570u, title = "Workshop skin", previewUrl = "",
                description = "", updatedAtMillis = 2000L,
            ),
        )
        val downloaded = RuntimePaths.workshopItemDir(context, 646570u, 123uL)
        val sidecar = File(downloaded, "images/char/skin.png").apply {
            parentFile?.mkdirs()
            writeText("test asset")
        }
        io.stamethyst.backend.workshop.WorkshopPayloadReceipt.remember(context, details, listOf(
            io.stamethyst.backend.workshop.WorkshopDownloadedArtifact("nested/Original.jar", old.length(), 0L),
            io.stamethyst.backend.workshop.WorkshopDownloadedArtifact("images/char/skin.png", sidecar.length(), 0L),
        ), listOf("empty"))

        val indexFile = RuntimePaths.optionalModIndexFile(context)
        val previousIndex = indexFile.readText()
        val preview = LegacyModLibraryMigration.preview(context)
        val plannedDestination = checkNotNull(preview.files.single { it.source == old }.destination)
        val exactRoot = File(RuntimePaths.stsRoot(context), "steamapps/workshop/content/646570/123")
        assertEquals(File(exactRoot, "nested/Original.jar"), plannedDestination)
        assertEquals(File(exactRoot, "images/char/skin.png"), preview.files.single { it.source == sidecar }.destination)
        assertEquals(setOf(reserved, invalid, local, missingLayout),
            preview.files.filter { it.destination == null }.map { it.source }.toSet())
        assertTrue(old.isFile)
        assertFalse(RuntimePaths.installedModPackagesDir(context).exists())
        assertEquals(previousIndex, indexFile.readText())

        assertEquals(LegacyModLibraryMigration.Result(1, 4), LegacyModLibraryMigration.migrate(context, preview))
        assertFalse(old.exists())
        assertTrue(listOf(reserved, invalid, note, local, missingLayout).all(File::isFile))
        assertFalse(sidecar.exists())
        assertEquals("test asset", File(exactRoot, "images/char/skin.png").readText())
        assertTrue(File(exactRoot, "empty").isDirectory)
        assertFalse(File(exactRoot, "package.json").exists())
        val mod = ModManager.listInstalledMods(context).single { it.jarFile == plannedDestination }
        assertEquals(plannedDestination, mod.jarFile)
        val newKey = mod.jarFile.absolutePath
        assertTrue(mod.enabled)
        assertEquals(7, mod.explicitPriority)
        assertEquals("Original.jar", mod.jarFile.name)
        assertEquals(exactRoot, InstalledModPackages.owning(context, mod.jarFile)?.content)
        assertEquals(123uL, InstalledModPackages.owning(context, mod.jarFile)?.workshop?.id)
        assertEquals(newKey, workshop.findByPublishedFileId(646570u, 123uL)?.localJarPath)
        assertEquals("My skin", io.stamethyst.ui.main.ModAliasStore.resolveAlias(context, newKey))
        assertTrue(newKey in io.stamethyst.ui.main.FavoriteModStore.loadFavoriteKeys(context))
        assertTrue(io.stamethyst.ui.main.NewlyImportedModHighlightStore.contains(newKey))
        assertEquals("skin-folder", io.stamethyst.ui.main.MainFolderStateStore().apply { ensureLoaded(context) }.assignments[newKey])
        assertEquals(newKey, ModSelectionReplacementStore(context).load()[oldKey])
        assertEquals(LegacyModLibraryMigration.Result(0, 4), LegacyModLibraryMigration.migrate(context))
        assertEquals(LegacyModLibraryMigration.Result(0, 0), LegacyModLibraryMigration.rollbackIncorrectMigration(context))
        assertTrue(plannedDestination.isFile)
    }

    @Test
    fun developerRollbackReturnsOnlyOldMigrationAndNeverOverwrites() {
        val roots = TestRoots.create("mod-migration-roll-back")
        val context = roots.context
        val library = RuntimePaths.optionalModsLibraryDir(context)
        val packages = RuntimePaths.installedModPackagesDir(context)
        val a = writeOptionalModJar(File(library, "A.jar"), "alpha", "Alpha", lastModified = 1000L)
        val b = writeOptionalModJar(File(library, "B.jar"), "beta", "Beta", lastModified = 2000L)
        ModManager.replaceEnabledOptionalModIds(context, listOf(a.absolutePath))
        LegacyModLibraryMigration.Transaction(library, packages).execute(
            listOf(a, b).map { LegacyModLibraryMigration.Candidate(it) },
        ) { moves ->
            ModSelectionReplacementStore(context).recordAll(moves)
            RuntimePaths.enabledModsConfig(context).writeText(moves.getValue(a.absolutePath))
        }
        val oldDest = InstalledModPackages.list(packages).single { it.jars.single().name == "A.jar" }.jars.single()
        val newSource = writeOptionalModJar(File(roots.rootDir, "New.jar"), "new-local", "New", lastModified = 3000L)
        val newImport = InstalledModPackages.begin(context).use { stage ->
            stage.putJar("New.jar", newSource)
            stage.publish().jars.single()
        }
        b.writeText("existing file must not be overwritten")
        assertEquals(LegacyModLibraryMigration.Result(1, 1), LegacyModLibraryMigration.rollbackIncorrectMigration(context))
        assertTrue(a.isFile)
        assertFalse(oldDest.exists())
        assertEquals("existing file must not be overwritten", b.readText())
        assertTrue(newImport.isFile)
        assertTrue(ModManager.listInstalledMods(context).single { it.jarFile == a }.enabled)
        assertEquals(LegacyModLibraryMigration.Result(0, 1), LegacyModLibraryMigration.rollbackIncorrectMigration(context))
    }

    @Test
    fun migrationDeclinesStalePreviewWithoutMovingAnything() {
        val roots = TestRoots.create("mod-migration-stale-preview")
        val context = roots.context
        val library = RuntimePaths.optionalModsLibraryDir(context)
        val jar = writeOptionalModJar(File(library, "Z.jar"), "first", "First", lastModified = 1000L)
        val preview = LegacyModLibraryMigration.preview(context)
        val added = writeOptionalModJar(File(library, "A.jar"), "added", "Added", lastModified = 2000L)
        org.junit.Assert.assertThrows(LegacyModLibraryMigration.PlanChanged::class.java) {
            LegacyModLibraryMigration.migrate(context, preview)
        }
        assertTrue(jar.isFile)
        assertTrue(added.isFile)
        assertFalse(RuntimePaths.installedModPackagesDir(context).exists())
    }

    @Test
    fun migrationUsesCachedSteamFilenameForADirectSingleFileDownload() {
        val context = TestRoots.create("mod-migration-direct-file").context
        val library = RuntimePaths.optionalModsLibraryDir(context)
        val jar = writeOptionalModJar(File(library, "Launcher Alias.jar"), "direct", "Direct", lastModified = 1000L)
        val details = io.stamethyst.backend.workshop.WorkshopItemDetails(
            summary = io.stamethyst.backend.workshop.WorkshopItemSummary(
                publishedFileId = 456uL, appId = 646570u, title = "Direct", previewUrl = "",
                description = "", updatedAtMillis = 2000L,
            ),
            fileUrl = "https://example.invalid/original",
            jsonMetadata = """{"response":{"publishedfiledetails":[{"publishedfileid":"456","filename":"Original Case.jar"}]}}""",
        )
        io.stamethyst.backend.workshop.WorkshopDownloadTaskStore(context).save(listOf(
            io.stamethyst.backend.workshop.WorkshopDownloadTaskRecord(
                456uL, "Direct", io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus.Completed, "", details = details,
            ),
        ))
        io.stamethyst.backend.workshop.WorkshopMetadataStore(context).upsert(
            io.stamethyst.backend.workshop.WorkshopInstalledModRecord(
                646570u, 456uL, "Direct", "", "", "1", 2000L, 1000L, jar.absolutePath,
            ),
        )
        val plan = LegacyModLibraryMigration.preview(context)
        val target = File(RuntimePaths.steamWorkshopContentDir(context), "646570/456/Original Case.jar")
        assertEquals(target, plan.files.single().destination)
        assertEquals(LegacyModLibraryMigration.Result(1, 0), LegacyModLibraryMigration.migrate(context, plan))
        assertEquals("direct", MtsLaunchManifestValidator.resolveLaunchModId(target))
        assertFalse(jar.exists())
    }

    @Test
    fun newPackageAndLegacyJarShareIndexAndReplacementPreservesState() {
        val roots = TestRoots.create("mod-package-legacy")
        val context = roots.context
        val library = RuntimePaths.optionalModsLibraryDir(context)
        val old = writeOptionalModJar(File(library, "Old.jar"), "alpha", "Alpha", lastModified = 1000L)
        val unrelated = writeOptionalModJar(File(library, "Beta.jar"), "beta", "Beta", lastModified = 1000L)
        val new = writeOptionalModJar(File(roots.rootDir, "New.jar"), "alpha", "Alpha", lastModified = 2000L)
        ModManager.replaceEnabledOptionalModIds(context, listOf(old.absolutePath, unrelated.absolutePath))
        ModManager.setOptionalModPriority(context, old.absolutePath, 4)
        val installed = InstalledModPackages.begin(context).use { staged ->
            val jar = staged.putJar("mod/Nested.jar", new)
            assertFalse(jar.exists())
            assertEquals(setOf(old, unrelated), ModManager.listInstalledMods(context)
                .filterNot { it.required }.map { it.jarFile }.toSet())
            staged.publish().jars.single()
        }
        ModManager.removeExistingOptionalModsForImport(context, "alpha", "alpha", installed.absolutePath)
        val indexed = ModManager.listInstalledMods(context).filterNot { it.required }
        assertEquals(setOf(installed, unrelated), indexed.map { it.jarFile }.toSet())
        assertEquals(setOf(installed, unrelated), indexed.filter { it.enabled }.map { it.jarFile }.toSet())
        assertEquals(4, indexed.single { it.jarFile == installed }.explicitPriority)
        val renamed = ModManager.renameOptionalModByStoragePath(context, installed.absolutePath, "Renamed.jar")
        assertTrue(ModManager.listInstalledMods(context).single { it.jarFile == renamed }.enabled)
        assertTrue(ModManager.deleteOptionalModByStoragePath(context, renamed.absolutePath))
        assertFalse(InstalledModPackages.list(context).any { it.jars.contains(renamed) })
        assertTrue(unrelated.isFile)
    }

    @Test
    fun replacingEnabledMod_transfersSelectionToNewPathAndPreservesOtherSelections() {
        val context = TestRoots.create("mod-manager-update-enabled").context
        val library = RuntimePaths.optionalModsLibraryDir(context)
        val oldJar = writeOptionalModJar(File(library, "Alpha.jar"), "alpha", "Alpha", lastModified = 1_000L)
        val otherJar = writeOptionalModJar(File(library, "Beta.jar"), "beta", "Beta", lastModified = 1_000L)
        ModManager.replaceEnabledOptionalModIds(context, listOf(oldJar.absolutePath, otherJar.absolutePath))
        val replacement = writeOptionalModJar(File(library, "Alpha_1.jar"), "alpha", "Alpha", version = "2.0.0", lastModified = 2_000L)

        ModManager.removeExistingOptionalModsForImport(context, "alpha", "alpha", replacement.absolutePath)

        assertFalse(oldJar.exists())
        val installed = ModManager.listInstalledMods(context).filterNot { it.required }
        assertEquals(setOf(replacement.absolutePath, otherJar.absolutePath), installed.filter { it.enabled }.map { it.jarFile.absolutePath }.toSet())
        assertEquals(setOf(replacement.absolutePath, otherJar.absolutePath), RuntimePaths.enabledModsConfig(context).readLines().toSet())
        assertEquals(mapOf(oldJar.absolutePath to replacement.absolutePath), ModSelectionReplacementStore(context).load())
        // A launcher action can still hold the old path until its next full scan.
        ModManager.replaceEnabledOptionalModIds(context, listOf(oldJar.absolutePath, otherJar.absolutePath))
        assertEquals(setOf(replacement.absolutePath, otherJar.absolutePath), RuntimePaths.enabledModsConfig(context).readLines().toSet())
    }

    @Test
    fun selectionReplacementHistory_handlesSuccessiveUpdatesAndReusedFileNames() {
        val context = TestRoots.create("mod-manager-update-history").context
        val store = ModSelectionReplacementStore(context)
        store.record("Alpha.jar", "Alpha_1.jar")
        store.record("Alpha_1.jar", "Alpha_2.jar")
        assertEquals(mapOf("Alpha.jar" to "Alpha_2.jar", "Alpha_1.jar" to "Alpha_2.jar"), store.load())
        store.record("Alpha_2.jar", "Alpha.jar")
        assertEquals(mapOf("Alpha_1.jar" to "Alpha.jar", "Alpha_2.jar" to "Alpha.jar"), store.load())
    }

    @Test
    fun replacingDisabledMod_doesNotEnableIt() {
        val context = TestRoots.create("mod-manager-update-disabled").context
        val library = RuntimePaths.optionalModsLibraryDir(context)
        val oldJar = writeOptionalModJar(File(library, "Alpha.jar"), "alpha", "Alpha", lastModified = 1_000L)
        ModManager.replaceEnabledOptionalModIds(context, emptyList())
        val replacement = writeOptionalModJar(File(library, "Alpha_1.jar"), "alpha", "Alpha", version = "2.0.0", lastModified = 2_000L)

        ModManager.removeExistingOptionalModsForImport(context, "alpha", "alpha", replacement.absolutePath)

        assertFalse(oldJar.exists())
        assertFalse(ModManager.listInstalledMods(context).single { it.jarFile.absolutePath == replacement.absolutePath }.enabled)
    }

    @Test
    fun removingEnabledModWithoutReplacement_doesNotEnableAnotherMod() {
        val context = TestRoots.create("mod-manager-remove-enabled").context
        val library = RuntimePaths.optionalModsLibraryDir(context)
        val oldJar = writeOptionalModJar(File(library, "Alpha.jar"), "alpha", "Alpha", lastModified = 1_000L)
        val otherJar = writeOptionalModJar(File(library, "Beta.jar"), "beta", "Beta", lastModified = 1_000L)
        ModManager.replaceEnabledOptionalModIds(context, listOf(oldJar.absolutePath))

        ModManager.removeExistingOptionalModsForImport(context, "alpha", "alpha")

        assertFalse(oldJar.exists())
        assertFalse(ModManager.listInstalledMods(context).single { it.jarFile.absolutePath == otherJar.absolutePath }.enabled)
    }

    @Test
    fun listInstalledMods_rewritesLegacySelectionConfigsToCurrentStorageRoot() {
        val roots = TestRoots.create("mod-manager-legacy-enabled")
        val context = roots.context
        val optionalJar = writeOptionalModJar(
            file = File(RuntimePaths.optionalModsLibraryDir(context), "Alpha.jar"),
            modId = "alpha",
            name = "Alpha",
            lastModified = 1_000L
        )

        RuntimePaths.stsRoot(context).mkdirs()
        RuntimePaths.enabledModsConfig(context).writeText(
            File(File(context.filesDir, "sts"), "mods_library/Alpha.jar").absolutePath,
            StandardCharsets.UTF_8
        )
        RuntimePaths.priorityModsConfig(context).writeText(
            File(File(context.filesDir, "sts"), "mods_library/Alpha.jar").absolutePath,
            StandardCharsets.UTF_8
        )

        val optionalMods = ModManager.listInstalledMods(context).filterNot { it.required }

        assertEquals(1, optionalMods.size)
        assertEquals(optionalJar.absolutePath, optionalMods.single().jarFile.absolutePath)
        assertTrue(optionalMods.single().enabled)
        assertEquals(0, optionalMods.single().explicitPriority)
        assertEquals(0, optionalMods.single().effectivePriority)
        assertEquals(
            optionalJar.absolutePath,
            JSONObject(RuntimePaths.optionalModIndexFile(context).readText(StandardCharsets.UTF_8))
                .getJSONArray("entries")
                .getJSONObject(0)
                .getString("storagePath")
        )
        assertEquals(
            optionalJar.absolutePath,
            RuntimePaths.enabledModsConfig(context).readText(StandardCharsets.UTF_8).trim()
        )
        assertEquals(
            "${optionalJar.absolutePath}\t0",
            RuntimePaths.priorityModsConfig(context).readText(StandardCharsets.UTF_8).trim()
        )
    }

    @Test
    fun listInstalledMods_followsManualAddAndDeleteInLibrary() {
        val roots = TestRoots.create("mod-manager-manual-storage")
        val context = roots.context
        val libraryDir = RuntimePaths.optionalModsLibraryDir(context)
        val alphaJar = writeOptionalModJar(
            file = File(libraryDir, "Alpha.jar"),
            modId = "alpha",
            name = "Alpha",
            lastModified = 2_000L
        )

        val firstPass = ModManager.listInstalledMods(context).filterNot { it.required }
        assertEquals(listOf(alphaJar.absolutePath), firstPass.map { it.jarFile.absolutePath })

        assertTrue(alphaJar.delete())
        val betaJar = writeOptionalModJar(
            file = File(libraryDir, "Beta.jar"),
            modId = "beta",
            name = "Beta",
            lastModified = 3_000L
        )

        val secondPass = ModManager.listInstalledMods(context).filterNot { it.required }
        assertEquals(listOf(betaJar.absolutePath), secondPass.map { it.jarFile.absolutePath })
        assertEquals(listOf("beta"), secondPass.map { it.modId })
    }

    @Test
    fun listInstalledMods_reusesLargeOptionalModIndexForWorkshopSizedLibrary() {
        val roots = TestRoots.create("mod-manager-large-optional-index")
        val context = roots.context
        val libraryDir = RuntimePaths.optionalModsLibraryDir(context)
        val expectedIds = (1..260).map { index -> "large_mod_$index" }

        expectedIds.forEachIndexed { index, modId ->
            writeOptionalModJar(
                file = File(libraryDir, "LargeMod%03d.jar".format(index + 1)),
                modId = modId,
                name = "Large Mod ${index + 1}",
                lastModified = 20_000L + index
            )
        }

        val firstPass = ModManager.listInstalledMods(context).filterNot { it.required }
        assertEquals(expectedIds, firstPass.map { it.modId })

        val indexRoot = JSONObject(RuntimePaths.optionalModIndexFile(context).readText(StandardCharsets.UTF_8))
        assertEquals(260, indexRoot.getJSONArray("entries").length())

        val secondPass = ModManager.listInstalledMods(context).filterNot { it.required }
        assertEquals(expectedIds, secondPass.map { it.modId })
    }

    @Test
    fun resolveLaunchModIds_refreshesWhenUserReplacesJarInPlace() {
        val roots = TestRoots.create("mod-manager-launch-refresh")
        val context = roots.context
        installRequiredLaunchMods(context)
        val optionalJar = writeOptionalModJar(
            file = File(RuntimePaths.optionalModsLibraryDir(context), "SameName.jar"),
            modId = "alpha",
            name = "Alpha",
            description = "first",
            lastModified = 4_000L
        )
        RuntimePaths.stsRoot(context).mkdirs()
        RuntimePaths.enabledModsConfig(context).writeText(
            optionalJar.absolutePath,
            StandardCharsets.UTF_8
        )

        assertEquals(
            listOf("basemod", "stslib", "amethystruntimecompat", "amethystfloatingtools", "ramsaver", "alpha"),
            ModManager.resolveLaunchModIds(context)
        )

        writeOptionalModJar(
            file = optionalJar,
            modId = "beta",
            name = "Beta",
            description = "second replacement",
            lastModified = 9_000L
        )

        assertEquals(
            listOf("basemod", "stslib", "amethystruntimecompat", "amethystfloatingtools", "ramsaver", "beta"),
            ModManager.resolveLaunchModIds(context)
        )
    }

    @Test
    fun resolveLaunchModIds_sortsByPriorityAndPullsDependenciesEarlier() {
        val roots = TestRoots.create("mod-manager-priority-order")
        val context = roots.context
        installRequiredLaunchMods(context)
        val alphaJar = writeOptionalModJar(
            file = File(RuntimePaths.optionalModsLibraryDir(context), "Alpha.jar"),
            modId = "alpha",
            name = "Alpha",
            dependencies = listOf("beta"),
            lastModified = 10_000L
        )
        val betaJar = writeOptionalModJar(
            file = File(RuntimePaths.optionalModsLibraryDir(context), "Beta.jar"),
            modId = "beta",
            name = "Beta",
            lastModified = 11_000L
        )
        val gammaJar = writeOptionalModJar(
            file = File(RuntimePaths.optionalModsLibraryDir(context), "Gamma.jar"),
            modId = "gamma",
            name = "Gamma",
            lastModified = 12_000L
        )

        RuntimePaths.stsRoot(context).mkdirs()
        RuntimePaths.enabledModsConfig(context).writeText(
            listOf(alphaJar.absolutePath, betaJar.absolutePath, gammaJar.absolutePath).joinToString("\n"),
            StandardCharsets.UTF_8
        )
        RuntimePaths.priorityModsConfig(context).writeText(
            listOf("${gammaJar.absolutePath}\t2", alphaJar.absolutePath).joinToString("\n"),
            StandardCharsets.UTF_8
        )

        assertEquals(
            listOf("basemod", "stslib", "amethystruntimecompat", "amethystfloatingtools", "ramsaver", "beta", "alpha", "gamma"),
            ModManager.resolveLaunchModIds(context)
        )

        val optionalModsById = ModManager.listInstalledMods(context)
            .filterNot { it.required }
            .associateBy { it.modId }
        assertEquals(0, optionalModsById.getValue("alpha").explicitPriority)
        assertEquals(0, optionalModsById.getValue("alpha").effectivePriority)
        assertNull(optionalModsById.getValue("beta").explicitPriority)
        assertEquals(0, optionalModsById.getValue("beta").effectivePriority)
        assertEquals(2, optionalModsById.getValue("gamma").explicitPriority)
        assertEquals(2, optionalModsById.getValue("gamma").effectivePriority)
    }

    @Test
    fun resolveLaunchModIds_ignoresOptionalRamSaverWhenBundledRamSaverIsRequired() {
        val roots = TestRoots.create("mod-manager-skip-optional-ramsaver")
        val context = roots.context
        installRequiredLaunchMods(context)
        val optionalRamSaverJar = writeOptionalModJar(
            file = File(RuntimePaths.optionalModsLibraryDir(context), "OldRamSaver.jar"),
            modId = "ramsaver",
            name = "Ram Saver",
            lastModified = 13_000L
        )
        val alphaJar = writeOptionalModJar(
            file = File(RuntimePaths.optionalModsLibraryDir(context), "Alpha.jar"),
            modId = "alpha",
            name = "Alpha",
            lastModified = 14_000L
        )

        RuntimePaths.stsRoot(context).mkdirs()
        RuntimePaths.enabledModsConfig(context).writeText(
            listOf(optionalRamSaverJar.absolutePath, alphaJar.absolutePath).joinToString("\n"),
            StandardCharsets.UTF_8
        )

        assertEquals(
            listOf("basemod", "stslib", "amethystruntimecompat", "amethystfloatingtools", "ramsaver", "alpha"),
            ModManager.resolveLaunchModIds(context)
        )
    }

    @Test
    fun resolveLaunchModIds_excludesRamSaverWhenDisabled() {
        val roots = TestRoots.create("mod-manager-ramsaver-disabled")
        val context = roots.context
        installRequiredLaunchMods(context)
        LauncherConfig.setRamSaverEnabled(context, false)

        try {
            assertFalse(ModManager.isRamSaverEnabled(context))
            val ramSaver = ModManager.listInstalledMods(context)
                .single { it.modId == ModManager.MOD_ID_RAM_SAVER }
            assertTrue(ramSaver.installed)
            assertFalse(ramSaver.enabled)
            assertEquals(
                listOf("basemod", "stslib", "amethystruntimecompat", "amethystfloatingtools"),
                ModManager.resolveLaunchModIds(context)
            )
        } finally {
            LauncherConfig.setRamSaverEnabled(context, LauncherConfig.DEFAULT_RAM_SAVER_ENABLED)
        }
    }

    @Test
    fun resolveLaunchModIds_excludesFloatingToolsWhenSpecialKeyModeDoesNotUseBuiltInMod() {
        val roots = TestRoots.create("mod-manager-floating-tools-disabled")
        val context = roots.context
        installRequiredLaunchMods(context)
        LauncherConfig.saveSpecialKeyInputMode(context, SpecialKeyInputMode.LEGACY_FLOATING_WINDOW)

        assertEquals(
            listOf("basemod", "stslib", "amethystruntimecompat", "ramsaver"),
            ModManager.resolveLaunchModIds(context)
        )

        LauncherConfig.saveSpecialKeyInputMode(context, SpecialKeyInputMode.DISABLED)

        assertEquals(
            listOf("basemod", "stslib", "amethystruntimecompat", "ramsaver"),
            ModManager.resolveLaunchModIds(context)
        )
    }

    @Test
    fun frameProbe_matchesEffectiveDiagnosticsWithoutArthasPack() {
        val context = TestRoots.create("mod-manager-frame-probe-override").context
        installRequiredLaunchMods(context)
        writeOptionalModJar(
            file = RuntimePaths.importedAmethystFrameProbeJar(context),
            modId = ModManager.MOD_ID_AMETHYST_FRAME_PROBE,
            name = "Amethyst Frame Probe",
            lastModified = 9_000L
        )
        LauncherConfig.setGpuResourceDiagEnabled(context, false)

        val normal = ModManager.buildLaunchModSnapshot(context)
        assertFalse(normal.launchModIds.contains(ModManager.MOD_ID_AMETHYST_FRAME_PROBE))

        val diagnostic = ModManager.buildLaunchModSnapshot(context, true)
        assertTrue(diagnostic.launchModIds.contains(ModManager.MOD_ID_AMETHYST_FRAME_PROBE))
        assertTrue(diagnostic.launchModFiles.contains(RuntimePaths.importedAmethystFrameProbeJar(context)))
        assertTrue(ModManager.resolveLaunchModIds(context, true).contains(ModManager.MOD_ID_AMETHYST_FRAME_PROBE))

        LauncherConfig.setGpuResourceDiagEnabled(context, true)
        assertTrue(ModManager.buildLaunchModSnapshot(context).launchModIds.contains(ModManager.MOD_ID_AMETHYST_FRAME_PROBE))
        assertFalse(ModManager.buildLaunchModSnapshot(context, false).launchModIds.contains(ModManager.MOD_ID_AMETHYST_FRAME_PROBE))
    }

    @Test
    fun renameOptionalModByStoragePath_rebindsWorkshopMetadataAssociation() {
        val context = TestRoots.create("mod-manager-rename-rebinds-workshop").context
        val library = RuntimePaths.optionalModsLibraryDir(context)
        val originalJar = writeOptionalModJar(
            file = File(library, "OriginalWorkshop.jar"),
            modId = "workshoprenamemod",
            name = "Workshop Rename Mod",
            lastModified = 10_000L,
        )
        val store = io.stamethyst.backend.workshop.WorkshopMetadataStore(context)
        store.upsert(
            io.stamethyst.backend.workshop.WorkshopInstalledModRecord(
                appId = 646570u,
                publishedFileId = 777001uL,
                title = "Workshop Rename Mod",
                description = "desc",
                previewUrl = "",
                versionText = "100",
                updatedAtMillis = 100L,
                installedAtMillis = 100L,
                localJarPath = originalJar.absolutePath,
                localJarPaths = listOf(originalJar.absolutePath),
                cardState = io.stamethyst.backend.workshop.WorkshopModCardState.ImportedPatched,
            )
        )

        val renamedJar = ModManager.renameOptionalModByStoragePath(
            context = context,
            storagePath = originalJar.absolutePath,
            requestedFileName = "RenamedWorkshop.jar",
        )

        assertTrue(renamedJar.isFile)
        assertFalse(originalJar.exists())
        val updated = store.findByPublishedFileId(646570u, 777001uL)
        assertEquals(renamedJar.absolutePath, updated?.localJarPath)
        assertEquals(listOf(renamedJar.absolutePath), updated?.localJarPaths)
    }

    @Test
    fun normalizeWorkshopMatchPath_matchesLegacyInternalAndBackslashPaths() {
        val context = TestRoots.create("workshop-match-path-normalization").context
        val normalize = RuntimePaths.legacyStsPathNormalizer(context)
        val externalJar = File(RuntimePaths.optionalModsLibraryDir(context), "Sample.jar")
        val legacyJar = File(RuntimePaths.legacyInternalStsRoot(context), "mods_library/Sample.jar")

        assertEquals(
            externalJar.absolutePath.replace('\\', '/'),
            io.stamethyst.ui.main.normalizeWorkshopMatchPath(legacyJar.absolutePath, normalize),
        )
        assertEquals(
            externalJar.absolutePath.replace('\\', '/'),
            io.stamethyst.ui.main.normalizeWorkshopMatchPath(
                legacyJar.absolutePath.replace('/', '\\'),
                normalize,
            ),
        )
    }

    private fun installRequiredLaunchMods(context: Context) {
        LauncherConfig.setRamSaverEnabled(context, LauncherConfig.DEFAULT_RAM_SAVER_ENABLED)
        writeOptionalModJar(
            file = RuntimePaths.importedBaseModJar(context),
            modId = "basemod",
            name = "BaseMod",
            lastModified = 5_000L
        )
        writeOptionalModJar(
            file = RuntimePaths.importedStsLibJar(context),
            modId = "stslib",
            name = "StSLib",
            lastModified = 6_000L
        )
        writeOptionalModJar(
            file = RuntimePaths.importedAmethystRuntimeCompatJar(context),
            modId = "amethystruntimecompat",
            name = "Amethyst Runtime Compat",
            lastModified = 7_000L
        )
        writeOptionalModJar(
            file = RuntimePaths.importedAmethystFloatingToolsJar(context),
            modId = "amethystfloatingtools",
            name = "Amethyst Floating Tools",
            lastModified = 7_500L
        )
        writeOptionalModJar(
            file = RuntimePaths.importedRamSaverJar(context),
            modId = "ramsaver",
            name = "Ram Saver",
            lastModified = 8_000L
        )
    }

    private fun writeOptionalModJar(
        file: File,
        modId: String,
        name: String,
        version: String = "1.0.0",
        description: String = "desc",
        dependencies: List<String> = emptyList(),
        lastModified: Long
    ): File {
        file.parentFile?.mkdirs()
        ZipOutputStream(file.outputStream()).use { zipOutput ->
            zipOutput.putNextEntry(ZipEntry("ModTheSpire.json"))
            val manifest = JSONObject().apply {
                put("modid", modId)
                put("name", name)
                put("version", version)
                put("description", description)
                put("dependencies", JSONArray().apply {
                    dependencies.forEach(::put)
                })
            }
            zipOutput.write(manifest.toString().toByteArray(StandardCharsets.UTF_8))
            zipOutput.closeEntry()
        }
        file.setLastModified(lastModified)
        return file
    }

    private class TestRoots private constructor(
        val rootDir: File,
        val context: Context
    ) {
        companion object {
            fun create(prefix: String): TestRoots {
                val rootDir = Files.createTempDirectory(prefix).toFile()
                val filesDir = File(rootDir, "internal-files").apply { mkdirs() }
                val externalFilesDir = File(rootDir, "external-files").apply { mkdirs() }
                val prefs = LinkedHashMap<String, InMemorySharedPreferences>()
                @Suppress("DEPRECATION")
                val testResources = object : Resources(null, null, null) {
                    override fun getString(id: Int): String = "res-$id"
                    override fun getString(id: Int, vararg formatArgs: Any?): String = "res-$id ${formatArgs.joinToString()}"
                }
                return TestRoots(
                    rootDir = rootDir,
                    context = object : ContextWrapper(Application()) {
                        override fun getFilesDir(): File = filesDir

                        override fun getApplicationContext(): Context = this

                        override fun getResources(): Resources = testResources

                        override fun getExternalFilesDir(type: String?): File = externalFilesDir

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

        override fun getString(key: String, defValue: String?): String? =
            synchronized(values) { values[key] as? String ?: defValue }

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
            synchronized(values) { (values[key] as? Set<String>)?.toMutableSet() ?: defValues }

        override fun getInt(key: String, defValue: Int): Int =
            synchronized(values) { values[key] as? Int ?: defValue }

        override fun getLong(key: String, defValue: Long): Long =
            synchronized(values) { values[key] as? Long ?: defValue }

        override fun getFloat(key: String, defValue: Float): Float =
            synchronized(values) { values[key] as? Float ?: defValue }

        override fun getBoolean(key: String, defValue: Boolean): Boolean =
            synchronized(values) { values[key] as? Boolean ?: defValue }

        override fun contains(key: String): Boolean = synchronized(values) { values.containsKey(key) }

        override fun edit(): SharedPreferences.Editor = Editor()

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit

        private inner class Editor : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private val removals = LinkedHashSet<String>()
            private var clear = false

            override fun putString(key: String, value: String?): SharedPreferences.Editor =
                apply { pending[key] = value }

            override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor =
                apply { pending[key] = values?.toMutableSet() }

            override fun putInt(key: String, value: Int): SharedPreferences.Editor =
                apply { pending[key] = value }

            override fun putLong(key: String, value: Long): SharedPreferences.Editor =
                apply { pending[key] = value }

            override fun putFloat(key: String, value: Float): SharedPreferences.Editor =
                apply { pending[key] = value }

            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor =
                apply { pending[key] = value }

            override fun remove(key: String): SharedPreferences.Editor = apply { removals += key }

            override fun clear(): SharedPreferences.Editor = apply { clear = true }

            override fun commit(): Boolean {
                synchronized(values) {
                    if (clear) values.clear()
                    removals.forEach(values::remove)
                    pending.forEach { (key, value) ->
                        if (value == null) values.remove(key) else values[key] = value
                    }
                }
                return true
            }

            override fun apply() {
                commit()
            }
        }
    }
}

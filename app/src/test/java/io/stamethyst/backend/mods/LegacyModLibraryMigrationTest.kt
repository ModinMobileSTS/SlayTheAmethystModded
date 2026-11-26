package io.stamethyst.backend.mods

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE

class LegacyModLibraryMigrationTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun publishesWholeBatchAtOnceAndKeepsFileIdentity() {
        val library = temp.newFolder("legacy")
        val packages = temp.newFolder("installed")
        val first = File(library, "猎宝.jar").apply { writeText("first"); setLastModified(123456000L) }
        val second = File(library, "Second.jar").apply { writeText("second") }
        val firstInode = Files.getAttribute(first.toPath(), "unix:ino")
        val firstTimestamp = first.lastModified()
        val workshop = InstalledModPackages.WorkshopSource(646570u, 123uL, "Workshop title", emptyList(), 1234L)
        val transaction = LegacyModLibraryMigration.Transaction(library, packages) { source, target ->
            assertTrue("No part of the batch is visible before the commit", InstalledModPackages.list(packages).isEmpty())
            rename(source, target)
        }
        var pathMap = emptyMap<String, String>()
        transaction.execute(listOf(
            LegacyModLibraryMigration.Candidate(first, workshop),
            LegacyModLibraryMigration.Candidate(second),
        )) { pathMap = it }

        assertEquals(setOf(first.absolutePath, second.absolutePath), pathMap.keys)
        assertTrue(library.listFiles().orEmpty().isEmpty())
        val installed = InstalledModPackages.list(packages)
        assertEquals(2, installed.size)
        val newFirst = File(pathMap.getValue(first.absolutePath))
        assertEquals(firstInode, Files.getAttribute(newFirst.toPath(), "unix:ino"))
        assertEquals(firstTimestamp, newFirst.lastModified())
        assertEquals("first", newFirst.readText())
        assertEquals(workshop, installed.single { newFirst in it.jars }.workshop)
        transaction.recover { error("Already committed metadata should not be rewritten") }
    }

    @Test
    fun failedMoveRollsTheEntireBatchBack() {
        val library = temp.newFolder("legacy")
        val packages = temp.newFolder("installed")
        val first = File(library, "First.jar").apply { writeText("first") }
        val second = File(library, "Second.jar").apply { writeText("second") }
        val transaction = LegacyModLibraryMigration.Transaction(library, packages) { source, target ->
            if (source == second) throw IOException("Simulated file system failure")
            rename(source, target)
        }
        assertThrows(IOException::class.java) {
            transaction.execute(listOf(first, second).map { LegacyModLibraryMigration.Candidate(it) }) {
                error("Failed migration must not update metadata")
            }
        }
        assertEquals("first", first.readText())
        assertEquals("second", second.readText())
        assertTrue(InstalledModPackages.list(packages).isEmpty())
        transaction.recover { error("Nothing to recover") }
    }

    @Test
    fun recoversProcessDeathBeforePublishAndAfterPublish() {
        val library = temp.newFolder("legacy")
        val packages = temp.newFolder("installed")
        val jar = File(library, "Existing.jar").apply { writeText("unchanged") }
        val candidates = listOf(LegacyModLibraryMigration.Candidate(jar))
        val before = LegacyModLibraryMigration.Transaction(library, packages) { source, target ->
            if (source.isDirectory) throw SimulatedTermination()
            rename(source, target)
        }
        assertThrows(SimulatedTermination::class.java) { before.execute(candidates) { error("Not published") } }
        assertTrue(InstalledModPackages.list(packages).isEmpty())
        assertFalse(jar.exists())
        val restarted = LegacyModLibraryMigration.Transaction(library, packages)
        restarted.recover { error("Not published") }
        assertEquals("unchanged", jar.readText())

        assertThrows(SimulatedTermination::class.java) { restarted.execute(candidates) { throw SimulatedTermination() } }
        assertFalse(jar.exists())
        val destination = InstalledModPackages.list(packages).single().jars.single()
        val interruptedMetadata = LegacyModLibraryMigration.Transaction(library, packages)
        interruptedMetadata.recover { assertEquals(mapOf(jar.absolutePath to destination.absolutePath), it) }
        interruptedMetadata.recover { error("Nothing left to recover") }
        assertEquals("unchanged", destination.readText())
    }

    @Test
    fun steamLayoutJournalRollsBackPublishedDirectoryWhenBatchIsInterrupted() {
        val root = temp.newFolder("storage")
        val legacy = File(root, "sts/mods_library/Legacy.jar").apply { parentFile?.mkdirs(); writeText("patched") }
        val raw = File(root, "workshop/646570/123/images/skin.png").apply { parentFile?.mkdirs(); writeText("sidecar") }
        val stage = File(root, "sts/.staged")
        val stagingTree = File(stage, "payload")
        val dest = File(root, "sts/steamapps/workshop/content/646570/123")
        val stagedJar = File(stagingTree, "nested/Original.jar")
        val stagedAsset = File(stagingTree, "images/skin.png")
        val batch = ModStorageMoveJournal.Batch(
            listOf(legacy to stagedJar, raw to stagedAsset, stagingTree to dest),
            mapOf(legacy.absolutePath to File(dest, "nested/Original.jar").absolutePath),
            listOf(stage), listOf(stage),
        )
        val journal = ModStorageMoveJournal(root) { from, to ->
            rename(from, to)
            if (to == dest) throw SimulatedTermination()
        }
        assertThrows(SimulatedTermination::class.java) {
            journal.execute(batch, prepare = {
                stagedJar.parentFile?.mkdirs()
                stagedAsset.parentFile?.mkdirs()
                dest.parentFile?.mkdirs()
            }) { error("Batch must not be committed") }
        }
        assertTrue(dest.isDirectory)
        ModStorageMoveJournal(root).recover { error("Recovery must roll back") }
        assertFalse(dest.exists())
        assertFalse(stage.exists())
        assertEquals("patched", legacy.readText())
        assertEquals("sidecar", raw.readText())
    }

    private fun rename(source: File, target: File) {
        Files.move(source.toPath(), target.toPath(), ATOMIC_MOVE)
    }

    @Test
    fun updateOverExistingDestinationCanRecoverEvenIfRecoveryIsInterrupted() {
        val root = temp.newFolder("replacement")
        val stage = File(root, "stage").apply { mkdir() }
        val old = File(root, "active.jar").apply { writeText("old") }
        val fresh = File(stage, "fresh.jar").apply { writeText("fresh") }
        val backup = File(stage, "backup.jar")
        val batch = ModStorageMoveJournal.Batch(listOf(old to backup, fresh to old), emptyMap(),
            removeOnAbort = listOf(stage), removeOnCommit = listOf(stage))
        val initial = ModStorageMoveJournal(root) { from, to ->
            rename(from, to)
            if (from == fresh) throw SimulatedTermination()
        }
        assertThrows(SimulatedTermination::class.java) { initial.execute(batch) { error("Not committed") } }
        assertEquals("fresh", old.readText())
        val recovery = ModStorageMoveJournal(root) { from, to ->
            rename(from, to)
            if (from == backup) throw SimulatedTermination()
        }
        assertThrows(SimulatedTermination::class.java) { recovery.recover { error("Not committed") } }
        ModStorageMoveJournal(root).recover { error("Not committed") }
        assertEquals("old", old.readText())
        assertFalse(stage.exists())
    }

    @Test
    fun committedInstallReplaysMetadataBeforeRemovingStaging() {
        val root = temp.newFolder("committed")
        val stage = File(root, "stage").apply { mkdir() }
        val record = File(stage, "record.json").apply { writeText("metadata") }
        val source = File(stage, "new.jar").apply { writeText("new") }
        val target = File(root, "installed.jar")
        val batch = ModStorageMoveJournal.Batch(listOf(source to target), emptyMap(), listOf(stage), listOf(stage), record)
        val journal = ModStorageMoveJournal(root)
        assertThrows(SimulatedTermination::class.java) {
            journal.execute(batch, finishInstall = { throw SimulatedTermination() }) {}
        }
        assertTrue(journal.ownsStage(stage))
        var replayed = false
        journal.recover(finishInstall = { replayed = it.readText() == "metadata" }) {}
        assertTrue(replayed)
        assertFalse(stage.exists())
        assertEquals("new", target.readText())
    }

    private class SimulatedTermination : Error()
}

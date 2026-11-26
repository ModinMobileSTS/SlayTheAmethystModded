package io.stamethyst.backend.mods

import io.stamethyst.backend.mods.importing.LocalModArchive
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class InstalledModPackagesTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun abortingAStagedUpdateLeavesOldTreeVisible() {
        val root = temp.newFolder()
        val input = temp.newFolder()
        val old = File(input, "old.bin").apply { writeText("old") }
        val payload = File(input, "nested/old.bin").also { old.copyTo(it) }
        val installed = InstalledModPackages.begin(root).use {
            it.copyTree(input)
            it.publish()
        }
        InstalledModPackages.begin(root).use {
            it.copyTree(input)
            assertThrows(IOException::class.java) { it.putJar("../escape.jar", payload) }
            assertEquals(listOf(installed), InstalledModPackages.list(root))
        }
        assertEquals("old", File(installed.content, "nested/old.bin").readText())
        assertEquals(listOf(installed), InstalledModPackages.list(root))
    }

    @Test
    fun zipExtractionPreservesCaseAndNestingAndRejectsPathsOutsideRoot() {
        val root = temp.newFolder()
        val zip = temp.newFile()
        fun writeArchive(vararg files: Pair<String, ByteArray>) {
            ZipOutputStream(zip.outputStream()).use { out ->
                for ((path, bytes) in files) {
                    out.putNextEntry(ZipEntry(path))
                    out.write(bytes)
                    out.closeEntry()
                }
            }
        }
        val jarBytes = java.io.ByteArrayOutputStream().also { bytes ->
            ZipOutputStream(bytes).use { out ->
                out.putNextEntry(ZipEntry("ModTheSpire.json"))
                out.write("""{"modid":"archive-example","name":"Archive example"}""".toByteArray())
                out.closeEntry()
            }
        }.toByteArray()
        writeArchive("Bundle/Code.jar" to jarBytes, "Bundle/Artwork/card.png" to byteArrayOf(7))
        assertEquals(listOf(File(root, "Bundle/Code.jar")), LocalModArchive.extract(zip, root))
        assertArrayEquals(byteArrayOf(7), File(root, "Bundle/Artwork/card.png").readBytes())
        writeArchive("../outside" to byteArrayOf(7))
        assertThrows(IOException::class.java) { LocalModArchive.extract(zip, root) }
        assertFalse(File(root.parentFile, "outside").exists())
    }

    @Test
    fun workshopInstallUsesSteamWorkshopLayoutAndReplacesAtomically() {
        val stsRoot = temp.newFolder("sts")
        val packagesRoot = File(stsRoot, "mod_packages")
        val steamRoot = File(stsRoot, "steamapps/workshop/content")
        val sourceV1 = temp.newFolder("v1")
        val jarV1 = File(sourceV1, "ModV1.jar").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        File(sourceV1, "assets/skin.png").apply {
            parentFile!!.mkdirs()
            writeText("v1-asset")
        }
        File(sourceV1, "empty-dir").mkdirs()

        val workshopV1 = InstalledModPackages.WorkshopSource(646570u, 1605833019uL, "Sample Mod", listOf("Mod"), 1000L)
        val installedV1 = InstalledModPackages.begin(packagesRoot, workshopV1, steamRoot).use { stage ->
            stage.copyTree(sourceV1) { it != "ModV1.jar" }
            stage.putJar("ModV1.jar", jarV1)
            stage.publish()
        }

        val expectedContent = File(steamRoot, "646570/1605833019")
        val expectedRecord = File(packagesRoot, "steam-layout/646570/1605833019")
        assertEquals(expectedContent, installedV1.content)
        assertEquals(expectedRecord, installedV1.directory)
        assertEquals(listOf(File(expectedContent, "ModV1.jar")), installedV1.jars)
        assertTrue(File(expectedContent, "assets/skin.png").isFile)
        assertTrue(File(expectedContent, "empty-dir").isDirectory)
        assertFalse(File(expectedContent, "package.json").exists())
        assertTrue(File(expectedRecord, "package.json").isFile)
        assertEquals(setOf("ModV1.jar", "assets/", "assets/skin.png", "empty-dir/"), installedV1.payloadEntries)

        // Aborting a staged update leaves v1 intact at steamapps/workshop/content/646570/1605833019.
        val sourceV2 = temp.newFolder("v2")
        val jarV2 = File(sourceV2, "ModV2.jar").apply { writeBytes(byteArrayOf(4, 5, 6)) }
        InstalledModPackages.begin(packagesRoot, workshopV1.copy(updatedAt = 2000L), steamRoot).use { stage ->
            assertThrows(IOException::class.java) { stage.putJar("../escape.jar", jarV2) }
        }
        assertTrue(File(expectedContent, "ModV1.jar").isFile)
        assertEquals("v1-asset", File(expectedContent, "assets/skin.png").readText())

        // Publishing v2 replaces v1 cleanly without leaving stale files.
        val installedV2 = InstalledModPackages.begin(packagesRoot, workshopV1.copy(updatedAt = 2000L), steamRoot).use { stage ->
            stage.putJar("ModV2.jar", jarV2)
            stage.publish()
        }
        assertEquals(expectedContent, installedV2.content)
        assertEquals(listOf(File(expectedContent, "ModV2.jar")), installedV2.jars)
        assertFalse(File(expectedContent, "ModV1.jar").exists())
        assertFalse(File(expectedContent, "assets/skin.png").exists())
        assertTrue(File(expectedContent, "ModV2.jar").isFile)
        assertEquals(setOf("ModV2.jar"), installedV2.payloadEntries)
    }
}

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
}

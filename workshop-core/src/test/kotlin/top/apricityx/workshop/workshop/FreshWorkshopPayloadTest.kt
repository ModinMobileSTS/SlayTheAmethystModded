package top.apricityx.workshop.workshop

import java.io.File
import java.security.MessageDigest
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FreshWorkshopPayloadTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun writesSharedChunksToEveryOffsetAndKeepsBothKindsOfDirectories() = runBlocking {
        val root = temp.newFolder()
        val a = byteArrayOf(3, 7)
        val b = byteArrayOf(21, 42, 9)
        val first = chunk(1, 0, a)
        val second = chunk(2, 2, b)
        val repeated = first.copy(offset = 5)
        val payload = FreshWorkshopPayload(root, manifest(
            entry("Nested", 0),
            entry("Empty/", 0, flags = DEPOT_FILE_FLAG_DIRECTORY),
            entry("Nested/Case.jar", 7, listOf(repeated, second, first), a + b + a),
            entry("Other.bin", 2, listOf(first), a),
            entry("0.txt", 0, bytes = ByteArray(0)),
        ))
        payload.prepare()
        assertEquals(listOf("Nested", "Empty"), payload.directories)
        assertEquals(2, payload.chunks.size)
        assertEquals(9, payload.payloadBytes)
        // A later range may arrive before the first range.
        assertEquals(3, payload.write(second, b))
        assertEquals(6, payload.write(first, a))
        val verified = mutableListOf<String>()
        payload.verify({}, { verified.add(it.relativePath) })
        assertEquals(listOf("Nested/Case.jar", "Other.bin", "0.txt"), verified)
        assertTrue(File(root, "Empty").isDirectory)
        assertArrayEquals(a + b + a, File(root, "Nested/Case.jar").readBytes())
        assertArrayEquals(a, File(root, "Other.bin").readBytes())
    }

    @Test fun refusesGapsOverlapsAndNonemptyStaging() {
        val root = temp.newFolder()
        val contents = byteArrayOf(5, 2)
        val head = chunk(1, 0, contents)
        val tail = chunk(2, 3, contents)
        assertThrows(WorkshopDownloadException::class.java) {
            FreshWorkshopPayload(root, manifest(entry("Gap.jar", 5, listOf(head, tail))))
        }
        assertThrows(WorkshopDownloadException::class.java) {
            FreshWorkshopPayload(root, manifest(entry("Overlap.jar", 3, listOf(head, tail.copy(offset = 1)))))
        }
        assertEquals(emptyList<String>(), root.list()?.toList())
        val existing = File(root, "Existing.jar").apply { writeBytes(contents) }
        assertThrows(WorkshopDownloadException::class.java) {
            FreshWorkshopPayload(root, manifest(entry("Existing.jar", 2, listOf(head)))).prepare()
        }
        assertArrayEquals(contents, existing.readBytes())
    }

    @Test fun aCorruptedPayloadDoesNotEmitFileCompletion() = runBlocking {
        val root = temp.newFolder()
        val bytes = byteArrayOf(3, 7)
        val range = chunk(1, 0, bytes)
        val payload = FreshWorkshopPayload(root, manifest(entry("Broken.jar", 2, listOf(range), bytes)))
        payload.prepare()
        payload.write(range, bytes)
        File(root, "Broken.jar").writeBytes(byteArrayOf(7, 7))
        val verified = mutableListOf<String>()
        val failure = runCatching { payload.verify({}, { verified.add(it.relativePath) }) }.exceptionOrNull()
        assertTrue(failure is WorkshopDownloadException)
        assertTrue(verified.isEmpty())
    }

    private fun manifest(vararg files: ManifestFile) =
        DepotManifest(646570u, 1uL, Instant.EPOCH, 0u, false, files.toList())

    private fun entry(
        path: String,
        size: Long,
        chunks: List<ManifestChunk> = emptyList(),
        bytes: ByteArray? = null,
        flags: UInt = 0u,
    ) = ManifestFile(path, size, flags, bytes?.let { MessageDigest.getInstance("SHA-1").digest(it) } ?: ByteArray(0), null, chunks)

    private fun chunk(id: Int, offset: Long, bytes: ByteArray) =
        ManifestChunk(ByteArray(20) { id.toByte() }, steamAdler32(bytes), offset, bytes.size, bytes.size)
}

package top.apricityx.workshop.workshop

import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption.WRITE
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A write plan for an empty, unpublished tree. Parallel workers write disjoint file ranges. */
internal class FreshWorkshopPayload(
    private val root: File,
    manifest: DepotManifest,
) {
    private data class Destination(val file: File, val offset: Long)
    private data class Transfer(val chunk: ManifestChunk, val destinations: MutableList<Destination>)

    private val transfers = linkedMapOf<String, Transfer>()
    private val files = mutableListOf<Pair<ManifestFile, File>>()
    private val dirs = mutableListOf<String>()
    val directories: List<String> get() = dirs
    val chunks: List<ManifestChunk> get() = transfers.values.map(Transfer::chunk)
    val fileCount: Int get() = files.size
    val payloadBytes: Long get() = files.sumOf { it.first.size }

    init {
        check(!manifest.filenamesEncrypted)
        val paths = manifest.files.map { entry ->
            val path = entry.path.trimEnd('/')
            if (path.split('/').any { it.isEmpty() || it == "." || it == ".." } ||
                path.any { it == '\\' || it.isISOControl() } || !entry.linkTarget.isNullOrBlank()) {
                throw WorkshopDownloadException("Invalid path in Workshop manifest: ${entry.path}")
            }
            path
        }
        if (paths.toSet().size != paths.size) throw WorkshopDownloadException("Duplicate Workshop manifest path")
        val parentPaths = hashSetOf<String>()
        for (path in paths) {
            var slash = path.indexOf('/')
            while (slash >= 0) {
                parentPaths.add(path.substring(0, slash))
                slash = path.indexOf('/', slash + 1)
            }
        }
        manifest.files.zip(paths).forEach { (entry, path) ->
            if (entry.flags and DEPOT_FILE_FLAG_DIRECTORY != 0u || path in parentPaths) {
                if (entry.chunks.isNotEmpty()) throw WorkshopDownloadException("Workshop directory has file data: $path")
                dirs.add(path)
            } else {
                if (path != entry.path) throw WorkshopDownloadException("Workshop file path ends in a separator: ${entry.path}")
                val output = File(root, path)
                var end = 0L
                for (chunk in entry.chunks.sortedBy(ManifestChunk::offset)) {
                    val size = chunk.uncompressedLength.toLong()
                    if (chunk.offset != end || size <= 0 || size > entry.size - end) {
                        throw WorkshopDownloadException("Invalid Workshop chunk ranges for $path")
                    }
                    end += size
                    val transfer = transfers.getOrPut(chunk.idHex) { Transfer(chunk, mutableListOf()) }
                    if (chunk.checksum != transfer.chunk.checksum ||
                        chunk.uncompressedLength != transfer.chunk.uncompressedLength ||
                        chunk.compressedLength != transfer.chunk.compressedLength) {
                        throw WorkshopDownloadException("Inconsistent Workshop chunk metadata")
                    }
                    transfer.destinations.add(Destination(output, chunk.offset))
                }
                if (end != entry.size) throw WorkshopDownloadException("Incomplete Workshop chunk coverage for $path")
                files.add(entry to output)
            }
        }
    }

    fun prepare() {
        if (!Files.isDirectory(root.toPath(), NOFOLLOW_LINKS) || Files.newDirectoryStream(root.toPath()).use { it.iterator().hasNext() }) {
            throw WorkshopDownloadException("Direct Workshop writes require an empty payload directory")
        }
        dirs.forEach { Files.createDirectories(File(root, it).toPath()) }
        files.forEach { (_, file) ->
            Files.createDirectories(file.parentFile!!.toPath())
            Files.createFile(file.toPath())
        }
    }

    suspend fun write(chunk: ManifestChunk, bytes: ByteArray): Long {
        check(bytes.size == chunk.uncompressedLength)
        var written = 0L
        for ((file, offset) in transfers.getValue(chunk.idHex).destinations) {
            currentCoroutineContext().ensureActive()
            FileChannel.open(file.toPath(), WRITE, NOFOLLOW_LINKS).use { channel ->
                val buffer = ByteBuffer.wrap(bytes)
                var position = offset
                while (buffer.hasRemaining()) {
                    currentCoroutineContext().ensureActive()
                    val count = channel.write(buffer, position)
                    if (count <= 0) throw WorkshopDownloadException("Could not write Workshop chunk at $position")
                    position += count
                    written += count
                }
            }
        }
        return written
    }

    suspend fun verify(
        log: suspend (String) -> Unit,
        verified: suspend (DownloadedFileInfo) -> Unit,
    ) {
        for ((entry, file) in files) {
            currentCoroutineContext().ensureActive()
            if (file.length() != entry.size) throw WorkshopDownloadException("Incomplete Workshop file: ${entry.path}")
            verifyAssembledWorkshopFile(file, entry, log)
            verified(DownloadedFileInfo(entry.path, entry.size, file.lastModified()))
        }
    }
}

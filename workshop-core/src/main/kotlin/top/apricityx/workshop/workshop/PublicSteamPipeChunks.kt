package top.apricityx.workshop.workshop

import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** Only Steam's explicit Public visibility for the resolved item can opt in. */
internal fun ResolvedWorkshopItem.UgcManifestItem.isExplicitlyPublicFor(request: WorkshopDownloadRequest): Boolean {
    val envelope = runCatching { Json.parseToJsonElement(metadataJson) }.getOrNull() as? JsonObject ?: return false
    val response = envelope["response"] as? JsonObject ?: return false
    val details = (response["publishedfiledetails"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return false
    return (details["visibility"] as? JsonPrimitive)?.let { !it.isString && it.intOrNull == 0 } == true &&
        (details["result"] as? JsonPrimitive)?.intOrNull == 1 &&
        (details["publishedfileid"] as? JsonPrimitive)?.content?.toULongOrNull() == request.publishedFileId &&
        (details["consumer_app_id"] as? JsonPrimitive)?.content?.toUIntOrNull() == request.appId &&
        (details["hcontent_file"] as? JsonPrimitive)?.content?.toULongOrNull() == manifestId
}

/** For direct writes of explicitly public UGC with whole-file hashes. CDN auth is unchanged. */
internal class PublicSteamPipeChunks(private val requestDepotKey: suspend () -> ByteArray) {
    private val keyLock = Mutex()
    private var keyResult: Result<ByteArray>? = null
    private val keylessChunks = ConcurrentHashMap.newKeySet<String>()
    val hasKeylessChunks: Boolean get() = keylessChunks.isNotEmpty()

    suspend fun process(raw: ByteArray, chunk: ManifestChunk): ByteArray {
        currentCoroutineContext().ensureActive()
        val plaintext = try {
            ChunkProcessor.process(raw, chunk)
        } catch (error: Exception) {
            if (error is CancellationException || error is InterruptedException) throw error
            null
        }
        if (plaintext != null) {
            keylessChunks.add(chunk.idHex)
            return plaintext
        }
        val key = keyLock.withLock {
            currentCoroutineContext().ensureActive()
            val result = keyResult ?: runCatching { requestDepotKey() }.also {
                currentCoroutineContext().ensureActive()
                val failure = it.exceptionOrNull()
                if (failure is CancellationException || failure is InterruptedException) throw failure
                keyResult = it
            }
            result.getOrThrow()
        }
        // The same response is processed using Steam's authorized key; no extra CDN request.
        return ChunkProcessor.process(raw, chunk, key)
    }

    suspend fun verify(
        root: File,
        manifest: DepotManifest,
        directories: List<String>,
        log: suspend (String) -> Unit,
        verified: suspend (DownloadedFileInfo) -> Unit,
    ) {
        // The direct write plan has already validated this exact tree and its chunk coverage.
        val directoryPaths = directories.toHashSet()
        for (entry in manifest.files) {
            if (entry.path.trimEnd('/') in directoryPaths) continue
            currentCoroutineContext().ensureActive()
            val file = File(root, entry.path)
            if (file.length() != entry.size) throw WorkshopDownloadException("Incomplete Workshop file: ${entry.path}")
            if (entry.chunks.any { it.idHex in keylessChunks }) {
                // The regular verifier may accept a SHA-1 mismatch based on chunk Adler32
                // alone. Do not do that for chunks newly accepted without a depot key.
                if (entry.shaContent.size != 20 ||
                    WorkshopFileIntegrityVerifier.assess(file, entry) != AssembledFileValidation.Verified
                ) {
                    throw WorkshopDownloadException("Whole-file checksum mismatch for public Workshop file ${entry.path}")
                }
            } else {
                verifyAssembledWorkshopFile(file, entry, log)
            }
            verified(DownloadedFileInfo(entry.path, entry.size, file.lastModified()))
        }
    }
}

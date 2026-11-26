package top.apricityx.workshop.workshop

import com.google.protobuf.ByteString
import com.google.protobuf.MessageLite
import com.google.protobuf.Parser
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.apricityx.workshop.steam.proto.CContentServerDirectory_GetManifestRequestCode_Response
import top.apricityx.workshop.steam.proto.CContentServerDirectory_GetServersForSteamPipe_Response
import top.apricityx.workshop.steam.proto.CContentServerDirectory_ServerInfo
import top.apricityx.workshop.steam.proto.ContentManifestMetadata
import top.apricityx.workshop.steam.proto.ContentManifestPayload
import top.apricityx.workshop.steam.protocol.CmServer
import top.apricityx.workshop.steam.protocol.SessionContext
import top.apricityx.workshop.steam.protocol.SteamAccountSession
import top.apricityx.workshop.steam.protocol.SteamAppProductInfo
import top.apricityx.workshop.steam.protocol.SteamCmSession
import top.apricityx.workshop.steam.protocol.SteamDirectoryClient
import top.apricityx.workshop.steam.protocol.SteamProtocolException

class UgcSteamPipeStartupTest {
    @Test(timeout = 10_000)
    fun firstChunkAB_publicMigrationDoesNotWaitForKeyAndOverlapsMetadata() = runBlocking {
        val codeGate = CompletableDeferred<Unit>()
        val serversGate = CompletableDeferred<Unit>()
        val keyGate = CompletableDeferred<Unit>()
        withFixture(
            FixtureSession(
                loadCode = { codeGate.await() },
                loadServers = { serversGate.await() },
                loadKey = { keyGate.await(); throw SteamProtocolException("Fixture key denied for public plaintext") },
            ),
        ) { normal ->
            // Same plaintext fixture: ordinary download still waits for its eager key request.
            val download = async { normal.download(direct = false) }
            normal.session.codeStarted.await()
            assertFalse(normal.session.serversStarted.isCompleted)
            codeGate.complete(Unit)
            normal.session.serversStarted.await()
            assertFalse(normal.session.keyStarted.isCompleted)
            serversGate.complete(Unit)
            normal.session.keyStarted.await()
            assertFalse(normal.firstChunk.isCompleted)
            keyGate.complete(Unit)
            normal.firstChunk.await()
            download.await()
            assertEquals(1, normal.session.keyRequests.get())
            assertArrayEquals(expectedFile, normal.file.readBytes())
        }

        val metadataGate = CompletableDeferred<Unit>()
        withFixture(
            FixtureSession(
                loadCode = { metadataGate.await() },
                loadServers = { metadataGate.await() },
                loadKey = { error("A verified public plaintext item must not request a key") },
            ),
        ) { fast ->
            val download = async { fast.download() }
            withTimeout(2_000) {
                fast.session.codeStarted.await()
                fast.session.serversStarted.await()
            }
            assertFalse(fast.firstChunk.isCompleted)
            metadataGate.complete(Unit)
            fast.firstChunk.await()
            download.await()
            assertEquals(0, fast.session.keyRequests.get())
            assertArrayEquals(expectedFile, fast.file.readBytes())
            assertEquals(1, fast.completed.get())
        }
    }

    @Test(timeout = 10_000)
    fun onlyExplicitlyPublicWithFullHashCanUseTheKeylessPath() = runBlocking {
        for ((visibility, hash) in listOf(null to true, 2 to true, 0 to false)) {
            withFixture(
                FixtureSession(loadKey = { throw SteamProtocolException("Fixture key denied") }),
                visibility = visibility,
                includeFileHash = hash,
            ) { fixture ->
                fixture.download()
                assertEquals(1, fixture.session.keyRequests.get())
                assertArrayEquals(expectedFile, fixture.file.readBytes())
            }
        }
    }

    @Test(timeout = 10_000)
    fun plainFilenamesDoNotImplyPlainChunks_andWorkersShareOneKeyRequest() = runBlocking {
        val releaseKey = CompletableDeferred<Unit>()
        withFixture(
            FixtureSession(loadKey = { releaseKey.await(); TEST_KEY }),
            encryptedChunks = true,
        ) { fixture ->
            val download = async { fixture.download() }
            fixture.session.keyStarted.await()
            fixture.allChunks.await()
            releaseKey.complete(Unit)
            download.await()
            assertEquals(1, fixture.session.keyRequests.get())
            assertEquals(parts.size, fixture.chunkRequests.get()) // Reprocess the same responses.
            assertArrayEquals(expectedFile, fixture.file.readBytes())
        }
    }

    @Test(timeout = 10_000)
    fun encryptedFilenamesRequireTheSameAuthorizedKeyBeforeChunkFetch() = runBlocking {
        val releaseKey = CompletableDeferred<Unit>()
        withFixture(
            FixtureSession(loadKey = { releaseKey.await(); TEST_KEY }),
            encryptedName = true,
            encryptedChunks = true,
        ) { fixture ->
            val download = async { fixture.download() }
            fixture.session.keyStarted.await()
            assertFalse(fixture.firstChunk.isCompleted)
            releaseKey.complete(Unit)
            download.await()
            assertEquals(1, fixture.session.keyRequests.get())
            assertArrayEquals(expectedFile, fixture.file.readBytes())
        }
    }

    @Test(timeout = 10_000)
    fun plaintextNeedsTheWholeFileHashEvenWhenEveryAdlerMatches() = runBlocking {
        withFixture(FixtureSession(), wrongFileHash = true) { fixture ->
            val failure = runCatching { fixture.download() }.exceptionOrNull()
            assertTrue(failure is WorkshopDownloadException)
            assertTrue(failure?.message.orEmpty().contains("Whole-file checksum mismatch"))
            assertEquals(0, fixture.session.keyRequests.get())
            assertEquals(0, fixture.completed.get())
        }
    }

    @Test(timeout = 10_000)
    fun wrongManifestVersionIsNeverUsed() = runBlocking {
        withFixture(FixtureSession(), wrongManifestVersion = true) { fixture ->
            val failure = runCatching { fixture.download() }.exceptionOrNull()
            assertTrue(failure is WorkshopDownloadException)
            assertTrue(generateSequence(failure) { it.cause }.any { it.message == "Unexpected Workshop manifest identity" })
            assertEquals(0, fixture.session.keyRequests.get())
            assertEquals(0, fixture.chunkRequests.get())
        }
    }

    @Test(timeout = 10_000)
    fun keyFailureRemainsAFailureAcrossChunkRetries() = runBlocking {
        val denied = SteamProtocolException("Fixture depot key denied")
        withFixture(FixtureSession(loadKey = { throw denied }), encryptedChunks = true) { fixture ->
            val failure = runCatching { fixture.download() }.exceptionOrNull()
            assertTrue(failure is WorkshopDownloadException)
            assertTrue(generateSequence(failure) { it.cause }.any { it === denied })
            assertEquals(1, fixture.session.keyRequests.get())
            assertEquals(0, fixture.completed.get())
        }
    }

    @Test(timeout = 10_000)
    fun rateLimitedKeyStopsChunkRetries() = runBlocking {
        val limited = SteamProtocolException("Steam depot key request failed for depot=111 app=222 with EResult=84")
        withFixture(FixtureSession(loadKey = { throw limited }), encryptedChunks = true) { fixture ->
            val failure = runCatching { fixture.download() }.exceptionOrNull()
            assertTrue(failure is WorkshopSteamRateLimitedException)
            assertTrue(generateSequence(failure) { it.cause }.any { it === limited })
            assertEquals(1, fixture.session.keyRequests.get())
            assertTrue(fixture.chunkRequests.get() <= parts.size)
            assertEquals(0, fixture.completed.get())
        }
    }

    @Test(timeout = 10_000)
    fun externalCancellationInterruptsKeyWaitAndClosesSession() = runBlocking {
        val keyWaitFinished = CompletableDeferred<Unit>()
        val session = FixtureSession(loadKey = {
            try {
                awaitCancellation()
            } finally {
                keyWaitFinished.complete(Unit)
            }
        })
        withFixture(session, encryptedChunks = true) { fixture ->
            val download = async { fixture.download() }
            session.keyStarted.await()
            download.cancelAndJoin()
            assertTrue(runCatching { download.await() }.exceptionOrNull() is CancellationException)
            assertTrue(keyWaitFinished.isCompleted)
            assertTrue(session.closed.isCompleted)
            assertEquals(1, session.keyRequests.get())
            assertEquals(0, fixture.completed.get())
        }
    }

    private suspend fun withFixture(
        session: FixtureSession,
        visibility: Int? = 0,
        encryptedName: Boolean = false,
        encryptedChunks: Boolean = false,
        includeFileHash: Boolean = true,
        wrongFileHash: Boolean = false,
        wrongManifestVersion: Boolean = false,
        block: suspend (Fixture) -> Unit,
    ) {
        val repository = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        val temp = File(repository, "agent-tmp/mod-library-migration/perf-124/startup").apply { mkdirs() }
        val root = Files.createTempDirectory(temp.toPath(), "ugc-mock-").toFile()
        try {
            block(Fixture(root, session, visibility, encryptedName, encryptedChunks, includeFileHash, wrongFileHash, wrongManifestVersion))
        } finally {
            root.deleteRecursively()
        }
    }

    private class Fixture(
        root: File,
        val session: FixtureSession,
        visibility: Int?,
        encryptedName: Boolean,
        encryptedChunks: Boolean,
        includeFileHash: Boolean,
        wrongFileHash: Boolean,
        wrongManifestVersion: Boolean,
    ) {
        private val payload = File(root, "payload").apply { mkdir() }
        private val work = File(root, "work").apply { mkdir() }
        val file = File(payload, FILE_NAME)
        val firstChunk = CompletableDeferred<Unit>()
        val allChunks = CompletableDeferred<Unit>()
        val chunkRequests = AtomicInteger()
        val completed = AtomicInteger()
        private val chunkBytes = parts.map { if (encryptedChunks) encrypt(zip(it)) else it }
        private val manifest = manifestZip(chunkBytes, encryptedName, includeFileHash, wrongFileHash, wrongManifestVersion)
        private val details = """
            {"response":{"publishedfiledetails":[{"publishedfileid":"123","consumer_app_id":222,"result":1,"hcontent_file":"456"
                ${if (visibility == null) "" else ",\"visibility\":$visibility"}}]}}
        """.trimIndent()
        // Intercept every request in-process: no sockets, DNS, or external calls.
        private val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            val bytes = when {
                request.url.host == "api.steampowered.com" && path.contains("/GetCMListForConnect/") ->
                    """{"response":{"serverlist":[{"endpoint":"cm.test:443","type":"websockets"}]}}""".encodeToByteArray()

                request.url.host == "cdn.test" && path == "/depot/111/manifest/456/5/789" -> manifest
                request.url.host == "cdn.test" && path.startsWith("/depot/111/chunk/") -> {
                    firstChunk.complete(Unit)
                    if (chunkRequests.incrementAndGet() == parts.size) allChunks.complete(Unit)
                    val chunk = parts.indices.single { id(it).toHexString().equals(path.substringAfterLast('/'), ignoreCase = true) }
                    chunkBytes[chunk]
                }

                else -> throw AssertionError("Unexpected offline fixture URL: ${request.url}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(bytes.toResponseBody()).build()
        }.build()

        suspend fun download(direct: Boolean = true) {
            UgcWorkshopDownloader(client, SteamDirectoryClient(client), sessionFactory = { session }).download(
                WorkshopDownloadRequest(222u, 123uL, payload, work, writeChunksDirectly = direct),
                ResolvedWorkshopItem.UgcManifestItem(456uL, 111u, "Fixture", details),
                emit = { if (it is DownloadEvent.FileCompleted) completed.incrementAndGet() },
                log = {},
            )
        }
    }

    private class FixtureSession(
        private val loadCode: suspend () -> Unit = {},
        private val loadServers: suspend () -> Unit = {},
        private val loadKey: suspend () -> ByteArray = { error("Unexpected key request") },
    ) : SteamCmSession {
        override val currentSession = MutableStateFlow(SessionContext(1, 0L, 42u, 60))
        val codeStarted = CompletableDeferred<Unit>()
        val serversStarted = CompletableDeferred<Unit>()
        val keyStarted = CompletableDeferred<Unit>()
        val closed = CompletableDeferred<Unit>()
        val keyRequests = AtomicInteger()
        override suspend fun connect(servers: List<CmServer>) = Unit
        override suspend fun connectAnonymous(servers: List<CmServer>) = currentSession.value
        override suspend fun connectWithRefreshToken(servers: List<CmServer>, account: SteamAccountSession) = currentSession.value
        override fun close() { closed.complete(Unit) }
        override suspend fun requestDepotDecryptionKey(appId: UInt, depotId: UInt): ByteArray {
            assertEquals(222u, appId)
            assertEquals(111u, depotId)
            keyRequests.incrementAndGet()
            keyStarted.complete(Unit)
            return loadKey()
        }

        override suspend fun requestAppProductInfo(appId: UInt): SteamAppProductInfo = error("Unexpected app request")
        override suspend fun sendClientMessage(emsg: Int, request: MessageLite) = Unit
        override suspend fun sendClientMessage(emsg: Int, request: MessageLite, routingAppId: UInt) = Unit
        override suspend fun <T : MessageLite> sendClientMessage(
            emsg: Int, request: MessageLite, responseEmsg: Int, parser: Parser<T>,
        ): T = error("Unexpected client message")

        @Suppress("UNCHECKED_CAST")
        override suspend fun <T : MessageLite> callServiceMethod(methodName: String, request: MessageLite, parser: Parser<T>): T =
            when (methodName) {
                "ContentServerDirectory.GetManifestRequestCode#1" -> {
                    codeStarted.complete(Unit)
                    loadCode()
                    CContentServerDirectory_GetManifestRequestCode_Response.newBuilder().setManifestRequestCode(789L).build() as T
                }

                "ContentServerDirectory.GetServersForSteamPipe#1" -> {
                    serversStarted.complete(Unit)
                    loadServers()
                    CContentServerDirectory_GetServersForSteamPipe_Response.newBuilder().addServers(
                        CContentServerDirectory_ServerInfo.newBuilder().setType("CDN").setHost("cdn.test").setVhost("cdn.test")
                            .setHttpsSupport("mandatory").setNumEntriesInClientList(1),
                    ).build() as T
                }

                else -> error("Unexpected service: $methodName")
            }
    }

    private companion object {
        const val FILE_NAME = "fixture.bin"
        val TEST_KEY = ByteArray(32) { it.toByte() }
        val parts = listOf("first fixture chunk".encodeToByteArray(), "second fixture chunk".encodeToByteArray())
        val expectedFile = parts.reduce(ByteArray::plus)
        fun id(index: Int) = ByteArray(20) { (index + 1).toByte() }

        fun manifestZip(
            rawChunks: List<ByteArray>, encryptedName: Boolean, includeHash: Boolean, wrongHash: Boolean, wrongVersion: Boolean,
        ): ByteArray {
            val entry = ContentManifestPayload.FileMapping.newBuilder()
                .setFilename(if (encryptedName) Base64.getEncoder().encodeToString(encrypt(FILE_NAME.encodeToByteArray())) else FILE_NAME)
                .setSize(expectedFile.size.toLong())
            if (includeHash) {
                val hash = MessageDigest.getInstance("SHA-1").digest(expectedFile)
                if (wrongHash) hash[0] = (hash[0].toInt() xor 1).toByte()
                entry.setShaContent(ByteString.copyFrom(hash))
            }
            var offset = 0L
            for ((index, part) in parts.withIndex()) {
                entry.addChunks(
                    ContentManifestPayload.FileMapping.ChunkData.newBuilder()
                        .setSha(ByteString.copyFrom(id(index))).setCrc(steamAdler32(part).toInt()).setOffset(offset)
                        .setCbCompressed(rawChunks[index].size).setCbOriginal(part.size),
                )
                offset += part.size
            }
            val payload = ContentManifestPayload.newBuilder().addMappings(entry).build()
            val metadata = ContentManifestMetadata.newBuilder()
                .setDepotId(111).setGidManifest(if (wrongVersion) 999L else 456L).setFilenamesEncrypted(encryptedName).build()
            val bytes = ByteArrayOutputStream()
            fun uint(value: UInt) { bytes.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value.toInt()).array()) }
            fun section(magic: UInt, message: MessageLite) { uint(magic); uint(message.serializedSize.toUInt()); bytes.write(message.toByteArray()) }
            section(0x71F617D0u, payload)
            section(0x1F4812BEu, metadata)
            uint(0x32C415ABu)
            return zip(bytes.toByteArray())
        }

        fun zip(bytes: ByteArray): ByteArray = ByteArrayOutputStream().also { output ->
            ZipOutputStream(output).use { zip -> zip.putNextEntry(ZipEntry("body")); zip.write(bytes); zip.closeEntry() }
        }.toByteArray()

        fun encrypt(bytes: ByteArray): ByteArray {
            val key = SecretKeySpec(TEST_KEY, "AES")
            val iv = ByteArray(16) { (16 + it).toByte() }
            val encryptedIv = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }.doFinal(iv)
            return encryptedIv + Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
                init(Cipher.ENCRYPT_MODE, key, IvParameterSpec(iv))
            }.doFinal(bytes)
        }
    }
}

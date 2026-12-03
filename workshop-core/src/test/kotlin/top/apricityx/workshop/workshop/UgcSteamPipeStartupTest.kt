package top.apricityx.workshop.workshop

import com.google.protobuf.ByteString
import com.google.protobuf.MessageLite
import com.google.protobuf.Parser
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.SocketTimeoutException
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
import top.apricityx.workshop.steam.proto.CContentServerDirectory_GetCDNAuthToken_Response
import top.apricityx.workshop.steam.proto.CContentServerDirectory_GetManifestRequestCode_Response
import top.apricityx.workshop.steam.proto.CContentServerDirectory_GetServersForSteamPipe_Response
import top.apricityx.workshop.steam.proto.CContentServerDirectory_ServerInfo
import top.apricityx.workshop.steam.proto.ContentManifestMetadata
import top.apricityx.workshop.steam.proto.ContentManifestPayload
import top.apricityx.workshop.steam.protocol.CmServer
import top.apricityx.workshop.steam.protocol.SessionContext
import top.apricityx.workshop.steam.protocol.SteamAccountSession
import top.apricityx.workshop.steam.protocol.SteamAuthenticationException
import top.apricityx.workshop.steam.protocol.SteamAppProductInfo
import top.apricityx.workshop.steam.protocol.SteamCmSession
import top.apricityx.workshop.steam.protocol.SteamDirectoryClient
import top.apricityx.workshop.steam.protocol.SteamProtocolException

class UgcSteamPipeStartupTest {
    @Test(timeout = 10_000)
    fun failedLogonUsesPublicCdnWithoutMakingAnotherSessionRequest() = runBlocking {
        for (direct in listOf(false, true)) {
            val session = FixtureSession(logonFailure = SocketTimeoutException("Timed out waiting for CM logon"))
            withFixture(session) { fixture ->
                fixture.download(direct = direct)

                assertArrayEquals(expectedFile, fixture.file.readBytes())
                assertEquals(1, fixture.completed.get())
                assertEquals(1, fixture.publicDirectoryRequests.get())
                assertEquals(1, fixture.publicManifestRequests.get())
                assertFalse(session.codeStarted.isCompleted)
                assertFalse(session.serversStarted.isCompleted)
                assertFalse(session.keyStarted.isCompleted)
                assertEquals(0, session.cdnTokenRequests.get())
            }
        }
    }

    @Test(timeout = 10_000)
    fun publicCdnRequiringATokenDoesNotRestartTheFailedLogon() = runBlocking {
        val session = FixtureSession(logonFailure = SocketTimeoutException("Timed out waiting for CM logon"))
        withFixture(session, rejectPublicManifest = true) { fixture ->
            val failure = runCatching { fixture.download(direct = false) }.exceptionOrNull()

            assertTrue(failure?.message.orEmpty().contains("Could not connect to Steam"))
            assertEquals(1, fixture.publicDirectoryRequests.get())
            assertEquals(2, fixture.publicManifestRequests.get())
            assertEquals(0, session.cdnTokenRequests.get())
            assertEquals(0, fixture.chunkRequests.get())
        }
    }

    @Test(timeout = 10_000)
    fun encryptedFilenamesWithoutASessionFailBeforeDownloadingChunks() = runBlocking {
        val session = FixtureSession(logonFailure = SocketTimeoutException("Timed out waiting for CM logon"))
        withFixture(session, encryptedName = true) { fixture ->
            val failure = runCatching { fixture.download(direct = false) }.exceptionOrNull()

            assertTrue(failure?.message.orEmpty().contains("Could not connect to Steam"))
            assertFalse(session.keyStarted.isCompleted)
            assertEquals(0, fixture.chunkRequests.get())
            assertEquals(0, fixture.completed.get())
        }
    }

    @Test(timeout = 10_000)
    fun publicCdn401AfterFailedLogonPreservesSteamConnectionMessage() = runBlocking {
        val session = FixtureSession(logonFailure = SocketTimeoutException("Timed out waiting for CM logon"))
        withFixture(session, rejectPublicManifestStatus = 401) { fixture ->
            val failure = runCatching { fixture.download(direct = false) }.exceptionOrNull()

            assertTrue(failure != null)
            assertTrue(failure!!.userVisibleDownloadFailureMessage().contains("Could not connect to Steam"))
            assertEquals(1, fixture.publicDirectoryRequests.get())
            assertEquals(2, fixture.publicManifestRequests.get())
            assertEquals(0, session.cdnTokenRequests.get())
        }
    }

    @Test(timeout = 10_000)
    fun encryptedChunksWithoutSessionFailImmediatelyWithoutRetryingEveryServer() = runBlocking {
        val session = FixtureSession(logonFailure = SocketTimeoutException("Timed out waiting for CM logon"))
        withFixture(session, encryptedChunks = true) { fixture ->
            val failure = runCatching { fixture.download(direct = false) }.exceptionOrNull()

            assertTrue(failure?.message.orEmpty().contains("Could not connect to Steam"))
            assertFalse(session.keyStarted.isCompleted)
            assertTrue("Expected fast-fail without 3x server retry storm, got ${fixture.chunkRequests.get()}", fixture.chunkRequests.get() <= parts.size)
            assertEquals(0, fixture.completed.get())
        }
    }

    @Test(timeout = 10_000)
    fun engineSkipsDuplicateResolveForPreResolvedItemAndRefreshesStaleManifest() = runBlocking {
        // Fresh pre-resolved item skips GetPublishedFileDetails completely.
        withFixture(FixtureSession(loadKey = { TEST_KEY }), encryptedName = true, encryptedChunks = true) { fixture ->
            val resolveCalls = AtomicInteger()
            val events = fixture.downloadThroughEngine(
                preResolvedItem = ResolvedWorkshopItem.UgcManifestItem(456uL, 111u, "Fixture", ""),
                resolveCounter = resolveCalls,
            )
            assertTrue(events.any { it is DownloadEvent.Completed })
            assertEquals(0, resolveCalls.get())
            assertArrayEquals(expectedFile, fixture.file.readBytes())
        }

        // Stale pre-resolved manifestId falls back once to fresh GetPublishedFileDetails and succeeds.
        withFixture(FixtureSession(loadKey = { TEST_KEY }), encryptedName = true, encryptedChunks = true) { fixture ->
            val resolveCalls = AtomicInteger()
            val events = fixture.downloadThroughEngine(
                preResolvedItem = ResolvedWorkshopItem.UgcManifestItem(999uL, 111u, "Stale", ""),
                resolveCounter = resolveCalls,
            )
            assertTrue(events.any { it is DownloadEvent.Completed })
            assertEquals(1, resolveCalls.get())
            assertArrayEquals(expectedFile, fixture.file.readBytes())
        }
    }

    @Test(timeout = 10_000)
    fun batchTransferReusesCachedDepotKeyAcrossDownloads() = runBlocking {
        val batch = WorkshopBatchTransfer()
        val session1 = FixtureSession(loadKey = { TEST_KEY })
        withFixture(session1, encryptedName = true, encryptedChunks = true) { fixture ->
            fixture.download(direct = false, batchTransfer = batch)
            assertArrayEquals(expectedFile, fixture.file.readBytes())
            assertEquals(1, session1.keyRequests.get())
        }
        val session2 = FixtureSession(loadKey = { error("Cached depot key should be reused") })
        withFixture(session2, encryptedName = true, encryptedChunks = true) { fixture ->
            fixture.download(direct = false, batchTransfer = batch)
            assertArrayEquals(expectedFile, fixture.file.readBytes())
            assertEquals(0, session2.keyRequests.get())
        }
    }

    @Test(timeout = 10_000)
    fun manifestRaceBypassesSlowDeadCdnAndSteersChunksToHealthyEdge() = runBlocking {
        withFixture(FixtureSession(servers = listOf("dead.test", "cdn.test"))) { fixture ->
            val deadChunkRequests = AtomicInteger()
            val raceClient = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                val path = request.url.encodedPath
                when {
                    request.url.host == "dead.test" && path.contains("/manifest/") -> {
                        // Fail manifest cleanly like a blackholed/reset edge.
                        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(502).message("Bad Gateway")
                            .body(ByteArray(0).toResponseBody()).build()
                    }
                    request.url.host == "dead.test" && path.contains("/chunk/") -> {
                        deadChunkRequests.incrementAndGet()
                        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(502).message("Bad Gateway")
                            .body(ByteArray(0).toResponseBody()).build()
                    }
                    else -> {
                        val url = request.url.newBuilder().build()
                        val resp = fixture.executeOfflineRequest(request.newBuilder().url(url).build())
                        resp
                    }
                }
            }.build()
            UgcWorkshopDownloader(raceClient, SteamDirectoryClient(raceClient), sessionFactory = { fixture.session }).download(
                WorkshopDownloadRequest(222u, 123uL, fixture.payloadDir, writeChunksDirectly = false),
                ResolvedWorkshopItem.UgcManifestItem(456uL, 111u, "Fixture", ""),
                emit = {},
                log = {},
            )
            assertArrayEquals(expectedFile, fixture.file.readBytes())
            // Because manifestFailed cooled down dead.test, chunk workers skip dead.test completely.
            assertEquals(0, deadChunkRequests.get())
        }
    }

    @Test(timeout = 10_000)
    fun manifestHedgeBypassesHangingCdnAfterDelay() = runBlocking {
        withFixture(FixtureSession(servers = listOf("stalled.test", "cdn.test"))) { fixture ->
            val stalledChunkRequests = AtomicInteger()
            val hedgeClient = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                val path = request.url.encodedPath
                when {
                    request.url.host == "stalled.test" && path.contains("/manifest/") -> {
                        // Simulate a blackholed socket until call cancellation interrupts the thread.
                        Thread.sleep(5_000)
                        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(504).message("Timeout")
                            .body(ByteArray(0).toResponseBody()).build()
                    }
                    request.url.host == "stalled.test" && path.contains("/chunk/") -> {
                        stalledChunkRequests.incrementAndGet()
                        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(504).message("Timeout")
                            .body(ByteArray(0).toResponseBody()).build()
                    }
                    else -> fixture.executeOfflineRequest(request)
                }
            }.build()
            UgcWorkshopDownloader(
                client = hedgeClient,
                directoryClient = SteamDirectoryClient(hedgeClient),
                sessionFactory = { fixture.session },
                manifestHedgeDelayMs = 40L,
            ).download(
                WorkshopDownloadRequest(222u, 123uL, fixture.payloadDir, writeChunksDirectly = false),
                ResolvedWorkshopItem.UgcManifestItem(456uL, 111u, "Fixture", ""),
                emit = {},
                log = {},
            )
            assertArrayEquals(expectedFile, fixture.file.readBytes())
            assertEquals(0, stalledChunkRequests.get())
        }
    }

    @Test(timeout = 10_000)
    fun concurrent403ResponsesCoalesceAndReuseBatchCdnAuthToken() = runBlocking {
        val batch = WorkshopBatchTransfer()
        val futureEpoch = java.time.Instant.now().epochSecond + 3600L
        val session1 = FixtureSession(
            loadCdnToken = {
                kotlinx.coroutines.delay(30)
                "token=valid" to futureEpoch
            },
        )
        withFixture(session1) { fixture ->
            val authClient = fixture.wrapAuthTokenInterceptor(requiredToken = "token=valid")
            UgcWorkshopDownloader(authClient, SteamDirectoryClient(authClient), sessionFactory = { session1 }, batchTransfer = batch).download(
                WorkshopDownloadRequest(222u, 123uL, fixture.payloadDir, writeChunksDirectly = false),
                ResolvedWorkshopItem.UgcManifestItem(456uL, 111u, "Fixture", ""),
                emit = {},
                log = {},
            )
            assertArrayEquals(expectedFile, fixture.file.readBytes())
            assertEquals("Concurrent 403s must coalesce into one GetCDNAuthToken RPC", 1, session1.cdnTokenRequests.get())
        }

        val session2 = FixtureSession(loadCdnToken = { error("Cached batch CDN auth token should be reused") })
        withFixture(session2) { fixture ->
            val authClient = fixture.wrapAuthTokenInterceptor(requiredToken = "token=valid")
            UgcWorkshopDownloader(authClient, SteamDirectoryClient(authClient), sessionFactory = { session2 }, batchTransfer = batch).download(
                WorkshopDownloadRequest(222u, 123uL, fixture.payloadDir, writeChunksDirectly = false),
                ResolvedWorkshopItem.UgcManifestItem(456uL, 111u, "Fixture", ""),
                emit = {},
                log = {},
            )
            assertArrayEquals(expectedFile, fixture.file.readBytes())
            assertEquals(0, session2.cdnTokenRequests.get())
        }
    }

    @Test(timeout = 10_000)
    fun firstChunkAB_normalOverlapsAllMetadataAndPublicMigrationSkipsEagerKey() = runBlocking {
        val metadataGate = CompletableDeferred<Unit>()
        withFixture(
            FixtureSession(
                loadCode = { metadataGate.await() },
                loadServers = { metadataGate.await() },
                loadKey = { metadataGate.await(); throw SteamProtocolException("Fixture key denied for public plaintext") },
            ),
        ) { normal ->
            // Ordinary download overlaps manifest code, CDN list, and depot key in one CM round-trip.
            val download = async { normal.download(direct = false) }
            withTimeout(2_000) {
                normal.session.codeStarted.await()
                normal.session.serversStarted.await()
                normal.session.keyStarted.await()
            }
            assertFalse(normal.firstChunk.isCompleted)
            metadataGate.complete(Unit)
            normal.firstChunk.await()
            download.await()
            assertEquals(1, normal.session.keyRequests.get())
            assertArrayEquals(expectedFile, normal.file.readBytes())
        }

        val fastGate = CompletableDeferred<Unit>()
        withFixture(
            FixtureSession(
                loadCode = { fastGate.await() },
                loadServers = { fastGate.await() },
                loadKey = { error("A verified public plaintext item must not request a key") },
            ),
        ) { fast ->
            val download = async { fast.download() }
            withTimeout(2_000) {
                fast.session.codeStarted.await()
                fast.session.serversStarted.await()
            }
            assertFalse(fast.firstChunk.isCompleted)
            fastGate.complete(Unit)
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
    fun loginThrottleEResult87StopsBeforeCdnFallback() = runBlocking {
        val throttled = SteamAuthenticationException(87, "AccountLoginDeniedThrottle")
        withFixture(FixtureSession(logonFailure = throttled)) { fixture ->
            val failure = runCatching { fixture.download() }.exceptionOrNull()
            assertTrue(failure is WorkshopSteamRateLimitedException)
            assertTrue(generateSequence(failure) { it.cause }.any { it === throttled })
            assertEquals(0, fixture.chunkRequests.get())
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
        rejectPublicManifest: Boolean = false,
        rejectPublicManifestStatus: Int = 403,
        block: suspend (Fixture) -> Unit,
    ) {
        val repository = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        val temp = File(repository, "agent-tmp/mod-library-migration/perf-124/startup").apply { mkdirs() }
        val root = Files.createTempDirectory(temp.toPath(), "ugc-mock-").toFile()
        try {
            block(Fixture(
                root, session, visibility, encryptedName, encryptedChunks,
                includeFileHash, wrongFileHash, wrongManifestVersion,
                rejectPublicManifest || rejectPublicManifestStatus != 403, rejectPublicManifestStatus,
            ))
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
        rejectPublicManifest: Boolean,
        rejectPublicManifestStatus: Int,
    ) {
        private val payload = File(root, "payload").apply { mkdir() }
        val payloadDir: File get() = payload
        private val work = File(root, "work").apply { mkdir() }
        val file = File(payload, FILE_NAME)
        val firstChunk = CompletableDeferred<Unit>()
        val allChunks = CompletableDeferred<Unit>()
        val chunkRequests = AtomicInteger()
        val completed = AtomicInteger()
        val publicDirectoryRequests = AtomicInteger()
        val publicManifestRequests = AtomicInteger()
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
            val (status, bytes) = when {
                request.url.host == "api.steampowered.com" && path.contains("/GetCMListForConnect/") ->
                    200 to """{"response":{"serverlist":[{"endpoint":"cm.test:443","type":"websockets"}]}}""".encodeToByteArray()

                request.url.host == "api.steampowered.com" && path.contains("/GetServersForSteamPipe/") -> {
                    publicDirectoryRequests.incrementAndGet()
                    val servers = listOf("cdn.test", "other-cdn.test").mapIndexed { index, host ->
                        """{"type":"CDN","source_id":${index + 1},"host":"$host","vhost":"$host","https_support":"mandatory","weighted_load":$index}"""
                    }.joinToString(",")
                    200 to """{"response":{"servers":[$servers]}}""".encodeToByteArray()
                }

                request.url.host == "cdn.test" && path == "/depot/111/manifest/456/5/789" -> 200 to manifest
                request.url.host in listOf("cdn.test", "other-cdn.test") && path == "/depot/111/manifest/456/5" -> {
                    publicManifestRequests.incrementAndGet()
                    if (rejectPublicManifest) rejectPublicManifestStatus to ByteArray(0) else 200 to manifest
                }
                request.url.host == "cdn.test" && path.startsWith("/depot/111/chunk/") -> {
                    firstChunk.complete(Unit)
                    if (chunkRequests.incrementAndGet() == parts.size) allChunks.complete(Unit)
                    val chunk = parts.indices.single { id(it).toHexString().equals(path.substringAfterLast('/'), ignoreCase = true) }
                    200 to chunkBytes[chunk]
                }
                request.url.host == "other-cdn.test" && path.startsWith("/depot/111/chunk/") -> 403 to ByteArray(0)

                else -> throw AssertionError("Unexpected offline fixture URL: ${request.url}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("Fixture HTTP $status")
                .body(bytes.toResponseBody()).build()
        }.build()

        suspend fun download(direct: Boolean = true, batchTransfer: WorkshopBatchTransfer? = null) {
            UgcWorkshopDownloader(client, SteamDirectoryClient(client), sessionFactory = { session }, batchTransfer = batchTransfer).download(
                WorkshopDownloadRequest(222u, 123uL, payload, work, writeChunksDirectly = direct),
                ResolvedWorkshopItem.UgcManifestItem(456uL, 111u, "Fixture", details),
                emit = { if (it is DownloadEvent.FileCompleted) completed.incrementAndGet() },
                log = {},
            )
        }

        fun executeOfflineRequest(request: okhttp3.Request): Response =
            client.newCall(request).execute()

        fun wrapAuthTokenInterceptor(requiredToken: String): OkHttpClient = client.newBuilder().apply {
            interceptors().add(0, okhttp3.Interceptor { chain ->
                val request = chain.request()
                val path = request.url.encodedPath
                if (request.url.host == "cdn.test" && path.contains("/chunk/") && request.url.encodedQuery != requiredToken) {
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(403).message("Forbidden")
                        .body(ByteArray(0).toResponseBody()).build()
                } else {
                    chain.proceed(request)
                }
            })
        }.build()

        suspend fun downloadThroughEngine(
            preResolvedItem: ResolvedWorkshopItem?,
            resolveCounter: AtomicInteger = AtomicInteger(),
        ): List<DownloadEvent> {
            val engineDetails = """{"response":{"publishedfiledetails":[{"publishedfileid":"123","consumer_app_id":111,"result":1,"hcontent_file":"456","title":"Fixture"}]}}"""
            val engineClient = client.newBuilder().apply {
                interceptors().add(0, okhttp3.Interceptor { chain ->
                    val request = chain.request()
                    val path = request.url.encodedPath
                    when {
                        request.url.host == "api.steampowered.com" && path.contains("/GetPublishedFileDetails/") -> {
                            resolveCounter.incrementAndGet()
                            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                                .body(engineDetails.toResponseBody()).build()
                        }
                        request.url.host == "cdn.test" && path == "/depot/111/manifest/999/5/789" -> {
                            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(404).message("Not Found")
                                .body(ByteArray(0).toResponseBody()).build()
                        }
                        else -> chain.proceed(request)
                    }
                })
            }.build()
            val engine = WorkshopDownloadEngine.createDefault(
                client = engineClient,
                sessionFactory = { session },
            )
            val events = mutableListOf<DownloadEvent>()
            engine.download(
                WorkshopDownloadRequest(
                    appId = 222u,
                    publishedFileId = 123uL,
                    outputDir = payload,
                    preResolvedItem = preResolvedItem,
                ),
            ).collect { events += it }
            return events
        }
    }

    private class FixtureSession(
        private val logonFailure: Exception? = null,
        private val loadCode: suspend () -> Unit = {},
        private val loadServers: suspend () -> Unit = {},
        private val loadKey: suspend () -> ByteArray = { error("Unexpected key request") },
        private val servers: List<String> = listOf("cdn.test"),
        private val loadCdnToken: (suspend () -> Pair<String, Long>)? = null,
    ) : SteamCmSession {
        override val currentSession = MutableStateFlow(SessionContext(1, 0L, 42u, 60))
        val codeStarted = CompletableDeferred<Unit>()
        val serversStarted = CompletableDeferred<Unit>()
        val keyStarted = CompletableDeferred<Unit>()
        val closed = CompletableDeferred<Unit>()
        val keyRequests = AtomicInteger()
        val cdnTokenRequests = AtomicInteger()
        override suspend fun connect(servers: List<CmServer>) = Unit
        override suspend fun connectAnonymous(servers: List<CmServer>): SessionContext {
            logonFailure?.let { throw it }
            return currentSession.value
        }
        override suspend fun connectWithRefreshToken(servers: List<CmServer>, account: SteamAccountSession) = currentSession.value
        override fun close() { closed.complete(Unit) }
        override suspend fun requestDepotDecryptionKey(appId: UInt, depotId: UInt): ByteArray {
            assertEquals(222u, appId)
            assertEquals(111u, depotId)
            keyRequests.incrementAndGet()
            keyStarted.complete(Unit)
            logonFailure?.let { throw it }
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
                    logonFailure?.let { throw it }
                    loadCode()
                    CContentServerDirectory_GetManifestRequestCode_Response.newBuilder().setManifestRequestCode(789L).build() as T
                }

                "ContentServerDirectory.GetServersForSteamPipe#1" -> {
                    serversStarted.complete(Unit)
                    logonFailure?.let { throw it }
                    loadServers()
                    CContentServerDirectory_GetServersForSteamPipe_Response.newBuilder().apply {
                        servers.forEachIndexed { index, host ->
                            addServers(
                                CContentServerDirectory_ServerInfo.newBuilder()
                                    .setType("CDN")
                                    .setHost(host)
                                    .setVhost(host)
                                    .setWeightedLoad(index.toFloat())
                                    .setHttpsSupport("mandatory")
                                    .setNumEntriesInClientList(1),
                            )
                        }
                    }.build() as T
                }

                "ContentServerDirectory.GetCDNAuthToken#1" -> {
                    cdnTokenRequests.incrementAndGet()
                    logonFailure?.let { throw it }
                    val provider = loadCdnToken ?: error("Unexpected CDN token request")
                    val (token, expiresAt) = provider()
                    CContentServerDirectory_GetCDNAuthToken_Response.newBuilder()
                        .setToken(token)
                        .setExpirationTime(expiresAt.toInt())
                        .build() as T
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

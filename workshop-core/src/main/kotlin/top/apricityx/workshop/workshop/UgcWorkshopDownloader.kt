package top.apricityx.workshop.workshop

import top.apricityx.workshop.steam.protocol.CdnServer
import top.apricityx.workshop.steam.protocol.OkHttpSteamCmSession
import top.apricityx.workshop.steam.protocol.SteamCmSession
import top.apricityx.workshop.steam.protocol.SteamContentClient
import top.apricityx.workshop.steam.protocol.SteamDirectoryClient
import top.apricityx.workshop.steam.protocol.SteamAuthenticationException
import top.apricityx.workshop.steam.protocol.SteamProtocolException
import top.apricityx.workshop.steam.protocol.SteamServiceMethodException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Call
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipInputStream

class UgcWorkshopDownloader(
    private val client: Call.Factory,
    private val directoryClient: SteamDirectoryClient,
    private val maxConcurrentChunks: Int = DEFAULT_MAX_CONCURRENT_CHUNKS,
    private val sessionFactory: () -> SteamCmSession = {
        OkHttpSteamCmSession(requireNotNull(client as? OkHttpClient) { "A routed HTTP transport requires an explicit CM sessionFactory" })
    },
    private val sessionConnector: suspend (SteamCmSession, List<top.apricityx.workshop.steam.protocol.CmServer>) -> top.apricityx.workshop.steam.protocol.SessionContext =
        { session, servers -> session.connectAnonymous(servers) },
    private val allowPublicCdnFallbackOnSessionFailure: Boolean = true,
    /**
     * Keeps Steam-China-only edges at the head of the CDN pool. Steam returns a
     * globally weighted list, so mainland clients otherwise get overseas edges.
     */
    private val preferSteamChinaCdn: Boolean = false,
    private val batchTransfer: WorkshopBatchTransfer? = null,
    private val manifestHedgeDelayMs: Long = DEFAULT_MANIFEST_HEDGE_DELAY_MS,
) {
    suspend fun download(
        request: WorkshopDownloadRequest,
        item: ResolvedWorkshopItem.UgcManifestItem,
        emit: suspend (DownloadEvent) -> Unit,
        log: suspend (String) -> Unit,
    ) = withContext(Dispatchers.IO) {
        if (request.writeChunksDirectly) check(request.workDir != null) {
            "Direct Workshop writes require a separate work directory"
        }
        val cdnTransport = SteamCdnTransport(client)

        sessionFactory().use { session ->
            val contentClient = SteamContentClient(session, directoryClient)
            val connectionFailure = runCatching {
                log("Loading Steam CM websocket candidates")
                val cmServers = batchTransfer?.cmServers(directoryClient) ?: directoryClient.loadServers()
                log("Loaded ${cmServers.size} CM websocket candidates")
                sessionConnector(session, cmServers)
            }
                .onSuccess { log("Connected to Steam CM cell=${it.cellId} steamId=${it.steamId}") }
                .onFailure {
                    if (it is Error) throw it
                    if (it is CancellationException || it is InterruptedException) throw it
                    if (it.isSteamRateLimited()) {
                        log("Steam CM login was rate limited; stopping before CDN fallback")
                        throw WorkshopSteamRateLimitedException(it)
                    }
                    if (!allowPublicCdnFallbackOnSessionFailure) throw it
                    log("Steam CM connection failed, continuing with public CDN flow: ${it.message}")
                }
                .exceptionOrNull()

            val metadataLogLock = Mutex()
            suspend fun loadPublicContentServers(): List<CdnServer> =
                batchTransfer?.publicCdnServers(directoryClient) ?: directoryClient.loadContentServers()

            suspend fun loadManifestRequestCode(): ULong = runCatching {
                contentClient.getManifestRequestCode(
                    appId = request.appId,
                    depotId = item.depotId,
                    manifestId = item.manifestId,
                )
            }.getOrElse {
                if (it is Error) throw it
                if (it is CancellationException || it is InterruptedException) throw it
                if (request.writeChunksDirectly) {
                    currentCoroutineContext().ensureActive()
                    if (it.isSteamRateLimited(includeServiceMethod = true)) throw WorkshopSteamRateLimitedException(it)
                }
                metadataLogLock.withLock {
                    log("Manifest request code unavailable, retrying without request code: ${it.message}")
                }
                0uL
            }

            suspend fun loadContentServers(): List<CdnServer> = runCatching {
                contentClient.getServersForSteamPipe()
            }.getOrElse {
                if (it is Error) throw it
                if (it is CancellationException || it is InterruptedException) throw it
                if (request.writeChunksDirectly) currentCoroutineContext().ensureActive()
                metadataLogLock.withLock { log("Falling back to public content server directory API") }
                loadPublicContentServers()
            }

            suspend fun requestDepotKey(bypassCache: Boolean = false): Result<ByteArray> {
                if (connectionFailure != null) {
                    return Result.failure(
                        MissingWorkshopDepotKeyException(
                            "Could not connect to Steam to retrieve the Workshop decryption key",
                            connectionFailure,
                        ),
                    )
                }
                if (!bypassCache) {
                    batchTransfer?.cachedDepotKey(request.appId, item.depotId)?.let { cached ->
                        metadataLogLock.withLock { log("Reused cached depot key for depot=${item.depotId}") }
                        return Result.success(cached)
                    }
                }
                return runCatching {
                    session.requestDepotDecryptionKey(appId = request.appId, depotId = item.depotId)
                }.onSuccess { key ->
                    batchTransfer?.cacheDepotKey(request.appId, item.depotId, key)
                    metadataLogLock.withLock { log("Loaded depot key for depot=${item.depotId}") }
                }.fold(
                    onSuccess = { Result.success(it) },
                    onFailure = {
                        if (it is Error) throw it
                        if (it is CancellationException || it is InterruptedException) throw it
                        if (request.writeChunksDirectly) {
                            currentCoroutineContext().ensureActive()
                            if (it.isSteamRateLimited(includeServiceMethod = true) || it.isDepotKeyRateLimited()) {
                                throw WorkshopSteamRateLimitedException(it)
                            }
                        }
                        metadataLogLock.withLock { log("Depot key request failed for depot=${item.depotId}: ${it.message}") }
                        Result.failure(
                            MissingWorkshopDepotKeyException(
                                "Depot key request failed for depot=${item.depotId}: ${it.message}",
                                it,
                            ),
                        )
                    },
                )
            }

            val explicitlyPublic = request.writeChunksDirectly && item.isExplicitlyPublicFor(request)
            val (manifestRequestCode, contentServers, eagerDepotKey) = if (connectionFailure != null) {
                // Any CM call on a failed session would start another logon round,
                // so public fallback must use only the HTTP directory and CDN.
                Triple(0uL, loadPublicContentServers(), null)
            } else {
                coroutineScope {
                    val code = async { loadManifestRequestCode() }
                    val servers = async { loadContentServers() }
                    val key = if (explicitlyPublic) null else async { requestDepotKey().getOrNull() }
                    Triple(code.await(), servers.await(), key?.await())
                }
            }

            require(contentServers.isNotEmpty()) { "No CDN servers available for SteamPipe" }
            log("Loaded ${contentServers.size} SteamPipe content servers")
            val serverPool = cdnTransport.buildServerPool(
                appId = request.appId,
                contentServers = contentServers,
                preferSteamChinaServers = preferSteamChinaCdn,
            )
            val manifestServers = serverPool.downloadServers.distinctBy { it.host to it.vHost }
            val downloadServers = if (connectionFailure == null) serverPool.downloadServers else manifestServers
            require(downloadServers.isNotEmpty()) { "No CDN download servers available for app=${request.appId}" }
            val serverSelector = SteamCdnServerSelector(downloadServers)
            log(
                "Selected ${downloadServers.size} CDN entries " +
                    "from ${serverSelector.servers.size} servers",
            )
            serverPool.proxyServer?.let { proxy ->
                log("Detected CDN proxy host=${proxy.host} template=${proxy.proxyRequestPathTemplate ?: "(none)"}")
            }
            val cdnAuthTokenCache = SteamCdnAuthTokenCache()
            val resolveCdnAuthToken: (suspend (String) -> String)? = if (connectionFailure != null) null else { host ->
                cdnAuthTokenCache.getOrLoad(host) {
                    // A 403 may come from an expired/rotated token inherited from batchTransfer; drop it before refreshing.
                    batchTransfer?.invalidateCdnAuthToken(request.appId, item.depotId, host)
                    val fetched = contentClient.getCdnAuthToken(request.appId, item.depotId, host)
                    batchTransfer?.cacheCdnAuthToken(
                        appId = request.appId,
                        depotId = item.depotId,
                        host = host,
                        token = fetched.token,
                        expiresAtEpochSeconds = fetched.expiration.epochSecond,
                    )
                    fetched.token
                }
            }
            suspend fun requestCdnBytes(
                server: CdnServer,
                path: String,
                requestTimeoutMillis: Long? = null,
            ): ByteArray {
                val query = cdnAuthTokenCache[server.host]
                    ?: batchTransfer?.cachedCdnAuthToken(request.appId, item.depotId, server.host)
                return cdnTransport.requestBytes(
                    server = server,
                    path = path,
                    query = query,
                    proxyServer = serverPool.proxyServer,
                    resolveAuthToken = resolveCdnAuthToken,
                    requestTimeoutMillis = requestTimeoutMillis,
                )
            }

            val manifest = try {
                downloadManifest(
                    exact = request.workDir != null,
                    item = item,
                    serverSelector = serverSelector,
                    manifestRequestCode = manifestRequestCode,
                    requestCdnBytes = { server, path -> requestCdnBytes(server, path, MANIFEST_REQUEST_TIMEOUT_MS) },
                    log = log,
                )
            } catch (error: WorkshopDownloadException) {
                if (connectionFailure == null) throw error
                log("Public CDN manifest fallback failed: ${error.message}")
                throw WorkshopSteamConnectionException(
                    "Could not connect to Steam, and the public CDN could not provide the Workshop file list",
                    connectionFailure,
                ).apply { addSuppressed(error) }
            }
            if (manifest.filenamesEncrypted && connectionFailure != null) {
                throw WorkshopSteamConnectionException(
                    "Could not connect to Steam to decrypt the Workshop file list",
                    connectionFailure,
                )
            }
            val publicChunks = if (explicitlyPublic && !manifest.filenamesEncrypted &&
                manifest.files.all { it.chunks.isEmpty() || it.shaContent.size == 20 }
            ) {
                PublicSteamPipeChunks { requestDepotKey().getOrThrow() }
            } else null
            var depotKey = if (explicitlyPublic && publicChunks == null) requestDepotKey().getOrNull() else eagerDepotKey
            val initialDepotKey = depotKey
            val preparedManifest = when {
                manifest.filenamesEncrypted && initialDepotKey != null -> {
                    log("Decrypting encrypted manifest filenames with depot key")
                    runCatching { manifest.decryptFilenames(initialDepotKey) }
                        .getOrElse { firstError ->
                            if (batchTransfer != null && connectionFailure == null) {
                                batchTransfer.invalidateDepotKey(request.appId, item.depotId)
                                val refreshedKey = requestDepotKey(bypassCache = true).getOrNull()
                                if (refreshedKey != null && !refreshedKey.contentEquals(initialDepotKey)) {
                                    depotKey = refreshedKey
                                    runCatching { manifest.decryptFilenames(refreshedKey) }.getOrElse { retryError ->
                                        log("Manifest filename decryption failed; continuing with encoded names: ${retryError.message}")
                                        manifest
                                    }
                                } else {
                                    log("Manifest filename decryption failed; continuing with encoded names: ${firstError.message}")
                                    manifest
                                }
                            } else {
                                log("Manifest filename decryption failed; continuing with encoded names: ${firstError.message}")
                                manifest
                            }
                        }
                }

                manifest.filenamesEncrypted -> {
                    log("Manifest filenames are encrypted but depot key is unavailable; continuing with encoded names")
                    manifest
                }

                else -> manifest
            }
            val resolvedDepotKey = depotKey
            val processChunk: suspend (ByteArray, ManifestChunk) -> ByteArray =
                publicChunks?.let { it::process } ?: { raw, chunk ->
                    try {
                        ChunkProcessor.process(raw, chunk, resolvedDepotKey)
                    } catch (error: WorkshopDownloadException) {
                        if (resolvedDepotKey == null && error.message?.contains("no depot key is available") == true) {
                            throw MissingWorkshopDepotKeyException(
                                if (connectionFailure != null) {
                                    "Could not connect to Steam to retrieve the Workshop decryption key"
                                } else {
                                    error.message ?: "No depot key is available to decrypt Workshop chunk"
                                },
                                connectionFailure ?: error,
                            )
                        }
                        throw error
                    }
                }
            val freshPayload = if (request.writeChunksDirectly) {
                FreshWorkshopPayload(request.outputDir, preparedManifest).also { it.prepare() }
            } else null
            if (request.workDir != null && freshPayload == null) {
                val known = hashSetOf<String>()
                for (file in preparedManifest.files) {
                    val path = file.path.trimEnd('/')
                    val valid = path.split('/').none { it.isEmpty() || it == "." || it == ".." } &&
                        path.none { it == '\\' || it.isISOControl() }
                    if (preparedManifest.filenamesEncrypted || !file.linkTarget.isNullOrBlank() ||
                        !valid || !known.add(path)) {
                        throw WorkshopDownloadException("Workshop manifest does not describe a safe, exact file tree")
                    }
                }
            }

            emit(DownloadEvent.StateChanged(DownloadState.Downloading))
            val chunks = freshPayload?.chunks ?: preparedManifest.uniqueChunks()
            val totalBytes = chunks.sumOf { it.uncompressedLength.toLong() }
            val outputFiles = if (freshPayload != null) emptyList() else preparedManifest.files.filter {
                it.linkTarget.isNullOrBlank() && !preparedManifest.requiresDirectory(it)
            }
            val totalFiles = freshPayload?.fileCount ?: outputFiles.size
            val writeTotal = freshPayload?.payloadBytes ?: (totalBytes + outputFiles.sumOf { it.size })
            log("Manifest ${preparedManifest.manifestId} contains ${preparedManifest.files.size} files and ${chunks.size} unique chunks")
            val received = AtomicLong()
            val diskWrites = AtomicLong()
            val reportLock = Mutex()
            var lastWritten = 0L
            var lastChunk = 0
            val report: suspend (DownloadEvent) -> Unit = { event ->
                if (event is DownloadEvent.Progress) {
                    // Concurrent workers can finish updating counters in a different order
                    // than they send events. Emit a monotonic snapshot, not a stale delta.
                    reportLock.withLock {
                        lastWritten = maxOf(lastWritten, event.writtenBytes)
                        lastChunk = maxOf(lastChunk, event.completedChunks ?: 0)
                        val writes = diskWrites.get()
                        emit(event.copy(writtenBytes = lastWritten, completedChunks = lastChunk,
                            receivedBytes = received.get(), diskWriteBytes = writes,
                            writeProgressBytes = if (freshPayload != null) writes else maxOf(lastWritten, event.writeProgressBytes),
                            writeTotalBytes = writeTotal))
                    }
                } else emit(event)
            }
            report(
                DownloadEvent.Progress(
                    writtenBytes = 0L,
                    totalBytes = totalBytes,
                    completedChunks = 0,
                    totalChunks = chunks.size,
                    completedFiles = 0,
                    totalFiles = totalFiles,
                ),
            )

            val stageDir = if (freshPayload == null) File(request.workDir ?: request.outputDir, ".chunks").apply { mkdirs() } else null
            cacheChunks(
                depotId = item.depotId,
                serverSelector = serverSelector,
                requestCdnBytes = { server, path -> requestCdnBytes(server, path, CHUNK_REQUEST_TIMEOUT_MS) },
                chunks = chunks,
                stageDir = stageDir,
                freshPayload = freshPayload,
                processChunk = processChunk,
                totalFiles = totalFiles,
                received = received,
                diskWrites = diskWrites,
                emit = report,
                log = log,
            )

            if (freshPayload != null) {
                var completed = 0
                val verified: suspend (DownloadedFileInfo) -> Unit = { verified ->
                    emit(DownloadEvent.FileCompleted(verified))
                    report(DownloadEvent.Progress(totalBytes, totalBytes, chunks.size, chunks.size, ++completed, totalFiles))
                }
                if (publicChunks != null && publicChunks.hasKeylessChunks) {
                    publicChunks.verify(request.outputDir, preparedManifest, freshPayload.directories, log, verified)
                } else {
                    freshPayload.verify(log, verified)
                }
                return@use freshPayload.directories
            }
            assembleFiles(
                manifest = preparedManifest,
                outputDir = request.outputDir,
                stageDir = checkNotNull(stageDir),
                totalBytes = totalBytes,
                totalChunks = chunks.size,
                totalFiles = totalFiles,
                diskWrites = diskWrites,
                emit = report,
                log = log,
            )
            if (preparedManifest.filenamesEncrypted || preparedManifest.files.any { !it.linkTarget.isNullOrBlank() }) {
                null
            } else {
                preparedManifest.files.filter(preparedManifest::requiresDirectory).map { it.path }
            }
        }
    }

    private fun Throwable.isSteamRateLimited(includeServiceMethod: Boolean = false): Boolean {
        var current: Throwable? = this
        while (current != null) {
            val isAuthThrottle = current is SteamAuthenticationException &&
                (current.resultCode == STEAM_RESULT_RATE_LIMIT_EXCEEDED ||
                    current.resultCode == STEAM_RESULT_ACCOUNT_LOGIN_DENIED_THROTTLE)
            val isServiceThrottle = includeServiceMethod && current is SteamServiceMethodException &&
                (current.resultCode == STEAM_RESULT_RATE_LIMIT_EXCEEDED ||
                    current.resultCode == STEAM_RESULT_ACCOUNT_LOGIN_DENIED_THROTTLE)
            if (isAuthThrottle || isServiceThrottle) {
                return true
            }
            current = current.cause
        }
        return false
    }

    // The CM key RPC currently exposes the depot response EResult only in this protocol error.
    private fun Throwable.isDepotKeyRateLimited(): Boolean =
        this is SteamProtocolException &&
            message?.let { it.startsWith("Steam depot key request failed ") &&
                it.endsWith(" with EResult=$STEAM_RESULT_RATE_LIMIT_EXCEEDED") } == true

    private suspend fun downloadManifest(
        exact: Boolean,
        item: ResolvedWorkshopItem.UgcManifestItem,
        serverSelector: SteamCdnServerSelector,
        manifestRequestCode: ULong,
        requestCdnBytes: suspend (CdnServer, String) -> ByteArray,
        log: suspend (String) -> Unit,
    ): DepotManifest = coroutineScope {
        val servers = serverSelector.servers
        val logLock = Mutex()
        val nextServer = AtomicInteger(0)
        val remaining = AtomicInteger(servers.size)
        val lastError = AtomicReference<Throwable?>()
        val winner = CompletableDeferred<DepotManifest>()
        val hedgeTriggered = AtomicBoolean(false)
        val workers = CopyOnWriteArrayList<kotlinx.coroutines.Job>()
        val path = buildString {
            append("depot/${item.depotId}/manifest/${item.manifestId}/5")
            if (manifestRequestCode > 0uL) {
                append("/$manifestRequestCode")
            }
        }

        fun launchWorker() {
            workers += launch(Dispatchers.IO) {
                while (!winner.isCompleted) {
                    val index = nextServer.getAndIncrement()
                    if (index >= servers.size) break
                    val server = servers[index]
                    try {
                        currentCoroutineContext().ensureActive()
                        logLock.withLock { log("Trying manifest download from ${server.host}") }
                        val started = System.nanoTime()
                        val bytes = requestCdnBytes(server, path)
                        val manifest = DepotManifestParser.parse(unzipSingleEntry(bytes), preserveFilenameSpaces = exact)
                        if (exact && (manifest.depotId != item.depotId || manifest.manifestId != item.manifestId)) {
                            throw WorkshopDownloadException("Unexpected Workshop manifest identity")
                        }
                        serverSelector.manifestSucceeded(server, (System.nanoTime() - started) / 1_000_000L)
                        winner.complete(manifest)
                        return@launch
                    } catch (error: Throwable) {
                        if (error is Error) {
                            winner.completeExceptionally(error)
                            throw error
                        }
                        if (error is CancellationException || error is InterruptedException) {
                            // If we lost a triggered hedge race while still in flight on a stalled CDN, cool it down.
                            if (winner.isCompleted && hedgeTriggered.get()) {
                                serverSelector.manifestFailed(server)
                            } else {
                                winner.completeExceptionally(error)
                            }
                            throw error
                        }
                        serverSelector.manifestFailed(server)
                        lastError.set(error)
                        logLock.withLock { log("Manifest download failed from ${server.host}: ${error.message}") }
                    } finally {
                        if (remaining.decrementAndGet() == 0 && !winner.isCompleted) {
                            winner.completeExceptionally(WorkshopDownloadException("Unable to download UGC manifest", lastError.get()))
                        }
                    }
                }
            }
        }

        // Start a single request first so healthy edges do not duplicate traffic; hedge after delay if stalled.
        launchWorker()
        val hedgeJob = if (servers.size > 1) {
            launch(Dispatchers.IO) {
                delay(manifestHedgeDelayMs.coerceAtLeast(0L))
                if (!winner.isCompleted) {
                    hedgeTriggered.set(true)
                    repeat(minOf(MAX_CONCURRENT_MANIFEST_REQUESTS - 1, servers.size - 1)) {
                        if (!winner.isCompleted && nextServer.get() < servers.size) {
                            launchWorker()
                        }
                    }
                }
            }
        } else null
        try {
            winner.await()
        } finally {
            hedgeJob?.cancel()
            workers.forEach { it.cancel() }
        }
    }

    private suspend fun cacheChunks(
        depotId: UInt,
        serverSelector: SteamCdnServerSelector,
        requestCdnBytes: suspend (CdnServer, String) -> ByteArray,
        chunks: List<ManifestChunk>,
        stageDir: File?,
        freshPayload: FreshWorkshopPayload?,
        processChunk: suspend (ByteArray, ManifestChunk) -> ByteArray,
        totalFiles: Int,
        received: AtomicLong,
        diskWrites: AtomicLong,
        emit: suspend (DownloadEvent) -> Unit,
        log: suspend (String) -> Unit,
    ) {
        val totalBytes = chunks.sumOf { it.uncompressedLength.toLong() }
        val downloaded = java.util.concurrent.atomic.AtomicLong(0L)
        val completedChunks = AtomicInteger(0)
        val totalChunks = chunks.size

        suspend fun transfer(chunkIndex: Int, chunk: ManifestChunk) {
            currentCoroutineContext().ensureActive()
            val stageFile = stageDir?.let { File(it, "${chunk.idHex}.chunk") }
            if (stageFile != null && tryReuseCachedChunk(stageFile, chunk, downloaded, completedChunks, totalBytes, totalChunks, totalFiles, emit)) return
            val processed = downloadChunkWithRetries(
                depotId = depotId,
                serverSelector = serverSelector,
                requestCdnBytes = requestCdnBytes,
                chunk = chunk,
                processChunk = processChunk,
                serverStartOffset = chunkIndex,
                received = received,
                log = log,
            )
            val bytesWritten = if (freshPayload != null) freshPayload.write(chunk, processed) else {
                writeAtomically(checkNotNull(stageFile), processed)
                processed.size.toLong()
            }
            diskWrites.addAndGet(bytesWritten)
            emit(
                DownloadEvent.Progress(
                    writtenBytes = downloaded.addAndGet(processed.size.toLong()),
                    totalBytes = totalBytes,
                    completedChunks = completedChunks.incrementAndGet(),
                    totalChunks = totalChunks,
                    completedFiles = 0,
                    totalFiles = totalFiles,
                ),
            )
        }
        withContext(Dispatchers.IO) {
            forEachWorkshopChunkInWorkers(chunks, maxConcurrentChunks, ::transfer)
        }
    }

    private suspend fun tryReuseCachedChunk(
        stageFile: File,
        chunk: ManifestChunk,
        downloaded: java.util.concurrent.atomic.AtomicLong,
        completedChunks: AtomicInteger,
        totalBytes: Long,
        totalChunks: Int,
        totalFiles: Int,
        emit: suspend (DownloadEvent) -> Unit,
    ): Boolean {
        if (!stageFile.exists()) {
            return false
        }

        if (!validateChunkFile(stageFile, chunk)) {
            stageFile.delete()
            return false
        }

        emit(
            DownloadEvent.Progress(
                writtenBytes = downloaded.addAndGet(stageFile.length()),
                totalBytes = totalBytes,
                completedChunks = completedChunks.incrementAndGet(),
                totalChunks = totalChunks,
                completedFiles = 0,
                totalFiles = totalFiles,
            ),
        )
        return true
    }

    private suspend fun downloadChunkWithRetries(
        depotId: UInt,
        serverSelector: SteamCdnServerSelector,
        requestCdnBytes: suspend (CdnServer, String) -> ByteArray,
        chunk: ManifestChunk,
        processChunk: suspend (ByteArray, ManifestChunk) -> ByteArray,
        serverStartOffset: Int = 0,
        received: AtomicLong,
        log: suspend (String) -> Unit,
    ): ByteArray {
        var lastError: Throwable? = null

        for (attempt in 1..MAX_CHUNK_DOWNLOAD_ATTEMPTS) {
            val triedHosts = mutableSetOf<String>()
            while (true) {
                currentCoroutineContext().ensureActive()
                val lease = serverSelector.acquire(
                    excludedHosts = triedHosts,
                    expectedBytes = chunk.compressedLength,
                    offset = serverStartOffset + attempt - 1,
                ) ?: break
                val server = lease.server
                triedHosts += server.host
                try {
                    val path = "depot/$depotId/chunk/${chunk.idHex}"
                    val fetch: suspend () -> ByteArray = { requestCdnBytes(server, path) }
                    val raw = batchTransfer?.withChunkRequest(fetch) ?: fetch()
                    received.addAndGet(raw.size.toLong())
                    val processed = processChunk(raw, chunk)
                    lease.succeeded(raw.size)
                    return processed
                } catch (error: Throwable) {
                    if (error is Error || error is CancellationException || error is InterruptedException ||
                        error is WorkshopSteamRateLimitedException || error is MissingWorkshopDepotKeyException
                    ) {
                        lease.cancelled()
                        throw error
                    }
                    lease.failed()
                    lastError = error
                    log("Chunk ${chunk.idHex} failed from ${server.host}: ${error.fullMessage()}")
                }
            }

            if (attempt < MAX_CHUNK_DOWNLOAD_ATTEMPTS) {
                log("Retrying chunk ${chunk.idHex} (${attempt + 1}/$MAX_CHUNK_DOWNLOAD_ATTEMPTS)")
                delay(CHUNK_RETRY_DELAY_MILLIS * attempt)
            }
        }

        throw WorkshopDownloadException(
            lastError?.fullMessage()?.let { "Failed to download chunk ${chunk.idHex}: $it" }
                ?: "Failed to download chunk ${chunk.idHex}",
            lastError,
        )
    }

    private suspend fun assembleFiles(
        manifest: DepotManifest,
        outputDir: File,
        stageDir: File,
        totalBytes: Long,
        totalChunks: Int,
        totalFiles: Int,
        diskWrites: AtomicLong,
        emit: suspend (DownloadEvent) -> Unit,
        log: suspend (String) -> Unit,
    ) {
        var completedFiles = 0
        var assembledBytes = 0L
        var lastReport = System.nanoTime()
        suspend fun reportAssembly() = emit(DownloadEvent.Progress(
            totalBytes, totalBytes, totalChunks, totalChunks, completedFiles, totalFiles,
            writeProgressBytes = totalBytes + assembledBytes,
        ))
        manifest.files.forEach { file ->
            currentCoroutineContext().ensureActive()
            if (!file.linkTarget.isNullOrBlank()) {
                log("Skipping symlink-like manifest entry ${file.path} -> ${file.linkTarget}")
                return@forEach
            }

            val preparedEntry = WorkshopOutputPathManager.prepare(
                outputDir = outputDir,
                manifest = manifest,
                file = file,
            )
            if (preparedEntry is PreparedManifestEntry.DirectoryEntry) {
                log("Created directory entry ${file.path}")
                return@forEach
            }
            val target = (preparedEntry as PreparedManifestEntry.FileEntry).target

            val existingValidation = target
                .takeIf { it.exists() && it.length() == file.size }
                ?.let { WorkshopFileIntegrityVerifier.assess(it, file) }
            val reuse = existingValidation != null && existingValidation !is AssembledFileValidation.Invalid
            val beforeFile = assembledBytes
            if (existingValidation is AssembledFileValidation.ChunkVerifiedHashMismatch) {
                log(
                    "Reusing ${file.path} despite SHA-1 mismatch because all chunk ranges validated " +
                        "expected=${existingValidation.expectedShaHex} actual=${existingValidation.actualShaHex}",
                )
            }
            if (!reuse) {
                RandomAccessFile(target, "rw").use { output ->
                    output.setLength(file.size)
                    file.chunks.forEach { chunk ->
                        val chunkFile = File(stageDir, "${chunk.idHex}.chunk")
                        output.seek(chunk.offset)
                        chunkFile.inputStream().buffered().use { input ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                if (Thread.currentThread().isInterrupted) throw InterruptedException("SteamPipe workshop download interrupted")
                                val read = input.read(buffer)
                                if (read == -1) {
                                    break
                                }
                                output.write(buffer, 0, read)
                                diskWrites.addAndGet(read.toLong())
                                assembledBytes += read
                                val now = System.nanoTime()
                                if (now - lastReport >= 500_000_000L) {
                                    reportAssembly()
                                    lastReport = now
                                }
                            }
                        }
                    }
                }

                verifyAssembledWorkshopFile(target, file, log)
            }

            emit(
                DownloadEvent.FileCompleted(
                    DownloadedFileInfo(
                        relativePath = file.path,
                        sizeBytes = target.length(),
                        modifiedEpochMillis = target.lastModified(),
                    ),
                ),
            )
            completedFiles += 1
            // A verified existing file satisfies the plan without increasing disk I/O.
            assembledBytes = beforeFile + file.size
            reportAssembly()
        }
    }

    private fun unzipSingleEntry(zipBytes: ByteArray): ByteArray {
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zip ->
            val entry = zip.nextEntry ?: throw WorkshopDownloadException("Zip payload was empty")
            val output = ByteArrayOutputStream()
            zip.copyTo(output)
            zip.closeEntry()
            return output.toByteArray()
        }
    }

    private fun validateChunkFile(file: File, chunk: ManifestChunk): Boolean {
        if (!file.isFile || file.length() != chunk.uncompressedLength.toLong()) {
            return false
        }
        file.inputStream().buffered().use { input ->
            val checksum = steamAdler32(input)
            return checksum == chunk.checksum
        }
    }

    private fun writeAtomically(target: File, bytes: ByteArray) {
        val temp = File(target.parentFile, "${target.name}.tmp")
        temp.writeBytes(bytes)
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
    }

    companion object {
        const val DEFAULT_MAX_CONCURRENT_CHUNKS = 4
        private const val MAX_CONCURRENT_MANIFEST_REQUESTS = 3
        private const val DEFAULT_MANIFEST_HEDGE_DELAY_MS = 1_500L
        private const val MAX_CHUNK_DOWNLOAD_ATTEMPTS = 3
        private const val CHUNK_RETRY_DELAY_MILLIS = 750L
        private const val MANIFEST_REQUEST_TIMEOUT_MS = 20_000L
        private const val CHUNK_REQUEST_TIMEOUT_MS = 30_000L
    }
}

private const val STEAM_RESULT_RATE_LIMIT_EXCEEDED = 84
private const val STEAM_RESULT_ACCOUNT_LOGIN_DENIED_THROTTLE = 87

private fun Throwable.fullMessage(): String = buildString {
    append(this@fullMessage::class.simpleName ?: "Error")
    message?.takeIf(String::isNotBlank)?.let { append(": ").append(it) }
    cause?.let { cause ->
        append("; caused by ")
        append(cause::class.simpleName ?: "Error")
        cause.message?.takeIf(String::isNotBlank)?.let { append(": ").append(it) }
    }
}

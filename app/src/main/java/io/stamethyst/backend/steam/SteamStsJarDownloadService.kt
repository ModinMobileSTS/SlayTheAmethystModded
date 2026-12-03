package io.stamethyst.backend.steam

import android.content.Context
import io.stamethyst.backend.fs.FileTreeCleaner
import io.stamethyst.backend.steamcloud.SteamCloudAcceleratedHttp
import io.stamethyst.backend.steamcloud.SteamCloudAuthStore
import io.stamethyst.backend.workshop.SharedSteamCmSessions
import io.stamethyst.backend.workshop.WorkshopSteamClientIdentity
import io.stamethyst.config.CloudControlConfig
import io.stamethyst.ui.preferences.LauncherPreferences
import java.io.File
import io.stamethyst.config.RuntimePaths
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.Call
import top.apricityx.workshop.steam.protocol.CmServer
import top.apricityx.workshop.steam.protocol.SessionContext
import top.apricityx.workshop.steam.protocol.SteamAccountSession
import top.apricityx.workshop.steam.protocol.SteamAppProductInfo
import top.apricityx.workshop.steam.protocol.SteamCmSession
import top.apricityx.workshop.steam.protocol.SteamDirectoryClient
import top.apricityx.workshop.workshop.SteamDepotFileDownloadProgress
import top.apricityx.workshop.workshop.SteamDepotFileDownloadRequest
import top.apricityx.workshop.workshop.SteamDepotSingleFileDownloader
import `in`.dragonbra.javasteam.types.KeyValue
import `in`.dragonbra.javasteam.util.stream.MemoryStream

enum class SteamStsJarDownloadPhase {
    CONNECTING,
    RESOLVING,
    DOWNLOADING,
}

data class SteamStsJarDownloadProgress(
    val phase: SteamStsJarDownloadPhase,
    val progressPercent: Int? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long? = null,
    val receivedBytes: Long? = null,
    val diskWriteBytes: Long? = null,
    val writeProgressBytes: Long? = null,
    val completedChunks: Int? = null,
    val totalChunks: Int? = null,
    val depotId: UInt? = null,
)

internal data class SteamStsDepotCandidate(
    val appId: UInt,
    val depotId: UInt,
    val manifestId: ULong,
    val branch: String,
)

internal const val STEAMWORKS_COMMON_REDISTRIBUTABLES_APP_ID: UInt = 228980u

/** Steamworks shared runtime depots never contain the game desktop JAR. */
internal fun isSteamworksCommonRedistributableCandidate(candidate: SteamStsDepotCandidate): Boolean =
    candidate.appId == STEAMWORKS_COMMON_REDISTRIBUTABLES_APP_ID

internal class SteamAnonymousDepotAccessException(
    message: String,
    cause: Throwable,
) : IOException(message, cause)

internal class SteamStsJarDownloadService(
    private val context: Context,
    private val client: Call.Factory = SteamCloudAcceleratedHttp.createClient(
        context = context,
        connectTimeoutMs = 15_000L,
        readTimeoutMs = 60_000L,
        callTimeoutMs = 120_000L,
        enabled = true,
        enabledProvider = { LauncherPreferences.isWorkshopWattAccelerationEnabled(context) },
    ),
) {
    fun downloadDesktopJar(
        onProgress: (SteamStsJarDownloadProgress) -> Unit,
        waitIfPaused: suspend () -> Unit = {},
        onFallbackToAnonymousDueToUnowned: () -> Unit = {},
    ): File = runBlocking {
        val cachedOwnership = SteamStsOwnershipService.cachedResultForCurrentAccount(context)
        if (cachedOwnership?.status == SteamStsOwnershipStatus.NOT_OWNED) {
            SteamStsOwnershipService.notifyUnownedForCurrentAccountIfNeeded(context)
            onFallbackToAnonymousDueToUnowned()
            return@runBlocking downloadDesktopJarInternal(
                authenticated = false,
                onProgress = onProgress,
                waitIfPaused = waitIfPaused,
            )
        }
        downloadDesktopJarInternal(
            authenticated = true,
            onProgress = onProgress,
            waitIfPaused = waitIfPaused,
            onFallbackToAnonymousDueToUnowned = onFallbackToAnonymousDueToUnowned,
        )
    }

    fun downloadDesktopJarWithoutAuth(
        onProgress: (SteamStsJarDownloadProgress) -> Unit,
        waitIfPaused: suspend () -> Unit = {},
    ): File = runBlocking {
        downloadDesktopJarInternal(
            authenticated = false,
            onProgress = onProgress,
            waitIfPaused = waitIfPaused,
        )
    }

    private suspend fun downloadDesktopJarInternal(
        authenticated: Boolean,
        onProgress: (SteamStsJarDownloadProgress) -> Unit,
        waitIfPaused: suspend () -> Unit,
        onFallbackToAnonymousDueToUnowned: () -> Unit = {},
    ): File {
        waitIfPaused()
        onProgress(SteamStsJarDownloadProgress(phase = SteamStsJarDownloadPhase.CONNECTING, progressPercent = 0))
        val identity = WorkshopSteamClientIdentity(context)
        val authMaterial = if (authenticated) readSteamAuthMaterial() else null
        val account = authMaterial?.let { toSteamAccountSession(it, identity) }
        val accountEpoch = if (authenticated) SteamCmAccountEpoch.read(context) else ""
        // Directory lookups are plain HTTPS to api.steampowered.com and gate every
        // download, so they use the accelerated client. CM websocket sessions use
        // it too, allowing WATT to route steamserver.net endpoints.
        val directoryClient = SteamCmDirectoryCache.directoryClient(context, client)
        val outputFile = prepareOutputFile()

        var fallbackToAnonymous = false
        var verifiedPrimaryDepotKey: ByteArray? = null

        val sessionProvider: () -> SteamCmSession = {
            if (authenticated) {
                SharedSteamCmSessions.forProcess(context).asCmSession()
            } else {
                // Always use an isolated anonymous CM transport so a logged-in account
                // in SharedSteamCmSessions never hijacks anonymous downloads.
                identity.createSession(client)
            }
        }

        val downloadedFile: File? = sessionProvider().use { session ->
            waitIfPaused()
            val cmServers = directoryClient.loadServers()
            waitIfPaused()
            connectSession(session, cmServers, account)
            waitIfPaused()
            onProgress(SteamStsJarDownloadProgress(phase = SteamStsJarDownloadPhase.RESOLVING, progressPercent = 0))
            if (authenticated && authMaterial != null) {
                val ownership = SteamStsOwnershipService.checkOwnershipOnConnectedSession(
                    session = session,
                    steamId64 = authMaterial.steamId64,
                    credentialRevision = authMaterial.credentialRevision,
                    cmAccountEpoch = accountEpoch,
                )
                if (ownership.status == SteamStsOwnershipStatus.NOT_OWNED) {
                    SteamStsOwnershipService.notifyUnownedIfNeeded(
                        accountName = authMaterial.accountName,
                        steamId64 = authMaterial.steamId64,
                        credentialRevision = authMaterial.credentialRevision,
                        cmAccountEpoch = accountEpoch,
                    )
                    fallbackToAnonymous = true
                    return@use null
                }
                if (ownership.status == SteamStsOwnershipStatus.OWNED) {
                    verifiedPrimaryDepotKey = ownership.depotKey
                }
            }
            val appInfo = parseAppInfo(session.requestAppProductInfo(STS_APP_ID))
            val depotKeys = SteamStsDepotKeyResolver(
                currentSettings = CloudControlConfig::current,
                refreshSettings = { withContext(Dispatchers.IO) { CloudControlConfig.refreshBlocking(context) } },
            )
            val candidates = resolveDepotCandidates(
                session = session,
                appId = STS_APP_ID,
                appInfo = appInfo,
                visitedAppIds = linkedSetOf(),
            )
                .filterNot(::isSteamworksCommonRedistributableCandidate)
                .filterNot { it.depotId in EXCLUDED_DEPOT_IDS }
                .sortedWith(
                    compareBy<SteamStsDepotCandidate> { preferredDepotRank(it.depotId) }
                        .thenBy { it.depotId.toLong() }
                )
            if (candidates.isEmpty()) {
                throw IOException("Steam appinfo did not expose any public depot manifests for app=$STS_APP_ID")
            }

            val downloader = SteamDepotSingleFileDownloader(
                client = client,
                directoryClient = directoryClient,
                sessionFactory = {
                    if (authenticated) {
                        SharedSteamCmSessions.forProcess(context).asCmSession()
                    } else {
                        NonClosingAnonymousCmSession(session)
                    }
                },
                sessionConnector = { downloadSession, servers ->
                    connectSession(downloadSession, servers, account)
                },
                maxConcurrentChunks = LauncherPreferences.readWorkshopDownloadThreads(context),
            )
            var lastError: Throwable? = null
            var anonymousAccessError: Throwable? = null
            var authenticatedAccessDenied = false
            for (candidate in candidates) {
                var depotKeyError: Throwable? = null
                try {
                    waitIfPaused()
                    outputFile.delete()
                    return@use depotKeys.withCloudKey(candidate) { cloudKey ->
                        val preloadedKey = if (candidate.appId == STS_APP_ID &&
                            candidate.depotId == SteamStsOwnershipService.STS_PRIMARY_DEPOT_ID
                        ) {
                            verifiedPrimaryDepotKey
                        } else {
                            null
                        }
                        val depotKey = preloadedKey
                            ?: cloudKey
                            ?: runCatching {
                                session.requestDepotDecryptionKey(
                                    appId = candidate.appId,
                                    depotId = candidate.depotId,
                                )
                            }.onFailure { error ->
                                if (error is CancellationException || error is InterruptedException) throw error
                                depotKeyError = error
                            }.getOrNull()
                        downloader.download(
                            request = SteamDepotFileDownloadRequest(
                                appId = candidate.appId,
                                depotId = candidate.depotId,
                                manifestId = candidate.manifestId,
                                branch = candidate.branch,
                                fileName = STS_DESKTOP_JAR_FILE_NAME,
                                outputFile = outputFile,
                                depotKey = depotKey,
                            ),
                            emitProgress = { progress ->
                                onProgress(progress.toStsJarProgress(candidate.depotId))
                            },
                            waitIfPaused = waitIfPaused,
                            cmServers = cmServers,
                        )
                    }
                } catch (error: Throwable) {
                    if (error is CancellationException || error is InterruptedException) throw error
                    val candidateFailure = buildCandidateFailure(candidate, depotKeyError, error)
                    lastError = candidateFailure
                    if (!authenticated && isAnonymousDepotAccessFailure(depotKeyError, error)) {
                        anonymousAccessError = candidateFailure
                    } else if (authenticated &&
                        (depotKeyError?.let(SteamStsOwnershipService::isOwnershipAccessDeniedError) == true ||
                            SteamStsOwnershipService.isOwnershipAccessDeniedError(error))
                    ) {
                        authenticatedAccessDenied = true
                    }
                }
            }
            if (authenticated && authenticatedAccessDenied && authMaterial != null) {
                SteamStsOwnershipService.notifyUnownedIfNeeded(
                    accountName = authMaterial.accountName,
                    steamId64 = authMaterial.steamId64,
                    credentialRevision = authMaterial.credentialRevision,
                    cmAccountEpoch = accountEpoch,
                )
                fallbackToAnonymous = true
                return@use null
            }
            anonymousAccessError?.let { error ->
                throw SteamAnonymousDepotAccessException(
                    "Steam anonymous access cannot download encrypted depot content: ${error.message}",
                    error,
                )
            }
            throw IOException(
                "Failed to download $STS_DESKTOP_JAR_FILE_NAME from Steam depots: " +
                    (lastError?.message ?: "all depot candidates failed"),
                lastError,
            )
        }

        if (downloadedFile != null) {
            return downloadedFile
        }
        if (fallbackToAnonymous) {
            onFallbackToAnonymousDueToUnowned()
            return downloadDesktopJarInternal(
                authenticated = false,
                onProgress = onProgress,
                waitIfPaused = waitIfPaused,
            )
        }
        throw IOException("Failed to download $STS_DESKTOP_JAR_FILE_NAME from Steam depots")
    }

    private fun buildCandidateFailure(
        candidate: SteamStsDepotCandidate,
        depotKeyError: Throwable?,
        downloadError: Throwable,
    ): IOException {
        val detail = buildString {
            append("candidate app=")
            append(candidate.appId)
            append(" depot=")
            append(candidate.depotId)
            append(" manifest=")
            append(candidate.manifestId)
            depotKeyError?.message?.trim()?.takeIf(String::isNotBlank)?.let { keyMessage ->
                append("; depot key unavailable: ")
                append(keyMessage)
            }
            downloadError.message?.trim()?.takeIf(String::isNotBlank)?.let { downloadMessage ->
                append("; download failed: ")
                append(downloadMessage)
            }
        }
        return IOException(detail, downloadError)
    }

    private fun isAnonymousDepotAccessFailure(
        depotKeyError: Throwable?,
        downloadError: Throwable,
    ): Boolean {
        val keyMessage = depotKeyError?.message.orEmpty()
        val downloadMessage = downloadError.message.orEmpty()
        return keyMessage.contains("EResult=15") &&
            downloadMessage.contains("encrypted filenames", ignoreCase = true) &&
            downloadMessage.contains("no depot key", ignoreCase = true)
    }

    private suspend fun connectSession(
        session: SteamCmSession,
        servers: List<CmServer>,
        account: SteamAccountSession?,
    ): SessionContext {
        return if (account != null) {
            session.connectWithRefreshToken(servers, account)
        } else {
            session.connectAnonymous(servers)
        }
    }

    private fun readSteamAuthMaterial(): SteamCloudAuthStore.SavedAuthMaterial =
        SteamCloudAuthStore.readCmAuthMaterial(context)
            ?: throw IOException("Steam account is not logged in")

    private fun toSteamAccountSession(
        auth: SteamCloudAuthStore.SavedAuthMaterial,
        identity: WorkshopSteamClientIdentity,
    ): SteamAccountSession {
        val steamId = auth.steamId64.toLongOrNull() ?: 0L
        if (steamId <= 0L) {
            throw IOException("Steam account session is missing SteamID64")
        }
        return SteamAccountSession(
            accountName = auth.accountName,
            steamId = steamId,
            refreshToken = auth.refreshToken,
            machineName = identity.machineName,
        )
    }

    private class NonClosingAnonymousCmSession(
        private val delegate: SteamCmSession,
    ) : SteamCmSession by delegate {
        override suspend fun connect(servers: List<CmServer>) {
            if (delegate.currentSession.value == null) {
                delegate.connectAnonymous(servers)
            }
        }

        override suspend fun connectAnonymous(servers: List<CmServer>): SessionContext =
            delegate.currentSession.value ?: delegate.connectAnonymous(servers)

        override fun close() = Unit
    }

    private fun prepareOutputFile(): File {
        val outputDir = quickStartSteamCacheDir(context).apply {
            if (!exists() && !mkdirs()) {
                throw IOException("Failed to create Steam quick-start cache directory: $absolutePath")
            }
        }
        return File(outputDir, STS_DESKTOP_JAR_FILE_NAME)
    }

    private fun parseAppInfo(productInfo: SteamAppProductInfo): KeyValue {
        val root = KeyValue()
        val bufferSize = productInfo.buffer.size.let { size ->
            if (size > 0 && productInfo.buffer[size - 1] == 0.toByte()) size - 1 else size
        }
        MemoryStream(productInfo.buffer, 0, bufferSize).use { stream ->
            if (!root.readAsText(stream)) {
                throw IOException("Failed to parse Steam appinfo for app=${productInfo.appId}")
            }
        }
        return root
    }

    private suspend fun resolveDepotCandidates(
        session: top.apricityx.workshop.steam.protocol.SteamCmSession,
        appId: UInt,
        appInfo: KeyValue,
        visitedAppIds: LinkedHashSet<UInt>,
    ): List<SteamStsDepotCandidate> {
        if (!visitedAppIds.add(appId)) {
            return emptyList()
        }
        if (appId == STEAMWORKS_COMMON_REDISTRIBUTABLES_APP_ID) {
            return emptyList()
        }
        val depots = appInfo.child("depots") ?: return emptyList()
        val candidates = mutableListOf<SteamStsDepotCandidate>()
        for (depot in depots.children) {
            val depotId = depot.name.trim().toUIntOrNull() ?: continue
            val manifestId = depot.child("manifests")
                ?.child(DEFAULT_BRANCH)
                ?.child("gid")
                ?.asManifestId()
            if (manifestId != null) {
                candidates += SteamStsDepotCandidate(
                    appId = appId,
                    depotId = depotId,
                    manifestId = manifestId,
                    branch = DEFAULT_BRANCH,
                )
                continue
            }

            val depotFromApp = depot.child("depotfromapp")?.asAppId()
                ?.takeIf { it != appId }
                ?: continue
            if (depotFromApp == STEAMWORKS_COMMON_REDISTRIBUTABLES_APP_ID) {
                continue
            }
            val parentInfo = parseAppInfo(session.requestAppProductInfo(depotFromApp))
            candidates += resolveDepotCandidates(
                session = session,
                appId = depotFromApp,
                appInfo = parentInfo,
                visitedAppIds = visitedAppIds,
            ).filter { it.depotId == depotId }
        }
        return candidates
    }

    private fun SteamDepotFileDownloadProgress.toStsJarProgress(
        depotId: UInt? = null,
    ): SteamStsJarDownloadProgress =
        SteamStsJarDownloadProgress(
            phase = SteamStsJarDownloadPhase.DOWNLOADING,
            progressPercent = progressPercent,
            downloadedBytes = writtenBytes,
            totalBytes = totalBytes,
            receivedBytes = receivedBytes,
            diskWriteBytes = diskWriteBytes,
            writeProgressBytes = writeProgressBytes,
            completedChunks = completedChunks,
            totalChunks = totalChunks,
            depotId = depotId,
        )

    private fun KeyValue.child(name: String): KeyValue? = get(name).takeIf { it != KeyValue.INVALID }

    private fun KeyValue.asManifestId(): ULong? {
        asString()?.trim()?.toULongOrNull()?.let { return it }
        val value = asLong(0L)
        return value.takeIf { it > 0L }?.toULong()
    }

    private fun KeyValue.asAppId(): UInt? {
        asString()?.trim()?.toUIntOrNull()?.let { return it }
        val value = asInteger(0)
        return value.takeIf { it > 0 }?.toUInt()
    }

    private fun preferredDepotRank(depotId: UInt): Int {
        val index = PREFERRED_DEPOT_IDS.indexOf(depotId)
        return if (index >= 0) index else Int.MAX_VALUE
    }

    companion object {
        private const val STS_DESKTOP_JAR_FILE_NAME = "desktop-1.0.jar"
        private const val QUICK_START_STEAM_CACHE_DIR = "quickstart-steam"
        private const val DEFAULT_BRANCH = "public"
        private val STS_APP_ID = 646570u
        private val PREFERRED_DEPOT_IDS = listOf(646571u, 646574u, 646572u, 646573u, 646570u)
        private val EXCLUDED_DEPOT_IDS = setOf(877621u)

        fun clearQuickStartSteamCache(context: Context): Boolean {
            val cacheDir = quickStartSteamCacheDir(context)
            return FileTreeCleaner.deleteRecursively(cacheDir)
        }

        private fun quickStartSteamCacheDir(context: Context): File =
            RuntimePaths.workshopQuickStartSteamRoot(context)
    }
}

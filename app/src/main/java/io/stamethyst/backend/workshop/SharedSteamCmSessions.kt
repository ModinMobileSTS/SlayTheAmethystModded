package io.stamethyst.backend.workshop

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.FileObserver
import io.stamethyst.backend.steam.RemoteSteamCmSession
import io.stamethyst.backend.steam.SteamCmAccountEpoch
import io.stamethyst.backend.steam.SteamCmBinderClient
import io.stamethyst.backend.steam.SteamCmDirectoryCache
import io.stamethyst.backend.steam.SteamCmLoginFailureNotice
import io.stamethyst.backend.steam.SteamCmSelectionPolicy
import io.stamethyst.backend.steam.SteamCmSessionService
import io.stamethyst.backend.steam.SteamLoginGate
import io.stamethyst.backend.steamcloud.SteamCloudAcceleratedHttp
import io.stamethyst.backend.steamcloud.SteamCloudAtomicFileStore
import io.stamethyst.backend.steamcloud.SteamCloudAuthStore
import io.stamethyst.backend.steamcloud.SteamFriendsSyncService
import io.stamethyst.backend.steamcloud.SteamUserStatsSyncService
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import top.apricityx.workshop.steam.protocol.SharedSteamCmSession
import top.apricityx.workshop.steam.protocol.SteamAccountSession
import top.apricityx.workshop.steam.protocol.SteamDirectoryClient
import top.apricityx.workshop.steam.protocol.isSteamCmCredentialRejection

/**
 * Holds the process's entry point into the app-wide shared CM connection.
 *
 * The `:steamcloud` process hosts the single authoritative [OkHttpSteamCmSession]
 * via [SteamCmSessionService]. The main launcher process and `:game` process borrow
 * that single connection over Binder through [RemoteSteamCmSession] so the entire app
 * performs one `ClientLogon` instead of opening separate concurrent CM connections per process.
 */
private const val UNSET_CREDENTIAL_REVISION = -1L

internal object SharedSteamCmSessions {
    private const val HOST_PROCESS_SUFFIX = ":steamcloud"
    private const val NETWORK_CACHE_GENERATION_FILE_NAME = "steam-cm-network-cache-generation"

    @Volatile
    private var instance: SharedSteamCmSession? = null
    private var epoch: String? = null
    private var networkCacheGeneration: String? = null
    private var credentialRevision: Long = UNSET_CREDENTIAL_REVISION
    private var observer: FileObserver? = null

    @JvmStatic
    fun forProcess(context: Context): SharedSteamCmSession =
        if (isHostProcess(context)) forHostProcess(context) else forClientProcess(context)

    @JvmStatic
    internal fun forHostProcess(context: Context): SharedSteamCmSession = synchronized(this) {
        val appContext = context.applicationContext ?: context
        ensureEpochWatcher(appContext)
        val currentEpoch = SteamCmAccountEpoch.read(appContext)
        val currentNetworkGen = readNetworkCacheGeneration(appContext)
        val currentCredentialRevision = readCurrentCredentialRevision(appContext)
        if (epoch != currentEpoch ||
            networkCacheGeneration != currentNetworkGen ||
            credentialRevision != currentCredentialRevision
        ) {
            invalidateLocalHostSession()
        }
        instance ?: createHostShared(appContext, currentEpoch).also {
            instance = it
            epoch = currentEpoch
            networkCacheGeneration = currentNetworkGen
            credentialRevision = currentCredentialRevision
            SteamCmSessionService.attachHostSessionIfRunning(it)
        }
    }

    private fun forClientProcess(context: Context): SharedSteamCmSession = synchronized(this) {
        val appContext = context.applicationContext ?: context
        ensureEpochWatcher(appContext)
        val currentEpoch = SteamCmAccountEpoch.read(appContext)
        val currentNetworkGen = readNetworkCacheGeneration(appContext)
        val currentCredentialRevision = readCurrentCredentialRevision(appContext)
        if (epoch != currentEpoch ||
            networkCacheGeneration != currentNetworkGen ||
            credentialRevision != currentCredentialRevision
        ) {
            invalidateProcessSession()
            SteamCmDirectoryCache.clearMemoryCache()
            SteamCmSelectionPolicy.clearMemoryCache()
        }
        instance ?: createClientShared(appContext, currentEpoch).also {
            instance = it
            epoch = currentEpoch
            networkCacheGeneration = currentNetworkGen
            credentialRevision = currentCredentialRevision
        }
    }

    private fun readCurrentCredentialRevision(appContext: Context): Long =
        runCatching { SteamCloudAuthStore.readCmAuthMaterial(appContext)?.credentialRevision }
            .getOrNull() ?: UNSET_CREDENTIAL_REVISION

    private fun ensureEpochWatcher(appContext: Context) {
        if (observer != null) return
        @Suppress("DEPRECATION")
        val watcher = object : FileObserver(appContext.filesDir.path, MOVED_TO or CLOSE_WRITE or DELETE) {
            override fun onEvent(event: Int, path: String?) {
                if (path == SteamCmAccountEpoch.FILE_NAME) synchronized(this@SharedSteamCmSessions) {
                    if (runCatching { epoch != SteamCmAccountEpoch.read(appContext) }.getOrDefault(true)) {
                        invalidateProcessSession()
                    }
                } else if (path == NETWORK_CACHE_GENERATION_FILE_NAME) synchronized(this@SharedSteamCmSessions) {
                    if (runCatching { networkCacheGeneration != readNetworkCacheGeneration(appContext) }.getOrDefault(true)) {
                        if (isHostProcess(appContext)) {
                            invalidateLocalHostSession()
                        } else {
                            invalidateProcessSession()
                            SteamCmDirectoryCache.clearMemoryCache()
                            SteamCmSelectionPolicy.clearMemoryCache()
                        }
                    }
                }
            }
        }
        observer = watcher
        watcher.startWatching()
    }

    /**
     * Drops the shared transport after logout or credential wipes so the next
     * connect performs a fresh logon instead of riding stale credentials.
     */
    @JvmStatic
    @Synchronized
    fun invalidateProcessSession() {
        instance?.invalidate()
        instance = null
        SteamFriendsSyncService.clearSessionMemoryState()
        SteamUserStatsSyncService.clearSessionMemoryState()
    }

    @Synchronized
    internal fun invalidateLocalHostSession() {
        invalidateProcessSession()
        SteamCmDirectoryCache.clearMemoryCache()
        SteamCmSelectionPolicy.clearMemoryCache()
    }

    /**
     * Clears persisted and in-memory CM directory/selection caches and resets any live
     * shared CM transport (including `:steamcloud` via IPC) so the next connect re-fetches
     * and re-probes fresh CM servers.
     */
    @JvmStatic
    fun invalidateForNetworkCacheClear(context: Context) {
        val appContext = context.applicationContext ?: context
        SteamCmDirectoryCache.clearCache(appContext)
        SteamCmSelectionPolicy.clearCache(appContext)
        val nextGen = bumpNetworkCacheGeneration(appContext)
        synchronized(this) {
            networkCacheGeneration = nextGen
            if (isHostProcess(appContext)) {
                invalidateLocalHostSession()
            } else if (instance != null) {
                invalidateProcessSession()
            }
        }
    }

    private fun networkCacheGenerationFile(appContext: Context): File =
        File(appContext.filesDir, NETWORK_CACHE_GENERATION_FILE_NAME)

    private fun readNetworkCacheGeneration(appContext: Context): String =
        runCatching { networkCacheGenerationFile(appContext).takeIf(File::isFile)?.readText().orEmpty().trim() }
            .getOrDefault("")

    private fun bumpNetworkCacheGeneration(appContext: Context): String {
        val next = UUID.randomUUID().toString()
        runCatching {
            SteamCloudAtomicFileStore.writeTextWithoutBackup(networkCacheGenerationFile(appContext), next)
        }
        return next
    }

    internal fun isHostProcess(context: Context): Boolean {
        val processName = currentProcessName().orEmpty()
        return processName.endsWith(HOST_PROCESS_SUFFIX)
    }

    private fun currentProcessName(): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { Application.getProcessName() }.getOrNull()?.takeIf(String::isNotBlank)?.let { return it }
        }
        return runCatching {
            File("/proc/self/cmdline").readText().substringBefore('\u0000').trim()
        }.getOrNull()?.takeIf(String::isNotBlank)
    }

    private fun createHostShared(appContext: Context, sessionEpoch: String): SharedSteamCmSession {
        val identity = WorkshopSteamClientIdentity(appContext)
        val cmHttpClient = SteamCloudAcceleratedHttp.createClient(
            context = appContext,
            connectTimeoutMs = 40_000L,
            readTimeoutMs = 60_000L,
            callTimeoutMs = 60_000L,
        ).configure {
            // Detect half-open sockets after Android suspends background networking.
            pingInterval(30L, TimeUnit.SECONDS)
        }
        val revision = AtomicLong(UNSET_CREDENTIAL_REVISION)
        val loginGate = SteamLoginGate.cmGate(
            context = appContext,
            sessionEpoch = sessionEpoch,
            revisionProvider = { revision.get().takeIf { it >= 0L } },
        )
        val shared = SharedSteamCmSession(
            sessionFactory = {
                identity.createSession(
                    cmHttpClient,
                    accountValidator = { account ->
                        val auth = SteamCloudAuthStore.readCmAuthMaterial(appContext)
                        if (SteamCmAccountEpoch.read(appContext) != sessionEpoch || auth == null ||
                            auth.steamId64 != account.steamId.toString() || auth.refreshToken != account.refreshToken) false
                        else {
                            revision.compareAndSet(UNSET_CREDENTIAL_REVISION, auth.credentialRevision)
                            revision.get() == auth.credentialRevision
                        }
                    },
                    onAccountLogonFailure = { account, error ->
                        if (error.isSteamCmCredentialRejection()) {
                            revision.get().takeIf { it >= 0L }?.let {
                                SteamCmLoginFailureNotice.report(appContext, account, it, sessionEpoch)
                            }
                        }
                    },
                    sessionValidator = { SteamCmAccountEpoch.read(appContext) == sessionEpoch },
                    loginGate = loginGate,
                )
            },
            accountProvider = {
                if (SteamCmAccountEpoch.read(appContext) != sessionEpoch) {
                    throw top.apricityx.workshop.steam.protocol.SteamSessionRevokedException()
                }
                readSharedAccount(appContext, identity)
            },
            loginGate = loginGate,
            fallbackServersProvider = { SteamCmDirectoryCache.loadServers(appContext, cmHttpClient) },
        )
        shared.addIncomingPacketListener { sessionContext, packet ->
            SteamFriendsSyncService.onCmPacket(appContext, shared, sessionContext, packet)
            SteamUserStatsSyncService.onCmPacket(sessionContext, packet)
        }
        return shared
    }

    private fun createClientShared(appContext: Context, sessionEpoch: String): SharedSteamCmSession {
        val identity = WorkshopSteamClientIdentity(appContext)
        val remoteRef = AtomicReference<RemoteSteamCmSession?>()
        val revision = AtomicLong(UNSET_CREDENTIAL_REVISION)
        val loginGate = SteamLoginGate.cmGate(
            context = appContext,
            sessionEpoch = sessionEpoch,
            revisionProvider = { revision.get().takeIf { it >= 0L } },
        )
        val shared = SharedSteamCmSession(
            sessionFactory = {
                RemoteSteamCmSession(SteamCmBinderClient(appContext)).also { remoteRef.set(it) }
            },
            accountProvider = {
                if (SteamCmAccountEpoch.read(appContext) != sessionEpoch) {
                    throw top.apricityx.workshop.steam.protocol.SteamSessionRevokedException()
                }
                val auth = SteamCloudAuthStore.readCmAuthMaterial(appContext)
                if (auth != null) {
                    revision.compareAndSet(UNSET_CREDENTIAL_REVISION, auth.credentialRevision)
                }
                readSharedAccount(appContext, identity)
            },
            loginGate = loginGate,
            onResetStaleTransport = { stale -> remoteRef.get()?.resetRemoteStaleTransport(stale) },
            onInvalidate = { remoteRef.getAndSet(null)?.invalidateRemoteHost() },
        )
        shared.addIncomingPacketListener { sessionContext, packet ->
            // `:steamcloud` owns disk persistence for SteamFriendsStore; remote processes
            // only update in-memory freshness timestamps and persona caches.
            SteamFriendsSyncService.onRemoteCmPacket(appContext, sessionContext, packet)
            SteamUserStatsSyncService.onCmPacket(sessionContext, packet)
        }
        return shared
    }

    private fun readSharedAccount(
        appContext: Context,
        identity: WorkshopSteamClientIdentity,
    ): SteamAccountSession? {
        val auth = SteamCloudAuthStore.readCmAuthMaterial(appContext)
            ?: return null
        if (auth.refreshToken.isBlank()) {
            return null
        }
        val steamId64 = auth.steamId64.trim().toLongOrNull()
            ?: 0L
        if (steamId64 <= 0L) {
            return null
        }
        return SteamAccountSession(
            accountName = auth.accountName,
            steamId = steamId64,
            refreshToken = auth.refreshToken,
            machineName = identity.machineName,
        )
    }
}

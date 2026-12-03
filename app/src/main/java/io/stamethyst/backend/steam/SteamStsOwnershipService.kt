package io.stamethyst.backend.steam

import android.content.Context
import android.util.Log
import io.stamethyst.backend.steamcloud.SteamCloudAcceleratedHttp
import io.stamethyst.backend.steamcloud.SteamCloudAuthStore
import io.stamethyst.backend.workshop.SharedSteamCmSessions
import io.stamethyst.backend.workshop.WorkshopSteamClientIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import top.apricityx.workshop.steam.protocol.SteamAccountSession
import top.apricityx.workshop.steam.protocol.SteamCmSession
import top.apricityx.workshop.steam.protocol.SteamDirectoryClient
import top.apricityx.workshop.steam.protocol.SteamSessionRevokedException

enum class SteamStsOwnershipStatus {
    OWNED,
    NOT_OWNED,
    UNKNOWN,
}

data class SteamStsOwnershipCheckResult(
    val status: SteamStsOwnershipStatus,
    val depotKey: ByteArray? = null,
    val failureDetail: String? = null,
)

data class SteamStsUnownedNotice(
    val accountName: String,
    val steamId64: String,
    val credentialRevision: Long,
)

internal object SteamStsOwnershipService {
    private const val TAG = "SteamStsOwnership"
    internal const val STS_APP_ID: UInt = 646570u
    internal const val STS_PRIMARY_DEPOT_ID: UInt = 646571u
    private const val DEFAULT_CHECK_TIMEOUT_MS = 12_000L

    private val ERESULT_15_REGEX = Regex("""\bEResult\s*=\s*15\b""", RegexOption.IGNORE_CASE)

    private data class AccountCacheKey(
        val steamId64: String,
        val credentialRevision: Long,
        val cmAccountEpoch: String,
    )

    private data class CachedOwnership(
        val key: AccountCacheKey,
        val status: SteamStsOwnershipStatus,
        val depotKey: ByteArray?,
    )

    private val lock = Any()
    private var cached: CachedOwnership? = null
    private var warnedKey: AccountCacheKey? = null

    private val _unownedNotice = MutableStateFlow<SteamStsUnownedNotice?>(null)
    val unownedNotice: StateFlow<SteamStsUnownedNotice?> = _unownedNotice.asStateFlow()

    fun clear() {
        synchronized(lock) {
            cached = null
            warnedKey = null
            _unownedNotice.value = null
        }
    }

    fun dismissUnownedNotice() {
        synchronized(lock) {
            _unownedNotice.value = null
        }
    }

    fun notifyUnownedForCurrentAccountIfNeeded(context: Context): Boolean {
        val appContext = context.applicationContext
        val auth = SteamCloudAuthStore.readCmAuthMaterial(appContext) ?: return false
        val epoch = SteamCmAccountEpoch.read(appContext)
        return notifyUnownedIfNeeded(
            accountName = auth.accountName,
            steamId64 = auth.steamId64,
            credentialRevision = auth.credentialRevision,
            cmAccountEpoch = epoch,
        )
    }

    internal fun notifyUnownedIfNeeded(
        accountName: String,
        steamId64: String,
        credentialRevision: Long,
        cmAccountEpoch: String,
    ): Boolean {
        val key = AccountCacheKey(
            steamId64 = steamId64.trim(),
            credentialRevision = credentialRevision,
            cmAccountEpoch = cmAccountEpoch,
        )
        synchronized(lock) {
            if (warnedKey == key) {
                return false
            }
            warnedKey = key
            _unownedNotice.value = SteamStsUnownedNotice(
                accountName = accountName.trim(),
                steamId64 = key.steamId64,
                credentialRevision = credentialRevision,
            )
            return true
        }
    }

    fun cachedResultForCurrentAccount(context: Context): SteamStsOwnershipCheckResult? {
        val appContext = context.applicationContext
        val auth = SteamCloudAuthStore.readCmAuthMaterial(appContext) ?: return null
        val key = AccountCacheKey(
            steamId64 = auth.steamId64.trim(),
            credentialRevision = auth.credentialRevision,
            cmAccountEpoch = SteamCmAccountEpoch.read(appContext),
        )
        return synchronized(lock) {
            val entry = cached?.takeIf { it.key == key } ?: return@synchronized null
            SteamStsOwnershipCheckResult(
                status = entry.status,
                depotKey = entry.depotKey?.copyOf(),
            )
        }
    }

    fun checkCurrentAccountOwnershipBlocking(
        context: Context,
        timeoutMs: Long = DEFAULT_CHECK_TIMEOUT_MS,
    ): SteamStsOwnershipCheckResult = runBlocking {
        checkCurrentAccountOwnership(context = context, timeoutMs = timeoutMs)
    }

    suspend fun checkCurrentAccountOwnership(
        context: Context,
        timeoutMs: Long = DEFAULT_CHECK_TIMEOUT_MS,
    ): SteamStsOwnershipCheckResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val auth = SteamCloudAuthStore.readCmAuthMaterial(appContext)
            ?: return@withContext SteamStsOwnershipCheckResult(
                status = SteamStsOwnershipStatus.UNKNOWN,
                failureDetail = "Steam account is not logged in",
            )
        val epoch = SteamCmAccountEpoch.read(appContext)
        val cacheKey = AccountCacheKey(
            steamId64 = auth.steamId64.trim(),
            credentialRevision = auth.credentialRevision,
            cmAccountEpoch = epoch,
        )
        synchronized(lock) {
            cached?.takeIf { it.key == cacheKey && it.status != SteamStsOwnershipStatus.UNKNOWN }
                ?.let { entry ->
                    return@withContext SteamStsOwnershipCheckResult(
                        status = entry.status,
                        depotKey = entry.depotKey?.copyOf(),
                    )
                }
        }
        val steamId = auth.steamId64.trim().toLongOrNull() ?: 0L
        if (steamId <= 0L || auth.refreshToken.isBlank()) {
            return@withContext SteamStsOwnershipCheckResult(
                status = SteamStsOwnershipStatus.UNKNOWN,
                failureDetail = "Steam account session is incomplete",
            )
        }
        val identity = WorkshopSteamClientIdentity(appContext)
        val account = SteamAccountSession(
            accountName = auth.accountName,
            steamId = steamId,
            refreshToken = auth.refreshToken,
            machineName = identity.machineName,
        )
        val httpClient = SteamCloudAcceleratedHttp.createClient(
            context = appContext,
            connectTimeoutMs = 15_000L,
            readTimeoutMs = 20_000L,
            callTimeoutMs = 30_000L,
        )
        val directoryClient = SteamCmDirectoryCache.directoryClient(appContext, httpClient)
        val result = withTimeoutOrNull(timeoutMs) {
            try {
                SharedSteamCmSessions.forProcess(appContext).asCmSession().use { session ->
                    val servers = if (session.currentSession.value != null) emptyList() else directoryClient.loadServers()
                    session.connectWithRefreshToken(servers, account)
                    checkOwnershipOnConnectedSession(
                        session = session,
                        steamId64 = auth.steamId64,
                        credentialRevision = auth.credentialRevision,
                        cmAccountEpoch = epoch,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: InterruptedException) {
                throw error
            } catch (error: SteamSessionRevokedException) {
                SteamStsOwnershipCheckResult(
                    status = SteamStsOwnershipStatus.UNKNOWN,
                    failureDetail = error.message,
                )
            } catch (error: Throwable) {
                Log.w(TAG, "Ownership check failed before depot key query", error)
                SteamStsOwnershipCheckResult(
                    status = classifyOwnershipDepotKeyError(error),
                    failureDetail = error.message ?: error.javaClass.simpleName,
                )
            }
        }
        result ?: SteamStsOwnershipCheckResult(
            status = SteamStsOwnershipStatus.UNKNOWN,
            failureDetail = "Ownership check timed out after ${timeoutMs}ms",
        )
    }

    suspend fun checkOwnershipOnConnectedSession(
        session: SteamCmSession,
        steamId64: String,
        credentialRevision: Long,
        cmAccountEpoch: String,
    ): SteamStsOwnershipCheckResult {
        val cacheKey = AccountCacheKey(
            steamId64 = steamId64.trim(),
            credentialRevision = credentialRevision,
            cmAccountEpoch = cmAccountEpoch,
        )
        synchronized(lock) {
            cached?.takeIf { it.key == cacheKey && it.status != SteamStsOwnershipStatus.UNKNOWN }
                ?.let { entry ->
                    return SteamStsOwnershipCheckResult(
                        status = entry.status,
                        depotKey = entry.depotKey?.copyOf(),
                    )
                }
        }
        return try {
            val depotKey = session.requestDepotDecryptionKey(
                appId = STS_APP_ID,
                depotId = STS_PRIMARY_DEPOT_ID,
            )
            if (depotKey.isNotEmpty()) {
                cacheDecision(cacheKey, SteamStsOwnershipStatus.OWNED, depotKey)
                SteamStsOwnershipCheckResult(
                    status = SteamStsOwnershipStatus.OWNED,
                    depotKey = depotKey.copyOf(),
                )
            } else {
                SteamStsOwnershipCheckResult(
                    status = SteamStsOwnershipStatus.UNKNOWN,
                    failureDetail = "Steam returned an empty depot key",
                )
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: InterruptedException) {
            throw error
        } catch (error: Throwable) {
            val status = classifyOwnershipDepotKeyError(error)
            if (status == SteamStsOwnershipStatus.NOT_OWNED) {
                cacheDecision(cacheKey, SteamStsOwnershipStatus.NOT_OWNED, null)
            } else {
                Log.w(TAG, "Ownership depot key check inconclusive: ${error.message}")
            }
            SteamStsOwnershipCheckResult(
                status = status,
                failureDetail = error.message ?: error.javaClass.simpleName,
            )
        }
    }

    internal fun recordOwnershipStatusForTest(
        steamId64: String,
        credentialRevision: Long,
        cmAccountEpoch: String,
        status: SteamStsOwnershipStatus,
        depotKey: ByteArray? = null,
    ) {
        cacheDecision(
            key = AccountCacheKey(
                steamId64 = steamId64.trim(),
                credentialRevision = credentialRevision,
                cmAccountEpoch = cmAccountEpoch,
            ),
            status = status,
            depotKey = depotKey,
        )
    }

    private fun cacheDecision(
        key: AccountCacheKey,
        status: SteamStsOwnershipStatus,
        depotKey: ByteArray?,
    ) {
        synchronized(lock) {
            cached = CachedOwnership(
                key = key,
                status = status,
                depotKey = depotKey?.copyOf(),
            )
        }
    }

    internal fun classifyOwnershipDepotKeyError(error: Throwable): SteamStsOwnershipStatus {
        val messages = collectCauseMessages(error)
        val denied = messages.any { message ->
            ERESULT_15_REGEX.containsMatchIn(message) ||
                message.contains("AccessDenied", ignoreCase = true)
        }
        return if (denied) SteamStsOwnershipStatus.NOT_OWNED else SteamStsOwnershipStatus.UNKNOWN
    }

    internal fun isOwnershipAccessDeniedError(error: Throwable): Boolean {
        val messages = collectCauseMessages(error)
        return messages.any { message ->
            ERESULT_15_REGEX.containsMatchIn(message) ||
                message.contains("AccessDenied", ignoreCase = true) ||
                message.contains("no manifest request code", ignoreCase = true) ||
                message.contains("Steam CDN request failed: 403", ignoreCase = true)
        }
    }

    private fun collectCauseMessages(error: Throwable): List<String> =
        generateSequence(error) { current -> current.cause?.takeUnless { it === current } }
            .mapNotNull { it.message?.trim()?.takeIf(String::isNotEmpty) }
            .toList()
}

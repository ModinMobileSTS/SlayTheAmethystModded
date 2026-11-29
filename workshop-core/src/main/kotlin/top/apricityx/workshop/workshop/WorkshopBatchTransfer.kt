package top.apricityx.workshop.workshop

import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import top.apricityx.workshop.steam.protocol.CdnServer
import top.apricityx.workshop.steam.protocol.CmServer
import top.apricityx.workshop.steam.protocol.SteamDirectoryClient
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Shared by a caller's download queue, independent of any individual item's version or session. */
class WorkshopBatchTransfer(maxConcurrentRequests: Int? = null) {
    private data class CachedCdnAuthToken(
        val token: String,
        val expiresAtEpochSeconds: Long,
    )

    private val chunkRequests = maxConcurrentRequests?.let(::Semaphore)
    private val cmDirectory = WorkshopDirectoryCache<CmServer>()
    private val publicCdnDirectory = WorkshopDirectoryCache<CdnServer>()
    private val depotKeys = ConcurrentHashMap<Pair<UInt, UInt>, ByteArray>()
    private val cdnAuthTokens = ConcurrentHashMap<Triple<UInt, UInt, String>, CachedCdnAuthToken>()

    internal suspend fun cmServers(client: SteamDirectoryClient) = cmDirectory.get { client.loadServers() }

    internal suspend fun publicCdnServers(client: SteamDirectoryClient) = publicCdnDirectory.get { client.loadContentServers() }

    internal fun cachedDepotKey(appId: UInt, depotId: UInt): ByteArray? = depotKeys[appId to depotId]?.copyOf()

    internal fun cacheDepotKey(appId: UInt, depotId: UInt, key: ByteArray) {
        if (key.size == 32) {
            depotKeys[appId to depotId] = key.copyOf()
        }
    }

    internal fun invalidateDepotKey(appId: UInt, depotId: UInt) {
        depotKeys.remove(appId to depotId)
    }

    internal fun cachedCdnAuthToken(
        appId: UInt,
        depotId: UInt,
        host: String,
        nowEpochSeconds: Long = Instant.now().epochSecond,
    ): String? {
        val key = Triple(appId, depotId, host)
        val cached = cdnAuthTokens[key] ?: return null
        if (cached.expiresAtEpochSeconds - CDN_TOKEN_EXPIRY_SAFETY_SECONDS <= nowEpochSeconds) {
            cdnAuthTokens.remove(key, cached)
            return null
        }
        return cached.token
    }

    internal fun cacheCdnAuthToken(
        appId: UInt,
        depotId: UInt,
        host: String,
        token: String,
        expiresAtEpochSeconds: Long,
        nowEpochSeconds: Long = Instant.now().epochSecond,
    ) {
        val normalized = token.trim().removePrefix("?")
        if (normalized.isNotEmpty() && expiresAtEpochSeconds - CDN_TOKEN_EXPIRY_SAFETY_SECONDS > nowEpochSeconds) {
            cdnAuthTokens[Triple(appId, depotId, host)] = CachedCdnAuthToken(normalized, expiresAtEpochSeconds)
        }
    }

    internal fun invalidateCdnAuthToken(appId: UInt, depotId: UInt, host: String) {
        cdnAuthTokens.remove(Triple(appId, depotId, host))
    }

    internal suspend fun <T> withChunkRequest(block: suspend () -> T): T =
        chunkRequests?.withPermit { block() } ?: block()

    private companion object {
        const val CDN_TOKEN_EXPIRY_SAFETY_SECONDS = 30L
    }
}

/** Share only public discovery results. Empty results, failures and cancellation are not cached. */
internal class WorkshopDirectoryCache<T>(
    private val clock: TimeSource = TimeSource.Monotonic,
) {
    private val lock = Mutex()
    private data class Entry<T>(val expiry: TimeMark, val servers: List<T>)
    private var cached: Entry<T>? = null

    suspend fun get(load: suspend () -> List<T>): List<T> = lock.withLock {
        cached?.takeIf { it.expiry.hasNotPassedNow() }?.let { return@withLock it.servers }
        load().also { fresh ->
            currentCoroutineContext().ensureActive()
            if (fresh.isNotEmpty()) cached = Entry(clock.markNow() + 2.minutes, fresh)
        }
    }
}

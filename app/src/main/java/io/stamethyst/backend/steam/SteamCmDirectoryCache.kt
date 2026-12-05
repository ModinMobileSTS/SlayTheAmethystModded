package io.stamethyst.backend.steam

import android.content.Context
import io.stamethyst.backend.steamcloud.SteamUserStatsIpcStore
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import top.apricityx.workshop.steam.protocol.CmServer
import top.apricityx.workshop.steam.protocol.SteamDirectoryClient
import top.apricityx.workshop.steam.protocol.SteamProtocolException

internal data class CachedCmDirectorySnapshot(
    val servers: List<CmServer>,
    val savedAtMs: Long,
)

/**
 * Shared CM directory cache with single-flight live refresh, disk persistence, stale-cache
 * fallback, and multi-region built-in fallback endpoints so transient `GetCMListForConnect`
 * outages do not break Steam logins in mainland China networks.
 */
internal class SteamCmDirectoryCacheEngine(
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val readDisk: (maxAgeMs: Long, nowMs: Long) -> CachedCmDirectorySnapshot?,
    private val writeDisk: (List<CmServer>, Long) -> Unit,
    private val builtInFallback: () -> List<CmServer> = { DEFAULT_BUILTIN_FALLBACK_SERVERS },
    private val memoryTtlMs: Long = MEMORY_CACHE_TTL_MS,
    private val diskTtlMs: Long = DISK_CACHE_TTL_MS,
) {
    private val lock = Any()
    private val backgroundRefreshInFlight = AtomicBoolean(false)
    private var cachedServers: List<CmServer> = emptyList()
    private var cachedAtMs: Long = 0L
    private var inFlightFetch: CompletableDeferred<List<CmServer>?>? = null

    suspend fun loadServers(
        fetchLive: suspend () -> List<CmServer>,
        scheduleBackgroundRefresh: ((suspend () -> Unit) -> Unit)? = null,
    ): List<CmServer> {
        val now = clockMs()
        synchronized(lock) {
            if (cachedServers.isNotEmpty() && now - cachedAtMs < memoryTtlMs) {
                return cachedServers
            }
        }

        val freshDisk = runCatching { readDisk(diskTtlMs, now) }.getOrNull()
        if (freshDisk != null && freshDisk.servers.isNotEmpty()) {
            synchronized(lock) {
                if (cachedServers.isEmpty() || freshDisk.savedAtMs >= cachedAtMs) {
                    cachedServers = freshDisk.servers
                    cachedAtMs = freshDisk.savedAtMs
                }
            }
            if (now - freshDisk.savedAtMs >= memoryTtlMs && scheduleBackgroundRefresh != null) {
                triggerBackgroundRefresh(fetchLive, scheduleBackgroundRefresh)
            }
            return freshDisk.servers
        }

        var fetched: List<CmServer> = emptyList()
        for (attempt in 0 until 2) {
            var leader: CompletableDeferred<List<CmServer>?>? = null
            val waiter = synchronized(lock) {
                inFlightFetch ?: CompletableDeferred<List<CmServer>?>().also { created ->
                    inFlightFetch = created
                    leader = created
                }
            }

            if (leader != null) {
                var liveResult: List<CmServer>? = null
                try {
                    liveResult = try {
                        fetchLive()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        emptyList()
                    }
                    if (liveResult.isNotEmpty()) {
                        val savedAt = clockMs()
                        synchronized(lock) {
                            cachedServers = liveResult
                            cachedAtMs = savedAt
                        }
                        runCatching { writeDisk(liveResult, savedAt) }
                    }
                    fetched = liveResult
                    break
                } finally {
                    synchronized(lock) {
                        if (inFlightFetch === leader) {
                            inFlightFetch = null
                        }
                    }
                    leader!!.complete(liveResult)
                }
            } else {
                val waited = try {
                    waiter.await()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    emptyList()
                }
                if (waited != null) {
                    fetched = waited
                    break
                }
            }
        }

        if (fetched.isNotEmpty()) {
            return fetched
        }

        synchronized(lock) {
            if (cachedServers.isNotEmpty()) {
                return cachedServers
            }
        }

        val staleDisk = runCatching { readDisk(Long.MAX_VALUE, now) }.getOrNull()
        if (staleDisk != null && staleDisk.servers.isNotEmpty()) {
            return staleDisk.servers
        }

        val fallback = builtInFallback().distinctBy(CmServer::websocketUri)
        if (fallback.isNotEmpty()) {
            return fallback
        }
        throw SteamProtocolException("No Steam CM servers available")
    }

    private fun triggerBackgroundRefresh(
        fetchLive: suspend () -> List<CmServer>,
        schedule: (suspend () -> Unit) -> Unit,
    ) {
        if (!backgroundRefreshInFlight.compareAndSet(false, true)) return
        runCatching {
            schedule {
                try {
                    val refreshed = runCatching { fetchLive() }.getOrNull()
                    if (!refreshed.isNullOrEmpty()) {
                        val now = clockMs()
                        synchronized(lock) {
                            cachedServers = refreshed
                            cachedAtMs = now
                        }
                        runCatching { writeDisk(refreshed, now) }
                    }
                } finally {
                    backgroundRefreshInFlight.set(false)
                }
            }
        }.onFailure {
            backgroundRefreshInFlight.set(false)
        }
    }

    fun clearMemoryCache() = synchronized(lock) {
        cachedServers = emptyList()
        cachedAtMs = 0L
    }

    companion object {
        const val MEMORY_CACHE_TTL_MS = 5L * 60L * 1_000L
        const val DISK_CACHE_TTL_MS = 24L * 60L * 60L * 1_000L

        val DEFAULT_BUILTIN_FALLBACK_SERVERS: List<CmServer> = listOf(
            CmServer("cmp1-hkg1.steamserver.net:27019", "websockets"),
            CmServer("cmp2-hkg1.steamserver.net:27019", "websockets"),
            CmServer("cmp1-sgp1.steamserver.net:27019", "websockets"),
            CmServer("cmp1-sha1.steamserver.net:27019", "websockets"),
            CmServer("ext1-iad1.steamserver.net:27019", "websockets"),
        )
    }
}

internal object SteamCmDirectoryCache {
    private val refreshExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "STS-SteamCmDirectoryRefresh").apply { isDaemon = true }
    }

    @Volatile
    private var sharedEngine: SteamCmDirectoryCacheEngine? = null

    private fun engine(context: Context): SteamCmDirectoryCacheEngine {
        sharedEngine?.let { return it }
        val appContext = context.applicationContext ?: context
        return synchronized(this) {
            sharedEngine ?: SteamCmDirectoryCacheEngine(
                readDisk = { maxAgeMs, nowMs ->
                    SteamUserStatsIpcStore.readCmServersCache(appContext, maxAgeMs = maxAgeMs, nowMs = nowMs)?.let {
                        CachedCmDirectorySnapshot(servers = it.servers, savedAtMs = it.savedAtMs)
                    }
                },
                writeDisk = { servers, savedAtMs ->
                    SteamUserStatsIpcStore.writeCmServersCache(appContext, servers, savedAtMs = savedAtMs)
                },
                builtInFallback = {
                    (SteamCmDirectoryCacheEngine.DEFAULT_BUILTIN_FALLBACK_SERVERS +
                        SteamUserStatsIpcStore.defaultFallbackCmServers())
                        .distinctBy(CmServer::websocketUri)
                },
            ).also { sharedEngine = it }
        }
    }

    fun directoryClient(context: Context, httpClient: Call.Factory): SteamDirectoryClient {
        val appContext = context.applicationContext ?: context
        val cache = engine(appContext)
        return object : SteamDirectoryClient(httpClient) {
            override suspend fun loadServers(cellId: UInt, maxCount: UInt): List<CmServer> =
                cache.loadServers(
                    fetchLive = { super.loadServers(cellId, maxCount) },
                    scheduleBackgroundRefresh = { block ->
                        refreshExecutor.execute { runBlocking { block() } }
                    },
                )
        }
    }

    fun clearMemoryCache() {
        sharedEngine?.clearMemoryCache()
    }

    fun clearCache(context: Context) {
        clearMemoryCache()
        val appContext = context.applicationContext ?: context
        val cacheFile = SteamUserStatsIpcStore.cmServersCacheFile(appContext)
        runCatching { cacheFile.delete() }
        runCatching { java.io.File(cacheFile.parentFile, "${cacheFile.name}.bak").delete() }
    }

    suspend fun loadServers(context: Context, httpClient: Call.Factory): List<CmServer> =
        directoryClient(context, httpClient).loadServers()
}

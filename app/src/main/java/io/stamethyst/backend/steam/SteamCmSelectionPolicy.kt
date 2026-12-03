package io.stamethyst.backend.steam

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import io.stamethyst.backend.network.NetworkAccelerationPolicy
import io.stamethyst.backend.steamcloud.SteamCloudAcceleratedHttp
import io.stamethyst.backend.steamcloud.SteamCloudAtomicFileStore
import io.stamethyst.config.RuntimePaths
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import top.apricityx.workshop.steam.protocol.CmServer
import top.apricityx.workshop.steam.protocol.SteamCmServerHealth
import top.apricityx.workshop.steam.protocol.SteamCmServerSelector
import top.apricityx.workshop.steam.protocol.SteamWebSocketFactory

/**
 * China-friendly Steam CM datacenter prefixes prioritized during cold-start probing when
 * directory responses arrive via an overseas proxy or lack local latency history.
 */
internal val CHINA_PREFERRED_CM_CLUSTER_PREFIXES: List<String> = listOf(
    "pw",   // Perfect World / Steam China clusters (pwg, pwj, pww, pwz, pwu)
    "sha",  // Shanghai
    "can",  // Guangzhou
    "tsn",  // Tianjin
    "pek",  // Beijing
    "pvg",  // Shanghai Pudong
    "ctu",  // Chengdu
    "wuh",  // Wuhan
    "szx",  // Shenzhen
    "hkg",  // Hong Kong
    "sgp",  // Singapore
)

@Serializable
internal data class PersistedCmWinner(
    val endpoint: String,
    val latencyMs: Double = 100.0,
    val savedAtMs: Long = 0L,
)

@Serializable
internal data class PersistedCmWinnersSnapshot(
    val winnersByBucket: Map<String, PersistedCmWinner> = emptyMap(),
)

/**
 * Persists only the last fast CM endpoint per coarse transport bucket (`wifi`, `cellular`,
 * `vpn`, `other`) so cold starts can optimistically connect in one round-trip without storing
 * any account credentials or identifying network metadata (no SSID/BSSID/IP).
 */
internal class SteamCmPreferredNodeStore(
    private val stateDir: File,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val ttlMs: Long = WINNER_TTL_MS,
) {
    private val file = File(stateDir, FILE_NAME)

    @Synchronized
    fun readWinner(bucket: String): PersistedCmWinner? {
        if (bucket.isBlank() || !file.isFile) return null
        val snapshot = runCatching {
            Json.decodeFromString<PersistedCmWinnersSnapshot>(file.readText())
        }.getOrNull() ?: return null
        val winner = snapshot.winnersByBucket[bucket] ?: return null
        val now = clockMs()
        if (winner.endpoint.isBlank() || winner.savedAtMs <= 0L || now - winner.savedAtMs > ttlMs) {
            return null
        }
        return winner
    }

    @Synchronized
    fun recordWinner(bucket: String, server: CmServer, latencyMs: Double) {
        if (bucket.isBlank() || server.endpoint.isBlank()) return
        val now = clockMs()
        val existing = if (file.isFile) {
            runCatching { Json.decodeFromString<PersistedCmWinnersSnapshot>(file.readText()) }.getOrNull()
        } else null
        val pruned = existing?.winnersByBucket
            ?.filterValues { it.endpoint.isNotBlank() && it.savedAtMs > 0L && now - it.savedAtMs <= ttlMs }
            .orEmpty()
            .toMutableMap()
        val normalizedLatency = latencyMs.takeIf { it.isFinite() && it > 0.0 && it < 30_000.0 }
            ?.let { kotlin.math.round(it * 10.0) / 10.0 }
            ?.coerceAtLeast(1.0)
            ?: 100.0
        pruned[bucket] = PersistedCmWinner(
            endpoint = server.endpoint,
            latencyMs = normalizedLatency,
            savedAtMs = now,
        )
        runCatching {
            stateDir.mkdirs()
            SteamCloudAtomicFileStore.writeTextWithoutBackup(
                file,
                Json.encodeToString(PersistedCmWinnersSnapshot(pruned)),
            )
        }
    }

    @Synchronized
    fun clear() {
        runCatching { file.delete() }
        runCatching { File(stateDir, "$FILE_NAME.bak").delete() }
    }

    companion object {
        const val FILE_NAME = "steam-cm-preferred-nodes.json"
        const val WINNER_TTL_MS = 24L * 60L * 60L * 1_000L
    }
}

/** Each process shares bounded history; changing the Android network starts a fresh scope. */
internal object SteamCmSelectionPolicy {
    private const val PROBE_TIMEOUT_MS = 4_500L
    private const val PROBE_CONCURRENCY = 5
    private const val CANDIDATE_LIMIT = 24

    private val seededScopes = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var sharedHealth: SteamCmServerHealth? = null

    @Volatile
    private var sharedStore: SteamCmPreferredNodeStore? = null

    private fun store(context: Context): SteamCmPreferredNodeStore {
        sharedStore?.let { return it }
        val appContext = context.applicationContext ?: context
        return synchronized(this) {
            sharedStore ?: SteamCmPreferredNodeStore(
                stateDir = File(RuntimePaths.transientFilesRoot(appContext), "steam-cloud/network"),
            ).also { sharedStore = it }
        }
    }

    private fun health(context: Context): SteamCmServerHealth {
        sharedHealth?.let { return it }
        val appContext = context.applicationContext ?: context
        val winnerStore = store(appContext)
        return synchronized(this) {
            sharedHealth ?: SteamCmServerHealth(
                preferredClusterPrefixes = {
                    if (NetworkAccelerationPolicy.isChinaRegion(appContext) ||
                        SteamCloudAcceleratedHttp.isEnabled(appContext)
                    ) {
                        CHINA_PREFERRED_CM_CLUSTER_PREFIXES
                    } else {
                        emptyList()
                    }
                },
                onLoggedOnCallback = { scope, server, latencyMs ->
                    val bucket = scope.substringBefore(':')
                    if (bucket.isNotBlank() && bucket != "offline") {
                        winnerStore.recordWinner(bucket, server, latencyMs)
                    }
                },
            ).also { sharedHealth = it }
        }
    }

    fun clearMemoryCache() {
        seededScopes.clear()
        sharedHealth?.clear()
    }

    fun clearCache(context: Context) {
        clearMemoryCache()
        val appContext = context.applicationContext ?: context
        sharedStore?.clear()
        SteamCmPreferredNodeStore(
            stateDir = File(RuntimePaths.transientFilesRoot(appContext), "steam-cloud/network"),
        ).clear()
    }

    fun create(context: Context, factory: SteamWebSocketFactory): SteamCmServerSelector {
        val appContext = context.applicationContext ?: context
        val healthTracker = health(appContext)
        val winnerStore = store(appContext)
        return SteamCmServerSelector(
            webSocketFactory = factory,
            health = healthTracker,
            probeTimeoutMs = PROBE_TIMEOUT_MS,
            concurrency = PROBE_CONCURRENCY,
            candidateLimit = CANDIDATE_LIMIT,
            networkScope = {
                val scope = resolveNetworkScope(appContext)
                if (seededScopes.add(scope)) {
                    val bucket = scope.substringBefore(':')
                    if (bucket.isNotBlank() && bucket != "offline") {
                        winnerStore.readWinner(bucket)?.let { winner ->
                            healthTracker.seedWinner(
                                scope = scope,
                                server = CmServer(endpoint = winner.endpoint, type = "websockets"),
                                latencyMs = winner.latencyMs,
                            )
                        }
                    }
                }
                scope
            },
        )
    }

    private fun resolveNetworkScope(appContext: Context): String {
        val manager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return "offline"
        val active = manager.activeNetwork ?: return "offline"
        val caps = runCatching { manager.getNetworkCapabilities(active) }.getOrNull()
        val bucket = when {
            caps == null -> "other"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            else -> "other"
        }
        return "$bucket:$active"
    }
}

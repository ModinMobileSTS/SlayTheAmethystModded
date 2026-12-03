package top.apricityx.workshop.steam.protocol

import java.io.IOException
import java.util.LinkedHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** No credentials or Steam messages are sent by a probe. All probe sockets are cancelled. */
class SteamCmServerSelector(
    private val webSocketFactory: SteamWebSocketFactory,
    private val networkScope: () -> String = { "default" },
    private val health: SteamCmServerHealth = SteamCmServerHealth(),
    val probeTimeoutMs: Long = 6_000,
    val selectionAndLogonTimeoutMs: Long = 45_000,
    val optimisticConnectTimeoutMs: Long = 750,
    private val concurrency: Int = 3,
    private val candidateLimit: Int = 20,
    private val collectionWindowMs: Long = 150,
    private val nowNanos: () -> Long = System::nanoTime,
) {
    init {
        require(probeTimeoutMs > 0 && selectionAndLogonTimeoutMs > 0)
        require(optimisticConnectTimeoutMs > 0)
        require(concurrency > 0 && candidateLimit > 0 && collectionWindowMs > 0)
    }

    // Capture once per round: callbacks from an old network must not poison a new network.
    fun scope(): String = networkScope()
    internal fun nowNanos(): Long = nowNanos.invoke()
    fun probed(scope: String, server: CmServer, latencyMs: Double) = health.probed(scope, server, latencyMs)
    fun loggedOn(scope: String, server: CmServer) = health.loggedOn(scope, server)
    fun failed(scope: String, server: CmServer) = health.failed(scope, server)
    fun preferred(scope: String, servers: List<CmServer>): CmServer? = health.rank(scope, servers).firstOrNull()

    suspend fun select(
        servers: List<CmServer>,
        scope: String = scope(),
        forceProbe: Boolean = false,
    ): List<CmServer> = coroutineScope {
        val ranked = health.rank(scope, servers.distinctBy(CmServer::websocketUri))
        if (ranked.isEmpty() || (!forceProbe && health.isRecentWinner(scope, ranked.first()))) return@coroutineScope ranked
        val eligible = ranked.filterNot { health.isCooling(scope, it) }
            .ifEmpty { ranked }.take(candidateLimit)
        val queue = Channel<CmServer>(eligible.size)
        eligible.forEach { queue.trySend(it) }
        queue.close()
        val results = Channel<Pair<CmServer, Boolean>>(eligible.size)
        val workers = List(minOf(concurrency, eligible.size)) {
            launch {
                for (server in queue) {
                    val started = nowNanos()
                    val success = try {
                        withTimeout(probeTimeoutMs) { probe(server) }
                        health.probed(scope, server, (nowNanos() - started) / 1_000_000.0)
                        true
                    } catch (error: Exception) {
                        currentCoroutineContext().ensureActive()
                        if (error !is IOException && error !is TimeoutCancellationException) throw error
                        health.failed(scope, server)
                        false
                    }
                    results.send(server to success)
                }
            }
        }
        val successful = mutableListOf<CmServer>()
        try {
            var received = 0
            while (received < eligible.size && successful.isEmpty()) {
                val (server, ok) = results.receive()
                received++
                if (ok) successful += server
            }
            // Do not wait for a blackholed endpoint once a usable handshake is available.
            withTimeoutOrNull(collectionWindowMs) {
                while (received < eligible.size) {
                    val (server, ok) = results.receive()
                    received++
                    if (ok) successful += server
                }
            }
        } finally {
            workers.forEach { it.cancel() }
            workers.forEach { it.join() }
            queue.cancel()
            results.cancel()
        }
        health.rank(scope, successful) + health.rank(scope, ranked.filterNot { it in successful })
    }

    private suspend fun probe(server: CmServer) {
        val opened = CompletableDeferred<Unit>()
        val socket = webSocketFactory.newWebSocket(
            Request.Builder().url(server.websocketUri).build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) { opened.complete(Unit) }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    opened.completeExceptionally(t)
                }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    opened.completeExceptionally(IOException("CM probe closed: $code"))
                }
            },
        )
        try { opened.await() } finally { socket.cancel() }
    }
}

/** Bounded, process-local history. No account material or persistent network identifiers. */
class SteamCmServerHealth(
    private val preferredClusterPrefixes: () -> List<String> = { emptyList() },
    private val onLoggedOnCallback: ((scope: String, server: CmServer, latencyMs: Double) -> Unit)? = null,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private data class Entry(
        var latencyMs: Double = Double.MAX_VALUE,
        var successAt: Long? = null,
        var failures: Int = 0,
        var retryAt: Long = 0,
    )

    private val entries = boundedLruMap<Pair<String, String>, Entry>()
    private val hostPenaltyUntil = boundedLruMap<Pair<String, String>, Long>()
    private val clusterPenaltyUntil = boundedLruMap<Pair<String, String>, Long>()

    private fun entry(scope: String, server: CmServer) = entries.getOrPut(scope to server.websocketUri) { Entry() }

    @Synchronized fun clear() {
        entries.clear()
        hostPenaltyUntil.clear()
        clusterPenaltyUntil.clear()
    }

    @Synchronized fun seedWinner(scope: String, server: CmServer, latencyMs: Double = 100.0) {
        val key = scope to server.websocketUri
        val existing = entries[key]
        if (existing != null && (existing.retryAt > nowMs() || existing.successAt != null)) return
        entry(scope, server).apply {
            if (this.latencyMs == Double.MAX_VALUE) this.latencyMs = latencyMs.coerceAtLeast(1.0)
            successAt = nowMs()
            failures = 0
            retryAt = 0
        }
    }

    @Synchronized fun probed(scope: String, server: CmServer, latencyMs: Double) {
        val entry = entry(scope, server)
        entry.latencyMs = if (entry.latencyMs == Double.MAX_VALUE) latencyMs else .7 * entry.latencyMs + .3 * latencyMs
        // Handshake success proves this host and cluster are reachable; keep endpoint-level cooldown untouched.
        hostPenaltyUntil.remove(scope to cmServerHost(server))
        clusterPenaltyUntil.remove(scope to cmServerCluster(server))
    }

    fun loggedOn(scope: String, server: CmServer) {
        val recordedLatency = synchronized(this) {
            val item = entry(scope, server)
            item.successAt = nowMs()
            item.failures = 0
            item.retryAt = 0
            hostPenaltyUntil.remove(scope to cmServerHost(server))
            clusterPenaltyUntil.remove(scope to cmServerCluster(server))
            item.latencyMs
        }
        onLoggedOnCallback?.let { callback ->
            runCatching { callback(scope, server, recordedLatency) }
        }
    }

    @Synchronized fun failed(scope: String, server: CmServer) {
        val now = nowMs()
        entry(scope, server).apply {
            failures = (failures + 1).coerceAtMost(4)
            successAt = null
            retryAt = now + 30_000L * failures
        }
        val softUntil = now + 30_000L
        val hostKey = scope to cmServerHost(server)
        hostPenaltyUntil[hostKey] = maxOf(hostPenaltyUntil[hostKey] ?: 0L, softUntil)
        val clusterKey = scope to cmServerCluster(server)
        clusterPenaltyUntil[clusterKey] = maxOf(clusterPenaltyUntil[clusterKey] ?: 0L, softUntil)
    }

    @Synchronized fun isCooling(scope: String, server: CmServer) = entry(scope, server).retryAt > nowMs()

    @Synchronized fun isRecentWinner(scope: String, server: CmServer): Boolean {
        val entry = entry(scope, server)
        return !isCooling(scope, server) && entry.successAt?.let { nowMs() - it < 600_000 } == true
    }

    @Synchronized fun rank(scope: String, servers: List<CmServer>): List<CmServer> {
        if (servers.size <= 1) return servers
        val now = nowMs()
        val winners = mutableListOf<CmServer>()
        val measured = mutableListOf<CmServer>()
        val unmeasuredClean = mutableListOf<CmServer>()
        val unmeasuredClusterPenalized = mutableListOf<CmServer>()
        val unmeasuredHostPenalized = mutableListOf<CmServer>()
        val cooling = mutableListOf<CmServer>()

        for (server in servers) {
            val item = entry(scope, server)
            val isEndpointCooling = item.retryAt > now
            if (isEndpointCooling) {
                cooling += server
                continue
            }
            val recent = item.successAt?.let { now - it < 600_000 } == true
            if (recent) {
                winners += server
                continue
            }
            if (item.latencyMs < Double.MAX_VALUE) {
                measured += server
                continue
            }
            val hostPenalized = (hostPenaltyUntil[scope to cmServerHost(server)] ?: 0L) > now
            val clusterPenalized = (clusterPenaltyUntil[scope to cmServerCluster(server)] ?: 0L) > now
            when {
                hostPenalized -> unmeasuredHostPenalized += server
                clusterPenalized -> unmeasuredClusterPenalized += server
                else -> unmeasuredClean += server
            }
        }

        val byLatency = compareBy<CmServer> { entry(scope, it).latencyMs }
        winners.sortWith(byLatency)
        measured.sortWith(
            compareBy<CmServer> { (hostPenaltyUntil[scope to cmServerHost(it)] ?: 0L) > now }
                .thenBy { (clusterPenaltyUntil[scope to cmServerCluster(it)] ?: 0L) > now }
                .thenComparing(byLatency),
        )
        cooling.sortWith(byLatency)

        val preferredPrefixes = preferredClusterPrefixes()
        val orderedUnmeasuredClean = if (preferredPrefixes.isEmpty()) {
            interleaveCmServersByClusterAndHost(unmeasuredClean)
        } else {
            val preferred = mutableListOf<CmServer>()
            val others = mutableListOf<CmServer>()
            for (server in unmeasuredClean) {
                val cluster = cmServerCluster(server)
                if (preferredPrefixes.any { prefix -> cluster.startsWith(prefix) }) {
                    preferred += server
                } else {
                    others += server
                }
            }
            interleaveCmServersByClusterAndHost(preferred) + interleaveCmServersByClusterAndHost(others)
        }

        return buildList(servers.size) {
            addAll(winners)
            addAll(measured)
            addAll(orderedUnmeasuredClean)
            addAll(interleaveCmServersByClusterAndHost(unmeasuredClusterPenalized))
            addAll(interleaveCmServersByClusterAndHost(unmeasuredHostPenalized))
            addAll(cooling)
        }
    }

    private fun <K, V> boundedLruMap(): LinkedHashMap<K, V> =
        object : LinkedHashMap<K, V>(128, .75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > 128
        }
}

private val CM_CLUSTER_REGEX = Regex("^[^-]+-([^-.:]+)\\..*$")

internal fun cmServerHost(server: CmServer): String =
    server.endpoint.substringBefore(':').lowercase()

internal fun cmServerCluster(server: CmServer): String {
    val host = cmServerHost(server)
    return CM_CLUSTER_REGEX.matchEntire(host)?.groupValues?.getOrNull(1) ?: host
}

/**
 * Schedules candidates round-robin by cluster/DC and hostname so correlated failures on one host
 * or datacenter never starve healthy datacenters in the first concurrent probing batch.
 * Preserves input order unchanged when every endpoint already resolves to a distinct host.
 */
internal fun interleaveCmServersByClusterAndHost(servers: List<CmServer>): List<CmServer> {
    if (servers.size <= 2) return servers
    val byCluster = LinkedHashMap<String, LinkedHashMap<String, ArrayDeque<CmServer>>>()
    for (server in servers) {
        val cluster = cmServerCluster(server)
        val host = cmServerHost(server)
        byCluster
            .getOrPut(cluster) { LinkedHashMap() }
            .getOrPut(host) { ArrayDeque() }
            .addLast(server)
    }
    if (byCluster.size == servers.size) return servers

    val result = ArrayList<CmServer>(servers.size)
    val clusterQueue = ArrayDeque<ArrayDeque<ArrayDeque<CmServer>>>(byCluster.size)
    for (hostsMap in byCluster.values) {
        clusterQueue.addLast(ArrayDeque(hostsMap.values))
    }
    while (clusterQueue.isNotEmpty()) {
        val hostQueues = clusterQueue.removeFirst()
        if (hostQueues.isEmpty()) continue
        val portQueue = hostQueues.removeFirst()
        result.add(portQueue.removeFirst())
        if (portQueue.isNotEmpty()) {
            hostQueues.addLast(portQueue)
        }
        if (hostQueues.isNotEmpty()) {
            clusterQueue.addLast(hostQueues)
        }
    }
    return result
}

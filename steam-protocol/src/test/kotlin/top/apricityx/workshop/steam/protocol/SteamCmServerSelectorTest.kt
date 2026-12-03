package top.apricityx.workshop.steam.protocol

import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.Assert.*
import org.junit.Test

class SteamCmServerSelectorTest {
    private val servers = (1..8).map { CmServer("cm$it.example:443", "websockets") }

    @Test fun fastNodeWinsWithoutWaitingForBlackholeAndEveryProbeIsCancelled() = runBlocking {
        Fixture(mapOf("cm1.example" to 10_000L, "cm2.example" to 10_000L, "cm3.example" to 10L)).use { fixture ->
            val selector = SteamCmServerSelector(fixture.factory, collectionWindowMs = 20)
            val selected = withTimeout(2_000) { selector.select(servers) }
            assertEquals(servers[2], selected.first())
            assertTrue(fixture.peak.get() <= 3)
            assertEquals(0, fixture.active.get())
            assertTrue(fixture.sockets.all { it.cancelled })
            assertEquals(0, fixture.messages.get())
        }
    }

    @Test fun failedNodesCoolDownAndNetworkScopesAreIndependent() {
        var now = 0L
        val health = SteamCmServerHealth { now }
        health.loggedOn("wifi", servers[1])
        assertEquals(servers[1], health.rank("wifi", servers).first())
        assertEquals(servers[0], health.rank("mobile", servers).first())
        health.failed("wifi", servers[1])
        health.probed("wifi", servers[1], 1.0)
        assertTrue(health.isCooling("wifi", servers[1]))
        assertFalse(health.isRecentWinner("wifi", servers[1]))
        assertEquals(servers[1], health.rank("wifi", servers).last())
        now = 30_001
        assertFalse(health.isCooling("wifi", servers[1]))
        health.loggedOn("wifi", servers[1])
        now += 600_001
        assertFalse(health.isRecentWinner("wifi", servers[1]))
    }

    @Test fun recentWinnerSkipsProbesAndCallerCancellationCleansUp() = runBlocking {
        Fixture(emptyMap()).use { fixture ->
            val health = SteamCmServerHealth()
            health.loggedOn("wifi", servers[4])
            val selector = SteamCmServerSelector(fixture.factory, { "wifi" }, health)
            assertEquals(servers[4], selector.select(servers).first())
            assertTrue(fixture.sockets.isEmpty())
            runCatching { withTimeout(50) { selector.select(servers, "mobile") } }
            assertTrue(fixture.sockets.isNotEmpty())
            assertEquals(0, fixture.active.get())
        }
    }

    @Test fun probesBeyondTheFirstThreeFailuresAndDeduplicates() = runBlocking {
        Fixture(mapOf("cm1.example" to -1L, "cm2.example" to -1L, "cm3.example" to -1L, "cm4.example" to 10L)).use { fixture ->
            val selector = SteamCmServerSelector(fixture.factory, collectionWindowMs = 20)
            val selected = withTimeout(2_000) { selector.select(servers + servers) }
            assertEquals(servers[3], selected.first())
            assertEquals(8, selected.size)
            assertEquals(0, fixture.active.get())
        }
    }

    @Test fun slowHistoricalWinnerDoesNotSuppressForcedProbing() = runBlocking {
        Fixture(mapOf("cm1.example" to 10_000L, "cm2.example" to 10L)).use { fixture ->
            val health = SteamCmServerHealth().apply { loggedOn("wifi", servers.first()) }
            val selector = SteamCmServerSelector(fixture.factory, { "wifi" }, health, collectionWindowMs = 20)
            assertEquals(servers[1], selector.select(servers, forceProbe = true).first())
            assertEquals(0, fixture.active.get())
        }
    }

    @Test fun allFailuresRemainAvailableAsFallbackAndHistoryIsBounded() = runBlocking {
        Fixture(servers.associate { it.endpoint.substringBefore(':') to -1L }).use { fixture ->
            val selector = SteamCmServerSelector(fixture.factory)
            assertEquals(servers.toSet(), selector.select(servers).toSet())
            assertEquals(0, fixture.active.get())
        }
        val health = SteamCmServerHealth()
        repeat(1_000) { health.loggedOn("network-$it", servers.first()) }
        assertFalse(health.isRecentWinner("network-0", servers.first()))
    }

    @Test fun smallParallelSelectionImprovesTimeToTransportInSlowFirstNodeScenario() = runBlocking {
        val delays = mapOf("cm1.example" to 2_400L, "cm2.example" to 2_400L, "cm3.example" to 10L)
        suspend fun elapsed(selected: Boolean): Long {
            Fixture(delays).use { fixture ->
                val start = System.nanoTime()
                val selector = if (selected) SteamCmServerSelector(fixture.factory) else null
                OkHttpSteamCmSession(webSocketFactory = fixture.factory, serverSelector = selector).use {
                    withTimeout(5_000) { it.connect(servers) }
                }
                assertEquals(0, fixture.active.get())
                return (System.nanoTime() - start) / 1_000_000
            }
        }
        val serialMs = elapsed(false)
        val selectedMs = elapsed(true)
        println("Controlled slow-first CM A/B: serial=${serialMs}ms selected=${selectedMs}ms")
        assertTrue("Expected selection to beat slow-first baseline: $serialMs vs $selectedMs", selectedMs < serialMs / 2)
    }

    @Test fun healthyFirstNodeUsesOneConnectionWithoutProbing() = runBlocking {
        Fixture(mapOf("cm1.example" to 10L)).use { fixture ->
            OkHttpSteamCmSession(
                webSocketFactory = fixture.factory,
                serverSelector = SteamCmServerSelector(fixture.factory),
            ).use { it.connect(servers) }
            assertEquals(1, fixture.sockets.size)
            assertEquals(0, fixture.active.get())
        }
    }

    @Test fun clusterAndHostDiversityBypassesClusteredDeadDatacenterInFirstBatch() = runBlocking {
        val clustered = listOf(
            CmServer("cmp1-tyo3.steamserver.net:27020", "websockets"),
            CmServer("cmp1-tyo3.steamserver.net:27018", "websockets"),
            CmServer("cmp1-tyo3.steamserver.net:27019", "websockets"),
            CmServer("cmp1-tyo3.steamserver.net:443", "websockets"),
            CmServer("cmp2-tyo3.steamserver.net:27020", "websockets"),
            CmServer("cmp2-tyo3.steamserver.net:27018", "websockets"),
            CmServer("cmp2-tyo3.steamserver.net:27019", "websockets"),
            CmServer("cmp2-tyo3.steamserver.net:443", "websockets"),
            CmServer("cmp1-hkg1.steamserver.net:27025", "websockets"),
            CmServer("cmp2-hkg1.steamserver.net:27024", "websockets"),
            CmServer("cmp3-hkg1.steamserver.net:27019", "websockets"),
        )
        Fixture(
            mapOf(
                "cmp1-tyo3.steamserver.net" to 10_000L,
                "cmp2-tyo3.steamserver.net" to 10_000L,
                "cmp1-hkg1.steamserver.net" to 10L,
                "cmp2-hkg1.steamserver.net" to 20L,
                "cmp3-hkg1.steamserver.net" to 30L,
            ),
        ).use { fixture ->
            val selector = SteamCmServerSelector(fixture.factory, collectionWindowMs = 20)
            val selected = withTimeout(500) { selector.select(clustered) }
            assertEquals("cmp1-hkg1.steamserver.net:27025", selected.first().endpoint)
            assertEquals(0, fixture.active.get())
        }
    }

    @Test fun hostAndClusterFailuresDeprioritizeSiblingPortsUntilRecovered() {
        var now = 0L
        val health = SteamCmServerHealth { now }
        val tyo1p1 = CmServer("cmp1-tyo3.steamserver.net:27020", "websockets")
        val tyo1p2 = CmServer("cmp1-tyo3.steamserver.net:27018", "websockets")
        val tyo2p1 = CmServer("cmp2-tyo3.steamserver.net:27019", "websockets")
        val hkg1p1 = CmServer("cmp1-hkg1.steamserver.net:27025", "websockets")
        val list = listOf(tyo1p1, tyo1p2, tyo2p1, hkg1p1)

        health.failed("wifi", tyo1p1)
        val afterFail = health.rank("wifi", list)
        assertEquals(listOf(hkg1p1, tyo2p1, tyo1p2, tyo1p1), afterFail)

        // Probing a different port on tyo3 proves the cluster reachable, while tyo1p1 stays cooled.
        health.probed("wifi", tyo1p2, 25.0)
        val afterRecover = health.rank("wifi", list)
        assertEquals(tyo1p2, afterRecover.first())
        assertEquals(tyo1p1, afterRecover.last())
        assertTrue(health.isCooling("wifi", tyo1p1))
    }

    @Test fun preferredClusterPrefixesPrioritizeChinaFriendlyDatacentersWithoutStarvingFallback() {
        var now = 0L
        val health = SteamCmServerHealth(
            nowMs = { now },
            preferredClusterPrefixes = { listOf("sha", "hkg", "sgp") },
        )
        val us1 = CmServer("ext1-iad1.steamserver.net:27019", "websockets")
        val eu1 = CmServer("ext1-fra1.steamserver.net:27019", "websockets")
        val jp1 = CmServer("cmp1-tyo3.steamserver.net:27020", "websockets")
        val hkg1 = CmServer("cmp1-hkg1.steamserver.net:27025", "websockets")
        val sha1 = CmServer("cmp1-sha1.steamserver.net:27019", "websockets")
        val sgp1 = CmServer("cmp1-sgp1.steamserver.net:27019", "websockets")

        val ranked = health.rank("wifi", listOf(us1, eu1, jp1, hkg1, sha1, sgp1))
        assertEquals(setOf(hkg1, sha1, sgp1), ranked.take(3).toSet())
        assertEquals(setOf(us1, eu1, jp1), ranked.drop(3).toSet())

        // Once an overseas node actually wins (e.g. over VPN), it still ranks first.
        health.loggedOn("wifi", us1)
        assertEquals(us1, health.rank("wifi", listOf(us1, eu1, jp1, hkg1, sha1, sgp1)).first())
    }

    @Test fun seedWinnerEnablesOptimisticColdStartAndLoggedOnInvokesPersistenceCallback() {
        val persisted = mutableListOf<Triple<String, String, Double>>()
        val health = SteamCmServerHealth(
            onLoggedOnCallback = { scope, server, latency -> persisted += Triple(scope, server.endpoint, latency) },
        )
        val hkg = CmServer("cmp1-hkg1.steamserver.net:27025", "websockets")
        health.seedWinner("wifi:101", hkg, 42.0)

        assertEquals(hkg, health.rank("wifi:101", servers + hkg).first())
        assertTrue(health.isRecentWinner("wifi:101", hkg))

        health.probed("wifi:101", servers[2], 18.0)
        health.loggedOn("wifi:101", servers[2])
        assertEquals(listOf(Triple("wifi:101", servers[2].endpoint, 18.0)), persisted)

        health.clear()
        assertFalse(health.isRecentWinner("wifi:101", hkg))
        assertFalse(health.isRecentWinner("wifi:101", servers[2]))
    }

    @Test fun optimisticConnectRecordsMeasuredHandshakeLatencyForPersistence() = runBlocking {
        val persisted = mutableListOf<Double>()
        var fakeNanos = 1_000_000_000L
        val health = SteamCmServerHealth(
            onLoggedOnCallback = { _, _, latency -> persisted += latency },
        )
        val fixture = Fixture(mapOf("cm1.example" to 0L))
        val factory = SteamWebSocketFactory { request, listener ->
            fakeNanos += 63_400_000L
            fixture.factory.newWebSocket(request, listener)
        }
        val selector = SteamCmServerSelector(
            webSocketFactory = factory,
            health = health,
            nowNanos = { fakeNanos },
        )
        val session = OkHttpSteamCmSession(
            webSocketFactory = factory,
            serverSelector = selector,
        )
        try {
            session.connect(listOf(servers[0]))
            selector.loggedOn(selector.scope(), servers[0])
            assertEquals(1, persisted.size)
            assertEquals(63.4, persisted.first(), 0.2)
        } finally {
            session.close()
            fixture.close()
        }
    }

    internal class Fixture(private val delays: Map<String, Long>) : AutoCloseable {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val messages = AtomicInteger()
        val sockets = CopyOnWriteArrayList<ProbeSocket>()
        val factory = SteamWebSocketFactory { request, listener ->
            val socket = ProbeSocket(request, active, messages)
            sockets += socket
            peak.accumulateAndGet(active.incrementAndGet(), ::maxOf)
            socket.job = scope.launch {
                val wait = delays[request.url.host] ?: 10_000L
                if (wait < 0) listener.onFailure(socket, IOException("unreachable"), null)
                else {
                    delay(wait)
                    listener.onOpen(socket, Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                        .code(101).message("Switching Protocols").build())
                }
            }
            socket
        }
        override fun close() { sockets.forEach { it.cancel() }; scope.cancel() }
    }

    internal class ProbeSocket(
        private val request: Request,
        private val active: AtomicInteger,
        private val messages: AtomicInteger,
    ) : WebSocket {
        var job: kotlinx.coroutines.Job? = null
        @Volatile var cancelled = false
        override fun request() = request
        override fun queueSize() = 0L
        override fun send(text: String): Boolean { messages.incrementAndGet(); return true }
        override fun send(bytes: ByteString): Boolean { messages.incrementAndGet(); return true }
        override fun close(code: Int, reason: String?) = true
        @Synchronized override fun cancel() {
            if (!cancelled) { cancelled = true; active.decrementAndGet(); job?.cancel() }
        }
    }
}

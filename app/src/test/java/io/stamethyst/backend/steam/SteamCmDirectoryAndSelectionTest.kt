package io.stamethyst.backend.steam

import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import top.apricityx.workshop.steam.protocol.CmServer

class SteamCmDirectoryAndSelectionTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun directoryCacheDeduplicatesInFlightFetchesAndFallsBackToStaleDiskOrBuiltin() = runBlocking {
        var now = 1_000_000L
        var disk: CachedCmDirectorySnapshot? = null
        val fetchCount = AtomicInteger(0)
        val gate = CompletableDeferred<Unit>()
        val liveServers = listOf(CmServer("cmp1-hkg1.steamserver.net:27025", "websockets"))
        val engine = SteamCmDirectoryCacheEngine(
            clockMs = { now },
            readDisk = { maxAge, current ->
                disk?.takeIf { current - it.savedAtMs <= maxAge }
            },
            writeDisk = { servers, savedAt ->
                disk = CachedCmDirectorySnapshot(servers, savedAt)
            },
        )

        // Concurrent cold callers share a single live HTTP directory request.
        val concurrent = (1..5).map {
            async(Dispatchers.IO) {
                engine.loadServers(fetchLive = {
                    fetchCount.incrementAndGet()
                    gate.await()
                    liveServers
                })
            }
        }
        gate.complete(Unit)
        val results = concurrent.awaitAll()
        assertEquals(1, fetchCount.get())
        assertTrue(results.all { it == liveServers })

        // Within memory TTL -> zero new fetches.
        now += 60_000L
        assertEquals(liveServers, engine.loadServers(fetchLive = { error("Should hit memory cache") }))

        // After memory TTL and disk TTL expire, failed live fetch still falls back to stale disk cache.
        now += SteamCmDirectoryCacheEngine.DISK_CACHE_TTL_MS + 60_000L
        engine.clearMemoryCache()
        val staleResult = engine.loadServers(fetchLive = { throw IOException("api.steampowered.com unreachable") })
        assertEquals(liveServers, staleResult)

        // With neither memory nor disk cache and failed live fetch -> falls back to built-in multi-region list.
        disk = null
        engine.clearMemoryCache()
        val fallbackResult = engine.loadServers(fetchLive = { throw IOException("offline") })
        assertTrue(fallbackResult.isNotEmpty())
        assertTrue(fallbackResult.any { it.endpoint.contains("hkg") })
    }

    @Test
    fun directoryCacheServesWarmDiskCacheImmediatelyAndTriggersBackgroundRefresh() = runBlocking {
        var now = 10_000_000L
        val oldServers = listOf(CmServer("cmp1-sgp1.steamserver.net:27019", "websockets"))
        val freshServers = listOf(CmServer("cmp1-sha1.steamserver.net:27019", "websockets"))
        var disk: CachedCmDirectorySnapshot? = CachedCmDirectorySnapshot(oldServers, savedAtMs = now - 10 * 60_000L)
        var scheduledRefresh: (suspend () -> Unit)? = null

        val engine = SteamCmDirectoryCacheEngine(
            clockMs = { now },
            readDisk = { maxAge, current ->
                disk?.takeIf { current - it.savedAtMs <= maxAge }
            },
            writeDisk = { servers, savedAt ->
                disk = CachedCmDirectorySnapshot(servers, savedAt)
            },
        )

        val immediate = engine.loadServers(
            fetchLive = { freshServers },
            scheduleBackgroundRefresh = { scheduledRefresh = it },
        )
        assertEquals(oldServers, immediate)
        assertNotNull(scheduledRefresh)

        scheduledRefresh!!.invoke()
        assertEquals(freshServers, disk?.servers)
        assertEquals(freshServers, engine.loadServers(fetchLive = { error("Should serve refreshed memory cache") }))
    }

    @Test
    fun preferredNodeStorePersistsByTransportBucketAndExpiresAfterTtl() {
        var now = 5_000_000L
        val store = SteamCmPreferredNodeStore(tempFolder.root, clockMs = { now })
        val wifiServer = CmServer("cmp1-hkg1.steamserver.net:27025", "websockets")
        val cellServer = CmServer("cmp1-sha1.steamserver.net:27019", "websockets")

        store.recordWinner("wifi", wifiServer, 35.47)
        store.recordWinner("cellular", cellServer, 55.0)

        // New instance simulates cold process restart.
        val reloaded = SteamCmPreferredNodeStore(tempFolder.root, clockMs = { now })
        assertEquals(wifiServer.endpoint, reloaded.readWinner("wifi")?.endpoint)
        assertEquals(35.5, reloaded.readWinner("wifi")!!.latencyMs, 0.01)
        assertEquals(cellServer.endpoint, reloaded.readWinner("cellular")?.endpoint)
        assertNull(reloaded.readWinner("vpn"))

        // Explicit clear deletes persisted preferred nodes.
        reloaded.clear()
        assertNull(reloaded.readWinner("wifi"))
        assertNull(reloaded.readWinner("cellular"))

        // Expires cleanly after 24 hours.
        store.recordWinner("wifi", wifiServer, 35.0)
        now += SteamCmPreferredNodeStore.WINNER_TTL_MS + 1L
        assertNull(reloaded.readWinner("wifi"))
    }
}

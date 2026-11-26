package top.apricityx.workshop.workshop

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource

class WorkshopBatchTransferTest {
    @Test
    fun fiveItemsShareLimitedRequestSlotsAndCancellationReleasesOne() = runBlocking {
        withTimeout(5_000) {
            val batch = WorkshopBatchTransfer(maxConcurrentRequests = 8)
            val firstWave = CompletableDeferred<Unit>()
            val nextRequest = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            var active = 0
            var started = 0
            var peak = 0
            // Match the five-module queue with four pending requests per item.
            val jobs = List(5) {
                List(4) {
                    launch {
                        batch.withChunkRequest {
                            peak = maxOf(peak, ++active)
                            when (++started) {
                                8 -> firstWave.complete(Unit)
                                9 -> nextRequest.complete(Unit)
                            }
                            try {
                                release.await()
                            } finally {
                                active--
                            }
                        }
                    }
                }
            }.flatten()
            firstWave.await()
            assertFalse(nextRequest.isCompleted)
            jobs.first().cancelAndJoin()
            nextRequest.await()
            assertEquals(8, active)
            release.complete(Unit)
            jobs.forEach { it.join() }
            assertEquals(20, started)
            assertEquals(8, peak)
            assertEquals(0, active)
        }
    }

    @Test
    fun fiveConcurrentDirectoryLookupsUseOneResultUntilItExpires() = runBlocking {
        withTimeout(5_000) {
            val clock = TestTimeSource()
            val cache = WorkshopDirectoryCache<String>(clock)
            val requested = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            var loads = 0
            coroutineScope {
                val lookups = List(5) {
                    async {
                        cache.get {
                            loads++
                            requested.complete(Unit)
                            release.await()
                            listOf("server $loads")
                        }
                    }
                }
                requested.await()
                release.complete(Unit)
                assertEquals(List(5) { listOf("server 1") }, lookups.awaitAll())
            }
            assertEquals(1, loads)
            clock += 2.minutes
            assertEquals(listOf("server 2"), cache.get { listOf("server ${++loads}") })
        }
    }

    @Test
    fun directoryCancellationFailureAndEmptyResultsDoNotPoisonLaterRequests() = runBlocking {
        withTimeout(5_000) {
            val cache = WorkshopDirectoryCache<String>()
            val started = CompletableDeferred<Unit>()
            val cancelled = launch {
                cache.get {
                    started.complete(Unit)
                    CompletableDeferred<List<String>>().await()
                }
            }
            started.await()
            val next = async { cache.get { emptyList() } }
            cancelled.cancelAndJoin()
            assertTrue(next.await().isEmpty())
            val failure = runCatching { cache.get { throw IOException("test network failure") } }
            assertTrue(failure.exceptionOrNull() is IOException)
            assertEquals(listOf("retry"), cache.get { listOf("retry") })
            assertEquals(listOf("retry"), cache.get { error("Should reuse the successful result") })
        }
    }
}

package top.apricityx.workshop.workshop

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicIntegerArray

class WorkshopChunkWorkerTest {
    @Test
    fun aFreeWorkerClaimsTheNextIndexWhileEarlierChunksAreBlocked() = runBlocking {
        withTimeout(5_000) {
            val chunks = chunks(128)
            val calls = AtomicIntegerArray(chunks.size)
            val active = AtomicInteger()
            val peak = AtomicInteger()
            val firstWave = CompletableDeferred<Unit>()
            val releaseOne = CompletableDeferred<Unit>()
            val nextStarted = CompletableDeferred<Unit>()
            val releaseRest = CompletableDeferred<Unit>()

            val batch = async(Dispatchers.Default) {
                forEachWorkshopChunkInWorkers(chunks, workerCount = 3) { index, chunk ->
                    assertSame(chunks[index], chunk)
                    assertEquals(1, calls.incrementAndGet(index))
                    val running = active.incrementAndGet()
                    peak.accumulateAndGet(running, ::maxOf)
                    if (index < 3 && running == 3) firstWave.complete(Unit)
                    try {
                        when (index) {
                            0, 2 -> releaseRest.await()
                            1 -> releaseOne.await()
                            3 -> {
                                nextStarted.complete(Unit)
                                releaseRest.await()
                            }
                        }
                    } finally {
                        active.decrementAndGet()
                    }
                }
            }
            firstWave.await()
            assertEquals(0, calls.get(3))
            releaseOne.complete(Unit)
            nextStarted.await()
            assertEquals(3, active.get())
            assertEquals(0, calls.get(4))
            releaseRest.complete(Unit)
            batch.await()
            assertEquals(3, peak.get())
            assertEquals(0, active.get())
            for (index in chunks.indices) assertEquals("chunk $index", 1, calls.get(index))
        }
    }

    @Test
    fun emptyManifestDoesNotInvokeActionAndZeroWorkersUsesOne() = runBlocking {
        forEachWorkshopChunkInWorkers(emptyList(), workerCount = 8) { _, _ -> error("No chunks to run") }
        val seen = mutableListOf<Int>()
        forEachWorkshopChunkInWorkers(chunks(3), workerCount = 0) { index, _ -> seen += index }
        assertEquals(listOf(0, 1, 2), seen)
    }

    @Test
    fun workerFailureCancelsBlockedSiblingAndDoesNotClaimMoreChunks() {
        assertWorkerFailureEndsBatch(IOException("chunk failed"))
    }

    @Test
    fun workerCancellationCancelsBlockedSiblingAndDoesNotClaimMoreChunks() {
        assertWorkerFailureEndsBatch(CancellationException("chunk cancelled"))
    }

    @Test
    fun callerCancellationWaitsForBlockedWorkersToStop() = runBlocking {
        withTimeout(5_000) {
            val firstWave = CompletableDeferred<Unit>()
            var started = 0
            var stopped = 0
            val batch = launch {
                forEachWorkshopChunkInWorkers(chunks(8), workerCount = 2) { _, _ ->
                    if (++started == 2) firstWave.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        stopped++
                    }
                }
            }
            firstWave.await()
            batch.cancelAndJoin()
            assertTrue(batch.isCancelled)
            assertEquals(2, started)
            assertEquals(2, stopped)
        }
    }

    @Test
    fun fixedWorkersKeepFewerJobsLiveAtTheSameConcurrency() = runBlocking {
        withTimeout(5_000) {
            val chunks = chunks(4_096)
            val workerCount = 4
            // Same dispatcher, input and blocked actions; only the scheduling strategy changes.
            val eagerJobs = countJobsAtGate(chunks.size, workerCount) { action ->
                coroutineScope {
                    val semaphore = Semaphore(workerCount)
                    chunks.mapIndexed { index, _ ->
                        async { semaphore.withPermit { action(index) } }
                    }.awaitAll()
                }
            }
            val fixedJobs = countJobsAtGate(chunks.size, workerCount) { action ->
                forEachWorkshopChunkInWorkers(chunks, workerCount) { index, _ -> action(index) }
            }
            assertEquals(chunks.size, eagerJobs)
            assertEquals(workerCount, fixedJobs)
        }
    }

    private fun assertWorkerFailureEndsBatch(failure: Exception) = runBlocking {
        withTimeout(5_000) {
            val siblingStarted = CompletableDeferred<Unit>()
            var siblingStopped = false
            val seen = mutableListOf<Int>()
            val actual = runCatching {
                forEachWorkshopChunkInWorkers(chunks(8), workerCount = 2) { index, _ ->
                    seen += index
                    when (index) {
                        0 -> {
                            siblingStarted.await()
                            throw failure
                        }
                        1 -> {
                            siblingStarted.complete(Unit)
                            try {
                                awaitCancellation()
                            } finally {
                                siblingStopped = true
                            }
                        }
                        else -> error("Unexpected chunk after failure: $index")
                    }
                }
            }.exceptionOrNull()

            assertEquals(failure.javaClass, actual?.javaClass)
            assertEquals(failure.message, actual?.message)
            assertTrue(siblingStopped)
            assertEquals(listOf(0, 1), seen)
        }
    }

    private suspend fun countJobsAtGate(
        chunkCount: Int,
        workerCount: Int,
        schedule: suspend (suspend (Int) -> Unit) -> Unit,
    ): Int = coroutineScope {
        val firstWave = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var started = 0
        var active = 0
        var peak = 0
        val batch = async {
            schedule {
                peak = maxOf(peak, ++active)
                if (++started == workerCount) firstWave.complete(Unit)
                release.await()
                active--
            }
        }
        firstWave.await()
        assertEquals(workerCount, active)
        // Each scheduler creates one coroutineScope directly below the driver.
        val liveJobs = batch.children.single().children.count()
        release.complete(Unit)
        batch.await()
        assertEquals(chunkCount, started)
        assertEquals(workerCount, peak)
        liveJobs
    }

    private fun chunks(count: Int): List<ManifestChunk> = List(count) { index ->
        ManifestChunk(
            id = ByteArray(0),
            checksum = 0u,
            offset = index.toLong(),
            compressedLength = 1,
            uncompressedLength = 1,
        )
    }
}

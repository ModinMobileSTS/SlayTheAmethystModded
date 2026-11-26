package top.apricityx.workshop.workshop

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import java.util.concurrent.atomic.AtomicInteger

/**
 * Workers inherit the caller's dispatcher and claim the next index in [chunks] as they finish.
 * [action] receives the original list index, but execution and completion need not be in order.
 * A failure (including cancellation) ends the whole batch.
 */
internal suspend fun forEachWorkshopChunkInWorkers(
    chunks: List<ManifestChunk>,
    workerCount: Int,
    action: suspend (index: Int, chunk: ManifestChunk) -> Unit,
) {
    coroutineScope {
        val nextIndex = AtomicInteger(0)
        val chunkCount = chunks.size
        List(minOf(chunkCount, workerCount.coerceAtLeast(1))) {
            async {
                while (true) {
                    ensureActive()
                    val index = nextIndex.getAndIncrement()
                    if (index !in 0 until chunkCount) return@async
                    action(index, chunks[index])
                }
            }
        }.awaitAll() // Also propagate a worker's CancellationException to its siblings.
    }
}

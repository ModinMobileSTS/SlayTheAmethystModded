package io.stamethyst.backend.mods

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class WorkshopMigrationQueueTest {
    @Test
    fun canCancelBeforeCommitButNotAfterItStarts() = runBlocking {
        withTimeout(5_000) {
            val finishCommit = CompletableDeferred<Unit>()
            val preparing = WorkshopLegacyMigration.Entry("prepare", "Prepare", emptyList(), WorkshopLegacyMigration.WorkshopKey(646570u, 1uL))
            val committing = WorkshopLegacyMigration.Entry("commit", "Commit", emptyList(), WorkshopLegacyMigration.WorkshopKey(646570u, 2uL))
            val queue = WorkshopMigrationQueue(this) { entry, _, prepare, commit ->
                prepare()
                if (entry == preparing) CompletableDeferred<Unit>().await()
                commit()
                finishCommit.await()
            }
            queue.enqueue(listOf(preparing, committing))
            queue.tasks.first {
                it[preparing.id]?.phase == WorkshopMigrationQueue.Phase.Preparing &&
                    it[committing.id]?.phase == WorkshopMigrationQueue.Phase.Installing
            }
            queue.cancel(preparing.id)
            queue.cancel(committing.id)
            finishCommit.complete(Unit)
            val ended = queue.tasks.first { it.values.none(WorkshopMigrationQueue.Task::active) }
            assertEquals(WorkshopMigrationQueue.Phase.Cancelled, ended.getValue(preparing.id).phase)
            assertEquals(WorkshopMigrationQueue.Phase.Succeeded, ended.getValue(committing.id).phase)
        }
    }

    @Test
    fun runsFiveAtOnceDeduplicatesAndKeepsGoingAfterFailureAndCancellation() = runBlocking {
        withTimeout(5_000) {
            val entered = Channel<String>(Channel.UNLIMITED)
            val release = (1..7).associate { "$it" to CompletableDeferred<Unit>() }
            var fail = true
            val queue = WorkshopMigrationQueue(this) { entry, progress, _, install ->
                progress(23)
                entered.send(entry.id)
                release.getValue(entry.id).await()
                if (entry.id == "1" && fail) throw IOException("test download failure")
                install()
            }
            val entries = (1..7).map { id ->
                WorkshopLegacyMigration.Entry("$id", "mod $id", emptyList(), WorkshopLegacyMigration.WorkshopKey(646570u, id.toULong()))
            }
            val local = WorkshopLegacyMigration.Entry("local", "local", emptyList(), skip = WorkshopLegacyMigration.Skip.NoWorkshopId)
            queue.enqueue(entries + local + entries.first())
            assertEquals((1..5).map(Int::toString).toSet(), List(5) { entered.receive() }.toSet())
            assertEquals(WorkshopMigrationQueue.Phase.Queued, queue.tasks.value.getValue("6").phase)
            assertEquals(23, queue.tasks.value.getValue("5").progress)
            assertFalse(queue.tasks.value.containsKey(local.id))
            queue.cancel("7")
            release.getValue("1").complete(Unit)
            assertEquals("6", entered.receive())
            release.values.forEach { it.complete(Unit) }
            val ended = queue.tasks.first { it.values.none(WorkshopMigrationQueue.Task::active) }
            assertEquals(WorkshopMigrationQueue.Phase.Failed, ended.getValue("1").phase)
            assertEquals(WorkshopMigrationQueue.Phase.Cancelled, ended.getValue("7").phase)
            assertEquals(WorkshopMigrationQueue.Phase.Succeeded, ended.getValue("6").phase)
            fail = false
            // An enqueue after the previous worker has fully settled retries only the failed item.
            queue.enqueue(listOf(entries.first(), entries[5]))
            assertEquals("1", entered.receive())
            assertEquals(WorkshopMigrationQueue.Phase.Succeeded, queue.tasks.first {
                it.getValue("1").phase == WorkshopMigrationQueue.Phase.Succeeded
            }.getValue("1").phase)
        }
    }

    @Test
    fun fiveSuccessesShareOneWindowAndLaterSuccessesStillRefresh() = runBlocking {
        withTimeout(5_000) {
            val windows = RefreshWindows()
            val entries = (1..8).map(::entry)
            val release = entries.associate { it.id to CompletableDeferred<Unit>() }
            val queue = WorkshopMigrationQueue(this, waitForRefreshWindow = windows::await) { item, _, _, commit ->
                release.getValue(item.id).await()
                commit()
            }
            val refreshes = Channel<Set<String>>(Channel.UNLIMITED)
            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                queue.collectRefreshRequests { refreshes.trySend(queue.tasks.value.succeededIds()).isSuccess }
            }
            queue.enqueue(entries)

            val firstWave = entries.take(5).map { it.id }.toSet()
            release.getValue(entries.first().id).complete(Unit)
            val firstWindow = windows.next()
            entries.subList(1, 5).forEach { release.getValue(it.id).complete(Unit) }
            queue.tasks.first { it.succeededIds() == firstWave }
            assertFalse(refreshes.tryReceive().isSuccess)
            assertFalse(windows.started.tryReceive().isSuccess)
            assertTrue(queue.tasks.value.getValue(entries[7].id).active)

            firstWindow.complete(Unit)
            assertEquals(firstWave, refreshes.receive())

            val bothWaves = entries.take(7).map { it.id }.toSet()
            release.getValue(entries[5].id).complete(Unit)
            val secondWindow = windows.next()
            release.getValue(entries[6].id).complete(Unit)
            queue.tasks.first { it.succeededIds() == bothWaves }
            assertFalse(refreshes.tryReceive().isSuccess)
            assertFalse(windows.started.tryReceive().isSuccess)
            secondWindow.complete(Unit)
            assertEquals(bothWaves, refreshes.receive())

            // Even with work continuously active, neither window waits for the whole queue.
            queue.cancel(entries.last().id)
            queue.tasks.first { it.values.none(WorkshopMigrationQueue.Task::active) }
            assertFalse(windows.started.tryReceive().isSuccess)
            assertFalse(refreshes.tryReceive().isSuccess)
            collector.cancelAndJoin()
        }
    }

    @Test
    fun failureAndCancellationNeverOpenARefreshWindow() = runBlocking {
        withTimeout(5_000) {
            val windows = RefreshWindows()
            val failed = entry(1)
            val cancelled = entry(2)
            val queue = WorkshopMigrationQueue(this, waitForRefreshWindow = windows::await) { item, _, prepare, _ ->
                if (item == failed) throw IOException("test download failure")
                prepare()
                CompletableDeferred<Unit>().await()
            }
            queue.enqueue(listOf(failed, cancelled))
            queue.tasks.first { it[cancelled.id]?.phase == WorkshopMigrationQueue.Phase.Preparing }
            queue.cancel(cancelled.id)
            val ended = queue.tasks.first { it.values.none(WorkshopMigrationQueue.Task::active) }
            assertEquals(WorkshopMigrationQueue.Phase.Failed, ended.getValue(failed.id).phase)
            assertEquals(WorkshopMigrationQueue.Phase.Cancelled, ended.getValue(cancelled.id).phase)
            assertFalse(windows.started.tryReceive().isSuccess)
        }
    }

    @Test
    fun refreshWithoutACollectorSurvivesRejectionButDoesNotReplayAfterAcceptance() = runBlocking {
        withTimeout(5_000) {
            val windows = RefreshWindows()
            val queue = WorkshopMigrationQueue(this, waitForRefreshWindow = windows::await) { _, _, _, commit ->
                commit()
            }
            queue.enqueue(listOf(entry(1)))
            windows.next().complete(Unit)
            // Let the window close without a launcher collector.
            yield()

            var rejected = 0
            val oldCollector = launch(start = CoroutineStart.UNDISPATCHED) {
                queue.collectRefreshRequests {
                    rejected++
                    false
                }
            }
            assertEquals(1, rejected)
            oldCollector.cancelAndJoin()

            var accepted = 0
            val newCollector = launch(start = CoroutineStart.UNDISPATCHED) {
                queue.collectRefreshRequests {
                    accepted++
                    true
                }
            }
            assertEquals(1, accepted)
            newCollector.cancelAndJoin()

            val restartedCollector = launch(start = CoroutineStart.UNDISPATCHED) {
                queue.collectRefreshRequests {
                    accepted++
                    true
                }
            }
            assertEquals(1, accepted)
            restartedCollector.cancelAndJoin()
        }
    }

    @Test
    fun cancellingDuringDownloadRejectsLaterProgressAndSettlesInactive() = runBlocking {
        withTimeout(5_000) {
            val entered = CompletableDeferred<Unit>()
            val resumeAfterCancel = java.util.concurrent.CountDownLatch(1)
            var progressThrewCancel = false
            val item = entry(1)
            val queue = WorkshopMigrationQueue(this) { _, progress, _, _ ->
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    entered.complete(Unit)
                    resumeAfterCancel.await(2, java.util.concurrent.TimeUnit.SECONDS)
                    try {
                        progress(50)
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        progressThrewCancel = true
                        throw cancelled
                    }
                }
            }
            queue.enqueue(listOf(item))
            entered.await()
            queue.cancel(item.id)
            resumeAfterCancel.countDown()
            val ended = queue.tasks.first { it.values.none(WorkshopMigrationQueue.Task::active) }
            assertTrue(progressThrewCancel)
            assertEquals(WorkshopMigrationQueue.Phase.Cancelled, ended.getValue(item.id).phase)
        }
    }

    private class RefreshWindows {
        val started = Channel<CompletableDeferred<Unit>>(Channel.UNLIMITED)

        suspend fun await(millis: Long) {
            assertEquals(200L, millis)
            val elapsed = CompletableDeferred<Unit>()
            started.send(elapsed)
            elapsed.await()
        }

        suspend fun next(): CompletableDeferred<Unit> = started.receive()
    }

    private fun entry(id: Int) = WorkshopLegacyMigration.Entry(
        "$id", "mod $id", emptyList(), WorkshopLegacyMigration.WorkshopKey(646570u, id.toULong()),
    )

    private fun Map<String, WorkshopMigrationQueue.Task>.succeededIds() = values
        .filter { it.phase == WorkshopMigrationQueue.Phase.Succeeded }
        .map { it.entry.id }
        .toSet()
}

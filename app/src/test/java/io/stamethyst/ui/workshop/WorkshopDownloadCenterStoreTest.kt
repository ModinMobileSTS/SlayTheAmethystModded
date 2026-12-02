package io.stamethyst.ui.workshop

import io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus
import io.stamethyst.backend.workshop.WorkshopItemDetails
import io.stamethyst.backend.workshop.WorkshopItemSummary
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WorkshopDownloadCenterStoreTest {
    @Before
    fun setUp() {
        WorkshopDownloadCenterStore.clearLocalPreparationState()
        WorkshopDownloadCenterStore.replaceInMemory(emptyList())
    }

    @After
    fun tearDown() {
        WorkshopDownloadCenterStore.clearLocalPreparationState()
        WorkshopDownloadCenterStore.replaceInMemory(emptyList())
    }

    @Test
    fun loadedTasksAreOrderedByMostRecentUpdate() {
        WorkshopDownloadCenterStore.replaceInMemory(listOf(task(1u, 100), task(2u, 300), task(3u, 200)))

        assertOrder(2u, 3u, 1u)
    }

    @Test
    fun restartingExistingTaskMovesItToTopWithoutDuplicatingIt() {
        WorkshopDownloadCenterStore.replaceInMemory(listOf(task(1u, 100), task(2u, 200)))

        WorkshopDownloadCenterStore.upsertInMemory(task(1u, 300, WorkshopDownloadTaskStatus.Queued))

        assertOrder(1u, 2u)
        assertEquals(WorkshopDownloadTaskStatus.Queued, WorkshopDownloadCenterStore.taskStatuses[1uL])
    }

    @Test
    fun statusUpdateMovesTaskToTop() {
        WorkshopDownloadCenterStore.replaceInMemory(listOf(task(1u, 100), task(2u, 200)))

        WorkshopDownloadCenterStore.updateInMemory(1u) {
            it.copy(status = WorkshopDownloadTaskStatus.Completed, updatedAtMillis = 300)
        }

        assertOrder(1u, 2u)
        assertEquals(WorkshopDownloadTaskStatus.Completed, WorkshopDownloadCenterStore.taskStatuses[1uL])
    }

    @Test
    fun olderTaskDoesNotDisplaceMoreRecentlyUpdatedTask() {
        WorkshopDownloadCenterStore.upsertInMemory(task(1u, 300))
        WorkshopDownloadCenterStore.upsertInMemory(task(2u, 100))
        WorkshopDownloadCenterStore.upsertInMemory(task(3u, 200))

        assertOrder(1u, 3u, 2u)
    }

    @Test
    fun launcherRefreshKeepsFinishedTasksInRecencyOrder() {
        WorkshopDownloadCenterStore.replaceInMemory(
            listOf(task(1u, 300, WorkshopDownloadTaskStatus.Completed), task(2u, 100)),
        )

        WorkshopDownloadCenterStore.replaceLauncherCardTasksInMemory(listOf(task(2u, 200)))

        assertOrder(1u, 2u)
    }

    @Test
    fun displayOrderDoesNotChangeQueuedTaskExecutionOrder() {
        WorkshopDownloadCenterStore.replaceInMemory(
            listOf(task(1u, 100, WorkshopDownloadTaskStatus.Queued), task(2u, 200, WorkshopDownloadTaskStatus.Queued)),
        )

        assertOrder(2u, 1u)
        assertEquals(1uL, WorkshopDownloadCenterStore.nextQueuedTask()?.publishedFileId)
    }

    @Test
    fun taskProgressesTracksActiveAndPausedTasksAndComputesAggregate() {
        WorkshopDownloadCenterStore.replaceInMemory(
            listOf(
                task(1u, 100, WorkshopDownloadTaskStatus.Downloading).copy(downloadedBytes = 200L, totalBytes = 1000L),
                task(2u, 200, WorkshopDownloadTaskStatus.Downloading).copy(downloadedBytes = 600L, totalBytes = 1000L),
                task(3u, 300, WorkshopDownloadTaskStatus.Paused).copy(downloadedBytes = 500L, totalBytes = 1000L),
                task(4u, 400, WorkshopDownloadTaskStatus.Completed).copy(downloadedBytes = 1000L, totalBytes = 1000L),
            ),
        )

        assertEquals(0.2f, WorkshopDownloadCenterStore.taskProgresses[1uL]!!, 0.001f)
        assertEquals(0.6f, WorkshopDownloadCenterStore.taskProgresses[2uL]!!, 0.001f)
        assertEquals(0.5f, WorkshopDownloadCenterStore.taskProgresses[3uL]!!, 0.001f)
        assertEquals(null, WorkshopDownloadCenterStore.taskProgresses[4uL])
        // Aggregate active download progress averages active (Downloading) tasks only: (0.2 + 0.6) / 2 = 0.4
        assertEquals(0.4f, WorkshopDownloadCenterStore.aggregateActiveDownloadProgress()!!, 0.001f)
    }

    @Test
    fun moveQueuedTaskToFrontInMemoryUpdatesQueueOrderImmediately() {
        WorkshopDownloadCenterStore.replaceInMemory(
            listOf(
                task(1u, 100, WorkshopDownloadTaskStatus.Queued),
                task(2u, 200, WorkshopDownloadTaskStatus.Queued),
                task(3u, 300, WorkshopDownloadTaskStatus.Queued),
            ),
        )

        WorkshopDownloadCenterStore.moveQueuedTaskToFrontInMemory(3uL)

        assertEquals(3uL, WorkshopDownloadCenterStore.nextQueuedTask()?.publishedFileId)
        val sections = downloadSections(WorkshopDownloadCenterStore.tasks)
        assertEquals(listOf(3uL, 1uL, 2uL), sections.queue.map { it.publishedFileId })
    }

    @Test
    fun localPreparationTaskSurvivesDiskPollingAndLauncherRefresh() {
        val preparing = task(10u, 500, WorkshopDownloadTaskStatus.Queued).copy(
            message = "正在检查前置模组",
            preparationStage = WorkshopDownloadPreparationStage.CheckingDependencies,
        )
        WorkshopDownloadCenterStore.beginLocalPreparation(preparing)
        assertTrue(WorkshopDownloadCenterStore.isPreparing(10uL))
        assertEquals(WorkshopDownloadTaskStatus.Queued, WorkshopDownloadCenterStore.taskStatuses[10uL])

        // 500ms disk poll returns empty or unrelated tasks -> preparing task must stay visible.
        WorkshopDownloadCenterStore.replaceInMemory(listOf(task(1u, 100, WorkshopDownloadTaskStatus.Downloading)))
        assertEquals(listOf(10uL, 1uL), WorkshopDownloadCenterStore.tasks.map { it.publishedFileId })
        assertEquals(
            WorkshopDownloadPreparationStage.CheckingDependencies,
            WorkshopDownloadCenterStore.find(10uL)?.preparationStage,
        )

        WorkshopDownloadCenterStore.replaceLauncherCardTasksInMemory(emptyList())
        assertEquals(listOf(10uL), WorkshopDownloadCenterStore.tasks.map { it.publishedFileId })
    }

    @Test
    fun cancellingLocalPreparationRestoresPreviousCompletedHistoryTask() {
        val previous = task(42u, 100, WorkshopDownloadTaskStatus.Completed)
        WorkshopDownloadCenterStore.replaceInMemory(listOf(previous))

        val preparing = task(42u, 500, WorkshopDownloadTaskStatus.Queued).copy(
            preparationStage = WorkshopDownloadPreparationStage.CheckingDependencies,
        )
        WorkshopDownloadCenterStore.beginLocalPreparation(preparing)
        assertEquals(WorkshopDownloadTaskStatus.Queued, WorkshopDownloadCenterStore.find(42uL)?.status)

        assertTrue(WorkshopDownloadCenterStore.cancelLocalPreparationTask(42uL))
        assertFalse(WorkshopDownloadCenterStore.isPreparing(42uL))
        assertEquals(WorkshopDownloadTaskStatus.Completed, WorkshopDownloadCenterStore.find(42uL)?.status)
        assertEquals(100L, WorkshopDownloadCenterStore.find(42uL)?.updatedAtMillis)
    }

    @Test
    fun failedPreparationTaskStaysInAttentionAcrossPollsAndYieldsToNewActiveDiskDownload() {
        val preparing = task(77u, 100, WorkshopDownloadTaskStatus.Queued).copy(
            preparationStage = WorkshopDownloadPreparationStage.CheckingDependencies,
        )
        WorkshopDownloadCenterStore.beginLocalPreparation(preparing)
        WorkshopDownloadCenterStore.markLocalPreparationFailed(
            publishedFileId = 77uL,
            message = "前置检查失败：timeout",
            errorMessage = "前置检查失败：timeout",
            updatedAtMillis = 200L,
        )

        assertFalse(WorkshopDownloadCenterStore.isPreparing(77uL))
        assertEquals(WorkshopDownloadTaskStatus.Failed, WorkshopDownloadCenterStore.taskStatuses[77uL])

        // Disk poll with empty list keeps the failed preparation entry in Attention.
        WorkshopDownloadCenterStore.replaceInMemory(emptyList())
        val sections = downloadSections(WorkshopDownloadCenterStore.tasks)
        assertEquals(listOf(77uL), sections.attention.map { it.publishedFileId })
        assertEquals(WorkshopDownloadPreparationStage.Failed, sections.attention.single().preparationStage)

        // If another flow starts a real active download on disk, the stale local failure yields to it.
        WorkshopDownloadCenterStore.replaceInMemory(listOf(task(77u, 300, WorkshopDownloadTaskStatus.Downloading)))
        assertEquals(WorkshopDownloadTaskStatus.Downloading, WorkshopDownloadCenterStore.find(77uL)?.status)
        assertEquals(WorkshopDownloadPreparationStage.None, WorkshopDownloadCenterStore.find(77uL)?.preparationStage)
    }

    @Test
    fun pendingPersistProtectsQueuedTaskUntilDiskCatchesUp() {
        val preparing = task(55u, 100, WorkshopDownloadTaskStatus.Queued).copy(
            preparationStage = WorkshopDownloadPreparationStage.CheckingDependencies,
        )
        WorkshopDownloadCenterStore.beginLocalPreparation(preparing)

        val queued = task(55u, 200, WorkshopDownloadTaskStatus.Queued)
        WorkshopDownloadCenterStore.promoteToPendingPersist(queued)
        assertFalse(WorkshopDownloadCenterStore.isPreparing(55uL))

        // Stale poll before disk write finishes must not drop the promoted queued task.
        WorkshopDownloadCenterStore.replaceInMemory(emptyList())
        assertEquals(listOf(55uL), WorkshopDownloadCenterStore.tasks.map { it.publishedFileId })

        // Once disk catches up with a newer Resolving/Downloading state, disk wins cleanly.
        val resolving = task(55u, 250, WorkshopDownloadTaskStatus.Resolving)
        WorkshopDownloadCenterStore.replaceInMemory(listOf(resolving))
        assertEquals(WorkshopDownloadTaskStatus.Resolving, WorkshopDownloadCenterStore.find(55uL)?.status)

        // After disk caught up, removing from disk is respected.
        WorkshopDownloadCenterStore.replaceInMemory(emptyList())
        assertNull(WorkshopDownloadCenterStore.find(55uL))
    }

    @Test
    fun localPreparationTaskDoesNotAffectNextQueuedOrPrioritizeOrder() {
        val ready = task(1u, 200, WorkshopDownloadTaskStatus.Queued)
        WorkshopDownloadCenterStore.replaceInMemory(listOf(ready))
        val preparing = task(2u, 100, WorkshopDownloadTaskStatus.Queued).copy(
            preparationStage = WorkshopDownloadPreparationStage.CheckingDependencies,
        )
        WorkshopDownloadCenterStore.beginLocalPreparation(preparing)

        assertEquals(1uL, WorkshopDownloadCenterStore.nextQueuedTask()?.publishedFileId)
        WorkshopDownloadCenterStore.moveQueuedTaskToFrontInMemory(2uL)
        assertEquals(100L, WorkshopDownloadCenterStore.find(2uL)?.updatedAtMillis)
    }

    private fun assertOrder(vararg ids: ULong) {
        assertEquals(ids.toList(), WorkshopDownloadCenterStore.tasks.map { it.publishedFileId })
    }

    private fun task(
        id: ULong,
        updatedAtMillis: Long,
        status: WorkshopDownloadTaskStatus = WorkshopDownloadTaskStatus.Downloading,
    ): WorkshopDownloadTaskUi = WorkshopDownloadTaskUi(
        publishedFileId = id,
        title = "Task $id",
        status = status,
        message = "",
        updatedAtMillis = updatedAtMillis,
        details = WorkshopItemDetails(
            summary = WorkshopItemSummary(
                appId = 646570u,
                publishedFileId = id,
                title = "Task $id",
                previewUrl = "",
                description = "",
            ),
        ),
    )
}

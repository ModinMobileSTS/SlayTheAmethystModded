package io.stamethyst.ui.workshop

import io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus
import io.stamethyst.backend.workshop.WorkshopItemDetails
import io.stamethyst.backend.workshop.WorkshopItemSummary
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WorkshopDownloadPreparationCoordinatorTest {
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

    private fun summary(id: ULong, title: String = "Mod $id") = WorkshopItemSummary(
        publishedFileId = id,
        appId = 646570u,
        title = title,
        previewUrl = "https://example.com/$id.png",
        description = "",
    )

    private fun details(
        id: ULong,
        title: String = "Mod $id",
        dependencies: List<WorkshopItemSummary> = emptyList(),
    ) = WorkshopItemDetails(
        summary = summary(id, title),
        dependencies = dependencies,
    )

    @Test
    fun asyncPreparationAddsTaskAndEmitsFlightImmediatelyWithoutDuplicateFlightOnPromotion() = runBlocking {
        var now = 1_000L
        val engine = WorkshopDownloadPreparationEngine(scope = this, clock = { ++now })
        val emitted = mutableListOf<List<ULong>>()
        val collector = launch {
            engine.downloadUiEvents.collect { event ->
                if (event is WorkshopDownloadUiEvent.Enqueued) {
                    emitted += event.items.map { it.publishedFileId }
                }
            }
        }
        yield()

        val detailsDeferred = CompletableDeferred<WorkshopItemDetails>()
        val promoted = mutableListOf<Pair<ULong, Boolean>>()

        val started = engine.startAsyncPreparation(
            item = summary(10uL, "Alpha"),
            checkingMessage = "正在检查前置模组",
            awaitingDependenciesMessage = "等待确认前置模组",
            formatFailureMessage = { "前置检查失败：${it.message}" },
            prepareDetails = { detailsDeferred.await() },
            loadInstalledMods = { emptyList() },
            isBlocked = { false },
            onEnqueuePrepared = { item, preparedDetails, emitEvent ->
                promoted += item.publishedFileId to emitEvent
                WorkshopDownloadCenterStore.promoteToPendingPersist(
                    WorkshopDownloadTaskUi(
                        publishedFileId = item.publishedFileId,
                        title = item.title,
                        status = WorkshopDownloadTaskStatus.Queued,
                        message = "等待下载",
                        updatedAtMillis = ++now,
                        details = preparedDetails,
                    ),
                )
                true
            },
        )

        assertTrue(started)
        // Immediately visible in Download Center before network preparation finishes.
        val localTask = WorkshopDownloadCenterStore.find(10uL)
        assertNotNull(localTask)
        assertEquals(WorkshopDownloadTaskStatus.Queued, localTask?.status)
        assertEquals(WorkshopDownloadPreparationStage.CheckingDependencies, localTask?.preparationStage)
        assertEquals("正在检查前置模组", localTask?.message)
        assertTrue(WorkshopDownloadCenterStore.isPreparing(10uL))

        yield()
        assertEquals(listOf(listOf(10uL)), emitted)

        // Duplicate clicks while preparing are ignored.
        assertFalse(
            engine.startAsyncPreparation(
                item = summary(10uL, "Alpha"),
                checkingMessage = "正在检查前置模组",
                awaitingDependenciesMessage = "等待确认前置模组",
                formatFailureMessage = { "fail" },
                prepareDetails = { details(10uL, "Alpha") },
                loadInstalledMods = { emptyList() },
                isBlocked = { false },
                onEnqueuePrepared = { _, _, _ -> true },
            ),
        )

        // Complete details with no missing dependencies -> promotes without emitting a second flight.
        detailsDeferred.complete(details(10uL, "Alpha"))
        yield()
        yield()

        assertEquals(listOf(10uL to false), promoted)
        assertEquals(listOf(listOf(10uL)), emitted)
        assertFalse(WorkshopDownloadCenterStore.isPreparing(10uL))
        assertEquals(WorkshopDownloadPreparationStage.None, WorkshopDownloadCenterStore.find(10uL)?.preparationStage)

        collector.cancel()
        engine.clear()
    }

    @Test
    fun cancellingMidPreparationPreventsResurrectionAndDependencyPrompt() = runBlocking {
        var now = 2_000L
        val engine = WorkshopDownloadPreparationEngine(scope = this, clock = { ++now })
        val detailsDeferred = CompletableDeferred<WorkshopItemDetails>()
        var promotedCount = 0

        engine.startAsyncPreparation(
            item = summary(20uL, "Beta"),
            checkingMessage = "正在检查前置模组",
            awaitingDependenciesMessage = "等待确认前置模组",
            formatFailureMessage = { "fail" },
            prepareDetails = { detailsDeferred.await() },
            loadInstalledMods = { emptyList() },
            isBlocked = { false },
            onEnqueuePrepared = { _, _, _ ->
                promotedCount++
                true
            },
        )
        yield()

        assertTrue(engine.cancelPreparation(20uL))
        assertNull(WorkshopDownloadCenterStore.find(20uL))
        assertFalse(WorkshopDownloadCenterStore.isPreparing(20uL))

        // Even if the in-flight request completes afterward, the cancelled item must stay gone.
        detailsDeferred.complete(details(20uL, "Beta", dependencies = listOf(summary(99uL, "Dep"))))
        yield()
        yield()

        assertEquals(0, promotedCount)
        assertNull(WorkshopDownloadCenterStore.find(20uL))
        assertNull(engine.currentPendingDependency)
        engine.clear()
    }

    @Test
    fun preparationFailureTransitionsTaskToAttentionAndAllowsCleanCancelOrRetry() = runBlocking {
        var now = 3_000L
        val engine = WorkshopDownloadPreparationEngine(scope = this, clock = { ++now })
        val previous = WorkshopDownloadTaskUi(
            publishedFileId = 30uL,
            title = "Gamma",
            status = WorkshopDownloadTaskStatus.Completed,
            message = "完成",
            updatedAtMillis = 500L,
            details = details(30uL, "Gamma"),
        )
        WorkshopDownloadCenterStore.replaceInMemory(listOf(previous))

        var failureText: String? = null
        val failDeferred = CompletableDeferred<WorkshopItemDetails>()
        engine.startAsyncPreparation(
            item = summary(30uL, "Gamma"),
            checkingMessage = "正在检查前置模组",
            awaitingDependenciesMessage = "等待确认前置模组",
            formatFailureMessage = { "前置检查失败：${it.message}" },
            prepareDetails = { failDeferred.await() },
            loadInstalledMods = { emptyList() },
            isBlocked = { false },
            onEnqueuePrepared = { _, _, _ -> true },
            onPreparationFailed = { failureText = it },
        )
        yield()

        failDeferred.completeExceptionally(IllegalStateException("Steam timeout"))
        yield()
        yield()

        assertEquals("前置检查失败：Steam timeout", failureText)
        val failedTask = WorkshopDownloadCenterStore.find(30uL)
        assertNotNull(failedTask)
        assertEquals(WorkshopDownloadTaskStatus.Failed, failedTask?.status)
        assertEquals(WorkshopDownloadPreparationStage.Failed, failedTask?.preparationStage)
        assertEquals("前置检查失败：Steam timeout", failedTask?.errorMessage)
        assertFalse(WorkshopDownloadCenterStore.isPreparing(30uL))

        // Survives disk polling and shows in Attention section.
        WorkshopDownloadCenterStore.replaceInMemory(listOf(previous))
        val sections = downloadSections(WorkshopDownloadCenterStore.tasks)
        assertEquals(listOf(30uL), sections.attention.map { it.publishedFileId })

        // Cancelling the failed update preparation restores the previous Completed history entry.
        assertTrue(engine.cancelPreparation(30uL))
        assertEquals(WorkshopDownloadTaskStatus.Completed, WorkshopDownloadCenterStore.find(30uL)?.status)
        assertEquals(WorkshopDownloadPreparationStage.None, WorkshopDownloadCenterStore.find(30uL)?.preparationStage)

        engine.clear()
    }

    @Test
    fun multipleMissingDependencyItemsQueueInOrderAndAutoPromoteWhenEarlierConfirmationSatisfiesDependency() = runBlocking {
        var now = 4_000L
        val engine = WorkshopDownloadPreparationEngine(scope = this, clock = { ++now })
        val emitted = mutableListOf<List<ULong>>()
        val collector = launch {
            engine.downloadUiEvents.collect { event ->
                if (event is WorkshopDownloadUiEvent.Enqueued) {
                    emitted += event.items.map { it.publishedFileId }
                }
            }
        }
        yield()

        val depShared = summary(100uL, "SharedDep")
        val depOther = summary(101uL, "OtherDep")
        val deferredA = CompletableDeferred<WorkshopItemDetails>()
        val deferredB = CompletableDeferred<WorkshopItemDetails>()
        val deferredC = CompletableDeferred<WorkshopItemDetails>()
        val enqueuedIds = mutableListOf<ULong>()

        fun enqueuePrepared(item: WorkshopItemSummary, itemDetails: WorkshopItemDetails?, emitEvent: Boolean): Boolean {
            enqueuedIds += item.publishedFileId
            WorkshopDownloadCenterStore.promoteToPendingPersist(
                WorkshopDownloadTaskUi(
                    publishedFileId = item.publishedFileId,
                    title = item.title,
                    status = WorkshopDownloadTaskStatus.Queued,
                    message = "等待下载",
                    updatedAtMillis = ++now,
                    details = itemDetails ?: WorkshopItemDetails(summary = item),
                ),
            )
            if (emitEvent) {
                engine.emitEnqueued(listOf(WorkshopDownloadFlightPayload(item.publishedFileId, item.title, item.previewUrl)))
            }
            return true
        }

        engine.startAsyncPreparation(
            item = summary(1uL, "Mod A"),
            checkingMessage = "正在检查前置模组",
            awaitingDependenciesMessage = "等待确认前置模组",
            formatFailureMessage = { "fail" },
            prepareDetails = { deferredA.await() },
            loadInstalledMods = { emptyList() },
            isBlocked = { false },
            onEnqueuePrepared = { s, d, e -> enqueuePrepared(s, d, e) },
        )
        engine.startAsyncPreparation(
            item = summary(2uL, "Mod B"),
            checkingMessage = "正在检查前置模组",
            awaitingDependenciesMessage = "等待确认前置模组",
            formatFailureMessage = { "fail" },
            prepareDetails = { deferredB.await() },
            loadInstalledMods = { emptyList() },
            isBlocked = { false },
            onEnqueuePrepared = { s, d, e -> enqueuePrepared(s, d, e) },
        )
        engine.startAsyncPreparation(
            item = summary(3uL, "Mod C"),
            checkingMessage = "正在检查前置模组",
            awaitingDependenciesMessage = "等待确认前置模组",
            formatFailureMessage = { "fail" },
            prepareDetails = { deferredC.await() },
            loadInstalledMods = { emptyList() },
            isBlocked = { false },
            onEnqueuePrepared = { s, d, e -> enqueuePrepared(s, d, e) },
        )
        yield()
        assertEquals(listOf(listOf(1uL), listOf(2uL), listOf(3uL)), emitted)

        // All three finish with missing dependencies: A needs SharedDep, B needs SharedDep, C needs SharedDep + OtherDep.
        deferredA.complete(details(1uL, "Mod A", dependencies = listOf(depShared)))
        yield()
        deferredB.complete(details(2uL, "Mod B", dependencies = listOf(depShared)))
        yield()
        deferredC.complete(details(3uL, "Mod C", dependencies = listOf(depShared, depOther)))
        yield()
        yield()

        assertEquals(listOf(1uL, 2uL, 3uL), engine.pendingDependencyQueue.map { it.details.summary.publishedFileId })
        assertEquals(1uL, engine.currentPendingDependency?.details?.summary?.publishedFileId)
        assertEquals(
            WorkshopDownloadPreparationStage.AwaitingDependencyConfirmation,
            WorkshopDownloadCenterStore.find(1uL)?.preparationStage,
        )

        // Confirming Mod A queues SharedDep + Mod A, emits flight ONLY for newly added SharedDep,
        // auto-promotes Mod B (since SharedDep is now queued!), and prunes SharedDep from Mod C's prompt!
        engine.confirmCurrentPendingDependency(
            installedMods = emptyList(),
            isBlocked = { false },
            onEnqueuePrepared = ::enqueuePrepared,
        )
        yield()

        assertEquals(listOf(100uL, 1uL, 2uL), enqueuedIds)
        // Only SharedDep (100) was newly flown; Mod A and Mod B already flew on initial click!
        assertEquals(listOf(listOf(1uL), listOf(2uL), listOf(3uL), listOf(100uL)), emitted)
        assertEquals(3uL, engine.currentPendingDependency?.details?.summary?.publishedFileId)
        assertEquals(listOf(101uL), engine.currentPendingDependency?.missingDependencies?.map { it.publishedFileId })

        // Dismissing Mod C removes Mod C from Download Center.
        engine.dismissCurrentPendingDependency(
            installedMods = emptyList(),
            isBlocked = { false },
            onEnqueuePrepared = ::enqueuePrepared,
        )
        assertNull(engine.currentPendingDependency)
        assertNull(WorkshopDownloadCenterStore.find(3uL))

        collector.cancel()
        engine.clear()
    }
}

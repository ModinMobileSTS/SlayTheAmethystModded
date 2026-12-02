package io.stamethyst.ui.workshop

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import io.stamethyst.R
import io.stamethyst.backend.workshop.WorkshopDownloadBlocklist
import io.stamethyst.backend.workshop.WorkshopDownloadProcessService
import io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus
import io.stamethyst.backend.workshop.WorkshopInstalledModRecord
import io.stamethyst.backend.workshop.WorkshopItemDetails
import io.stamethyst.backend.workshop.WorkshopItemSummary
import io.stamethyst.backend.workshop.WorkshopMetadataStore
import io.stamethyst.backend.workshop.WorkshopModCardState
import io.stamethyst.backend.workshop.isRunningDownload
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class WorkshopPendingDependencyDownload(
    val details: WorkshopItemDetails,
    val missingDependencies: List<WorkshopItemSummary>,
    val alreadyInDownloadCenter: Boolean = false,
)

internal class WorkshopDownloadPreparationEngine(
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private data class ActivePreparation(
        val token: Long,
        val job: Job,
    )

    private val _downloadUiEvents = MutableSharedFlow<WorkshopDownloadUiEvent>(extraBufferCapacity = 32)
    val downloadUiEvents = _downloadUiEvents.asSharedFlow()

    val pendingDependencyQueue = mutableStateListOf<WorkshopPendingDependencyDownload>()

    val currentPendingDependency: WorkshopPendingDependencyDownload?
        get() = pendingDependencyQueue.firstOrNull()

    private val activePreparations = LinkedHashMap<ULong, ActivePreparation>()
    private var nextToken = 0L

    fun emitEnqueued(items: List<WorkshopDownloadFlightPayload>) {
        if (items.isEmpty()) return
        _downloadUiEvents.tryEmit(WorkshopDownloadUiEvent.Enqueued(items))
    }

    fun startAsyncPreparation(
        item: WorkshopItemSummary,
        checkingMessage: String,
        awaitingDependenciesMessage: String,
        formatFailureMessage: (Throwable) -> String,
        prepareDetails: suspend () -> WorkshopItemDetails,
        onDetailsLoaded: (WorkshopItemDetails) -> Unit = {},
        loadInstalledMods: suspend () -> List<WorkshopInstalledModRecord>,
        isBlocked: (WorkshopItemSummary) -> Boolean,
        onBlocked: (WorkshopItemSummary) -> Unit = {},
        onEnqueuePrepared: (WorkshopItemSummary, WorkshopItemDetails, Boolean) -> Boolean,
        onPreparationFailed: (String) -> Unit = {},
        emitInitialFlight: Boolean = true,
    ): Boolean {
        val id = item.publishedFileId
        if (id in activePreparations || WorkshopDownloadCenterStore.isPreparing(id)) {
            return false
        }
        val preparingTask = WorkshopDownloadTaskUi(
            publishedFileId = id,
            title = item.title,
            status = WorkshopDownloadTaskStatus.Queued,
            message = checkingMessage,
            updatedAtMillis = clock(),
            details = WorkshopItemDetails(summary = item),
            previewUrl = item.previewUrl,
            description = item.description,
            authorName = item.authorName,
            fileSizeBytes = item.fileSizeBytes,
            totalBytes = item.fileSizeBytes.takeIf { it > 0L },
            preparationStage = WorkshopDownloadPreparationStage.CheckingDependencies,
        )
        WorkshopDownloadCenterStore.beginLocalPreparation(preparingTask)
        if (emitInitialFlight) {
            emitEnqueued(
                listOf(
                    WorkshopDownloadFlightPayload(
                        publishedFileId = id,
                        title = item.title,
                        previewUrl = item.previewUrl,
                    ),
                ),
            )
        }
        val token = ++nextToken
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val details = prepareDetails()
                if (!isCurrent(id, token)) return@launch
                onDetailsLoaded(details)
                if (isBlocked(details.summary)) {
                    finishActive(id, token)
                    WorkshopDownloadCenterStore.cancelLocalPreparationTask(id)
                    onBlocked(details.summary)
                    return@launch
                }
                val installedMods = loadInstalledMods()
                if (!isCurrent(id, token)) return@launch
                val missingDependencies = findMissingWorkshopDependencies(
                    dependencies = details.dependencies,
                    installedMods = installedMods,
                    downloadTasks = WorkshopDownloadCenterStore.tasks,
                )
                if (missingDependencies.isNotEmpty()) {
                    finishActive(id, token)
                    WorkshopDownloadCenterStore.markLocalPreparationAwaitingDependencies(
                        publishedFileId = id,
                        details = details,
                        message = awaitingDependenciesMessage,
                        updatedAtMillis = clock(),
                    )
                    enqueuePendingDependency(
                        WorkshopPendingDependencyDownload(
                            details = details,
                            missingDependencies = missingDependencies,
                            alreadyInDownloadCenter = true,
                        ),
                    )
                    return@launch
                }
                finishActive(id, token)
                onEnqueuePrepared(details.summary, details, false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (!isCurrent(id, token)) return@launch
                finishActive(id, token)
                val failureMessage = formatFailureMessage(error)
                WorkshopDownloadCenterStore.markLocalPreparationFailed(
                    publishedFileId = id,
                    message = failureMessage,
                    errorClass = error.javaClass.name,
                    errorMessage = failureMessage,
                    errorStackTrace = error.stackTraceToString(),
                    downloadLog = buildPreparationFailureLog(item, failureMessage, error),
                    updatedAtMillis = clock(),
                )
                onPreparationFailed(failureMessage)
            }
        }
        activePreparations[id] = ActivePreparation(token = token, job = job)
        job.start()
        return true
    }

    fun enqueuePendingDependency(pending: WorkshopPendingDependencyDownload) {
        val id = pending.details.summary.publishedFileId
        val existingIndex = pendingDependencyQueue.indexOfFirst { it.details.summary.publishedFileId == id }
        if (existingIndex >= 0) {
            pendingDependencyQueue[existingIndex] = pending
        } else {
            pendingDependencyQueue.add(pending)
        }
    }

    fun confirmCurrentPendingDependency(
        installedMods: List<WorkshopInstalledModRecord>,
        isBlocked: (WorkshopItemSummary) -> Boolean,
        onBlocked: (WorkshopItemSummary) -> Unit = {},
        onEnqueuePrepared: (WorkshopItemSummary, WorkshopItemDetails?, Boolean) -> Boolean,
    ): WorkshopPendingDependencyDownload? {
        val pending = pendingDependencyQueue.removeFirstOrNull() ?: return null
        val mainSummary = pending.details.summary
        if (isBlocked(mainSummary)) {
            if (pending.alreadyInDownloadCenter) {
                WorkshopDownloadCenterStore.cancelLocalPreparationTask(mainSummary.publishedFileId)
            }
            onBlocked(mainSummary)
            advancePendingDependencyQueue(installedMods, isBlocked, onBlocked, onEnqueuePrepared)
            return pending
        }
        val remainingMissing = findMissingWorkshopDependencies(
            dependencies = pending.missingDependencies,
            installedMods = installedMods,
            downloadTasks = WorkshopDownloadCenterStore.tasks,
        )
        val enqueuedPayloads = mutableListOf<WorkshopDownloadFlightPayload>()
        remainingMissing.forEach { dependency ->
            if (onEnqueuePrepared(dependency, null, false)) {
                enqueuedPayloads += WorkshopDownloadFlightPayload(
                    publishedFileId = dependency.publishedFileId,
                    title = dependency.title,
                    previewUrl = dependency.previewUrl,
                )
            }
        }
        if (onEnqueuePrepared(mainSummary, pending.details, false) && !pending.alreadyInDownloadCenter) {
            enqueuedPayloads += WorkshopDownloadFlightPayload(
                publishedFileId = mainSummary.publishedFileId,
                title = mainSummary.title,
                previewUrl = mainSummary.previewUrl,
            )
        }
        if (enqueuedPayloads.isNotEmpty()) {
            emitEnqueued(enqueuedPayloads)
        }
        advancePendingDependencyQueue(installedMods, isBlocked, onBlocked, onEnqueuePrepared)
        return pending
    }

    fun downloadCurrentPendingOnly(
        installedMods: List<WorkshopInstalledModRecord>,
        isBlocked: (WorkshopItemSummary) -> Boolean,
        onBlocked: (WorkshopItemSummary) -> Unit = {},
        onEnqueuePrepared: (WorkshopItemSummary, WorkshopItemDetails?, Boolean) -> Boolean,
    ): WorkshopPendingDependencyDownload? {
        val pending = pendingDependencyQueue.removeFirstOrNull() ?: return null
        val mainSummary = pending.details.summary
        if (isBlocked(mainSummary)) {
            if (pending.alreadyInDownloadCenter) {
                WorkshopDownloadCenterStore.cancelLocalPreparationTask(mainSummary.publishedFileId)
            }
            onBlocked(mainSummary)
        } else {
            onEnqueuePrepared(mainSummary, pending.details, !pending.alreadyInDownloadCenter)
        }
        advancePendingDependencyQueue(installedMods, isBlocked, onBlocked, onEnqueuePrepared)
        return pending
    }

    fun dismissCurrentPendingDependency(
        installedMods: List<WorkshopInstalledModRecord>,
        isBlocked: (WorkshopItemSummary) -> Boolean,
        onBlocked: (WorkshopItemSummary) -> Unit = {},
        onEnqueuePrepared: (WorkshopItemSummary, WorkshopItemDetails?, Boolean) -> Boolean,
    ): WorkshopPendingDependencyDownload? {
        val pending = pendingDependencyQueue.removeFirstOrNull() ?: return null
        if (pending.alreadyInDownloadCenter) {
            WorkshopDownloadCenterStore.cancelLocalPreparationTask(pending.details.summary.publishedFileId)
        }
        advancePendingDependencyQueue(installedMods, isBlocked, onBlocked, onEnqueuePrepared)
        return pending
    }

    fun cancelPreparation(publishedFileId: ULong): Boolean {
        val active = activePreparations.remove(publishedFileId)
        active?.job?.cancel()
        val removedPending = pendingDependencyQueue.removeAll { it.details.summary.publishedFileId == publishedFileId }
        val removedLocalTask = WorkshopDownloadCenterStore.cancelLocalPreparationTask(publishedFileId)
        return active != null || removedPending || removedLocalTask
    }

    fun clear() {
        activePreparations.values.toList().forEach { it.job.cancel() }
        activePreparations.clear()
        pendingDependencyQueue.clear()
        WorkshopDownloadCenterStore.clearLocalPreparationState()
    }

    private fun advancePendingDependencyQueue(
        installedMods: List<WorkshopInstalledModRecord>,
        isBlocked: (WorkshopItemSummary) -> Boolean,
        onBlocked: (WorkshopItemSummary) -> Unit,
        onEnqueuePrepared: (WorkshopItemSummary, WorkshopItemDetails?, Boolean) -> Boolean,
    ) {
        while (pendingDependencyQueue.isNotEmpty()) {
            val next = pendingDependencyQueue.first()
            val summary = next.details.summary
            if (isBlocked(summary)) {
                pendingDependencyQueue.removeFirstOrNull()
                if (next.alreadyInDownloadCenter) {
                    WorkshopDownloadCenterStore.cancelLocalPreparationTask(summary.publishedFileId)
                }
                onBlocked(summary)
                continue
            }
            val stillMissing = findMissingWorkshopDependencies(
                dependencies = next.missingDependencies,
                installedMods = installedMods,
                downloadTasks = WorkshopDownloadCenterStore.tasks,
            )
            if (stillMissing.isEmpty()) {
                pendingDependencyQueue.removeFirstOrNull()
                onEnqueuePrepared(summary, next.details, !next.alreadyInDownloadCenter)
            } else {
                if (stillMissing != next.missingDependencies) {
                    pendingDependencyQueue[0] = next.copy(missingDependencies = stillMissing)
                }
                break
            }
        }
    }

    private fun isCurrent(publishedFileId: ULong, token: Long): Boolean =
        activePreparations[publishedFileId]?.token == token

    private fun finishActive(publishedFileId: ULong, token: Long) {
        if (activePreparations[publishedFileId]?.token == token) {
            activePreparations.remove(publishedFileId)
        }
    }
}

internal object WorkshopDownloadPreparationCoordinator {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val persistenceMutex = Mutex()
    private val engine = WorkshopDownloadPreparationEngine(scope = scope)

    val downloadUiEvents = engine.downloadUiEvents
    val pendingDependencyQueue = engine.pendingDependencyQueue
    val currentPendingDependency: WorkshopPendingDependencyDownload?
        get() = engine.currentPendingDependency

    fun emitEnqueued(items: List<WorkshopDownloadFlightPayload>) {
        engine.emitEnqueued(items)
    }

    fun persistAsync(block: suspend () -> Unit) {
        scope.launch(Dispatchers.IO) {
            persistenceMutex.withLock {
                block()
            }
        }
    }

    fun startAsyncPreparation(
        context: Context,
        item: WorkshopItemSummary,
        prepareDetails: suspend () -> WorkshopItemDetails,
        onDetailsLoaded: (WorkshopItemDetails) -> Unit = {},
        installedModsHint: () -> List<WorkshopInstalledModRecord> = { emptyList() },
        onBlocked: (WorkshopItemSummary) -> Unit = {},
        onQueued: (WorkshopItemSummary, WorkshopInstalledModRecord, Boolean) -> Unit = { _, _, _ -> },
        onInstalledRecordPersisted: (WorkshopInstalledModRecord) -> Unit = {},
        onPreparationFailed: (String) -> Unit = {},
        emitInitialFlight: Boolean = true,
    ): Boolean {
        val appContext = context.applicationContext
        WorkshopDownloadCenterStore.initialize(appContext)
        return engine.startAsyncPreparation(
            item = item,
            checkingMessage = appContext.getString(R.string.workshop_status_checking_dependencies),
            awaitingDependenciesMessage = appContext.getString(R.string.workshop_download_task_message_awaiting_dependencies),
            formatFailureMessage = { error ->
                appContext.getString(
                    R.string.workshop_status_dependency_check_failed,
                    error.message ?: error.javaClass.simpleName,
                )
            },
            prepareDetails = prepareDetails,
            onDetailsLoaded = onDetailsLoaded,
            loadInstalledMods = {
                withContext(Dispatchers.IO) {
                    runCatching { WorkshopMetadataStore(appContext).list() }.getOrElse { installedModsHint() }
                }
            },
            isBlocked = WorkshopDownloadBlocklist::isBlocked,
            onBlocked = onBlocked,
            onEnqueuePrepared = { summary, details, emitEvent ->
                enqueuePreparedDownload(
                    context = appContext,
                    summary = summary,
                    details = details,
                    emitUiEvent = emitEvent,
                    installedMods = installedModsHint(),
                    onQueued = onQueued,
                    onInstalledRecordPersisted = onInstalledRecordPersisted,
                )
            },
            onPreparationFailed = onPreparationFailed,
            emitInitialFlight = emitInitialFlight,
        )
    }

    fun enqueuePendingDependency(pending: WorkshopPendingDependencyDownload) {
        engine.enqueuePendingDependency(pending)
    }

    fun enqueuePreparedDownload(
        context: Context,
        summary: WorkshopItemSummary,
        details: WorkshopItemDetails? = null,
        emitUiEvent: Boolean = true,
        installedMods: List<WorkshopInstalledModRecord> = emptyList(),
        onBlocked: (WorkshopItemSummary) -> Unit = {},
        onQueued: (WorkshopItemSummary, WorkshopInstalledModRecord, Boolean) -> Unit = { _, _, _ -> },
        onInstalledRecordPersisted: (WorkshopInstalledModRecord) -> Unit = {},
    ): Boolean {
        val appContext = context.applicationContext
        WorkshopDownloadCenterStore.initialize(appContext)
        if (WorkshopDownloadBlocklist.isBlocked(summary)) {
            WorkshopDownloadCenterStore.cancelLocalPreparationTask(summary.publishedFileId)
            onBlocked(summary)
            return false
        }
        val alreadyRunning = WorkshopDownloadCenterStore.tasks.any { it.status.isRunningDownload() }
        val queuedDetails = details ?: WorkshopItemDetails(summary = summary)
        val now = System.currentTimeMillis()
        val queuedTask = WorkshopDownloadTaskUi(
            publishedFileId = summary.publishedFileId,
            title = summary.title,
            status = WorkshopDownloadTaskStatus.Queued,
            message = if (alreadyRunning) {
                appContext.getString(R.string.workshop_status_added_to_queue)
            } else {
                appContext.getString(R.string.workshop_download_task_message_waiting)
            },
            updatedAtMillis = now,
            details = queuedDetails,
            previewUrl = summary.previewUrl,
            description = summary.description,
            authorName = summary.authorName,
            fileSizeBytes = summary.fileSizeBytes,
            totalBytes = summary.fileSizeBytes.takeIf { it > 0L },
            errorClass = "",
            errorMessage = "",
            errorStackTrace = "",
            downloadLog = "",
        )
        val queuedRecord = installedMods.firstOrNull {
            it.appId == summary.appId && it.publishedFileId == summary.publishedFileId
        }?.copy(
            cardState = WorkshopModCardState.Downloading,
            statusText = appContext.getString(R.string.workshop_download_task_message_waiting),
        ) ?: WorkshopInstalledModRecord(
            appId = summary.appId,
            publishedFileId = summary.publishedFileId,
            title = summary.title,
            description = summary.description,
            previewUrl = summary.previewUrl,
            versionText = summary.updatedAtMillis.toString(),
            updatedAtMillis = summary.updatedAtMillis,
            installedAtMillis = now,
            localJarPath = "",
            cardState = WorkshopModCardState.Downloading,
            statusText = appContext.getString(R.string.workshop_download_task_message_waiting),
            dependencies = queuedDetails.dependencies,
        )
        WorkshopDownloadCenterStore.promoteToPendingPersist(queuedTask)
        onQueued(summary, queuedRecord, alreadyRunning)
        if (emitUiEvent) {
            emitEnqueued(
                listOf(
                    WorkshopDownloadFlightPayload(
                        publishedFileId = summary.publishedFileId,
                        title = summary.title,
                        previewUrl = summary.previewUrl,
                    ),
                ),
            )
        }
        scope.launch(Dispatchers.IO) {
            val persisted = try {
                persistenceMutex.withLock {
                    WorkshopDownloadCenterStore.initialize(appContext)
                    WorkshopDownloadCenterStore.persistUpsert(queuedTask)
                    val record = WorkshopMetadataStore(appContext).markQueuedDownload(queuedRecord)
                    WorkshopDownloadProcessService.startNextQueued(appContext)
                    record
                }
            } finally {
                withContext(Dispatchers.Main.immediate) {
                    WorkshopDownloadCenterStore.completePendingPersist(
                        queuedTask.publishedFileId,
                        queuedTask.updatedAtMillis,
                    )
                }
            }
            if (persisted != queuedRecord) {
                withContext(Dispatchers.Main.immediate) {
                    onInstalledRecordPersisted(persisted)
                }
            }
        }
        return true
    }

    fun confirmCurrentPendingDependency(
        context: Context,
        installedMods: List<WorkshopInstalledModRecord>,
        onBlocked: (WorkshopItemSummary) -> Unit = {},
        onQueued: (WorkshopItemSummary, WorkshopInstalledModRecord, Boolean) -> Unit = { _, _, _ -> },
        onInstalledRecordPersisted: (WorkshopInstalledModRecord) -> Unit = {},
    ) {
        val appContext = context.applicationContext
        engine.confirmCurrentPendingDependency(
            installedMods = installedMods,
            isBlocked = WorkshopDownloadBlocklist::isBlocked,
            onBlocked = onBlocked,
            onEnqueuePrepared = { summary, details, emitEvent ->
                enqueuePreparedDownload(
                    context = appContext,
                    summary = summary,
                    details = details,
                    emitUiEvent = emitEvent,
                    installedMods = installedMods,
                    onBlocked = onBlocked,
                    onQueued = onQueued,
                    onInstalledRecordPersisted = onInstalledRecordPersisted,
                )
            },
        )
    }

    fun downloadCurrentPendingOnly(
        context: Context,
        installedMods: List<WorkshopInstalledModRecord>,
        onBlocked: (WorkshopItemSummary) -> Unit = {},
        onQueued: (WorkshopItemSummary, WorkshopInstalledModRecord, Boolean) -> Unit = { _, _, _ -> },
        onInstalledRecordPersisted: (WorkshopInstalledModRecord) -> Unit = {},
    ) {
        val appContext = context.applicationContext
        engine.downloadCurrentPendingOnly(
            installedMods = installedMods,
            isBlocked = WorkshopDownloadBlocklist::isBlocked,
            onBlocked = onBlocked,
            onEnqueuePrepared = { summary, details, emitEvent ->
                enqueuePreparedDownload(
                    context = appContext,
                    summary = summary,
                    details = details,
                    emitUiEvent = emitEvent,
                    installedMods = installedMods,
                    onBlocked = onBlocked,
                    onQueued = onQueued,
                    onInstalledRecordPersisted = onInstalledRecordPersisted,
                )
            },
        )
    }

    fun dismissCurrentPendingDependency(
        context: Context,
        installedMods: List<WorkshopInstalledModRecord>,
        onBlocked: (WorkshopItemSummary) -> Unit = {},
        onQueued: (WorkshopItemSummary, WorkshopInstalledModRecord, Boolean) -> Unit = { _, _, _ -> },
        onInstalledRecordPersisted: (WorkshopInstalledModRecord) -> Unit = {},
    ) {
        val appContext = context.applicationContext
        engine.dismissCurrentPendingDependency(
            installedMods = installedMods,
            isBlocked = WorkshopDownloadBlocklist::isBlocked,
            onBlocked = onBlocked,
            onEnqueuePrepared = { summary, details, emitEvent ->
                enqueuePreparedDownload(
                    context = appContext,
                    summary = summary,
                    details = details,
                    emitUiEvent = emitEvent,
                    installedMods = installedMods,
                    onBlocked = onBlocked,
                    onQueued = onQueued,
                    onInstalledRecordPersisted = onInstalledRecordPersisted,
                )
            },
        )
    }

    fun cancelPreparation(publishedFileId: ULong): Boolean = engine.cancelPreparation(publishedFileId)

    fun clearForTest() {
        engine.clear()
    }
}

private fun buildPreparationFailureLog(
    item: WorkshopItemSummary,
    failureMessage: String,
    error: Throwable,
): String {
    val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
    return buildString {
        appendLine("创意工坊下载准备失败")
        appendLine("Title: ${item.title}")
        appendLine("App ID: ${item.appId}")
        appendLine("Workshop ID: ${item.publishedFileId}")
        appendLine("$timestamp $failureMessage")
        val stackTrace = error.stackTraceToString().trim()
        if (stackTrace.isNotEmpty()) {
            appendLine(stackTrace)
        }
    }.trimEnd()
}

package io.stamethyst.ui.workshop

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateListOf
import io.stamethyst.R
import io.stamethyst.backend.workshop.WorkshopDownloadProcessService
import io.stamethyst.backend.workshop.WorkshopDownloadTaskRecord
import io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus
import io.stamethyst.backend.workshop.WorkshopDownloadTaskStore
import io.stamethyst.backend.workshop.WorkshopInterruptedDownloadRecovery
import io.stamethyst.backend.workshop.WorkshopItemDetails
import io.stamethyst.backend.workshop.WorkshopMetadataStore
import io.stamethyst.backend.workshop.WorkshopModCardState
import io.stamethyst.backend.workshop.recoverStoppedPendingInstall
import io.stamethyst.backend.workshop.WorkshopPendingInstallOperations
import io.stamethyst.backend.workshop.isActiveDownload
import io.stamethyst.backend.workshop.isRunningDownload
import io.stamethyst.backend.workshop.shouldRecoverInterruptedDownload
import io.stamethyst.backend.workshop.shouldShowOnLauncherCards

internal object WorkshopDownloadCenterStore {
    private const val ACTIVE_DOWNLOAD_RECOVERY_GRACE_MS = 30_000L

    val tasks = mutableStateListOf<WorkshopDownloadTaskUi>()
    val taskStatuses = mutableStateMapOf<ULong, WorkshopDownloadTaskStatus>()
    val taskProgresses = mutableStateMapOf<ULong, Float>()
    val preparingTaskIds = mutableStateMapOf<ULong, WorkshopDownloadPreparationStage>()
    private val localPreparationTasks = LinkedHashMap<ULong, WorkshopDownloadTaskUi>()
    private val previousDiskTasks = LinkedHashMap<ULong, WorkshopDownloadTaskUi>()
    private val pendingPersistedTasks = LinkedHashMap<ULong, WorkshopDownloadTaskUi>()
    private val initLock = Any()
    private var store: WorkshopDownloadTaskStore? = null
    private var appContext: Context? = null
    private var recoveredInterruptedDownloads = false
    private var recoveredLauncherVisibleInterruptedDownloads = false

    fun initialize(context: Context) {
        ensureStore(context)
    }

    fun loadTasksWithRecovery(context: Context): List<WorkshopDownloadTaskUi> {
        ensureStore(context)
        recoverInterruptedDownloadsIfNeeded(context)
        val tasks = loadTasks()
        return if (recoverStoppedPendingInstalls(context, tasks)) loadTasks() else tasks
    }

    fun loadLauncherCardTasksWithRecovery(context: Context): List<WorkshopDownloadTaskUi> {
        ensureStore(context)
        recoverLauncherVisibleInterruptedDownloadsIfNeeded(context)
        val tasks = loadLauncherCardTasks()
        return if (recoverStoppedPendingInstalls(context, tasks)) loadLauncherCardTasks() else tasks
    }

    fun refresh() {
        replaceInMemory(loadTasks())
    }

    fun loadTasks(): List<WorkshopDownloadTaskUi> {
        val records = store?.list().orEmpty()
        val context = appContext
        return records.map { it.toUi(context) }
    }

    fun loadLauncherCardTasks(): List<WorkshopDownloadTaskUi> {
        val records = store?.listLauncherVisible().orEmpty()
        val context = appContext
        return records.map { it.toUi(context) }
    }

    fun replaceInMemory(loadedTasks: List<WorkshopDownloadTaskUi>) {
        replaceInMemory(loadedTasks, preserveExistingFinishedTasks = false)
    }

    fun replaceLauncherCardTasksInMemory(loadedTasks: List<WorkshopDownloadTaskUi>) {
        replaceInMemory(loadedTasks, preserveExistingFinishedTasks = true)
    }

    private fun replaceInMemory(
        loadedTasks: List<WorkshopDownloadTaskUi>,
        preserveExistingFinishedTasks: Boolean,
    ) {
        val mergedLoadedTasks = mergeLocalOverlays(loadedTasks)
        val nextTasks = (if (preserveExistingFinishedTasks) {
            mergePreservingFinishedTasks(mergedLoadedTasks)
        } else {
            mergedLoadedTasks
        }).sortedByDescending { it.updatedAtMillis }
        replaceTaskStatuses(nextTasks)
        if (tasks == nextTasks) return
        tasks.clear()
        tasks.addAll(nextTasks)
    }

    private fun mergeLocalOverlays(loadedTasks: List<WorkshopDownloadTaskUi>): List<WorkshopDownloadTaskUi> {
        if (localPreparationTasks.isEmpty() && pendingPersistedTasks.isEmpty()) return loadedTasks
        val byId = LinkedHashMap<ULong, WorkshopDownloadTaskUi>(
            loadedTasks.size + localPreparationTasks.size + pendingPersistedTasks.size,
        )
        loadedTasks.forEach { task -> byId[task.publishedFileId] = task }

        if (pendingPersistedTasks.isNotEmpty()) {
            val iterator = pendingPersistedTasks.entries.iterator()
            while (iterator.hasNext()) {
                val (id, pendingTask) = iterator.next()
                val diskTask = byId[id]
                if (diskTask != null && diskTask.updatedAtMillis >= pendingTask.updatedAtMillis) {
                    iterator.remove()
                } else {
                    byId[id] = pendingTask
                }
            }
        }

        if (localPreparationTasks.isNotEmpty()) {
            val iterator = localPreparationTasks.entries.iterator()
            while (iterator.hasNext()) {
                val (id, localTask) = iterator.next()
                val diskTask = byId[id]
                if (localTask.preparationStage == WorkshopDownloadPreparationStage.Failed &&
                    diskTask != null &&
                    diskTask.status.isActiveDownload()
                ) {
                    iterator.remove()
                    previousDiskTasks.remove(id)
                    preparingTaskIds.remove(id)
                } else {
                    byId[id] = localTask
                }
            }
        }

        return byId.values.toList()
    }

    private fun mergePreservingFinishedTasks(loadedTasks: List<WorkshopDownloadTaskUi>): List<WorkshopDownloadTaskUi> {
        if (tasks.isEmpty()) return loadedTasks
        val loadedIds = loadedTasks.mapTo(LinkedHashSet()) { task -> task.publishedFileId }
        val preservedFinishedTasks = tasks.filter { task ->
            task.publishedFileId !in loadedIds && !task.status.shouldShowOnLauncherCards()
        }
        if (preservedFinishedTasks.isEmpty()) return loadedTasks
        return loadedTasks + preservedFinishedTasks
    }

    private fun replaceTaskStatuses(loadedTasks: List<WorkshopDownloadTaskUi>) {
        val loadedStatuses = loadedTasks.associate { it.publishedFileId to it.status }
        taskStatuses.keys.toList().forEach { publishedFileId ->
            if (publishedFileId !in loadedStatuses) {
                taskStatuses.remove(publishedFileId)
            }
        }
        loadedStatuses.forEach { (publishedFileId, status) ->
            if (taskStatuses[publishedFileId] != status) {
                taskStatuses[publishedFileId] = status
            }
        }
        replaceTaskProgresses(loadedTasks)
    }

    private fun replaceTaskProgresses(loadedTasks: List<WorkshopDownloadTaskUi>) {
        val loadedProgresses = mutableMapOf<ULong, Float>()
        for (task in loadedTasks) {
            val fraction = task.trackedProgressFraction() ?: continue
            loadedProgresses[task.publishedFileId] = fraction
        }
        taskProgresses.keys.toList().forEach { publishedFileId ->
            if (publishedFileId !in loadedProgresses) {
                taskProgresses.remove(publishedFileId)
            }
        }
        loadedProgresses.forEach { (publishedFileId, progress) ->
            val current = taskProgresses[publishedFileId]
            if (current == null || kotlin.math.abs(current - progress) >= 0.002f) {
                taskProgresses[publishedFileId] = progress
            }
        }
    }

    private fun updateTaskProgressInMemory(task: WorkshopDownloadTaskUi) {
        val fraction = task.trackedProgressFraction()
        if (fraction == null) {
            taskProgresses.remove(task.publishedFileId)
        } else {
            val current = taskProgresses[task.publishedFileId]
            if (current == null || kotlin.math.abs(current - fraction) >= 0.002f) {
                taskProgresses[task.publishedFileId] = fraction
            }
        }
    }

    fun aggregateActiveDownloadProgress(): Float? {
        var sum = 0f
        var count = 0
        for ((publishedFileId, status) in taskStatuses) {
            if (!status.isActiveDownload()) continue
            val progress = taskProgresses[publishedFileId] ?: continue
            sum += progress
            count++
        }
        return if (count > 0) (sum / count).coerceIn(0f, 1f) else null
    }

    fun upsert(task: WorkshopDownloadTaskUi) {
        upsertInMemory(task)
        store?.upsert(task.toRecord())
    }

    fun persistUpsert(task: WorkshopDownloadTaskUi) {
        store?.upsert(task.toRecord())
    }

    fun upsertInMemory(task: WorkshopDownloadTaskUi) {
        taskStatuses[task.publishedFileId] = task.status
        updateTaskProgressInMemory(task)
        val index = tasks.indexOfFirst { it.publishedFileId == task.publishedFileId }
        if (index >= 0 && tasks[index] == task) return
        if (index >= 0) tasks.removeAt(index)
        val insertionIndex = tasks.indexOfFirst { it.updatedAtMillis <= task.updatedAtMillis }
        tasks.add(if (insertionIndex >= 0) insertionIndex else tasks.size, task)
    }

    fun updateInMemory(
        publishedFileId: ULong,
        transform: (WorkshopDownloadTaskUi) -> WorkshopDownloadTaskUi,
    ): WorkshopDownloadTaskUi? {
        val index = tasks.indexOfFirst { it.publishedFileId == publishedFileId }
        if (index < 0) return null
        val updatedTask = transform(tasks[index])
        if (publishedFileId in pendingPersistedTasks && !updatedTask.isLocalPreparationTask) {
            pendingPersistedTasks[publishedFileId] = updatedTask
        }
        upsertInMemory(updatedTask)
        return updatedTask
    }

    fun removeInMemory(publishedFileId: ULong) {
        pendingPersistedTasks.remove(publishedFileId)
        taskStatuses.remove(publishedFileId)
        taskProgresses.remove(publishedFileId)
        tasks.removeAll { it.publishedFileId == publishedFileId }
    }

    fun isPreparing(publishedFileId: ULong): Boolean = publishedFileId in preparingTaskIds

    fun findLocalPreparationTask(publishedFileId: ULong): WorkshopDownloadTaskUi? =
        localPreparationTasks[publishedFileId]

    fun beginLocalPreparation(task: WorkshopDownloadTaskUi) {
        require(task.isPreparingDownload) { "Expected a preparing task, got ${task.preparationStage}" }
        val id = task.publishedFileId
        if (id !in localPreparationTasks) {
            val existing = find(id)
            if (existing != null && !existing.isLocalPreparationTask) {
                previousDiskTasks[id] = existing
            }
        }
        pendingPersistedTasks.remove(id)
        localPreparationTasks[id] = task
        preparingTaskIds[id] = task.preparationStage
        upsertInMemory(task)
    }

    fun markLocalPreparationAwaitingDependencies(
        publishedFileId: ULong,
        details: WorkshopItemDetails,
        message: String,
        updatedAtMillis: Long = System.currentTimeMillis(),
    ): WorkshopDownloadTaskUi? {
        val current = localPreparationTasks[publishedFileId] ?: return null
        val summary = details.summary
        val fileSizeBytes = summary.fileSizeBytes.takeIf { it > 0L } ?: current.fileSizeBytes
        val updated = current.copy(
            title = summary.title.ifBlank { current.title },
            status = WorkshopDownloadTaskStatus.Queued,
            message = message,
            updatedAtMillis = updatedAtMillis,
            details = details,
            previewUrl = summary.previewUrl.ifBlank { current.previewUrl },
            description = summary.description.ifBlank { current.description },
            authorName = summary.authorName.ifBlank { current.authorName },
            fileSizeBytes = fileSizeBytes,
            totalBytes = fileSizeBytes.takeIf { it > 0L } ?: current.totalBytes,
            errorClass = "",
            errorMessage = "",
            errorStackTrace = "",
            preparationStage = WorkshopDownloadPreparationStage.AwaitingDependencyConfirmation,
        )
        localPreparationTasks[publishedFileId] = updated
        preparingTaskIds[publishedFileId] = WorkshopDownloadPreparationStage.AwaitingDependencyConfirmation
        upsertInMemory(updated)
        return updated
    }

    fun markLocalPreparationFailed(
        publishedFileId: ULong,
        message: String,
        errorClass: String = "",
        errorMessage: String = message,
        errorStackTrace: String = "",
        downloadLog: String = "",
        updatedAtMillis: Long = System.currentTimeMillis(),
    ): WorkshopDownloadTaskUi? {
        val current = localPreparationTasks[publishedFileId] ?: return null
        val failed = current.copy(
            status = WorkshopDownloadTaskStatus.Failed,
            message = message,
            updatedAtMillis = updatedAtMillis,
            errorClass = errorClass,
            errorMessage = errorMessage,
            errorStackTrace = errorStackTrace,
            downloadLog = downloadLog.ifBlank { current.downloadLog },
            preparationStage = WorkshopDownloadPreparationStage.Failed,
        )
        localPreparationTasks[publishedFileId] = failed
        preparingTaskIds.remove(publishedFileId)
        upsertInMemory(failed)
        return failed
    }

    fun promoteToPendingPersist(queuedTask: WorkshopDownloadTaskUi) {
        require(!queuedTask.isLocalPreparationTask) { "Cannot persist a local preparation task directly" }
        val id = queuedTask.publishedFileId
        localPreparationTasks.remove(id)
        preparingTaskIds.remove(id)
        previousDiskTasks.remove(id)
        pendingPersistedTasks[id] = queuedTask
        upsertInMemory(queuedTask)
    }

    fun completePendingPersist(publishedFileId: ULong, updatedAtMillis: Long) {
        if (pendingPersistedTasks[publishedFileId]?.updatedAtMillis == updatedAtMillis) {
            pendingPersistedTasks.remove(publishedFileId)
        }
    }

    fun cancelLocalPreparationTask(publishedFileId: ULong): Boolean {
        val removed = localPreparationTasks.remove(publishedFileId)
        preparingTaskIds.remove(publishedFileId)
        if (removed == null) return false
        val previous = previousDiskTasks.remove(publishedFileId)
        if (previous != null) {
            upsertInMemory(previous)
        } else {
            removeInMemory(publishedFileId)
        }
        return true
    }

    fun clearLocalPreparationState() {
        val localIds = localPreparationTasks.keys.toList()
        localPreparationTasks.clear()
        previousDiskTasks.clear()
        pendingPersistedTasks.clear()
        preparingTaskIds.clear()
        localIds.forEach { id ->
            if (tasks.any { it.publishedFileId == id && it.isLocalPreparationTask }) {
                removeInMemory(id)
            }
        }
    }

    fun update(publishedFileId: ULong, transform: (WorkshopDownloadTaskUi) -> WorkshopDownloadTaskUi) {
        val updatedTask = updateInMemory(publishedFileId, transform)
        if (updatedTask != null) {
            store?.upsert(updatedTask.toRecord())
            return
        }
        store?.update(publishedFileId) { record -> transform(record.toUi(appContext)).toRecord() }
    }

    fun persistUpdate(publishedFileId: ULong, transform: (WorkshopDownloadTaskUi) -> WorkshopDownloadTaskUi) {
        store?.update(publishedFileId) { record -> transform(record.toUi(appContext)).toRecord() }
    }

    fun remove(publishedFileId: ULong) {
        removeInMemory(publishedFileId)
        store?.remove(publishedFileId)
    }

    fun persistRemove(publishedFileId: ULong) {
        store?.remove(publishedFileId)
    }

    fun moveQueuedTaskToFrontInMemory(publishedFileId: ULong) {
        val index = tasks.indexOfFirst {
            it.publishedFileId == publishedFileId &&
                it.status == WorkshopDownloadTaskStatus.Queued &&
                !it.isLocalPreparationTask
        }
        if (index < 0) return
        val minQueuedTimestamp = tasks
            .asSequence()
            .filter { it.status == WorkshopDownloadTaskStatus.Queued && !it.isLocalPreparationTask }
            .minOfOrNull { it.updatedAtMillis }
            ?: return
        val target = tasks[index]
        if (target.updatedAtMillis <= minQueuedTimestamp && tasks.count {
                it.status == WorkshopDownloadTaskStatus.Queued &&
                    !it.isLocalPreparationTask &&
                    it.updatedAtMillis == minQueuedTimestamp
            } == 1
        ) {
            return
        }
        upsertInMemory(target.copy(updatedAtMillis = minQueuedTimestamp - 1L))
    }

    fun moveQueuedTaskToFront(publishedFileId: ULong) {
        store?.moveQueuedTaskToFront(publishedFileId)
    }

    fun find(publishedFileId: ULong): WorkshopDownloadTaskUi? = tasks.firstOrNull { it.publishedFileId == publishedFileId }

    fun hasRunningTask(): Boolean = tasks.any { it.status.isRunningDownload() }

    fun nextQueuedTask(): WorkshopDownloadTaskUi? = tasks
        .filter { it.status == WorkshopDownloadTaskStatus.Queued && !it.isLocalPreparationTask }
        .minByOrNull { it.updatedAtMillis }

    private fun ensureStore(context: Context): WorkshopDownloadTaskStore {
        val applicationContext = context.applicationContext
        return synchronized(initLock) {
            appContext = applicationContext
            store ?: WorkshopDownloadTaskStore(applicationContext).also { store = it }
        }
    }

    private fun recoverInterruptedDownloadsIfNeeded(context: Context) {
        val shouldRecover = synchronized(initLock) {
            if (recoveredInterruptedDownloads) {
                false
            } else {
                recoveredInterruptedDownloads = true
                true
            }
        }
        if (!shouldRecover) return
        try {
            recoverInterruptedDownloads(context)
        } catch (error: Throwable) {
            synchronized(initLock) {
                recoveredInterruptedDownloads = false
            }
            throw error
        }
    }

    private fun recoverInterruptedDownloads(context: Context) {
        val taskStore = store ?: return
        val metadataStore = WorkshopMetadataStore(context)
        val now = System.currentTimeMillis()
        taskStore.list().forEach { task ->
            if (task.shouldRecoverInterrupted(context, now)) {
                WorkshopInterruptedDownloadRecovery.recoverFinishedTransferIfPossible(
                    context = context,
                    metadataStore = metadataStore,
                    taskStore = taskStore,
                    task = task,
                )
            }
        }
        val recovered = store?.recoverInterruptedTasksWithResult { task ->
            task.shouldRecoverInterrupted(context, now)
        }.orEmpty()
        if (recovered.isEmpty()) return
        recovered.forEach { task ->
            if (WorkshopInterruptedDownloadRecovery.recoverFinishedTransferIfPossible(
                    context = context,
                    metadataStore = metadataStore,
                    taskStore = taskStore,
                    task = task,
                )
            ) {
                return@forEach
            }
            val summary = task.details.summary
            metadataStore.updateState(
                appId = summary.appId,
                publishedFileId = summary.publishedFileId,
                state = WorkshopModCardState.DownloadPaused,
                statusText = task.message.ifBlank { context.getString(R.string.workshop_download_task_message_paused) },
            )
        }
    }

    private fun recoverLauncherVisibleInterruptedDownloadsIfNeeded(context: Context) {
        val shouldRecover = synchronized(initLock) {
            if (recoveredInterruptedDownloads || recoveredLauncherVisibleInterruptedDownloads) {
                false
            } else {
                recoveredLauncherVisibleInterruptedDownloads = true
                true
            }
        }
        if (!shouldRecover) return
        try {
            recoverLauncherVisibleInterruptedDownloads(context)
        } catch (error: Throwable) {
            synchronized(initLock) {
                recoveredLauncherVisibleInterruptedDownloads = false
            }
            throw error
        }
    }

    private fun recoverLauncherVisibleInterruptedDownloads(context: Context) {
        val taskStore = store ?: return
        val metadataStore = WorkshopMetadataStore(context)
        val now = System.currentTimeMillis()
        val visibleTasks = taskStore.listLauncherVisible()
        visibleTasks.forEach { task ->
            if (task.shouldRecoverInterrupted(context, now)) {
                WorkshopInterruptedDownloadRecovery.recoverFinishedTransferIfPossible(
                    context = context,
                    metadataStore = metadataStore,
                    taskStore = taskStore,
                    task = task,
                )
            }
        }
        val recovered = taskStore.recoverLauncherVisibleInterruptedTasksWithResult { task ->
            task.shouldRecoverInterrupted(context, now)
        }
        if (recovered.isEmpty()) return
        recovered.forEach { task ->
            if (WorkshopInterruptedDownloadRecovery.recoverFinishedTransferIfPossible(
                    context = context,
                    metadataStore = metadataStore,
                    taskStore = taskStore,
                    task = task,
                )
            ) {
                return@forEach
            }
            val summary = task.details.summary
            metadataStore.updateState(
                appId = summary.appId,
                publishedFileId = summary.publishedFileId,
                state = WorkshopModCardState.DownloadPaused,
                statusText = task.message.ifBlank { context.getString(R.string.workshop_download_task_message_paused) },
            )
        }
    }

    private fun WorkshopDownloadTaskRecord.shouldRecoverInterrupted(context: Context, now: Long): Boolean {
        return shouldRecoverInterruptedDownload(
            nowMillis = now,
            isActiveDownload = WorkshopDownloadProcessService.isActiveDownload(context, publishedFileId) ||
                WorkshopPendingInstallOperations.isActive(publishedFileId),
            activeDownloadRecoveryGraceMs = ACTIVE_DOWNLOAD_RECOVERY_GRACE_MS,
        )
    }

    private fun recoverStoppedPendingInstalls(context: Context, tasks: List<WorkshopDownloadTaskUi>): Boolean {
        val taskStore = store ?: return false
        val candidates = tasks.filter { task ->
            task.status.isActiveDownload() && task.status != WorkshopDownloadTaskStatus.Queued
        }
        if (candidates.isEmpty()) return false
        val metadataStore = WorkshopMetadataStore(context)
        var changed = false
        candidates.forEach { task ->
            changed = recoverStoppedPendingInstall(context, metadataStore, taskStore, task.toRecord()) || changed
        }
        return changed
    }
}

internal enum class WorkshopDownloadPreparationStage {
    None,
    CheckingDependencies,
    AwaitingDependencyConfirmation,
    Failed,
}

internal data class WorkshopDownloadTaskUi(
    val publishedFileId: ULong,
    val title: String,
    val status: WorkshopDownloadTaskStatus,
    val message: String,
    val updatedAtMillis: Long = System.currentTimeMillis(),
    val details: WorkshopItemDetails,
    val previewUrl: String = details.summary.previewUrl,
    val description: String = details.summary.description,
    val authorName: String = details.summary.authorName,
    val fileSizeBytes: Long = details.summary.fileSizeBytes,
    val progressPercent: Int? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long? = details.summary.fileSizeBytes.takeIf { it > 0L },
    val completedFiles: Int? = null,
    val totalFiles: Int? = null,
    val completedChunks: Int? = null,
    val totalChunks: Int? = null,
    val errorClass: String = "",
    val errorMessage: String = "",
    val errorStackTrace: String = "",
    val downloadLog: String = "",
    val preservePartialDownload: Boolean = false,
    val receivedBytes: Long? = null,
    val diskWriteBytes: Long? = null,
    val writeProgressBytes: Long? = null,
    val writeTotalBytes: Long? = null,
    val forceAutoImport: Boolean = false,
    val preparationStage: WorkshopDownloadPreparationStage = WorkshopDownloadPreparationStage.None,
)

internal val WorkshopDownloadTaskUi.isLocalPreparationTask: Boolean
    get() = preparationStage != WorkshopDownloadPreparationStage.None

internal val WorkshopDownloadTaskUi.isPreparingDownload: Boolean
    get() = preparationStage == WorkshopDownloadPreparationStage.CheckingDependencies ||
        preparationStage == WorkshopDownloadPreparationStage.AwaitingDependencyConfirmation

internal fun WorkshopDownloadTaskUi.downloadProgressFraction(): Float? {
    val knownTotal = totalBytes?.takeIf { it > 0L }
    if (knownTotal != null) {
        return (downloadedBytes.toDouble() / knownTotal.toDouble()).toFloat().coerceIn(0f, 1f)
    }
    return progressPercent?.let { (it / 100f).coerceIn(0f, 1f) }
}

private fun WorkshopDownloadTaskUi.trackedProgressFraction(): Float? = when (status) {
    WorkshopDownloadTaskStatus.Downloading,
    WorkshopDownloadTaskStatus.Pausing,
    WorkshopDownloadTaskStatus.Paused -> downloadProgressFraction()
    else -> null
}

private fun WorkshopDownloadTaskRecord.toUi(context: Context?): WorkshopDownloadTaskUi {
    val normalizedStatus = if (
        status == WorkshopDownloadTaskStatus.Paused &&
        context != null &&
        WorkshopDownloadProcessService.isActiveDownload(context, publishedFileId)
    ) {
        WorkshopDownloadTaskStatus.Downloading
    } else {
        status
    }
    val normalizedMessage = if (normalizedStatus != status) {
        context?.getString(R.string.workshop_download_task_message_downloading) ?: "正在下载"
    } else {
        message
    }
    return WorkshopDownloadTaskUi(
        publishedFileId = publishedFileId,
        title = title,
        status = normalizedStatus,
        message = normalizedMessage,
        updatedAtMillis = updatedAtMillis,
        details = details,
        previewUrl = previewUrl,
        description = description,
        authorName = authorName,
        fileSizeBytes = fileSizeBytes,
        progressPercent = progressPercent,
        downloadedBytes = downloadedBytes,
        receivedBytes = receivedBytes,
        diskWriteBytes = diskWriteBytes,
        writeProgressBytes = writeProgressBytes,
        writeTotalBytes = writeTotalBytes,
        forceAutoImport = forceAutoImport,
        totalBytes = totalBytes,
        completedFiles = completedFiles,
        totalFiles = totalFiles,
        completedChunks = completedChunks,
        totalChunks = totalChunks,
        errorClass = errorClass,
        errorMessage = errorMessage,
        errorStackTrace = errorStackTrace,
        downloadLog = downloadLog,
        preservePartialDownload = preservePartialDownload,
    )
}

internal fun WorkshopDownloadTaskUi.toRecord(): WorkshopDownloadTaskRecord = WorkshopDownloadTaskRecord(
    publishedFileId = publishedFileId,
    title = title,
    status = status,
    message = message,
    updatedAtMillis = updatedAtMillis,
    details = details,
    previewUrl = previewUrl,
    description = description,
    authorName = authorName,
    fileSizeBytes = fileSizeBytes,
    progressPercent = progressPercent,
    downloadedBytes = downloadedBytes,
    receivedBytes = receivedBytes,
    diskWriteBytes = diskWriteBytes,
    writeProgressBytes = writeProgressBytes,
    writeTotalBytes = writeTotalBytes,
    forceAutoImport = forceAutoImport,
    totalBytes = totalBytes,
    completedFiles = completedFiles,
    totalFiles = totalFiles,
    completedChunks = completedChunks,
    totalChunks = totalChunks,
    errorClass = errorClass,
    errorMessage = errorMessage,
    errorStackTrace = errorStackTrace,
    downloadLog = downloadLog,
    preservePartialDownload = preservePartialDownload,
)

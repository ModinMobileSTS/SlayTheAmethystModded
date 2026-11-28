package io.stamethyst.backend.workshop

import android.content.Context
import kotlinx.coroutines.CancellationException

internal class WorkshopUpdateChecker internal constructor(
    private val store: WorkshopMetadataStore,
    private val fetchUpdatedAtMillisBatch: (suspend (appId: UInt, publishedFileIds: List<ULong>) -> Map<ULong, Long>)? = null,
    private val createService: (() -> WorkshopService)? = null,
    private val batchSize: Int = WorkshopService.PUBLISHED_FILE_DETAILS_BATCH_SIZE,
) {
    constructor(
        context: Context,
        service: WorkshopService? = null,
    ) : this(
        store = WorkshopMetadataStore(context),
        fetchUpdatedAtMillisBatch = service?.let { existing ->
            { appId, ids -> existing.getUpdatedAtMillisBatch(appId, ids) }
        },
        createService = if (service == null) {
            { WorkshopService(context) }
        } else {
            null
        },
    )

    suspend fun checkInstalledMods(publishedFileIds: Set<ULong>? = null): WorkshopUpdateCheckReport {
        val records = store.list().filter { record ->
            publishedFileIds == null || record.publishedFileId in publishedFileIds
        }
        if (records.isEmpty()) {
            store.markMissingFiles()
            return WorkshopUpdateCheckReport(results = emptyList(), failedCount = 0)
        }

        val ownedService = if (fetchUpdatedAtMillisBatch == null) createService?.invoke() else null
        val fetcher: suspend (UInt, List<ULong>) -> Map<ULong, Long> =
            fetchUpdatedAtMillisBatch
                ?: { appId, ids -> requireNotNull(ownedService).getUpdatedAtMillisBatch(appId, ids) }

        val effectiveBatchSize = batchSize.coerceAtLeast(1)
        val results = ArrayList<WorkshopUpdateCheckResult>(records.size)
        var failedCount = 0
        try {
            records.groupBy { it.appId }.forEach { (appId, appRecords) ->
                appRecords.chunked(effectiveBatchSize).forEach { batch ->
                    val batchIds = batch.map { it.publishedFileId }.distinct()
                    val remoteUpdatedById = try {
                        fetcher(appId, batchIds)
                    } catch (error: Throwable) {
                        if (error is CancellationException) throw error
                        failedCount += batch.size
                        return@forEach
                    }
                    batch.forEach { record ->
                        val remoteUpdatedAtMillis = remoteUpdatedById[record.publishedFileId]
                        if (remoteUpdatedAtMillis == null) {
                            failedCount++
                        } else {
                            results.add(
                                WorkshopUpdateCheckResult(
                                    appId = record.appId,
                                    publishedFileId = record.publishedFileId,
                                    hasUpdate = WorkshopUpdatePolicy.hasUpdate(
                                        localUpdatedAtMillis = record.updatedAtMillis,
                                        remoteUpdatedAtMillis = remoteUpdatedAtMillis,
                                    ),
                                    remoteUpdatedAtMillis = remoteUpdatedAtMillis,
                                    localUpdatedAtMillis = record.updatedAtMillis,
                                    remoteVersionText = remoteUpdatedAtMillis.toString(),
                                )
                            )
                        }
                    }
                }
            }
        } finally {
            ownedService?.close()
        }

        store.applyUpdateCheckResults(results)
        store.markMissingFiles()
        return WorkshopUpdateCheckReport(results = results, failedCount = failedCount)
    }
}

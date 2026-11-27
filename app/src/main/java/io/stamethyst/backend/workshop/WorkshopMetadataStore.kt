package io.stamethyst.backend.workshop

import android.content.Context
import io.stamethyst.backend.mods.LegacyModLibraryMigration
import io.stamethyst.config.RuntimePaths
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

internal class WorkshopMetadataStore(context: Context) {
    private val file = File(RuntimePaths.workshopRoot(context), "index.json")
    private val legacyFile = File(context.filesDir, "workshop/index.json")
    private val context = context.applicationContext

    fun load(): List<WorkshopInstalledModRecord> = withStoreLock { loadUnlocked() }

    fun save(records: List<WorkshopInstalledModRecord>) = withStoreLock { saveUnlocked(records) }

    fun upsert(record: WorkshopInstalledModRecord) = withStoreLock {
        val current = loadUnlocked().toMutableList()
        val index = current.indexOfFirst { it.appId == record.appId && it.publishedFileId == record.publishedFileId }
        if (index >= 0) {
            current[index] = record.preserveLocalPreviewImage(current[index])
        } else {
            current.add(record)
        }
        saveUnlocked(current)
    }

    fun findByPublishedFileId(appId: UInt, publishedFileId: ULong): WorkshopInstalledModRecord? = withStoreLock {
        loadUnlocked().firstOrNull { it.appId == appId && it.publishedFileId == publishedFileId }
    }

    fun updateState(appId: UInt, publishedFileId: ULong, state: WorkshopModCardState, statusText: String) = withStoreLock {
        val records = loadUnlocked().map { record ->
            if (record.appId == appId && record.publishedFileId == publishedFileId) {
                record.copy(cardState = state, statusText = statusText)
            } else {
                record
            }
        }
        saveUnlocked(records)
    }

    fun applyUpdateCheckResults(results: List<WorkshopUpdateCheckResult>) = withStoreLock {
        if (results.isEmpty()) return@withStoreLock
        val resultByPublishedFileId = results.associateBy { it.publishedFileId }
        val records = loadUnlocked().map { record ->
            val result = resultByPublishedFileId[record.publishedFileId]
                ?.takeIf { it.appId == record.appId }
                ?: return@map record
            when {
                record.pendingInstall != null -> record
                result.hasUpdate -> record.copy(
                    cardState = WorkshopModCardState.UpdateAvailable,
                    statusText = "发现创意工坊更新",
                )
                record.cardState == WorkshopModCardState.UpdateAvailable -> record.copy(
                    cardState = record.restoredImportedState(),
                    statusText = "创意工坊模组均为最新",
                )
                else -> record
            }
        }
        saveUnlocked(records)
    }

    fun remove(appId: UInt, publishedFileId: ULong) = withStoreLock {
        saveUnlocked(loadUnlocked().filterNot { it.appId == appId && it.publishedFileId == publishedFileId })
    }

    fun removeByLocalJarPaths(localJarPaths: Collection<String>): Int = withStoreLock {
        val normalizedPaths = localJarPaths
            .mapNotNull { it.normalizedLocalJarPath().takeIf(String::isNotEmpty) }
            .toSet()
        if (normalizedPaths.isEmpty()) return@withStoreLock 0
        val current = loadUnlocked()
        val remaining = current.filterNot { record ->
            record.allLocalJarPaths().any { path -> path.normalizedLocalJarPath() in normalizedPaths }
        }
        val removedCount = current.size - remaining.size
        if (removedCount > 0) saveUnlocked(remaining)
        removedCount
    }

    /**
     * Moves Workshop ownership to a replacement jar without creating a delete-then-recreate gap.
     * Import replacement can be interrupted after the new jar is committed, so the association
     * must be updated before the old jar is removed.
     */
    fun rebindLocalJarPaths(oldLocalJarPaths: Collection<String>, newLocalJarPath: String): Int = withStoreLock {
        val normalizedOldPaths = oldLocalJarPaths
            .mapNotNull { it.normalizedLocalJarPath().takeIf(String::isNotEmpty) }
            .toSet()
        val normalizedNewPath = newLocalJarPath.normalizedLocalJarPath()
        if (normalizedOldPaths.isEmpty() || normalizedNewPath.isEmpty()) return@withStoreLock 0

        var reboundCount = 0
        val records = loadUnlocked().map { record ->
            val paths = record.allLocalJarPaths()
            if (!paths.any { it.normalizedLocalJarPath() in normalizedOldPaths }) {
                record
            } else {
                reboundCount++
                val reboundPaths = paths
                    .map { path ->
                        if (path.normalizedLocalJarPath() in normalizedOldPaths) newLocalJarPath else path
                    }
                    .distinct()
                record.copy(
                    localJarPath = if (record.localJarPath.normalizedLocalJarPath() in normalizedOldPaths) {
                        newLocalJarPath
                    } else {
                        reboundPaths.firstOrNull().orEmpty()
                    },
                    localJarPaths = reboundPaths,
                )
            }
        }
        if (reboundCount > 0) saveUnlocked(records)
        reboundCount
    }

    internal fun rebindStoragePaths(rewrite: (String) -> String) = withStoreLock {
        val current = loadUnlocked()
        val next = current.map { record ->
            record.copy(
                localJarPath = rewrite(record.localJarPath),
                localJarPaths = record.localJarPaths.map(rewrite).distinct(),
                pendingInstall = record.pendingInstall?.let { it.copy(localJarPaths = it.localJarPaths.map(rewrite).distinct()) },
            )
        }
        if (current != next) saveUnlocked(next)
    }

    /** Rewrite absolute paths after the STS root moves to a different storage location. */
    fun rewriteAbsolutePaths(sourceRoot: File, targetRoot: File): Int = withStoreLock {
        val source = sourceRoot.absolutePath.normalizedLocalJarPath().trimEnd('/')
        val target = targetRoot.absolutePath.normalizedLocalJarPath().trimEnd('/')
        if (source.isEmpty() || target.isEmpty() || source == target) return@withStoreLock 0

        fun rewrite(path: String): String {
            val normalized = path.normalizedLocalJarPath()
            return when {
                normalized == source -> target
                normalized.startsWith("$source/") -> target + normalized.substring(source.length)
                else -> path
            }
        }

        var changedCount = 0
        val records = loadUnlocked().map { record ->
            val rewrittenLocalJarPath = rewrite(record.localJarPath)
            val rewrittenLocalJarPaths = record.localJarPaths.map(::rewrite)
            val rewrittenContentPath = rewrite(record.contentPath)
            val rewrittenPreviewPath = rewrite(record.localPreviewImagePath)
            val rewrittenPending = record.pendingInstall?.let { it.copy(localJarPaths = it.localJarPaths.map(::rewrite)) }
            val changed = rewrittenLocalJarPath != record.localJarPath ||
                rewrittenLocalJarPaths != record.localJarPaths ||
                rewrittenContentPath != record.contentPath ||
                rewrittenPreviewPath != record.localPreviewImagePath || rewrittenPending != record.pendingInstall
            if (!changed) {
                record
            } else {
                changedCount++
                record.copy(
                    localJarPath = rewrittenLocalJarPath,
                    localJarPaths = rewrittenLocalJarPaths,
                    contentPath = rewrittenContentPath,
                    localPreviewImagePath = rewrittenPreviewPath,
                    pendingInstall = rewrittenPending,
                )
            }
        }
        if (changedCount > 0) saveUnlocked(records)
        changedCount
    }

    fun markPatched(appId: UInt, publishedFileId: ULong, localJarPath: String, statusText: String) =
        markPatched(appId, publishedFileId, listOf(localJarPath), statusText)

    fun markPatched(appId: UInt, publishedFileId: ULong, localJarPaths: List<String>, statusText: String) = withStoreLock {
        val normalizedPaths = localJarPaths.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val primaryPath = normalizedPaths.firstOrNull().orEmpty()
        val records = loadUnlocked().map { record ->
            if (record.appId == appId && record.publishedFileId == publishedFileId) {
                record.copy(
                    localJarPath = primaryPath,
                    localJarPaths = normalizedPaths,
                    contentKind = WorkshopInstalledContentKind.JarMod,
                    contentPath = "",
                    cardState = WorkshopModCardState.ImportedPatched,
                    statusText = statusText,
                    localPreviewImagePath = record.localPreviewImagePath,
                    updatedAtMillis = record.pendingInstall?.updatedAtMillis ?: record.updatedAtMillis,
                    versionText = record.pendingInstall?.updatedAtMillis?.toString() ?: record.versionText,
                    dependencies = record.pendingInstall?.dependencies ?: record.dependencies,
                    pendingInstall = null,
                )
            } else {
                record
            }
        }
        saveUnlocked(records)
    }

    fun updatePreviewImagePath(appId: UInt, publishedFileId: ULong, localPreviewImagePath: String) {
        if (localPreviewImagePath.isBlank()) return
        withStoreLock {
            val records = loadUnlocked().map { record ->
                if (record.appId == appId && record.publishedFileId == publishedFileId) {
                    record.copy(localPreviewImagePath = localPreviewImagePath)
                } else {
                    record
                }
            }
            saveUnlocked(records)
        }
    }

    fun markImportFailed(appId: UInt, publishedFileId: ULong, statusText: String) = withStoreLock {
        val records = loadUnlocked().map { record ->
            if (record.appId != appId || record.publishedFileId != publishedFileId) record else record.copy(
                cardState = if (record.pendingInstall != null) WorkshopModCardState.ImportedPatched
                    else WorkshopModCardState.ImportedUnpatched,
                statusText = statusText,
            )
        }
        saveUnlocked(records)
    }

    fun markMissingFiles() {
        // Inactive records never touch the filesystem; keep that fast path.
        if (!withStoreLock { loadUnlocked().any { it.pendingInstall != null || it.canBecomeFileMissing() } }) return
        LegacyModLibraryMigration.withStableStorage(context) { markMissingFilesStable() }
    }

    private fun markMissingFilesStable() = withStoreLock {
        var changed = false
        val records = loadUnlocked().map { record ->
            if (record.pendingInstall != null && record.pendingInstallFiles(context).any { !it.isFile }) {
                changed = true
                record.copy(pendingInstall = null, cardState = WorkshopModCardState.UpdateAvailable,
                    statusText = WORKSHOP_UPDATE_PENDING_FILES_MISSING_MESSAGE)
            } else if (record.shouldMarkFileMissing(context)) {
                changed = true
                record.copy(
                    cardState = WorkshopModCardState.FileMissing,
                    statusText = "已下载文件缺失，请重新下载",
                )
            } else {
                record
            }
        }
        if (changed) saveUnlocked(records)
    }

    fun list(): List<WorkshopInstalledModRecord> = load()

    fun countUpdateAvailable(): Int = withStoreLock {
        loadUnlocked().count { record -> record.cardState == WorkshopModCardState.UpdateAvailable }
    }

    private fun loadUnlocked(): List<WorkshopInstalledModRecord> {
        val sourceFile = if (file.isFile || !legacyFile.isFile) file else legacyFile
        cachedRecords(sourceFile)?.let { return it }
        val records = WorkshopJsonFileStore.readJsonOrDefault(sourceFile, emptyList<WorkshopInstalledModRecord>()) { text ->
            val root = JSONObject(text)
            val array = root.optJSONArray("items") ?: return@readJsonOrDefault emptyList()
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    add(WorkshopMetadataCodec.fromJson(item))
                }
            }
        }
        updateCache(sourceFile, records)
        return records
    }

    private fun saveUnlocked(records: List<WorkshopInstalledModRecord>) {
        val root = JSONObject().put("items", JSONArray())
        val array = root.getJSONArray("items")
        records.sortedByDescending(WorkshopInstalledModRecord::updatedAtMillis).forEach { record ->
            array.put(WorkshopMetadataCodec.toJson(record))
        }
        WorkshopJsonFileStore.writeAtomically(file, root.toString(2))
        updateCache(file, records.sortedByDescending(WorkshopInstalledModRecord::updatedAtMillis))
    }

    private fun <T> withStoreLock(block: () -> T): T = WorkshopJsonFileStore.withFileLock(file, lock, block)

    companion object {
        private val lock = Any()
        private var cachedRecords: CachedWorkshopMetadata? = null

        private fun cachedRecords(file: File): List<WorkshopInstalledModRecord>? {
            val signature = file.cacheSignature() ?: run {
                cachedRecords = null
                return null
            }
            return cachedRecords
                ?.takeIf { it.signature == signature }
                ?.records
        }

        private fun updateCache(file: File, records: List<WorkshopInstalledModRecord>) {
            val signature = file.cacheSignature() ?: run {
                cachedRecords = null
                return
            }
            cachedRecords = CachedWorkshopMetadata(signature, records)
        }
    }
}

private data class CachedWorkshopMetadata(
    val signature: WorkshopFileCacheSignature,
    val records: List<WorkshopInstalledModRecord>,
)

private fun WorkshopInstalledModRecord.preserveLocalPreviewImage(existing: WorkshopInstalledModRecord): WorkshopInstalledModRecord {
    if (localPreviewImagePath.isNotBlank()) return this
    return copy(localPreviewImagePath = existing.localPreviewImagePath)
}

private fun String.normalizedLocalJarPath(): String = trim().replace('\\', '/')

private fun WorkshopInstalledModRecord.restoredImportedState(): WorkshopModCardState {
    if (contentKind == WorkshopInstalledContentKind.ContentPackage) {
        val path = resolvedContentPath()
        return if (path.isNotBlank() && File(path).isDirectory) {
            WorkshopModCardState.ContentPackageInstalled
        } else {
            WorkshopModCardState.FileMissing
        }
    }
    val path = allLocalJarPaths().firstOrNull().orEmpty()
    if (path.isEmpty()) return WorkshopModCardState.ImportedUnpatched
    val file = File(path)
    return if (file.isAbsolute) {
        when {
            file.isDirectory -> WorkshopModCardState.ContentPackageInstalled
            file.isFile -> WorkshopModCardState.ImportedPatched
            else -> WorkshopModCardState.FileMissing
        }
    } else {
        WorkshopModCardState.ImportedUnpatched
    }
}

private fun WorkshopInstalledModRecord.shouldMarkFileMissing(context: Context): Boolean {
    // These states cannot become FileMissing. Avoid resolving storage paths (and
    // querying external storage) for every inactive record on each launcher scan.
    if (!canBecomeFileMissing()) return false
    val declaredPaths = if (contentKind == WorkshopInstalledContentKind.ContentPackage && contentPath.isNotBlank()) {
        listOf(contentPath)
    } else {
        allLocalJarPaths()
    }
    val files = declaredPaths.map { path ->
        if (File(path).isAbsolute) {
            File(path)
        } else {
            val primary = File(RuntimePaths.workshopItemDir(context, appId, publishedFileId), path)
            if (primary.exists()) primary else File(RuntimePaths.legacyWorkshopItemDir(context, appId, publishedFileId), path)
        }
    }
    if (files.isEmpty()) return false
    return when (cardState) {
        WorkshopModCardState.ImportedPatched,
        WorkshopModCardState.ImportedUnpatched -> files.any { file -> !file.isFile }
        WorkshopModCardState.ContentPackageInstalled -> files.any { file -> !file.isDirectory }
        WorkshopModCardState.UpdateAvailable -> if (contentKind == WorkshopInstalledContentKind.ContentPackage) {
            files.any { file -> !file.isDirectory }
        } else {
            files.any { file -> !file.exists() }
        }
        WorkshopModCardState.Downloading,
        WorkshopModCardState.DownloadPaused,
        WorkshopModCardState.DownloadFailed,
        WorkshopModCardState.FileMissing -> false
    }
}

private fun WorkshopInstalledModRecord.canBecomeFileMissing(): Boolean = when (cardState) {
    WorkshopModCardState.Downloading,
    WorkshopModCardState.DownloadPaused,
    WorkshopModCardState.DownloadFailed,
    WorkshopModCardState.FileMissing -> false
    else -> true
}

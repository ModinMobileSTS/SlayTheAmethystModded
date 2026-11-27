package io.stamethyst.backend.workshop

import android.content.Context
import io.stamethyst.backend.mods.LegacyModLibraryMigration
import io.stamethyst.config.RuntimePaths
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import org.json.JSONArray
import org.json.JSONObject

internal class WorkshopMetadataStore(context: Context) {
    private val context = context.applicationContext
    private val legacyFile = File(this.context.filesDir, "workshop/index.json")
    private val externalIndexMarkerFile = File(this.context.filesDir, "workshop/.external_index_path")
    private var resolvedExternalRoot: File? = RuntimePaths.appExternalFilesRoot(this.context)

    fun load(): List<WorkshopInstalledModRecord> = withStoreLock { loadUnlocked() }

    fun save(records: List<WorkshopInstalledModRecord>) = withStoreLock {
        val targetFile = resolveTargetFileForWrite()
        saveUnlocked(targetFile, records)
    }

    fun upsert(record: WorkshopInstalledModRecord) = withStoreLock {
        val targetFile = resolveTargetFileForWrite()
        val current = loadForMutationUnlocked(targetFile)
        val updated = current.toMutableList()
        val index = updated.indexOfFirst { it.appId == record.appId && it.publishedFileId == record.publishedFileId }
        val normalized = if (index >= 0) {
            record.preserveLocalPreviewImage(updated[index])
        } else {
            record
        }
        if (index >= 0) {
            updated[index] = normalized
        } else {
            updated.add(normalized)
        }
        if (updated != current || !targetFile.isFile) {
            saveUnlocked(targetFile, updated)
        }
    }

    /**
     * Marks a Workshop item as queued/downloading without discarding any existing installed
     * paths or metadata already persisted on disk.
     */
    fun markQueuedDownload(fallbackRecord: WorkshopInstalledModRecord): WorkshopInstalledModRecord = withStoreLock {
        val targetFile = resolveTargetFileForWrite()
        val current = loadForMutationUnlocked(targetFile)
        val updated = current.toMutableList()
        val index = updated.indexOfFirst {
            it.appId == fallbackRecord.appId && it.publishedFileId == fallbackRecord.publishedFileId
        }
        val next = if (index >= 0) {
            val existing = updated[index]
            existing.copy(
                title = fallbackRecord.title.ifBlank { existing.title },
                description = fallbackRecord.description.ifBlank { existing.description },
                previewUrl = fallbackRecord.previewUrl.ifBlank { existing.previewUrl },
                cardState = WorkshopModCardState.Downloading,
                statusText = fallbackRecord.statusText,
                dependencies = fallbackRecord.dependencies.ifEmpty { existing.dependencies },
            )
        } else {
            fallbackRecord
        }
        if (index >= 0) {
            updated[index] = next
        } else {
            updated.add(next)
        }
        if (updated != current || !targetFile.isFile) {
            saveUnlocked(targetFile, updated)
        }
        next
    }

    /**
     * When a download or update task is cancelled, restores an already-installed mod's Workshop
     * association instead of deleting its record from the index. Removes the record only when no
     * installed JAR or content package exists on disk.
     */
    fun restoreInstalledOrRemove(appId: UInt, publishedFileId: ULong): WorkshopInstalledModRecord? = withStoreLock {
        val targetFile = resolveTargetFileForWrite()
        val current = loadForMutationUnlocked(targetFile)
        val index = current.indexOfFirst { it.appId == appId && it.publishedFileId == publishedFileId }
        if (index < 0) return@withStoreLock null
        val existing = current[index]
        if (existing.hasInstalledPayloadOnDisk()) {
            val restoredState = existing.restoredImportedState()
            val restored = existing.copy(
                cardState = restoredState,
                statusText = restoredState.defaultRestoredStatusText(),
                pendingInstall = null,
            )
            val updated = current.toMutableList().apply { this[index] = restored }
            if (updated != current || !targetFile.isFile) {
                saveUnlocked(targetFile, updated)
            }
            return@withStoreLock restored
        }
        val remaining = current.filterNot { it.appId == appId && it.publishedFileId == publishedFileId }
        if (remaining.size != current.size) {
            saveUnlocked(targetFile, remaining)
        }
        null
    }

    fun findByPublishedFileId(appId: UInt, publishedFileId: ULong): WorkshopInstalledModRecord? = withStoreLock {
        loadUnlocked().firstOrNull { it.appId == appId && it.publishedFileId == publishedFileId }
    }

    fun updateState(appId: UInt, publishedFileId: ULong, state: WorkshopModCardState, statusText: String) = withStoreLock {
        val targetFile = resolveTargetFileForWrite()
        val current = loadForMutationUnlocked(targetFile)
        var changed = false
        val records = current.map { record ->
            if (record.appId == appId && record.publishedFileId == publishedFileId) {
                if (record.cardState == state && record.statusText == statusText) {
                    record
                } else {
                    changed = true
                    record.copy(cardState = state, statusText = statusText)
                }
            } else {
                record
            }
        }
        if (changed) {
            saveUnlocked(targetFile, records)
        }
    }

    fun applyUpdateCheckResults(results: List<WorkshopUpdateCheckResult>) = withStoreLock {
        if (results.isEmpty()) return@withStoreLock
        val targetFile = resolveTargetFileForWrite()
        val current = loadForMutationUnlocked(targetFile)
        val resultByPublishedFileId = results.associateBy { it.publishedFileId }
        var changed = false
        val records = current.map { record ->
            val result = resultByPublishedFileId[record.publishedFileId]
                ?.takeIf { it.appId == record.appId }
                ?: return@map record
            val next = when {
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
            if (next != record) changed = true
            next
        }
        if (changed) {
            saveUnlocked(targetFile, records)
        }
    }

    fun remove(appId: UInt, publishedFileId: ULong) = withStoreLock {
        val targetFile = resolveTargetFileForWrite()
        val current = loadForMutationUnlocked(targetFile)
        val remaining = current.filterNot { it.appId == appId && it.publishedFileId == publishedFileId }
        if (remaining.size != current.size) {
            saveUnlocked(targetFile, remaining)
        }
    }

    fun removeByLocalJarPaths(localJarPaths: Collection<String>): Int = withStoreLock {
        val normalizedPaths = localJarPaths
            .mapNotNull { it.normalizedLocalJarPath().takeIf(String::isNotEmpty) }
            .toSet()
        if (normalizedPaths.isEmpty()) return@withStoreLock 0
        val targetFile = resolveTargetFileForWrite()
        val current = loadForMutationUnlocked(targetFile)
        val remaining = current.filterNot { record ->
            record.allLocalJarPaths().any { path -> path.normalizedLocalJarPath() in normalizedPaths }
        }
        val removedCount = current.size - remaining.size
        if (removedCount > 0) saveUnlocked(targetFile, remaining)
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

        val targetFile = resolveTargetFileForWrite()
        var reboundCount = 0
        val records = loadForMutationUnlocked(targetFile).map { record ->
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
        if (reboundCount > 0) saveUnlocked(targetFile, records)
        reboundCount
    }

    internal fun rebindStoragePaths(rewrite: (String) -> String) = withStoreLock {
        val targetFile = resolveTargetFileForWrite()
        val current = loadForMutationUnlocked(targetFile)
        val next = current.map { record ->
            record.copy(
                localJarPath = rewrite(record.localJarPath),
                localJarPaths = record.localJarPaths.map(rewrite).distinct(),
                pendingInstall = record.pendingInstall?.let { it.copy(localJarPaths = it.localJarPaths.map(rewrite).distinct()) },
            )
        }
        if (current != next) saveUnlocked(targetFile, next)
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

        val targetFile = resolveTargetFileForWrite()
        var changedCount = 0
        val records = loadForMutationUnlocked(targetFile).map { record ->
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
        if (changedCount > 0) saveUnlocked(targetFile, records)
        changedCount
    }

    fun markPatched(appId: UInt, publishedFileId: ULong, localJarPath: String, statusText: String) =
        markPatched(appId, publishedFileId, listOf(localJarPath), statusText)

    fun markPatched(appId: UInt, publishedFileId: ULong, localJarPaths: List<String>, statusText: String) = withStoreLock {
        val normalizedPaths = localJarPaths.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val primaryPath = normalizedPaths.firstOrNull().orEmpty()
        val targetFile = resolveTargetFileForWrite()
        val current = loadForMutationUnlocked(targetFile)
        var changed = false
        val records = current.map { record ->
            if (record.appId == appId && record.publishedFileId == publishedFileId) {
                val next = record.copy(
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
                if (next != record) changed = true
                next
            } else {
                record
            }
        }
        if (changed) {
            saveUnlocked(targetFile, records)
        }
    }

    fun updatePreviewImagePath(appId: UInt, publishedFileId: ULong, localPreviewImagePath: String) {
        if (localPreviewImagePath.isBlank()) return
        withStoreLock {
            val targetFile = resolveTargetFileForWrite()
            val current = loadForMutationUnlocked(targetFile)
            var changed = false
            val records = current.map { record ->
                if (record.appId == appId && record.publishedFileId == publishedFileId) {
                    if (record.localPreviewImagePath == localPreviewImagePath) {
                        record
                    } else {
                        changed = true
                        record.copy(localPreviewImagePath = localPreviewImagePath)
                    }
                } else {
                    record
                }
            }
            if (changed) {
                saveUnlocked(targetFile, records)
            }
        }
    }

    fun markImportFailed(appId: UInt, publishedFileId: ULong, statusText: String) = withStoreLock {
        val targetFile = resolveTargetFileForWrite()
        val current = loadForMutationUnlocked(targetFile)
        var changed = false
        val records = current.map { record ->
            if (record.appId != appId || record.publishedFileId != publishedFileId) {
                record
            } else {
                val next = record.copy(
                    cardState = if (record.pendingInstall != null) WorkshopModCardState.ImportedPatched
                    else WorkshopModCardState.ImportedUnpatched,
                    statusText = statusText,
                )
                if (next != record) changed = true
                next
            }
        }
        if (changed) {
            saveUnlocked(targetFile, records)
        }
    }

    fun markMissingFiles() {
        // Inactive records never touch the filesystem; keep that fast path.
        if (!withStoreLock { loadUnlocked().any { it.pendingInstall != null || it.canBecomeFileMissing() } }) return
        LegacyModLibraryMigration.withStableStorage(context) { markMissingFilesStable() }
    }

    private fun markMissingFilesStable() = withStoreLock {
        val targetFile = resolveTargetFileForWrite()
        var changed = false
        val records = loadForMutationUnlocked(targetFile).map { record ->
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
        if (changed) saveUnlocked(targetFile, records)
    }

    fun list(): List<WorkshopInstalledModRecord> = load()

    fun countUpdateAvailable(): Int = withStoreLock {
        loadUnlocked().count { record -> record.cardState == WorkshopModCardState.UpdateAvailable }
    }

    private fun loadUnlocked(): List<WorkshopInstalledModRecord> {
        val storage = resolveStorageLocation()
        if (storage.externalTemporarilyUnavailable) {
            val rememberedFile = storage.rememberedExternalFile
            return rememberedFile?.let(::cachedRecordsIgnoringSignature).orEmpty()
        }
        val sourceFile = selectSourceFile(storage.primaryFile)
        cachedRecords(sourceFile)?.let { return it }
        return when (val result = readRecords(sourceFile)) {
            is WorkshopJsonReadResult.Success -> {
                if (sourceFile != legacyFile) {
                    rememberExternalIndexPath(sourceFile)
                }
                updateCache(sourceFile, result.value)
                result.value
            }
            is WorkshopJsonReadResult.Missing -> {
                clearCacheIfPath(sourceFile)
                result.defaultValue
            }
            is WorkshopJsonReadResult.Corrupt -> {
                clearCacheIfPath(sourceFile)
                result.defaultValue
            }
            is WorkshopJsonReadResult.ReadError -> {
                // Never poison the cache with an error fallback; future reads must retry disk.
                result.recoveredFallback
                    ?: cachedRecordsIgnoringSignature(sourceFile)
                    ?: result.defaultValue
            }
        }
    }

    private fun loadForMutationUnlocked(targetFile: File): List<WorkshopInstalledModRecord> {
        val sourceFile = selectSourceFile(targetFile)
        cachedRecords(sourceFile)?.let { return it }
        return when (val result = readRecords(sourceFile)) {
            is WorkshopJsonReadResult.Success -> {
                if (sourceFile != legacyFile) {
                    rememberExternalIndexPath(sourceFile)
                }
                updateCache(sourceFile, result.value)
                result.value
            }
            is WorkshopJsonReadResult.Missing -> {
                clearCacheIfPath(sourceFile)
                result.defaultValue
            }
            is WorkshopJsonReadResult.Corrupt -> {
                clearCacheIfPath(sourceFile)
                result.defaultValue
            }
            is WorkshopJsonReadResult.ReadError -> {
                throw IOException(
                    "Refusing to overwrite workshop metadata index after read error: ${sourceFile.absolutePath}",
                    result.cause,
                )
            }
        }
    }

    private fun readRecords(sourceFile: File): WorkshopJsonReadResult<List<WorkshopInstalledModRecord>> {
        return WorkshopJsonFileStore.readTextWithOutcome(
            file = sourceFile,
            defaultValue = emptyList(),
        ) { text ->
            val root = JSONObject(text)
            val array = root.optJSONArray("items") ?: return@readTextWithOutcome emptyList()
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    add(WorkshopMetadataCodec.fromJson(item))
                }
            }
        }
    }

    private fun saveUnlocked(targetFile: File, records: List<WorkshopInstalledModRecord>) {
        val sorted = records.sortedByDescending(WorkshopInstalledModRecord::updatedAtMillis)
        val root = JSONObject().put("items", JSONArray())
        val array = root.getJSONArray("items")
        sorted.forEach { record ->
            array.put(WorkshopMetadataCodec.toJson(record))
        }
        WorkshopJsonFileStore.writeAtomically(targetFile, root.toString(2))
        if (targetFile != legacyFile) {
            rememberExternalIndexPath(targetFile)
        }
        updateCache(targetFile, sorted)
    }

    private fun selectSourceFile(primaryFile: File): File {
        return if (WorkshopJsonFileStore.hasPrimaryOrBackup(primaryFile) || !WorkshopJsonFileStore.hasPrimaryOrBackup(legacyFile)) {
            primaryFile
        } else {
            legacyFile
        }
    }

    private fun resolveTargetFileForWrite(): File {
        val storage = resolveStorageLocation()
        if (storage.externalTemporarilyUnavailable) {
            throw IOException(
                "External workshop metadata storage is temporarily unavailable: ${storage.rememberedExternalFile?.absolutePath}",
            )
        }
        return storage.primaryFile
    }

    private fun resolveStorageLocation(): StorageLocation {
        val knownExternalRoot = resolvedExternalRoot
        if (knownExternalRoot != null) {
            val externalIndex = File(File(knownExternalRoot, "workshop"), "index.json")
            val accessible = knownExternalRoot.isDirectory || WorkshopJsonFileStore.hasPrimaryOrBackup(externalIndex)
            return StorageLocation(
                primaryFile = externalIndex,
                externalTemporarilyUnavailable = !accessible,
                rememberedExternalFile = externalIndex,
            )
        }
        val rememberedExternal = readRememberedExternalIndexFile()
        if (rememberedExternal != null) {
            val freshExternalRoot = RuntimePaths.appExternalFilesRoot(context)
            if (freshExternalRoot != null) {
                resolvedExternalRoot = freshExternalRoot
                val externalIndex = File(File(freshExternalRoot, "workshop"), "index.json")
                val accessible = freshExternalRoot.isDirectory || WorkshopJsonFileStore.hasPrimaryOrBackup(externalIndex)
                return StorageLocation(
                    primaryFile = externalIndex,
                    externalTemporarilyUnavailable = !accessible,
                    rememberedExternalFile = externalIndex,
                )
            }
            val accessible = WorkshopJsonFileStore.hasPrimaryOrBackup(rememberedExternal) ||
                rememberedExternal.parentFile?.isDirectory == true
            return if (accessible) {
                StorageLocation(
                    primaryFile = rememberedExternal,
                    externalTemporarilyUnavailable = false,
                    rememberedExternalFile = rememberedExternal,
                )
            } else {
                StorageLocation(
                    primaryFile = rememberedExternal,
                    externalTemporarilyUnavailable = true,
                    rememberedExternalFile = rememberedExternal,
                )
            }
        }
        return StorageLocation(
            primaryFile = legacyFile,
            externalTemporarilyUnavailable = false,
            rememberedExternalFile = null,
        )
    }

    private fun rememberExternalIndexPath(externalIndexFile: File) {
        val path = externalIndexFile.absolutePath
        if (path == legacyFile.absolutePath) return
        val existing = runCatching {
            externalIndexMarkerFile.takeIf(File::isFile)?.readText(StandardCharsets.UTF_8)?.trim()
        }.getOrNull()
        if (existing == path) return
        runCatching {
            WorkshopJsonFileStore.writeAtomically(externalIndexMarkerFile, "$path\n")
        }
    }

    private fun readRememberedExternalIndexFile(): File? {
        val path = runCatching {
            externalIndexMarkerFile.takeIf(File::isFile)?.readText(StandardCharsets.UTF_8)?.trim()
        }.getOrNull().orEmpty()
        if (path.isEmpty() || path == legacyFile.absolutePath) return null
        return File(path)
    }

    private fun <T> withStoreLock(block: () -> T): T {
        val storage = resolveStorageLocation()
        val lockTarget = if (storage.externalTemporarilyUnavailable) legacyFile else storage.primaryFile
        return WorkshopJsonFileStore.withFileLock(lockTarget, lock, block)
    }

    private data class StorageLocation(
        val primaryFile: File,
        val externalTemporarilyUnavailable: Boolean,
        val rememberedExternalFile: File?,
    )

    companion object {
        private val lock = Any()
        private var cachedRecords: CachedWorkshopMetadata? = null

        private fun cachedRecords(file: File): List<WorkshopInstalledModRecord>? {
            val signature = file.cacheSignature() ?: run {
                clearCacheIfPath(file)
                return null
            }
            return cachedRecords
                ?.takeIf { it.signature == signature }
                ?.records
        }

        private fun cachedRecordsIgnoringSignature(file: File): List<WorkshopInstalledModRecord>? {
            return cachedRecords
                ?.takeIf { it.signature.path == file.absolutePath }
                ?.records
        }

        private fun clearCacheIfPath(file: File) {
            if (cachedRecords?.signature?.path == file.absolutePath) {
                cachedRecords = null
            }
        }

        private fun updateCache(file: File, records: List<WorkshopInstalledModRecord>) {
            val signature = file.cacheSignature() ?: run {
                clearCacheIfPath(file)
                return
            }
            cachedRecords = CachedWorkshopMetadata(signature, records)
        }

        internal fun clearInMemoryCacheForTests() {
            synchronized(lock) {
                cachedRecords = null
            }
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

private fun WorkshopInstalledModRecord.hasInstalledPayloadOnDisk(): Boolean {
    if (contentKind == WorkshopInstalledContentKind.ContentPackage) {
        val path = resolvedContentPath()
        return path.isNotBlank() && File(path).isDirectory
    }
    val paths = allLocalJarPaths()
    return paths.isNotEmpty() && paths.all { path ->
        val file = File(path)
        file.isAbsolute && file.isFile
    }
}

private fun WorkshopModCardState.defaultRestoredStatusText(): String = when (this) {
    WorkshopModCardState.ContentPackageInstalled -> "已安装到创意工坊目录"
    WorkshopModCardState.ImportedPatched -> "已安装"
    WorkshopModCardState.ImportedUnpatched -> "等待修补"
    else -> ""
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

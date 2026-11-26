package io.stamethyst.backend.mods

import android.content.Context
import io.stamethyst.R
import io.stamethyst.backend.launch.GameLaunchReturnTracker
import io.stamethyst.backend.mods.importing.ModImportExecutor
import io.stamethyst.backend.mods.importing.ModImportPlanner
import io.stamethyst.backend.workshop.WorkshopDownloadProcessService
import io.stamethyst.backend.workshop.WorkshopInstalledContentKind
import io.stamethyst.backend.workshop.WorkshopInstalledModRecord
import io.stamethyst.backend.workshop.WorkshopItemDetails
import io.stamethyst.backend.workshop.WorkshopJsonFileStore
import io.stamethyst.backend.workshop.WorkshopMetadataCodec
import io.stamethyst.backend.workshop.WorkshopMetadataStore
import io.stamethyst.backend.workshop.WorkshopModCardState
import io.stamethyst.backend.workshop.WorkshopPackageInstall
import io.stamethyst.backend.workshop.WorkshopPayloadReceipt
import io.stamethyst.backend.workshop.WorkshopPendingInstallOperations
import io.stamethyst.backend.workshop.WorkshopService
import io.stamethyst.config.RuntimePaths
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import top.apricityx.workshop.workshop.DownloadEvent
import java.io.File
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID

internal object WorkshopLegacyMigration {
    data class WorkshopKey(val appId: UInt, val id: ULong)
    enum class Skip { NoWorkshopId, Ambiguous, Ineligible, MissingFiles, Conflict }
    data class Entry(
        val id: String,
        val title: String,
        val jars: List<File>,
        val workshop: WorkshopKey? = null,
        val destination: File? = null,
        val skip: Skip? = null,
        internal val versions: Map<File, LegacyModLibraryMigration.SourceVersion> = emptyMap(),
        val previewUrl: String = "",
        val localPreviewImagePath: String? = null,
    )

    fun list(context: Context): List<Entry> = LegacyModLibraryMigration.withStableStorage(context) { entries(context) }

    private fun entries(context: Context): List<Entry> {
        val library = RuntimePaths.optionalModsLibraryDir(context)
        if (!library.exists()) return emptyList()
        val files = (library.listFiles() ?: throw IOException("Cannot read $library"))
            .filter { it.extension.equals("jar", true) && !it.name.startsWith('.') }.sortedBy(File::getName)
        val byPath = files.associateBy(File::getAbsolutePath)
        val versions = files.mapNotNull { file -> version(file)?.let { file to it } }.toMap()
        val eligible = OptionalModMetadataIndex.eligibleLegacyMigrationJars(context, versions)
        val normalize = RuntimePaths.legacyStsPathNormalizer(context)
        val records = WorkshopMetadataStore(context).list()
        val keyCounts = records.groupingBy { it.appId to it.publishedFileId }.eachCount()
        val claims = records.asSequence().filter { it.canClaimLegacyJar() }.mapNotNull { record ->
            val raw = record.normalizedJarPaths(normalize)
            val matched = raw.mapNotNull(byPath::get)
            if (matched.isEmpty()) null else Triple(record, matched, raw.size == matched.size)
        }.toList()
        val counted = claims.flatMap { it.second }.groupingBy { it }.eachCount()
        val result = claims.map { (record, matched, complete) ->
            val key = WorkshopKey(record.appId, record.publishedFileId)
            val target = target(context, key)
            val skip = when {
                matched.any { counted.getValue(it) > 1 } || keyCounts.getValue(key.appId to key.id) > 1 -> Skip.Ambiguous
                !complete -> Skip.MissingFiles
                matched.any { it !in eligible } -> Skip.Ineligible
                hasUnownedTarget(context, key) -> Skip.Conflict
                else -> null
            }
            Entry(
                id = "workshop:${key.appId}:${key.id}",
                title = record.title.ifBlank { matched.first().name },
                jars = matched,
                workshop = key,
                destination = target,
                skip = skip,
                versions = matched.mapNotNull { jar -> versions[jar]?.let { jar to it } }.toMap(),
                previewUrl = record.previewUrl.trim(),
                localPreviewImagePath = resolveLocalPreviewImagePath(context, record),
            )
        } + files.filter { it !in counted }.map {
            Entry("file:${it.name}", it.name, listOf(it), skip = if (it in eligible) Skip.NoWorkshopId else Skip.Ineligible)
        }
        // Corrupt indexes may contain duplicate records for one item; still show only one card.
        return result.distinctBy { it.workshop ?: it.id }.sortedWith(compareBy({ it.skip != null }, { it.title }))
    }

    private fun resolveLocalPreviewImagePath(
        context: Context,
        record: WorkshopInstalledModRecord,
    ): String? {
        val path = record.localPreviewImagePath.trim()
        return when {
            path.isEmpty() -> null
            File(path).isAbsolute -> path.takeIf { File(it).isFile }
            else -> RuntimePaths.workshopItemDirs(context, record.appId, record.publishedFileId)
                .map { File(it, path) }
                .firstOrNull(File::isFile)
                ?.absolutePath
        }
    }

    private fun version(file: File): LegacyModLibraryMigration.SourceVersion? {
        if (!LegacyModLibraryMigration.safeJarName(file.name)) return null
        val stat = try {
            Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        } catch (_: NoSuchFileException) {
            return null
        } catch (_: AccessDeniedException) {
            return null
        }
        if (!stat.isRegularFile) return null
        return LegacyModLibraryMigration.SourceVersion(stat.size(), stat.lastModifiedTime().toMillis(), stat.fileKey()?.toString())
    }

    private fun target(context: Context, key: WorkshopKey) =
        File(RuntimePaths.steamWorkshopContentDir(context), "${key.appId}/${key.id}")

    private fun recordPath(context: Context, key: WorkshopKey) =
        File(RuntimePaths.installedModPackagesDir(context), "steam-layout/${key.appId}/${key.id}")

    private fun hasUnownedTarget(context: Context, key: WorkshopKey): Boolean =
        runCatching { verifiedTarget(context, key) }.isFailure

    private fun verifiedTarget(context: Context, key: WorkshopKey): InstalledModPackages.Installed? {
        if (!present(target(context, key)) && !present(recordPath(context, key))) return null
        val installed = InstalledModPackages.steamLayout(context, key.appId, key.id)
            ?: throw LegacyModLibraryMigration.PlanChanged()
        val indexFiles = installed.directory.listFiles() ?: throw LegacyModLibraryMigration.PlanChanged()
        if (indexFiles.any { it.name !in setOf("package.json", "package.json.bak") ||
                !Files.isRegularFile(it.toPath(), NOFOLLOW_LINKS) }) throw LegacyModLibraryMigration.PlanChanged()
        val recorded = installed.payloadEntries ?: WorkshopPayloadReceipt.read(context, key.appId, key.id)
            ?.takeIf { it.updatedAt == installed.workshop?.updatedAt }
            ?.let { inventory(it.files.map(WorkshopPayloadReceipt.Entry::path), it.directories) }
        if (recorded == null || treeEntries(installed.content) != recorded) throw LegacyModLibraryMigration.PlanChanged()
        return installed
    }

    private fun WorkshopInstalledModRecord.normalizedJarPaths(normalize: (String?) -> String?): List<String?> =
        (listOf(localJarPath) + localJarPaths).asSequence()
            .filter(String::isNotBlank)
            .map { if (File(it.trim()).isAbsolute) normalize(it) else null }
            .distinct().toList()

    private fun WorkshopInstalledModRecord.canClaimLegacyJar(): Boolean =
        appId != 0u && publishedFileId != 0uL && contentKind == WorkshopInstalledContentKind.JarMod

    private data class Validated(
        val prior: WorkshopInstalledModRecord,
        val installed: InstalledModPackages.Installed?,
    )

    /** Called under the storage lock. Only the current item's files are touched. */
    private fun validateEntry(context: Context, entry: Entry): Validated {
        val key = requireNotNull(entry.workshop)
        val library = RuntimePaths.optionalModsLibraryDir(context)
        val destination = target(context, key)
        if (entry.skip != null || entry.destination != destination || entry.jars.isEmpty() ||
            entry.versions.keys != entry.jars.toSet() ||
            entry.jars.any { it.parentFile != library || version(it) != entry.versions.getValue(it) }) {
            throw LegacyModLibraryMigration.PlanChanged()
        }
        val sourcePaths = entry.jars.map(File::getAbsolutePath)
        val sourcePathSet = sourcePaths.toHashSet()
        val destinationPath = destination.absolutePath
        val destinationPrefix = destinationPath + File.separator
        val normalize = RuntimePaths.legacyStsPathNormalizer(context)
        var prior: WorkshopInstalledModRecord? = null
        for (record in WorkshopMetadataStore(context).list()) {
            val paths = record.normalizedJarPaths(normalize)
            if (record.appId == key.appId && record.publishedFileId == key.id) {
                if (prior != null || !record.canClaimLegacyJar() || paths != sourcePaths ||
                    record.title.ifBlank { entry.jars.first().name } != entry.title) {
                    throw LegacyModLibraryMigration.PlanChanged()
                }
                prior = record
            } else if ((record.canClaimLegacyJar() && paths.any { it in sourcePathSet }) ||
                paths.any { it == destinationPath || it?.startsWith(destinationPrefix) == true }) {
                throw LegacyModLibraryMigration.PlanChanged()
            }
        }
        return Validated(prior ?: throw LegacyModLibraryMigration.PlanChanged(), verifiedTarget(context, key))
    }

    private fun checkIdle(context: Context, key: WorkshopKey) {
        if (GameLaunchReturnTracker.isGameProcessRunning(context, includeCached = true) ||
            WorkshopDownloadProcessService.isActiveDownload(context, key.id) ||
            WorkshopPendingInstallOperations.isActive(key.id)) {
            throw IOException(context.getString(R.string.main_mod_migration_wait_workshop))
        }
    }

    suspend fun migrate(
        context: Context,
        service: WorkshopService,
        entry: Entry,
        onProgress: (Int?) -> Unit,
        onPrepare: () -> Unit,
        onCommit: () -> Unit,
    ) {
        val key = requireNotNull(entry.workshop)
        require(entry.skip == null)
        checkIdle(context, key)
        LegacyModLibraryMigration.withStableStorage(context) { validateEntry(context, entry) }
        val parent = File(RuntimePaths.installedModPackagesDir(context), ".online-migration")
        val stage = File(parent, UUID.randomUUID().toString())
        if (!stage.mkdirs()) throw IOException("Cannot create migration staging directory")
        val payload = File(stage, "payload")
        val work = File(stage, "download")
        try {
            var completed: DownloadEvent.Completed? = null
            service.downloadForMigration(key.appId, key.id, payload, work).collect { event ->
                when (event) {
                    is DownloadEvent.Completed -> completed = event
                    is DownloadEvent.Failed -> throw IOException(event.message)
                    is DownloadEvent.Progress -> {
                        val total = event.writeTotalBytes ?: event.totalBytes
                        onProgress(total?.takeIf { it > 0 }?.let { (event.writeProgressBytes * 100.0 / it).toInt().coerceIn(0, 100) })
                    }
                    else -> Unit
                }
            }
            val download = completed ?: throw IOException("Steam did not complete the download")
            val job = currentCoroutineContext()
            job.ensureActive()
            val details = service.migrationDetails(key.appId, key.id, File(work, "metadata.json").readText())
            if (!details.fileUrl.isNullOrBlank() &&
                (WorkshopPackageInstall.directDownloadName(details) == null ||
                    download.files.singleOrNull()?.relativePath != WorkshopPackageInstall.directDownloadName(details))) {
                throw IOException("Steam did not provide an exact original filename")
            }
            verifyPayload(payload, download)
            // Only the verified payload goes into the transaction. Its transient transfer
            // cache may contain thousands of files and never participates in journal recovery.
            deleteModStorageTree(work)
            val jars = download.files.map { File(payload, it.relativePath) }.filter { it.extension.equals("jar", true) }
            if (jars.isEmpty()) throw IOException("The latest Steam package contains no JAR")
            onPrepare()
            val plan = ModImportPlanner.planWorkshopMigration(context, jars)
            try {
                val patches = ModImportExecutor.prepareMigrationJars(context, plan) { job.ensureActive() }
                val jarsById = jarsById(patches.keys)
                publish(context, entry, details, stage, payload, patches, jarsById,
                    hasSidecars = download.files.size > patches.size,
                    checkActive = { job.ensureActive() }, onCommit = onCommit)
            } finally {
                ModImportPlanner.cleanup(plan.session)
            }
        } finally {
            if (!LegacyModLibraryMigration.layoutJournal(context).ownsStage(stage)) runCatching { deleteModStorageTree(stage) }
        }
    }

    internal fun verifyPayload(root: File, event: DownloadEvent.Completed) {
        val directories = event.originalDirectories ?: throw IOException("Steam did not provide an exact file tree")
        val files = event.files.associate { it.relativePath to it.sizeBytes }
        require(files.isNotEmpty() && files.size == event.files.size)
        if (treeEntries(root) { path, size -> files[path] == size } != inventory(files.keys, directories)) {
            throw IOException("Workshop payload does not match Steam's file tree")
        }
    }

    private fun inventory(files: Collection<String>, directories: List<String>): Set<String> {
        val dirs = directories.map { it.trimEnd('/') }
        require(dirs.none { it in files })
        val result = files.toMutableSet()
        (dirs + files).forEach { path ->
            require(safeWorkshopRelativePath(path))
            var parent = if (path in files) path.substringBeforeLast('/', "") else path
            while (parent.isNotEmpty()) {
                require(parent !in files)
                result.add("$parent/")
                parent = parent.substringBeforeLast('/', "")
            }
        }
        return result
    }

    private fun treeEntries(root: File, sizeMatches: ((String, Long) -> Boolean)? = null): Set<String> {
        if (!Files.isDirectory(root.toPath(), NOFOLLOW_LINKS)) throw IOException("Missing Workshop payload")
        val entries = mutableSetOf<String>()
        Files.walk(root.toPath()).use { stream ->
            stream.filter { it != root.toPath() }.forEach { path ->
                val relative = root.toPath().relativize(path).toString()
                if (Files.isDirectory(path, NOFOLLOW_LINKS)) entries.add("$relative/")
                else if (Files.isRegularFile(path, NOFOLLOW_LINKS) &&
                    (sizeMatches == null || sizeMatches(relative, Files.size(path)))) entries.add(relative)
                else throw IOException("Unexpected Workshop payload entry: $relative")
            }
        }
        return entries
    }

    private fun jarsById(files: Collection<File>): Map<String, File> {
        val result = files.associateBy { MtsLaunchManifestValidator.resolveLaunchModId(it).trim() }
        if (result.isEmpty() || result.size != files.size || "" in result) throw IOException("Ambiguous launch IDs in Workshop package")
        return result
    }

    internal fun publish(
        context: Context,
        entry: Entry,
        details: WorkshopItemDetails,
        stage: File,
        payload: File,
        patches: Map<File, ImportedModPatchInfo>,
        newById: Map<String, File>,
        hasSidecars: Boolean,
        checkActive: () -> Unit = {},
        checkIdle: () -> Unit = { checkIdle(context, requireNotNull(entry.workshop)) },
        onCommit: () -> Unit = {},
    ) {
        checkActive()
        val stagedRecord = File(stage, "index")
        InstalledModPackages.writeManifest(stagedRecord, patches.keys.map { it.relativeTo(payload).invariantSeparatorsPath },
            WorkshopPackageInstall.source(details), hasSidecars, treeEntries(payload))
        LegacyModLibraryMigration.withStableStorage(context) {
            publishLocked(context, entry, details, stage, payload, stagedRecord, patches, newById, checkActive, checkIdle, onCommit)
        }
    }

    private fun publishLocked(
        context: Context,
        entry: Entry,
        details: WorkshopItemDetails,
        stage: File,
        payload: File,
        stagedRecord: File,
        patches: Map<File, ImportedModPatchInfo>,
        newById: Map<String, File>,
        checkActive: () -> Unit,
        checkIdle: () -> Unit,
        onCommit: () -> Unit,
    ) {
        val key = requireNotNull(entry.workshop)
        checkActive()
        checkIdle()
        val (prior, installed) = validateEntry(context, entry)
        require(details.summary.appId == key.appId && details.summary.publishedFileId == key.id &&
            details.summary.updatedAtMillis > 0 && newById.values.toSet() == patches.keys)
        val destination = target(context, key)
        val record = recordPath(context, key)
        if (details.summary.updatedAtMillis < maxOf(prior.updatedAtMillis, installed?.workshop?.updatedAt ?: 0)) {
            throw IOException("Steam returned an older version than the installed copy")
        }
        val binds = linkedMapOf<String, String>()
        val newPaths = patches.keys.associateWith { File(destination, it.relativeTo(payload).invariantSeparatorsPath) }
        fun bind(files: List<File>) {
            if (files.isEmpty()) return
            jarsById(files).forEach { (id, old) ->
                val replacement = newById[id]?.let(newPaths::getValue)
                    ?: throw IOException("Steam package has no replacement for ${old.name} ($id)")
                binds[old.absolutePath] = replacement.absolutePath
            }
        }
        bind(entry.jars)
        bind(installed?.jars.orEmpty())
        if (binds.any { (from, to) -> from != to && binds[to]?.let { it != to } == true }) {
            throw IOException("Steam changed JAR paths in a way that conflicts with existing mod settings")
        }
        val newRecord = prior.copy(
            title = details.summary.title,
            description = details.summary.description,
            previewUrl = details.summary.previewUrl,
            versionText = details.summary.updatedAtMillis.toString(),
            updatedAtMillis = details.summary.updatedAtMillis,
            installedAtMillis = System.currentTimeMillis(),
            localJarPath = newPaths.values.first().absolutePath,
            localJarPaths = newPaths.values.map(File::getAbsolutePath),
            cardState = WorkshopModCardState.ImportedPatched,
            statusText = "",
            dependencies = details.dependencies,
            pendingInstall = null,
        )
        val installRecord = File(stage, "commit.json")
        val patchMetadata = ImportedModPatchRegistry.encodeInstallPatches(patches.mapKeys { newPaths.getValue(it.key).absolutePath })
        WorkshopJsonFileStore.writeAtomically(installRecord, JSONObject().put("workshop", WorkshopMetadataCodec.toJson(newRecord))
            .put("patches", patchMetadata).toString())
        for (parent in listOf(destination.parentFile!!, record.parentFile!!)) {
            if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Cannot create $parent")
        }
        val moves = buildList {
            if (installed != null) {
                add(destination to File(stage, "old-payload"))
                add(record to File(stage, "old-index"))
            }
            add(payload to destination)
            add(stagedRecord to record)
            entry.jars.forEachIndexed { index, jar -> add(jar to File(stage, "old-$index.jar")) }
        }
        checkActive()
        checkIdle()
        onCommit()
        LegacyModLibraryMigration.layoutJournal(context).execute(
            ModStorageMoveJournal.Batch(moves, binds, listOf(stage), listOf(stage), installRecord),
            finishInstall = { finishInstall(context, it) },
        ) { LegacyModLibraryMigration.rebind(context, it) }
    }

    internal fun finishInstall(context: Context, file: File) {
        val json = JSONObject(file.readText())
        val record = WorkshopMetadataCodec.fromJson(json.getJSONObject("workshop"))
        val jars = record.localJarPaths.map(::File)
        jars.forEach(ModJarManifestParser::clearCacheFor)
        OptionalModMetadataIndex.invalidateFiles(context, jars)
        WorkshopMetadataStore(context).upsert(record)
        ImportedModPatchRegistry.applyInstallPatches(context, json.getJSONObject("patches"))
    }
}

package io.stamethyst.backend.mods

import android.content.Context
import io.stamethyst.backend.workshop.WorkshopJsonFileStore
import io.stamethyst.backend.workshop.WorkshopMetadataStore
import io.stamethyst.config.RuntimePaths
import io.stamethyst.ui.main.FavoriteModStore
import io.stamethyst.ui.main.MainFolderStateStore
import io.stamethyst.ui.main.ModAliasStore
import io.stamethyst.ui.main.NewlyImportedModHighlightStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID

/** One rename publishes the batch. Until then a journal lets readers return every staged JAR. */
internal object LegacyModLibraryMigration {
    data class Result(val moved: Int, val skipped: Int)
    data class Plan(
        val batchId: UUID,
        val files: List<PlannedFile>,
        internal val items: List<LegacyWorkshopLayout.Item> = emptyList(),
    )
    data class PlannedFile(val source: File, val destination: File?, internal val attributes: SourceVersion?)
    internal data class SourceVersion(val size: Long, val modifiedAt: Long, val fileKey: String?)
    class PlanChanged : IOException("The legacy mod library changed after preview")
    private val active = ThreadLocal<Boolean>()
    private val lock = Any()

    fun <T> withStableStorage(context: Context, block: () -> T): T =
        withStorageLock(context, recover = true, block)

    private fun <T> withStorageLock(context: Context, recover: Boolean, block: () -> T): T {
        if (active.get() == true) return block()
        return WorkshopJsonFileStore.withFileLock(File(context.filesDir, "mod_storage"), lock) {
            active.set(true)
            try {
                val transaction = transaction(context)
                val journal = layoutJournal(context)
                if (recover) {
                    transaction.recover { rebind(context, it) }
                    journal.recover(finishInstall = { WorkshopLegacyMigration.finishInstall(context, it) }) { rebind(context, it) }
                } else {
                    transaction.requireIdle()
                    journal.requireIdle()
                }
                block()
            } finally {
                active.remove()
            }
        }
    }

    fun preview(context: Context): Plan = withStorageLock(context, recover = false) { buildPlan(context, UUID.randomUUID()) }

    private fun buildPlan(context: Context, batchId: UUID): Plan {
        val library = RuntimePaths.optionalModsLibraryDir(context)
        if (!library.exists()) return Plan(batchId, emptyList())
        val children = library.listFiles() ?: throw IOException("Cannot list $library")
        val entries = children.filter { it.name.endsWith(".jar", ignoreCase = true) && !it.name.startsWith('.') }
            .sortedBy { it.name }
        val versions = entries.mapNotNull { file -> if (safeJarName(file.name)) version(file)?.let { file to it } else null }.toMap()
        val eligible = OptionalModMetadataIndex.eligibleLegacyMigrationJars(context, versions)
        val items = LegacyWorkshopLayout.find(context, eligible)
        val destinationByJar = items.flatMap { item ->
            item.jars.map { (file, relative) -> file to File(item.root, relative) }
        }.toMap()
        return Plan(batchId, entries.map { source -> PlannedFile(source, destinationByJar[source], versions[source]) } +
            items.flatMap { item -> item.assets.map { (source, relative) -> PlannedFile(source, File(item.root, relative), version(source)) } }, items)
    }

    fun migrate(context: Context, preview: Plan? = null): Result = withStableStorage(context) {
        val plan = buildPlan(context, preview?.batchId ?: UUID.randomUUID())
        if (preview != null && preview != plan) throw PlanChanged()
        val skipped = plan.files.count { it.destination == null }
        if (plan.items.isEmpty()) return@withStableStorage Result(0, skipped)
        val stage = File(RuntimePaths.installedModPackagesDir(context), ".steam-layout-${plan.batchId}")
        if (present(stage)) throw IOException("Migration staging already exists")
        val moves = mutableListOf<Pair<File, File>>()
        val bindings = linkedMapOf<String, String>()
        plan.items.forEachIndexed { index, item ->
            val tree = File(stage, "$index/content")
            val metadata = File(stage, "$index/record")
            for ((source, path) in item.jars + item.assets) {
                moves.add(source to File(tree, path))
            }
            item.jars.forEach { (source, path) -> bindings[source.absolutePath] = File(item.root, path).absolutePath }
            moves.add(tree to item.root)
            moves.add(metadata to item.metadata)
        }
        layoutJournal(context).execute(
            ModStorageMoveJournal.Batch(moves, bindings, listOf(stage), listOf(stage)),
            prepare = {
                if (!stage.mkdirs()) throw IOException("Cannot create $stage")
                plan.items.forEachIndexed { index, item ->
                    val tree = File(stage, "$index/content")
                    (item.jars.values + item.assets.values).forEach { path -> ensureDirectory(File(tree, path).parentFile!!) }
                    item.directories.forEach { path -> ensureDirectory(File(tree, path)) }
                    ensureDirectory(item.root.parentFile!!)
                    ensureDirectory(item.metadata.parentFile!!)
                    InstalledModPackages.writeManifest(File(stage, "$index/record"),
                        item.jars.values.toList(), item.workshop, item.assets.isNotEmpty())
                }
                // Recheck after preparing directories so no replaced or redirected source is moved.
                if (plan.files.any { it.destination != null && version(it.source) != it.attributes }) throw PlanChanged()
            },
        ) { rebind(context, it) }
        Result(bindings.size, skipped)
    }

    /** Corrects only the old numeric batch layout; fresh imports and Steam-style items are excluded. */
    fun rollbackIncorrectMigration(context: Context): Result = withStableStorage(context) {
        val library = RuntimePaths.optionalModsLibraryDir(context)
        val packageRoot = RuntimePaths.installedModPackagesDir(context)
        val generations = File(packageRoot, "migrated")
        val aliases = ModSelectionReplacementStore(context).load()
        val normalize = RuntimePaths.legacyStsPathNormalizer(context)
        val originals = aliases.entries.mapNotNull { (from, to) ->
            val source = File(normalize(from) ?: return@mapNotNull null)
            if (source.parentFile != library || !safeJarName(source.name)) null else to to source
        }.groupBy({ it.first }, { it.second })
        var skipped = 0
        val candidates = InstalledModPackages.list(packageRoot).mapNotNull { pkg ->
            val batch = pkg.directory.parentFile ?: return@mapNotNull null
            if (batch.parentFile != generations || pkg.directory.name.toIntOrNull() == null ||
                runCatching { UUID.fromString(batch.name).toString() }.getOrNull() != batch.name ||
                pkg.jars.isEmpty()) return@mapNotNull null
            val jar = pkg.jars.singleOrNull()
            if (jar == null || jar.parentFile != pkg.content || !safeJarName(jar.name) || version(jar) == null ||
                pkg.hasSidecars || pkg.content.listFiles()?.toList() != listOf(jar)) {
                skipped++
                return@mapNotNull null
            }
            val prior = originals[jar.absolutePath].orEmpty().distinct()
            val target = prior.firstOrNull { it.name == jar.name } ?: prior.singleOrNull()
                ?: if (prior.isEmpty()) File(library, jar.name) else null
            if (target == null || present(target)) {
                skipped++
                return@mapNotNull null
            }
            val expectedMetadataOnly = pkg.directory.listFiles().orEmpty().all {
                it == pkg.content || (it.name in setOf("package.json", "package.json.bak") &&
                    Files.isRegularFile(it.toPath(), NOFOLLOW_LINKS))
            }
            Triple(jar, target, pkg.directory.takeIf { expectedMetadataOnly })
        }
        val targetCounts = candidates.groupingBy { it.second }.eachCount()
        val selected = candidates.filter { targetCounts.getValue(it.second) == 1 }
        skipped += candidates.size - selected.size
        val bindings = selected.associate { it.first.absolutePath to it.second.absolutePath }
        layoutJournal(context).execute(
            ModStorageMoveJournal.Batch(selected.map { it.first to it.second }, bindings,
                removeOnCommit = selected.mapNotNull { it.third }),
            prepare = { ensureDirectory(library) },
        ) { rebind(context, it) }
        Result(selected.size, skipped)
    }

    private fun version(file: File): SourceVersion? {
        val info = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        return if (info.isRegularFile) SourceVersion(info.size(), info.lastModifiedTime().toMillis(), info.fileKey()?.toString()) else null
    }

    private fun ensureDirectory(directory: File) {
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) throw IOException("Cannot create $directory")
    }

    internal fun layoutJournal(context: Context) = ModStorageMoveJournal(RuntimePaths.storageRoot(context))

    private fun transaction(context: Context) = Transaction(
        RuntimePaths.optionalModsLibraryDir(context), RuntimePaths.installedModPackagesDir(context),
    )

    internal fun rebind(context: Context, moves: Map<String, String>) {
        val normalize = RuntimePaths.legacyStsPathNormalizer(context)
        val rewrite: (String) -> String = { path -> moves[path] ?: moves[normalize(path)] ?: path }
        // Idempotent; leave the journal in place until each independent store is durable.
        ModSelectionReplacementStore(context).recordAll(moves)
        for (config in listOf(RuntimePaths.enabledModsConfig(context), RuntimePaths.priorityModsConfig(context))) {
            if (!config.isFile) continue
            val old = config.readLines()
            val updated = old.map { line ->
                val key = line.substringBefore('\t').trim()
                val target = rewrite(key)
                if (target == key) line else target + line.substringAfter('\t', "").let {
                    if ('\t' in line) "\t$it" else ""
                }
            }
            if (old != updated) WorkshopJsonFileStore.writeAtomically(config, updated.distinct().joinToString("\n", postfix = "\n"))
        }
        WorkshopMetadataStore(context).rebindStoragePaths(rewrite)
        ImportedModPatchRegistry.rebindStoragePaths(context, rewrite)
        OptionalModMetadataIndex.rebindStoragePaths(context, rewrite)
        MainFolderStateStore().rebindStoragePaths(context, rewrite)
        ModAliasStore.rebindStoragePaths(context, rewrite)
        FavoriteModStore.rebindStoragePaths(context, rewrite)
        NewlyImportedModHighlightStore.rebindStoragePaths(context, rewrite)
        // Launch profiles, mod association groups, and display order already consume the
        // replacement map on refresh. This also mends any selection still held in memory.
    }

    internal data class Candidate(val jar: File, val workshop: InstalledModPackages.WorkshopSource? = null)

    internal class Transaction(
        private val library: File,
        packageRoot: File,
        private val move: (File, File) -> Unit = ::renameOnly,
    ) {
        private val generations = File(packageRoot, "migrated")
        private val journal = File(packageRoot, ".legacy-library-migration.json")

        fun requireIdle() {
            if (present(journal)) throw IOException("A migration still needs recovery")
        }

        fun destination(batchId: UUID, index: Int, name: String): File =
            jar(File(generations, batchId.toString()), index, name)

        fun execute(candidates: List<Candidate>, batchId: UUID = UUID.randomUUID(), rebind: (Map<String, String>) -> Unit) {
            if (candidates.isEmpty()) return
            requireIdle()
            require(candidates.map { it.jar.name }.distinct().size == candidates.size)
            val batch = Batch(batchId.toString(), candidates.map { it.jar.name })
            val stage = stage(batch)
            val committed = committed(batch)
            if (!generations.isDirectory && !generations.mkdirs()) throw IOException("Cannot create $generations")
            checkStorageRoots()
            require(!present(stage) && !present(committed))
            try {
                writeJournal(batch)
                if (!stage.mkdir()) throw IOException("Cannot create $stage")
                candidates.forEachIndexed { index, candidate ->
                    val source = candidate.jar
                    require(source.absoluteFile == File(library, batch.names[index]).absoluteFile &&
                        safeJarName(source.name) && Files.isRegularFile(source.toPath(), NOFOLLOW_LINKS))
                    val stagedJar = jar(stage, index, source.name)
                    if (stagedJar.parentFile?.mkdirs() != true) throw IOException("Cannot create package for $source")
                    InstalledModPackages.writeManifest(stagedJar.parentFile!!.parentFile!!, listOf(source.name), candidate.workshop, false)
                }
                batch.names.forEachIndexed { index, name ->
                    move(File(library, name), jar(stage, index, name))
                }
                // Keep the journal until metadata has caught up with the published generation.
                move(stage, committed)
            } catch (error: Exception) {
                try {
                    if (journal.isFile) recover(rebind) else stage.deleteRecursively()
                } catch (recovery: Exception) {
                    error.addSuppressed(recovery)
                }
                throw error
            }
            recover(rebind)
        }

        fun recover(rebind: (Map<String, String>) -> Unit) {
            if (!present(journal)) return
            checkStorageRoots()
            if (!Files.isRegularFile(journal.toPath(), NOFOLLOW_LINKS)) throw IOException("Invalid migration journal")
            val batch = readJournal()
            val stage = stage(batch)
            val committed = committed(batch)
            if (present(committed)) {
                if (present(stage) || !committed.isDirectory || Files.isSymbolicLink(committed.toPath())) {
                    throw IOException("Invalid published mod migration: $committed")
                }
                val moves = batch.names.mapIndexed { index, name ->
                    val installed = jar(committed, index, name)
                    if (!Files.isRegularFile(installed.toPath(), NOFOLLOW_LINKS) ||
                        installed.canonicalFile != File(committed.canonicalFile, "$index/content/$name")) {
                        throw IOException("Missing or redirected package: $installed")
                    }
                    File(library, name).absolutePath to installed.absolutePath
                }.toMap()
                rebind(moves)
            } else {
                if (Files.isSymbolicLink(stage.toPath())) throw IOException("Invalid staged mod migration: $stage")
                for ((index, name) in batch.names.withIndex()) {
                    val source = File(library, name)
                    val staged = jar(stage, index, name)
                    if (staged.canonicalFile != File(stage.canonicalFile, "$index/content/$name")) {
                        throw IOException("Redirected staging path: $staged")
                    }
                    val sourceExists = Files.isRegularFile(source.toPath(), NOFOLLOW_LINKS)
                    val stagedExists = Files.isRegularFile(staged.toPath(), NOFOLLOW_LINKS)
                    if ((present(source) && !sourceExists) || (present(staged) && !stagedExists) ||
                        sourceExists == stagedExists) {
                        throw IOException("Conflicting or missing migration source: $source")
                    }
                    if (stagedExists) move(staged, source)
                }
                if (stage.exists() && !stage.deleteRecursively()) throw IOException("Cannot remove $stage")
            }
            if (!journal.delete()) throw IOException("Cannot remove $journal")
        }

        private fun writeJournal(batch: Batch) {
            val temp = File(journal.parentFile, "${journal.name}.${batch.id}.tmp")
            try {
                FileOutputStream(temp).use {
                    it.write(JSONObject().put("id", batch.id).put("jars", JSONArray(batch.names)).toString().toByteArray(Charsets.UTF_8))
                    it.fd.sync()
                }
                renameOnly(temp, journal)
            } finally {
                temp.delete()
            }
        }

        private fun checkStorageRoots() {
            for (directory in listOf(generations, checkNotNull(journal.parentFile), library)) {
                val parent = checkNotNull(directory.parentFile).canonicalFile
                if (directory.canonicalFile != File(parent, directory.name)) {
                    throw IOException("Redirected mod storage directory: $directory")
                }
            }
        }

        private fun readJournal(): Batch {
            val json = JSONObject(journal.readText())
            val id = json.getString("id")
            require(UUID.fromString(id).toString() == id)
            val jars = json.getJSONArray("jars")
            val names = (0 until jars.length()).map(jars::getString)
            require(names.isNotEmpty() && names.distinct().size == names.size && names.all(::safeJarName))
            return Batch(id, names)
        }

        private fun stage(batch: Batch) = File(generations, ".${batch.id}")
        private fun committed(batch: Batch) = File(generations, batch.id)
        private fun jar(root: File, index: Int, name: String) = File(root, "$index/content/$name")
        private data class Batch(val id: String, val names: List<String>)
    }

    private fun present(file: File): Boolean = Files.exists(file.toPath(), NOFOLLOW_LINKS)

    private fun renameOnly(source: File, dest: File) {
        if (present(dest)) throw IOException("A file already exists at $dest")
        // No copy fallback: failures (including EXDEV) keep the original files.
        Files.move(source.toPath(), dest.toPath(), ATOMIC_MOVE)
    }

    internal fun safeJarName(name: String): Boolean =
        name.endsWith(".jar", ignoreCase = true) && !name.startsWith('.') &&
            name == name.trim() && name.none { it == '/' || it == '\\' || it.isISOControl() }
}

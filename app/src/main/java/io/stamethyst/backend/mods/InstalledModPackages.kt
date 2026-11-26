package io.stamethyst.backend.mods

import android.content.Context
import io.stamethyst.backend.workshop.WorkshopJsonFileStore
import io.stamethyst.config.RuntimePaths
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.UUID

/** Game files keep their original relative paths; only listed JARs are launch candidates. */
internal object InstalledModPackages {
    private const val CONTENT = "content"
    private const val MANIFEST = "package.json"

    data class WorkshopSource(val appId: UInt, val id: ULong, val title: String, val tags: List<String>, val updatedAt: Long) {
        val texturePack: Boolean get() = tags.any { it.trim().equals("texture pack", ignoreCase = true) }
    }

    data class Installed(
        val directory: File,
        val jars: List<File>,
        val workshop: WorkshopSource?,
        val hasSidecars: Boolean,
        val content: File = File(directory, CONTENT),
        val payloadEntries: Set<String>? = null,
    )

    fun begin(context: Context, workshop: WorkshopSource? = null): Staged =
        begin(RuntimePaths.installedModPackagesDir(context), workshop)

    internal fun begin(root: File, workshop: WorkshopSource? = null): Staged {
        val parent = if (workshop == null) File(root, "local") else File(root, "workshop/${workshop.appId}/${workshop.id}")
        if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) throw IOException("Cannot create $parent")
        val id = UUID.randomUUID().toString()
        val stage = File(parent, ".$id")
        if (!stage.mkdir()) throw IOException("Cannot stage $stage")
        return Staged(stage, File(parent, id), workshop)
    }

    class Staged internal constructor(
        private val stage: File,
        private val destination: File,
        private val workshop: WorkshopSource?,
    ) : AutoCloseable {
        private val content = File(stage, CONTENT)
        private val jars = linkedSetOf<String>()
        private var hasSidecars = false
        val finalContent = File(destination, CONTENT)

        fun copyTree(source: File, include: (String) -> Boolean = { true }) {
            if (!source.isDirectory) throw IOException("Missing source directory: $source")
            if (!content.isDirectory && !content.mkdirs()) throw IOException("Cannot stage $content")
            fun copy(directory: File) {
                val files = directory.listFiles() ?: throw IOException("Cannot read $directory")
                for (file in files) {
                    val path = file.relativeTo(source).invariantSeparatorsPath
                    if (!include(path)) continue
                    if (Files.isSymbolicLink(file.toPath())) throw IOException("Symbolic link in mod package: $path")
                    val target = child(content, path)
                    if (file.isDirectory) {
                        if (!target.isDirectory && !target.mkdirs()) throw IOException("Cannot stage $target")
                        copy(file)
                    } else if (file.isFile) {
                        file.copyTo(target, overwrite = true)
                        hasSidecars = true
                    } else {
                        throw IOException("Unsupported mod package entry: $path")
                    }
                }
            }
            copy(source)
        }

        fun putJar(relative: String, patchedJar: File): File {
            require(relative.endsWith(".jar", ignoreCase = true))
            if (!jars.add(relative)) throw IOException("Duplicate mod JAR path: $relative")
            val candidate = child(content, relative)
            val parent = checkNotNull(candidate.parentFile)
            if (!parent.isDirectory && !parent.mkdirs()) {
                throw IOException("Cannot stage $parent")
            }
            if (!patchedJar.renameTo(candidate)) patchedJar.copyTo(candidate, overwrite = true)
            return child(finalContent, relative)
        }

        fun publish(): Installed {
            if (!content.isDirectory) throw IOException("Empty mod package")
            writeManifest(stage, jars.toList(), workshop, hasSidecars)
            if (!stage.renameTo(destination)) throw IOException("Cannot publish mod package: $destination")
            return Installed(destination, jars.map { child(finalContent, it) }, workshop, hasSidecars)
        }

        override fun close() {
            stage.deleteRecursively()
        }
    }

    fun list(context: Context): List<Installed> =
        list(RuntimePaths.installedModPackagesDir(context)) + listSteamLayouts(context)

    private fun listSteamLayouts(context: Context): List<Installed> {
        val content = RuntimePaths.steamWorkshopContentDir(context)
        val records = File(RuntimePaths.installedModPackagesDir(context), "steam-layout")
        return records.listFiles().orEmpty().filter { it.name.toUIntOrNull() != null && it.isDirectory }
            .flatMap { app ->
                app.listFiles().orEmpty().filter { it.name.toULongOrNull() != null && it.isDirectory }
                    .mapNotNull { item -> read(item, File(content, "${app.name}/${item.name}")) }
            }
    }

    internal fun steamLayout(context: Context, appId: UInt, id: ULong): Installed? {
        val record = File(RuntimePaths.installedModPackagesDir(context), "steam-layout/$appId/$id")
        if (!Files.isDirectory(record.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) return null
        val content = File(RuntimePaths.steamWorkshopContentDir(context), "$appId/$id")
        return read(record, content)?.takeIf { it.workshop?.let { source -> source.appId == appId && source.id == id } == true }
    }

    internal fun list(root: File): List<Installed> {
        fun dirs(parent: File) = parent.listFiles().orEmpty().filter {
            it.isDirectory && !it.name.startsWith(".") && !Files.isSymbolicLink(it.toPath())
        }
        return (dirs(File(root, "local")) + dirs(File(root, "migrated")).flatMap(::dirs) +
            dirs(File(root, "workshop")).flatMap { app ->
            dirs(app).flatMap(::dirs)
        }).mapNotNull(::read).sortedBy { it.directory.absolutePath }
    }

    fun containsJar(context: Context, jar: File): Boolean =
        owning(context, jar) != null

    fun owning(context: Context, jar: File): Installed? {
        val root = RuntimePaths.installedModPackagesDir(context)
        val path = jar.absolutePath
        if (!path.startsWith(root.absolutePath + File.separator) &&
            !path.startsWith(RuntimePaths.steamWorkshopContentDir(context).absolutePath + File.separator)) return null
        return list(context).firstOrNull { jar.absoluteFile in it.jars }
    }

    fun deleteJarOrPackage(context: Context, jar: File): Boolean {
        val pkg = owning(context, jar) ?: return jar.delete()
        if (pkg.jars.size == 1) {
            if (pkg.content.parentFile != pkg.directory && !pkg.content.deleteRecursively()) return false
            return pkg.directory.deleteRecursively()
        }
        // The original path may still be useful to the remaining modules in the same package.
        // Remove it from the launch index, not from the published payload.
        writeManifest(pkg.directory, pkg.jars.filterNot { it == jar }.map { it.relativeTo(pkg.content).invariantSeparatorsPath },
            pkg.workshop, pkg.hasSidecars, pkg.payloadEntries)
        return true
    }

    fun renameJar(pkg: Installed, source: File, target: File) {
        writeManifest(pkg.directory, pkg.jars.map {
            (if (it == source) target else it).relativeTo(pkg.content).invariantSeparatorsPath
        }, pkg.workshop, pkg.hasSidecars)
    }

    fun deleteWorkshop(context: Context, appId: UInt, id: ULong, keepContent: File? = null) {
        val parent = File(RuntimePaths.installedModPackagesDir(context), "workshop/$appId/$id")
        parent.listFiles().orEmpty().filter {
            !it.name.startsWith(".") && it.absoluteFile != keepContent?.parentFile?.absoluteFile &&
                !Files.isSymbolicLink(it.toPath()) && read(it)?.jars?.isEmpty() == true
        }.forEach { it.deleteRecursively() }
    }

    private fun read(directory: File, content: File = File(directory, CONTENT)): Installed? = runCatching {
        val json = JSONObject(File(directory, MANIFEST).readText())
        val paths = json.getJSONArray("jars")
        if (!content.isDirectory || Files.isSymbolicLink(content.toPath())) return null
        val jars = (0 until paths.length()).map { child(content, paths.getString(it)) }.filter(File::isFile)
        val workshop = json.optJSONObject("workshop")?.let { info ->
            val tags = info.getJSONArray("tags")
            WorkshopSource(
                info.getString("appId").toUInt(), info.getString("id").toULong(), info.getString("title"),
                (0 until tags.length()).map(tags::getString), info.getLong("updatedAt"),
            )
        }
        val entries = json.optJSONArray("payloadEntries")?.let { array -> (0 until array.length()).map(array::getString).toSet() }
        Installed(directory, jars, workshop, json.optBoolean("sidecars"), content, entries)
    }.getOrNull()

    internal fun writeManifest(
        directory: File,
        jars: List<String>,
        workshop: WorkshopSource?,
        sidecars: Boolean,
        payloadEntries: Set<String>? = null,
    ) {
        val json = JSONObject().put("jars", JSONArray(jars)).put("sidecars", sidecars)
        payloadEntries?.let { json.put("payloadEntries", JSONArray(it.sorted())) }
        workshop?.let {
            json.put("workshop", JSONObject().put("appId", it.appId.toString()).put("id", it.id.toString())
                .put("title", it.title).put("tags", JSONArray(it.tags)).put("updatedAt", it.updatedAt))
        }
        WorkshopJsonFileStore.writeAtomically(File(directory, MANIFEST), json.toString())
    }

    private fun child(root: File, relative: String): File {
        if (relative.split('/').any { it.isEmpty() || it == "." || it == ".." } ||
            relative.any { it == '\\' || it == '\n' || it == '\r' || it == '\u0000' }) {
            throw IOException("Invalid mod package path: $relative")
        }
        val file = File(root, relative)
        if (!file.canonicalPath.startsWith(root.canonicalPath + File.separator)) {
            throw IOException("Mod package path escapes root: $relative")
        }
        return file
    }
}

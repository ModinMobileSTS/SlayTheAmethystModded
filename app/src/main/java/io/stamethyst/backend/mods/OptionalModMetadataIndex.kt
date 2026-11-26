package io.stamethyst.backend.mods

import android.content.Context
import io.stamethyst.config.RuntimePaths
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.ArrayList
import java.util.LinkedHashMap
import java.util.LinkedHashSet
import java.util.Locale
import android.util.Log
import io.stamethyst.backend.workshop.WorkshopJsonFileStore

internal object OptionalModMetadataIndex {
    internal data class OptionalModMetadata(
        val storagePath: String,
        val jarFile: File,
        val rawModId: String,
        val normalizedModId: String,
        val name: String,
        val version: String,
        val description: String,
        val dependencies: List<String>,
        val launchModId: String,
        val launchValidationError: String
    )

    private data class CachedEntry(
        val storagePath: String,
        val lastModified: Long,
        val length: Long,
        val displayable: Boolean,
        val rawModId: String,
        val normalizedModId: String,
        val name: String,
        val version: String,
        val description: String,
        val dependencies: List<String>,
        val launchModId: String,
        val launchValidationError: String
    ) {
        fun matches(file: File): Boolean {
            return file.absolutePath == storagePath &&
                file.lastModified() == lastModified &&
                file.length() == length
        }

        fun toRuntimeEntry(): OptionalModMetadata? {
            if (!displayable) {
                return null
            }
            if (storagePath.isBlank() || normalizedModId.isBlank()) {
                return null
            }
            return OptionalModMetadata(
                storagePath = storagePath,
                jarFile = File(storagePath),
                rawModId = rawModId,
                normalizedModId = normalizedModId,
                name = name,
                version = version,
                description = description,
                dependencies = ArrayList(dependencies),
                launchModId = launchModId,
                launchValidationError = launchValidationError
            )
        }

        fun toJson(): JSONObject {
            return JSONObject().apply {
                put(JSON_KEY_STORAGE_PATH, storagePath)
                put(JSON_KEY_LAST_MODIFIED, lastModified)
                put(JSON_KEY_LENGTH, length)
                put(JSON_KEY_DISPLAYABLE, displayable)
                put(JSON_KEY_RAW_MOD_ID, rawModId)
                put(JSON_KEY_NORMALIZED_MOD_ID, normalizedModId)
                put(JSON_KEY_NAME, name)
                put(JSON_KEY_VERSION, version)
                put(JSON_KEY_DESCRIPTION, description)
                put(JSON_KEY_DEPENDENCIES, JSONArray().apply {
                    dependencies.forEach(::put)
                })
                put(JSON_KEY_LAUNCH_MOD_ID, launchModId)
                put(JSON_KEY_LAUNCH_VALIDATION_ERROR, launchValidationError)
            }
        }
    }

    private data class ReadState(
        val entriesByPath: MutableMap<String, CachedEntry>,
        val needsRewrite: Boolean
    )

    private data class OptionalJarSignature(
        val storagePath: String,
        val lastModified: Long,
        val length: Long
    )

    private data class OptionalLibrarySignature(
        val libraryPath: String,
        val jars: List<OptionalJarSignature>,
        val indexModified: Long,
        val indexLength: Long,
    )

    private data class RuntimeCache(
        val signature: OptionalLibrarySignature,
        val entries: List<OptionalModMetadata>
    )

    private const val SCHEMA_VERSION = 2
    private const val JSON_KEY_SCHEMA_VERSION = "schemaVersion"
    private const val JSON_KEY_ENTRIES = "entries"
    private const val JSON_KEY_STORAGE_PATH = "storagePath"
    private const val JSON_KEY_LAST_MODIFIED = "lastModified"
    private const val JSON_KEY_LENGTH = "length"
    private const val JSON_KEY_DISPLAYABLE = "displayable"
    private const val JSON_KEY_RAW_MOD_ID = "rawModId"
    private const val JSON_KEY_NORMALIZED_MOD_ID = "normalizedModId"
    private const val JSON_KEY_NAME = "name"
    private const val JSON_KEY_VERSION = "version"
    private const val JSON_KEY_DESCRIPTION = "description"
    private const val JSON_KEY_DEPENDENCIES = "dependencies"
    private const val JSON_KEY_LAUNCH_MOD_ID = "launchModId"
    private const val JSON_KEY_LAUNCH_VALIDATION_ERROR = "launchValidationError"

    private val lock = Any()
    private var runtimeCache: RuntimeCache? = null

    /** Importers call this even when a replacement preserves length and timestamp. */
    fun invalidate(context: Context, changedFile: File? = null) =
        invalidatePaths(context, changedFile?.let { setOf(it.absolutePath) })

    fun invalidateFiles(context: Context, files: Collection<File>) {
        if (files.isNotEmpty()) invalidatePaths(context, files.mapTo(HashSet(), File::getAbsolutePath))
    }

    private fun invalidatePaths(context: Context, changedPaths: Set<String>?) {
        synchronized(lock) {
            runtimeCache = null
            val index = RuntimePaths.optionalModIndexFile(context)
            WorkshopJsonFileStore.withFileLock(index, lock) {
                if (changedPaths != null && index.isFile) {
                    val root = runCatching { JSONObject(index.readText(StandardCharsets.UTF_8)) }.getOrNull()
                    if (root != null) {
                        val entries = root.optJSONArray(JSON_KEY_ENTRIES) ?: JSONArray()
                        val retained = JSONArray()
                        for (i in 0 until entries.length()) {
                            val entry = entries.optJSONObject(i) ?: continue
                            if (entry.optString(JSON_KEY_STORAGE_PATH) !in changedPaths) retained.put(entry)
                        }
                        if (retained.length() != entries.length()) {
                            root.put(JSON_KEY_ENTRIES, retained)
                            WorkshopJsonFileStore.writeAtomically(index, root.toString())
                        }
                        return@withFileLock
                    }
                }
                if (index.exists() && !index.delete()) {
                    throw java.io.IOException("Cannot invalidate mod index: $index")
                }
            }
        }
    }

    fun listOptionalMods(context: Context): List<OptionalModMetadata> {
        return LegacyModLibraryMigration.withStableStorage(context) { listStable(context) }
    }

    /** Read only the requested legacy manifests; an unchanged JAR does not have to be opened. */
    internal fun eligibleLegacyMigrationJars(
        context: Context,
        versions: Map<File, LegacyModLibraryMigration.SourceVersion>,
    ): Map<File, String> {
        if (versions.isEmpty()) return emptyMap()
        val normalizePath = RuntimePaths.legacyStsPathNormalizer(context)
        val cached = readEntries(context, normalizePath).entriesByPath
        return versions.entries.mapNotNull { (file, version) ->
            if (isReservedJarName(file.name)) return@mapNotNull null
            val path = normalizePath(file.absolutePath) ?: file.absolutePath
            val entry = cached[path]?.takeIf { it.lastModified == version.modifiedAt && it.length == version.size }
                ?: buildCachedEntry(file, path)
            (file to entry.launchModId).takeIf { entry.displayable && entry.launchValidationError.isBlank() && entry.launchModId.isNotBlank() }
        }.toMap()
    }

    private fun listStable(context: Context): List<OptionalModMetadata> {
        synchronized(lock) {
            OptionalModStorageCoordinator.ensureOptionalModLibraryReady(context)
            val jarFiles = listCurrentOptionalJarFiles(context)
            val normalizePath = RuntimePaths.legacyStsPathNormalizer(context)
            val signature = buildLibrarySignature(context, jarFiles, normalizePath)
            runtimeCache
                ?.takeIf { it.signature == signature }
                ?.let { return copyRuntimeEntries(it.entries) }

            val indexFile = RuntimePaths.optionalModIndexFile(context)
            return WorkshopJsonFileStore.withFileLock(indexFile, lock) {
            val readState = readEntries(context, normalizePath)
            val staleEntries = readState.entriesByPath
            val refreshedEntries = ArrayList<CachedEntry>()
            val result = ArrayList<OptionalModMetadata>()
            var changed = readState.needsRewrite

            jarFiles.forEach { file ->
                val storagePath = normalizePath(file.absolutePath) ?: file.absolutePath
                val cached = staleEntries.remove(storagePath)
                val entry = if (cached != null && cached.matches(file)) {
                    cached
                } else {
                    changed = true
                    buildCachedEntry(file, storagePath)
                }
                refreshedEntries.add(entry)
                entry.toRuntimeEntry()?.let(result::add)
            }

            if (staleEntries.isNotEmpty()) {
                changed = true
            }
            if (changed) {
                writeEntries(context, refreshedEntries)
            }
            runtimeCache = RuntimeCache(signature.copy(
                indexModified = indexFile.lastModified(), indexLength = indexFile.length(),
            ), copyRuntimeEntries(result))
            result
            }
        }
    }

    internal fun rebindStoragePaths(context: Context, rewrite: (String) -> String) {
        val file = RuntimePaths.optionalModIndexFile(context)
        WorkshopJsonFileStore.withFileLock(file, lock) {
            runtimeCache = null
            if (!file.isFile) return@withFileLock
            // The index can be rebuilt if it was already unreadable; this is not user state.
            val root = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return@withFileLock
            val entries = root.optJSONArray(JSON_KEY_ENTRIES) ?: return@withFileLock
            var changed = false
            for (index in 0 until entries.length()) {
                val item = entries.optJSONObject(index) ?: continue
                val old = item.optString(JSON_KEY_STORAGE_PATH)
                val new = rewrite(old)
                if (old != new) {
                    item.put(JSON_KEY_STORAGE_PATH, new)
                    changed = true
                }
            }
            if (changed) WorkshopJsonFileStore.writeAtomically(file, root.toString())
        }
    }

    private fun buildCachedEntry(file: File, storagePath: String): CachedEntry {
        val lastModified = file.lastModified()
        val length = file.length()
        var launchModId = ""
        var launchValidationError = ""
        val manifest = try {
            java.util.zip.ZipFile(file).use { zip ->
                val entry = JarFileIoUtils.findEntryIgnoreCase(zip, "ModTheSpire.json")
                    ?: return buildSkippedEntry(storagePath, lastModified, length)
                val rawManifest = JarFileIoUtils.readEntry(zip, entry)
                val parsed = ModJarManifestParser.parseManifest(rawManifest)
                    ?: return buildSkippedEntry(storagePath, lastModified, length)
                try {
                    launchModId = MtsLaunchManifestValidator.resolveLaunchModId(
                        zip, rawManifest.takeIf { entry.name == "ModTheSpire.json" },
                    ).trim()
                } catch (failure: Exception) {
                    launchValidationError = failure.message.orEmpty()
                }
                parsed
            }
        } catch (_: Throwable) {
            return buildSkippedEntry(storagePath, lastModified, length)
        }

        val rawModId = manifest.modId.trim()
        val normalizedModId = ModManager.normalizeModId(rawModId)
        if (normalizedModId.isEmpty() || ModManager.isRequiredModId(normalizedModId)) {
            return buildSkippedEntry(storagePath, lastModified, length)
        }

        return CachedEntry(
            storagePath = storagePath,
            lastModified = lastModified,
            length = length,
            displayable = true,
            rawModId = rawModId,
            normalizedModId = normalizedModId,
            name = manifest.name.trim().ifBlank { rawModId.ifBlank { normalizedModId } },
            version = manifest.version.trim(),
            description = manifest.description.trim(),
            dependencies = ArrayList(
                manifest.dependencies
                    .asSequence()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .toList()
            ),
            launchModId = launchModId,
            launchValidationError = launchValidationError
        )
    }

    private fun buildSkippedEntry(
        storagePath: String,
        lastModified: Long,
        length: Long
    ): CachedEntry {
        return CachedEntry(
            storagePath = storagePath,
            lastModified = lastModified,
            length = length,
            displayable = false,
            rawModId = "",
            normalizedModId = "",
            name = "",
            version = "",
            description = "",
            dependencies = emptyList(),
            launchModId = "",
            launchValidationError = ""
        )
    }

    private fun readEntries(context: Context, normalizePath: (String?) -> String?): ReadState {
        val file = RuntimePaths.optionalModIndexFile(context)
        if (!file.isFile) {
            return ReadState(
                entriesByPath = LinkedHashMap(),
                needsRewrite = false
            )
        }

        return try {
            val root = JSONTokener(file.readText(StandardCharsets.UTF_8)).nextValue() as? JSONObject
                ?: return ReadState(LinkedHashMap(), true)
            if (root.optInt(JSON_KEY_SCHEMA_VERSION, -1) != SCHEMA_VERSION) {
                return ReadState(LinkedHashMap(), true)
            }
            val array = root.optJSONArray(JSON_KEY_ENTRIES)
                ?: return ReadState(LinkedHashMap(), true)
            val entriesByPath = LinkedHashMap<String, CachedEntry>()
            var needsRewrite = false
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index)
                if (item == null) {
                    needsRewrite = true
                    continue
                }
                val rawStoragePath = item.optString(JSON_KEY_STORAGE_PATH).trim()
                val normalizedStoragePath = normalizePath(rawStoragePath)
                if (normalizedStoragePath.isNullOrEmpty()) {
                    needsRewrite = true
                    continue
                }
                if (normalizedStoragePath != rawStoragePath) {
                    needsRewrite = true
                }
                val cached = readCachedEntry(item, normalizedStoragePath)
                if (cached == null) {
                    needsRewrite = true
                    continue
                }
                entriesByPath[normalizedStoragePath] = cached
            }
            ReadState(
                entriesByPath = entriesByPath,
                needsRewrite = needsRewrite
            )
        } catch (_: Throwable) {
            ReadState(
                entriesByPath = LinkedHashMap(),
                needsRewrite = true
            )
        }
    }

    private fun readCachedEntry(
        source: JSONObject,
        storagePath: String
    ): CachedEntry? {
        val lastModified = source.optLong(JSON_KEY_LAST_MODIFIED, -1L)
        val length = source.optLong(JSON_KEY_LENGTH, -1L)
        if (lastModified < 0L || length < 0L) {
            return null
        }

        val rawModId = source.optString(JSON_KEY_RAW_MOD_ID).trim()
        val normalizedModId = source.optString(JSON_KEY_NORMALIZED_MOD_ID).trim()
        val displayable = source.optBoolean(JSON_KEY_DISPLAYABLE, false)
        val dependencies = LinkedHashSet<String>()
        val dependencyArray = source.optJSONArray(JSON_KEY_DEPENDENCIES)
        if (dependencyArray != null) {
            for (index in 0 until dependencyArray.length()) {
                val dependency = dependencyArray.optString(index).trim()
                if (dependency.isNotEmpty()) {
                    dependencies.add(dependency)
                }
            }
        }

        return CachedEntry(
            storagePath = storagePath,
            lastModified = lastModified,
            length = length,
            displayable = displayable && normalizedModId.isNotEmpty(),
            rawModId = rawModId,
            normalizedModId = normalizedModId,
            name = source.optString(JSON_KEY_NAME).trim(),
            version = source.optString(JSON_KEY_VERSION).trim(),
            description = source.optString(JSON_KEY_DESCRIPTION).trim(),
            dependencies = ArrayList(dependencies),
            launchModId = source.optString(JSON_KEY_LAUNCH_MOD_ID).trim(),
            launchValidationError = source.optString(JSON_KEY_LAUNCH_VALIDATION_ERROR).trim()
        )
    }

    private fun writeEntries(
        context: Context,
        entries: List<CachedEntry>
    ) {
        runCatching {
            val file = RuntimePaths.optionalModIndexFile(context)
            val parent = file.parentFile
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                return@runCatching
            }
            val root = JSONObject().apply {
                put(JSON_KEY_SCHEMA_VERSION, SCHEMA_VERSION)
                put(
                    JSON_KEY_ENTRIES,
                    JSONArray().apply {
                        entries.forEach { put(it.toJson()) }
                    }
                )
            }
            WorkshopJsonFileStore.writeAtomically(file, root.toString())
        }.onFailure { Log.w("OptionalModMetadataIndex", "Failed to persist mod index", it) }
    }

    private fun listCurrentOptionalJarFiles(context: Context): List<File> {
        val libraryDir = RuntimePaths.optionalModsLibraryDir(context)
        val files = libraryDir.listFiles().orEmpty().asList() + InstalledModPackages.list(context).flatMap { it.jars }
        return files
            .asSequence()
            .filter { it.isFile }
            .filter { it.name.lowercase(Locale.ROOT).endsWith(".jar") }
            .filterNot { isReservedJarName(it.name) }
            .sortedWith(compareBy<File>({ it.name.lowercase(Locale.ROOT) }, { it.name }, { it.absolutePath }))
            .toList()
    }

    private fun buildLibrarySignature(
        context: Context,
        jarFiles: List<File>,
        normalizePath: (String?) -> String?,
    ): OptionalLibrarySignature {
        val index = RuntimePaths.optionalModIndexFile(context)
        return OptionalLibrarySignature(
            libraryPath = RuntimePaths.optionalModsLibraryDir(context).absolutePath,
            indexModified = index.lastModified(),
            indexLength = index.length(),
            jars = jarFiles.map { file ->
                OptionalJarSignature(
                    storagePath = normalizePath(file.absolutePath) ?: file.absolutePath,
                    lastModified = file.lastModified(),
                    length = file.length()
                )
            }
        )
    }

    private fun copyRuntimeEntries(entries: List<OptionalModMetadata>): List<OptionalModMetadata> {
        return entries.map { entry ->
            entry.copy(
                jarFile = File(entry.jarFile.absolutePath),
                dependencies = ArrayList(entry.dependencies)
            )
        }
    }

    private fun isReservedJarName(fileName: String): Boolean {
        val normalized = fileName.lowercase(Locale.ROOT)
        return normalized == "basemod.jar" ||
            normalized == "stslib.jar" ||
            normalized == "amethystruntimecompat.jar" ||
            normalized == "ramsaver.jar"
    }
}

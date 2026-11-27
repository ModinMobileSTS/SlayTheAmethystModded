package io.stamethyst.backend.mods

import android.content.Context
import io.stamethyst.backend.resources.RuntimeResourceProvider
import io.stamethyst.backend.workshop.WorkshopMetadataStore
import io.stamethyst.config.LauncherConfig
import io.stamethyst.config.RuntimePaths
import io.stamethyst.config.SpecialKeyInputMode
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.ArrayDeque
import java.util.ArrayList
import java.util.HashSet
import java.util.LinkedHashSet
import java.util.Locale

object ModManager {
    const val MOD_ID_BASEMOD = "basemod"
    const val MOD_ID_STSLIB = "stslib"
    const val MOD_ID_AMETHYST_RUNTIME_COMPAT = "amethystruntimecompat"
    const val MOD_ID_AMETHYST_FLOATING_TOOLS = "amethystfloatingtools"
    const val MOD_ID_RAM_SAVER = "ramsaver"
    const val MOD_ID_AMETHYST_FRAME_PROBE = "amethystframeprobe"
    const val OPTIONAL_MOD_PRIORITY_MIN = 0
    const val OPTIONAL_MOD_PRIORITY_MAX = 10
    private const val UNSET_OPTIONAL_MOD_PRIORITY_SORT_VALUE = OPTIONAL_MOD_PRIORITY_MAX + 1
    private val REQUIRED_MOD_IDS: Set<String> = HashSet(
        listOf(
            MOD_ID_BASEMOD,
            MOD_ID_STSLIB,
            MOD_ID_AMETHYST_RUNTIME_COMPAT,
            MOD_ID_AMETHYST_FLOATING_TOOLS,
            MOD_ID_RAM_SAVER,
            MOD_ID_AMETHYST_FRAME_PROBE
        )
    )

    class InstalledMod(
        @JvmField val modId: String,
        @JvmField val manifestModId: String,
        @JvmField val name: String,
        @JvmField val version: String,
        @JvmField val description: String,
        dependencies: List<String>?,
        @JvmField val jarFile: File,
        @JvmField val required: Boolean,
        @JvmField val installed: Boolean,
        @JvmField val enabled: Boolean,
        @JvmField val explicitPriority: Int?,
        @JvmField val effectivePriority: Int?
    ) {
        @JvmField
        val dependencies: List<String> = dependencies ?: ArrayList()
    }

    private data class OptionalModFileEntry(
        val storageKey: String,
        val jarFile: File,
        val normalizedModId: String,
        val rawModId: String,
        val name: String,
        val version: String,
        val description: String,
        val dependencies: List<String>,
        val launchModId: String,
        val launchValidationError: String
    )

    private data class OptionalInstalledModEntry(
        val storageKey: String,
        val modId: String,
        val manifestModId: String,
        val name: String,
        val version: String,
        val description: String,
        val dependencies: List<String>,
        val jarFile: File,
        val enabled: Boolean
    ) {
        fun toPriorityEntry(): OptionalModPriorityEntry {
            return OptionalModPriorityEntry(
                storageKey = storageKey,
                normalizedModId = normalizeModId(modId),
                normalizedManifestModId = normalizeModId(manifestModId),
                dependencies = dependencies
            )
        }
    }

    private data class OptionalModPriorityEntry(
        val storageKey: String,
        val normalizedModId: String,
        val normalizedManifestModId: String,
        val dependencies: List<String>
    )

    private data class PrioritySelectionState(
        val explicitByKey: Map<String, Int>,
        val effectiveByKey: Map<String, Int>
    )

    private data class OptionalModLaunchEntry(
        val storageKey: String,
        val jarFile: File,
        val normalizedModId: String,
        val normalizedManifestModId: String,
        val launchModId: String,
        val dependencies: List<String>,
        val originalIndex: Int
    ) {
        fun toPriorityEntry(): OptionalModPriorityEntry {
            return OptionalModPriorityEntry(
                storageKey = storageKey,
                normalizedModId = normalizedModId,
                normalizedManifestModId = normalizedManifestModId,
                dependencies = dependencies
            )
        }
    }

    class LaunchIdConflict(
        @JvmField val launchModId: String,
        jarFiles: List<File>
    ) {
        @JvmField
        val jarFiles: List<File> = ArrayList(jarFiles)
    }

    class LaunchModSnapshot(
        @JvmField val enabledLibraryFiles: List<File>,
        @JvmField val launchModFiles: List<File>,
        @JvmField val launchModIds: List<String>,
        @JvmField val enabledOptionalModIds: Set<String>,
        @JvmField val launchModFilesByModId: Map<String, File>
    )

    private data class RequiredLaunchModEntry(
        val normalizedModId: String,
        val launchModId: String,
        val jarFile: File
    )

    private data class OptionalLaunchSelection(
        val enabledLibraryFiles: List<File>,
        val enabledOptionalModIds: Set<String>,
        val launchEntries: List<OptionalModLaunchEntry>
    )

    @JvmStatic
    fun normalizeModId(modId: String?): String {
        if (modId == null) {
            return ""
        }
        val normalized = modId.trim().lowercase(Locale.ROOT)
        return normalized.ifEmpty { "" }
    }

    @JvmStatic
    fun isRequiredModId(modId: String): Boolean {
        return REQUIRED_MOD_IDS.contains(normalizeModId(modId))
    }

    @JvmStatic
    fun hasBundledRequiredModAsset(context: Context, modId: String): Boolean {
        val normalized = normalizeModId(modId)
        if (MOD_ID_BASEMOD == normalized) {
            return hasBundledAsset(context, "components/mods/BaseMod.jar")
        }
        if (MOD_ID_STSLIB == normalized) {
            return hasBundledAsset(context, "components/mods/StSLib.jar")
        }
        if (MOD_ID_AMETHYST_RUNTIME_COMPAT == normalized) {
            return hasBundledAsset(context, "components/mods/AmethystRuntimeCompat.jar")
        }
        if (MOD_ID_AMETHYST_FLOATING_TOOLS == normalized) {
            return hasBundledAsset(context, "components/mods/AmethystFloatingTools.jar")
        }
        if (MOD_ID_RAM_SAVER == normalized) {
            return hasBundledAsset(context, "components/mods/RamSaver.jar")
        }
        if (MOD_ID_AMETHYST_FRAME_PROBE == normalized) {
            return hasBundledAsset(context, "components/mods/AmethystFrameProbe.jar")
        }
        return false
    }

    @JvmStatic
    fun resolveStorageFileForModId(context: Context, modId: String): File {
        val normalized = normalizeModId(modId)
        if (MOD_ID_BASEMOD == normalized) {
            return RuntimePaths.importedBaseModJar(context)
        }
        if (MOD_ID_STSLIB == normalized) {
            return RuntimePaths.importedStsLibJar(context)
        }
        if (MOD_ID_AMETHYST_RUNTIME_COMPAT == normalized) {
            return RuntimePaths.importedAmethystRuntimeCompatJar(context)
        }
        if (MOD_ID_AMETHYST_FLOATING_TOOLS == normalized) {
            return RuntimePaths.importedAmethystFloatingToolsJar(context)
        }
        if (MOD_ID_RAM_SAVER == normalized) {
            return RuntimePaths.importedRamSaverJar(context)
        }
        if (MOD_ID_AMETHYST_FRAME_PROBE == normalized) {
            return RuntimePaths.importedAmethystFrameProbeJar(context)
        }
        OptionalModStorageCoordinator.ensureOptionalModLibraryReady(context)
        return File(RuntimePaths.optionalModsLibraryDir(context), "${sanitizeFileName(normalized)}.jar")
    }

    @JvmStatic
    fun resolveStorageFileForImportedMod(context: Context, requestedFileName: String?): File {
        OptionalModStorageCoordinator.ensureOptionalModLibraryReady(context)
        val modsDir = RuntimePaths.optionalModsLibraryDir(context)
        val preferredName = sanitizeImportedJarFileName(requestedFileName)
        return buildUniqueImportTarget(modsDir, preferredName)
    }

    @JvmStatic
    @Throws(IOException::class)
    fun removeExistingOptionalModsForImport(
        context: Context,
        normalizedModId: String,
        launchModId: String?,
        excludedPath: String? = null,
        restrictToPaths: Set<String>? = null,
    ) {
        OptionalModStorageCoordinator.ensureOptionalModLibraryReady(context)
        val targetNormalizedModId = normalizeModId(normalizedModId)
        val targetLaunchModId = launchModId?.trim().orEmpty()
        val excludedAbsolutePath = excludedPath?.trim().orEmpty()
        if (targetNormalizedModId.isEmpty() && targetLaunchModId.isEmpty()) {
            return
        }

        val rawSelection = readEnabledOptionalModKeysSafely(context)
        val rawPriorities = readOptionalModPriorityMapSafely(context)
        val successor = excludedAbsolutePath.takeIf { it.isNotEmpty() && File(it).isFile }?.let {
            resolveOptionalStorageKey(File(it))
        }
        val replacedMissingKeys = LinkedHashSet<String>()
        if (restrictToPaths != null && successor != null) {
            val normalizePath = RuntimePaths.legacyStsPathNormalizer(context)
            restrictToPaths.forEach { rawPath ->
                val normalizedOld = normalizePath(rawPath)?.trim().orEmpty().ifEmpty { rawPath.trim() }
                if (normalizedOld.isNotEmpty() && normalizedOld != successor && !File(normalizedOld).exists()) {
                    replacedMissingKeys.add(normalizedOld)
                    ModSelectionReplacementStore(context).record(normalizedOld, successor)
                }
            }
        }
        val optionalModFiles = findOptionalModFiles(context)
        val normalizedSelection = normalizeEnabledOptionalSelection(context, rawSelection, optionalModFiles)
        val priorities = normalizeOptionalModPrioritySelection(context, rawPriorities, optionalModFiles)
        var priorityChanged = false
        var selectionChanged = rawSelection != normalizedSelection
        var deletedAny = false

        if (replacedMissingKeys.isNotEmpty() && successor != null) {
            val normalizePath = RuntimePaths.legacyStsPathNormalizer(context)
            val normalizedRawPriorities = LinkedHashMap<String, Int>()
            rawPriorities.forEach { (rawKey, priority) ->
                val trimmed = rawKey.trim()
                val key = if (looksLikePathToken(trimmed)) normalizePath(trimmed).orEmpty() else trimmed
                if (key.isNotEmpty()) {
                    normalizedRawPriorities[key] = priority
                }
            }
            replacedMissingKeys.forEach { oldKey ->
                normalizedRawPriorities[oldKey]?.let { previous ->
                    if (priorities.putIfAbsent(successor, previous) == null) {
                        priorityChanged = true
                    }
                }
                OptionalModMetadataIndex.invalidate(context, File(oldKey))
                runCatching {
                    ImportedModPatchRegistry.remove(context, oldKey)
                }
            }
        }

        listJarFilesInOptionalModLibrary(context).forEach { file ->
            if (restrictToPaths != null && file.absolutePath !in restrictToPaths) return@forEach
            if (excludedAbsolutePath.isNotEmpty() && file.absolutePath == excludedAbsolutePath) {
                return@forEach
            }
            if (isReservedJarName(file.name)) {
                return@forEach
            }
            if (!shouldReplaceImportedModFile(file, targetNormalizedModId, targetLaunchModId)) {
                return@forEach
            }
            val storageKey = resolveOptionalStorageKey(file)
            // Publish the handoff before deletion so a concurrent launcher scan cannot prune
            // the old selection in the gap. Live keys always take precedence over aliases.
            successor?.let { ModSelectionReplacementStore(context).record(storageKey, it) }
            if (!InstalledModPackages.deleteJarOrPackage(context, file)) {
                throw IOException("Failed to delete mod file: ${file.absolutePath}")
            }
            if (normalizedSelection.remove(storageKey)) {
                // Imports commit to a new, unique path before removing the old jar. Carry the
                // selection to that replacement instead of silently disabling an updated mod.
                successor?.let {
                    normalizedSelection.add(it)
                }
                selectionChanged = true
            }
            priorities.remove(storageKey)?.let { previous ->
                successor?.let { priorities.putIfAbsent(it, previous) }
                priorityChanged = true
            }
            runCatching {
                ImportedModPatchRegistry.remove(context, storageKey)
            }
            deletedAny = true
        }

        if (deletedAny || selectionChanged) {
            writeEnabledOptionalModKeys(context, normalizedSelection)
        }
        if (priorityChanged) writeOptionalModPriorityMap(context, priorities)
    }

    @JvmStatic
    fun findModsDirLaunchIdConflicts(context: Context, launchModIds: Collection<String>): List<LaunchIdConflict> {
        val requestedIds: MutableSet<String> = LinkedHashSet()
        launchModIds.forEach { launchModId ->
            val value = launchModId.trim()
            if (value.isNotEmpty()) {
                requestedIds.add(value)
            }
        }
        if (requestedIds.isEmpty()) {
            return emptyList()
        }

        val filesByLaunchId: MutableMap<String, MutableList<File>> = LinkedHashMap()
        val launchFiles = try {
            listMtsLaunchModFiles(context)
        } catch (_: Throwable) {
            emptyList()
        }
        launchFiles.forEach { file ->
            val launchModId = try {
                MtsLaunchManifestValidator.resolveLaunchModId(file).trim()
            } catch (_: Throwable) {
                return@forEach
            }
            if (launchModId.isEmpty() || !requestedIds.contains(launchModId)) {
                return@forEach
            }
            filesByLaunchId.getOrPut(launchModId) { ArrayList() }.add(file)
        }

        val conflicts = ArrayList<LaunchIdConflict>()
        requestedIds.forEach { launchModId ->
            val files = filesByLaunchId[launchModId] ?: return@forEach
            if (files.size <= 1) {
                return@forEach
            }
            conflicts.add(
                LaunchIdConflict(
                    launchModId = launchModId,
                    jarFiles = files.sortedWith(compareBy<File>({ it.name.lowercase(Locale.ROOT) }, { it.name }, { it.absolutePath }))
                )
            )
        }
        return conflicts
    }

    @JvmStatic
    fun listEnabledOptionalModIds(context: Context): Set<String> {
        val optionalModFiles = findOptionalModFiles(context)
        if (optionalModFiles.isEmpty()) {
            return emptySet()
        }

        val rawSelection = readEnabledOptionalModKeysSafely(context)
        val normalizedSelection = normalizeEnabledOptionalSelection(context, rawSelection, optionalModFiles)
        maybePersistSelectionNormalization(context, rawSelection, normalizedSelection)

        val result: MutableSet<String> = LinkedHashSet()
        optionalModFiles.forEach { entry ->
            if (normalizedSelection.contains(entry.storageKey)) {
                result.add(entry.normalizedModId)
            }
        }
        return result
    }

    @JvmStatic
    @Throws(IOException::class)
    fun setOptionalModEnabled(context: Context, modKeyOrId: String, enabled: Boolean) {
        val optionalModFiles = findOptionalModFiles(context)
        if (optionalModFiles.isEmpty()) {
            return
        }
        val targetKey = resolveSelectionKey(context, modKeyOrId, optionalModFiles) ?: return

        val rawSelection = readEnabledOptionalModKeys(context)
        val normalizedSelection = normalizeEnabledOptionalSelection(context, rawSelection, optionalModFiles)
        val changed = if (enabled) {
            normalizedSelection.add(targetKey)
        } else {
            normalizedSelection.remove(targetKey)
        }
        if (changed || rawSelection != normalizedSelection) {
            writeEnabledOptionalModKeys(context, normalizedSelection)
        }
    }

    @JvmStatic
    @Throws(IOException::class)
    fun replaceEnabledOptionalModIds(context: Context, modKeysOrIds: Collection<String>) {
        val optionalModFiles = findOptionalModFiles(context)
        val selected = normalizeEnabledOptionalSelection(context, modKeysOrIds, optionalModFiles)
        writeEnabledOptionalModKeys(context, selected)
    }

    @JvmStatic
    @Throws(IOException::class)
    fun setOptionalModPriority(context: Context, modKeyOrId: String, priority: Int?) {
        val optionalModFiles = findOptionalModFiles(context)
        if (optionalModFiles.isEmpty()) {
            return
        }
        val targetKey = resolveSelectionKey(context, modKeyOrId, optionalModFiles) ?: return

        val normalizedPriority = normalizeOptionalModPriority(priority)
        val rawSelection = readOptionalModPriorityMap(context)
        val normalizedSelection = normalizeOptionalModPrioritySelection(context, rawSelection, optionalModFiles)
        val changed = if (normalizedPriority != null) {
            val previous = normalizedSelection.put(targetKey, normalizedPriority)
            previous != normalizedPriority
        } else {
            normalizedSelection.remove(targetKey) != null
        }
        if (changed || rawSelection != normalizedSelection) {
            writeOptionalModPriorityMap(context, normalizedSelection)
        }
    }

    @JvmStatic
    @Throws(IOException::class)
    fun deleteOptionalMod(context: Context, modKeyOrId: String): Boolean {
        val optionalModFiles = findOptionalModFiles(context)
        val targetKey = resolveSelectionKey(context, modKeyOrId, optionalModFiles) ?: return false
        return deleteOptionalModByStoragePath(context, targetKey)
    }

    @JvmStatic
    @Throws(IOException::class)
    fun deleteOptionalModByStoragePath(context: Context, storagePath: String): Boolean {
        OptionalModStorageCoordinator.ensureOptionalModLibraryReady(context)
        val normalizedPath = normalizeSelectionToken(context, storagePath)
        if (!looksLikePathToken(normalizedPath)) {
            return false
        }
        val target = File(normalizedPath)
        if (!target.isFile || isReservedJarName(target.name)) {
            return false
        }
        val expectedDirPath = RuntimePaths.optionalModsLibraryDir(context).absolutePath
        if (target.parentFile?.absolutePath != expectedDirPath && !InstalledModPackages.containsJar(context, target)) {
            return false
        }

        val optionalModFiles = findOptionalModFiles(context)
        val storageKey = resolveOptionalStorageKey(target)

        val rawSelection = readEnabledOptionalModKeysSafely(context)
        val normalizedSelection = normalizeEnabledOptionalSelection(context, rawSelection, optionalModFiles)
        val removedFromSelection = normalizedSelection.remove(storageKey)
        if (removedFromSelection || rawSelection != normalizedSelection) {
            writeEnabledOptionalModKeys(context, normalizedSelection)
        }

        if (!InstalledModPackages.deleteJarOrPackage(context, target)) {
            throw IOException("Failed to delete mod file: ${target.absolutePath}")
        }
        runCatching {
            ImportedModPatchRegistry.remove(context, storageKey)
        }
        return true
    }

    @JvmStatic
    @Throws(IOException::class)
    fun renameOptionalModByStoragePath(
        context: Context,
        storagePath: String,
        requestedFileName: String
    ): File {
        OptionalModStorageCoordinator.ensureOptionalModLibraryReady(context)
        val normalizedPath = normalizeSelectionToken(context, storagePath)
        if (!looksLikePathToken(normalizedPath)) {
            throw IOException("Invalid mod storage path: $storagePath")
        }

        val libraryDir = RuntimePaths.optionalModsLibraryDir(context)
        var source = File(normalizedPath)
        val pkg = InstalledModPackages.owning(context, source)
        val inPackage = pkg != null
        if (
            !inPackage &&
            source.parentFile?.absolutePath != libraryDir.absolutePath &&
            !isReservedJarName(source.name)
        ) {
            val libraryCandidate = File(libraryDir, source.name)
            if (libraryCandidate.isFile) {
                source = libraryCandidate
            }
        }
        if (!source.isFile || isReservedJarName(source.name)) {
            throw IOException("Mod file missing: ${source.absolutePath}")
        }
        val expectedDirPath = libraryDir.absolutePath
        if (source.parentFile?.absolutePath != expectedDirPath && !inPackage) {
            throw IOException("Only optional library mods can be renamed: ${source.absolutePath}")
        }

        val targetName = sanitizeImportedJarFileName(requestedFileName)
        if (isReservedJarName(targetName)) {
            throw IOException("Reserved mod file name: $targetName")
        }
        val target = File(source.parentFile, targetName)
        if (source.absolutePath == target.absolutePath) {
            return source
        }
        if (target.exists()) {
            throw IOException("Target already exists: ${target.absolutePath}")
        }

        val optionalModFiles = findOptionalModFiles(context)
        val sourceKey = resolveSelectionKey(context, source.absolutePath, optionalModFiles)
            ?: resolveOptionalStorageKey(source)
        val targetKey = resolveOptionalStorageKey(target)
        val enabled = normalizeEnabledOptionalSelection(context, readEnabledOptionalModKeysSafely(context), optionalModFiles)
        val priorities = normalizeOptionalModPrioritySelection(context, readOptionalModPriorityMapSafely(context), optionalModFiles)
        try {
            moveFileReplacing(source, target)
            if (pkg != null) InstalledModPackages.renameJar(pkg, source, target)
        } catch (error: IOException) {
            if (!source.exists() && target.isFile) runCatching { moveFileReplacing(target, source) }
            throw error
        }

        ModSelectionReplacementStore(context).record(sourceKey, targetKey)
        runCatching {
            WorkshopMetadataStore(context).rebindLocalJarPaths(
                oldLocalJarPaths = listOf(sourceKey, source.absolutePath),
                newLocalJarPath = targetKey,
            )
        }
        if (enabled.remove(sourceKey)) writeEnabledOptionalModKeys(context, enabled.apply { add(targetKey) })
        priorities.remove(sourceKey)?.let {
            priorities[targetKey] = it
            writeOptionalModPriorityMap(context, priorities)
        }
        runCatching {
            ImportedModPatchRegistry.rename(context, sourceKey, targetKey)
        }
        return target
    }

    @JvmStatic
    fun listInstalledMods(context: Context): List<InstalledMod> = LegacyModLibraryMigration.withStableStorage(context) {
        val result = ArrayList<InstalledMod>()
        result.add(
            buildRequiredEntry(
                context,
                MOD_ID_BASEMOD,
                "BaseMod",
                RuntimePaths.importedBaseModJar(context)
            )
        )
        result.add(
            buildRequiredEntry(
                context,
                MOD_ID_STSLIB,
                "StSLib",
                RuntimePaths.importedStsLibJar(context)
            )
        )
        result.add(
            buildRequiredEntry(
                context,
                MOD_ID_AMETHYST_RUNTIME_COMPAT,
                "Amethyst Runtime Compat",
                RuntimePaths.importedAmethystRuntimeCompatJar(context)
            )
        )
        result.add(
            buildRequiredEntry(
                context,
                MOD_ID_AMETHYST_FLOATING_TOOLS,
                "Amethyst Floating Tools",
                RuntimePaths.importedAmethystFloatingToolsJar(context)
            )
        )
        result.add(
            buildRequiredEntry(
                context,
                MOD_ID_RAM_SAVER,
                "Ram Saver",
                RuntimePaths.importedRamSaverJar(context)
            )
        )
        result.add(
            buildRequiredEntry(
                context,
                MOD_ID_AMETHYST_FRAME_PROBE,
                "Amethyst Frame Probe",
                RuntimePaths.importedAmethystFrameProbeJar(context)
            )
        )

        val optionalModFiles = findOptionalModFiles(context)
        val rawSelection = readEnabledOptionalModKeysSafely(context)
        val enabledSelection = normalizeEnabledOptionalSelection(context, rawSelection, optionalModFiles)
        maybePersistSelectionNormalization(context, rawSelection, enabledSelection)
        val rawPrioritySelection = readOptionalModPriorityMapSafely(context)
        val explicitPrioritySelection = normalizeOptionalModPrioritySelection(context, rawPrioritySelection, optionalModFiles)
        maybePersistOptionalPriorityNormalization(context, rawPrioritySelection, explicitPrioritySelection)
        val optionalEntries = ArrayList<OptionalInstalledModEntry>()

        for (entry in optionalModFiles) {
            optionalEntries.add(
                OptionalInstalledModEntry(
                    storageKey = entry.storageKey,
                    modId = entry.normalizedModId,
                    manifestModId = entry.rawModId,
                    name = entry.name,
                    version = entry.version,
                    description = entry.description,
                    dependencies = ArrayList(entry.dependencies),
                    jarFile = entry.jarFile,
                    enabled = enabledSelection.contains(entry.storageKey)
                )
            )
        }
        val priorityState = resolvePrioritySelectionState(
            entries = optionalEntries.map { it.toPriorityEntry() },
            explicitSelection = explicitPrioritySelection
        )
        optionalEntries.forEach { entry ->
            result.add(
                InstalledMod(
                    entry.modId,
                    entry.manifestModId,
                    entry.name,
                    entry.version,
                    entry.description,
                    entry.dependencies,
                    entry.jarFile,
                    false,
                    true,
                    entry.enabled,
                    priorityState.explicitByKey[entry.storageKey],
                    priorityState.effectiveByKey[entry.storageKey]
                )
            )
        }
        result
    }

    @JvmStatic
    @JvmOverloads
    @Throws(IOException::class)
    fun buildLaunchModSnapshot(
        context: Context,
        performanceDeepDiagnosticsOverride: Boolean? = null
    ): LaunchModSnapshot = LegacyModLibraryMigration.withStableStorage(context) {
        val requiredEntries = ArrayList<RequiredLaunchModEntry>()
        requiredEntries.add(
            resolveRequiredLaunchModEntry(
                RuntimePaths.importedBaseModJar(context),
                MOD_ID_BASEMOD,
                "BaseMod.jar"
            )
        )
        requiredEntries.add(
            resolveRequiredLaunchModEntry(
                RuntimePaths.importedStsLibJar(context),
                MOD_ID_STSLIB,
                "StSLib.jar"
            )
        )
        requiredEntries.add(
            resolveRequiredLaunchModEntry(
                RuntimePaths.importedAmethystRuntimeCompatJar(context),
                MOD_ID_AMETHYST_RUNTIME_COMPAT,
                "AmethystRuntimeCompat.jar"
            )
        )
        if (LauncherConfig.readSpecialKeyInputMode(context) == SpecialKeyInputMode.BUILT_IN_MOD) {
            requiredEntries.add(
                resolveRequiredLaunchModEntry(
                    RuntimePaths.importedAmethystFloatingToolsJar(context),
                    MOD_ID_AMETHYST_FLOATING_TOOLS,
                    "AmethystFloatingTools.jar"
                )
            )
        }
        if (LauncherConfig.isRamSaverEnabled(context)) {
            requiredEntries.add(
                resolveRequiredLaunchModEntry(
                    RuntimePaths.importedRamSaverJar(context),
                    MOD_ID_RAM_SAVER,
                    "RamSaver.jar"
                )
            )
        }
        // Frame Probe is only launched when deep performance diagnostics is active.
        // Its SpireInitializer is inert without the frame ring, so keeping it out of the
        // launch list avoids loading the mod, installing its hooks, and subscribing to
        // render/update callbacks on every normal launch.
        if (isFrameProbeEnabled(context, performanceDeepDiagnosticsOverride)) {
            requiredEntries.add(
                resolveRequiredLaunchModEntry(
                    RuntimePaths.importedAmethystFrameProbeJar(context),
                    MOD_ID_AMETHYST_FRAME_PROBE,
                    "AmethystFrameProbe.jar"
                )
            )
        }

        val optionalSelection = resolveOptionalLaunchSelection(context)
        val launchModFiles = ArrayList<File>()
        val launchModIds = ArrayList<String>()
        val filesByModId = LinkedHashMap<String, File>()
        val enabledOptionalModIds = LinkedHashSet(optionalSelection.enabledOptionalModIds)
        val enabledParentModIds = LinkedHashSet<String>()
        requiredEntries.forEach { entry ->
            launchModFiles.add(entry.jarFile)
            launchModIds.add(entry.launchModId)
            filesByModId.putIfAbsent(entry.normalizedModId, entry.jarFile)
            enabledParentModIds.add(entry.normalizedModId)
        }
        optionalSelection.launchEntries.forEach { entry ->
            launchModFiles.add(entry.jarFile)
            launchModIds.add(entry.launchModId)
            filesByModId.putIfAbsent(entry.normalizedModId, entry.jarFile)
            if (entry.normalizedManifestModId.isNotEmpty()) {
                filesByModId.putIfAbsent(entry.normalizedManifestModId, entry.jarFile)
            }
            val normalizedLaunchModId = normalizeModId(entry.launchModId)
            if (normalizedLaunchModId.isNotEmpty()) {
                filesByModId.putIfAbsent(normalizedLaunchModId, entry.jarFile)
            }
            if (entry.normalizedModId.isNotEmpty()) {
                enabledParentModIds.add(entry.normalizedModId)
            }
            if (entry.normalizedManifestModId.isNotEmpty()) {
                enabledParentModIds.add(entry.normalizedManifestModId)
            }
        }
        // AI patch mods are loaded from agent_mods/ directly; a patch only launches while its
        // parent mod is enabled, otherwise ModTheSpire would fail its dependency check.
        AgentPatchModManager.listEnabledForLaunch(context, enabledParentModIds).forEach { patch ->
            launchModFiles.add(patch.jarFile)
            launchModIds.add(patch.patchModId)
            filesByModId.putIfAbsent(patch.patchModId, patch.jarFile)
            enabledOptionalModIds.add(patch.patchModId)
        }
        LaunchModSnapshot(
            enabledLibraryFiles = ArrayList(optionalSelection.enabledLibraryFiles),
            launchModFiles = ArrayList(launchModFiles),
            launchModIds = ArrayList(launchModIds),
            enabledOptionalModIds = enabledOptionalModIds,
            launchModFilesByModId = LinkedHashMap(filesByModId)
        )
    }

    @JvmStatic
    fun listEnabledOptionalModFiles(context: Context): List<File> {
        val optionalModFiles = findOptionalModFiles(context)
        if (optionalModFiles.isEmpty()) {
            return emptyList()
        }

        val rawSelection = readEnabledOptionalModKeysSafely(context)
        val enabledSelection = normalizeEnabledOptionalSelection(context, rawSelection, optionalModFiles)
        maybePersistSelectionNormalization(context, rawSelection, enabledSelection)
        return optionalModFiles
            .asSequence()
            .filter { enabledSelection.contains(it.storageKey) }
            .map { it.jarFile }
            .toList()
    }

    @JvmStatic
    fun isRamSaverEnabled(context: Context): Boolean {
        if (!LauncherConfig.isRamSaverEnabled(context)) {
            return false
        }
        if (RuntimePaths.importedRamSaverJar(context).isFile ||
            hasBundledRequiredModAsset(context, MOD_ID_RAM_SAVER)
        ) {
            return true
        }
        val optionalModFiles = findOptionalModFiles(context)
        if (optionalModFiles.isEmpty()) {
            return false
        }

        val rawSelection = readEnabledOptionalModKeysSafely(context)
        val enabledSelection = normalizeEnabledOptionalSelection(context, rawSelection, optionalModFiles)
        maybePersistSelectionNormalization(context, rawSelection, enabledSelection)
        return optionalModFiles.any { entry ->
            enabledSelection.contains(entry.storageKey) && isRamSaverOptionalMod(entry)
        }
    }

    /**
     * True when the Amethyst Frame Probe mod should be loaded into the MTS launch.
     *
     * This mirrors the exact condition in [io.stamethyst.backend.launch.StsLaunchSpec.buildArgs]
     * that sets `-Damethyst.gdx.frame_ring=true`: use the current launch's diagnostics
     * override when present, otherwise the persisted preference. Frame capture does not
     * require the optional Arthas resource pack (only Arthas analysis does).
     * Without diagnostics the mod remains unloaded on normal launches.
     */
    @JvmStatic
    fun isFrameProbeEnabled(
        context: Context,
        performanceDeepDiagnosticsOverride: Boolean? = null
    ): Boolean {
        return performanceDeepDiagnosticsOverride
            ?: LauncherConfig.isGamePerformanceDeepDiagnosticsEnabled(context)
    }

    @JvmStatic
    @Throws(IOException::class)
    fun listMtsLaunchModFiles(context: Context): List<File> {
        val launchModFiles = ArrayList<File>()
        val enabledParentModIds = LinkedHashSet<String>()
        enabledParentModIds.add(MOD_ID_BASEMOD)
        launchModFiles.add(
            resolveRequiredLaunchModFile(
                RuntimePaths.importedBaseModJar(context),
                "BaseMod.jar"
            )
        )
        enabledParentModIds.add(MOD_ID_STSLIB)
        launchModFiles.add(
            resolveRequiredLaunchModFile(
                RuntimePaths.importedStsLibJar(context),
                "StSLib.jar"
            )
        )
        enabledParentModIds.add(MOD_ID_AMETHYST_RUNTIME_COMPAT)
        launchModFiles.add(
            resolveRequiredLaunchModFile(
                RuntimePaths.importedAmethystRuntimeCompatJar(context),
                "AmethystRuntimeCompat.jar"
            )
        )
        if (LauncherConfig.readSpecialKeyInputMode(context) == SpecialKeyInputMode.BUILT_IN_MOD) {
            enabledParentModIds.add(MOD_ID_AMETHYST_FLOATING_TOOLS)
            launchModFiles.add(
                resolveRequiredLaunchModFile(
                    RuntimePaths.importedAmethystFloatingToolsJar(context),
                    "AmethystFloatingTools.jar"
                )
            )
        }
        if (LauncherConfig.isRamSaverEnabled(context)) {
            enabledParentModIds.add(MOD_ID_RAM_SAVER)
            launchModFiles.add(
                resolveRequiredLaunchModFile(
                    RuntimePaths.importedRamSaverJar(context),
                    "RamSaver.jar"
                )
            )
        }
        if (isFrameProbeEnabled(context)) {
            enabledParentModIds.add(MOD_ID_AMETHYST_FRAME_PROBE)
            launchModFiles.add(
                resolveRequiredLaunchModFile(
                    RuntimePaths.importedAmethystFrameProbeJar(context),
                    "AmethystFrameProbe.jar"
                )
            )
        }
        resolveOptionalLaunchSelection(context).launchEntries.forEach { entry ->
            launchModFiles.add(entry.jarFile)
            if (entry.normalizedModId.isNotEmpty()) {
                enabledParentModIds.add(entry.normalizedModId)
            }
            if (entry.normalizedManifestModId.isNotEmpty()) {
                enabledParentModIds.add(entry.normalizedManifestModId)
            }
        }
        AgentPatchModManager.listEnabledForLaunch(context, enabledParentModIds).forEach { patch ->
            launchModFiles.add(patch.jarFile)
        }
        return launchModFiles
    }

    @JvmStatic
    @JvmOverloads
    @Throws(IOException::class)
    fun resolveLaunchModIds(
        context: Context,
        performanceDeepDiagnosticsOverride: Boolean? = null
    ): List<String> {
        return buildLaunchModSnapshot(context, performanceDeepDiagnosticsOverride).launchModIds
    }

    private fun buildRequiredEntry(
        context: Context,
        expectedModId: String,
        label: String,
        jarFile: File
    ): InstalledMod {
        var installed = false
        var manifestModId = expectedModId
        var name = label
        var version = ""
        var description = ""
        var dependencies: List<String> = ArrayList()
        if (jarFile.isFile) {
            try {
                val manifest = ModJarSupport.readModManifest(jarFile)
                installed = expectedModId == manifest.normalizedModId
                if (installed) {
                    manifestModId = defaultIfBlank(manifest.modId, expectedModId)
                    name = defaultIfBlank(manifest.name, label)
                    version = trimToEmpty(manifest.version)
                    description = trimToEmpty(manifest.description)
                    dependencies = ArrayList(manifest.dependencies)
                }
            } catch (_: Throwable) {
                installed = false
            }
        }
        val bundled = hasBundledRequiredModAsset(context, expectedModId)
        val available = installed || bundled
        val enabled = when (expectedModId) {
            MOD_ID_RAM_SAVER ->
                available && LauncherConfig.isRamSaverEnabled(context)
            MOD_ID_AMETHYST_FRAME_PROBE ->
                available && isFrameProbeEnabled(context)
            MOD_ID_AMETHYST_FLOATING_TOOLS ->
                available && LauncherConfig.readSpecialKeyInputMode(context) == SpecialKeyInputMode.BUILT_IN_MOD
            else ->
                available
        }
        return InstalledMod(
            expectedModId,
            manifestModId,
            name,
            version,
            description,
            dependencies,
            jarFile,
            true,
            available,
            enabled,
            null,
            null
        )
    }

    private fun hasBundledAsset(context: Context, assetPath: String): Boolean {
        return try {
            RuntimeResourceProvider(context).exists(assetPath)
        } catch (_: Throwable) {
            false
        }
    }

    @Throws(IOException::class)
    private fun resolveRequiredLaunchModFile(
        jarFile: File,
        label: String
    ): File {
        if (!jarFile.isFile) {
            throw IOException("$label not found")
        }
        return jarFile
    }

    @Throws(IOException::class)
    private fun resolveRequiredLaunchModId(
        jarFile: File,
        expectedModId: String,
        label: String
    ): String {
        if (!jarFile.isFile) {
            throw IOException("$label not found")
        }
        val raw = resolveRawModId(jarFile)
        val normalized = normalizeModId(raw)
        if (expectedModId != normalized) {
            throw IOException("$label has unexpected modid: $raw")
        }
        return raw
    }

    @Throws(IOException::class)
    private fun resolveRequiredLaunchModEntry(
        jarFile: File,
        expectedModId: String,
        label: String
    ): RequiredLaunchModEntry {
        if (!jarFile.isFile) {
            throw IOException("$label not found")
        }
        val raw = resolveRawModId(jarFile)
        val normalized = normalizeModId(raw)
        if (expectedModId != normalized) {
            throw IOException("$label has unexpected modid: $raw")
        }
        return RequiredLaunchModEntry(
            normalizedModId = expectedModId,
            launchModId = raw,
            jarFile = jarFile
        )
    }

    @Throws(IOException::class)
    private fun resolveOptionalLaunchSelection(context: Context): OptionalLaunchSelection {
        val optionalModFiles = findOptionalModFiles(context)
        val rawSelection = readEnabledOptionalModKeys(context)
        val enabledSelection = normalizeEnabledOptionalSelection(context, rawSelection, optionalModFiles)
        maybePersistSelectionNormalization(context, rawSelection, enabledSelection)
        val rawPrioritySelection = readOptionalModPriorityMapSafely(context)
        val explicitPrioritySelection = normalizeOptionalModPrioritySelection(context, rawPrioritySelection, optionalModFiles)
        maybePersistOptionalPriorityNormalization(context, rawPrioritySelection, explicitPrioritySelection)

        val enabledLibraryFiles = ArrayList<File>()
        val enabledOptionalModIds: MutableSet<String> = LinkedHashSet()
        val enabledOptionalEntries = ArrayList<OptionalModLaunchEntry>()
        optionalModFiles.forEachIndexed { index, entry ->
            if (!enabledSelection.contains(entry.storageKey)) {
                return@forEachIndexed
            }
            enabledLibraryFiles.add(entry.jarFile)
            enabledOptionalModIds.add(entry.normalizedModId)
            if (isRamSaverOptionalMod(entry)) {
                return@forEachIndexed
            }
            val launchError = entry.launchValidationError.trim()
            if (launchError.isNotEmpty()) {
                throw IOException(launchError)
            }
            val launchModId = entry.launchModId.trim()
            if (launchModId.isNotEmpty()) {
                enabledOptionalEntries.add(
                    OptionalModLaunchEntry(
                        storageKey = entry.storageKey,
                        jarFile = entry.jarFile,
                        normalizedModId = entry.normalizedModId,
                        normalizedManifestModId = normalizeModId(entry.rawModId),
                        launchModId = launchModId,
                        dependencies = ArrayList(entry.dependencies),
                        originalIndex = index
                    )
                )
            }
        }
        val priorityState = resolvePrioritySelectionState(
            entries = enabledOptionalEntries.map { it.toPriorityEntry() },
            explicitSelection = explicitPrioritySelection
        )
        return OptionalLaunchSelection(
            enabledLibraryFiles = enabledLibraryFiles,
            enabledOptionalModIds = enabledOptionalModIds,
            launchEntries = sortLaunchEntries(
                entries = enabledOptionalEntries,
                effectivePriorityByKey = priorityState.effectiveByKey
            )
        )
    }

    private fun findOptionalModFiles(context: Context): List<OptionalModFileEntry> {
        return OptionalModMetadataIndex.listOptionalMods(context).map { metadata ->
            OptionalModFileEntry(
                storageKey = metadata.storagePath,
                jarFile = metadata.jarFile,
                normalizedModId = metadata.normalizedModId,
                rawModId = metadata.rawModId,
                name = metadata.name,
                version = metadata.version,
                description = metadata.description,
                dependencies = ArrayList(metadata.dependencies),
                launchModId = metadata.launchModId,
                launchValidationError = metadata.launchValidationError
            )
        }
    }

    private fun isRamSaverOptionalMod(entry: OptionalModFileEntry): Boolean {
        return normalizeModId(entry.normalizedModId) == MOD_ID_RAM_SAVER ||
            normalizeModId(entry.rawModId) == MOD_ID_RAM_SAVER ||
            entry.launchModId.trim().equals(MOD_ID_RAM_SAVER, ignoreCase = true) ||
            looksLikeRamSaverName(entry.name) ||
            looksLikeRamSaverName(entry.jarFile.name)
    }

    private fun looksLikeRamSaverName(value: String?): Boolean {
        val normalized = value
            .orEmpty()
            .trim()
            .lowercase(Locale.ROOT)
            .removeSuffix(".jar")
            .replace(" ", "")
            .replace("_", "")
            .replace("-", "")
        return normalized == "ramsaver"
    }

    private fun isReservedJarName(fileName: String): Boolean {
        val normalized = fileName.lowercase(Locale.ROOT)
        return "basemod.jar" == normalized ||
            "stslib.jar" == normalized ||
            "amethystruntimecompat.jar" == normalized ||
            "ramsaver.jar" == normalized
    }

    private fun listJarFilesInOptionalModLibrary(context: Context): List<File> {
        OptionalModStorageCoordinator.ensureOptionalModLibraryReady(context)
        val modsDir = RuntimePaths.optionalModsLibraryDir(context)
        val files = modsDir.listFiles().orEmpty().asList() + InstalledModPackages.list(context).flatMap { it.jars }
        return files
            .asSequence()
            .filter { it.isFile }
            .filter { it.name.lowercase(Locale.ROOT).endsWith(".jar") }
            .sortedWith(compareBy<File>({ it.name.lowercase(Locale.ROOT) }, { it.name }, { it.absolutePath }))
            .toList()
    }

    private fun readEnabledOptionalModKeysSafely(context: Context): MutableSet<String> {
        return try {
            readEnabledOptionalModKeys(context)
        } catch (_: Throwable) {
            LinkedHashSet()
        }
    }

    private fun readOptionalModPriorityMapSafely(context: Context): MutableMap<String, Int> {
        return try {
            readOptionalModPriorityMap(context)
        } catch (_: Throwable) {
            LinkedHashMap()
        }
    }

    @Throws(IOException::class)
    private fun readEnabledOptionalModKeys(context: Context): MutableSet<String> {
        val keys: MutableSet<String> = LinkedHashSet()
        val config = RuntimePaths.enabledModsConfig(context)
        if (!config.isFile) {
            return keys
        }
        FileInputStream(config).use { input ->
            InputStreamReader(input, StandardCharsets.UTF_8).use { reader ->
                BufferedReader(reader).use { buffered ->
                    while (true) {
                        val line = buffered.readLine() ?: break
                        val token = line.trim()
                        if (token.isNotEmpty()) {
                            keys.add(token)
                        }
                    }
                }
            }
        }
        return keys
    }

    @Throws(IOException::class)
    private fun writeEnabledOptionalModKeys(context: Context, modKeys: Set<String>) {
        val config = RuntimePaths.enabledModsConfig(context)
        val parent = config.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw IOException("Failed to create directory: ${parent.absolutePath}")
        }
        FileOutputStream(config, false).use { output ->
            OutputStreamWriter(output, StandardCharsets.UTF_8).use { writer ->
                BufferedWriter(writer).use { buffered ->
                    for (modKey in modKeys) {
                        val token = normalizeSelectionToken(context, modKey)
                        if (token.isEmpty()) {
                            continue
                        }
                        if (!looksLikePathToken(token) && isRequiredModId(token)) {
                            continue
                        }
                        buffered.write(token)
                        buffered.newLine()
                    }
                }
            }
        }
    }

    @Throws(IOException::class)
    private fun readOptionalModPriorityMap(context: Context): MutableMap<String, Int> {
        val priorities: MutableMap<String, Int> = LinkedHashMap()
        val config = RuntimePaths.priorityModsConfig(context)
        if (!config.isFile) {
            return priorities
        }
        FileInputStream(config).use { input ->
            InputStreamReader(input, StandardCharsets.UTF_8).use { reader ->
                BufferedReader(reader).use { buffered ->
                    while (true) {
                        val line = buffered.readLine() ?: break
                        val parsed = parseOptionalModPriorityLine(line)
                        if (parsed != null) {
                            putPriorityValue(priorities, parsed.first, parsed.second)
                        }
                    }
                }
            }
        }
        return priorities
    }

    @Throws(IOException::class)
    private fun writeOptionalModPriorityMap(context: Context, priorities: Map<String, Int>) {
        val config = RuntimePaths.priorityModsConfig(context)
        val parent = config.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw IOException("Failed to create directory: ${parent.absolutePath}")
        }
        FileOutputStream(config, false).use { output ->
            OutputStreamWriter(output, StandardCharsets.UTF_8).use { writer ->
                BufferedWriter(writer).use { buffered ->
                    for ((modKey, priority) in priorities) {
                        val token = normalizeSelectionToken(context, modKey)
                        if (token.isEmpty()) {
                            continue
                        }
                        if (!looksLikePathToken(token) && isRequiredModId(token)) {
                            continue
                        }
                        val normalizedPriority = normalizeOptionalModPriority(priority) ?: continue
                        buffered.write(token)
                        buffered.write('\t'.code)
                        buffered.write(normalizedPriority.toString())
                        buffered.newLine()
                    }
                }
            }
        }
    }

    private fun maybePersistSelectionNormalization(
        context: Context,
        rawSelection: Set<String>,
        normalizedSelection: Set<String>
    ) {
        if (rawSelection == normalizedSelection) {
            return
        }
        try {
            writeEnabledOptionalModKeys(context, normalizedSelection)
        } catch (_: Throwable) {
        }
    }

    private fun maybePersistOptionalPriorityNormalization(
        context: Context,
        rawSelection: Map<String, Int>,
        normalizedSelection: Map<String, Int>
    ) {
        if (rawSelection == normalizedSelection) {
            return
        }
        try {
            writeOptionalModPriorityMap(context, normalizedSelection)
        } catch (_: Throwable) {
        }
    }

    private fun sanitizeFileName(value: String?): String {
        if (value.isNullOrEmpty()) {
            return "mod"
        }
        val sanitized = StringBuilder(value.length)
        for (i in value.indices) {
            val ch = value[i]
            if ((ch in 'a'..'z') ||
                (ch in 'A'..'Z') ||
                (ch in '0'..'9') ||
                ch == '.' ||
                ch == '_' ||
                ch == '-'
            ) {
                sanitized.append(ch)
            } else {
                sanitized.append('_')
            }
        }
        if (sanitized.isEmpty()) {
            return "mod"
        }
        return sanitized.toString()
    }

    private fun trimToEmpty(value: String?): String {
        return value?.trim() ?: ""
    }

    private fun defaultIfBlank(value: String?, fallback: String?): String {
        val trimmed = trimToEmpty(value)
        if (trimmed.isNotEmpty()) {
            return trimmed
        }
        return trimToEmpty(fallback)
    }

    private fun shouldReplaceImportedModFile(
        file: File,
        normalizedModId: String,
        launchModId: String
    ): Boolean {
        if (!file.isFile) {
            return false
        }
        if (normalizedModId.isNotEmpty()) {
            val existingNormalized = try {
                normalizeModId(resolveRawModId(file))
            } catch (_: Throwable) {
                ""
            }
            if (existingNormalized == normalizedModId) {
                return true
            }
        }
        if (launchModId.isEmpty()) {
            return false
        }
        val existingLaunchModId = try {
            MtsLaunchManifestValidator.resolveLaunchModId(file).trim()
        } catch (_: Throwable) {
            ""
        }
        return existingLaunchModId == launchModId
    }

    @Throws(IOException::class)
    private fun resolveRawModId(jarFile: File): String {
        val raw = ModJarSupport.resolveModId(jarFile)
        return raw.trim()
    }

    private fun resolveSelectionKey(
        context: Context,
        modKeyOrId: String,
        optionalModFiles: List<OptionalModFileEntry>
    ): String? {
        val normalizedInput = normalizeSelectionToken(context, modKeyOrId)
        if (normalizedInput.isEmpty()) {
            return null
        }
        optionalModFiles.forEach { entry ->
            if (entry.storageKey == normalizedInput) {
                return entry.storageKey
            }
        }
        val normalizedModId = normalizeModId(normalizedInput)
        if (normalizedModId.isEmpty() || isRequiredModId(normalizedModId)) {
            return null
        }
        optionalModFiles.forEach { entry ->
            if (entry.normalizedModId == normalizedModId) {
                return entry.storageKey
            }
        }
        return null
    }

    private fun normalizeEnabledOptionalSelection(
        context: Context,
        selection: Collection<String>,
        optionalModFiles: List<OptionalModFileEntry>
    ): MutableSet<String> {
        val normalized: MutableSet<String> = LinkedHashSet()
        if (selection.isEmpty() || optionalModFiles.isEmpty()) {
            return normalized
        }

        val keyMap: MutableMap<String, OptionalModFileEntry> = HashMap()
        val modIdMap: MutableMap<String, MutableList<OptionalModFileEntry>> = HashMap()
        optionalModFiles.forEach { entry ->
            keyMap[entry.storageKey] = entry
            val list = modIdMap.getOrPut(entry.normalizedModId) { ArrayList() }
            list.add(entry)
        }

        val normalizePath = RuntimePaths.legacyStsPathNormalizer(context)
        val tokens = selection.map { raw ->
            val trimmed = raw.trim()
            if (looksLikePathToken(trimmed)) normalizePath(trimmed).orEmpty() else normalizeModId(trimmed)
        }
        val replacements by lazy { ModSelectionReplacementStore(context).load() }
        tokens.forEach { token ->
            if (token.isEmpty()) {
                return@forEach
            }
            val resolvedKey = if (token !in keyMap && looksLikePathToken(token)) {
                rebindReplacedModSelection(listOf(token), keyMap.keys, replacements).single()
            } else {
                token
            }
            val direct = keyMap[resolvedKey]
            if (direct != null) {
                normalized.add(direct.storageKey)
            }
        }

        tokens.forEach { token ->
            if (token.isEmpty() || looksLikePathToken(token)) {
                return@forEach
            }
            val normalizedModId = normalizeModId(token)
            if (normalizedModId.isEmpty() || isRequiredModId(normalizedModId)) {
                return@forEach
            }
            val candidates = modIdMap[normalizedModId] ?: return@forEach
            val next = candidates.firstOrNull { !normalized.contains(it.storageKey) }
                ?: candidates.firstOrNull()
            if (next != null) {
                normalized.add(next.storageKey)
            }
        }

        return normalized
    }

    private fun normalizeOptionalModPrioritySelection(
        context: Context,
        selection: Map<String, Int>,
        optionalModFiles: List<OptionalModFileEntry>
    ): MutableMap<String, Int> {
        val normalized: MutableMap<String, Int> = LinkedHashMap()
        if (selection.isEmpty() || optionalModFiles.isEmpty()) {
            return normalized
        }

        val keyMap: MutableMap<String, OptionalModFileEntry> = HashMap()
        val modIdMap: MutableMap<String, MutableList<OptionalModFileEntry>> = HashMap()
        optionalModFiles.forEach { entry ->
            keyMap[entry.storageKey] = entry
            val list = modIdMap.getOrPut(entry.normalizedModId) { ArrayList() }
            list.add(entry)
        }

        val normalizePath = RuntimePaths.legacyStsPathNormalizer(context)
        val tokens = selection.map { (rawKey, priority) ->
            val trimmed = rawKey.trim()
            (if (looksLikePathToken(trimmed)) normalizePath(trimmed).orEmpty() else normalizeModId(trimmed)) to priority
        }
        tokens.forEach { (token, rawPriority) ->
            val normalizedPriority = normalizeOptionalModPriority(rawPriority) ?: return@forEach
            if (token.isEmpty()) {
                return@forEach
            }
            val direct = keyMap[token]
            if (direct != null) {
                putPriorityValue(normalized, direct.storageKey, normalizedPriority)
            }
        }

        tokens.forEach { (token, rawPriority) ->
            val normalizedPriority = normalizeOptionalModPriority(rawPriority) ?: return@forEach
            if (token.isEmpty() || looksLikePathToken(token)) {
                return@forEach
            }
            val normalizedModId = normalizeModId(token)
            if (normalizedModId.isEmpty() || isRequiredModId(normalizedModId)) {
                return@forEach
            }
            val candidates = modIdMap[normalizedModId] ?: return@forEach
            val next = candidates.firstOrNull { !normalized.containsKey(it.storageKey) }
                ?: candidates.firstOrNull()
            if (next != null) {
                putPriorityValue(normalized, next.storageKey, normalizedPriority)
            }
        }

        return normalized
    }

    private fun resolvePrioritySelectionState(
        entries: List<OptionalModPriorityEntry>,
        explicitSelection: Map<String, Int>
    ): PrioritySelectionState {
        if (entries.isEmpty()) {
            return PrioritySelectionState(
                explicitByKey = emptyMap(),
                effectiveByKey = emptyMap()
            )
        }

        val entryByStorageKey = LinkedHashMap<String, OptionalModPriorityEntry>()
        val entryByModId = LinkedHashMap<String, OptionalModPriorityEntry>()
        entries.forEach { entry ->
            entryByStorageKey[entry.storageKey] = entry
            if (entry.normalizedModId.isNotEmpty() && !entryByModId.containsKey(entry.normalizedModId)) {
                entryByModId[entry.normalizedModId] = entry
            }
            if (
                entry.normalizedManifestModId.isNotEmpty() &&
                !entryByModId.containsKey(entry.normalizedManifestModId)
            ) {
                entryByModId[entry.normalizedManifestModId] = entry
            }
        }

        val normalizedExplicit = LinkedHashMap<String, Int>()
        explicitSelection.forEach { (key, priority) ->
            if (entryByStorageKey.containsKey(key)) {
                putPriorityValue(normalizedExplicit, key, priority)
            }
        }
        if (normalizedExplicit.isEmpty()) {
            return PrioritySelectionState(
                explicitByKey = emptyMap(),
                effectiveByKey = emptyMap()
            )
        }

        val effective = LinkedHashMap<String, Int>()
        val queue: ArrayDeque<Pair<OptionalModPriorityEntry, Int>> = ArrayDeque()
        normalizedExplicit.forEach { (key, priority) ->
            entryByStorageKey[key]?.let { queue.add(it to priority) }
        }
        while (!queue.isEmpty()) {
            val (current, priority) = queue.removeFirst()
            val existingPriority = effective[current.storageKey]
            if (existingPriority != null && existingPriority <= priority) {
                continue
            }
            effective[current.storageKey] = priority
            current.dependencies.forEach { dependency ->
                val normalizedDependency = normalizeModId(dependency)
                if (normalizedDependency.isEmpty() || isRequiredModId(normalizedDependency)) {
                    return@forEach
                }
                entryByModId[normalizedDependency]?.let { queue.add(it to priority) }
            }
        }
        return PrioritySelectionState(
            explicitByKey = normalizedExplicit,
            effectiveByKey = effective
        )
    }

    private fun sortLaunchEntries(
        entries: List<OptionalModLaunchEntry>,
        effectivePriorityByKey: Map<String, Int>
    ): List<OptionalModLaunchEntry> {
        if (entries.size <= 1) {
            return entries
        }

        val entryByKey = entries.associateBy { it.storageKey }
        val entryByModId = LinkedHashMap<String, OptionalModLaunchEntry>()
        entries.forEach { entry ->
            if (entry.normalizedModId.isNotEmpty() && !entryByModId.containsKey(entry.normalizedModId)) {
                entryByModId[entry.normalizedModId] = entry
            }
            if (
                entry.normalizedManifestModId.isNotEmpty() &&
                !entryByModId.containsKey(entry.normalizedManifestModId)
            ) {
                entryByModId[entry.normalizedManifestModId] = entry
            }
        }

        val outgoing = LinkedHashMap<String, MutableSet<String>>()
        val indegree = LinkedHashMap<String, Int>()
        entries.forEach { entry ->
            outgoing[entry.storageKey] = LinkedHashSet()
            indegree[entry.storageKey] = 0
        }

        entries.forEach { entry ->
            val dependencies = entry.dependencies
                .asSequence()
                .map { normalizeModId(it) }
                .filter { it.isNotEmpty() }
                .distinct()
                .toList()
            dependencies.forEach { dependencyId ->
                val dependencyEntry = entryByModId[dependencyId] ?: return@forEach
                if (dependencyEntry.storageKey == entry.storageKey) {
                    return@forEach
                }
                val edges = outgoing[dependencyEntry.storageKey] ?: return@forEach
                if (edges.add(entry.storageKey)) {
                    indegree[entry.storageKey] = (indegree[entry.storageKey] ?: 0) + 1
                }
            }
        }

        val launchComparator = compareBy<OptionalModLaunchEntry>(
            { effectivePriorityByKey[it.storageKey] ?: UNSET_OPTIONAL_MOD_PRIORITY_SORT_VALUE },
            { it.originalIndex }
        )
        val available = ArrayList<OptionalModLaunchEntry>()
        entries.forEach { entry ->
            if ((indegree[entry.storageKey] ?: 0) == 0) {
                available.add(entry)
            }
        }
        available.sortWith(launchComparator)

        val ordered = ArrayList<OptionalModLaunchEntry>(entries.size)
        while (available.isNotEmpty()) {
            val current = available.removeAt(0)
            ordered.add(current)
            val nextKeys = outgoing[current.storageKey].orEmpty().toList()
            nextKeys.forEach { nextKey ->
                val nextDegree = (indegree[nextKey] ?: 0) - 1
                indegree[nextKey] = nextDegree
                if (nextDegree == 0) {
                    entryByKey[nextKey]?.let { nextEntry ->
                        available.add(nextEntry)
                        available.sortWith(launchComparator)
                    }
                }
            }
        }

        if (ordered.size == entries.size) {
            return ordered
        }

        val orderedKeys = ordered.mapTo(LinkedHashSet()) { it.storageKey }
        val remaining = entries
            .filterNot { orderedKeys.contains(it.storageKey) }
            .sortedWith(launchComparator)
        ordered.addAll(remaining)
        return ordered
    }

    private fun parseOptionalModPriorityLine(rawLine: String): Pair<String, Int>? {
        val trimmed = rawLine.trim()
        if (trimmed.isEmpty()) {
            return null
        }
        val separatorIndex = trimmed.indexOf('\t')
        if (separatorIndex < 0) {
            return trimmed to OPTIONAL_MOD_PRIORITY_MIN
        }
        val rawKey = trimmed.substring(0, separatorIndex).trim()
        val rawPriority = trimmed.substring(separatorIndex + 1).trim()
        val normalizedPriority = normalizeOptionalModPriority(rawPriority.toIntOrNull())
            ?: return if (rawKey.isNotEmpty()) {
                rawKey to OPTIONAL_MOD_PRIORITY_MIN
            } else {
                null
            }
        if (rawKey.isEmpty()) {
            return null
        }
        return rawKey to normalizedPriority
    }

    private fun normalizeOptionalModPriority(priority: Int?): Int? {
        if (priority == null) {
            return null
        }
        return priority.coerceIn(OPTIONAL_MOD_PRIORITY_MIN, OPTIONAL_MOD_PRIORITY_MAX)
    }

    private fun putPriorityValue(
        target: MutableMap<String, Int>,
        storageKey: String,
        priority: Int
    ) {
        val normalizedPriority = normalizeOptionalModPriority(priority) ?: return
        val existing = target[storageKey]
        if (existing == null || normalizedPriority < existing) {
            target[storageKey] = normalizedPriority
        }
    }

    private fun normalizeSelectionToken(context: Context, raw: String?): String {
        val trimmed = raw?.trim() ?: ""
        if (trimmed.isEmpty()) {
            return ""
        }
        return if (looksLikePathToken(trimmed)) {
            RuntimePaths.normalizeLegacyStsPath(context = context, rawPath = trimmed)
                ?: ""
        } else {
            normalizeModId(trimmed)
        }
    }

    private fun looksLikePathToken(token: String): Boolean {
        return token.contains('/') || token.contains('\\')
    }

    @Throws(IOException::class)
    private fun moveFileReplacing(source: File, target: File) {
        if (target.exists()) {
            throw IOException("Target already exists: ${target.absolutePath}")
        }
        if (source.renameTo(target)) {
            return
        }
        source.inputStream().use { input ->
            target.outputStream().use { output ->
                input.copyTo(output)
                output.flush()
            }
        }
        if (!source.delete()) {
            if (!target.delete()) {
                // Keep the copied file as best-effort output if cleanup fails.
            }
            throw IOException("Failed to delete old file: ${source.absolutePath}")
        }
    }

    private fun resolveOptionalStorageKey(file: File): String {
        return file.absolutePath
    }

    internal fun sanitizeImportedJarFileName(requestedFileName: String?): String {
        val raw = requestedFileName?.trim().orEmpty()
        val leafName = if (raw.isEmpty()) {
            "mod.jar"
        } else {
            File(raw).name
        }
        var sanitized = leafName
            .replace('/', '_')
            .replace('\\', '_')
            .trim()
        if (sanitized.isEmpty() || sanitized == "." || sanitized == "..") {
            sanitized = "mod.jar"
        }
        if (!sanitized.lowercase(Locale.ROOT).endsWith(".jar")) {
            sanitized += ".jar"
        }
        return sanitized
    }

    private fun buildUniqueImportTarget(modsDir: File, preferredName: String): File {
        val normalizedName = sanitizeImportedJarFileName(preferredName)
        val baseName = removeJarSuffix(normalizedName).ifBlank { "mod" }
        var index = 1
        while (true) {
            val candidateName = if (index == 1) {
                "$baseName.jar"
            } else {
                "$baseName ($index).jar"
            }
            val candidate = File(modsDir, candidateName)
            if (!candidate.exists() && !isReservedJarName(candidate.name)) {
                return candidate
            }
            index++
        }
    }

    private fun removeJarSuffix(fileName: String): String {
        return if (fileName.lowercase(Locale.ROOT).endsWith(".jar")) {
            fileName.substring(0, fileName.length - 4)
        } else {
            fileName
        }
    }
}

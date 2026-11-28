package io.stamethyst.config

import android.content.Context
import io.stamethyst.backend.launch.GameLaunchReturnTracker
import io.stamethyst.backend.workshop.WorkshopJsonFileStore
import io.stamethyst.backend.workshop.WorkshopMetadataStore
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/**
 * Aligns the game working directory to `sts/steamapps/common/SlayTheSpire` so its relative
 * position to `sts/steamapps/workshop/content/<appId>/<id>` matches desktop Steam
 * (`../../workshop/content/<appId>/<id>`).
 *
 * Uses same-volume atomic moves and keeps all launcher-managed directories (`mods_library`,
 * `mod_packages`, `steamapps`, `home`, logs, IPC markers, etc.) in `sts/` so existing mod
 * selections, priorities, groups, and indexes do not need path rewriting.
 */
object SteamGameDirMigration {
    private const val LOCK_FILE_NAME = "steam_game_dir_migration"
    private const val MARKER_FILE_NAME = ".steam_game_dir_migrated"

    private val lock = Any()
    private val active = ThreadLocal<Boolean>()

    /** Top-level entries under `sts/` owned by the launcher rather than the game working dir. */
    internal val LAUNCHER_OWNED_TOP_LEVEL_NAMES: Set<String> = setOf(
        // Steam & mod storage containers
        "steamapps",
        "home",
        "mods_library",
        "mod_packages",
        "required_mods",
        // AI patch workspace & smoke tests
        "agent_workspace",
        "agent_mods",
        "agent_smoke_test",
        // Logs, diagnostics & performance artifacts
        "jvm_logs",
        "jvm_histograms",
        "logcat",
        "window",
        "webview",
        "launcher_crash_reports",
        "resource_timings",
        "workshop_auto_import_patch_logs",
        "workshop_browse_failure_logs",
        "workshop",
        "performance",
        // Legacy external MTS cache artifacts
        "mts_patch_cache",
        "package",
        // Launcher configuration & index files
        "enabled_mods.txt",
        "enabled_agent_patch_mods.txt",
        "enabled_workshop_content_packages.txt",
        "priority_mod_roots.txt",
        "imported_mod_patch_metadata.json",
        "optional_mod_index.json",
        "render_scale.txt",
        // Runtime log & diagnostic files
        "latest.log",
        "boot_bridge_events.log",
        "log4j2-amethyst-runtime.xml",
        "jvm_gc.log",
        "jvm_heap_snapshot.txt",
        "launcher_perf_snapshot.txt",
        "frame-probe-incidents.jsonl",
        "frame-probe-incidents.prev.jsonl",
        "last_signal_dump.txt",
        "mts_patch_cache_debug.log",
        "desktop-1.0-modded.jar",
        // Launcher-synthesized MTS classpath bridge jars
        "mts-gdx-api.jar",
        "mts-sts-resources.jar",
        "mts-basemod-resources.jar",
        "mts-gdx-bridge.jar",
        // Launcher debug flag files
        "compat_xint.flag",
        "classload_trace.flag",
        "jvm_compilation_trace.flag",
    )

    data class Result(
        val movedTopLevelCount: Int,
        val rewrittenTexturePackRecords: Int,
        val gameDirPath: String,
    )

    @JvmStatic
    @Throws(IOException::class)
    fun migrateIfNeeded(context: Context): Result? {
        val stsRoot = RuntimePaths.stsRoot(context)
        val gameDir = RuntimePaths.gameDir(context)
        val marker = File(stsRoot, MARKER_FILE_NAME)

        if (!stsRoot.isDirectory) {
            return null
        }
        val candidates = listMovableEntries(stsRoot)
        if (candidates.isEmpty() && marker.isFile) {
            return null
        }
        if (active.get() == true) {
            return null
        }
        // Never move live game files out from under a running :game process.
        if (candidates.isNotEmpty() && runCatching {
                GameLaunchReturnTracker.isGameProcessRunning(context, includeCached = true)
            }.getOrDefault(false)
        ) {
            return null
        }

        val lockFile = File(context.filesDir, LOCK_FILE_NAME)
        return WorkshopJsonFileStore.withFileLock(lockFile, lock) {
            active.set(true)
            try {
                migrateLocked(context, stsRoot, gameDir, marker)
            } finally {
                active.remove()
            }
        }
    }

    private fun migrateLocked(
        context: Context,
        stsRoot: File,
        gameDir: File,
        marker: File,
    ): Result? {
        if (!stsRoot.isDirectory) {
            return null
        }
        val candidates = listMovableEntries(stsRoot)
        if (candidates.isEmpty() && marker.isFile) {
            return null
        }
        if (candidates.isNotEmpty()) {
            ensureDirectory(gameDir)
        }
        var movedCount = 0
        for (source in candidates) {
            val target = File(gameDir, source.name)
            moveEntryIntoTarget(source, target)
            movedCount++
        }
        val rewrittenTexturePacks = WorkshopMetadataStore(context).rewriteAbsolutePaths(
            File(stsRoot, "texPacks"),
            RuntimePaths.texturePacksDir(context),
        )
        writeMarker(marker)
        if (movedCount == 0 && rewrittenTexturePacks == 0) {
            return null
        }
        return Result(
            movedTopLevelCount = movedCount,
            rewrittenTexturePackRecords = rewrittenTexturePacks,
            gameDirPath = gameDir.absolutePath,
        )
    }

    internal fun shouldMoveTopLevelEntry(name: String): Boolean {
        if (name.isEmpty() || name.startsWith(".")) {
            return false
        }
        if (name in LAUNCHER_OWNED_TOP_LEVEL_NAMES) {
            return false
        }
        if (RuntimePaths.isLauncherCrashReportFileName(name)) {
            return false
        }
        return true
    }

    private fun listMovableEntries(stsRoot: File): List<File> {
        val children = stsRoot.listFiles() ?: return emptyList()
        return children
            .filter { child ->
                shouldMoveTopLevelEntry(child.name) &&
                    !Files.isSymbolicLink(child.toPath())
            }
            .sortedBy(File::getName)
    }

    private fun moveEntryIntoTarget(source: File, target: File) {
        val sourcePath = source.toPath()
        val targetPath = target.toPath()
        if (!Files.exists(sourcePath, NOFOLLOW_LINKS) || Files.isSymbolicLink(sourcePath)) {
            return
        }
        if (!Files.exists(targetPath, NOFOLLOW_LINKS)) {
            target.parentFile?.let(::ensureDirectory)
            movePath(source, target, replaceExisting = false)
            return
        }
        val sourceIsDir = Files.isDirectory(sourcePath, NOFOLLOW_LINKS)
        val targetIsDir = Files.isDirectory(targetPath, NOFOLLOW_LINKS)
        if (sourceIsDir && targetIsDir) {
            val children = source.listFiles().orEmpty()
            for (child in children) {
                moveEntryIntoTarget(child, File(target, child.name))
            }
            if (source.listFiles().isNullOrEmpty()) {
                Files.deleteIfExists(sourcePath)
            }
            return
        }
        if (!sourceIsDir && !targetIsDir) {
            if (shouldReplaceExistingFile(source, target)) {
                movePath(source, target, replaceExisting = true)
            } else {
                Files.deleteIfExists(sourcePath)
            }
            return
        }
        // Conflicting file vs directory: leave target intact so live game data is never clobbered.
    }

    private fun shouldReplaceExistingFile(source: File, target: File): Boolean {
        val targetLength = target.length()
        val sourceLength = source.length()
        if (targetLength <= 0L && sourceLength > 0L) {
            return true
        }
        if (sourceLength == targetLength && filesHaveSameContent(source, target)) {
            return false
        }
        return source.lastModified() > target.lastModified()
    }

    private fun filesHaveSameContent(left: File, right: File): Boolean {
        if (left.length() != right.length()) return false
        return runCatching {
            left.inputStream().use { leftIn ->
                right.inputStream().use { rightIn ->
                    val leftBuf = ByteArray(8192)
                    val rightBuf = ByteArray(8192)
                    while (true) {
                        val leftRead = leftIn.read(leftBuf)
                        val rightRead = rightIn.read(rightBuf)
                        if (leftRead != rightRead) return@runCatching false
                        if (leftRead < 0) return@runCatching true
                        for (i in 0 until leftRead) {
                            if (leftBuf[i] != rightBuf[i]) return@runCatching false
                        }
                    }
                    @Suppress("UNREACHABLE_CODE")
                    true
                }
            }
        }.getOrDefault(false)
    }

    private fun movePath(source: File, target: File, replaceExisting: Boolean) {
        val sourcePath = source.toPath()
        val targetPath = target.toPath()
        try {
            if (replaceExisting) {
                Files.move(sourcePath, targetPath, ATOMIC_MOVE, REPLACE_EXISTING)
            } else {
                Files.move(sourcePath, targetPath, ATOMIC_MOVE)
            }
        } catch (_: AtomicMoveNotSupportedException) {
            if (replaceExisting) {
                Files.move(sourcePath, targetPath, REPLACE_EXISTING)
            } else {
                Files.move(sourcePath, targetPath)
            }
        }
    }

    private fun ensureDirectory(directory: File) {
        if (directory.isDirectory) return
        if (directory.exists() && !directory.isDirectory) {
            throw IOException("Expected directory but found file: ${directory.absolutePath}")
        }
        if (!directory.mkdirs() && !directory.isDirectory) {
            throw IOException("Failed to create directory: ${directory.absolutePath}")
        }
    }

    private fun writeMarker(marker: File) {
        runCatching {
            WorkshopJsonFileStore.writeAtomically(marker, "v1\n")
        }
    }
}

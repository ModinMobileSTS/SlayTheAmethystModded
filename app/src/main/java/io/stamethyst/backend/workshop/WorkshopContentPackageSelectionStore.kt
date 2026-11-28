package io.stamethyst.backend.workshop

import android.content.Context
import io.stamethyst.config.RuntimePaths
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.LinkedHashSet

/**
 * Persists enabled non-JAR Workshop content packages (`workshop:<appId>:<publishedFileId>`).
 *
 * Kept separate from [RuntimePaths.enabledModsConfig] so [io.stamethyst.backend.mods.ModManager]
 * continues to normalize and launch only ModTheSpire JARs.
 */
object WorkshopContentPackageSelectionStore {
    private const val KEY_PREFIX = "workshop:"
    private const val LOCK_FILE_NAME = "enabled_workshop_content_packages"
    private val lock = Any()

    @JvmStatic
    fun keyOf(appId: UInt, publishedFileId: ULong): String =
        "$KEY_PREFIX$appId:$publishedFileId"

    @JvmStatic
    fun isContentPackageKey(token: String?): Boolean = parseKey(token) != null

    fun parseKey(token: String?): Pair<UInt, ULong>? {
        val trimmed = token?.trim().orEmpty()
        if (!trimmed.startsWith(KEY_PREFIX)) return null
        val rest = trimmed.substring(KEY_PREFIX.length)
        val sep = rest.indexOf(':')
        if (sep <= 0 || sep == rest.lastIndex) return null
        val appId = rest.substring(0, sep).toUIntOrNull()?.takeIf { it > 0u } ?: return null
        val publishedFileId = rest.substring(sep + 1).toULongOrNull()?.takeIf { it > 0uL } ?: return null
        return appId to publishedFileId
    }

    fun isInitialized(context: Context): Boolean =
        RuntimePaths.enabledWorkshopContentPackagesConfig(context).isFile

    /**
     * One-time upgrade migration: if the selection config file has never been created yet,
     * seed it with [existingContentPackageKeys] so pre-existing content packages stay enabled
     * after upgrading, while marking the store initialized so all future downloads start disabled.
     */
    @Throws(IOException::class)
    fun initializeIfNeeded(context: Context, existingContentPackageKeys: Collection<String>): Set<String> {
        val lockFile = File(context.filesDir, LOCK_FILE_NAME)
        return WorkshopJsonFileStore.withFileLock(lockFile, lock) {
            val config = RuntimePaths.enabledWorkshopContentPackagesConfig(context)
            if (config.isFile) {
                readEnabledKeysUnlocked(config)
            } else {
                val normalized = normalizeKeys(existingContentPackageKeys)
                writeEnabledKeysUnlocked(config, normalized)
                normalized
            }
        }
    }

    fun readEnabledKeys(context: Context): Set<String> {
        val lockFile = File(context.filesDir, LOCK_FILE_NAME)
        return runCatching {
            WorkshopJsonFileStore.withFileLock(lockFile, lock) {
                readEnabledKeysUnlocked(RuntimePaths.enabledWorkshopContentPackagesConfig(context))
            }
        }.getOrDefault(emptySet())
    }

    fun readEnabledPublishedFileIds(context: Context, appId: UInt): Set<ULong> {
        val result = LinkedHashSet<ULong>()
        readEnabledKeys(context).forEach { key ->
            val parsed = parseKey(key) ?: return@forEach
            if (parsed.first == appId) {
                result.add(parsed.second)
            }
        }
        return result
    }

    fun isEnabled(context: Context, appId: UInt, publishedFileId: ULong): Boolean =
        keyOf(appId, publishedFileId) in readEnabledKeys(context)

    @Throws(IOException::class)
    fun replaceEnabledKeys(context: Context, keys: Collection<String>) {
        val normalized = normalizeKeys(keys)
        val lockFile = File(context.filesDir, LOCK_FILE_NAME)
        WorkshopJsonFileStore.withFileLock(lockFile, lock) {
            writeEnabledKeysUnlocked(RuntimePaths.enabledWorkshopContentPackagesConfig(context), normalized)
        }
    }

    @Throws(IOException::class)
    fun setEnabled(context: Context, appId: UInt, publishedFileId: ULong, enabled: Boolean) {
        val key = keyOf(appId, publishedFileId)
        val lockFile = File(context.filesDir, LOCK_FILE_NAME)
        WorkshopJsonFileStore.withFileLock(lockFile, lock) {
            val config = RuntimePaths.enabledWorkshopContentPackagesConfig(context)
            val current = readEnabledKeysUnlocked(config).toMutableSet()
            if (enabled) current.add(key) else current.remove(key)
            writeEnabledKeysUnlocked(config, current)
        }
    }

    fun remove(context: Context, appId: UInt, publishedFileId: ULong) {
        val key = keyOf(appId, publishedFileId)
        val lockFile = File(context.filesDir, LOCK_FILE_NAME)
        runCatching {
            WorkshopJsonFileStore.withFileLock(lockFile, lock) {
                val config = RuntimePaths.enabledWorkshopContentPackagesConfig(context)
                if (!config.isFile) return@withFileLock
                val current = readEnabledKeysUnlocked(config).toMutableSet()
                if (current.remove(key)) {
                    writeEnabledKeysUnlocked(config, current)
                }
            }
        }
    }

    private fun normalizeKeys(keys: Collection<String>): Set<String> {
        val normalized = LinkedHashSet<String>()
        keys.forEach { raw ->
            val parsed = parseKey(raw) ?: return@forEach
            normalized.add(keyOf(parsed.first, parsed.second))
        }
        return normalized
    }

    private fun readEnabledKeysUnlocked(config: File): Set<String> {
        if (!config.isFile) return emptySet()
        val result = LinkedHashSet<String>()
        config.readLines(StandardCharsets.UTF_8).forEach { line ->
            val parsed = parseKey(line) ?: return@forEach
            result.add(keyOf(parsed.first, parsed.second))
        }
        return result
    }

    @Throws(IOException::class)
    private fun writeEnabledKeysUnlocked(config: File, keys: Set<String>) {
        val content = if (keys.isEmpty()) "" else keys.joinToString(separator = "\n", postfix = "\n")
        WorkshopJsonFileStore.writeAtomically(config, content)
    }
}

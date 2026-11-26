package io.stamethyst.backend.mods

import android.content.Context
import io.stamethyst.config.RuntimePaths
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.LinkedHashMap
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

internal object ImportedModPatchRegistry {
    private const val JSON_KEY_ENTRIES = "entries"
    private const val JSON_KEY_VERSION = "version"
    private const val JSON_VERSION = 2
    private const val JSON_KEY_MOD_ID = "modId"
    private const val JSON_KEY_MOD_NAME = "modName"
    private const val JSON_KEY_PATCHED_ATLAS_ENTRIES = "patchedAtlasEntries"
    private const val JSON_KEY_PATCHED_FILTER_LINES = "patchedFilterLines"
    private const val JSON_KEY_DOWNSCALED_ATLAS_ENTRIES = "downscaledAtlasEntries"
    private const val JSON_KEY_DOWNSCALED_ATLAS_PAGE_ENTRIES = "downscaledAtlasPageEntries"
    private const val JSON_KEY_DOWNSCALED_ATLAS_RUNTIME_MEMORY_SAVED_MB =
        "downscaledAtlasRuntimeMemorySavedMb"
    private const val JSON_KEY_PATCHED_MANIFEST_ROOT_ENTRIES = "patchedManifestRootEntries"
    private const val JSON_KEY_PATCHED_MANIFEST_ROOT_PREFIX = "patchedManifestRootPrefix"
    private const val JSON_KEY_PATCHED_FRIEREN_ANTI_PIRATE_METHOD =
        "patchedFrierenAntiPirateMethod"
    private const val JSON_KEY_PATCHED_DOWNFALL_CLASS_ENTRIES = "patchedDownfallClassEntries"
    private const val JSON_KEY_PATCHED_DOWNFALL_MERCHANT_CLASS_ENTRIES =
        "patchedDownfallMerchantClassEntries"
    private const val JSON_KEY_PATCHED_DOWNFALL_HEXAGHOST_BODY_CLASS_ENTRIES =
        "patchedDownfallHexaghostBodyClassEntries"
    private const val JSON_KEY_PATCHED_DOWNFALL_BOSS_MECHANIC_PANEL_CLASS_ENTRIES =
        "patchedDownfallBossMechanicPanelClassEntries"
    private const val JSON_KEY_PATCHED_VUPSHION_WEB_BUTTON_CONSTRUCTOR =
        "patchedVupShionWebButtonConstructor"
    private const val JSON_KEY_PATCHED_CHAOFANMOD_STEAMWORKS_HELPER_INITIALIZATION =
        "patchedChaofanModSteamworksHelperInitialization"
    private const val JSON_KEY_PATCHED_JACKETNOANOKO_SHADER_ENTRIES =
        "patchedJacketNoAnoKoShaderEntries"
    private const val JSON_KEY_PATCHED_JACKETNOANOKO_DESKTOP_VERSION_DIRECTIVES =
        "patchedJacketNoAnoKoDesktopVersionDirectives"
    private const val JSON_KEY_PATCHED_JACKETNOANOKO_FRAGMENT_PRECISION_BLOCKS =
        "patchedJacketNoAnoKoFragmentPrecisionBlocks"
    private const val JSON_KEY_PATCHED_ORI_SHADER_ENTRIES = "patchedOriShaderEntries"
    private const val JSON_KEY_PATCHED_ORI_GAUSSIAN_BLUR_SHADER_ENTRIES =
        "patchedOriGaussianBlurShaderEntries"
    private const val JSON_KEY_PATCHED_ORI_BOX_BLUR_SHADER_ENTRIES =
        "patchedOriBoxBlurShaderEntries"
    private const val JSON_KEY_PATCHED_ORI_TEXTURE_SAMPLES_BEFORE =
        "patchedOriTextureSamplesBefore"
    private const val JSON_KEY_PATCHED_ORI_TEXTURE_SAMPLES_AFTER =
        "patchedOriTextureSamplesAfter"
    private const val JSON_KEY_APPLIED_PATCHES = "appliedPatches"
    private const val JSON_KEY_PATCH_MODULE_ID = "moduleId"
    private const val JSON_KEY_PATCH_VERSION = "version"

    fun readAll(context: Context): Map<String, ImportedModPatchInfo> {
        val root = readRoot(storageFile(context)) ?: return emptyMap()
        val entriesObject = root.optJSONObject(JSON_KEY_ENTRIES) ?: return emptyMap()
        val result = LinkedHashMap<String, ImportedModPatchInfo>()
        val keys = entriesObject.keys()
        while (keys.hasNext()) {
            val rawStoragePath = keys.next()
            val normalizedStoragePath = normalizeStoragePath(context, rawStoragePath) ?: continue
            val json = entriesObject.optJSONObject(rawStoragePath) ?: continue
            val patchInfo = json.toImportedModPatchInfo()
            if (patchInfo.hasCompatibilityPatches) {
                result[normalizedStoragePath] = patchInfo
            }
        }
        return result
    }

    @Throws(IOException::class)
    fun put(context: Context, storagePath: String, patchInfo: ImportedModPatchInfo) {
        val normalizedStoragePath = normalizeStoragePath(context, storagePath) ?: return
        val entries = LinkedHashMap(readAll(context))
        if (patchInfo.hasCompatibilityPatches) {
            entries[normalizedStoragePath] = patchInfo
        } else {
            entries.remove(normalizedStoragePath)
        }
        writeAll(context, entries)
    }

    @Throws(IOException::class)
    fun remove(context: Context, storagePath: String) {
        val normalizedStoragePath = normalizeStoragePath(context, storagePath) ?: return
        val entries = LinkedHashMap(readAll(context))
        if (entries.remove(normalizedStoragePath) != null) {
            writeAll(context, entries)
        }
    }

    @Throws(IOException::class)
    fun rename(context: Context, oldStoragePath: String, newStoragePath: String) {
        val normalizedOldStoragePath = normalizeStoragePath(context, oldStoragePath) ?: return
        val normalizedNewStoragePath = normalizeStoragePath(context, newStoragePath) ?: return
        if (normalizedOldStoragePath == normalizedNewStoragePath) {
            return
        }
        val entries = LinkedHashMap(readAll(context))
        val patchInfo = entries.remove(normalizedOldStoragePath) ?: return
        entries[normalizedNewStoragePath] = patchInfo
        writeAll(context, entries)
    }

    fun lookupKey(context: Context, storagePath: String?): String? {
        return normalizeStoragePath(context, storagePath)
    }

    internal fun rebindStoragePaths(context: Context, rewrite: (String) -> String) {
        val file = storageFile(context)
        if (!file.isFile) return
        // Keep unrecognized metadata fields as well as the current schema.
        val root = readRoot(file) ?: return
        val entries = root.optJSONObject(JSON_KEY_ENTRIES) ?: return
        val updates = entries.keys().asSequence().map { it to rewrite(it) }.filter { it.first != it.second }.toList()
        if (updates.isEmpty()) return
        updates.forEach { (old, new) ->
            val info = entries.remove(old)
            if (!entries.has(new)) entries.put(new, info)
        }
        io.stamethyst.backend.workshop.WorkshopJsonFileStore.writeAtomically(file, root.toString())
    }

    internal fun encodeInstallPatches(entries: Map<String, ImportedModPatchInfo>): JSONObject =
        JSONObject().also { json -> entries.forEach { (path, info) -> json.put(path, info.toJson()) } }

    internal fun applyInstallPatches(context: Context, json: JSONObject) {
        val entries = LinkedHashMap(readAll(context))
        json.keys().forEach { raw ->
            val path = normalizeStoragePath(context, raw) ?: return@forEach
            val info = json.getJSONObject(raw).toImportedModPatchInfo()
            if (info.hasCompatibilityPatches) entries[path] = info else entries.remove(path)
        }
        writeAll(context, entries)
    }

    @Throws(IOException::class)
    private fun writeAll(context: Context, entries: Map<String, ImportedModPatchInfo>) {
        val file = storageFile(context)
        if (entries.isEmpty()) {
            if (file.exists() && !file.delete()) {
                throw IOException("Failed to delete patch metadata file: ${file.absolutePath}")
            }
            return
        }
        val parent = file.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw IOException("Failed to create directory: ${parent.absolutePath}")
        }
        val root = JSONObject()
        root.put(JSON_KEY_VERSION, JSON_VERSION)
        val entriesObject = JSONObject()
        entries.forEach { (storagePath, patchInfo) ->
            entriesObject.put(storagePath, patchInfo.toJson())
        }
        root.put(JSON_KEY_ENTRIES, entriesObject)
        writeJsonAtomically(file, root)
    }

    private fun readRoot(file: File): JSONObject? {
        if (!file.isFile) {
            return null
        }
        return try {
            val text = file.readText(StandardCharsets.UTF_8).trim()
            if (text.isEmpty()) {
                JSONObject()
            } else {
                val parsed = JSONTokener(text).nextValue()
                parsed as? JSONObject
            }
        } catch (_: Throwable) {
            null
        }
    }

    @Throws(IOException::class)
    private fun writeJsonAtomically(file: File, root: JSONObject) {
        val tempFile = File(
            file.parentFile ?: throw IOException("Patch metadata file has no parent directory"),
            ".${file.name}.${System.nanoTime()}.tmp"
        )
        try {
            FileOutputStream(tempFile, false).use { output ->
                output.write(root.toString(2).toByteArray(StandardCharsets.UTF_8))
                output.write('\n'.code)
                output.fd.sync()
            }
            if (file.exists() && !file.delete()) {
                throw IOException("Failed to replace patch metadata file: ${file.absolutePath}")
            }
            if (!tempFile.renameTo(file)) {
                throw IOException("Failed to move patch metadata file into place: ${file.absolutePath}")
            }
        } finally {
            if (tempFile.exists()) {
                tempFile.delete()
            }
        }
    }

    private fun JSONObject.toImportedModPatchInfo(): ImportedModPatchInfo {
        val parsed = ImportedModPatchInfo(
            modId = optString(JSON_KEY_MOD_ID).trim(),
            modName = optString(JSON_KEY_MOD_NAME).trim(),
            patchedAtlasEntries = optInt(JSON_KEY_PATCHED_ATLAS_ENTRIES),
            patchedFilterLines = optInt(JSON_KEY_PATCHED_FILTER_LINES),
            downscaledAtlasEntries = optInt(JSON_KEY_DOWNSCALED_ATLAS_ENTRIES),
            downscaledAtlasPageEntries = optInt(JSON_KEY_DOWNSCALED_ATLAS_PAGE_ENTRIES),
            downscaledAtlasRuntimeMemorySavedMb =
                optInt(JSON_KEY_DOWNSCALED_ATLAS_RUNTIME_MEMORY_SAVED_MB),
            patchedManifestRootEntries = optInt(JSON_KEY_PATCHED_MANIFEST_ROOT_ENTRIES),
            patchedManifestRootPrefix = optString(JSON_KEY_PATCHED_MANIFEST_ROOT_PREFIX).trim(),
            patchedFrierenAntiPirateMethod =
                optBoolean(JSON_KEY_PATCHED_FRIEREN_ANTI_PIRATE_METHOD, false),
            patchedDownfallClassEntries = optInt(JSON_KEY_PATCHED_DOWNFALL_CLASS_ENTRIES),
            patchedDownfallMerchantClassEntries =
                optInt(JSON_KEY_PATCHED_DOWNFALL_MERCHANT_CLASS_ENTRIES),
            patchedDownfallHexaghostBodyClassEntries =
                optInt(JSON_KEY_PATCHED_DOWNFALL_HEXAGHOST_BODY_CLASS_ENTRIES),
            patchedDownfallBossMechanicPanelClassEntries =
                optInt(JSON_KEY_PATCHED_DOWNFALL_BOSS_MECHANIC_PANEL_CLASS_ENTRIES),
            patchedVupShionWebButtonConstructor =
                optBoolean(JSON_KEY_PATCHED_VUPSHION_WEB_BUTTON_CONSTRUCTOR, false),
            patchedChaofanModSteamworksHelperInitialization =
                optBoolean(
                    JSON_KEY_PATCHED_CHAOFANMOD_STEAMWORKS_HELPER_INITIALIZATION,
                    false
                ),
            patchedJacketNoAnoKoShaderEntries =
                optInt(JSON_KEY_PATCHED_JACKETNOANOKO_SHADER_ENTRIES),
            patchedJacketNoAnoKoDesktopVersionDirectives =
                optInt(JSON_KEY_PATCHED_JACKETNOANOKO_DESKTOP_VERSION_DIRECTIVES),
            patchedJacketNoAnoKoFragmentPrecisionBlocks =
                optInt(JSON_KEY_PATCHED_JACKETNOANOKO_FRAGMENT_PRECISION_BLOCKS),
            patchedOriShaderEntries = optInt(JSON_KEY_PATCHED_ORI_SHADER_ENTRIES),
            patchedOriGaussianBlurShaderEntries =
                optInt(JSON_KEY_PATCHED_ORI_GAUSSIAN_BLUR_SHADER_ENTRIES),
            patchedOriBoxBlurShaderEntries =
                optInt(JSON_KEY_PATCHED_ORI_BOX_BLUR_SHADER_ENTRIES),
            patchedOriTextureSamplesBefore =
                optInt(JSON_KEY_PATCHED_ORI_TEXTURE_SAMPLES_BEFORE),
            patchedOriTextureSamplesAfter =
                optInt(JSON_KEY_PATCHED_ORI_TEXTURE_SAMPLES_AFTER),
            appliedPatches = optJSONArray(JSON_KEY_APPLIED_PATCHES)?.toPatchRecords().orEmpty()
        )
        // A missing record array means this was written by the pre-versioned metadata format.
        return if (has(JSON_KEY_APPLIED_PATCHES)) {
            parsed
        } else {
            parsed.copy(appliedPatches = parsed.inferLegacyAppliedPatches())
        }
    }

    private fun ImportedModPatchInfo.toJson(): JSONObject {
        return JSONObject().apply {
            put(JSON_KEY_MOD_ID, modId)
            put(JSON_KEY_MOD_NAME, modName)
            put(JSON_KEY_PATCHED_ATLAS_ENTRIES, patchedAtlasEntries)
            put(JSON_KEY_PATCHED_FILTER_LINES, patchedFilterLines)
            put(JSON_KEY_DOWNSCALED_ATLAS_ENTRIES, downscaledAtlasEntries)
            put(JSON_KEY_DOWNSCALED_ATLAS_PAGE_ENTRIES, downscaledAtlasPageEntries)
            put(
                JSON_KEY_DOWNSCALED_ATLAS_RUNTIME_MEMORY_SAVED_MB,
                downscaledAtlasRuntimeMemorySavedMb
            )
            put(JSON_KEY_PATCHED_MANIFEST_ROOT_ENTRIES, patchedManifestRootEntries)
            put(JSON_KEY_PATCHED_MANIFEST_ROOT_PREFIX, patchedManifestRootPrefix)
            put(
                JSON_KEY_PATCHED_FRIEREN_ANTI_PIRATE_METHOD,
                patchedFrierenAntiPirateMethod
            )
            put(JSON_KEY_PATCHED_DOWNFALL_CLASS_ENTRIES, patchedDownfallClassEntries)
            put(
                JSON_KEY_PATCHED_DOWNFALL_MERCHANT_CLASS_ENTRIES,
                patchedDownfallMerchantClassEntries
            )
            put(
                JSON_KEY_PATCHED_DOWNFALL_HEXAGHOST_BODY_CLASS_ENTRIES,
                patchedDownfallHexaghostBodyClassEntries
            )
            put(
                JSON_KEY_PATCHED_DOWNFALL_BOSS_MECHANIC_PANEL_CLASS_ENTRIES,
                patchedDownfallBossMechanicPanelClassEntries
            )
            put(
                JSON_KEY_PATCHED_VUPSHION_WEB_BUTTON_CONSTRUCTOR,
                patchedVupShionWebButtonConstructor
            )
            put(
                JSON_KEY_PATCHED_CHAOFANMOD_STEAMWORKS_HELPER_INITIALIZATION,
                patchedChaofanModSteamworksHelperInitialization
            )
            put(
                JSON_KEY_PATCHED_JACKETNOANOKO_SHADER_ENTRIES,
                patchedJacketNoAnoKoShaderEntries
            )
            put(
                JSON_KEY_PATCHED_JACKETNOANOKO_DESKTOP_VERSION_DIRECTIVES,
                patchedJacketNoAnoKoDesktopVersionDirectives
            )
            put(
                JSON_KEY_PATCHED_JACKETNOANOKO_FRAGMENT_PRECISION_BLOCKS,
                patchedJacketNoAnoKoFragmentPrecisionBlocks
            )
            put(JSON_KEY_PATCHED_ORI_SHADER_ENTRIES, patchedOriShaderEntries)
            put(
                JSON_KEY_PATCHED_ORI_GAUSSIAN_BLUR_SHADER_ENTRIES,
                patchedOriGaussianBlurShaderEntries
            )
            put(
                JSON_KEY_PATCHED_ORI_BOX_BLUR_SHADER_ENTRIES,
                patchedOriBoxBlurShaderEntries
            )
            put(JSON_KEY_PATCHED_ORI_TEXTURE_SAMPLES_BEFORE, patchedOriTextureSamplesBefore)
            put(JSON_KEY_PATCHED_ORI_TEXTURE_SAMPLES_AFTER, patchedOriTextureSamplesAfter)
            put(
                JSON_KEY_APPLIED_PATCHES,
                JSONArray().apply {
                    appliedPatches.forEach { record ->
                        put(
                            JSONObject().apply {
                                put(JSON_KEY_PATCH_MODULE_ID, record.moduleId)
                                put(JSON_KEY_PATCH_VERSION, record.version)
                            }
                        )
                    }
                }
            )
        }
    }

    private fun JSONArray.toPatchRecords(): List<ImportedModPatchRecord> {
        val records = LinkedHashMap<String, ImportedModPatchRecord>()
        for (index in 0 until length()) {
            val recordJson = optJSONObject(index) ?: continue
            val moduleId = recordJson.optString(JSON_KEY_PATCH_MODULE_ID).trim()
            if (moduleId.isEmpty()) continue
            val version = recordJson.optInt(JSON_KEY_PATCH_VERSION).coerceAtLeast(0)
            val existing = records[moduleId]
            if (existing == null || version > existing.version) {
                records[moduleId] = ImportedModPatchRecord(moduleId = moduleId, version = version)
            }
        }
        return records.values.toList()
    }

    private fun normalizeStoragePath(context: Context, rawStoragePath: String?): String? {
        val normalizedStoragePath = RuntimePaths.normalizeLegacyStsPath(context, rawStoragePath)
            ?.trim()
            .orEmpty()
        return normalizedStoragePath.ifEmpty { null }
    }

    private fun storageFile(context: Context): File {
        return RuntimePaths.importedModPatchMetadataFile(context)
    }
}

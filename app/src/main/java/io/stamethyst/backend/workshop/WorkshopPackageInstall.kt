package io.stamethyst.backend.workshop

import android.content.Context
import io.stamethyst.backend.mods.ImportedModPatchRegistry
import io.stamethyst.backend.mods.InstalledModPackages
import io.stamethyst.backend.mods.LegacyModLibraryMigration
import io.stamethyst.backend.mods.OptionalModMetadataIndex
import io.stamethyst.config.RuntimePaths
import org.json.JSONObject
import java.io.File

internal object WorkshopPackageInstall {
    private fun apiEntry(details: WorkshopItemDetails): JSONObject? = runCatching {
        val entries = JSONObject(details.jsonMetadata).getJSONObject("response").getJSONArray("publishedfiledetails")
        (0 until entries.length()).map(entries::getJSONObject)
            .firstOrNull { it.optString("publishedfileid") == details.summary.publishedFileId.toString() }
    }.getOrNull()

    fun directDownloadName(details: WorkshopItemDetails): String? =
        apiEntry(details)?.optString("filename")?.replace('\\', '/')?.substringAfterLast('/')
            ?.takeIf { it.isNotBlank() && it != "." && it != ".." && it.none { c -> c.isISOControl() } }

    fun source(details: WorkshopItemDetails): InstalledModPackages.WorkshopSource {
        val summary = details.summary
        val raw = apiEntry(details)?.optJSONArray("tags")
        val tags = (0 until (raw?.length() ?: 0)).mapNotNull { raw?.optJSONObject(it)?.optString("tag")?.takeIf(String::isNotBlank) }
        return InstalledModPackages.WorkshopSource(summary.appId, summary.publishedFileId, summary.title, tags, summary.updatedAtMillis)
    }

    fun payloadPath(path: String): Boolean = path.substringBefore('/').let {
        it !in setOf(".chunks", "metadata.json", "download.log") && !it.startsWith("preview.", ignoreCase = true)
    }

    fun installContentPackage(context: Context, details: WorkshopItemDetails, directory: File): File {
        val source = source(details)
        return InstalledModPackages.begin(context, source).use { stage ->
            stage.copyTree(directory, ::payloadPath)
            LegacyModLibraryMigration.withStableStorage(context) {
                stage.publish().content
            }
        }
    }

    fun finishContentPackageUpdate(context: Context, details: WorkshopItemDetails, keepContent: File) {
        val summary = details.summary
        InstalledModPackages.deleteWorkshop(context, summary.appId, summary.publishedFileId, keepContent)
        RuntimePaths.texturePackDir(context, summary.publishedFileId).deleteRecursively()
    }

    fun retirePreviousJarVersion(context: Context, old: WorkshopInstalledModRecord?, keepPaths: List<String>) {
        old?.allLocalJarPaths().orEmpty().filter { it !in keepPaths && File(it).isAbsolute }.forEach { path ->
            val file = File(path)
            if (file.isFile) {
                io.stamethyst.backend.mods.ModManager.deleteOptionalModByStoragePath(context, path)
            } else {
                OptionalModMetadataIndex.invalidate(context, file)
                runCatching { ImportedModPatchRegistry.remove(context, path) }
            }
        }
    }
}

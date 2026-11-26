package io.stamethyst.backend.workshop

import android.content.Context
import io.stamethyst.backend.mods.ImportedModPatchRegistry
import io.stamethyst.backend.mods.InstalledModPackages
import io.stamethyst.backend.mods.LegacyModLibraryMigration
import io.stamethyst.backend.mods.OptionalModMetadataIndex
import io.stamethyst.config.RuntimePaths
import org.json.JSONObject
import java.io.File
import java.util.Locale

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

    fun isLooseTexturePack(source: InstalledModPackages.WorkshopSource, directory: File, description: String = ""): Boolean {
        if (source.texturePack) return true
        // An arbitrary download containing images is not necessarily a Texture Replacer pack.
        if (!description.contains("Texture Replacer", ignoreCase = true)) return false
        return directory.walkTopDown().any { file ->
            if (!file.isFile) return@any false
            val path = file.relativeTo(directory).invariantSeparatorsPath
            (path.startsWith("images/") || path.startsWith("cards/cards.atlas/") ||
                path.startsWith("cardui/cardui.atlas/") || path.startsWith("achievements/achievements.atlas/")) &&
                file.extension.lowercase(Locale.ROOT) in setOf("png", "jpg", "jpeg", "atlas")
        }
    }

    fun installTexturePack(context: Context, details: WorkshopItemDetails, directory: File): File {
        val source = source(details)
        val pack = if (source.texturePack) source else source.copy(tags = source.tags + "texture pack")
        return InstalledModPackages.begin(context, pack).use { stage ->
            stage.copyTree(directory, ::payloadPath)
            LegacyModLibraryMigration.withStableStorage(context) {
                val installed = stage.publish()
                try {
                    TextureReplacerWorkshopInstaller.enableNewPack(context, source.id, source.title)
                    installed.content
                } catch (error: Throwable) {
                    InstalledModPackages.deletePackage(installed)
                    throw error
                }
            }
        }
    }

    fun finishTexturePackUpdate(context: Context, details: WorkshopItemDetails, keepContent: File) {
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

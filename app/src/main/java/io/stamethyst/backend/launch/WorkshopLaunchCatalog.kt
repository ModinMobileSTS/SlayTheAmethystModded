package io.stamethyst.backend.launch

import android.content.Context
import io.stamethyst.backend.mods.InstalledModPackages
import io.stamethyst.backend.workshop.WorkshopJsonFileStore
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Base64

internal object WorkshopLaunchCatalog {
    fun append(context: Context, args: MutableList<String>, modFileList: File) {
        val packages = InstalledModPackages.list(context)
        val entries = SteamEnvironmentSync.collectWorkshopCatalogEntries(context, packages)
        val catalog = File(modFileList.parentFile, "${modFileList.name}.workshop")
        val encoder = Base64.getEncoder()
        val content = entries.joinToString("\n") { entry ->
            listOf(
                entry.id.toString(),
                entry.title,
                entry.folder.absolutePath,
                entry.updatedSec.toString(),
                entry.tags,
            ).joinToString("\t") { field ->
                encoder.encodeToString(field.toByteArray(StandardCharsets.UTF_8))
            }
        }
        if (!catalog.isFile || runCatching { catalog.readText(StandardCharsets.UTF_8) }.getOrNull() != content) {
            WorkshopJsonFileStore.writeAtomically(catalog, content)
        }
        args.add("-Damethyst.mts.workshop_catalog=${catalog.absolutePath}")
    }
}

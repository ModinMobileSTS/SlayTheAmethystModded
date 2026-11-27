package io.stamethyst.backend.launch

import android.content.Context
import io.stamethyst.backend.mods.InstalledModPackages
import io.stamethyst.backend.workshop.WorkshopJsonFileStore
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale

internal object WorkshopLaunchCatalog {
    /** Returns whether the selected JAR set needs real, rather than cached, code-source paths. */
    fun append(context: Context, args: MutableList<String>, modFileList: File): Boolean {
        val selected = if (modFileList.isFile) {
            modFileList.readLines(StandardCharsets.UTF_8)
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .toSet()
        } else {
            emptySet()
        }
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
        // The MTS cache names its package JARs by basename. Two isolated installs can
        // legitimately use the same name even when their ModTheSpire IDs differ.
        // Only selected JARs affect cache eligibility; disabled packages stay in the
        // Workshop catalog without disabling MtsPatchCache.
        val hasDuplicateSelectedBasename = selected
            .map { File(it).name.lowercase(Locale.ROOT) }
            .let { it.size != it.toSet().size }
        val hasSelectedSidecarPackage = packages.any { pkg ->
            pkg.hasSidecars && pkg.jars.any { jar -> jar.absolutePath in selected }
        }
        return hasDuplicateSelectedBasename || hasSelectedSidecarPackage
    }
}

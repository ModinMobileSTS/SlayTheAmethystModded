package io.stamethyst.backend.launch

import android.content.Context
import io.stamethyst.backend.mods.InstalledModPackages
import io.stamethyst.backend.workshop.WorkshopInstalledContentKind
import io.stamethyst.backend.workshop.WorkshopJsonFileStore
import io.stamethyst.backend.workshop.WorkshopMetadataStore
import io.stamethyst.config.RuntimePaths
import java.io.File
import java.util.Base64

internal object WorkshopLaunchCatalog {
    /** Returns whether the selected JAR set needs real, rather than cached, code-source paths. */
    fun append(context: Context, args: MutableList<String>, modFileList: File): Boolean {
        val selected = if (modFileList.isFile) modFileList.readLines().map { it.trim() }.toSet() else emptySet()
        val packages = InstalledModPackages.list(context)
        val steamWorkshopPrefix = RuntimePaths.steamWorkshopContentDir(context).absolutePath + File.separator
        val registeredPurePacks = WorkshopMetadataStore(context).load()
            .filter { it.contentKind == WorkshopInstalledContentKind.TexturePack }
            .map { it.texturePackPath }.toSet()
        val active = packages.filter { pkg ->
            pkg.jars.any { it.absolutePath in selected } || pkg.content.absolutePath in registeredPurePacks
        }
        val catalog = File(modFileList.parentFile, "${modFileList.name}.workshop")
        val entries = active.filter { it.workshop != null }
            .sortedWith(
                compareByDescending<InstalledModPackages.Installed> { it.workshop!!.updatedAt }
                    .thenByDescending { it.content.absolutePath.startsWith(steamWorkshopPrefix) }
            )
            .distinctBy { it.workshop!!.id }
        WorkshopJsonFileStore.writeAtomically(catalog, entries.joinToString("\n") { pkg ->
            val info = checkNotNull(pkg.workshop)
            listOf(info.id.toString(), info.title, pkg.content.absolutePath,
                (info.updatedAt / 1000L).toString(), info.tags.joinToString(",")).joinToString("\t") {
                Base64.getEncoder().encodeToString(it.toByteArray(Charsets.UTF_8))
            }
        })
        args.add("-Damethyst.mts.workshop_catalog=${catalog.absolutePath}")
        // The MTS cache names its package JARs by basename. Two isolated installs can
        // legitimately use the same name even when their ModTheSpire IDs differ.
        return selected.map { File(it).name.lowercase(java.util.Locale.ROOT) }.let { it.size != it.toSet().size } ||
            active.any { it.hasSidecars && it.jars.any { jar -> jar.absolutePath in selected } }
    }
}

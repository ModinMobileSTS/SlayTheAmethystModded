package io.stamethyst.backend.mods

import android.content.Context
import io.stamethyst.backend.workshop.WorkshopDownloadTaskStore
import io.stamethyst.backend.workshop.WorkshopInstalledContentKind
import io.stamethyst.backend.workshop.WorkshopMetadataStore
import io.stamethyst.backend.workshop.WorkshopPackageInstall
import io.stamethyst.backend.workshop.WorkshopPayloadReceipt
import io.stamethyst.config.RuntimePaths
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/** A Workshop ID identifies the item, but only an original file list establishes its layout. */
internal object LegacyWorkshopLayout {
    data class Item(
        val workshop: InstalledModPackages.WorkshopSource,
        val root: File,
        val metadata: File,
        val jars: Map<File, String>,
        val assets: Map<File, String>,
        val directories: List<String>,
    )

    fun find(context: Context, eligible: Map<File, String>): List<Item> {
        if (eligible.isEmpty()) return emptyList()
        val byPath = eligible.keys.associateBy(File::getAbsolutePath)
        val normalize = RuntimePaths.legacyStsPathNormalizer(context)
        val claims = WorkshopMetadataStore(context).list().filter {
            it.appId != 0u && it.publishedFileId != 0uL && it.contentKind == WorkshopInstalledContentKind.JarMod
        }.mapNotNull { record ->
            val raw = (listOf(record.localJarPath) + record.localJarPaths).filter(String::isNotBlank)
                .map { if (File(it).isAbsolute) normalize(it) else null }.distinct()
            val files = raw.map { byPath[it] ?: return@mapNotNull null }
            if (files.isEmpty()) null else record to files
        }
        if (claims.isEmpty()) return emptyList()
        val tasks by lazy {
            WorkshopDownloadTaskStore(context).list().associateBy { it.details.summary.appId to it.publishedFileId }
        }
        val duplicatedClaims = claims.flatMap { it.second }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        val installed = InstalledModPackages.list(context).mapNotNull { it.workshop?.let { s -> s.appId to s.id } }.toSet()
        return claims.mapNotNull { (record, files) ->
            val key = record.appId to record.publishedFileId
            if (record.updatedAtMillis <= 0 || files.any { it in duplicatedClaims } || key in installed) return@mapNotNull null
            val root = File(RuntimePaths.steamWorkshopContentDir(context), "${key.first}/${key.second}")
            val metadata = File(RuntimePaths.installedModPackagesDir(context), "steam-layout/${key.first}/${key.second}")
            if (present(root) || present(metadata)) return@mapNotNull null
            val receipt = WorkshopPayloadReceipt.read(context, key.first, key.second)
                ?.takeIf { it.updatedAt == record.updatedAtMillis }
            val details = if (receipt == null) tasks[key]?.details
                ?.takeIf { it.summary.updatedAtMillis == record.updatedAtMillis } else null
            val candidates = when {
                receipt != null -> receipt.files
                // Steam's direct-file mode is genuinely a single file; the published filename
                // is authoritative even if the old importer renamed that JAR.
                details != null && !details.fileUrl.isNullOrBlank() -> {
                    val filename = WorkshopPackageInstall.directDownloadName(details)
                        ?.takeIf(::safeWorkshopRelativePath) ?: return@mapNotNull null
                    listOf(WorkshopPayloadReceipt.Entry(filename, details.summary.fileSizeBytes))
                }
                else -> return@mapNotNull null
            }
            val originalJars = candidates.filter { it.path.endsWith(".jar", ignoreCase = true) }
            if (originalJars.size != files.size) return@mapNotNull null
            // Do not try to rename a legacy internal download onto the external volume.
            val rawRoots = listOf(RuntimePaths.workshopItemDir(context, key.first, key.second))
            val matches = if (originalJars.size == 1) {
                mapOf(files.single() to originalJars.single().path)
            } else {
                val inputById = files.associateBy { eligible.getValue(it) }
                if (inputById.size != files.size) return@mapNotNull null
                originalJars.map { original ->
                    val archive = originalFile(rawRoots, original) ?: return@mapNotNull null
                    val id = runCatching { MtsLaunchManifestValidator.resolveLaunchModId(archive) }.getOrNull()
                    (inputById[id] ?: return@mapNotNull null) to original.path
                }.toMap().takeIf { it.size == files.size } ?: return@mapNotNull null
            }
            val assets = (candidates - originalJars.toSet()).map { original ->
                (originalFile(rawRoots, original) ?: return@mapNotNull null) to original.path
            }.toMap()
            val tags = receipt?.tags ?: details?.let(WorkshopPackageInstall::source)?.tags.orEmpty()
            Item(
                InstalledModPackages.WorkshopSource(key.first, key.second, record.title, tags, record.updatedAtMillis),
                root, metadata, matches, assets, receipt?.directories.orEmpty(),
            )
        }
    }

    private fun originalFile(roots: List<File>, entry: WorkshopPayloadReceipt.Entry): File? =
        roots.firstNotNullOfOrNull { root ->
            val file = File(root, entry.path)
            file.takeIf {
                Files.isRegularFile(it.toPath(), NOFOLLOW_LINKS) && it.length() == entry.size &&
                    it.canonicalFile == File(root.canonicalFile, entry.path)
            }
        }
}

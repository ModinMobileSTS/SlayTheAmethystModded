package io.stamethyst.backend.launch

import android.content.Context
import io.stamethyst.backend.mods.InstalledModPackages
import io.stamethyst.backend.steamcloud.SteamCloudAuthStore
import io.stamethyst.backend.steamcloud.SteamFriendsStore
import io.stamethyst.backend.workshop.WorkshopContentPackageSelectionStore
import io.stamethyst.backend.workshop.WorkshopInstalledContentKind
import io.stamethyst.backend.workshop.WorkshopInstalledModRecord
import io.stamethyst.backend.workshop.WorkshopJsonFileStore
import io.stamethyst.backend.workshop.WorkshopMetadataStore
import io.stamethyst.config.RuntimePaths
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.Base64
import java.util.Locale

/**
 * Keeps standard Steam descriptor files and Linux Steam library-discovery manifests in sync
 * with the launcher's Steam-aligned layout (`sts/steamapps/common/SlayTheSpire` and
 * `sts/steamapps/workshop/content/646570/<id>`).
 *
 * Uses regular files rather than symlinks under `sts/home` so it works identically on Android's
 * FUSE external storage and never creates symlink cycles during backup or cleanup walks.
 * Unmigrated legacy mods (`mods_library/`, `mod_packages/workshop/`, `texPacks/`) remain
 * untouched and continue loading through the existing MTS mod-file-list and catalog pipeline.
 */
object SteamEnvironmentSync {
    const val STS_APP_ID = RuntimePaths.STEAM_STS_APP_ID
    private const val STS_APP_NAME = "Slay the Spire"
    private const val STS_INSTALL_DIR_NAME = "SlayTheSpire"
    private const val STS_DEFAULT_BUILD_ID = "10130779"
    private const val STEAM_STATE_FULLY_INSTALLED = "4"
    private const val STEAM_UNIVERSE_PUBLIC = "1"
    private const val LOCK_FILE_NAME = "steam_environment_sync"
    private const val DIR_SIZE_CACHE_FILE_NAME = "steam_workshop_size_cache.tsv"

    private val lock = Any()

    data class WorkshopManifestEntry(
        val publishedFileId: ULong,
        val sizeBytes: Long,
        val timeUpdatedSec: Long,
    )

    internal data class WorkshopCatalogEntry(
        val id: ULong,
        val title: String,
        val folder: File,
        val updatedSec: Long,
        val tags: String,
        val manifestFile: File?,
    )

    data class SyncResult(
        val appSizeOnDiskBytes: Long,
        val workshopItemCount: Int,
        val writtenFiles: List<File>,
    )

    private data class CachedDirSize(
        val stamp: String,
        val sizeBytes: Long,
    )

    @JvmStatic
    @Throws(IOException::class)
    fun syncForLaunch(context: Context): SyncResult =
        syncForLaunch(context, ::measureDirectoryBytes)

    @Throws(IOException::class)
    internal fun syncForLaunch(
        context: Context,
        measureDirectory: (File) -> Long,
    ): SyncResult {
        val lockFile = File(context.filesDir, LOCK_FILE_NAME)
        return WorkshopJsonFileStore.withFileLock(lockFile, lock) {
            syncLocked(context, measureDirectory)
        }
    }

    private fun syncLocked(
        context: Context,
        measureDirectory: (File) -> Long,
    ): SyncResult {
        val stsRoot = RuntimePaths.stsRoot(context)
        val desktopJar = RuntimePaths.importedStsJar(context)
        val appSizeBytes = desktopJar.takeIf(File::isFile)?.length()?.coerceAtLeast(0L) ?: 0L
        val appLastUpdatedSec = desktopJar.takeIf(File::isFile)
            ?.lastModified()
            ?.div(1000L)
            ?.coerceAtLeast(0L)
            ?: 0L

        val packages = runCatching { InstalledModPackages.list(context) }.getOrDefault(emptyList())
        val metadataRecords = runCatching { WorkshopMetadataStore(context).load() }.getOrDefault(emptyList())
        val sizeCacheFile = File(context.filesDir, DIR_SIZE_CACHE_FILE_NAME)
        val previousSizeCache = readDirSizeCache(sizeCacheFile)
        val nextSizeCache = LinkedHashMap<String, CachedDirSize>()

        fun cachedDirectoryBytes(dir: File, updatedSec: Long, manifestFile: File?): Long {
            val pathKey = dir.absolutePath
            val stamp = buildDirectorySizeStamp(dir, updatedSec, manifestFile)
            val cached = previousSizeCache[pathKey]
            val resolved = if (cached != null && cached.stamp == stamp) {
                cached.sizeBytes
            } else {
                measureDirectory(dir).coerceAtLeast(0L)
            }
            nextSizeCache[pathKey] = CachedDirSize(stamp = stamp, sizeBytes = resolved)
            return resolved
        }

        val disabledContentPackageIds = resolveDisabledContentPackageIds(
            context = context,
            packages = packages,
            metadataRecords = metadataRecords,
        )
        val workshopEntries = collectSteamLayoutWorkshopEntries(
            context = context,
            packages = packages,
            metadataRecords = metadataRecords,
            disabledContentPackageIds = disabledContentPackageIds,
            resolveSizeBytes = ::cachedDirectoryBytes,
        )
        val catalogEntries = collectWorkshopCatalogEntries(
            context = context,
            packages = packages,
            metadataRecords = metadataRecords,
            disabledContentPackageIds = disabledContentPackageIds,
        )
        val writtenFiles = ArrayList<File>(8)

        fun syncFile(target: File, content: String) {
            if (writeIfChangedAtomically(target, content)) {
                writtenFiles += target
            }
        }

        // 1. steam_appid.txt inside the Steam-aligned game working directory.
        syncFile(RuntimePaths.steamAppIdFile(context), "$STS_APP_ID\n")

        // 2. steamapps/appmanifest_646570.acf so SteamSearch and VDF-aware mods identify the app.
        syncFile(
            RuntimePaths.steamAppManifestFile(context, STS_APP_ID),
            buildAppManifestAcf(
                appId = STS_APP_ID,
                lastUpdatedSec = appLastUpdatedSec,
                sizeOnDiskBytes = appSizeBytes,
            ),
        )

        // 3. steamapps/workshop/appworkshop_646570.acf reflecting items physically present in
        //    steamapps/workshop/content/646570/<id>/.
        syncFile(
            RuntimePaths.steamWorkshopManifestFile(context, STS_APP_ID),
            buildAppWorkshopAcf(
                appId = STS_APP_ID,
                entries = workshopEntries,
            ),
        )

        // 3b. Full installed workshop catalog for the JVM SteamUGC emulation layer (includes both
        //     Steam-layout content trees and legacy mod_packages/workshop/ installs).
        syncFile(
            RuntimePaths.steamRuntimeWorkshopCatalogFile(context),
            buildRuntimeWorkshopCatalogTsv(
                catalogEntries = catalogEntries,
                steamEntries = workshopEntries,
                steamWorkshopPrefix = RuntimePaths.steamWorkshopContentDir(context).absolutePath + File.separator,
                resolveSizeBytes = ::cachedDirectoryBytes,
            ),
        )

        if (nextSizeCache != previousSizeCache) {
            runCatching { writeDirSizeCache(sizeCacheFile, nextSizeCache) }
        }

        // 4. libraryfolders.vdf in steamapps/ and standard Linux Steam discovery roots under stsHome.
        val libraryFoldersContent = buildLibraryFoldersVdf(
            libraryRootPath = stsRoot.absolutePath,
            appId = STS_APP_ID,
            appSizeOnDiskBytes = appSizeBytes,
        )
        syncFile(RuntimePaths.steamLibraryFoldersFile(context), libraryFoldersContent)
        syncFile(RuntimePaths.stsHomeSteamLibraryFoldersFile(context), libraryFoldersContent)
        syncFile(RuntimePaths.stsHomeSteamConfigLibraryFoldersFile(context), libraryFoldersContent)
        syncFile(RuntimePaths.stsHomeLocalShareSteamLibraryFoldersFile(context), libraryFoldersContent)

        // Standard Linux Steam uses capital "Steam" under ~/.local/share/Steam/steamapps, whereas
        // MTS SteamSearch checks lowercase ".local/share/steam/steamapps". On Android's
        // case-insensitive FUSE storage both resolve to the same file; on case-sensitive
        // filesystems write the capitalized copy as well.
        val capitalizedLocalShareVdf = File(
            RuntimePaths.stsHome(context),
            ".local/share/Steam/steamapps/libraryfolders.vdf",
        )
        if (!capitalizedLocalShareVdf.isFile || !isSameFile(
                capitalizedLocalShareVdf,
                RuntimePaths.stsHomeLocalShareSteamLibraryFoldersFile(context),
            )
        ) {
            syncFile(capitalizedLocalShareVdf, libraryFoldersContent)
        }

        return SyncResult(
            appSizeOnDiskBytes = appSizeBytes,
            workshopItemCount = workshopEntries.size,
            writtenFiles = writtenFiles,
        )
    }

    internal fun resolveDisabledContentPackageIds(
        context: Context,
        packages: List<InstalledModPackages.Installed>,
        metadataRecords: List<WorkshopInstalledModRecord>,
    ): Set<ULong> {
        val appIdUInt = STS_APP_ID.toUInt()
        val jarWorkshopIds = HashSet<ULong>()
        val contentPackageIds = HashSet<ULong>()
        packages.forEach { pkg ->
            val info = pkg.workshop ?: return@forEach
            if (info.appId != appIdUInt) return@forEach
            if (pkg.jars.isNotEmpty()) {
                jarWorkshopIds.add(info.id)
            } else {
                contentPackageIds.add(info.id)
            }
        }
        metadataRecords.forEach { record ->
            if (record.appId != appIdUInt) return@forEach
            if (record.contentKind == WorkshopInstalledContentKind.ContentPackage) {
                contentPackageIds.add(record.publishedFileId)
            } else {
                jarWorkshopIds.add(record.publishedFileId)
            }
        }
        contentPackageIds.removeAll(jarWorkshopIds)
        if (contentPackageIds.isEmpty()) return emptySet()
        val enabledIds = WorkshopContentPackageSelectionStore.readEnabledPublishedFileIds(context, appIdUInt)
        return contentPackageIds.filterNotTo(HashSet()) { it in enabledIds }
    }

    internal fun collectWorkshopCatalogEntries(
        context: Context,
        packages: List<InstalledModPackages.Installed> = runCatching { InstalledModPackages.list(context) }
            .getOrDefault(emptyList()),
        metadataRecords: List<WorkshopInstalledModRecord> = runCatching { WorkshopMetadataStore(context).load() }
            .getOrDefault(emptyList()),
        disabledContentPackageIds: Set<ULong> = resolveDisabledContentPackageIds(context, packages, metadataRecords),
    ): List<WorkshopCatalogEntry> {
        val appIdUInt = STS_APP_ID.toUInt()
        val steamWorkshopPrefix = RuntimePaths.steamWorkshopContentDir(context).absolutePath + File.separator
        val rowsById = LinkedHashMap<ULong, WorkshopCatalogEntry>()

        val eligiblePackages = packages
            .filter {
                it.workshop != null &&
                    it.workshop.appId == appIdUInt &&
                    it.content.isDirectory &&
                    it.workshop.id !in disabledContentPackageIds
            }
            .sortedWith(
                compareByDescending<InstalledModPackages.Installed> { it.workshop!!.updatedAt }
                    .thenByDescending { it.content.absolutePath.startsWith(steamWorkshopPrefix) }
            )
        for (pkg in eligiblePackages) {
            val info = pkg.workshop ?: continue
            if (rowsById.containsKey(info.id)) continue
            rowsById[info.id] = WorkshopCatalogEntry(
                id = info.id,
                title = info.title.ifBlank { "Workshop ${info.id}" },
                folder = pkg.content,
                updatedSec = (info.updatedAt / 1000L).coerceAtLeast(0L),
                tags = info.tags.joinToString(","),
                manifestFile = File(pkg.directory, "package.json"),
            )
        }

        val appContentDir = File(RuntimePaths.steamWorkshopContentDir(context), STS_APP_ID.toString())
        if (Files.isDirectory(appContentDir.toPath(), NOFOLLOW_LINKS)) {
            val metadataById = metadataRecords
                .filter { it.appId == appIdUInt }
                .associateBy { it.publishedFileId }
            appContentDir.listFiles().orEmpty()
                .asSequence()
                .filter { child ->
                    !child.name.startsWith(".") &&
                        Files.isDirectory(child.toPath(), NOFOLLOW_LINKS)
                }
                .mapNotNull { child ->
                    val id = child.name.toULongOrNull() ?: return@mapNotNull null
                    id to child
                }
                .sortedBy { it.first }
                .forEach { (id, dir) ->
                    if (id in disabledContentPackageIds || rowsById.containsKey(id)) return@forEach
                    val meta = metadataById[id]
                    val fallbackUpdatedSec = (dir.lastModified() / 1000L).coerceAtLeast(0L)
                    val updatedSec = meta?.updatedAtMillis
                        ?.div(1000L)
                        ?.takeIf { it > 0L }
                        ?: fallbackUpdatedSec
                    rowsById[id] = WorkshopCatalogEntry(
                        id = id,
                        title = meta?.title?.takeIf(String::isNotBlank) ?: "Workshop $id",
                        folder = dir,
                        updatedSec = updatedSec,
                        tags = "",
                        manifestFile = null,
                    )
                }
        }

        return rowsById.values.sortedBy(WorkshopCatalogEntry::id)
    }

    private fun collectSteamLayoutWorkshopEntries(
        context: Context,
        packages: List<InstalledModPackages.Installed>,
        metadataRecords: List<WorkshopInstalledModRecord>,
        disabledContentPackageIds: Set<ULong>,
        resolveSizeBytes: (dir: File, updatedSec: Long, manifestFile: File?) -> Long,
    ): List<WorkshopManifestEntry> {
        val appContentDir = File(RuntimePaths.steamWorkshopContentDir(context), STS_APP_ID.toString())
        if (!Files.isDirectory(appContentDir.toPath(), NOFOLLOW_LINKS)) {
            return emptyList()
        }
        val appIdUInt = STS_APP_ID.toUInt()
        val packageUpdatedSecById = HashMap<ULong, Long>()
        val packageManifestById = HashMap<ULong, File>()
        packages.forEach { pkg ->
            val workshop = pkg.workshop ?: return@forEach
            if (workshop.appId != appIdUInt) return@forEach
            val expectedContentDir = File(appContentDir, workshop.id.toString())
            if (isSamePath(pkg.content, expectedContentDir)) {
                val updatedSec = (workshop.updatedAt / 1000L).coerceAtLeast(0L)
                val existing = packageUpdatedSecById[workshop.id]
                if (existing == null || updatedSec > existing) {
                    packageUpdatedSecById[workshop.id] = updatedSec
                    packageManifestById[workshop.id] = File(pkg.directory, "package.json")
                }
            }
        }

        val metadataUpdatedSecById = HashMap<ULong, Long>()
        metadataRecords.forEach { record: WorkshopInstalledModRecord ->
            if (record.appId != appIdUInt) return@forEach
            val updatedSec = (record.updatedAtMillis / 1000L).coerceAtLeast(0L)
            val existing = metadataUpdatedSecById[record.publishedFileId]
            if (existing == null || updatedSec > existing) {
                metadataUpdatedSecById[record.publishedFileId] = updatedSec
            }
        }

        return appContentDir.listFiles().orEmpty()
            .asSequence()
            .filter { child ->
                !child.name.startsWith(".") &&
                    Files.isDirectory(child.toPath(), NOFOLLOW_LINKS)
            }
            .mapNotNull { child ->
                val publishedFileId = child.name.toULongOrNull() ?: return@mapNotNull null
                if (publishedFileId in disabledContentPackageIds) return@mapNotNull null
                val fallbackUpdatedSec = (child.lastModified() / 1000L).coerceAtLeast(0L)
                val updatedSec = packageUpdatedSecById[publishedFileId]
                    ?.takeIf { it > 0L }
                    ?: metadataUpdatedSecById[publishedFileId]?.takeIf { it > 0L }
                    ?: fallbackUpdatedSec
                WorkshopManifestEntry(
                    publishedFileId = publishedFileId,
                    sizeBytes = resolveSizeBytes(child, updatedSec, packageManifestById[publishedFileId]),
                    timeUpdatedSec = updatedSec,
                )
            }
            .sortedBy(WorkshopManifestEntry::publishedFileId)
            .toList()
    }

    internal fun appendSteamJvmProperties(context: Context, args: MutableList<String>) {
        val stsRoot = RuntimePaths.stsRoot(context)
        val gameDir = RuntimePaths.gameDir(context)
        val authSnapshot = runCatching { SteamCloudAuthStore.readSnapshot(context) }.getOrNull()
        val authenticatedSteamId = authSnapshot?.steamId64?.trim()
            ?.toLongOrNull()
            ?.takeIf(SteamFriendsStore::isIndividualSteamId)
        runCatching { SteamFriendsStore.ensureOwnerOrClear(context, authenticatedSteamId) }
        val steamId64 = authenticatedSteamId?.toString()
            ?: authSnapshot?.steamId64?.trim()
                ?.takeIf { it.toLongOrNull()?.let { id -> id > 0L } == true }
            ?: "76561198000000001"
        val selfCatalogName = authenticatedSteamId?.let { ownerId ->
            runCatching { SteamFriendsStore.read(context) }.getOrNull()
                ?.takeIf { it.ownerSteamId64 == ownerId }
                ?.friends
                ?.firstOrNull { it.steamId64 == ownerId }
                ?.personaName
                ?.trim()
                ?.takeIf(String::isNotEmpty)
        }
        val personaName = authSnapshot?.personaName?.trim()?.takeIf(String::isNotEmpty)
            ?: selfCatalogName
            ?: authSnapshot?.accountName?.trim()?.takeIf(String::isNotEmpty)
            ?: "Player"
        args.add("-Damethyst.steam.app_id=$STS_APP_ID")
        args.add("-Damethyst.steam.build_id=$STS_DEFAULT_BUILD_ID")
        args.add("-Damethyst.steam.game_dir=${gameDir.absolutePath}")
        args.add("-Damethyst.steam.sts_root=${stsRoot.absolutePath}")
        args.add(
            "-Damethyst.steam.workshop_catalog=" +
                RuntimePaths.steamRuntimeWorkshopCatalogFile(context).absolutePath
        )
        args.add(
            "-Damethyst.steam.friends_catalog=" +
                RuntimePaths.steamRuntimeFriendsCatalogFile(context).absolutePath
        )
        args.add(
            "-Damethyst.steam.avatar_dir=" +
                RuntimePaths.steamFriendAvatarCacheDir(context).absolutePath
        )
        args.add(
            "-Damethyst.steam.avatar_request_path=" +
                RuntimePaths.steamFriendAvatarRequestFile(context).absolutePath
        )
        args.add(
            "-Damethyst.steam.userstats_request_path=" +
                RuntimePaths.steamUserStatsRequestFile(context).absolutePath
        )
        args.add(
            "-Damethyst.steam.userstats_response_dir=" +
                RuntimePaths.steamUserStatsResponseDir(context).absolutePath
        )
        args.add(
            "-Damethyst.steam.leaderboard_upload_enabled=" +
                io.stamethyst.config.LauncherConfig.isSteamLeaderboardUploadEnabled(context)
        )
        args.add("-Damethyst.steam.steam_id=$steamId64")
        args.add("-Damethyst.steam.persona_name=$personaName")
        args.add("-Damethyst.steam.language=${mapLocaleToSteamLanguage(Locale.getDefault())}")
    }

    internal fun mapLocaleToSteamLanguage(locale: Locale?): String {
        if (locale == null) return "english"
        val lang = locale.language.lowercase(Locale.ROOT)
        val country = locale.country.uppercase(Locale.ROOT)
        val script = locale.script.lowercase(Locale.ROOT)
        return when (lang) {
            "zh" -> if (country in setOf("TW", "HK", "MO") || script == "hant") "tchinese" else "schinese"
            "ja" -> "japanese"
            "ko" -> "koreana"
            "fr" -> "french"
            "de" -> "german"
            "es" -> "spanish"
            "ru" -> "russian"
            "pt" -> if (country == "BR") "brazilian" else "portuguese"
            "it" -> "italian"
            "pl" -> "polish"
            "tr" -> "turkish"
            "th" -> "thai"
            "uk" -> "ukrainian"
            "vi" -> "vietnamese"
            else -> "english"
        }
    }

    private fun buildRuntimeWorkshopCatalogTsv(
        catalogEntries: List<WorkshopCatalogEntry>,
        steamEntries: List<WorkshopManifestEntry>,
        steamWorkshopPrefix: String,
        resolveSizeBytes: (dir: File, updatedSec: Long, manifestFile: File?) -> Long,
    ): String {
        val sizeById = steamEntries.associate { it.publishedFileId to it.sizeBytes }
        val encoder = Base64.getEncoder()
        return catalogEntries.joinToString("\n") { row ->
            val isSteamLayout = row.folder.absolutePath.startsWith(steamWorkshopPrefix)
            val sizeBytes = if (isSteamLayout) {
                sizeById[row.id] ?: resolveSizeBytes(row.folder, row.updatedSec, row.manifestFile)
            } else {
                resolveSizeBytes(row.folder, row.updatedSec, row.manifestFile)
            }
            listOf(
                row.id.toString(),
                row.title,
                row.folder.absolutePath,
                row.updatedSec.toString(),
                row.tags,
                sizeBytes.toString(),
            ).joinToString("\t") { field ->
                encoder.encodeToString(field.toByteArray(StandardCharsets.UTF_8))
            }
        }
    }

    private fun buildDirectorySizeStamp(dir: File, updatedSec: Long, manifestFile: File?): String {
        val dirMtime = dir.lastModified()
        val manifestMtime = manifestFile?.takeIf(File::isFile)?.lastModified() ?: -1L
        val manifestLen = manifestFile?.takeIf(File::isFile)?.length() ?: -1L
        return "$dirMtime|$updatedSec|$manifestMtime|$manifestLen"
    }

    private fun readDirSizeCache(cacheFile: File): Map<String, CachedDirSize> {
        if (!cacheFile.isFile) return emptyMap()
        val result = LinkedHashMap<String, CachedDirSize>()
        val decoder = Base64.getDecoder()
        runCatching {
            cacheFile.readLines(StandardCharsets.UTF_8).forEach { line ->
                if (line.isBlank()) return@forEach
                val parts = line.split('\t')
                if (parts.size != 3) return@forEach
                val path = runCatching { String(decoder.decode(parts[0]), StandardCharsets.UTF_8) }.getOrNull()
                    ?: return@forEach
                val size = parts[2].toLongOrNull()?.takeIf { it >= 0L } ?: return@forEach
                result[path] = CachedDirSize(stamp = parts[1], sizeBytes = size)
            }
        }
        return result
    }

    private fun writeDirSizeCache(cacheFile: File, cache: Map<String, CachedDirSize>) {
        val encoder = Base64.getEncoder()
        val content = cache.entries.joinToString("\n") { (path, entry) ->
            val encodedPath = encoder.encodeToString(path.toByteArray(StandardCharsets.UTF_8))
            "$encodedPath\t${entry.stamp}\t${entry.sizeBytes}"
        }
        WorkshopJsonFileStore.writeAtomically(cacheFile, content)
    }

    internal fun buildAppManifestAcf(
        appId: Int = STS_APP_ID,
        lastUpdatedSec: Long,
        sizeOnDiskBytes: Long,
        buildId: String = STS_DEFAULT_BUILD_ID,
    ): String = buildString {
        append("\"AppState\"\n")
        append("{\n")
        appendVdfField(1, "appid", appId.toString())
        appendVdfField(1, "Universe", STEAM_UNIVERSE_PUBLIC)
        appendVdfField(1, "name", STS_APP_NAME)
        appendVdfField(1, "StateFlags", STEAM_STATE_FULLY_INSTALLED)
        appendVdfField(1, "installdir", STS_INSTALL_DIR_NAME)
        appendVdfField(1, "LastUpdated", lastUpdatedSec.coerceAtLeast(0L).toString())
        appendVdfField(1, "SizeOnDisk", sizeOnDiskBytes.coerceAtLeast(0L).toString())
        appendVdfField(1, "buildid", buildId)
        appendVdfField(1, "AutoUpdateBehavior", "0")
        appendVdfField(1, "AllowOtherDownloadsWhileRunning", "0")
        appendVdfField(1, "ScheduledAutoUpdate", "0")
        append("}\n")
    }

    internal fun buildLibraryFoldersVdf(
        libraryRootPath: String,
        appId: Int = STS_APP_ID,
        appSizeOnDiskBytes: Long,
    ): String = buildString {
        append("\"libraryfolders\"\n")
        append("{\n")
        append("\t\"0\"\n")
        append("\t{\n")
        appendVdfField(2, "path", libraryRootPath)
        appendVdfField(2, "label", "")
        appendVdfField(2, "contentid", "0")
        appendVdfField(2, "totalsize", "0")
        appendVdfField(2, "update_clean_bytes_tally", "0")
        appendVdfField(2, "time_last_update_verified", "0")
        append("\t\t\"apps\"\n")
        append("\t\t{\n")
        appendVdfField(3, appId.toString(), appSizeOnDiskBytes.coerceAtLeast(0L).toString())
        append("\t\t}\n")
        append("\t}\n")
        append("}\n")
    }

    internal fun buildAppWorkshopAcf(
        appId: Int = STS_APP_ID,
        entries: List<WorkshopManifestEntry>,
    ): String {
        val sorted = entries.sortedBy(WorkshopManifestEntry::publishedFileId)
        val totalSize = sorted.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        val maxUpdatedSec = sorted.maxOfOrNull { it.timeUpdatedSec.coerceAtLeast(0L) } ?: 0L
        return buildString {
            append("\"AppWorkshop\"\n")
            append("{\n")
            appendVdfField(1, "appid", appId.toString())
            appendVdfField(1, "SizeOnDisk", totalSize.toString())
            appendVdfField(1, "NeedsUpdate", "0")
            appendVdfField(1, "NeedsDownload", "0")
            appendVdfField(1, "TimeLastUpdated", maxUpdatedSec.toString())
            appendVdfField(1, "TimeLastAppRan", "0")
            appendVdfField(1, "LastBuildID", "0")
            append("\t\"WorkshopItemsInstalled\"\n")
            append("\t{\n")
            for (entry in sorted) {
                append("\t\t\"").append(entry.publishedFileId).append("\"\n")
                append("\t\t{\n")
                appendVdfField(3, "size", entry.sizeBytes.coerceAtLeast(0L).toString())
                appendVdfField(3, "timeupdated", entry.timeUpdatedSec.coerceAtLeast(0L).toString())
                appendVdfField(3, "manifest", "0")
                append("\t\t}\n")
            }
            append("\t}\n")
            append("\t\"WorkshopItemDetails\"\n")
            append("\t{\n")
            for (entry in sorted) {
                append("\t\t\"").append(entry.publishedFileId).append("\"\n")
                append("\t\t{\n")
                appendVdfField(3, "manifest", "0")
                appendVdfField(3, "timeupdated", entry.timeUpdatedSec.coerceAtLeast(0L).toString())
                appendVdfField(3, "timetouched", entry.timeUpdatedSec.coerceAtLeast(0L).toString())
                append("\t\t}\n")
            }
            append("\t}\n")
            append("}\n")
        }
    }

    private fun StringBuilder.appendVdfField(indentTabs: Int, key: String, value: String) {
        repeat(indentTabs) { append('\t') }
        append('"').append(escapeVdfValue(key)).append("\"\t\t\"")
            .append(escapeVdfValue(value)).append("\"\n")
    }

    private fun escapeVdfValue(raw: String): String =
        raw.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\r", "")
            .replace("\n", "")
            .replace("\t", " ")

    private fun measureDirectoryBytes(root: File): Long {
        if (!Files.isDirectory(root.toPath(), NOFOLLOW_LINKS)) {
            return 0L
        }
        var total = 0L
        val stack = ArrayDeque<File>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val current = stack.removeLast()
            val children = current.listFiles() ?: continue
            for (child in children) {
                val path = child.toPath()
                if (Files.isSymbolicLink(path)) continue
                if (Files.isDirectory(path, NOFOLLOW_LINKS)) {
                    stack.addLast(child)
                } else if (Files.isRegularFile(path, NOFOLLOW_LINKS)) {
                    total += child.length().coerceAtLeast(0L)
                }
            }
        }
        return total
    }

    @Throws(IOException::class)
    private fun writeIfChangedAtomically(target: File, content: String): Boolean {
        if (Files.isRegularFile(target.toPath(), NOFOLLOW_LINKS)) {
            val existing = runCatching { target.readText(StandardCharsets.UTF_8) }.getOrNull()
            if (existing == content) {
                return false
            }
        }
        WorkshopJsonFileStore.writeAtomically(target, content)
        return true
    }

    private fun isSamePath(left: File, right: File): Boolean =
        runCatching { left.canonicalFile == right.canonicalFile }
            .getOrElse { left.absoluteFile == right.absoluteFile }

    private fun isSameFile(left: File, right: File): Boolean =
        runCatching { Files.isSameFile(left.toPath(), right.toPath()) }.getOrDefault(false)
}

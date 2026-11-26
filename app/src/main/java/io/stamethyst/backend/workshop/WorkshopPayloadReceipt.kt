package io.stamethyst.backend.workshop

import android.content.Context
import io.stamethyst.backend.mods.safeWorkshopRelativePath
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** The transport's list of original filenames, not a scan of the flattened mod library. */
internal object WorkshopPayloadReceipt {
    data class Entry(val path: String, val size: Long)
    data class Receipt(val updatedAt: Long, val tags: List<String>, val files: List<Entry>, val directories: List<String>)

    fun remember(
        context: Context,
        details: WorkshopItemDetails,
        artifacts: List<WorkshopDownloadedArtifact>,
        originalDirectories: List<String>?,
    ) {
        val directories = originalDirectories?.map { it.trimEnd('/') }?.distinct() ?: return
        if (directories.any { !safeWorkshopRelativePath(it) }) return
        val files = artifacts.map { Entry(it.relativePath, it.sizeBytes) }
        if (files.isEmpty() || files.any { !safeWorkshopRelativePath(it.path) || it.size < 0 } ||
            files.map(Entry::path).toSet().size != files.size) return
        // Older direct downloads could use the title as a guessed filename. Never certify a guess.
        if (!details.fileUrl.isNullOrBlank() &&
            (files.size != 1 || files.single().path != WorkshopPackageInstall.directDownloadName(details))) return
        val summary = details.summary
        val json = JSONObject().put("updatedAt", summary.updatedAtMillis)
            .put("tags", JSONArray(WorkshopPackageInstall.source(details).tags))
            .put("directories", JSONArray(directories))
            .put("files", JSONArray(files.map { JSONObject().put("path", it.path).put("size", it.size) }))
        WorkshopJsonFileStore.writeAtomically(file(context, summary.appId, summary.publishedFileId), json.toString())
    }

    fun read(context: Context, appId: UInt, id: ULong): Receipt? {
        val file = file(context, appId, id)
        if (!file.isFile) return null
        return runCatching {
            val json = JSONObject(file.readText())
            val tags = json.getJSONArray("tags")
            val files = json.getJSONArray("files")
            val dirs = json.getJSONArray("directories")
            val directories = (0 until dirs.length()).map(dirs::getString)
            val entries = (0 until files.length()).map { index ->
                files.getJSONObject(index).let { Entry(it.getString("path"), it.getLong("size")) }
            }
            if (entries.isEmpty() || entries.any { !safeWorkshopRelativePath(it.path) || it.size < 0 } ||
                entries.map(Entry::path).toSet().size != entries.size || directories.any { !safeWorkshopRelativePath(it) }) return null
            Receipt(json.getLong("updatedAt"), (0 until tags.length()).map(tags::getString), entries, directories)
        }.getOrNull()
    }

    private fun file(context: Context, appId: UInt, id: ULong) =
        File(context.filesDir, "workshop/payload-receipts/$appId/$id.json")
}

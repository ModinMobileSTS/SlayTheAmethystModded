package io.stamethyst.backend.workshop

import android.content.Context
import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.json.JSONArray
import org.json.JSONObject

/** Local, most-recent-first detail visits. Listing/searching/downloading alone is not a visit. */
internal class WorkshopBrowseHistoryStore(private val file: File) {
    constructor(context: Context) : this(File(context.applicationContext.filesDir, "workshop/browse-history.json"))

    fun list(): List<WorkshopItemSummary> = locked { read() }

    fun recordVisit(appId: UInt, publishedFileId: ULong, summary: WorkshopItemSummary? = null) = locked {
        require(appId > 0u && publishedFileId > 0uL)
        require(summary == null || summary.appId == appId && summary.publishedFileId == publishedFileId)
        val current = read()
        val previous = current.firstOrNull { it.appId == appId && it.publishedFileId == publishedFileId }
        val item = summary?.mergeHistorySummary(previous) ?: previous ?: WorkshopItemSummary(
            publishedFileId, appId, "Workshop $publishedFileId", "", "",
        )
        write(listOf(item) + current.filterNot { it.appId == appId && it.publishedFileId == publishedFileId })
    }

    /** Enrichment is not a visit: keep ordering, and never resurrect cleared/evicted entries. */
    fun updateSummary(summary: WorkshopItemSummary) = locked {
        val current = read()
        val updated = current.map { previous ->
            if (previous.appId == summary.appId && previous.publishedFileId == summary.publishedFileId) {
                summary.mergeHistorySummary(previous)
            } else previous
        }
        if (updated != current) write(updated)
    }

    fun clear() = locked {
        // A best-effort backup refresh is not sufficient: remove it explicitly, reporting failure.
        write(emptyList())
        Files.deleteIfExists(File(file.parentFile, "${file.name}.bak").toPath())
        Unit
    }

    private fun read(): List<WorkshopItemSummary> {
        val result = WorkshopJsonFileStore.readTextWithOutcome(file, emptyList()) { text ->
            val array = JSONArray(text)
            buildList {
                for (index in 0 until array.length()) {
                    val value = array.optJSONObject(index) ?: continue
                    val id = value.optString("publishedFileId").toULongOrNull()?.takeIf { it > 0uL } ?: continue
                    val appId = value.optString("appId").toUIntOrNull()?.takeIf { it > 0u } ?: continue
                    val rating = value.optJSONObject("rating")
                    val author = value.optJSONObject("author")
                    add(WorkshopItemSummary(
                        publishedFileId = id,
                        appId = appId,
                        title = value.optString("title").take(512),
                        previewUrl = value.optString("previewUrl"),
                        description = value.optString("description").take(1000),
                        authorName = value.optString("authorName"),
                        fileSizeBytes = value.optLong("fileSizeBytes"),
                        updatedAtMillis = value.optLong("updatedAtMillis"),
                        downloadCount = value.optLong("downloadCount"),
                        rating = rating?.let {
                            val score = it.optInt("score")
                            val maximum = it.optInt("maxScore", 5)
                            if (maximum > 0 && score in 1..maximum) WorkshopItemRating(score, maximum) else null
                        },
                        author = author?.let {
                            WorkshopAuthor(it.optString("name"), it.optString("profileUrl"),
                                it.optString("steamId").takeIf(String::isNotBlank), it.optString("avatarUrl"))
                        },
                    ))
                }
            }.distinctBy { it.appId to it.publishedFileId }.take(MAX_ENTRIES)
        }
        if (result is WorkshopJsonReadResult.ReadError) throw IOException("Could not read browsing history", result.cause)
        return result.valueOrDefault
    }

    private fun write(items: List<WorkshopItemSummary>) {
        val array = JSONArray()
        items.take(MAX_ENTRIES).forEach { item ->
            array.put(JSONObject()
                .put("publishedFileId", item.publishedFileId.toString())
                .put("appId", item.appId.toString())
                .put("title", item.title.take(512))
                .put("previewUrl", item.previewUrl)
                .put("description", item.description.take(1000))
                .put("authorName", item.authorName)
                .put("fileSizeBytes", item.fileSizeBytes)
                .put("updatedAtMillis", item.updatedAtMillis)
                .put("downloadCount", item.downloadCount)
                .put("rating", item.rating?.let { JSONObject().put("score", it.score).put("maxScore", it.maxScore) })
                .put("author", item.author?.let {
                    JSONObject().put("name", it.name).put("profileUrl", it.profileUrl)
                        .put("steamId", it.steamId).put("avatarUrl", it.avatarUrl)
                }))
        }
        WorkshopJsonFileStore.writeAtomically(file, array.toString())
    }

    private fun <T> locked(block: () -> T): T = WorkshopJsonFileStore.withFileLock(file, lock, block)

    companion object {
        internal const val MAX_ENTRIES = 200
        private val lock = Any()
    }
}

private fun WorkshopItemSummary.mergeHistorySummary(previous: WorkshopItemSummary?): WorkshopItemSummary = copy(
    title = title.ifBlank { previous?.title.orEmpty() },
    previewUrl = previewUrl.ifBlank { previous?.previewUrl.orEmpty() },
    description = description.ifBlank { previous?.description.orEmpty() },
    authorName = authorName.ifBlank { previous?.authorName.orEmpty() },
    fileSizeBytes = fileSizeBytes.takeIf { it > 0 } ?: previous?.fileSizeBytes ?: 0L,
    updatedAtMillis = updatedAtMillis.takeIf { it > 0 } ?: previous?.updatedAtMillis ?: 0L,
    downloadCount = downloadCount.takeIf { it > 0 } ?: previous?.downloadCount ?: 0L,
    rating = rating ?: previous?.rating,
    author = author ?: previous?.author,
)

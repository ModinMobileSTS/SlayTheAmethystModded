package io.stamethyst.backend.workshop

import android.content.Context
import io.stamethyst.config.RuntimePaths
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets

internal object TextureReplacerWorkshopInstaller {
    private val orderLock = Any()

    fun install(context: Context, details: WorkshopItemDetails, sourceDir: File): File {
        if (!sourceDir.isDirectory) {
            throw IOException("Missing workshop content directory: ${sourceDir.absolutePath}")
        }
        val targetDir = RuntimePaths.texturePackDir(context, details.summary.publishedFileId)
        replaceDirectory(sourceDir, targetDir)
        enableNewPack(context, details.summary.publishedFileId,
            details.summary.title.ifBlank { "Workshop ${details.summary.publishedFileId}" })
        return targetDir
    }

    fun enableNewPack(context: Context, publishedFileId: ULong, title: String) {
        val file = RuntimePaths.textureReplacerPackOrderFile(context)
        WorkshopJsonFileStore.withFileLock(file, orderLock) {
            ensurePackEnabled(file, publishedFileId.toString(), title)
        }
    }

    fun isPackEnabled(context: Context, publishedFileId: ULong): Boolean {
        val id = publishedFileId.toString()
        val packs = readPackOrder(RuntimePaths.textureReplacerPackOrderFile(context))
        return (0 until packs.length()).any { index ->
            val pack = packs.optJSONObject(index)
            pack?.optString("id") == id && pack.optBoolean("enabled", true)
        }
    }

    fun setPackEnabled(context: Context, publishedFileId: ULong, enabled: Boolean) {
        val file = RuntimePaths.textureReplacerPackOrderFile(context)
        val id = publishedFileId.toString()
        WorkshopJsonFileStore.withFileLock(file, orderLock) {
            val existing = readPackOrder(file)
            val updated = JSONArray()
            for (index in 0 until existing.length()) {
                val item = existing.optJSONObject(index) ?: continue
                if (item.optString("id") == id) item.put("enabled", enabled)
                updated.put(item)
            }
            writeAtomically(file, updated.toString(2))
        }
    }

    fun removePack(context: Context, publishedFileId: ULong) {
        val file = RuntimePaths.textureReplacerPackOrderFile(context)
        WorkshopJsonFileStore.withFileLock(file, orderLock) {
            if (!file.isFile) return@withFileLock
            val id = publishedFileId.toString()
            val existing = readPackOrder(file)
            val updated = JSONArray()
            for (index in 0 until existing.length()) {
                val item = existing.optJSONObject(index) ?: continue
                if (item.optString("id") != id) updated.put(item)
            }
            writeAtomically(file, updated.toString(2))
        }
    }

    private fun replaceDirectory(sourceDir: File, targetDir: File) {
        val parent = targetDir.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw IOException("Failed to create texture pack parent directory: ${parent.absolutePath}")
        }
        val tempDir = File(parent, "${targetDir.name}.tmp-${System.currentTimeMillis()}")
        if (tempDir.exists()) tempDir.deleteRecursively()
        if (!tempDir.mkdirs()) {
            throw IOException("Failed to create texture pack staging directory: ${tempDir.absolutePath}")
        }
        try {
            sourceDir.copyRecursively(tempDir, overwrite = true)
            if (targetDir.exists() && !targetDir.deleteRecursively()) {
                throw IOException("Failed to replace existing texture pack: ${targetDir.absolutePath}")
            }
            if (!tempDir.renameTo(targetDir)) {
                throw IOException("Failed to finalize texture pack install: ${targetDir.absolutePath}")
            }
        } catch (error: Throwable) {
            tempDir.deleteRecursively()
            throw error
        }
    }

    private fun ensurePackEnabled(file: File, id: String, name: String) {
        file.parentFile?.mkdirs()
        val existing = readPackOrder(file)
        val updated = JSONArray()
        var found = false
        for (index in 0 until existing.length()) {
            val item = existing.optJSONObject(index) ?: continue
            if (item.optString("id") == id) {
                found = true
                updated.put(
                    JSONObject(item.toString())
                        .put("id", id)
                        .put("name", item.optString("name").ifBlank { name })
                )
            } else {
                updated.put(item)
            }
        }
        if (!found) {
            updated.put(
                JSONObject()
                    .put("enabled", true)
                    .put("id", id)
                    .put("name", name)
            )
        }
        writeAtomically(file, updated.toString(2))
    }

    private fun readPackOrder(file: File): JSONArray {
        if (!file.isFile) return JSONArray()
        return runCatching {
            JSONArray(file.readText(StandardCharsets.UTF_8))
        }.getOrDefault(JSONArray())
    }

    private fun writeAtomically(file: File, text: String) {
        WorkshopJsonFileStore.writeAtomically(file, text)
    }
}

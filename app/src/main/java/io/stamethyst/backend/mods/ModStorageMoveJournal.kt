package io.stamethyst.backend.mods

import io.stamethyst.backend.workshop.WorkshopJsonFileStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.FileVisitResult.CONTINUE
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.attribute.BasicFileAttributes

/** Called under the mod storage lock. A single commit record decides rollback versus replay. */
internal class ModStorageMoveJournal(
    private val root: File,
    private val move: (File, File) -> Unit = ::moveModStoragePath,
) {
    data class Batch(
        val moves: List<Pair<File, File>>,
        val bindings: Map<String, String>,
        val removeOnAbort: List<File> = emptyList(),
        val removeOnCommit: List<File> = emptyList(),
        val installRecord: File? = null,
    )

    private val journal = File(root, ".workshop-storage-move.json")

    fun requireIdle() {
        if (present(journal)) throw IOException("A Workshop storage operation needs recovery")
    }

    fun execute(
        batch: Batch,
        prepare: () -> Unit = {},
        finishInstall: (File) -> Unit = { error("No Workshop install recovery handler") },
        rebind: (Map<String, String>) -> Unit,
    ) {
        requireIdle()
        if (batch.moves.isEmpty()) return
        val vacated = hashSetOf<File>()
        var chained = false
        batch.moves.forEach { (from, to) ->
            relative(from)
            relative(to)
            if (to in vacated) chained = true
            else if (present(to)) throw IOException("A file already exists at $to")
            vacated.add(from)
        }
        (batch.removeOnAbort + batch.removeOnCommit).forEach(::relative)
        write(batch, false, if (chained) 0 else null)
        try {
            prepare()
            batch.moves.forEachIndexed { index, (from, to) ->
                // Only attempted moves can be undone when a later destination existed initially.
                if (chained) write(batch, false, index + 1)
                move(from, to)
            }
            write(batch, true)
        } catch (error: Exception) {
            try { recover(finishInstall, rebind) } catch (recovery: Exception) { error.addSuppressed(recovery) }
            throw error
        }
        recover(finishInstall, rebind)
    }

    fun recover(
        finishInstall: (File) -> Unit = { error("No Workshop install recovery handler") },
        rebind: (Map<String, String>) -> Unit,
    ) {
        if (!present(journal)) return
        if (!Files.isRegularFile(journal.toPath(), NOFOLLOW_LINKS)) throw IOException("Invalid mod storage journal")
        val state = JSONObject(journal.readText())
        val bindings = state.getJSONArray("bindings").pairs().associate { (from, to) ->
            path(from).absolutePath to path(to).absolutePath
        }
        if (state.getBoolean("committed")) {
            rebind(bindings)
            val install = state.optString("install")
            if (install.isNotEmpty() && present(path(install))) finishInstall(path(install))
            cleanup(state.getJSONArray("commit"))
        } else {
            val moves = state.getJSONArray("moves").pairs()
            for (index in state.optInt("attempted", moves.size) - 1 downTo 0) {
                val (from, to) = moves[index]
                val source = path(from)
                val target = path(to)
                if (present(target)) {
                    if (present(source)) {
                        // A target occupied before prepare is not ours; keep both intact.
                        throw IOException("Conflicting paths during mod storage recovery: $source")
                    }
                    move(target, source)
                }
                if (state.has("attempted")) writeState(state.put("attempted", index))
            }
            cleanup(state.getJSONArray("abort"))
        }
        if (!journal.delete()) throw IOException("Cannot remove $journal")
    }

    private fun cleanup(files: JSONArray) {
        for (index in 0 until files.length()) {
            deleteModStorageTree(path(files.getString(index)))
        }
    }

    internal fun ownsStage(stage: File): Boolean {
        if (!present(journal)) return false
        return runCatching {
            val abort = JSONObject(journal.readText()).getJSONArray("abort")
            (0 until abort.length()).any { abort.getString(it) == relative(stage) }
        }.getOrDefault(true)
    }

    private fun write(batch: Batch, committed: Boolean, attempted: Int? = null) {
        val state = JSONObject().put("committed", committed)
            .put("moves", JSONArray(batch.moves.map { (from, to) -> JSONArray(listOf(relative(from), relative(to))) }))
            .put("bindings", JSONArray(batch.bindings.map { (from, to) -> JSONArray(listOf(relative(File(from)), relative(File(to)))) }))
            .put("abort", JSONArray(batch.removeOnAbort.map(::relative)))
            .put("commit", JSONArray(batch.removeOnCommit.map(::relative)))
        batch.installRecord?.let { state.put("install", relative(it)) }
        attempted?.let { state.put("attempted", it) }
        writeState(state)
    }

    private fun writeState(state: JSONObject) {
        val temp = File(root, "${journal.name}.tmp")
        try {
            FileOutputStream(temp).use {
                it.write(state.toString().toByteArray(Charsets.UTF_8))
                it.fd.sync()
            }
            Files.move(temp.toPath(), journal.toPath(), ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    private fun JSONArray.pairs(): List<Pair<String, String>> = (0 until length()).map {
        getJSONArray(it).let { pair -> pair.getString(0) to pair.getString(1) }
    }

    private fun relative(file: File): String = file.relativeTo(root).invariantSeparatorsPath.also { path(it) }

    private fun path(relative: String): File {
        if (!safeWorkshopRelativePath(relative)) throw IOException("Invalid mod storage path: $relative")
        val result = File(root, relative)
        if (result.canonicalFile != File(root.canonicalFile, relative)) {
            throw IOException("Redirected mod storage path: $result")
        }
        return result
    }
}

internal fun present(file: File): Boolean = Files.exists(file.toPath(), NOFOLLOW_LINKS)

/** Delete bottom-up without buffering the tree or following symbolic links. */
internal fun deleteModStorageTree(root: File) {
    if (!present(root)) return
    Files.walkFileTree(root.toPath(), object : SimpleFileVisitor<Path>() {
        override fun visitFile(file: Path, attrs: BasicFileAttributes) = CONTINUE.also { Files.delete(file) }

        override fun postVisitDirectory(dir: Path, exc: IOException?) = CONTINUE.also {
            if (exc != null) throw exc
            Files.delete(dir)
        }
    })
}

internal fun moveModStoragePath(source: File, target: File) {
    if (present(target)) throw IOException("A file already exists at $target")
    Files.move(source.toPath(), target.toPath(), ATOMIC_MOVE)
}

internal fun safeWorkshopRelativePath(path: String): Boolean =
    path.split('/').none { it.isEmpty() || it == "." || it == ".." } &&
        path.none { it == '\\' || it.isISOControl() }

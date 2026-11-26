package io.stamethyst.backend.mods

import android.content.Context
import io.stamethyst.backend.workshop.WorkshopJsonFileStore
import java.io.File
import org.json.JSONObject

/** Records the storage keys that an import replaces so user state can follow the new jar. */
internal class ModSelectionReplacementStore(context: Context) {
    private val file = File(context.filesDir, "mod_selection_replacements.json")

    fun load(): Map<String, String> = WorkshopJsonFileStore.withFileLock(file, lock) { read() }

    fun record(sourcePath: String, targetPath: String) = recordAll(mapOf(sourcePath to targetPath))

    fun recordAll(moves: Map<String, String>) = WorkshopJsonFileStore.withFileLock(file, lock) {
        val actual = moves.filter { it.key != it.value }
        if (actual.isEmpty()) return@withFileLock
        val existing = read()
        val replacements = existing.toMutableMap()
        // Unique import filenames can be reused by a later update. The new target is now a
        // live key, not an alias, and older aliases should point straight to the latest jar.
        replacements.keys.removeAll(actual.values.toSet())
        replacements.replaceAll { _, value -> actual[value] ?: value }
        replacements.putAll(actual)
        if (existing != replacements) WorkshopJsonFileStore.writeAtomically(file, JSONObject(replacements).toString())
    }

    private fun read(): Map<String, String> = WorkshopJsonFileStore.readJsonOrDefault(file, emptyMap()) { text ->
        val json = JSONObject(text)
        json.keys().asSequence().associateWith { json.getString(it) }
    }

    private companion object {
        val lock = Any()
    }
}

internal fun rebindReplacedModSelection(
    selection: Collection<String>,
    installedKeys: Set<String>,
    replacements: Map<String, String>,
): Set<String> = selection.mapTo(LinkedHashSet()) { key ->
    resolveReplacedModKey(key, installedKeys, replacements)
}

internal fun resolveReplacedModKey(
    key: String,
    installedKeys: Set<String>,
    replacements: Map<String, String>,
): String {
    if (key in installedKeys || key !in replacements) return key
    var current = key
    val visited = HashSet<String>()
    while (current !in installedKeys && visited.add(current)) {
        current = replacements[current] ?: break
    }
    return current
}

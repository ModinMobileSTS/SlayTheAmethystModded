package io.stamethyst.backend.mods.importing

import io.stamethyst.backend.mods.MtsLaunchManifestValidator
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

internal object LocalModArchive {
    private const val MAX_BYTES = 2L * 1024 * 1024 * 1024
    private const val MAX_ENTRIES = 50_000

    fun extract(archive: File, root: File): List<File> {
        val result = mutableListOf<File>()
        val seen = hashSetOf<String>()
        var extracted = 0L
        ZipFile(archive).use { zip ->
            if (zip.size() > MAX_ENTRIES) throw IOException("Too many mod archive entries")
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val name = entry.name.removeSuffix("/")
                if (name.split('/').any { it.isEmpty() || it == ".." || it == "." } ||
                    name.any { it == '\\' || it == '\r' || it == '\n' || it == '\u0000' } || !seen.add(name)) {
                    throw IOException("Invalid or duplicate mod archive entry: $name")
                }
                val file = File(root, name)
                if (entry.isDirectory) {
                    if (!file.isDirectory && !file.mkdirs()) throw IOException("Cannot create $file")
                } else {
                    file.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { input ->
                        file.outputStream().buffered().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                extracted += count
                                if (extracted > MAX_BYTES) throw IOException("Mod archive exceeds extraction limit")
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                    if (file.extension.equals("jar", ignoreCase = true) &&
                        runCatching { MtsLaunchManifestValidator.resolveLaunchModId(file).isNotBlank() }.getOrDefault(false)) {
                        result.add(file)
                    }
                }
            }
        }
        return result
    }
}

package io.stamethyst.backend.workshop

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

internal sealed class WorkshopJsonReadResult<out T> {
    data class Success<T>(val value: T) : WorkshopJsonReadResult<T>()
    data class Missing<T>(val defaultValue: T) : WorkshopJsonReadResult<T>()
    data class Corrupt<T>(val defaultValue: T, val cause: Throwable) : WorkshopJsonReadResult<T>()
    data class ReadError<T>(
        val defaultValue: T,
        val cause: Throwable,
        val recoveredFallback: T? = null,
    ) : WorkshopJsonReadResult<T>()

    val valueOrDefault: T
        get() = when (this) {
            is Success -> value
            is Missing -> defaultValue
            is Corrupt -> defaultValue
            is ReadError -> recoveredFallback ?: defaultValue
        }
}

internal object WorkshopJsonFileStore {
    @Volatile
    internal var textReader: (File) -> String = { it.readText(StandardCharsets.UTF_8) }

    fun <T> withFileLock(file: File, inMemoryLock: Any, block: () -> T): T = synchronized(inMemoryLock) {
        file.parentFile?.mkdirs()
        val lockFile = File(file.parentFile, "${file.name}.lock")
        // Clear any stale interrupt flag while acquiring/holding the short metadata file lock so
        // cancellation/pause cleanup cannot fail mid-transaction with ClosedByInterruptException.
        val wasInterrupted = Thread.interrupted()
        try {
            RandomAccessFile(lockFile, "rw").channel.use { channel ->
                channel.lock().use { block() }
            }
        } finally {
            if (wasInterrupted) {
                Thread.currentThread().interrupt()
            }
        }
    }

    fun hasPrimaryOrBackup(file: File): Boolean = file.isFile || backupFile(file).isFile

    fun <T> readJsonOrDefault(file: File, defaultValue: T, parse: (String) -> T): T {
        return readTextOrDefault(file, defaultValue, parse)
    }

    fun <T> readTextOrDefault(file: File, defaultValue: T, parse: (String) -> T): T {
        return readTextWithOutcome(file, defaultValue, parse).valueOrDefault
    }

    fun <T> readTextWithOutcome(
        file: File,
        defaultValue: T,
        parse: (String) -> T,
    ): WorkshopJsonReadResult<T> {
        val primaryExists = file.exists()
        var primaryReadError: Throwable? = null
        var primaryParseError: Throwable? = null

        if (primaryExists) {
            if (!file.isFile) {
                primaryReadError = IOException("Expected regular file: ${file.absolutePath}")
            } else {
                val primaryText = try {
                    textReader(file)
                } catch (error: Throwable) {
                    if (error is Error) throw error
                    primaryReadError = error
                    null
                }
                if (primaryText != null) {
                    try {
                        return WorkshopJsonReadResult.Success(parse(primaryText))
                    } catch (error: Throwable) {
                        if (error is Error) throw error
                        primaryParseError = error
                    }
                }
            }
        }

        val backup = backupFile(file)
        if (backup.isFile) {
            val backupText = runCatching { textReader(backup) }.getOrNull()
            if (backupText != null) {
                val recovered = runCatching { parse(backupText) }
                if (recovered.isSuccess) {
                    val value = recovered.getOrThrow()
                    if (primaryReadError != null) {
                        // Primary could not be read due to a transient I/O error. Do not
                        // quarantine or overwrite it with a potentially older backup.
                        return WorkshopJsonReadResult.ReadError(
                            defaultValue = defaultValue,
                            cause = primaryReadError,
                            recoveredFallback = value,
                        )
                    }
                    if (primaryParseError != null) {
                        quarantineCorrupt(file)
                    }
                    runCatching { writeAtomically(file, backupText, updateBackup = false) }
                    return WorkshopJsonReadResult.Success(value)
                }
            }
        }

        if (primaryReadError != null) {
            return WorkshopJsonReadResult.ReadError(defaultValue = defaultValue, cause = primaryReadError)
        }
        if (primaryParseError != null) {
            quarantineCorrupt(file)
            return WorkshopJsonReadResult.Corrupt(defaultValue = defaultValue, cause = primaryParseError)
        }
        return WorkshopJsonReadResult.Missing(defaultValue)
    }

    fun <T> readFileOrDefault(file: File, defaultValue: T, parse: (File) -> T): T {
        return readFileWithOutcome(file, defaultValue, parse).valueOrDefault
    }

    fun <T> readFileWithOutcome(
        file: File,
        defaultValue: T,
        parse: (File) -> T,
    ): WorkshopJsonReadResult<T> {
        val primaryExists = file.exists()
        var primaryReadError: Throwable? = null
        var primaryParseError: Throwable? = null

        if (primaryExists) {
            if (!file.isFile) {
                primaryReadError = IOException("Expected regular file: ${file.absolutePath}")
            } else {
                try {
                    return WorkshopJsonReadResult.Success(parse(file))
                } catch (error: Throwable) {
                    if (error is Error) throw error
                    if (error.isTransientFileReadError()) {
                        primaryReadError = error
                    } else {
                        primaryParseError = error
                    }
                }
            }
        }

        val backup = backupFile(file)
        if (backup.isFile) {
            val recovered = runCatching { parse(backup) }
            if (recovered.isSuccess) {
                val value = recovered.getOrThrow()
                if (primaryReadError != null) {
                    return WorkshopJsonReadResult.ReadError(
                        defaultValue = defaultValue,
                        cause = primaryReadError,
                        recoveredFallback = value,
                    )
                }
                if (primaryParseError != null) {
                    quarantineCorrupt(file)
                }
                runCatching { copyAtomicallyWithSync(backup, file) }
                return WorkshopJsonReadResult.Success(value)
            }
        }

        if (primaryReadError != null) {
            return WorkshopJsonReadResult.ReadError(defaultValue = defaultValue, cause = primaryReadError)
        }
        if (primaryParseError != null) {
            quarantineCorrupt(file)
            return WorkshopJsonReadResult.Corrupt(defaultValue = defaultValue, cause = primaryParseError)
        }
        return WorkshopJsonReadResult.Missing(defaultValue)
    }

    fun writeAtomically(file: File, text: String) {
        writeAtomically(file, text, updateBackup = true)
    }

    private fun writeAtomically(file: File, text: String, updateBackup: Boolean) {
        val parent = file.parentFile ?: return
        parent.mkdirs()
        if (updateBackup && file.isFile && file.length() > 0L) {
            runCatching { copyAtomicallyWithSync(file, backupFile(file)) }
        }
        val tempFile = File(parent, "${file.name}.${System.nanoTime()}.${Thread.currentThread().id}.tmp")
        try {
            writeBytesWithSync(tempFile, text.toByteArray(StandardCharsets.UTF_8))
            moveReplacing(tempFile, file)
            syncDirectoryBestEffort(parent)
        } catch (error: Throwable) {
            runCatching { tempFile.delete() }
            throw error
        }
    }

    private fun copyAtomicallyWithSync(source: File, target: File) {
        val parent = target.parentFile ?: return
        parent.mkdirs()
        val bytes = source.readBytes()
        if (bytes.isEmpty()) return
        val tempFile = File(parent, "${target.name}.${System.nanoTime()}.${Thread.currentThread().id}.tmp")
        try {
            writeBytesWithSync(tempFile, bytes)
            moveReplacing(tempFile, target)
            syncDirectoryBestEffort(parent)
        } catch (error: Throwable) {
            runCatching { tempFile.delete() }
            throw error
        }
    }

    private fun writeBytesWithSync(target: File, bytes: ByteArray) {
        FileOutputStream(target, false).use { output ->
            output.write(bytes)
            output.flush()
            output.fd.sync()
        }
    }

    private fun syncDirectoryBestEffort(directory: File) {
        runCatching {
            FileChannel.open(directory.toPath(), StandardOpenOption.READ).use { channel ->
                channel.force(true)
            }
        }
    }

    private fun moveReplacing(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun quarantineCorrupt(file: File) {
        if (!file.isFile) return
        val corruptFile = File(file.parentFile, "${file.name}.corrupt.${System.currentTimeMillis()}")
        runCatching {
            Files.move(file.toPath(), corruptFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }.onFailure {
            runCatching { file.copyTo(corruptFile, overwrite = true) }
        }
    }

    private fun backupFile(file: File): File = File(file.parentFile, "${file.name}.bak")

    private fun Throwable.isTransientFileReadError(): Boolean {
        if (this is SecurityException) return true
        if (this !is IOException) return false
        val className = javaClass.name
        // android.util.MalformedJsonException / JsonSyntax-style IOExceptions indicate corrupt
        // content rather than a transient filesystem read failure.
        return !className.endsWith("MalformedJsonException")
    }
}

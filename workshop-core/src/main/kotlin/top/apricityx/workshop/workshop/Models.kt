package top.apricityx.workshop.workshop

import kotlinx.serialization.Serializable
import java.io.File

data class WorkshopDownloadRequest(
    val appId: UInt,
    val publishedFileId: ULong,
    val outputDir: File,
    /** When set, keep downloader files outside the payload and require exact original paths. */
    val workDir: File? = null,
    /** Only for an empty disposable payload; deliberately does not support resume. */
    val writeChunksDirectly: Boolean = false,
    /**
     * Optional metadata already resolved by the caller (e.g. detail screen or service prefetch).
     * Ignored when [workDir] is set so exact migrations always fetch fresh Steam metadata.
     */
    val preResolvedItem: ResolvedWorkshopItem? = null,
)

@Serializable
enum class DownloadState {
    Idle,
    Resolving,
    Connecting,
    Downloading,
    Paused,
    Success,
    Failed,
}

data class DownloadedFileInfo(
    val relativePath: String,
    val sizeBytes: Long,
    val modifiedEpochMillis: Long,
)

sealed interface DownloadEvent {
    data class StateChanged(val state: DownloadState) : DownloadEvent
    data class LogAppended(val line: String) : DownloadEvent
    data class Progress(
        val writtenBytes: Long,
        val totalBytes: Long?,
        val completedChunks: Int? = null,
        val totalChunks: Int? = null,
        val completedFiles: Int? = null,
        val totalFiles: Int? = null,
        /** Payload received / bytes written this attempt; unlike writtenBytes, excludes reused data. */
        val receivedBytes: Long? = null,
        val diskWriteBytes: Long? = null,
        /** Logical write work (including reused data), distinct from physical I/O for speed. */
        val writeProgressBytes: Long = writtenBytes,
        val writeTotalBytes: Long? = totalBytes,
    ) : DownloadEvent
    data class FileCompleted(val file: DownloadedFileInfo) : DownloadEvent
    data class Completed(
        val files: List<DownloadedFileInfo>,
        /** null when the transport cannot attest to the entire original tree. */
        val originalDirectories: List<String>? = null,
    ) : DownloadEvent
    data class Failed(val message: String) : DownloadEvent
}

sealed interface ResolvedWorkshopItem {
    val title: String
    val metadataJson: String

    data class DirectUrlItem(
        val fileName: String,
        val fileUrl: String,
        val size: Long?,
        override val title: String,
        override val metadataJson: String,
    ) : ResolvedWorkshopItem

    data class UgcManifestItem(
        val manifestId: ULong,
        val depotId: UInt,
        override val title: String,
        override val metadataJson: String,
    ) : ResolvedWorkshopItem
}

open class WorkshopDownloadException(message: String, cause: Throwable? = null) : Exception(message, cause)

internal class WorkshopSteamConnectionException(
    message: String,
    cause: Throwable? = null,
) : WorkshopDownloadException(message, cause)

internal class MissingWorkshopDepotKeyException(
    message: String,
    cause: Throwable? = null,
) : WorkshopDownloadException(message, cause)

/** Steam temporarily rejected the CM login because the client is rate limited. */
class WorkshopSteamRateLimitedException(cause: Throwable? = null) : Exception(
    "Steam temporarily rate limited workshop downloads",
    cause,
)

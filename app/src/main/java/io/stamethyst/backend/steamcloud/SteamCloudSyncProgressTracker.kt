package io.stamethyst.backend.steamcloud

import kotlin.math.roundToLong

/**
 * Computes real, strictly monotonic overall synchronization progress from actual transfer bytes,
 * completed file RPCs, and final verification/commit steps once the sync plan is known.
 */
internal class SteamCloudSyncProgressTracker(
    downloads: List<SteamCloudRemoteOnlyChange>,
    uploads: List<SteamCloudUploadCandidate>,
    deletes: List<SteamCloudRemoteDeleteCandidate>,
    private val hasRemoteWrites: Boolean,
) {
    private val downloadWeights: LongArray = LongArray(downloads.size) { index ->
        val remote = downloads[index].currentRemote
        if (remote?.isLive == true) RPC_OVERHEAD_WEIGHT + remote.rawSize.coerceAtLeast(0L)
        else LOCAL_FILE_WEIGHT
    }
    private val uploadWeights: LongArray = LongArray(uploads.size) { index ->
        RPC_OVERHEAD_WEIGHT + uploads[index].fileSize.coerceAtLeast(0L)
    }
    private val deleteWeight: Long = RPC_OVERHEAD_WEIGHT
    private val verifyWeight: Long = if (hasRemoteWrites) RPC_OVERHEAD_WEIGHT else 0L
    private val commitTailWeight: Long = LOCAL_COMMIT_STEPS * LOCAL_COMMIT_STEP_WEIGHT

    private val totalWeight: Long = (
        downloadWeights.sum() +
            uploadWeights.sum() +
            deletes.size.toLong() * deleteWeight +
            verifyWeight +
            commitTailWeight
        ).coerceAtLeast(1L)

    private var completedWeight: Long = 0L
    private var activePartialWeight: Long = 0L
    private var maxReportedPercent: Int = 0
    private var verifyCompleted: Boolean = false
    private var commitStepsCompleted: Int = 0

    fun currentPercent(): Int {
        val effective = (completedWeight + activePartialWeight).coerceIn(0L, totalWeight)
        val raw = ((effective * 100L) / totalWeight).toInt().coerceIn(0, 100)
        if (raw > maxReportedPercent) {
            maxReportedPercent = raw
        }
        return maxReportedPercent
    }

    fun onDownloadBytes(index: Int, transferredBytes: Long, totalBytes: Long): Int {
        val weight = downloadWeights.getOrNull(index) ?: 0L
        activePartialWeight = computeHttpPartialWeight(weight, transferredBytes, totalBytes)
        return currentPercent()
    }

    fun onDownloadCompleted(index: Int): Int {
        activePartialWeight = 0L
        completedWeight = (completedWeight + (downloadWeights.getOrNull(index) ?: 0L)).coerceAtMost(totalWeight)
        return currentPercent()
    }

    fun onUploadBytes(index: Int, transferredBytes: Long, totalBytes: Long): Int {
        val weight = uploadWeights.getOrNull(index) ?: 0L
        activePartialWeight = computeHttpPartialWeight(weight, transferredBytes, totalBytes)
        return currentPercent()
    }

    fun onUploadCompleted(index: Int): Int {
        activePartialWeight = 0L
        completedWeight = (completedWeight + (uploadWeights.getOrNull(index) ?: 0L)).coerceAtMost(totalWeight)
        return currentPercent()
    }

    fun onDeleteCompleted(): Int {
        activePartialWeight = 0L
        completedWeight = (completedWeight + deleteWeight).coerceAtMost(totalWeight)
        return currentPercent()
    }

    fun onVerifyRemoteCompleted(): Int {
        if (!verifyCompleted && hasRemoteWrites) {
            verifyCompleted = true
            activePartialWeight = 0L
            completedWeight = (completedWeight + verifyWeight).coerceAtMost(totalWeight)
        }
        return currentPercent()
    }

    fun onCommitStepCompleted(stepNumber: Int): Int {
        val targetStep = stepNumber.coerceIn(0, LOCAL_COMMIT_STEPS)
        if (targetStep > commitStepsCompleted) {
            val delta = (targetStep - commitStepsCompleted).toLong() * LOCAL_COMMIT_STEP_WEIGHT
            commitStepsCompleted = targetStep
            activePartialWeight = 0L
            completedWeight = (completedWeight + delta).coerceAtMost(totalWeight)
        }
        return currentPercent()
    }

    private fun computeHttpPartialWeight(itemWeight: Long, transferredBytes: Long, totalBytes: Long): Long {
        if (itemWeight <= 0L || totalBytes <= 0L || transferredBytes <= 0L) return 0L
        val fraction = (transferredBytes.toDouble() / totalBytes.toDouble()).coerceIn(0.0, 1.0)
        // Reserve the final 15% of each file's weight for post-HTTP commit/verification.
        return (itemWeight.toDouble() * HTTP_TRANSFER_PORTION * fraction).roundToLong()
    }

    companion object {
        internal const val RPC_OVERHEAD_WEIGHT: Long = 32L * 1024L
        internal const val LOCAL_FILE_WEIGHT: Long = 4L * 1024L
        internal const val LOCAL_COMMIT_STEP_WEIGHT: Long = 8L * 1024L
        internal const val LOCAL_COMMIT_STEPS: Int = 4
        private const val HTTP_TRANSFER_PORTION: Double = 0.85
    }
}

package io.stamethyst.ui.workshop

import io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus as Status
import io.stamethyst.backend.workshop.WorkshopItemDetails
import io.stamethyst.backend.workshop.WorkshopItemSummary
import org.junit.Assert.*
import org.junit.Test

class WorkshopTransferPresentationTest {
    private fun task(id: Int, status: Status = Status.Downloading): WorkshopDownloadTaskUi {
        val key = id.toULong()
        val title = "Mod $id"
        return WorkshopDownloadTaskUi(key, title, status, "", id.toLong(), WorkshopItemDetails(
            summary = WorkshopItemSummary(appId = 646570u, publishedFileId = key, title = title, previewUrl = "", description = ""),
        ))
    }

    @Test fun parallelWorkersKeepSeparateCardsAndDoNotSwapOnProgress() {
        val tasks = listOf(task(8), task(3), task(7, Status.Queued), task(6, Status.Resolving),
            task(2, Status.Failed), task(5, Status.Queued), task(4, Status.Completed), task(9, Status.Paused))
        val before = downloadSections(tasks)
        assertEquals(listOf(3uL, 6uL, 8uL, 9uL), before.transfers.map { it.publishedFileId })
        assertEquals(listOf(5uL, 7uL), before.queue.map { it.publishedFileId })
        assertEquals(listOf(2uL), before.attention.map { it.publishedFileId })
        assertEquals(listOf(4uL), before.history.map { it.publishedFileId })
        val after = downloadSections(tasks.reversed().map { it.copy(updatedAtMillis = 100 - it.updatedAtMillis) })
        assertEquals(before.transfers.map { it.title }, after.transfers.map { it.title })
    }

    @Test fun simultaneousDownloadsUseIndependentPayloadAndWriteCounters() {
        val sample = TransferSampler()
        val a = task(1).copy(downloadedBytes = 900, receivedBytes = 100, diskWriteBytes = 200)
        val b = task(2).copy(receivedBytes = 0, diskWriteBytes = 0)
        sample.sample(listOf(a, b), 0)
        // Reusing cached chunks increases logical progress, but not received or written bytes.
        val cached = a.copy(downloadedBytes = 1900)
        val writing = b.copy(receivedBytes = 1200, diskWriteBytes = 3200)
        val traces = sample.sample(listOf(writing, cached), 2000)
        assertEquals(TransferRates(0, 0), traces.getValue(1uL).samples.single())
        assertEquals(TransferRates(600, 1600), traces.getValue(2uL).samples.single())
        assertEquals(600L, traces.getValue(2uL).peak)
        val idle = sample.sample(listOf(writing, cached.copy(status = Status.Paused)), 3000)
        assertEquals(traces[1uL], idle[1uL]) // pause freezes this card only
        assertEquals(TransferRates(0, 0), idle.getValue(2uL).samples.last())
        assertEquals(600L, idle.getValue(2uL).peak)
    }

    @Test fun restartClearsOldSamplesAndUnknownCountersAreNotReportedAsZero() {
        val sample = TransferSampler()
        val old = task(1).copy(receivedBytes = 100, diskWriteBytes = 200)
        sample.sample(listOf(old), 0)
        sample.sample(listOf(old.copy(receivedBytes = 900)), 1000)
        val restarted = old.copy(receivedBytes = 0, diskWriteBytes = 0)
        assertEquals(TransferTrace(), sample.sample(listOf(restarted), 2000)[1uL])
        sample.sample(emptyList(), 3000)
        sample.sample(listOf(task(1)), 4000)
        assertEquals(TransferRates(null, null), sample.sample(listOf(task(1)), 5000)[1uL]?.samples?.single())
    }

    @Test fun chartAdvanceHoldsZeroOnFirstFrameAfterRevisionIncrement() {
        assertEquals(1f, resolveTransferChartAdvance(traceRevision = 0, animatedRevision = 0, animatableAdvance = 1f), 0.0001f)
        // Before LaunchedEffect runs snapTo(0f), animatableAdvance is still 1f while traceRevision > animatedRevision.
        assertEquals(0f, resolveTransferChartAdvance(traceRevision = 4, animatedRevision = 3, animatableAdvance = 1f), 0.0001f)
        // Once LaunchedEffect updates animatedRevision, animatableAdvance drives the smooth slide.
        assertEquals(0.45f, resolveTransferChartAdvance(traceRevision = 4, animatedRevision = 4, animatableAdvance = 0.45f), 0.0001f)
        assertEquals(1f, resolveTransferChartAdvance(traceRevision = 4, animatedRevision = 4, animatableAdvance = 1f), 0.0001f)
    }

    @Test fun chartPreservesBarPositionsAcrossSampleUpdateAndFullWindowExit() {
        val sampler = TransferSampler()
        val step = 10f
        var bytes = 0L
        var currentTask = task(1).copy(receivedBytes = 0L, diskWriteBytes = 0L, downloadedBytes = 0L)
        sampler.sample(listOf(currentTask), 0L)

        var previousTrace = TransferTrace()
        for (tick in 1..TRANSFER_CHART_SAMPLE_LIMIT + 3) {
            bytes += tick * 1_000L
            currentTask = currentTask.copy(receivedBytes = bytes, diskWriteBytes = bytes, downloadedBytes = bytes)
            val nextTrace = sampler.sample(listOf(currentTask), tick * 1_000L).getValue(1uL)

            val firstFrameAdvance = resolveTransferChartAdvance(
                traceRevision = nextTrace.revision,
                animatedRevision = previousTrace.revision,
                animatableAdvance = 1f,
            )
            assertEquals(0f, firstFrameAdvance, 0.0001f)

            if (previousTrace.samples.size < TRANSFER_CHART_SAMPLE_LIMIT) {
                assertNull(nextTrace.exitingSample)
                for (i in previousTrace.samples.indices) {
                    val settledPrevX = transferChartSampleCenterX(previousTrace.samples.size, i, step, advance = 1f)
                    val firstFrameNextX = transferChartSampleCenterX(nextTrace.samples.size, i, step, advance = firstFrameAdvance)
                    assertEquals(settledPrevX, firstFrameNextX, 0.0001f)
                }
            } else {
                // At full window capacity, the shifted-out leftmost bar stays at 0.5 * step on frame 0 and exits to -0.5 * step.
                assertEquals(previousTrace.samples.first(), nextTrace.exitingSample)
                assertEquals(TRANSFER_CHART_SAMPLE_LIMIT, nextTrace.samples.size)
                val prevLeftmostX = transferChartSampleCenterX(previousTrace.samples.size, 0, step, advance = 1f)
                assertEquals(prevLeftmostX, transferChartExitingCenterX(step, advance = firstFrameAdvance), 0.0001f)
                assertEquals(-0.5f * step, transferChartExitingCenterX(step, advance = 1f), 0.0001f)
                for (i in 1 until previousTrace.samples.size) {
                    val settledPrevX = transferChartSampleCenterX(previousTrace.samples.size, i, step, advance = 1f)
                    val firstFrameNextX = transferChartSampleCenterX(nextTrace.samples.size, i - 1, step, advance = firstFrameAdvance)
                    assertEquals(settledPrevX, firstFrameNextX, 0.0001f)
                }
            }
            previousTrace = nextTrace
        }
    }

    @Test fun chartScaleAndYClampStayWithinCanvasBounds() {
        assertEquals(1f, resolveTransferChartMaxRate(emptyList()), 0.0001f)
        assertEquals(1f, resolveTransferChartMaxRate(listOf(TransferRates(0L, 0L))), 0.0001f)
        assertEquals(5_000f, resolveTransferChartMaxRate(listOf(TransferRates(3_000L, 5_000L))), 0.0001f)
        // Even if an exiting bar exceeds a shrinking animated maxRate, Y never shoots above the chart ceiling.
        val topY = transferChartSampleY(value = 20_000L, maxRate = 10_000f, canvasHeight = 100f, graphEnergy = 1f)
        assertEquals(8f, topY, 0.0001f)
        val zeroY = transferChartSampleY(value = 0L, maxRate = 10_000f, canvasHeight = 100f, graphEnergy = 1f)
        assertEquals(100f, zeroY, 0.0001f)
    }
}

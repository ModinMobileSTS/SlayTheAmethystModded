package io.stamethyst.ui.workshop

import androidx.compose.ui.geometry.Offset
import io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus
import io.stamethyst.backend.workshop.WorkshopItemDetails
import io.stamethyst.backend.workshop.WorkshopItemSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkshopDownloadMotionAndFlightTest {
    private fun sampleTask(
        id: ULong,
        status: WorkshopDownloadTaskStatus,
        downloadedBytes: Long = 0L,
        totalBytes: Long? = null,
        progressPercent: Int? = null,
    ) = WorkshopDownloadTaskUi(
        publishedFileId = id,
        title = "Mod $id",
        status = status,
        message = "",
        details = WorkshopItemDetails(
            summary = WorkshopItemSummary(
                appId = 646570u,
                publishedFileId = id,
                title = "Mod $id",
                previewUrl = "",
                description = "",
            ),
        ),
        downloadedBytes = downloadedBytes,
        totalBytes = totalBytes,
        progressPercent = progressPercent,
    )

    @Test
    fun flightControllerTracksActiveTargetStackAndStaggersBatches() {
        val controller = WorkshopDownloadFlightController()
        assertNull(controller.activeTargetCenter())
        assertFalse(
            controller.launchFlights(
                listOf(WorkshopDownloadFlightPayload(1uL, "A")),
            ),
        )

        val marketTarget = Offset(900f, 120f)
        val detailTarget = Offset(980f, 140f)
        controller.registerTarget("market", marketTarget)
        assertEquals(marketTarget, controller.activeTargetCenter())

        controller.registerTarget("detail", detailTarget)
        assertEquals(detailTarget, controller.activeTargetCenter())

        controller.recordOrigin(1uL, Offset(820f, 600f))
        controller.recordOrigin(2uL, Offset(820f, 760f))
        val launched = controller.launchFlights(
            listOf(
                WorkshopDownloadFlightPayload(1uL, "A"),
                WorkshopDownloadFlightPayload(2uL, "B"),
                WorkshopDownloadFlightPayload(3uL, "C"),
                WorkshopDownloadFlightPayload(4uL, "D"),
            ),
        )
        assertTrue(launched)
        assertEquals(WorkshopDownloadMotion.MAX_STAGGERED_BATCH_FLIGHTS, controller.activeFlights.size)
        assertEquals(0L, controller.activeFlights[0].delayMillis)
        assertEquals(WorkshopDownloadMotion.FLIGHT_STAGGER_MS, controller.activeFlights[1].delayMillis)
        assertEquals(detailTarget, controller.activeFlights[0].targetCenter)

        // Unregistering the top target falls back cleanly to the previous registered screen target.
        controller.unregisterTarget("detail")
        assertEquals(marketTarget, controller.activeTargetCenter())
    }

    @Test
    fun flightControllerSkipsFlightTokensWhenAnimationsDisabled() {
        val controller = WorkshopDownloadFlightController()
        controller.registerTarget("market", Offset(900f, 120f))
        controller.recordOrigin(10uL, Offset(800f, 620f))
        val beforePulse = controller.landingPulseVersion

        val handled = controller.launchFlights(
            items = listOf(WorkshopDownloadFlightPayload(10uL, "Mod")),
            animationsEnabled = false,
        )
        assertTrue(handled)
        assertTrue(controller.activeFlights.isEmpty())
        assertEquals(beforePulse + 1, controller.landingPulseVersion)
    }

    @Test
    fun bezierPositionStartsAtOriginLiftsAndEndsAtTarget() {
        val start = Offset(800f, 900f)
        val target = Offset(980f, 120f)
        val atStart = computeFlightBezierPosition(start, target, 0f, arcLiftPx = 120f)
        val atMid = computeFlightBezierPosition(start, target, 0.5f, arcLiftPx = 120f)
        val atEnd = computeFlightBezierPosition(start, target, 1f, arcLiftPx = 120f)

        assertEquals(start.x, atStart.x, 0.01f)
        assertEquals(start.y, atStart.y, 0.01f)
        assertEquals(target.x, atEnd.x, 0.01f)
        assertEquals(target.y, atEnd.y, 0.01f)
        // Control point lifts the midpoint higher than the linear average.
        val linearMidY = (start.y + target.y) * 0.5f
        assertTrue(atMid.y < linearMidY)
    }

    @Test
    fun downloadProgressFractionPrefersByteRatioAndFallsBackToPercent() {
        val byteBased = sampleTask(1uL, WorkshopDownloadTaskStatus.Downloading, downloadedBytes = 250L, totalBytes = 1000L, progressPercent = 10)
        assertEquals(0.25f, byteBased.downloadProgressFraction()!!, 0.001f)

        val percentOnly = sampleTask(2uL, WorkshopDownloadTaskStatus.Downloading, downloadedBytes = 0L, totalBytes = null, progressPercent = 65)
        assertEquals(0.65f, percentOnly.downloadProgressFraction()!!, 0.001f)

        val unknown = sampleTask(3uL, WorkshopDownloadTaskStatus.Resolving)
        assertNull(unknown.downloadProgressFraction())
    }
}

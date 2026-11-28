package io.stamethyst.performance

import io.stamethyst.config.PerformanceMetric
import io.stamethyst.config.PerformanceOverlayPreset
import org.junit.Assert.*
import org.junit.Test

class PerformanceOverlaySnapshotTest {
    @Test fun fpsOnlyAndFullInformationUseTheExactSameFpsLabelValueAndTone() {
        val sample = PerformanceOverlaySnapshot(fps = 90f, minFps = 84f, maxFps = 96f)
        val solo = performanceHudParts(PerformanceOverlayPreset.FPS.metrics, sample).single() as HudPart.Metric
        val full = performanceHudParts(PerformanceOverlayPreset.FULL.metrics, sample).first() as HudPart.Metric
        assertEquals("FPS", solo.label)
        assertEquals("90", solo.value)
        assertEquals(solo.label, full.label)
        assertEquals(solo.tone, full.tone)
        assertTrue(full.value.startsWith(solo.value))
    }

    @Test fun allUnavailableValuesAreExplicitAndGpuMemoryIsAlwaysAnEstimate() {
        val parts = performanceHudParts(PerformanceMetric.entries.toSet(), PerformanceOverlaySnapshot())
        val metrics = parts.filterIsInstance<HudPart.Metric>()
        assertTrue(metrics.all { "--" in it.value })
        assertTrue(metrics.single { "EST" in it.value }.value.endsWith("MB EST"))
        assertFalse(metrics.any { "VRAM" in it.label })
        assertEquals(1, parts.filterIsInstance<HudPart.Graph>().size)
    }

    @Test fun customFieldsDoNotAccidentallyTurnOnOtherMetrics() {
        val part = performanceHudParts(setOf(PerformanceMetric.JVM), PerformanceOverlaySnapshot(
            heapUsedBytes = 512L * 1024 * 1024, heapMaxBytes = 2048L * 1024 * 1024,
        )).single() as HudPart.Metric
        assertEquals("JVM", part.label)
        assertEquals("512/2048 MB", part.value)
        assertTrue(performanceHudParts(emptySet(), PerformanceOverlaySnapshot()).isEmpty())
        val gpu = performanceHudParts(setOf(PerformanceMetric.TEMPERATURE), PerformanceOverlaySnapshot(gpuTemperatureC = 59f))
            .single() as HudPart.Metric
        assertEquals("59°C", gpu.value)
        assertFalse(gpu.value.contains("%"))
    }

    @Test fun invalidNumericReadingsDoNotAppearAsNanInfinityOrNegativeUsage() {
        val part = performanceHudParts(setOf(PerformanceMetric.FPS), PerformanceOverlaySnapshot(fps = Float.NaN)).single() as HudPart.Metric
        assertEquals("--", part.value)
        listOf(Float.POSITIVE_INFINITY, -1f).forEach { invalid ->
            val other = performanceHudParts(setOf(PerformanceMetric.FPS), PerformanceOverlaySnapshot(fps = invalid)).single() as HudPart.Metric
            assertEquals("--", other.value)
        }
    }

    @Test fun fpsUsesElapsedCounterDeltasAndMissingCountersNeverBecomeZero() {
        val history = PerformanceFpsHistory()
        assertNull(history.sample(1000, 100).fps)
        assertEquals(90f, history.sample(2000, 190).fps!!, .001f)
        val slower = history.sample(4000, 310)
        assertEquals(60f, slower.fps!!, .001f)
        assertEquals(60f, slower.minFps!!, .001f)
        assertEquals(90f, slower.maxFps!!, .001f)
        assertNull(history.sample(5000, null).fps)
        assertNull(history.sample(6000, 400).fps)
        assertEquals(0f, history.sample(7000, 400).fps!!, .001f)
    }

    @Test fun counterResetsAndClockBoundariesAreUnknownAndHistoryIsBounded() {
        val history = PerformanceFpsHistory()
        history.sample(1000, 100)
        assertNull(history.sample(1000, 110).fps)
        assertNull(history.sample(2000, 5).fps)
        repeat(200) { history.sample(3000L + it * 1000, 10 + it * 10) }
        assertEquals(90, history.sample(203000, 2020).fpsHistory.size)
        history.reset()
        val sample = history.sample(500000, 5000)
        assertNull(sample.fps)
        assertNull(sample.minFps)
        assertNull(sample.maxFps)
        assertEquals(listOf<Float?>(null), sample.fpsHistory)
    }

    @Test fun unknownCoreSamplesAreNotDrawnAsZeroUtilizationBars() {
        val part = performanceHudParts(setOf(PerformanceMetric.CORES),
            PerformanceOverlaySnapshot(corePercentages = listOf(null, null))).single() as HudPart.Metric
        assertEquals("--", part.value)
        assertTrue(part.cores.isEmpty())
    }
}

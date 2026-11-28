package io.stamethyst.performance

import io.stamethyst.config.PerformanceMetric
import io.stamethyst.config.PerformanceOverlayPreset
import org.junit.Assert.*
import org.junit.Test

class PerformanceSamplingPolicyTest {
    @Test fun fpsAndGraphAndJvmOnlyDoNotStartHardwareOrLogWorkers() {
        assertTrue(performanceBackgroundMetrics(PerformanceOverlayPreset.FPS.metrics, true, false).isEmpty())
        assertTrue(performanceBackgroundMetrics(PerformanceOverlayPreset.DETAIL.metrics, true, false).isEmpty())
        assertTrue(performanceBackgroundMetrics(setOf(PerformanceMetric.JVM, PerformanceMetric.RENDERER), true, false).isEmpty())
    }

    @Test fun ordinaryOverlaySamplesOnlyTheSelectedHardwareAndLogDomains() {
        assertEquals(setOf(PerformanceMetric.GPU),
            performanceBackgroundMetrics(setOf(PerformanceMetric.GPU, PerformanceMetric.FPS), true, false))
        assertEquals(setOf(PerformanceMetric.GC, PerformanceMetric.RAM),
            performanceBackgroundMetrics(setOf(PerformanceMetric.GC, PerformanceMetric.RAM), true, false))
    }

    @Test fun disablingOverlayStopsOptionalHardwareEvenIfDiagnosticsRemainEnabled() {
        assertTrue(performanceBackgroundMetrics(PerformanceMetric.entries.toSet(), false, false).isEmpty())
        assertEquals(setOf(PerformanceMetric.MEMORY, PerformanceMetric.GPU_MEMORY, PerformanceMetric.GC),
            performanceBackgroundMetrics(PerformanceMetric.entries.toSet(), false, true))
    }
}

package io.stamethyst.performance

import io.stamethyst.config.PerformanceMetric

private val backgroundMetrics = setOf(
    PerformanceMetric.CPU, PerformanceMetric.CORES, PerformanceMetric.FREQUENCY,
    PerformanceMetric.GPU, PerformanceMetric.TEMPERATURE, PerformanceMetric.RAM,
    PerformanceMetric.MEMORY, PerformanceMetric.GPU_MEMORY, PerformanceMetric.GC,
)

/** A disabled visual overlay must not turn on optional hardware reads merely because diagnostics run. */
internal fun performanceBackgroundMetrics(
    selected: Set<PerformanceMetric>,
    overlayEnabled: Boolean,
    deepDiagnostics: Boolean,
): Set<PerformanceMetric> {
    val visible = if (overlayEnabled) selected else emptySet()
    val diagnostics = if (deepDiagnostics) setOf(PerformanceMetric.MEMORY, PerformanceMetric.GPU_MEMORY, PerformanceMetric.GC) else emptySet()
    return (visible + diagnostics).intersect(backgroundMetrics)
}

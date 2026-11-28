package io.stamethyst.config

enum class PerformanceMetric(val key: String) {
    FPS("fps"), EXTREMA("extrema"), GRAPH("graph"), CPU("cpu"),
    FREQUENCY("frequency"), CORES("cores"), GPU("gpu"), TEMPERATURE("temperature"),
    RAM("ram"), JVM("jvm"), MEMORY("memory"), GPU_MEMORY("gpu_memory"),
    GC("gc"), RENDERER("renderer"),
}

enum class PerformanceOverlayPosition(val key: String) {
    TOP_LEFT("tl"), TOP_RIGHT("tr"), BOTTOM_LEFT("bl"), BOTTOM_RIGHT("br"),
}

enum class PerformanceOverlayPreset(val metrics: Set<PerformanceMetric>) {
    FPS(setOf(PerformanceMetric.FPS)),
    DETAIL(setOf(PerformanceMetric.FPS, PerformanceMetric.EXTREMA, PerformanceMetric.GRAPH)),
    HARDWARE(setOf(PerformanceMetric.FPS, PerformanceMetric.EXTREMA, PerformanceMetric.CPU, PerformanceMetric.GPU)),
    FULL(setOf(PerformanceMetric.FPS, PerformanceMetric.EXTREMA, PerformanceMetric.GRAPH,
        PerformanceMetric.CPU, PerformanceMetric.FREQUENCY, PerformanceMetric.GPU,
        PerformanceMetric.TEMPERATURE, PerformanceMetric.RAM)),
}

data class PerformanceOverlaySettings(
    val metrics: Set<PerformanceMetric> = PerformanceOverlayPreset.FPS.metrics,
    val position: PerformanceOverlayPosition = PerformanceOverlayPosition.BOTTOM_LEFT,
    val textSizeSp: Int = 14,
    val backgroundOpacity: Int = 68,
    val saturation: Int = 100,
) {
    val preset: PerformanceOverlayPreset? get() = PerformanceOverlayPreset.entries.firstOrNull { it.metrics == metrics }

    fun normalized(): PerformanceOverlaySettings = copy(
        metrics = metrics.ifEmpty { PerformanceOverlayPreset.FPS.metrics }.toSet(),
        textSizeSp = textSizeSp.coerceIn(10, 22),
        backgroundOpacity = backgroundOpacity.coerceIn(0, 100),
        saturation = saturation.coerceIn(0, 100),
    )

    fun withMetric(metric: PerformanceMetric, selected: Boolean): PerformanceOverlaySettings =
        copy(metrics = if (selected) metrics + metric else (metrics - metric).ifEmpty { metrics })
}

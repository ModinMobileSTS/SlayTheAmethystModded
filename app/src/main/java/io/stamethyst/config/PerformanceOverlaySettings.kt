package io.stamethyst.config

import kotlin.math.roundToInt

enum class PerformanceMetric(val key: String) {
    FPS("fps"), EXTREMA("extrema"), GRAPH("graph"), CPU("cpu"),
    FREQUENCY("frequency"), CORES("cores"), GPU("gpu"), TEMPERATURE("temperature"),
    RAM("ram"), JVM("jvm"), MEMORY("memory"), GPU_MEMORY("gpu_memory"),
    GC("gc"), RENDERER("renderer"),
}

enum class PerformanceOverlayPosition(val key: String) {
    TOP_LEFT("tl"), TOP_RIGHT("tr"), BOTTOM_LEFT("bl"), BOTTOM_RIGHT("br"), CUSTOM("custom"),
}

enum class PerformanceOverlayPreset(val metrics: Set<PerformanceMetric>) {
    FPS(setOf(PerformanceMetric.FPS)),
    DETAIL(setOf(PerformanceMetric.FPS, PerformanceMetric.EXTREMA, PerformanceMetric.GRAPH)),
    HARDWARE(setOf(PerformanceMetric.FPS, PerformanceMetric.EXTREMA, PerformanceMetric.CPU, PerformanceMetric.GPU)),
    FULL(setOf(PerformanceMetric.FPS, PerformanceMetric.EXTREMA, PerformanceMetric.GRAPH,
        PerformanceMetric.CPU, PerformanceMetric.FREQUENCY, PerformanceMetric.GPU,
        PerformanceMetric.TEMPERATURE, PerformanceMetric.RAM)),
}

data class PerformanceOverlayOffset(
    val x: Int,
    val y: Int,
)

data class PerformanceOverlaySettings(
    val metrics: Set<PerformanceMetric> = PerformanceOverlayPreset.FPS.metrics,
    val position: PerformanceOverlayPosition = PerformanceOverlayPosition.BOTTOM_LEFT,
    val textSizeSp: Int = 14,
    val backgroundOpacity: Int = 68,
    val saturation: Int = 100,
    val customXPercent: Int = DEFAULT_CUSTOM_X_PERCENT,
    val customYPercent: Int = DEFAULT_CUSTOM_Y_PERCENT,
) {
    companion object {
        const val DEFAULT_CUSTOM_X_PERCENT = 0
        const val DEFAULT_CUSTOM_Y_PERCENT = 100
    }

    val preset: PerformanceOverlayPreset? get() = PerformanceOverlayPreset.entries.firstOrNull { it.metrics == metrics }

    fun normalized(): PerformanceOverlaySettings = copy(
        metrics = metrics.ifEmpty { PerformanceOverlayPreset.FPS.metrics }.toSet(),
        textSizeSp = textSizeSp.coerceIn(10, 22),
        backgroundOpacity = backgroundOpacity.coerceIn(0, 100),
        saturation = saturation.coerceIn(0, 100),
        customXPercent = customXPercent.coerceIn(0, 100),
        customYPercent = customYPercent.coerceIn(0, 100),
    )

    fun withMetric(metric: PerformanceMetric, selected: Boolean): PerformanceOverlaySettings =
        copy(metrics = if (selected) metrics + metric else (metrics - metric).ifEmpty { metrics })
}

fun resolvePerformanceOverlayPercent(settings: PerformanceOverlaySettings): Pair<Int, Int> =
    when (settings.position) {
        PerformanceOverlayPosition.TOP_LEFT -> 0 to 0
        PerformanceOverlayPosition.TOP_RIGHT -> 100 to 0
        PerformanceOverlayPosition.BOTTOM_LEFT -> 0 to 100
        PerformanceOverlayPosition.BOTTOM_RIGHT -> 100 to 100
        PerformanceOverlayPosition.CUSTOM ->
            settings.customXPercent.coerceIn(0, 100) to settings.customYPercent.coerceIn(0, 100)
    }

fun resolvePerformanceOverlayOffset(
    settings: PerformanceOverlaySettings,
    containerWidth: Int,
    containerHeight: Int,
    overlayWidth: Int,
    overlayHeight: Int,
): PerformanceOverlayOffset {
    val maxX = (containerWidth - overlayWidth).coerceAtLeast(0)
    val maxY = (containerHeight - overlayHeight).coerceAtLeast(0)
    val (xPercent, yPercent) = resolvePerformanceOverlayPercent(settings)
    return PerformanceOverlayOffset(
        x = (maxX * (xPercent / 100f)).roundToInt().coerceIn(0, maxX),
        y = (maxY * (yPercent / 100f)).roundToInt().coerceIn(0, maxY),
    )
}

fun capturePerformanceOverlayPercent(
    x: Float,
    y: Float,
    containerWidth: Int,
    containerHeight: Int,
    overlayWidth: Int,
    overlayHeight: Int,
    fallbackXPercent: Int = PerformanceOverlaySettings.DEFAULT_CUSTOM_X_PERCENT,
    fallbackYPercent: Int = PerformanceOverlaySettings.DEFAULT_CUSTOM_Y_PERCENT,
): Pair<Int, Int> {
    val maxX = (containerWidth - overlayWidth).coerceAtLeast(0)
    val maxY = (containerHeight - overlayHeight).coerceAtLeast(0)
    val xPercent = if (maxX <= 0) {
        fallbackXPercent.coerceIn(0, 100)
    } else {
        ((x / maxX).coerceIn(0f, 1f) * 100f).roundToInt().coerceIn(0, 100)
    }
    val yPercent = if (maxY <= 0) {
        fallbackYPercent.coerceIn(0, 100)
    } else {
        ((y / maxY).coerceIn(0f, 1f) * 100f).roundToInt().coerceIn(0, 100)
    }
    return xPercent to yPercent
}

package io.stamethyst.performance

import io.stamethyst.config.PerformanceMetric
import java.util.Locale

internal data class PerformanceOverlaySnapshot(
    val fps: Float? = null,
    val minFps: Float? = null,
    val maxFps: Float? = null,
    val fpsHistory: List<Float?> = emptyList(),
    val cpuPercent: Float? = null,
    val peakCpuPercent: Float? = null,
    val cpuFrequencyGhz: Float? = null,
    val peakCpuFrequencyGhz: Float? = null,
    val corePercentages: List<Float?> = emptyList(),
    val gpuPercent: Float? = null,
    val gpuTemperatureC: Float? = null,
    val ramUsedBytes: Long? = null,
    val ramTotalBytes: Long? = null,
    val heapUsedBytes: Long? = null,
    val heapMaxBytes: Long? = null,
    val rssBytes: Long? = null,
    val gpuEstimatedBytes: Long? = null,
    val gcPerMinute: Int? = null,
    val renderer: String? = null,
)

internal enum class HudTone { FPS, CPU, GPU, RAM, JVM, GC }

internal sealed interface HudPart {
    data class Metric(val label: String, val value: String, val tone: HudTone, val cores: List<Float?> = emptyList()) : HudPart
    data class Graph(val samples: List<Float?>) : HudPart
}

internal fun performanceHudParts(metrics: Set<PerformanceMetric>, sample: PerformanceOverlaySnapshot): List<HudPart> {
    fun has(metric: PerformanceMetric) = metric in metrics
    fun number(value: Float?, decimals: Int = 0): String =
        value?.takeIf { it.isFinite() && it >= 0f }?.let { String.format(Locale.US, "%.${decimals}f", it) } ?: "--"
    fun mb(bytes: Long?) = bytes?.takeIf { it >= 0 }?.let { (it / (1024 * 1024)).toString() } ?: "--"
    fun gb(bytes: Long?) = bytes?.takeIf { it >= 0 }?.let { String.format(Locale.US, "%.1f", it / 1073741824.0) } ?: "--"
    return buildList {
        if (has(PerformanceMetric.FPS) || has(PerformanceMetric.EXTREMA)) {
            val value = buildList {
                if (has(PerformanceMetric.FPS)) add(number(sample.fps))
                if (has(PerformanceMetric.EXTREMA)) add("↓${number(sample.minFps)} ↑${number(sample.maxFps)}")
            }.joinToString(" ")
            add(HudPart.Metric(if (has(PerformanceMetric.FPS)) "FPS" else "", value, HudTone.FPS))
        }
        if (has(PerformanceMetric.GRAPH)) add(HudPart.Graph(sample.fpsHistory))
        if (has(PerformanceMetric.CPU) || has(PerformanceMetric.FREQUENCY) || has(PerformanceMetric.CORES)) {
            val value = buildList {
                if (has(PerformanceMetric.CPU)) add("${number(sample.cpuPercent)}%/↑${number(sample.peakCpuPercent)}%")
                if (has(PerformanceMetric.FREQUENCY)) add("${number(sample.cpuFrequencyGhz, 2)}/↑${number(sample.peakCpuFrequencyGhz, 2)} GHz")
                if (has(PerformanceMetric.CORES) && sample.corePercentages.none { it != null && it.isFinite() }) add("--")
            }.joinToString(" ")
            add(HudPart.Metric("CPU", value, HudTone.CPU,
                if (has(PerformanceMetric.CORES) && sample.corePercentages.any { it != null && it.isFinite() })
                    sample.corePercentages else emptyList()))
        }
        if (has(PerformanceMetric.GPU) || has(PerformanceMetric.TEMPERATURE)) {
            val value = buildList {
                if (has(PerformanceMetric.GPU)) add("${number(sample.gpuPercent)}%")
                if (has(PerformanceMetric.TEMPERATURE)) add("${number(sample.gpuTemperatureC)}°C")
            }.joinToString(" ")
            add(HudPart.Metric("GPU", value, HudTone.GPU))
        }
        if (has(PerformanceMetric.RAM)) add(HudPart.Metric("RAM", "${gb(sample.ramUsedBytes)}/${gb(sample.ramTotalBytes)} GB", HudTone.RAM))
        if (has(PerformanceMetric.JVM)) add(HudPart.Metric("JVM", "${mb(sample.heapUsedBytes)}/${mb(sample.heapMaxBytes)} MB", HudTone.JVM))
        if (has(PerformanceMetric.MEMORY)) add(HudPart.Metric("RSS", "${mb(sample.rssBytes)} MB", HudTone.RAM))
        if (has(PerformanceMetric.GPU_MEMORY)) add(HudPart.Metric("GPU", "${mb(sample.gpuEstimatedBytes)} MB EST", HudTone.GPU))
        if (has(PerformanceMetric.GC)) add(HudPart.Metric("GC", "${sample.gcPerMinute?.takeIf { it >= 0 } ?: "--"} /min", HudTone.GC))
        if (has(PerformanceMetric.RENDERER)) add(HudPart.Metric("GL", sample.renderer?.takeIf { it.isNotBlank() } ?: "--", HudTone.FPS))
    }
}

/** Only real, elapsed swap-counter samples contribute to extrema and the bounded one-second graph. */
internal class PerformanceFpsHistory {
    private var lastTimeMs: Long? = null
    private var lastCounter: Int? = null
    private var minimum: Float? = null
    private var maximum: Float? = null
    private val history = ArrayDeque<Float?>()

    fun reset() {
        lastTimeMs = null
        lastCounter = null
        minimum = null
        maximum = null
        history.clear()
    }

    fun sample(nowMs: Long, counter: Int?): PerformanceOverlaySnapshot {
        val previousTime = lastTimeMs
        val previousCounter = lastCounter
        val fps = if (counter != null && previousCounter != null && previousTime != null &&
            nowMs > previousTime && counter >= previousCounter) {
            (counter.toLong() - previousCounter) * 1000f / (nowMs - previousTime)
        } else null
        lastTimeMs = nowMs
        lastCounter = counter
        if (fps != null) {
            minimum = minOf(minimum ?: fps, fps)
            maximum = maxOf(maximum ?: fps, fps)
        }
        history.addLast(fps)
        while (history.size > 90) history.removeFirst()
        return PerformanceOverlaySnapshot(fps, minimum, maximum, history.toList())
    }
}

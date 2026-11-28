package io.stamethyst.performance

import android.app.ActivityManager
import io.stamethyst.config.PerformanceMetric
import java.io.File

internal data class CpuTimes(val total: Long, val idle: Long)

internal fun parseCpuTimes(text: String): Map<String, CpuTimes> = buildMap {
    text.lineSequence().forEach { line ->
        val tokens = line.trim().split(Regex("\\s+"))
        val name = tokens.firstOrNull() ?: return@forEach
        if (!name.matches(Regex("cpu[0-9]*"))) return@forEach
        val numbers = tokens.drop(1).take(8).map { it.toLongOrNull() }
        if (numbers.size < 4 || numbers.any { it == null || it < 0 }) return@forEach
        val values = numbers.filterNotNull()
        put(name, CpuTimes(values.sum(), values[3] + values.getOrElse(4) { 0 }))
    }
}

internal fun cpuUsage(previous: CpuTimes?, current: CpuTimes): Float? {
    if (previous == null) return null
    val total = current.total - previous.total
    val idle = current.idle - previous.idle
    if (total <= 0 || idle !in 0..total) return null
    return (total - idle) * 100f / total
}

/** Best-effort public proc/sysfs reads only: permission denial is an unknown reading, never zero. */
internal class PerformanceDeviceMetrics(private val activityManager: ActivityManager?) {
    private var lastCpuTimes = emptyMap<String, CpuTimes>()
    private var peakCpu: Float? = null
    private var peakFrequency: Float? = null
    private val frequencyFiles by lazy {
        File("/sys/devices/system/cpu").listFiles().orEmpty()
            .filter { it.name.matches(Regex("cpu[0-9]+")) }
            .map { File(it, "cpufreq/scaling_cur_freq") }.filter { it.isFile }
    }
    private val gpuThermalFile by lazy {
        File("/sys/class/thermal").listFiles().orEmpty().firstOrNull { zone ->
            val type = read(File(zone, "type"))?.lowercase().orEmpty()
            type == "gpu" || type.startsWith("gpu-") || type.startsWith("gpuss")
        }?.let { File(it, "temp") }
    }

    fun sample(metrics: Set<PerformanceMetric>): PerformanceOverlaySnapshot {
        var result = PerformanceOverlaySnapshot()
        if (PerformanceMetric.CPU in metrics || PerformanceMetric.CORES in metrics) {
            val times = read(File("/proc/stat"))?.let(::parseCpuTimes).orEmpty()
            val cpu = times["cpu"]?.let { cpuUsage(lastCpuTimes["cpu"], it) }
            val cores = times.entries.filter { it.key != "cpu" }.sortedBy { it.key.removePrefix("cpu").toIntOrNull() }
                .map { cpuUsage(lastCpuTimes[it.key], it.value) }
            lastCpuTimes = times
            if (cpu != null) peakCpu = maxOf(peakCpu ?: cpu, cpu)
            result = result.copy(cpuPercent = cpu, peakCpuPercent = peakCpu, corePercentages = cores)
        }
        if (PerformanceMetric.FREQUENCY in metrics) {
            val frequency = frequencyFiles.mapNotNull { read(it)?.toLongOrNull()?.takeIf { hz -> hz > 0 } }
                .maxOrNull()?.div(1_000_000f)
            if (frequency != null) peakFrequency = maxOf(peakFrequency ?: frequency, frequency)
            result = result.copy(cpuFrequencyGhz = frequency, peakCpuFrequencyGhz = peakFrequency)
        }
        if (PerformanceMetric.GPU in metrics) {
            val busy = read(File("/sys/class/kgsl/kgsl-3d0/gpubusy"))?.split(Regex("\\s+"))
                ?.mapNotNull { it.toLongOrNull() }
            val percent = if (busy != null && busy.size == 2 && busy[1] > 0 && busy[0] in 0..busy[1]) {
                busy[0] * 100f / busy[1]
            } else read(File("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage"))?.toFloatOrNull()
            result = result.copy(gpuPercent = percent?.takeIf { it.isFinite() && it in 0f..100f })
        }
        if (PerformanceMetric.TEMPERATURE in metrics) {
            val temperature = gpuThermalFile?.let(::read)?.toFloatOrNull()?.div(1000f)
            result = result.copy(gpuTemperatureC = temperature?.takeIf { it.isFinite() && it in 0f..150f })
        }
        if (PerformanceMetric.RAM in metrics) {
            runCatching {
                val memory = ActivityManager.MemoryInfo()
                activityManager?.getMemoryInfo(memory)
                if (memory.totalMem > 0 && memory.availMem in 0..memory.totalMem) {
                    result = result.copy(ramUsedBytes = memory.totalMem - memory.availMem, ramTotalBytes = memory.totalMem)
                }
            }
        }
        return result
    }

    private fun read(file: File): String? = runCatching { file.readText().trim() }.getOrNull()
}

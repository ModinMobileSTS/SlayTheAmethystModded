package io.stamethyst

import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import io.stamethyst.backend.launch.JvmRuntimeMemorySnapshot
import io.stamethyst.config.RuntimePaths
import io.stamethyst.config.LauncherConfig
import io.stamethyst.config.PerformanceMetric
import io.stamethyst.config.PerformanceOverlayPosition
import io.stamethyst.config.PerformanceOverlaySettings
import io.stamethyst.config.resolvePerformanceOverlayOffset
import io.stamethyst.performance.PerformanceDeviceMetrics
import io.stamethyst.performance.PerformanceFpsHistory
import io.stamethyst.performance.PerformanceOverlaySnapshot
import io.stamethyst.performance.PerformanceOverlayView
import io.stamethyst.performance.performanceBackgroundMetrics
import org.lwjgl.glfw.CallbackBridge
import java.io.RandomAccessFile
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.ArrayDeque
import java.util.Locale

internal class GamePerformanceOverlayController(
    private val activity: AppCompatActivity,
    private val overlayView: PerformanceOverlayView,
    private val rendererSummary: String,
    private val readJvmRuntimeMemorySnapshot: () -> JvmRuntimeMemorySnapshot?,
    private val readJvmLaunchStartedElapsedMs: () -> Long,
    private val snapshotFile: java.io.File,
    private val performanceDeepDiagnostics: Boolean
) {
    companion object {
        private const val REFRESH_INTERVAL_MS = 1000L
        private const val GPU_REFRESH_INTERVAL_MS = 10_000L
        private const val GC_WINDOW_DURATION_MS = 60_000L
        private const val GC_LOG_SCAN_MAX_BYTES = 8 * 1024
        private const val GC_LOG_HISTORY_SCAN_MAX_BYTES = 64 * 1024
        private const val GPU_SUMMARY_SCAN_MAX_BYTES = 64 * 1024
        private const val BYTES_PER_MB = 1024.0 * 1024.0
        private val SUMMARY_NUMBER_REGEX_CACHE = HashMap<String, Regex>()
    }

    private data class GpuResourceSummary(
        val estimatedBytes: Long?,
    )

    private val activityManager =
        activity.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    private val procStatusFile = File("/proc/self/status")
    private val latestLogFile = RuntimePaths.latestLog(activity)
    private val jvmGcLogFile = RuntimePaths.jvmGcLog(activity)

    private var running = false
    private var visible = false
    private var jvmGcLogOffset = 0L
    private var jvmGcLogRemainder = ""

    @Volatile
    private var latestRssBytes: Long? = null

    @Volatile
    private var latestGpuSampleElapsedMs = 0L

    @Volatile
    private var latestGcEventsPerMinute = 0

    @Volatile
    private var latestGpuEstimatedBytes: Long? = null

    @Volatile
    private var latestGcAvailable = false

    private var overlayEnabled = false
    private var overlaySettings = LauncherConfig.readPerformanceOverlaySettings(activity)
    private var layoutListenersAttached = false
    private var attachedParentView: View? = null
    private val fpsHistory = PerformanceFpsHistory()
    @Volatile private var latestDeviceSnapshot = PerformanceOverlaySnapshot()
    @Volatile private var latestHudSnapshot = PerformanceOverlaySnapshot()

    @Volatile
    private var memorySamplerRunning = false

    @Volatile
    private var memorySamplerThread: Thread? = null

    private val gcEventTimestampsMs = ArrayDeque<Long>()

    private val layoutChangeListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        applyPositionOffset()
    }

    private val updateRunnable = object : Runnable {
        override fun run() {
            if (!running || !visible) {
                return
            }
            renderSnapshot()
            overlayView.removeCallbacks(this)
            overlayView.postDelayed(this, REFRESH_INTERVAL_MS)
        }
    }

    fun init() {
        attachLayoutListeners()
        overlayView.visibility = View.GONE
        applySettings()
    }

    fun onResume() {
        running = true
        attachLayoutListeners()
        applySettings()
        if (visible) {
            primeSamplingState()
            startMemorySampler()
            renderSnapshot()
            scheduleNextUpdate()
        }
    }

    fun onPause() {
        running = false
        stopUpdates()
        stopMemorySampler()
    }

    fun onDestroy() {
        running = false
        visible = false
        detachLayoutListeners()
        overlayView.visibility = View.GONE
        stopUpdates()
        stopMemorySampler()
    }

    fun setVisible(visible: Boolean) {
        if (this.visible == visible) {
            return
        }
        this.visible = visible
        overlayView.visibility = if (visible && overlayEnabled) View.VISIBLE else View.GONE
        if (!visible) {
            stopUpdates()
            stopMemorySampler()
            return
        }
        applyPositionOffset()
        if (running) {
            primeSamplingState()
            startMemorySampler()
            renderSnapshot()
            scheduleNextUpdate()
        }
    }

    private fun primeSamplingState() {
        fpsHistory.reset()
    }

    private fun attachLayoutListeners() {
        if (!layoutListenersAttached) {
            overlayView.addOnLayoutChangeListener(layoutChangeListener)
            layoutListenersAttached = true
        }
        val currentParent = overlayView.parent as? View
        if (attachedParentView !== currentParent) {
            attachedParentView?.removeOnLayoutChangeListener(layoutChangeListener)
            currentParent?.addOnLayoutChangeListener(layoutChangeListener)
            attachedParentView = currentParent
        }
    }

    private fun detachLayoutListeners() {
        if (layoutListenersAttached) {
            overlayView.removeOnLayoutChangeListener(layoutChangeListener)
            layoutListenersAttached = false
        }
        attachedParentView?.removeOnLayoutChangeListener(layoutChangeListener)
        attachedParentView = null
    }

    private fun applyPositionOffset() {
        applyPerformanceOverlayPositionOffset(overlayView, overlaySettings)
    }

    private fun applySettings() {
        overlayEnabled = LauncherConfig.isGamePerformanceOverlayEnabled(activity)
        overlaySettings = LauncherConfig.readPerformanceOverlaySettings(activity)
        val params = overlayView.layoutParams as? FrameLayout.LayoutParams
        if (params != null) {
            params.gravity = when (overlaySettings.position) {
                PerformanceOverlayPosition.TOP_LEFT,
                PerformanceOverlayPosition.CUSTOM -> Gravity.TOP or Gravity.LEFT
                PerformanceOverlayPosition.TOP_RIGHT -> Gravity.TOP or Gravity.RIGHT
                PerformanceOverlayPosition.BOTTOM_LEFT -> Gravity.BOTTOM or Gravity.LEFT
                PerformanceOverlayPosition.BOTTOM_RIGHT -> Gravity.BOTTOM or Gravity.RIGHT
            }
            params.setMargins(0, 0, 0, 0)
            overlayView.layoutParams = params
        }
        overlayView.configure(overlaySettings, latestHudSnapshot)
        applyPositionOffset()
        overlayView.visibility = if (visible && overlayEnabled) View.VISIBLE else View.GONE
    }

    private fun scheduleNextUpdate() {
        overlayView.removeCallbacks(updateRunnable)
        if (running && visible) {
            overlayView.postDelayed(updateRunnable, REFRESH_INTERVAL_MS)
        }
    }

    private fun stopUpdates() {
        overlayView.removeCallbacks(updateRunnable)
    }

    private fun renderSnapshot() {
        val fps = fpsHistory.sample(SystemClock.elapsedRealtime(), readSwapCount())
        val heap = if (PerformanceMetric.JVM in overlaySettings.metrics || performanceDeepDiagnostics)
            readJvmRuntimeMemorySnapshot() else null
        latestHudSnapshot = latestDeviceSnapshot.copy(
            fps = fps.fps, minFps = fps.minFps, maxFps = fps.maxFps, fpsHistory = fps.fpsHistory,
            heapUsedBytes = heap?.heapUsedBytes, heapMaxBytes = heap?.heapMaxBytes,
            rssBytes = latestRssBytes, gpuEstimatedBytes = latestGpuEstimatedBytes,
            gcPerMinute = latestGcEventsPerMinute.takeIf { latestGcAvailable },
            renderer = rendererSummary,
        )
        if (overlayEnabled) {
            overlayView.configure(overlaySettings, latestHudSnapshot)
            applyPositionOffset()
        }
    }

    private fun startMemorySampler() {
        val metrics = performanceBackgroundMetrics(overlaySettings.metrics, overlayEnabled, performanceDeepDiagnostics)
        if (memorySamplerRunning || metrics.isEmpty()) return
        memorySamplerRunning = true
        if (latestGpuSampleElapsedMs == 0L) {
            latestGpuSampleElapsedMs = SystemClock.elapsedRealtime() - GPU_REFRESH_INTERVAL_MS
        }
        val samplerThread = Thread({
            val deviceMetrics = PerformanceDeviceMetrics(activityManager)
            if (PerformanceMetric.GC in metrics) synchronized(gcEventTimestampsMs) {
                if (memorySamplerThread === Thread.currentThread()) {
                    jvmGcLogRemainder = ""
                    gcEventTimestampsMs.clear()
                    latestGcEventsPerMinute = 0
                    runCatching { primeGcHistory(SystemClock.elapsedRealtime()) }
                }
            }
            while (memorySamplerRunning && !Thread.currentThread().isInterrupted) {
                if (memorySamplerThread !== Thread.currentThread()) break
                val nowMs = SystemClock.elapsedRealtime()
                val deviceSnapshot = runCatching { deviceMetrics.sample(metrics) }.getOrDefault(PerformanceOverlaySnapshot())
                if (memorySamplerThread !== Thread.currentThread() || Thread.currentThread().isInterrupted) break
                latestDeviceSnapshot = deviceSnapshot
                if (PerformanceMetric.MEMORY in metrics) latestRssBytes = readRssBytes()
                if (PerformanceMetric.GPU_MEMORY in metrics && nowMs - latestGpuSampleElapsedMs >= GPU_REFRESH_INTERVAL_MS) {
                    latestGpuEstimatedBytes = readLatestGpuResourceSummary()?.estimatedBytes
                    latestGpuSampleElapsedMs = nowMs
                }
                if (PerformanceMetric.GC in metrics) synchronized(gcEventTimestampsMs) {
                    if (memorySamplerThread === Thread.currentThread()) {
                        latestGcAvailable = runCatching {
                            if (!jvmGcLogFile.isFile) false else { updateGcFrequency(nowMs); true }
                        }.getOrDefault(false)
                    }
                }
                val snapshot = latestHudSnapshot
                writeSnapshotFile(snapshot.fps, formatJvmMemory(readJvmRuntimeMemorySnapshot()),
                    latestGpuEstimatedBytes?.let(::formatMb) ?: "--", latestRssBytes?.let(::formatMb) ?: "--",
                    "${snapshot.gcPerMinute ?: "--"}/min")
                try {
                    Thread.sleep(REFRESH_INTERVAL_MS)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, "STS-PerfOverlayMemory")
        samplerThread.isDaemon = true
        memorySamplerThread = samplerThread
        samplerThread.start()
    }

    private fun stopMemorySampler() {
        memorySamplerRunning = false
        val samplerThread = memorySamplerThread
        memorySamplerThread = null
        samplerThread?.interrupt()
    }

    private fun readSwapCount(): Int? {
        return try {
            CallbackBridge.nativeGetGlSwapCount().takeIf { it >= 0 }
        } catch (_: Throwable) {
            null
        }
    }

    private fun updateGcFrequency(nowMs: Long) {
        scanJvmGcLog(nowMs)
        pruneGcEvents(nowMs)
        val windowMs = resolveGcObservedWindowMs(nowMs)
        latestGcEventsPerMinute = calculateGcEventsPerMinute(windowMs)
    }

    private fun scanJvmGcLog(nowMs: Long) {
        if (!jvmGcLogFile.isFile) {
            return
        }
        val knownLength = jvmGcLogFile.length().coerceAtLeast(0L)
        if (jvmGcLogOffset > knownLength) {
            jvmGcLogOffset = 0L
            jvmGcLogRemainder = ""
        }

        var startOffset = jvmGcLogOffset
        var bytesToReadLong = knownLength - startOffset
        if (bytesToReadLong <= 0L) {
            return
        }
        if (bytesToReadLong > GC_LOG_SCAN_MAX_BYTES) {
            startOffset = knownLength - GC_LOG_SCAN_MAX_BYTES
            bytesToReadLong = GC_LOG_SCAN_MAX_BYTES.toLong()
            jvmGcLogRemainder = ""
        }

        val bytesToRead = bytesToReadLong.toInt()
        if (bytesToRead <= 0) {
            return
        }

        RandomAccessFile(jvmGcLogFile, "r").use { raf ->
            raf.seek(startOffset)
            val buffer = ByteArray(bytesToRead)
            raf.readFully(buffer)
            jvmGcLogOffset = startOffset + bytesToRead
            consumeGcLogChunk(
                chunkBytes = buffer,
                nowMs = nowMs,
                preserveRemainder = true
            )
        }
    }

    private fun primeGcHistory(nowMs: Long) {
        if (!jvmGcLogFile.isFile) {
            jvmGcLogOffset = 0L
            return
        }
        val knownLength = jvmGcLogFile.length().coerceAtLeast(0L)
        val startOffset = (knownLength - GC_LOG_HISTORY_SCAN_MAX_BYTES).coerceAtLeast(0L)
        val bytesToRead = (knownLength - startOffset).toInt()
        if (bytesToRead <= 0) {
            jvmGcLogOffset = knownLength
            return
        }

        RandomAccessFile(jvmGcLogFile, "r").use { raf ->
            raf.seek(startOffset)
            val buffer = ByteArray(bytesToRead)
            raf.readFully(buffer)
            jvmGcLogOffset = knownLength
            jvmGcLogRemainder = ""
            consumeGcLogChunk(
                chunkBytes = buffer,
                nowMs = nowMs,
                preserveRemainder = false
            )
        }
        pruneGcEvents(nowMs)
        val windowMs = resolveGcObservedWindowMs(nowMs)
        latestGcEventsPerMinute = calculateGcEventsPerMinute(windowMs)
    }

    private fun consumeGcLogChunk(
        chunkBytes: ByteArray,
        nowMs: Long,
        preserveRemainder: Boolean
    ) {
        var chunkText = String(chunkBytes, StandardCharsets.UTF_8)
        if (jvmGcLogRemainder.isNotEmpty()) {
            chunkText = jvmGcLogRemainder + chunkText
        }

        val endsWithLineBreak = chunkText.endsWith("\n") || chunkText.endsWith("\r")
        val parts = chunkText.split('\n')
        val lines = if (preserveRemainder && !endsWithLineBreak) {
            jvmGcLogRemainder = parts.lastOrNull().orEmpty()
            if (parts.isNotEmpty()) parts.dropLast(1) else emptyList()
        } else {
            jvmGcLogRemainder = ""
            parts
        }
        appendGcEventsFromLines(lines, nowMs)
    }

    private fun appendGcEventsFromLines(lines: List<String>, nowMs: Long) {
        if (lines.isEmpty()) {
            return
        }
        val gcLines = ArrayList<Pair<String, Double?>>(lines.size)
        var latestLogSeconds: Double? = null
        for (rawLine in lines) {
            val parsedSeconds = parseGcLogSeconds(rawLine)
            if (parsedSeconds != null) {
                latestLogSeconds = maxOf(latestLogSeconds ?: parsedSeconds, parsedSeconds)
            }
            if (isGcEventLine(rawLine)) {
                gcLines.add(rawLine to parsedSeconds)
            }
        }
        if (gcLines.isEmpty()) {
            return
        }

        for ((_, parsedSeconds) in gcLines) {
            val eventElapsedMs = if (parsedSeconds != null && latestLogSeconds != null) {
                val deltaMs = ((latestLogSeconds - parsedSeconds) * 1000.0).toLong()
                nowMs - deltaMs.coerceAtLeast(0L)
            } else {
                nowMs
            }
            gcEventTimestampsMs.addLast(eventElapsedMs.coerceAtMost(nowMs))
        }
    }

    private fun isGcEventLine(rawLine: String): Boolean {
        val line = rawLine.trim()
        if (line.isEmpty()) {
            return false
        }
        if (line.contains("[Full GC")) {
            return true
        }
        if (line.contains("[GC pause")) {
            return true
        }
        return line.contains("[GC ") &&
            !line.contains("[GC concurrent") &&
            !line.contains("[GC remark") &&
            !line.contains("[GC cleanup")
    }

    private fun parseGcLogSeconds(rawLine: String): Double? {
        val trimmed = rawLine.trimStart()
        val separatorIndex = trimmed.indexOf(':')
        if (separatorIndex <= 0) {
            return null
        }
        return trimmed.substring(0, separatorIndex).trim().toDoubleOrNull()
    }

    private fun pruneGcEvents(nowMs: Long) {
        val cutoffMs = nowMs - GC_WINDOW_DURATION_MS
        while (gcEventTimestampsMs.isNotEmpty() && gcEventTimestampsMs.first() < cutoffMs) {
            gcEventTimestampsMs.removeFirst()
        }
    }

    private fun resolveGcObservedWindowMs(nowMs: Long): Long {
        val sessionStartElapsedMs = readJvmLaunchStartedElapsedMs()
        if (sessionStartElapsedMs <= 0L || nowMs <= sessionStartElapsedMs) {
            return GC_WINDOW_DURATION_MS
        }
        return (nowMs - sessionStartElapsedMs)
            .coerceAtLeast(REFRESH_INTERVAL_MS)
            .coerceAtMost(GC_WINDOW_DURATION_MS)
    }

    private fun calculateGcEventsPerMinute(windowMs: Long): Int {
        if (gcEventTimestampsMs.isEmpty()) {
            return 0
        }
        if (windowMs >= GC_WINDOW_DURATION_MS) {
            return gcEventTimestampsMs.size
        }
        val scaled = gcEventTimestampsMs.size.toDouble() *
            GC_WINDOW_DURATION_MS.toDouble() /
            windowMs.coerceAtLeast(1L).toDouble()
        return scaled.toInt()
    }

    private fun readRssBytes(): Long? {
        return try {
            procStatusFile.useLines { lines ->
                lines.firstNotNullOfOrNull { line ->
                    if (!line.startsWith("VmRSS:")) {
                        return@firstNotNullOfOrNull null
                    }
                    val parts = line.trim().split(Regex("\\s+"))
                    parts.getOrNull(1)?.toLongOrNull()?.coerceAtLeast(0L)?.times(1024L)
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun readLatestGpuResourceSummary(): GpuResourceSummary? {
        if (!latestLogFile.isFile) {
            return null
        }
        return try {
            val length = latestLogFile.length().coerceAtLeast(0L)
            val startOffset = (length - GPU_SUMMARY_SCAN_MAX_BYTES).coerceAtLeast(0L)
            val bytesToRead = (length - startOffset).toInt()
            if (bytesToRead <= 0) {
                return null
            }
            RandomAccessFile(latestLogFile, "r").use { raf ->
                raf.seek(startOffset)
                val buffer = ByteArray(bytesToRead)
                raf.readFully(buffer)
                val text = String(buffer, StandardCharsets.UTF_8)
                val latestSummary = text.lineSequence()
                    .filter { line -> line.contains("[gdx-diag] GpuResources summary") }
                    .lastOrNull()
                    ?: return null
                val textureBytes = parseSummaryLong(latestSummary, "textureBytes") ?: 0L
                val frameBufferBytes = parseSummaryLong(latestSummary, "frameBufferBytes") ?: 0L
                val estimatedBytes = textureBytes + frameBufferBytes
                GpuResourceSummary(
                    estimatedBytes = estimatedBytes.takeIf { it > 0L },
                )
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseSummaryLong(line: String, key: String): Long? {
        val regex = synchronized(SUMMARY_NUMBER_REGEX_CACHE) {
            SUMMARY_NUMBER_REGEX_CACHE.getOrPut(key) { Regex("(?:^| )${Regex.escape(key)}=([0-9]+)") }
        }
        return regex.find(line)?.groupValues?.getOrNull(1)?.toLongOrNull()
    }

    private fun formatMb(bytes: Long): String {
        val valueMb = (bytes.coerceAtLeast(0L) / BYTES_PER_MB).toInt()
        return String.format(Locale.US, "%dMB", valueMb)
    }

    private fun formatJvmMemory(snapshot: JvmRuntimeMemorySnapshot?): String {
        if (snapshot == null) {
            return "--/--"
        }
        return formatMb(snapshot.heapUsedBytes) + "/" + formatMb(snapshot.heapMaxBytes)
    }

    /**
     * Keep the existing diagnostic archive snapshot format, off the UI thread.
     * The old mod HUD is disabled; this file no longer selects a second drawing path.
     */
    private fun writeSnapshotFile(
        fps: Float?,
        jvmText: String,
        gpuEstimatedText: String,
        totalMemText: String,
        gcText: String
    ) {
        try {
            val fpsText = fps?.let { String.format(Locale.US, "%.1f", it) } ?: "--"
            val line = "renderer=${rendererSummary};fps=${fpsText};jvm=${jvmText};gpu=${gpuEstimatedText};mem=${totalMemText};gc=${gcText}\n"
            snapshotFile.writeText(line, Charsets.UTF_8)
        } catch (_: Throwable) {}
    }

}

internal fun applyPerformanceOverlayPositionOffset(
    overlayView: View,
    settings: PerformanceOverlaySettings,
) {
    if (settings.position != PerformanceOverlayPosition.CUSTOM) {
        if (overlayView.translationX != 0f) overlayView.translationX = 0f
        if (overlayView.translationY != 0f) overlayView.translationY = 0f
        return
    }
    val parent = overlayView.parent as? View ?: return
    val parentWidth = (parent.width - parent.paddingLeft - parent.paddingRight).coerceAtLeast(0)
    val parentHeight = (parent.height - parent.paddingTop - parent.paddingBottom).coerceAtLeast(0)
    val overlayWidth = overlayView.width
    val overlayHeight = overlayView.height
    if (parentWidth <= 0 || parentHeight <= 0 || overlayWidth <= 0 || overlayHeight <= 0) {
        return
    }
    val offset = resolvePerformanceOverlayOffset(
        settings = settings,
        containerWidth = parentWidth,
        containerHeight = parentHeight,
        overlayWidth = overlayWidth,
        overlayHeight = overlayHeight,
    )
    val targetX = offset.x.toFloat()
    val targetY = offset.y.toFloat()
    if (overlayView.translationX != targetX) overlayView.translationX = targetX
    if (overlayView.translationY != targetY) overlayView.translationY = targetY
}

package io.stamethyst.backend.diag

import android.app.Service
import android.content.Intent
import android.os.IBinder
import io.stamethyst.config.RuntimePaths

class LogcatCaptureService : Service() {
    companion object {
        const val ACTION_START_CAPTURE = "io.stamethyst.action.START_LOGCAT_CAPTURE"
        const val ACTION_STOP_CAPTURE = "io.stamethyst.action.STOP_LOGCAT_CAPTURE"
        const val ACTION_STOP_AND_CLEAR_CAPTURE = "io.stamethyst.action.STOP_AND_CLEAR_LOGCAT_CAPTURE"
        const val EXTRA_SESSION_STARTED_AT_MS = "io.stamethyst.extra.SESSION_STARTED_AT_MS"

        internal fun buildSystemLogcatCommandForCapture(): List<String> {
            return PackageLogcatCaptureWorker.buildSystemLogcatCommandForCapture()
        }

        internal fun buildPidLogcatCommandForCapture(pid: Int): List<String> {
            return PackageLogcatCaptureWorker.buildPidLogcatCommandForCapture(pid)
        }

        internal fun isTrackedProcessName(processName: String, packageName: String): Boolean {
            return PackageLogcatCaptureWorker.isTrackedPackageProcessName(processName, packageName)
        }
    }

    private var captureWorker: PackageLogcatCaptureWorker? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_CAPTURE -> {
                val sessionStartedAtMs = intent.getLongExtra(EXTRA_SESSION_STARTED_AT_MS, 0L)
                ensureCaptureWorker().start(sessionStartedAtMs = sessionStartedAtMs, restartIfRunning = true)
                return START_NOT_STICKY
            }

            ACTION_STOP_CAPTURE -> {
                ensureCaptureWorker().stop(waitForThread = true)
                stopSelf(startId)
                return START_NOT_STICKY
            }

            ACTION_STOP_AND_CLEAR_CAPTURE -> {
                ensureCaptureWorker().stopAndClear()
                stopSelf(startId)
                return START_NOT_STICKY
            }

            else -> {
                if (captureWorker?.isRunning() != true) {
                    stopSelf(startId)
                }
                return START_NOT_STICKY
            }
        }
    }

    override fun onDestroy() {
        captureWorker?.stop(waitForThread = false)
        super.onDestroy()
    }

    private fun ensureCaptureWorker(): PackageLogcatCaptureWorker {
        val existing = captureWorker
        if (existing != null) {
            return existing
        }
        return PackageLogcatCaptureWorker(
            applicationContext = applicationContext,
            config = PackageLogcatCaptureConfig(
                captureLabel = "game logcat capture",
                appBaseFile = RuntimePaths.logcatAppCaptureLog(applicationContext),
                systemBaseFile = RuntimePaths.logcatSystemCaptureLog(applicationContext),
                listCaptureFiles = { RuntimePaths.listLogcatCaptureFiles(applicationContext) },
                trackedProcessMatcher = { processName, packageName ->
                    isTrackedProcessName(processName, packageName)
                },
                clearCaptureFilesOnStart = true
            ),
            onCaptureFinished = { stopSelf() }
        ).also { worker ->
            captureWorker = worker
        }
    }
}

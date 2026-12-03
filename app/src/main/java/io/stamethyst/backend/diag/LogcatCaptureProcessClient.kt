package io.stamethyst.backend.diag

import android.content.Context
import android.content.Intent
import io.stamethyst.backend.background.ForegroundServiceSupport
import io.stamethyst.config.RuntimePaths

internal object LogcatCaptureProcessClient {
    private const val TAG = "LogcatCaptureClient"

    fun startCapture(context: Context, sessionStartedAtMs: Long) {
        val appContext = context.applicationContext
        val serviceIntent = Intent(appContext, LogcatCaptureService::class.java).apply {
            action = LogcatCaptureService.ACTION_START_CAPTURE
            putExtra(LogcatCaptureService.EXTRA_SESSION_STARTED_AT_MS, sessionStartedAtMs)
        }
        ForegroundServiceSupport.safeStartService(appContext, serviceIntent, TAG, "startCapture")
    }

    fun stopCapture(context: Context) {
        ForegroundServiceSupport.safeStopService(
            context = context,
            serviceClass = LogcatCaptureService::class.java,
            logTag = TAG,
        )
    }

    fun stopAndClearCapture(context: Context) {
        val appContext = context.applicationContext
        val serviceIntent = Intent(appContext, LogcatCaptureService::class.java).apply {
            action = LogcatCaptureService.ACTION_STOP_AND_CLEAR_CAPTURE
        }
        if (!ForegroundServiceSupport.safeStartService(appContext, serviceIntent, TAG, "stopAndClear")) {
            ForegroundServiceSupport.safeStopService(appContext, LogcatCaptureService::class.java, TAG)
            runCatching {
                RuntimePaths.listLogcatCaptureFiles(appContext).forEach { it.delete() }
            }
        }
    }
}

package io.stamethyst.backend.diag

import android.content.Context
import android.content.Intent
import io.stamethyst.backend.background.ForegroundServiceSupport
import io.stamethyst.config.RuntimePaths

internal object LauncherLogcatCaptureProcessClient {
    private const val TAG = "LauncherLogcatClient"

    fun startCapture(context: Context) {
        val appContext = context.applicationContext
        val serviceIntent = Intent(appContext, LauncherLogcatCaptureService::class.java).apply {
            action = LauncherLogcatCaptureService.ACTION_START_CAPTURE
        }
        ForegroundServiceSupport.safeStartService(appContext, serviceIntent, TAG, "startCapture")
    }

    fun stopCapture(context: Context) {
        ForegroundServiceSupport.safeStopService(
            context = context,
            serviceClass = LauncherLogcatCaptureService::class.java,
            logTag = TAG,
        )
    }

    fun stopAndClearCapture(context: Context) {
        val appContext = context.applicationContext
        val serviceIntent = Intent(appContext, LauncherLogcatCaptureService::class.java).apply {
            action = LauncherLogcatCaptureService.ACTION_STOP_AND_CLEAR_CAPTURE
        }
        if (!ForegroundServiceSupport.safeStartService(appContext, serviceIntent, TAG, "stopAndClear")) {
            ForegroundServiceSupport.safeStopService(appContext, LauncherLogcatCaptureService::class.java, TAG)
            runCatching {
                RuntimePaths.listLauncherLogcatCaptureFiles(appContext).forEach { it.delete() }
            }
        }
    }
}

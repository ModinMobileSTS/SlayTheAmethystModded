package io.stamethyst.backend.background

import android.app.Notification
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.ServiceCompat

/**
 * Shared Android Foreground Service lifecycle helpers.
 *
 * Centralizes API-level `startForegroundService` / `ServiceCompat.startForeground` handling,
 * `ForegroundServiceStartNotAllowedException` detection, and background-safe `startService` /
 * `stopService` wrappers so individual services cannot accidentally violate the 5-second FGS
 * contract or crash on Android 8+/12+ background start restrictions.
 */
internal object ForegroundServiceSupport {
    private const val FGS_START_NOT_ALLOWED_CLASS =
        "android.app.ForegroundServiceStartNotAllowedException"

    fun isForegroundServiceStartRejected(
        error: Throwable,
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): Boolean = sdkInt >= Build.VERSION_CODES.S &&
        error is IllegalStateException &&
        error.javaClass.name == FGS_START_NOT_ALLOWED_CLASS

    fun isBackgroundServiceStartRejected(
        error: Throwable,
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): Boolean = sdkInt >= Build.VERSION_CODES.O && error is IllegalStateException

    fun foregroundServiceTypeDataSync(sdkInt: Int = Build.VERSION.SDK_INT): Int =
        if (sdkInt >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0

    fun startForegroundServiceCompat(context: Context, intent: Intent): Result<ComponentName?> = runCatching {
        val appContext = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            appContext.startForegroundService(intent)
        } else {
            appContext.startService(intent)
        }
    }

    fun startForegroundDataSync(
        service: Service,
        notificationId: Int,
        notification: Notification,
    ): Result<Unit> = runCatching {
        ServiceCompat.startForeground(
            service,
            notificationId,
            notification,
            foregroundServiceTypeDataSync(),
        )
    }

    fun stopForegroundRemoveCompat(service: Service) {
        runCatching {
            ServiceCompat.stopForeground(service, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
    }

    /**
     * Dispatches a non-foreground control intent only when Android allows background service
     * starts (e.g. app is foreground or the service already holds foreground importance).
     * Returns `false` instead of crashing when Android rejects background start.
     */
    fun safeStartService(
        context: Context,
        intent: Intent,
        logTag: String,
        actionLabel: String,
    ): Boolean {
        val appContext = context.applicationContext
        return try {
            appContext.startService(intent) != null
        } catch (error: IllegalStateException) {
            if (!isBackgroundServiceStartRejected(error)) throw error
            Log.w(logTag, "Skipped background startService($actionLabel): ${error.message}")
            false
        }
    }

    /**
     * Stops a service using `Context.stopService`, which is always permitted from the background
     * on all Android versions and never triggers background start restrictions.
     */
    fun safeStopService(
        context: Context,
        serviceClass: Class<out Service>,
        logTag: String,
    ): Boolean {
        val appContext = context.applicationContext
        return runCatching {
            appContext.stopService(Intent(appContext, serviceClass))
        }.onFailure { error ->
            Log.w(logTag, "Failed to stop ${serviceClass.simpleName}", error)
        }.getOrDefault(false)
    }
}

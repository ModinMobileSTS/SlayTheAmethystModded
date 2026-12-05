package io.stamethyst.backend.background

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import io.stamethyst.LauncherActivity
import io.stamethyst.R
import io.stamethyst.backend.notify.ForegroundNotificationIds

/**
 * Single main-process foreground keep-alive service driven by [LauncherBackgroundWorkRegistry].
 *
 * Holds a single consolidated notification and a [BackgroundExecutionLock] while one or more
 * main-process tasks (game JAR download, resource pack setup, legacy Workshop migration,
 * SlingBreak install, mod import/patching, exports/imports) hold an active [BackgroundWorkLease].
 */
class LauncherBackgroundWorkService : Service() {
    companion object {
        private const val TAG = "LauncherBgWorkService"
        private const val ACTION_KEEP_ALIVE = "io.stamethyst.action.LAUNCHER_BACKGROUND_WORK"
        private const val CHANNEL_ID = "launcher_background_work"
        private val NOTIFICATION_ID = ForegroundNotificationIds.LAUNCHER_BACKGROUND_WORK
        private const val NOTIFICATION_UPDATE_MIN_INTERVAL_MS = 400L

        internal fun ensureStarted(context: Context): Boolean {
            val appContext = context.applicationContext ?: context
            val intent = Intent(appContext, LauncherBackgroundWorkService::class.java).apply {
                action = ACTION_KEEP_ALIVE
            }
            return ForegroundServiceSupport.startForegroundServiceCompat(appContext, intent).fold(
                onSuccess = { true },
                onFailure = { error ->
                    if (!ForegroundServiceSupport.isForegroundServiceStartRejected(error) &&
                        !ForegroundServiceSupport.isBackgroundServiceStartRejected(error)
                    ) {
                        throw error
                    }
                    Log.w(TAG, "Deferred LauncherBackgroundWorkService start while app is in background", error)
                    false
                },
            )
        }

        internal fun stop(context: Context) {
            ForegroundServiceSupport.safeStopService(
                context = context,
                serviceClass = LauncherBackgroundWorkService::class.java,
                logTag = TAG,
            )
        }
    }

    private val lifecycleLock = Any()
    private val serviceHost = object : LauncherBackgroundWorkRegistry.ServiceHost {
        override fun onEntriesUpdated(entries: List<BackgroundWorkEntry>) {
            handleEntriesUpdated(entries)
        }

        override fun onAllEntriesReleased() {
            stopIfIdle()
        }
    }
    private val executionLock by lazy {
        BackgroundExecutionLock(this, tagSuffix = "launcher-bg-work", logTag = TAG)
    }
    @Volatile
    private var lastStartId: Int = 0
    @Volatile
    private var destroying: Boolean = false
    @Volatile
    private var lastNotificationUpdateMs: Long = 0L
    @Volatile
    private var lastSummaryTitle: String = ""
    @Volatile
    private var lastSummaryContent: String = ""
    @Volatile
    private var lastSummaryProgress: Int? = null

    override fun onCreate() {
        super.onCreate()
        destroying = false
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val currentEntries = synchronized(lifecycleLock) {
            if (startId > 0) {
                lastStartId = startId
            }
            destroying = false
            LauncherBackgroundWorkRegistry.shared.attachServiceHost(serviceHost)
        }
        val summary = LauncherBackgroundWorkRegistry.summarizeNotification(currentEntries)
        // Always satisfy Android's startForegroundService() contract synchronously before deciding
        // whether all leases already finished while the start intent was in flight.
        val foregroundResult = ForegroundServiceSupport.startForegroundDataSync(
            service = this,
            notificationId = NOTIFICATION_ID,
            notification = buildNotification(summary),
        )
        if (foregroundResult.isFailure) {
            Log.w(TAG, "Unable to enter foreground for LauncherBackgroundWorkService", foregroundResult.exceptionOrNull())
            synchronized(lifecycleLock) {
                LauncherBackgroundWorkRegistry.shared.detachServiceHost(serviceHost)
                destroying = true
            }
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (currentEntries.isEmpty()) {
            stopIfIdle()
            return START_NOT_STICKY
        }
        synchronized(lifecycleLock) {
            if (!destroying) {
                executionLock.ensureHeld()
                recordPublishedSummary(summary, SystemClock.elapsedRealtime())
            }
        }
        return START_NOT_STICKY
    }

    private fun handleEntriesUpdated(entries: List<BackgroundWorkEntry>) {
        val summaryToPost: BackgroundWorkNotificationSummary? = synchronized(lifecycleLock) {
            if (destroying) return
            if (entries.isEmpty()) {
                stopIfIdleLocked()
                return
            }
            val now = SystemClock.elapsedRealtime()
            executionLock.ensureHeld(now)
            val summary = LauncherBackgroundWorkRegistry.summarizeNotification(entries)
            val titleChanged = summary.title != lastSummaryTitle
            val unchanged = !titleChanged &&
                summary.content == lastSummaryContent &&
                summary.progressPercent == lastSummaryProgress
            if (unchanged) return
            if (!titleChanged && now - lastNotificationUpdateMs < NOTIFICATION_UPDATE_MIN_INTERVAL_MS) {
                return
            }
            recordPublishedSummary(summary, now)
            summary
        }
        if (summaryToPost != null) {
            runCatching {
                synchronized(lifecycleLock) {
                    if (destroying) return@runCatching
                    getSystemService(NotificationManager::class.java)
                        ?.notify(NOTIFICATION_ID, buildNotification(summaryToPost))
                }
            }
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "Foreground dataSync timeout reached (startId=$startId, fgsType=$fgsType); releasing keep-alive")
        synchronized(lifecycleLock) {
            destroying = true
            LauncherBackgroundWorkRegistry.shared.detachServiceHost(serviceHost)
            executionLock.release()
            ForegroundServiceSupport.stopForegroundRemoveCompat(this)
            stopSelf(startId)
        }
    }

    override fun onDestroy() {
        synchronized(lifecycleLock) {
            destroying = true
            LauncherBackgroundWorkRegistry.shared.detachServiceHost(serviceHost)
            executionLock.release()
        }
        super.onDestroy()
    }

    private fun stopIfIdle() {
        synchronized(lifecycleLock) {
            stopIfIdleLocked()
        }
    }

    private fun stopIfIdleLocked() {
        if (destroying) return
        // Atomically verify there are no active leases and detach from the registry before
        // tearing down locks/foreground so a concurrent acquire() sees host == null and starts
        // a fresh foreground service instead of attaching to a stopping instance.
        if (!LauncherBackgroundWorkRegistry.shared.detachServiceHostIfIdle(serviceHost)) return
        destroying = true
        executionLock.release()
        ForegroundServiceSupport.stopForegroundRemoveCompat(this)
        val stopId = lastStartId
        if (stopId > 0) {
            stopSelfResult(stopId)
        } else {
            stopSelf()
        }
    }

    private fun recordPublishedSummary(summary: BackgroundWorkNotificationSummary, nowMs: Long) {
        lastSummaryTitle = summary.title
        lastSummaryContent = summary.content
        lastSummaryProgress = summary.progressPercent
        lastNotificationUpdateMs = nowMs
    }

    private fun buildNotification(summary: BackgroundWorkNotificationSummary): Notification {
        ensureNotificationChannel()
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, LauncherActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_cloud)
            .setContentTitle(summary.title)
            .setContentText(summary.content)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .apply {
                summary.progressPercent?.let { percent ->
                    setProgress(100, percent, false)
                }
            }
            .build()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "启动器后台任务", NotificationManager.IMPORTANCE_LOW),
        )
    }
}

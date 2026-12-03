package io.stamethyst.backend.background

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log

/**
 * Shared CPU + Wi-Fi lock helper for long-running foreground services.
 *
 * A foreground service protects the process from background freezing/LMK, but with the screen off
 * Android can still suspend the CPU (Doze) and put the Wi-Fi radio into power-save mode, stalling
 * worker threads or dropping sockets. This wrapper pairs a bounded `PARTIAL_WAKE_LOCK` (with
 * explicit periodic renewal on progress) with an API-appropriate `WifiLock`.
 */
internal class BackgroundExecutionLock private constructor(
    private val logTag: String,
    private val leaseMsProvider: () -> Long,
    private val renewIntervalMs: Long,
    private val clockElapsedMs: () -> Long,
    private val backend: LockBackend,
) {
    internal interface LockBackend {
        fun acquireCpu(leaseMs: Long): Boolean
        fun renewCpu(leaseMs: Long): Boolean
        fun releaseCpu()
        fun acquireWifi(): Boolean
        fun releaseWifi()
    }

    constructor(
        context: Context,
        tagSuffix: String,
        logTag: String,
        leaseMsProvider: () -> Long = { DEFAULT_LEASE_MS },
        renewIntervalMs: Long = DEFAULT_RENEW_INTERVAL_MS,
        acquireWifiLock: Boolean = true,
    ) : this(
        logTag = logTag,
        leaseMsProvider = leaseMsProvider,
        renewIntervalMs = renewIntervalMs,
        clockElapsedMs = SystemClock::elapsedRealtime,
        backend = AndroidLockBackend(
            contextProvider = { context.applicationContext ?: context },
            tagSuffix = tagSuffix,
            enableWifiLock = acquireWifiLock,
        ),
    )

    private val lock = Any()
    @Volatile
    private var active = false
    @Volatile
    private var renewedAtMs = 0L
    private var currentLeaseMs = MIN_LEASE_MS

    val isActive: Boolean
        get() = active

    /**
     * Acquires (or refreshes) the CPU and Wi-Fi locks with a freshly computed bounded lease.
     * Safe to call repeatedly; any previous lease is replaced cleanly.
     */
    fun acquire() {
        synchronized(lock) {
            releaseLocked()
            val leaseMs = safeLeaseMs()
            currentLeaseMs = leaseMs
            renewedAtMs = clockElapsedMs()
            val cpuAcquired = runCatching { backend.acquireCpu(leaseMs) }
                .onFailure { Log.w(logTag, "Unable to acquire CPU wake lock", it) }
                .getOrDefault(false)
            // Keep Wi-Fi awake independently of PowerManager availability so a device where
            // PowerManager failed still benefits from keeping the radio out of power save.
            val wifiAcquired = runCatching { backend.acquireWifi() }
                .onFailure { Log.w(logTag, "Unable to acquire Wi-Fi lock", it) }
                .getOrDefault(false)
            active = cpuAcquired || wifiAcquired
        }
    }

    /**
     * Ensures the lock is held; if already active, renews the bounded CPU lease when due.
     */
    fun ensureHeld(nowElapsedMs: Long = clockElapsedMs()) {
        if (!active) {
            acquire()
            return
        }
        renewIfDue(nowElapsedMs)
    }

    /**
     * Pushes the bounded CPU wake-lock expiry forward while work continues making progress.
     */
    fun renewIfDue(nowElapsedMs: Long = clockElapsedMs()) {
        if (!active) return
        if (nowElapsedMs - renewedAtMs < renewIntervalMs) return
        synchronized(lock) {
            if (!active) return
            if (nowElapsedMs - renewedAtMs < renewIntervalMs) return
            val leaseMs = safeLeaseMs()
            currentLeaseMs = leaseMs
            renewedAtMs = nowElapsedMs
            runCatching { backend.renewCpu(leaseMs) }
                .onFailure { Log.w(logTag, "Unable to renew CPU wake lock", it) }
        }
    }

    /** Releases both CPU and Wi-Fi locks idempotently. */
    fun release() {
        synchronized(lock) {
            releaseLocked()
        }
    }

    private fun releaseLocked() {
        active = false
        renewedAtMs = 0L
        runCatching { backend.releaseWifi() }
            .onFailure { Log.w(logTag, "Unable to release Wi-Fi lock", it) }
        runCatching { backend.releaseCpu() }
            .onFailure { Log.w(logTag, "Unable to release CPU wake lock", it) }
    }

    private fun safeLeaseMs(): Long = runCatching { leaseMsProvider() }
        .getOrDefault(DEFAULT_LEASE_MS)
        .coerceAtLeast(MIN_LEASE_MS)

    private class AndroidLockBackend(
        private val contextProvider: () -> Context?,
        private val tagSuffix: String,
        private val enableWifiLock: Boolean,
    ) : LockBackend {
        private var wakeLock: PowerManager.WakeLock? = null
        private var wifiLock: WifiManager.WifiLock? = null

        private fun resolveTag(appContext: Context): String {
            val pkg = runCatching { appContext.packageName }.getOrNull().orEmpty().ifBlank { "io.stamethyst" }
            return "$pkg:$tagSuffix"
        }

        override fun acquireCpu(leaseMs: Long): Boolean {
            val appContext = contextProvider() ?: return false
            val powerManager = appContext.getSystemService(PowerManager::class.java) ?: return false
            val created = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, resolveTag(appContext)).apply {
                setReferenceCounted(false)
                acquire(leaseMs)
            }
            wakeLock = created
            return true
        }

        override fun renewCpu(leaseMs: Long): Boolean {
            val existing = wakeLock ?: return acquireCpu(leaseMs)
            // Bounded leases cannot be extended in place on all Android versions; replace cleanly.
            if (existing.isHeld) {
                existing.release()
            }
            existing.acquire(leaseMs)
            return true
        }

        override fun releaseCpu() {
            val existing = wakeLock ?: return
            wakeLock = null
            if (existing.isHeld) {
                existing.release()
            }
        }

        override fun acquireWifi(): Boolean {
            if (!enableWifiLock) return false
            val appContext = contextProvider() ?: return false
            val manager = appContext.getSystemService(WifiManager::class.java) ?: return false
            val mode = preferredWifiLockMode()
            val created = manager.createWifiLock(mode, resolveTag(appContext)).apply {
                setReferenceCounted(false)
                acquire()
            }
            wifiLock = created
            return true
        }

        override fun releaseWifi() {
            val existing = wifiLock ?: return
            wifiLock = null
            if (existing.isHeld) {
                existing.release()
            }
        }
    }

    companion object {
        const val DEFAULT_LEASE_MS = 5 * 60_000L
        const val MIN_LEASE_MS = 60_000L
        const val DEFAULT_RENEW_INTERVAL_MS = 60_000L

        internal fun forTest(
            logTag: String = "BackgroundExecutionLockTest",
            leaseMsProvider: () -> Long = { DEFAULT_LEASE_MS },
            renewIntervalMs: Long = DEFAULT_RENEW_INTERVAL_MS,
            clockElapsedMs: () -> Long,
            backend: LockBackend,
        ): BackgroundExecutionLock = BackgroundExecutionLock(
            logTag = logTag,
            leaseMsProvider = leaseMsProvider,
            renewIntervalMs = renewIntervalMs,
            clockElapsedMs = clockElapsedMs,
            backend = backend,
        )
    }
}

/**
 * Selects the effective Wi-Fi lock mode for the current Android API level.
 *
 * `WIFI_MODE_FULL_HIGH_PERF` was deprecated in API 29 and became a no-op on newer Android
 * releases; `WIFI_MODE_FULL_LOW_LATENCY` is the supported mode on Android 10+.
 */
@Suppress("DEPRECATION")
internal fun preferredWifiLockMode(sdkInt: Int = Build.VERSION.SDK_INT): Int =
    if (sdkInt >= Build.VERSION_CODES.Q) {
        WifiManager.WIFI_MODE_FULL_LOW_LATENCY
    } else {
        WifiManager.WIFI_MODE_FULL_HIGH_PERF
    }

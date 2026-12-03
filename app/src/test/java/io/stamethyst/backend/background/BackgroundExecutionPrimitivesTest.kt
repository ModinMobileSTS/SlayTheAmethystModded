package io.stamethyst.backend.background

import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundExecutionPrimitivesTest {
    private class FakeBackend(
        var failCpuAcquire: Boolean = false,
        var failWifiAcquire: Boolean = false,
    ) : BackgroundExecutionLock.LockBackend {
        val cpuAcquireLeases = mutableListOf<Long>()
        val cpuRenewLeases = mutableListOf<Long>()
        var cpuReleaseCount = 0
        var wifiAcquireCount = 0
        var wifiReleaseCount = 0

        override fun acquireCpu(leaseMs: Long): Boolean {
            if (failCpuAcquire) throw SecurityException("cpu lock denied")
            cpuAcquireLeases += leaseMs
            return true
        }

        override fun renewCpu(leaseMs: Long): Boolean {
            cpuRenewLeases += leaseMs
            return true
        }

        override fun releaseCpu() {
            cpuReleaseCount += 1
        }

        override fun acquireWifi(): Boolean {
            if (failWifiAcquire) throw SecurityException("wifi lock denied")
            wifiAcquireCount += 1
            return true
        }

        override fun releaseWifi() {
            wifiReleaseCount += 1
        }
    }

    @Test
    fun acquireRenewAndReleaseFollowBoundedLeaseSchedule() {
        var now = 1_000L
        val backend = FakeBackend()
        val lock = BackgroundExecutionLock.forTest(
            leaseMsProvider = { 180_000L },
            renewIntervalMs = 60_000L,
            clockElapsedMs = { now },
            backend = backend,
        )

        lock.acquire()
        assertTrue(lock.isActive)
        assertEquals(listOf(180_000L), backend.cpuAcquireLeases)
        assertEquals(1, backend.wifiAcquireCount)

        // Too soon to renew.
        now += 30_000L
        lock.renewIfDue(now)
        assertTrue(backend.cpuRenewLeases.isEmpty())

        // Past the renew interval: lease is pushed forward.
        now += 30_000L
        lock.renewIfDue(now)
        assertEquals(listOf(180_000L), backend.cpuRenewLeases)

        // ensureHeld reuses the existing lock instead of re-acquiring Wi-Fi.
        now += 10_000L
        lock.ensureHeld(now)
        assertEquals(1, backend.wifiAcquireCount)
        assertEquals(1, backend.cpuAcquireLeases.size)

        lock.release()
        assertFalse(lock.isActive)
        assertEquals(2, backend.cpuReleaseCount) // 1 during acquire's cleanup + 1 on release
        assertEquals(2, backend.wifiReleaseCount)

        // Renew after release is a no-op.
        now += 120_000L
        lock.renewIfDue(now)
        assertEquals(1, backend.cpuRenewLeases.size)
    }

    @Test
    fun cpuAndWifiLocksFailIndependently() {
        val cpuFails = FakeBackend(failCpuAcquire = true)
        val lockWithWifiOnly = BackgroundExecutionLock.forTest(
            clockElapsedMs = { 5_000L },
            backend = cpuFails,
        )
        lockWithWifiOnly.acquire()
        assertTrue(lockWithWifiOnly.isActive)
        assertEquals(1, cpuFails.wifiAcquireCount)

        val wifiFails = FakeBackend(failWifiAcquire = true)
        val lockWithCpuOnly = BackgroundExecutionLock.forTest(
            leaseMsProvider = { 10L }, // below minimum; must be clamped to MIN_LEASE_MS
            clockElapsedMs = { 5_000L },
            backend = wifiFails,
        )
        lockWithCpuOnly.acquire()
        assertTrue(lockWithCpuOnly.isActive)
        assertEquals(listOf(BackgroundExecutionLock.MIN_LEASE_MS), wifiFails.cpuAcquireLeases)
    }

    @Test
    @Suppress("DEPRECATION")
    fun preferredWifiLockModeUsesLowLatencyOnAndroid10Plus() {
        assertEquals(
            WifiManager.WIFI_MODE_FULL_HIGH_PERF,
            preferredWifiLockMode(Build.VERSION_CODES.P),
        )
        assertEquals(
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY,
            preferredWifiLockMode(Build.VERSION_CODES.Q),
        )
        assertEquals(
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY,
            preferredWifiLockMode(Build.VERSION_CODES.UPSIDE_DOWN_CAKE),
        )
    }

    @Test
    fun foregroundServiceTypeAndErrorClassificationMatchApiLevels() {
        assertEquals(0, ForegroundServiceSupport.foregroundServiceTypeDataSync(Build.VERSION_CODES.P))
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            ForegroundServiceSupport.foregroundServiceTypeDataSync(Build.VERSION_CODES.Q),
        )
        assertTrue(
            ForegroundServiceSupport.isBackgroundServiceStartRejected(
                IllegalStateException("Not allowed to start service Intent"),
                sdkInt = Build.VERSION_CODES.O,
            ),
        )
        assertFalse(
            ForegroundServiceSupport.isBackgroundServiceStartRejected(
                IllegalStateException("Not allowed"),
                sdkInt = Build.VERSION_CODES.N_MR1,
            ),
        )
        assertFalse(
            ForegroundServiceSupport.isForegroundServiceStartRejected(
                IllegalStateException("generic"),
                sdkInt = Build.VERSION_CODES.S,
            ),
        )
    }
}

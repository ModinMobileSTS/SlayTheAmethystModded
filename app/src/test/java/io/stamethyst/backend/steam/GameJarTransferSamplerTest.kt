package io.stamethyst.backend.steam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameJarTransferSamplerTest {
    @Test
    fun samplerComputesNetworkPeakDiskAndProgressRates() {
        val sampler = GameJarTransferSampler()
        val initial = GameJarDownloadSnapshot(
            status = GameJarDownloadStatus.DOWNLOADING,
            downloadedBytes = 10_000_000L,
            totalBytes = 500_000_000L,
            receivedBytes = 8_000_000L,
            diskWriteBytes = 10_000_000L,
            writeProgressBytes = 10_000_000L,
        )
        val firstTrace = sampler.sample(initial, nowMs = 1_000L)
        assertTrue(firstTrace.samples.isEmpty())
        assertEquals(0, firstTrace.revision)

        val second = initial.copy(
            downloadedBytes = 22_000_000L,
            receivedBytes = 18_000_000L,
            diskWriteBytes = 21_000_000L,
            writeProgressBytes = 21_000_000L,
        )
        val secondTrace = sampler.sample(second, nowMs = 2_000L)
        assertEquals(1, secondTrace.samples.size)
        assertEquals(10_000_000L, secondTrace.samples.last().networkBytesPerSecond)
        assertEquals(11_000_000L, secondTrace.samples.last().diskBytesPerSecond)
        assertEquals(10_000_000L, secondTrace.peakNetworkBytesPerSecond)
        assertEquals(12_000_000L, secondTrace.progressBytesPerSecond)
        assertEquals(1, secondTrace.revision)

        val third = second.copy(
            downloadedBytes = 26_000_000L,
            receivedBytes = 21_000_000L,
            diskWriteBytes = 25_000_000L,
        )
        val thirdTrace = sampler.sample(third, nowMs = 3_000L)
        assertEquals(2, thirdTrace.samples.size)
        assertEquals(3_000_000L, thirdTrace.samples.last().networkBytesPerSecond)
        assertEquals(10_000_000L, thirdTrace.peakNetworkBytesPerSecond)
        assertEquals(2, thirdTrace.revision)
    }

    @Test
    fun samplerRetainsTraceWhenPaused() {
        val sampler = GameJarTransferSampler()
        val active = GameJarDownloadSnapshot(
            status = GameJarDownloadStatus.DOWNLOADING,
            downloadedBytes = 1_000L,
            receivedBytes = 1_000L,
            diskWriteBytes = 1_000L,
        )
        sampler.sample(active, nowMs = 1_000L)
        val sampled = sampler.sample(
            active.copy(downloadedBytes = 5_000L, receivedBytes = 4_000L, diskWriteBytes = 5_000L),
            nowMs = 2_000L,
        )
        assertEquals(1, sampled.samples.size)

        val pausedTrace = sampler.sample(
            active.copy(status = GameJarDownloadStatus.PAUSED, trace = sampled),
            nowMs = 4_000L,
        )
        assertEquals(sampled, pausedTrace)
    }

    @Test
    fun snapshotStatusFlagsMatchLifecycle() {
        val idle = GameJarDownloadSnapshot()
        assertFalse(idle.isActive)
        assertFalse(idle.isActiveOrFailed)
        assertFalse(idle.canPauseOrResume)

        val downloading = GameJarDownloadSnapshot(status = GameJarDownloadStatus.DOWNLOADING)
        assertTrue(downloading.isActive)
        assertTrue(downloading.canPauseOrResume)

        val importing = GameJarDownloadSnapshot(status = GameJarDownloadStatus.IMPORTING)
        assertTrue(importing.isActive)
        assertFalse(importing.canPauseOrResume)

        val failed = GameJarDownloadSnapshot(
            status = GameJarDownloadStatus.FAILED,
            requiresSteamLogin = true,
        )
        assertFalse(failed.isActive)
        assertTrue(failed.isFailed)
        assertTrue(failed.isActiveOrFailed)
        assertNull(failed.totalBytes)
        assertNotNull(failed.trace)
    }
}

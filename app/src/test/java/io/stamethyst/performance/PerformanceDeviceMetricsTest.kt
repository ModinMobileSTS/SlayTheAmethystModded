package io.stamethyst.performance

import org.junit.Assert.*
import org.junit.Test

class PerformanceDeviceMetricsTest {
    @Test fun cpuCountersExcludeDoubleCountedGuestTimeAndIncludeIoWaitAsIdle() {
        val times = parseCpuTimes("cpu  100 0 50 800 30 10 5 5 99 77\ncpu0 10 0 5 80 3 1 0 1\nintr 123")
        assertEquals(CpuTimes(1000, 830), times["cpu"])
        assertEquals(CpuTimes(100, 83), times["cpu0"])
        assertEquals(2, times.size)
        assertEquals(50f, cpuUsage(CpuTimes(100, 80), CpuTimes(200, 130))!!, .001f)
    }

    @Test fun firstSamplesPermissionErrorsAndCounterResetsDoNotFabricateCpuUse() {
        assertTrue(parseCpuTimes("").isEmpty())
        assertTrue(parseCpuTimes("cpu invalid\ncpu0 -1 0 0 1").isEmpty())
        assertNull(cpuUsage(null, CpuTimes(100, 80)))
        assertNull(cpuUsage(CpuTimes(100, 80), CpuTimes(100, 80)))
        assertNull(cpuUsage(CpuTimes(100, 80), CpuTimes(50, 40)))
        assertNull(cpuUsage(CpuTimes(100, 80), CpuTimes(110, 100)))
    }
}

package io.stamethyst.ui.main

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModHandleGestureTest {
    @Test fun shortReleaseWithMinorJitterIsATap() {
        assertTrue(tap(0, 0f))
        assertTrue(tap(100, 1f))
        assertTrue(tap(499, 7.9f))
    }

    @Test fun draggingDoesNotOpenTheMenu() {
        assertFalse(tap(50, 8f))
        assertFalse(tap(50, 25f))
    }

    @Test fun longPressReleaseDoesNotBecomeATap() {
        assertFalse(tap(500, 0f))
        assertFalse(tap(800, 1f))
    }

    @Test fun invalidSamplesDoNotBecomeTaps() {
        assertFalse(tap(-1, 0f))
        assertFalse(tap(100, -1f))
        assertFalse(tap(100, Float.NaN))
        assertFalse(tap(100, Float.POSITIVE_INFINITY))
    }

    private fun tap(duration: Long, distance: Float) = isModHandleTap(duration, distance, 500, 8f)
}

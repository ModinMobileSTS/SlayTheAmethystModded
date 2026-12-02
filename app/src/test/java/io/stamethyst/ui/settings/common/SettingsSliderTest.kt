package io.stamethyst.ui.settings.common

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSliderTest {

    @Test
    fun tickMarksAppearOnlyForCoarseDiscreteSliders() {
        assertFalse(shouldShowSettingsSliderTicks(0))
        assertTrue(shouldShowSettingsSliderTicks(1))
        assertTrue(shouldShowSettingsSliderTicks(3))
        assertTrue(shouldShowSettingsSliderTicks(8))
        assertFalse(shouldShowSettingsSliderTicks(9))
        assertFalse(shouldShowSettingsSliderTicks(19))
        assertFalse(shouldShowSettingsSliderTicks(47))
        assertFalse(shouldShowSettingsSliderTicks(99))
    }
}

package io.stamethyst.ui.main

import io.stamethyst.ui.preferences.LauncherPreferences
import org.junit.Assert.assertEquals
import org.junit.Test

class GamePageCardTest {
    @Test
    fun everyCardInTheVisibilityMenuCanBePersisted() {
        val menuIds = GamePageCard.entries.map { it.storageId }.toSet()
        assertEquals(menuIds, LauncherPreferences.MAIN_CARD_IDS.toSet())
    }
}

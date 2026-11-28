package io.stamethyst.ui.main

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyModMigrationAvailabilityTest {
    @Test
    fun enabledWhenMinimalPreconditionsHold() {
        assertTrue(
            isLegacyModMigrationEnabled(
                hostAvailable = true,
                gameProcessRunning = false,
                launchInFlight = false,
                hasStorageIssue = false,
            ),
        )
    }

    @Test
    fun disabledWhenAnyMinimalPreconditionFails() {
        assertFalse(
            isLegacyModMigrationEnabled(
                hostAvailable = false,
                gameProcessRunning = false,
                launchInFlight = false,
                hasStorageIssue = false,
            ),
        )
        assertFalse(
            isLegacyModMigrationEnabled(
                hostAvailable = true,
                gameProcessRunning = true,
                launchInFlight = false,
                hasStorageIssue = false,
            ),
        )
        assertFalse(
            isLegacyModMigrationEnabled(
                hostAvailable = true,
                gameProcessRunning = false,
                launchInFlight = true,
                hasStorageIssue = false,
            ),
        )
        assertFalse(
            isLegacyModMigrationEnabled(
                hostAvailable = true,
                gameProcessRunning = false,
                launchInFlight = false,
                hasStorageIssue = true,
            ),
        )
    }
}

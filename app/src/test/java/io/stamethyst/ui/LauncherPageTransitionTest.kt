package io.stamethyst.ui

import io.stamethyst.navigation.Route
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherPageTransitionTest {
    @Test
    fun openingSubPagesFromAnyDockTabAlwaysSlidesForward() {
        assertTrue(
            isForwardLauncherTransition(
                fromRoute = Route.Main,
                toRoute = Route.Badges,
                fromRootRoute = Route.Main,
                fromStackDepth = 1,
                toStackDepth = 2,
            )
        )
        assertTrue(
            isForwardLauncherTransition(
                fromRoute = Route.Badges,
                toRoute = Route.BadgeDetail("spire_veteran"),
                fromRootRoute = Route.Main,
                fromStackDepth = 2,
                toStackDepth = 3,
            )
        )
        assertTrue(
            isForwardLauncherTransition(
                fromRoute = Route.Main,
                toRoute = Route.FeedbackSubscriptions,
                fromRootRoute = Route.Main,
                fromStackDepth = 1,
                toStackDepth = 2,
            )
        )
        assertTrue(
            isForwardLauncherTransition(
                fromRoute = Route.Mods,
                toRoute = Route.CommunityPatches,
                fromRootRoute = Route.Mods,
                fromStackDepth = 1,
                toStackDepth = 2,
            )
        )
        assertTrue(
            isForwardLauncherTransition(
                fromRoute = Route.Settings,
                toRoute = Route.SettingsLauncher,
                fromRootRoute = Route.Settings,
                fromStackDepth = 1,
                toStackDepth = 2,
            )
        )
    }

    @Test
    fun dockToDockTransitionsFollowDockOrder() {
        assertTrue(
            isForwardLauncherTransition(
                fromRoute = Route.Main,
                toRoute = Route.Settings,
                fromRootRoute = Route.Main,
            )
        )
        assertFalse(
            isForwardLauncherTransition(
                fromRoute = Route.Settings,
                toRoute = Route.Main,
                fromRootRoute = Route.Settings,
            )
        )
        assertFalse(
            isForwardLauncherTransition(
                fromRoute = Route.Workshop,
                toRoute = Route.Mods,
                fromRootRoute = Route.Workshop,
            )
        )
    }

    @Test
    fun resettingFromDockOverlayToAnotherDockTabSlidesBackward() {
        assertFalse(
            isForwardLauncherTransition(
                fromRoute = Route.SteamCloudLogin,
                toRoute = Route.Main,
                fromRootRoute = Route.Settings,
                fromStackDepth = 2,
                toStackDepth = 1,
            )
        )
        assertFalse(
            isForwardLauncherTransition(
                fromRoute = Route.CrashRecovery,
                toRoute = Route.Main,
                fromRootRoute = Route.Mods,
                fromStackDepth = 2,
                toStackDepth = 1,
            )
        )
    }

    @Test
    fun onboardingTransitionsIntoMainSlideForward() {
        assertTrue(
            isForwardLauncherTransition(
                fromRoute = Route.QuickStart,
                toRoute = Route.Main,
                fromRootRoute = Route.QuickStart,
                fromStackDepth = 1,
                toStackDepth = 1,
            )
        )
        assertTrue(
            isForwardLauncherTransition(
                fromRoute = Route.QuickStartAutoImport,
                toRoute = Route.Main,
                fromRootRoute = Route.QuickStart,
                fromStackDepth = 2,
                toStackDepth = 1,
            )
        )
        assertTrue(
            isForwardLauncherTransition(
                fromRoute = Route.FirstRunSetup,
                toRoute = Route.Main,
                fromRootRoute = Route.FirstRunSetup,
                fromStackDepth = 1,
                toStackDepth = 1,
            )
        )
    }
}

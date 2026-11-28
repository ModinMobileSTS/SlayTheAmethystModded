package io.stamethyst.performance

import java.io.File
import org.junit.Assert.*
import org.junit.Test

/** Source guards supplement runtime tests; these assertions alone are not visual acceptance. */
class PerformanceOverlayWiringTest {
    @Test fun bothPerformanceSettingsEntrypointsReachTheDedicatedScreen() {
        assertTrue(source("ui/settings/core/SettingsScreen.kt").contains("navigator.push(Route.SettingsPerformanceOverlay)"))
        assertTrue(source("ui/settings/core/SettingsSearchActions.kt").contains("onOpenSettingsRoute(Route.SettingsPerformanceOverlay)"))
        assertTrue(source("ui/LauncherContent.kt").contains("entry<Route.SettingsPerformanceOverlay>"))
        assertTrue(source("ui/settings/sections/SettingsGameSections.kt").contains("onClick = actions.onOpenPerformanceOverlay"))
        assertTrue(source("ui/settings/core/SettingsRepository.kt")
            .contains("LauncherConfig.savePerformanceOverlaySettings(context, io.stamethyst.config.PerformanceOverlaySettings())"))
    }

    @Test fun actualGameHostUsesTheNewNonInteractiveWindowOverlayAndNoInsetOffset() {
        val xml = File(root, "app/src/main/res/layout/activity_game.xml").readText()
        val hud = xml.substringAfter("<io.stamethyst.performance.PerformanceOverlayView")
        assertTrue(hud.contains("android:clickable=\"false\""))
        assertTrue(hud.contains("android:layout_width=\"wrap_content\""))
        val controller = source("GamePerformanceOverlayController.kt")
        assertTrue(controller.contains("params.setMargins(0, 0, 0, 0)"))
        assertFalse(controller.contains("WindowInsetsCompat"))
        assertFalse(controller.contains("setOnTouchListener"))
        assertTrue(source("backend/launch/StsLaunchSpec.kt").contains("args.add(\"-Damethyst.gdx.frame_hud=false\")"))
        assertFalse(source("backend/launch/StsLaunchSpec.kt").contains("frame_hud=\$showPerformanceOverlay"))
    }

    private val root get() = generateSequence(File(requireNotNull(System.getProperty("user.dir")))) { it.parentFile }
        .first { File(it, "app/src/main/java").isDirectory }
    private fun source(path: String) = File(root, "app/src/main/java/io/stamethyst/$path").readText()
}

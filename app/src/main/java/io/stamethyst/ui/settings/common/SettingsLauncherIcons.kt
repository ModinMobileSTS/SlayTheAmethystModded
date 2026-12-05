package io.stamethyst.ui.settings.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** Outlined 24dp Lucide-style icons used across all grouped settings rows. */
internal object SettingsLauncherIcons {
    private fun strokeIcon(name: String, stroke: Float = 1.8f, vararg paths: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            paths.forEach { data ->
                addPath(
                    pathData = PathParser().parsePathString(data).toNodes(),
                    stroke = SolidColor(Color.Black),
                    strokeLineWidth = stroke,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()

    // --- Launcher / Appearance / Update ---
    val ThemeMode = strokeIcon(
        "SettingsThemeMode",
        1.8f,
        "M20 14.5A8 8 0 0 1 9.5 4a8 8 0 1 0 10.5 10.5z",
    )

    val ThemeColor = strokeIcon(
        "SettingsThemeColor",
        1.8f,
        "M12 3.5C12 3.5 18 9.8 18 14a6 6 0 0 1-12 0c0-4.2 6-10.5 6-10.5z",
    )

    val AppIcon = strokeIcon(
        "SettingsAppIcon",
        1.8f,
        "M8.5 4h7A4.5 4.5 0 0 1 20 8.5v7a4.5 4.5 0 0 1-4.5 4.5h-7A4.5 4.5 0 0 1 4 15.5v-7A4.5 4.5 0 0 1 8.5 4z",
        "M12 7.5L15 12l-3 4.5L9 12z",
    )

    val ModPageLayout = strokeIcon(
        "SettingsModPageLayout",
        1.8f,
        "M5.5 4h4A1.5 1.5 0 0 1 11 5.5v4A1.5 1.5 0 0 1 9.5 11h-4A1.5 1.5 0 0 1 4 9.5v-4A1.5 1.5 0 0 1 5.5 4z",
        "M14.5 4h4A1.5 1.5 0 0 1 20 5.5v4a1.5 1.5 0 0 1-1.5 1.5h-4A1.5 1.5 0 0 1 13 9.5v-4A1.5 1.5 0 0 1 14.5 4z",
        "M5.5 13h4a1.5 1.5 0 0 1 1.5 1.5v4A1.5 1.5 0 0 1 9.5 20h-4A1.5 1.5 0 0 1 4 18.5v-4A1.5 1.5 0 0 1 5.5 13z",
        "M14.5 13h4a1.5 1.5 0 0 1 1.5 1.5v4a1.5 1.5 0 0 1-1.5 1.5h-4a1.5 1.5 0 0 1-1.5-1.5v-4a1.5 1.5 0 0 1 1.5-1.5z",
    )

    val Blur = strokeIcon(
        "SettingsBlur",
        1.8f,
        "M12 3l9 5-9 5-9-5 9-5z",
        "M3 13l9 5 9-5",
    )

    val Opacity = strokeIcon(
        "SettingsOpacity",
        1.8f,
        "M7 4h10a3 3 0 0 1 3 3v10a3 3 0 0 1-3 3H7a3 3 0 0 1-3-3V7a3 3 0 0 1 3-3z",
        "M4 16L16 4",
        "M8 20L20 8",
        "M13 20l7-7",
    )

    val BootOverlayStyle = strokeIcon(
        "SettingsBootOverlayStyle",
        1.8f,
        "M5 4h14a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2z",
        "M8 21h8",
        "M12 17v4",
    )

    val CustomImage = strokeIcon(
        "SettingsCustomImage",
        1.8f,
        "M5.5 4h13A2.5 2.5 0 0 1 21 6.5v11a2.5 2.5 0 0 1-2.5 2.5h-13A2.5 2.5 0 0 1 3 17.5v-11A2.5 2.5 0 0 1 5.5 4z",
        "M11 10a2 2 0 1 1-4 0a2 2 0 1 1 4 0z",
        "M21 16l-5-5-10 9",
    )

    val LoadingAnimation = strokeIcon(
        "SettingsLoadingAnimation",
        1.8f,
        "M12 3l1.8 5.2L19 10l-5.2 1.8L12 17l-1.8-5.2L5 10l5.2-1.8z",
        "M18.5 16v4",
        "M16.5 18h4",
    )

    val History = strokeIcon(
        "SettingsHistory",
        1.8f,
        "M3.5 12a8.5 8.5 0 1 0 2.6-6.1L3.5 8.5",
        "M3.5 3.5v5h5",
        "M12 7.5V12l3 2",
    )

    val AutoCheckUpdates = strokeIcon(
        "SettingsAutoCheckUpdates",
        1.8f,
        "M6 16V10a6 6 0 0 1 12 0v6l1.5 2h-15z",
        "M10 20.5a2 2 0 0 0 4 0",
    )

    val Mirror = strokeIcon(
        "SettingsMirror",
        1.8f,
        "M21 12a9 9 0 1 1-18 0a9 9 0 1 1 18 0z",
        "M3 12h18",
        "M12 3c2.6 2.6 3.8 5.6 3.8 9s-1.2 6.4-3.8 9",
        "M12 3C9.4 5.6 8.2 8.6 8.2 12s1.2 6.4 3.8 9",
    )

    val Tutorial = strokeIcon(
        "SettingsTutorial",
        1.8f,
        "M21 12a9 9 0 1 1-18 0a9 9 0 1 1 18 0z",
        "M10 8.5l5.5 3.5L10 15.5z",
    )

    val ExternalLink = strokeIcon(
        "SettingsExternalLink",
        1.8f,
        "M14 4h6v6",
        "M20 4l-9 9",
        "M18 14v5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1h5",
    )

    // --- Game / Input / Display ---
    val User = strokeIcon(
        "SettingsUser",
        1.8f,
        "M16 7a4 4 0 1 1-8 0a4 4 0 1 1 8 0z",
        "M5 20a7 7 0 0 1 14 0",
    )

    val Touch = strokeIcon(
        "SettingsTouch",
        1.8f,
        "M18 11V6a2 2 0 0 0-4 0",
        "M14 10V4a2 2 0 0 0-4 0v6",
        "M10 10.5V6a2 2 0 0 0-4 0v8",
        "M18 8a2 2 0 1 1 4 0v6a8 8 0 0 1-8 8h-2c-2.8 0-4.5-.9-5.7-2.4L3.5 16a2 2 0 0 1 3-2.6L8 15",
    )

    val Mouse = strokeIcon(
        "SettingsMouse",
        1.8f,
        "M12 3a6 6 0 0 1 6 6v6a6 6 0 0 1-12 0V9a6 6 0 0 1 6-6z",
        "M12 7v4",
    )

    val Keyboard = strokeIcon(
        "SettingsKeyboard",
        1.8f,
        "M4 6h16a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2z",
        "M6 10h.01", "M10 10h.01", "M14 10h.01", "M18 10h.01",
        "M8 14h8",
    )

    val Back = strokeIcon(
        "SettingsBack",
        1.8f,
        "M9 14L4 9l5-5",
        "M4 9h10.5a5.5 5.5 0 0 1 0 11H11",
    )

    val Vibrate = strokeIcon(
        "SettingsVibrate",
        1.8f,
        "M9 5h6a1.5 1.5 0 0 1 1.5 1.5v11A1.5 1.5 0 0 1 15 19H9a1.5 1.5 0 0 1-1.5-1.5v-11A1.5 1.5 0 0 1 9 5z",
        "M4 8l-1.5 2L4 12l-1.5 2L4 16",
        "M20 8l1.5 2L20 12l1.5 2L20 16",
    )

    val EyeOff = strokeIcon(
        "SettingsEyeOff",
        1.8f,
        "M3 3l18 18",
        "M10.6 10.6a2 2 0 0 0 2.8 2.8",
        "M9.4 5.2A9.8 9.8 0 0 1 12 5c5 0 8.5 4 9.5 7a13 13 0 0 1-3 4.4",
        "M6.6 6.6A13.5 13.5 0 0 0 2.5 12c1 3 4.5 7 9.5 7a9.7 9.7 0 0 0 3.4-.6",
    )

    val Maximize = strokeIcon(
        "SettingsMaximize",
        1.8f,
        "M15 3h6v6",
        "M9 21H3v-6",
        "M21 3l-7 7",
        "M3 21l7-7",
    )

    val Type = strokeIcon(
        "SettingsType",
        1.8f,
        "M4 7V4h16v3",
        "M9 20h6",
        "M12 4v16",
    )

    val Sun = strokeIcon(
        "SettingsSun",
        1.8f,
        "M16 12a4 4 0 1 1-8 0a4 4 0 1 1 8 0z",
        "M12 2.5v2", "M12 19.5v2",
        "M2.5 12h2", "M19.5 12h2",
        "M5.3 5.3l1.4 1.4", "M17.3 17.3l1.4 1.4",
        "M5.3 18.7l1.4-1.4", "M17.3 6.7l1.4-1.4",
    )

    // --- Performance / Render / Developer ---
    val Memory = strokeIcon(
        "SettingsMemory",
        1.8f,
        "M6 4h12a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2z",
        "M9 9h6v6H9z",
        "M9 2v2", "M15 2v2", "M9 20v2", "M15 20v2",
        "M2 9h2", "M2 15h2", "M20 9h2", "M20 15h2",
    )

    val Zap = strokeIcon(
        "SettingsZap",
        1.8f,
        "M13 2L4 14h7l-1 8 9-12h-7l1-8z",
    )

    val Gauge = strokeIcon(
        "SettingsGauge",
        1.8f,
        "M12 14l4-4",
        "M3.3 19a10 10 0 1 1 17.4 0",
    )

    val Activity = strokeIcon(
        "SettingsActivity",
        1.8f,
        "M22 12h-4l-3 9L9 3l-3 9H2",
    )

    val Sliders = strokeIcon(
        "SettingsSliders",
        1.8f,
        "M4 21v-7", "M4 10V3",
        "M12 21v-9", "M12 8V3",
        "M20 21v-5", "M20 12V3",
        "M2 14h4", "M10 12h4", "M18 16h4",
    )

    val Shield = strokeIcon(
        "SettingsShield",
        1.8f,
        "M12 3l7 3v6c0 4.5-3 7.5-7 9-4-1.5-7-4.5-7-9V6l7-3z",
    )

    val Bug = strokeIcon(
        "SettingsBug",
        1.8f,
        "M8 2l1.8 1.8", "M16 2l-1.8 1.8",
        "M9 7.5h6a4 4 0 0 1 4 4V15a5 5 0 0 1-10 0v-3.5a4 4 0 0 1 4-4z",
        "M5 13H2", "M22 13h-3",
        "M5 9l-2-1", "M19 9l2-1",
        "M5 17l-2 1", "M19 17l2 1",
    )

    val Wrench = strokeIcon(
        "SettingsWrench",
        1.8f,
        "M14.7 6.3a1 1 0 0 0 0 1.4l1.6 1.6a1 1 0 0 0 1.4 0l3.8-3.8a6 6 0 0 1-7.9 7.9l-6.9 6.9a2.1 2.1 0 0 1-3-3l6.9-6.9a6 6 0 0 1 7.9-7.9l-3.8 3.8z",
    )

    val Link = strokeIcon(
        "SettingsLink",
        1.8f,
        "M10 13a5 5 0 0 0 7.5.5l2.5-2.5a5 5 0 0 0-7.1-7.1L11.5 5.3",
        "M14 11a5 5 0 0 0-7.5-.5L4 13a5 5 0 0 0 7.1 7.1l1.4-1.4",
    )

    // --- Steam / Cloud / Market / Files / Feedback / LLM ---
    val Cloud = strokeIcon(
        "SettingsCloud",
        1.8f,
        "M17.5 19H7a5 5 0 0 1-.5-9.98A6 6 0 0 1 18.2 10.5 4 4 0 0 1 17.5 19z",
    )

    val CloudOff = strokeIcon(
        "SettingsCloudOff",
        1.8f,
        "M3 3l18 18",
        "M17.5 19H7a5 5 0 0 1-.5-9.98",
        "M10.5 6.2A6 6 0 0 1 18.2 10.5a4 4 0 0 1 1.6 7.3",
    )

    val Trophy = strokeIcon(
        "SettingsTrophy",
        1.8f,
        "M6 4h12v5a6 6 0 0 1-12 0V4z",
        "M6 6H3v2a3 3 0 0 0 3 3",
        "M18 6h3v2a3 3 0 0 1-3 3",
        "M12 15v5",
        "M8 20h8",
    )

    val Radio = strokeIcon(
        "SettingsRadio",
        1.8f,
        "M14 12a2 2 0 1 1-4 0a2 2 0 1 1 4 0z",
        "M16.2 7.8a6 6 0 0 1 0 8.4",
        "M7.8 16.2a6 6 0 0 1 0-8.4",
        "M19.1 4.9a10 10 0 0 1 0 14.2",
        "M4.9 19.1a10 10 0 0 1 0-14.2",
    )

    val Trash = strokeIcon(
        "SettingsTrash",
        1.8f,
        "M3 6h18",
        "M8 6V4h8v2",
        "M19 6l-1 14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2L5 6",
        "M10 11v6", "M14 11v6",
    )

    val Download = strokeIcon(
        "SettingsDownload",
        1.8f,
        "M12 4v11",
        "M7 10l5 5 5-5",
        "M4 20h16",
    )

    val Languages = strokeIcon(
        "SettingsLanguages",
        1.8f,
        "M4 6h10",
        "M9 4v2",
        "M6 6c.5 3.5 3 6.5 6.5 8",
        "M12 6c-.5 3.5-3 6.5-6.5 8",
        "M14 20l3.5-8 3.5 8",
        "M15.2 17.5h4.6",
    )

    val Sort = strokeIcon(
        "SettingsSort",
        1.8f,
        "M7 4v16", "M3 8l4-4 4 4",
        "M17 20V4", "M13 16l4 4 4-4",
    )

    val Package = strokeIcon(
        "SettingsPackage",
        1.8f,
        "M12 2.5l8 4.5v10l-8 4.5-8-4.5V7l8-4.5z",
        "M12 12l8-5",
        "M12 12L4 7",
        "M12 12v9.5",
    )

    val Archive = strokeIcon(
        "SettingsArchive",
        1.8f,
        "M3 5h18v4H3z",
        "M5 9v10a1.5 1.5 0 0 0 1.5 1.5h11A1.5 1.5 0 0 0 19 19V9",
        "M10 13h4",
    )

    val FileText = strokeIcon(
        "SettingsFileText",
        1.8f,
        "M6 3h8l4 4v14H6V3z",
        "M14 3v4h4",
        "M9 12h6", "M9 16h6",
    )

    val Refresh = strokeIcon(
        "SettingsRefresh",
        1.8f,
        "M20 11a8 8 0 1 0-2.3 5.7",
        "M20 4v7h-7",
    )

    val MessageSquare = strokeIcon(
        "SettingsMessageSquare",
        1.8f,
        "M4 5h16a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H8l-4 3V7a2 2 0 0 1 2-2z",
    )

    val Bookmark = strokeIcon(
        "SettingsBookmark",
        1.8f,
        "M6 4h12v17l-6-4-6 4V4z",
    )

    val Compass = strokeIcon(
        "SettingsCompass",
        1.8f,
        "M21 12a9 9 0 1 1-18 0a9 9 0 1 1 18 0z",
        "M16 8l-2 6-6 2 2-6 6-2z",
    )

    val Battery = strokeIcon(
        "SettingsBattery",
        1.8f,
        "M4 7h14a2 2 0 0 1 2 2v6a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V9a2 2 0 0 1 2-2z",
        "M22 10.5v3",
        "M11 9.5l-2 2.5h4l-2 2.5",
    )

    val Clock = strokeIcon(
        "SettingsClock",
        1.8f,
        "M21 12a9 9 0 1 1-18 0a9 9 0 1 1 18 0z",
        "M12 7v5l3 2",
    )

    val Gamepad = strokeIcon(
        "SettingsGamepad",
        1.8f,
        "M6 7h12a4.5 4.5 0 0 1 4.4 5.4l-.8 3.6a3 3 0 0 1-5 1.5l-1.6-1.5H9l-1.6 1.5a3 3 0 0 1-5-1.5l-.8-3.6A4.5 4.5 0 0 1 6 7z",
        "M7.5 10.5v3", "M6 12h3",
        "M15.5 11h.01", "M17.5 13h.01",
    )

    val MoveHorizontal = strokeIcon(
        "SettingsMoveHorizontal",
        1.8f,
        "M18 8l4 4-4 4",
        "M6 8l-4 4 4 4",
        "M2 12h20",
    )

    val MoveVertical = strokeIcon(
        "SettingsMoveVertical",
        1.8f,
        "M8 6l4-4 4 4",
        "M8 18l4 4 4-4",
        "M12 2v20",
    )
}

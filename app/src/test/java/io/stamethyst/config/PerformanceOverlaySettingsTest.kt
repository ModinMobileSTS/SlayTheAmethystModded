package io.stamethyst.config

import android.app.Application
import android.content.ContextWrapper
import android.content.SharedPreferences
import org.junit.Assert.*
import org.junit.Test

class PerformanceOverlaySettingsTest {
    @Test fun oldEnablePreferenceIsKeptAndNewOptionsDefaultToFpsAtTheWindowBottomLeft() {
        val prefs = MemoryPreferences()
        val context = context(prefs)
        LauncherConfig.setGamePerformanceOverlayEnabled(context, true)
        assertEquals(PerformanceOverlayPreset.FPS.metrics, LauncherConfig.readPerformanceOverlaySettings(context).metrics)
        assertEquals(PerformanceOverlayPosition.BOTTOM_LEFT, LauncherConfig.readPerformanceOverlaySettings(context).position)
        assertEquals(14, LauncherConfig.readPerformanceOverlaySettings(context).textSizeSp)
        assertTrue(LauncherConfig.isGamePerformanceOverlayEnabled(context))
    }

    @Test fun everyPresetAndCornerAndCustomAppearanceSurviveContextRecreation() {
        val prefs = MemoryPreferences()
        PerformanceOverlayPreset.entries.forEach { preset ->
            PerformanceOverlayPosition.entries.forEach { position ->
                val settings = PerformanceOverlaySettings(preset.metrics, position, 22, 0, 33)
                LauncherConfig.savePerformanceOverlaySettings(context(prefs), settings)
                assertEquals(settings, LauncherConfig.readPerformanceOverlaySettings(context(prefs)))
                assertEquals(preset, LauncherConfig.readPerformanceOverlaySettings(context(prefs)).preset)
            }
        }
        val custom = PerformanceOverlaySettings(setOf(PerformanceMetric.JVM, PerformanceMetric.GPU_MEMORY))
        LauncherConfig.savePerformanceOverlaySettings(context(prefs), custom)
        assertEquals(custom, LauncherConfig.readPerformanceOverlaySettings(context(prefs)))
        assertNull(custom.preset)
    }

    @Test fun invalidAndFuturePreferencesAreBoundedAndUnknownMetricsDoNotLeakIntoTheHud() {
        val prefs = MemoryPreferences()
        prefs.edit().putStringSet("performance_overlay_metrics", mutableSetOf("future", "jvm"))
            .putString("performance_overlay_position", "middle")
            .putInt("performance_overlay_size", 999).putInt("performance_overlay_opacity", -10)
            .putInt("performance_overlay_saturation", 200).apply()
        assertEquals(PerformanceOverlaySettings(setOf(PerformanceMetric.JVM),
            PerformanceOverlayPosition.BOTTOM_LEFT, 22, 0, 100), LauncherConfig.readPerformanceOverlaySettings(context(prefs)))
        prefs.edit().putStringSet("performance_overlay_metrics", mutableSetOf("unknown")).apply()
        assertEquals(PerformanceOverlayPreset.FPS.metrics, LauncherConfig.readPerformanceOverlaySettings(context(prefs)).metrics)
    }

    @Test fun metricsCannotBecomeEmptyAndSavingOrResettingAppearanceDoesNotChangeTheEnableFlag() {
        val prefs = MemoryPreferences()
        val host = context(prefs)
        val onlyFps = PerformanceOverlaySettings()
        assertEquals(onlyFps, onlyFps.withMetric(PerformanceMetric.FPS, false))
        val changed = onlyFps.withMetric(PerformanceMetric.GC, true).withMetric(PerformanceMetric.FPS, false)
        assertEquals(setOf(PerformanceMetric.GC), changed.metrics)
        LauncherConfig.setGamePerformanceOverlayEnabled(host, true)
        LauncherConfig.savePerformanceOverlaySettings(host, changed.copy(textSizeSp = -3))
        assertEquals(10, LauncherConfig.readPerformanceOverlaySettings(host).textSizeSp)
        LauncherConfig.savePerformanceOverlaySettings(host, PerformanceOverlaySettings())
        assertEquals(PerformanceOverlaySettings(), LauncherConfig.readPerformanceOverlaySettings(host))
        assertTrue(LauncherConfig.isGamePerformanceOverlayEnabled(host))
    }

    @Test fun customPositionPersistsAndBoundsOutOfRangeCoordinates() {
        val prefs = MemoryPreferences()
        val host = context(prefs)
        val saved = PerformanceOverlaySettings(
            position = PerformanceOverlayPosition.CUSTOM,
            customXPercent = 37,
            customYPercent = 18,
        )
        LauncherConfig.savePerformanceOverlaySettings(host, saved)
        assertEquals(saved, LauncherConfig.readPerformanceOverlaySettings(host))

        prefs.edit()
            .putString("performance_overlay_position", "custom")
            .putInt("performance_overlay_custom_x", -40)
            .putInt("performance_overlay_custom_y", 250)
            .apply()
        val clamped = LauncherConfig.readPerformanceOverlaySettings(host)
        assertEquals(PerformanceOverlayPosition.CUSTOM, clamped.position)
        assertEquals(0, clamped.customXPercent)
        assertEquals(100, clamped.customYPercent)
    }

    @Test fun offsetResolutionAndDragCaptureMapAvailableTravelCleanly() {
        val corners = listOf(
            PerformanceOverlayPosition.TOP_LEFT to PerformanceOverlayOffset(0, 0),
            PerformanceOverlayPosition.TOP_RIGHT to PerformanceOverlayOffset(700, 0),
            PerformanceOverlayPosition.BOTTOM_LEFT to PerformanceOverlayOffset(0, 450),
            PerformanceOverlayPosition.BOTTOM_RIGHT to PerformanceOverlayOffset(700, 450),
        )
        corners.forEach { (position, expected) ->
            assertEquals(
                expected,
                resolvePerformanceOverlayOffset(
                    settings = PerformanceOverlaySettings(position = position),
                    containerWidth = 1000,
                    containerHeight = 500,
                    overlayWidth = 300,
                    overlayHeight = 50,
                )
            )
        }

        val customCenter = PerformanceOverlaySettings(
            position = PerformanceOverlayPosition.CUSTOM,
            customXPercent = 50,
            customYPercent = 20,
        )
        assertEquals(
            PerformanceOverlayOffset(350, 90),
            resolvePerformanceOverlayOffset(customCenter, 1000, 500, 300, 50),
        )
        assertEquals(
            PerformanceOverlayOffset(0, 0),
            resolvePerformanceOverlayOffset(customCenter, 200, 40, 300, 50),
        )

        assertEquals(
            50 to 20,
            capturePerformanceOverlayPercent(350f, 90f, 1000, 500, 300, 50),
        )
        assertEquals(
            0 to 100,
            capturePerformanceOverlayPercent(-25f, 999f, 1000, 500, 300, 50),
        )
        assertEquals(
            42 to 60,
            capturePerformanceOverlayPercent(
                x = 0f,
                y = 270f,
                containerWidth = 250,
                containerHeight = 500,
                overlayWidth = 300,
                overlayHeight = 50,
                fallbackXPercent = 42,
                fallbackYPercent = 10,
            ),
        )
    }

    private fun context(preferences: SharedPreferences) = object : ContextWrapper(Application()) {
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = preferences
    }

    private class MemoryPreferences : SharedPreferences {
        private val values = mutableMapOf<String, Any?>()
        override fun getAll(): MutableMap<String, *> = values.toMutableMap()
        override fun contains(key: String) = values.containsKey(key)
        override fun getBoolean(key: String, defValue: Boolean) = values[key] as? Boolean ?: defValue
        override fun getFloat(key: String, defValue: Float) = values[key] as? Float ?: defValue
        override fun getInt(key: String, defValue: Int) = values[key] as? Int ?: defValue
        override fun getLong(key: String, defValue: Long) = values[key] as? Long ?: defValue
        override fun getString(key: String, defValue: String?) = values[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
            (values[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun edit(): SharedPreferences.Editor = Editor()
        private inner class Editor : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private var clear = false
            override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
            override fun putFloat(key: String, value: Float) = apply { pending[key] = value }
            override fun putInt(key: String, value: Int) = apply { pending[key] = value }
            override fun putLong(key: String, value: Long) = apply { pending[key] = value }
            override fun putString(key: String, value: String?) = apply { pending[key] = value }
            override fun putStringSet(key: String, values: MutableSet<String>?) = apply { pending[key] = values?.toSet() }
            override fun remove(key: String) = apply { pending[key] = null }
            override fun clear() = apply { clear = true }
            override fun commit(): Boolean {
                if (clear) values.clear()
                pending.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
                return true
            }
            override fun apply() { commit() }
        }
    }
}

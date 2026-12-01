package io.stamethyst.config

import android.app.Application
import android.content.ContextWrapper
import android.content.SharedPreferences
import io.stamethyst.ui.preferences.LauncherPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class LauncherConfigFirstRunSetupDefaultsTest {
    @Test
    fun firstRunSetup_isIncompleteByDefault() {
        assertFalse(LauncherConfig.DEFAULT_FIRST_RUN_SETUP_COMPLETED)
    }

    @Test
    fun observeFirstRunSetupCompleted_notifiesImmediatelyAndOnUpdatesUntilUnregistered() {
        val preferences = ObservableInMemoryPreferences()
        val context = object : ContextWrapper(Application()) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = preferences
        }
        val observed = mutableListOf<Boolean>()

        val unregister = LauncherPreferences.observeFirstRunSetupCompleted(context) { completed ->
            observed += completed
        }
        LauncherPreferences.setFirstRunSetupCompleted(context, true)
        LauncherPreferences.setFirstRunSetupCompleted(context, false)
        unregister()
        LauncherPreferences.setFirstRunSetupCompleted(context, true)

        assertEquals(listOf(false, true, false), observed)
    }

    private class ObservableInMemoryPreferences : SharedPreferences {
        private val values = mutableMapOf<String, Any?>()
        private val listeners = linkedSetOf<SharedPreferences.OnSharedPreferenceChangeListener>()

        override fun getAll(): MutableMap<String, *> = values.toMutableMap()
        override fun contains(key: String): Boolean = values.containsKey(key)
        override fun getBoolean(key: String, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue
        override fun getFloat(key: String, defValue: Float): Float = values[key] as? Float ?: defValue
        override fun getInt(key: String, defValue: Int): Int = values[key] as? Int ?: defValue
        override fun getLong(key: String, defValue: Long): Long = values[key] as? Long ?: defValue
        override fun getString(key: String, defValue: String?): String? = values[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
            (values[key] as? Set<String>)?.toMutableSet() ?: defValues

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) {
            if (listener != null) listeners += listener
        }

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) {
            if (listener != null) listeners -= listener
        }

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
                val changedKeys = mutableListOf<String>()
                if (clear) {
                    values.clear()
                }
                pending.forEach { (key, value) ->
                    if (value == null) values.remove(key) else values[key] = value
                    changedKeys += key
                }
                val snapshot = listeners.toList()
                if (clear) {
                    snapshot.forEach { it.onSharedPreferenceChanged(this@ObservableInMemoryPreferences, null) }
                }
                changedKeys.forEach { key ->
                    snapshot.forEach { it.onSharedPreferenceChanged(this@ObservableInMemoryPreferences, key) }
                }
                return true
            }

            override fun apply() {
                commit()
            }
        }
    }
}

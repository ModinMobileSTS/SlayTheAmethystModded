package io.stamethyst.ui.main

import android.content.SharedPreferences
import org.json.JSONObject
import java.io.IOException

internal fun rebindModPreferenceKeys(preferences: SharedPreferences, key: String, rewrite: (String) -> String) {
    val stored = preferences.getString(key, null) ?: return
    val root = runCatching { JSONObject(stored) }.getOrNull() ?: return
    val changes = root.keys().asSequence().map { it to rewrite(it) }.filter { it.first != it.second }.toList()
    if (changes.isEmpty()) return
    for ((old, new) in changes) {
        val value = root.remove(old)
        if (!root.has(new)) root.put(new, value)
    }
    if (!preferences.edit().putString(key, root.toString()).commit()) {
        throw IOException("Cannot save migrated mod preference: $key")
    }
}

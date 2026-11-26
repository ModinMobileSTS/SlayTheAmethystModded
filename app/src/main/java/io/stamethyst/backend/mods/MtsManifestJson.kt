package io.stamethyst.backend.mods

import org.json.JSONTokener

internal object MtsManifestJson {
    /** Match the bundled MTS Gson reader on BOMs and literal control characters in strings. */
    fun parse(raw: String): Any? {
        val source = raw.removePrefix("\uFEFF")
        val normalized = buildString(source.length) {
            var quoted = false
            var escaped = false
            for (char in source) {
                when {
                    escaped -> {
                        append(char)
                        escaped = false
                    }
                    quoted && char == '\\' -> {
                        append(char)
                        escaped = true
                    }
                    char == '"' -> {
                        append(char)
                        quoted = !quoted
                    }
                    quoted && char < ' ' -> append("\\u").append(char.code.toString(16).padStart(4, '0'))
                    else -> append(char)
                }
            }
        }
        return JSONTokener(normalized).nextValue()
    }
}

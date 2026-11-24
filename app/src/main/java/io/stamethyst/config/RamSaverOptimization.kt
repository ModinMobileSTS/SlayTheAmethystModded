package io.stamethyst.config

/** Independent runtime switches. Requires a new game JVM, not a patch-cache rebuild. */
enum class RamSaverOptimization(val propertyName: String, val defaultEnabled: Boolean = false) {
    SHARED_RELEASE_BUDGET("ramsaver.release.shared_budget_enabled"),
    BACKGROUND_DECODE("ramsaver.decode.enabled", true),
    VISUAL_RELEASE_DEBUG("ramsaver.debug.visual", false),
    ASYNC_CARD_ART("ramsaver.card_art.async", true);

    val preferenceKey: String get() = "ram_saver_optimization_${name.lowercase(java.util.Locale.ROOT)}"
}

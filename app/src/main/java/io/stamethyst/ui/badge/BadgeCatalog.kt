package io.stamethyst.ui.badge

import androidx.annotation.StringRes
import io.stamethyst.R

enum class BadgeTier(
    val index: Int,
    val romanNumeral: String,
) {
    TIER_1(0, "I"),
    TIER_2(1, "II"),
    TIER_3(2, "III"),
    TIER_4(3, "IV");

    companion object {
        fun fromIndex(index: Int): BadgeTier = entries.firstOrNull { it.index == index } ?: TIER_1
    }
}

enum class BadgeAlloy(val shaderIndex: Int) {
    CHAMPAGNE_GOLD(0),
    ROSE_GOLD(1),
    PLATINUM_SILVER(2),
    OBSIDIAN_TITANIUM(3);

    companion object {
        fun fromIndex(index: Int): BadgeAlloy =
            entries.firstOrNull { it.shaderIndex == index } ?: CHAMPAGNE_GOLD
    }
}

enum class BadgeRingTheme(val shaderIndex: Int) {
    AMETHYST(0),
    SAPPHIRE(1),
    CRIMSON(2),
    EMERALD(3),
    AMBER(4);

    companion object {
        fun fromIndex(index: Int): BadgeRingTheme =
            entries.firstOrNull { it.shaderIndex == index } ?: AMETHYST
    }
}

data class BadgeDefinition(
    val id: String,
    @param:StringRes val nameResId: Int,
    @param:StringRes val methodResId: Int,
    val milestones: List<Int> = listOf(1),
    val hiddenUntilEarned: Boolean = false,
    val alloy: BadgeAlloy = BadgeAlloy.CHAMPAGNE_GOLD,
    val ringTheme: BadgeRingTheme = BadgeRingTheme.AMETHYST,
) {
    fun earnedTier(count: Long): BadgeTier? =
        BadgeTier.entries.getOrNull(milestones.indexOfLast { count >= it })

    fun previewAsset(tier: BadgeTier?): String = when {
        tier == null -> "badges/${id}_locked.webp"
        else -> "badges/${id}_${tier.index + 1}.webp"
    }
}

object BadgeCatalog {
    val RuneCompiler = BadgeDefinition(
        id = "rune_compiler", nameResId = R.string.badge_compiler_name,
        methodResId = R.string.badge_compiler_method, milestones = listOf(1, 1_000_000, 100_000_000, 1_000_000_000),
        alloy = BadgeAlloy.PLATINUM_SILVER, ringTheme = BadgeRingTheme.SAPPHIRE,
    )

    val StarGate = BadgeDefinition(
        id = "star_gate", nameResId = R.string.badge_gate_name,
        methodResId = R.string.badge_gate_method, milestones = listOf(1, 10, 50, 100),
        ringTheme = BadgeRingTheme.SAPPHIRE,
    )
    val ModArchive = BadgeDefinition(
        id = "mod_archive", nameResId = R.string.badge_archive_name,
        methodResId = R.string.badge_archive_method, milestones = listOf(1, 5, 20, 50),
    )
    val LastEmber = BadgeDefinition(
        id = "last_ember", nameResId = R.string.badge_ember_name,
        methodResId = R.string.badge_ember_method,
        alloy = BadgeAlloy.ROSE_GOLD, ringTheme = BadgeRingTheme.CRIMSON,
    )
    val PatchWeaver = BadgeDefinition(
        id = "patch_weaver", nameResId = R.string.badge_patch_weaver_name,
        methodResId = R.string.badge_patch_weaver_method, milestones = listOf(1, 3, 10, 25),
        alloy = BadgeAlloy.CHAMPAGNE_GOLD, ringTheme = BadgeRingTheme.EMERALD,
    )
    val DawnPioneer = BadgeDefinition(
        id = "dawn_pioneer", nameResId = R.string.badge_dawn_pioneer_name,
        methodResId = R.string.badge_dawn_pioneer_method,
        alloy = BadgeAlloy.OBSIDIAN_TITANIUM, ringTheme = BadgeRingTheme.AMBER,
    )

    val all = listOf(RuneCompiler, StarGate, ModArchive, LastEmber, PatchWeaver, DawnPioneer)

    fun findById(id: String?): BadgeDefinition =
        all.firstOrNull { it.id == id } ?: RuneCompiler
}

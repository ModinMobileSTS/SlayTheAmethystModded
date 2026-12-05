package io.stamethyst.ui.badge

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import io.stamethyst.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class BadgeShowcaseInstrumentedTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun reverseInscriptionSdfBakesAwardDateAndBrandWithCastShadow() {
        val locked = BadgeSdfBaker.getOrBakeBackInscriptionSdf("")
        val first = BadgeSdfBaker.getOrBakeBackInscriptionSdf("2024-03-17")
        val later = BadgeSdfBaker.getOrBakeBackInscriptionSdf("2026-12-04")

        fun insideBands(tex: RgbaTextureData): Int {
            val rows = (0 until tex.height).map { y ->
                (0 until tex.width).any { x ->
                    val b = tex.pixels[(y * tex.width + x) * 4 + 2].toInt() and 0xFF
                    b > 128
                }
            }
            return rows.zipWithNext().count { (prev, next) -> !prev && next }
        }

        fun hasShadow(tex: RgbaTextureData): Boolean {
            for (i in 0 until tex.width * tex.height) {
                val a = tex.pixels[i * 4 + 3].toInt() and 0xFF
                if (a < 230) return true
            }
            return false
        }

        assertEquals(1024, locked.width)
        assertEquals(1024, locked.height)
        assertEquals(1, insideBands(locked))
        assertEquals(3, insideBands(first)) // date + hallmark divider rule + app name
        assertTrue(hasShadow(locked))
        assertTrue(hasShadow(first))
        assertFalse(first.pixels.contentEquals(later.pixels))
    }

    @Test
    fun eachDetailShowsItsOwnAcquisitionMethodAndFloatingBackWorks() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val selected = mutableStateOf(BadgeCatalog.RuneCompiler)
        var backClicks = 0
        compose.setContent {
            BadgeShowcaseScreen(
                badgeId = selected.value.id,
                onBack = { backClicks += 1 },
            )
        }
        val methods = listOf(
            BadgeCatalog.RuneCompiler to R.string.badge_compiler_method,
            BadgeCatalog.StarGate to R.string.badge_gate_method,
            BadgeCatalog.ModArchive to R.string.badge_archive_method,
            BadgeCatalog.LastEmber to R.string.badge_ember_method,
            BadgeCatalog.PatchWeaver to R.string.badge_patch_weaver_method,
            BadgeCatalog.DawnPioneer to R.string.badge_dawn_pioneer_method,
        )
        for ((badge, method) in methods) {
            compose.runOnIdle { selected.value = badge }
            compose.onNodeWithText(context.getString(R.string.badge_how_to_earn)).performScrollTo().assertIsDisplayed()
            compose.onNodeWithText(context.getString(method)).performScrollTo().assertIsDisplayed()
        }
        compose.onNodeWithContentDescription(context.getString(R.string.common_content_desc_back))
            .assertIsDisplayed()
            .performClick()
        assertEquals(1, backClicks)
    }
}

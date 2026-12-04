package io.stamethyst.ui.badge

import android.graphics.Bitmap
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import io.stamethyst.R
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

class BadgeShowcaseInstrumentedTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun reverseInscriptionAddsTheActualAwardDateAboveTheWordmark() {
        val locked = BadgeSdfBaker.drawBackInscription("")
        val first = BadgeSdfBaker.drawBackInscription("2024-03-17")
        val later = BadgeSdfBaker.drawBackInscription("2026-12-04")
        try {
            fun pixels(bitmap: Bitmap) = IntArray(bitmap.width * bitmap.height).also {
                bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            }
            fun lineCount(bitmap: Bitmap): Int {
                val ink = pixels(bitmap)
                val rows = (0 until bitmap.height).map { y ->
                    (0 until bitmap.width).any { x -> (ink[y * bitmap.width + x] and 0xff) > 127 }
                }
                return rows.zipWithNext().count { (prev, next) -> !prev && next }
            }
            assertEquals(1, lineCount(locked))
            assertEquals(2, lineCount(first))
            assertFalse(first.sameAs(later))
            val start = first.width * first.height / 2
            val end = first.width * first.height
            assertArrayEquals(pixels(first).copyOfRange(start, end), pixels(later).copyOfRange(start, end))
        } finally {
            locked.recycle()
            first.recycle()
            later.recycle()
        }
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

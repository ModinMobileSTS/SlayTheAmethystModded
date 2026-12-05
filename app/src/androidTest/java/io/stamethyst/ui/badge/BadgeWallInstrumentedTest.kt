package io.stamethyst.ui.badge

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import io.stamethyst.R
import io.stamethyst.config.LauncherThemeColor
import io.stamethyst.config.LauncherThemeMode
import io.stamethyst.ui.theme.LauncherTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class BadgeWallInstrumentedTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun badgeWallDisplaysSummaryAndBadgesAcrossThemesAndHandlesInteractions() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val userState = mutableStateOf(
            BadgeUserState(
                editorTokens = 1_500_000,
                editorDate = "2026-10-12",
                launchCount = 12,
                launchDate = "2026-09-01",
                workshopIds = emptySet(),
                crashDate = "2026-11-20",
            ),
        )
        val themeMode = mutableStateOf(LauncherThemeMode.LIGHT)
        val themeColor = mutableStateOf(LauncherThemeColor.COLORLESS)
        val opened = mutableListOf<String>()
        var backClicks = 0

        compose.setContent {
            LauncherTheme(
                themeMode = themeMode.value,
                themeColor = themeColor.value,
            ) {
                BadgeWallContent(
                    userState = userState.value,
                    onBack = { backClicks += 1 },
                    onOpenBadge = { opened += it.id },
                )
            }
        }

        compose.onNodeWithText(context.getString(R.string.badge_wall_title)).assertIsDisplayed()
        compose.onNodeWithText("3").assertIsDisplayed()
        compose.onNodeWithText(" / ${BadgeCatalog.all.size}").assertIsDisplayed()

        for (badge in BadgeCatalog.all) {
            compose.onNodeWithText(context.getString(badge.nameResId)).assertIsDisplayed()
        }
        compose.onNodeWithText(context.getString(R.string.badge_how_to_earn)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.badge_detail_acquired_on, "2026-11-20"))
            .assertDoesNotExist()

        // Both unlocked and locked badges open the 3D detail showcase so players can inspect locked badges and requirements.
        compose.onNodeWithText(context.getString(BadgeCatalog.RuneCompiler.nameResId)).performClick()
        assertEquals(listOf(BadgeCatalog.RuneCompiler.id), opened)

        compose.onNodeWithText(context.getString(BadgeCatalog.ModArchive.nameResId)).performClick()
        assertEquals(listOf(BadgeCatalog.RuneCompiler.id, BadgeCatalog.ModArchive.id), opened)

        compose.runOnIdle {
            themeMode.value = LauncherThemeMode.DARK
            themeColor.value = LauncherThemeColor.ZHANSHIGE
            userState.value = BadgeUserState()
        }
        compose.onNodeWithText("0").assertIsDisplayed()

        compose.onNodeWithText(context.getString(BadgeCatalog.RuneCompiler.nameResId)).performClick()
        assertEquals(
            listOf(BadgeCatalog.RuneCompiler.id, BadgeCatalog.ModArchive.id, BadgeCatalog.RuneCompiler.id),
            opened,
        )

        compose.onNodeWithContentDescription(context.getString(R.string.common_content_desc_back))
            .assertIsDisplayed()
            .performClick()
        assertEquals(1, backClicks)
    }
}

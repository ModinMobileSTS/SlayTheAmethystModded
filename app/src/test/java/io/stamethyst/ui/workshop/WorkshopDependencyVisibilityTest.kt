package io.stamethyst.ui.workshop

import io.stamethyst.backend.workshop.WorkshopItemSummary
import io.stamethyst.ui.ModDependencyVisibility
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class WorkshopDependencyVisibilityTest {
    @Test fun localAndWorkshopDetailsHideTheSameCorePrerequisites() {
        val coreMods = listOf(
            1605060445uL to listOf("mts", "ModTheSpire"),
            1605833019uL to listOf("BaseMod"),
            1609158507uL to listOf("StSLib", "stsblib"),
        )
        coreMods.forEach { (workshopId, modIds) ->
            assertTrue(ModDependencyVisibility.isHiddenWorkshopId(workshopId))
            modIds.forEach { assertTrue(ModDependencyVisibility.isHiddenModId(" ${it.uppercase(Locale.ROOT)} ")) }
        }
    }

    @Test fun workshopFilteringUsesExactIdsAndPreservesOtherItemsAndOrder() {
        val items = listOf(
            item(1uL, "RamSaver"), item(1605060445uL, "ModTheSpire"),
            item(2uL, "Amethyst Runtime Compat"), item(1605833019uL, "BaseMod"),
            item(3uL, "BaseMod"), item(1609158507uL, "StSLib"),
        )
        assertEquals(listOf(items[0], items[2], items[4]), filterVisibleWorkshopDetailDependencies(items))
        assertFalse(ModDependencyVisibility.isHiddenModId("ramsaver"))
        assertFalse(ModDependencyVisibility.isHiddenModId("amethyst-runtime-compat"))
        assertFalse(ModDependencyVisibility.isHiddenModId("basemod-extra"))
    }

    @Test fun emptyAndCoreOnlyWorkshopListsHaveNoVisibleDependencies() {
        assertTrue(filterVisibleWorkshopDetailDependencies(emptyList()).isEmpty())
        assertTrue(filterVisibleWorkshopDetailDependencies(listOf(
            item(1605060445uL, "ModTheSpire"), item(1605833019uL, "BaseMod"), item(1609158507uL, "StSLib"),
        )).isEmpty())
    }

    private fun item(id: ULong, title: String) = WorkshopItemSummary(id, 646570u, title, "", "")
}

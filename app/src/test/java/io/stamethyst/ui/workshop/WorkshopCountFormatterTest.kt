package io.stamethyst.ui.workshop

import io.stamethyst.R
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class WorkshopCountFormatterTest {
    @Test
    fun nonPositiveValuesResolveToUnknown() {
        assertEquals(FormattedWorkshopCount.Unknown, resolveWorkshopCount(0L, Locale.US))
        assertEquals(FormattedWorkshopCount.Unknown, resolveWorkshopCount(-5L, Locale.SIMPLIFIED_CHINESE))
    }

    @Test
    fun englishLocaleUsesThousandMillionBillionGrouping() {
        assertEquals(FormattedWorkshopCount.Exact(999L), resolveWorkshopCount(999L, Locale.US))
        assertEquals(
            FormattedWorkshopCount.Compact(R.string.workshop_count_thousand, 12.5),
            resolveWorkshopCount(12_500L, Locale.US),
        )
        assertEquals(
            FormattedWorkshopCount.Compact(R.string.workshop_count_million, 2.5),
            resolveWorkshopCount(2_500_000L, Locale.US),
        )
        assertEquals(
            FormattedWorkshopCount.Compact(R.string.workshop_count_billion, 1.2),
            resolveWorkshopCount(1_200_000_000L, Locale.US),
        )
    }

    @Test
    fun chineseLocaleUsesTenThousandAndHundredMillionGrouping() {
        assertEquals(FormattedWorkshopCount.Exact(9_999L), resolveWorkshopCount(9_999L, Locale.SIMPLIFIED_CHINESE))
        assertEquals(
            FormattedWorkshopCount.Compact(R.string.workshop_count_ten_thousand, 1.5),
            resolveWorkshopCount(15_000L, Locale.SIMPLIFIED_CHINESE),
        )
        assertEquals(
            FormattedWorkshopCount.Compact(R.string.workshop_count_hundred_million, 1.5),
            resolveWorkshopCount(150_000_000L, Locale.TRADITIONAL_CHINESE),
        )
    }
}

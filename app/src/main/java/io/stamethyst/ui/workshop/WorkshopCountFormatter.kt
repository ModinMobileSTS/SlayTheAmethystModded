package io.stamethyst.ui.workshop

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import io.stamethyst.R
import java.util.Locale

internal sealed interface FormattedWorkshopCount {
    data object Unknown : FormattedWorkshopCount
    data class Exact(val value: Long) : FormattedWorkshopCount
    data class Compact(@param:StringRes @get:StringRes val formatResId: Int, val scaledValue: Double) : FormattedWorkshopCount
}

internal fun resolveWorkshopCount(value: Long, locale: Locale): FormattedWorkshopCount {
    if (value <= 0L) return FormattedWorkshopCount.Unknown
    return if (locale.language.equals("zh", ignoreCase = true)) {
        when {
            value >= 100_000_000L -> FormattedWorkshopCount.Compact(
                R.string.workshop_count_hundred_million,
                value / 100_000_000.0,
            )
            value >= 10_000L -> FormattedWorkshopCount.Compact(
                R.string.workshop_count_ten_thousand,
                value / 10_000.0,
            )
            else -> FormattedWorkshopCount.Exact(value)
        }
    } else {
        when {
            value >= 1_000_000_000L -> FormattedWorkshopCount.Compact(
                R.string.workshop_count_billion,
                value / 1_000_000_000.0,
            )
            value >= 1_000_000L -> FormattedWorkshopCount.Compact(
                R.string.workshop_count_million,
                value / 1_000_000.0,
            )
            value >= 1_000L -> FormattedWorkshopCount.Compact(
                R.string.workshop_count_thousand,
                value / 1_000.0,
            )
            else -> FormattedWorkshopCount.Exact(value)
        }
    }
}

@Composable
internal fun formatWorkshopCount(value: Long): String {
    val configuration = LocalConfiguration.current
    val locale = configuration.locales.takeIf { !it.isEmpty }?.get(0) ?: Locale.getDefault()
    return when (val formatted = resolveWorkshopCount(value, locale)) {
        FormattedWorkshopCount.Unknown -> stringResource(R.string.workshop_unknown_value)
        is FormattedWorkshopCount.Exact -> formatted.value.toString()
        is FormattedWorkshopCount.Compact -> stringResource(formatted.formatResId, formatted.scaledValue)
    }
}

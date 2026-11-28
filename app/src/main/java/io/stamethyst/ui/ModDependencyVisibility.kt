package io.stamethyst.ui

import java.util.Locale

/** Core prerequisites are bundled; keep their identity shared by local and Workshop details. */
internal object ModDependencyVisibility {
    private val hiddenDependencies = mapOf(
        1605060445uL to setOf("mts", "modthespire"),
        1605833019uL to setOf("basemod"),
        1609158507uL to setOf("stslib", "stsblib"),
    )
    private val hiddenModIds = hiddenDependencies.values.flatten().toSet()

    fun isHiddenModId(modId: String): Boolean = modId.trim().lowercase(Locale.ROOT) in hiddenModIds

    fun isHiddenWorkshopId(publishedFileId: ULong): Boolean = publishedFileId in hiddenDependencies
}

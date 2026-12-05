package io.stamethyst.backend.mods

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Local receipts are written only after the upload endpoint acknowledges success. */
object AgentPatchContributionStore {
    private val changes = MutableStateFlow(0L)
    val revision = changes.asStateFlow()

    fun contributionKey(parentId: String, patchModId: String): String =
        "${parentId.length}:$parentId:$patchModId"

    fun allContributionKeys(context: Context): Set<String> =
        context.applicationContext
            .getSharedPreferences("ai_patch_contributions", Context.MODE_PRIVATE)
            .all.keys.toSet()

    fun uploadedVersion(context: Context, parentId: String, patchModId: String): String? =
        context.applicationContext
            .getSharedPreferences("ai_patch_contributions", Context.MODE_PRIVATE)
            .getString(contributionKey(parentId, patchModId), null)

    fun recordUpload(context: Context, parentId: String, patchModId: String, version: String) {
        context.applicationContext
            .getSharedPreferences("ai_patch_contributions", Context.MODE_PRIVATE).edit()
            .putString(contributionKey(parentId, patchModId), version).apply()
        changes.value += 1
    }
}

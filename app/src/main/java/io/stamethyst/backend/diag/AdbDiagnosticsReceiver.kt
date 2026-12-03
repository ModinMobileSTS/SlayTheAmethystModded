package io.stamethyst.backend.diag

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Exported broadcast receiver running in `:diag` so adb can stage JVM diagnostics logs even when
 * the app is in the background without calling `startService()`.
 *
 * Usage:
 *   adb shell am broadcast -a io.stamethyst.action.ADB_STAGE_JVM_LOG \
 *       -n io.stamethyst/.backend.diag.AdbDiagnosticsReceiver
 */
class AdbDiagnosticsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != DiagnosticsProcessService.ACTION_ADB_STAGE_JVM_LOG) return
        val appContext = context.applicationContext
        val pendingResult = goAsync()
        Thread({
            try {
                DiagnosticsProcessService.stageAdbJvmLog(appContext)
            } finally {
                pendingResult.finish()
            }
        }, "STS-Diag-Adb").start()
    }
}

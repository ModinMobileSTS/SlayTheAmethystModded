package io.stamethyst.ui.badge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BadgeGameReadyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        intent.getStringExtra(SESSION)?.takeIf { it.isNotBlank() }?.let { BadgeStateStore.recordLaunch(context, it) }
    }

    companion object {
        private const val SESSION = "session"

        internal fun report(context: Context, session: String) {
            context.sendBroadcast(Intent(context, BadgeGameReadyReceiver::class.java).putExtra(SESSION, session))
        }
    }
}

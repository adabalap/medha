package com.adabala.medha.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Receives a client notification's delete intent: the user swiped it away
 * or cleared all. Android sends nothing when it drops notifications itself
 * (reboot, force-stop, update), which is exactly the difference
 * [NotifyLedger] exists to report.
 */
class NotifySwipeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val key = intent.getStringExtra(EXTRA_KEY) ?: return
        NotificationHub.recordSwipe(context.applicationContext, key)
    }

    companion object {
        const val ACTION = "com.adabala.medha.NOTIFY_SWIPED"
        const val EXTRA_KEY = "key"
    }
}

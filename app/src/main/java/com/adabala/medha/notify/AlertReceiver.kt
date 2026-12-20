package com.adabala.medha.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Wakes for three things: a scheduled alert is due, the brief has just gone
 * stale (redraw so the widget says so), or Medha was updated, which drops
 * its alarms, so they are set again here. (A restart is covered by the first
 * heartbeat after Medha's server starts; see BriefLife.beat.)
 */
class AlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val done = goAsync()
        Thread {
            try {
                when (intent.action) {
                    ACTION_ALERT -> BriefLife.fire(app)
                    ACTION_STALE -> BriefWidgets.refresh(app)
                    Intent.ACTION_MY_PACKAGE_REPLACED -> {
                        BriefLife.reschedule(app)
                        BriefWidgets.refresh(app)
                    }
                }
            } finally {
                done.finish()
            }
        }.start()
    }

    companion object {
        const val ACTION_ALERT = "com.adabala.medha.BRIEF_ALERT"
        const val ACTION_STALE = "com.adabala.medha.BRIEF_STALE"
    }
}

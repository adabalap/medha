package com.adabala.medha.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Done / Snooze from a notification's buttons or a widget row's check. The
 * verb is recorded for the owning app (BriefLife.act) -- Medha never decides
 * the item is done, it reports that you said so.
 */
class BriefActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val client = intent.getStringExtra(EXTRA_CLIENT) ?: return
        val item = intent.getStringExtra(EXTRA_ITEM) ?: return
        val verb = intent.getStringExtra(EXTRA_VERB) ?: return
        val origin = intent.getStringExtra(EXTRA_ORIGIN) ?: "notification"
        val now = System.currentTimeMillis()
        val until = if (verb == BriefVerbs.SNOOZE) {
            val due = intent.getLongExtra(EXTRA_DUE, -1L).takeIf { it > 0 }
            BriefVerbs.quickSnooze(due, now)
        } else null
        val app = context.applicationContext
        val done = goAsync()
        Thread {
            try { BriefLife.act(app, client, item, verb, until, origin) } finally { done.finish() }
        }.start()
    }

    companion object {
        const val ACTION = "com.adabala.medha.BRIEF_ACT"
        const val EXTRA_CLIENT = "client"
        const val EXTRA_ITEM = "item"
        const val EXTRA_VERB = "verb"
        const val EXTRA_DUE = "due"
        const val EXTRA_ORIGIN = "origin"
    }
}

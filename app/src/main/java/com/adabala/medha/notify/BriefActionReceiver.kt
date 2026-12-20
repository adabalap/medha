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
        val app = context.applicationContext
        when (intent.action) {
            ACTION_COMMIT -> { background { commitDue(app) }; return }
            ACTION_UNDO -> {
                val c = intent.getStringExtra(EXTRA_CLIENT) ?: return
                val i = intent.getStringExtra(EXTRA_ITEM) ?: return
                background { edit(app) { BriefUndo.undo(it, c, i) }; BriefWidgets.refresh(app) }
                return
            }
        }
        val client = intent.getStringExtra(EXTRA_CLIENT) ?: return
        val item = intent.getStringExtra(EXTRA_ITEM) ?: return
        val verb = intent.getStringExtra(EXTRA_VERB) ?: return
        val origin = intent.getStringExtra(EXTRA_ORIGIN) ?: "notification"
        val now = System.currentTimeMillis()
        val until = if (verb == BriefVerbs.SNOOZE) {
            val due = intent.getLongExtra(EXTRA_DUE, -1L).takeIf { it > 0 }
            BriefVerbs.quickSnooze(due, now)
        } else null
        // A widget tick is held for Undo (BriefUndo); everything else acts now.
        if (origin == "widget" && verb == BriefVerbs.DONE) {
            background {
                edit(app) { BriefUndo.hold(it, client, item, System.currentTimeMillis()) }
                scheduleCommit(app)
                BriefWidgets.refresh(app)
            }
            return
        }
        background { BriefLife.act(app, client, item, verb, until, origin) }
    }

    private fun background(work: () -> Unit) {
        val done = goAsync()
        Thread { try { work() } finally { done.finish() } }.start()
    }

    companion object {
        const val ACTION = "com.adabala.medha.BRIEF_ACT"
        const val ACTION_UNDO = "com.adabala.medha.BRIEF_UNDO"
        const val ACTION_COMMIT = "com.adabala.medha.BRIEF_COMMIT"
        private const val UNDO_PREFS = "medha_brief_undo"
        private const val UNDO_KEY = "held"
        private const val COMMIT_REQUEST = 0x4855
        private val lock = Any()

        /** The ticks being held for Undo, as BriefUndo's JSON. */
        fun held(context: Context): String? =
            context.getSharedPreferences(UNDO_PREFS, Context.MODE_PRIVATE).getString(UNDO_KEY, null)

        private fun edit(context: Context, change: (String?) -> String) = synchronized(lock) {
            val p = context.getSharedPreferences(UNDO_PREFS, Context.MODE_PRIVATE)
            p.edit().putString(UNDO_KEY, change(p.getString(UNDO_KEY, null))).commit()
        }

        /** Record every tick whose hold is over (BriefLife.act sends it and redraws). */
        fun commitDue(context: Context) {
            var due: List<BriefUndo.Held> = emptyList()
            edit(context) { raw -> BriefUndo.due(raw, System.currentTimeMillis()).also { due = it.first }.second }
            due.forEach { BriefLife.act(context, it.client, it.item, BriefVerbs.DONE, null, "widget") }
            scheduleCommit(context)
            if (due.isEmpty()) BriefWidgets.refresh(context)
        }

        /** An alarm at the next hold's end; cancelled when nothing is held. */
        fun scheduleCommit(context: Context) = runCatching {
            val alarms = context.getSystemService(Context.ALARM_SERVICE) as? android.app.AlarmManager ?: return@runCatching
            val pi = android.app.PendingIntent.getBroadcast(context, COMMIT_REQUEST,
                Intent(context, BriefActionReceiver::class.java).setAction(ACTION_COMMIT),
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
            val at = BriefUndo.nextAt(held(context))
            if (at == null) alarms.cancel(pi) else alarms.setAndAllowWhileIdle(android.app.AlarmManager.RTC, at + 200L, pi)
        }
        const val EXTRA_CLIENT = "client"
        const val EXTRA_ITEM = "item"
        const val EXTRA_VERB = "verb"
        const val EXTRA_DUE = "due"
        const val EXTRA_ORIGIN = "origin"
    }
}

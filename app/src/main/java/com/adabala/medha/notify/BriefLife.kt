package com.adabala.medha.notify

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.adabala.medha.data.MedhaDatabase
import org.json.JSONObject

/**
 * The Android side of the brief's lifecycle: a person's taps (BriefVerbs),
 * clients' heartbeats (BriefLiveness) and alerts at a time (AlertPlan). The
 * decisions live in those pure objects; this file only stores, schedules and
 * redraws.
 */
object BriefLife {
    private const val PREFS = "medha_brief_life"
    private const val KEY_BEATS = "beats"
    /** A tap hides its item at most this long if the owner never acks. */
    const val HIDE_MAX_MS = 48L * 60 * 60_000
    private const val PRUNE_MS = 14L * 24 * 60 * 60_000
    const val EXTRA_CLIENT = "medha.clientId"
    const val EXTRA_ITEM = "medha.itemId"
    const val EXTRA_NID = "medha.notifyId"
    private val lock = Any()

    private fun flags() = PendingIntent.FLAG_UPDATE_CURRENT or
        (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)

    // ------------------------------------------------------------ verbs

    /** Taps still waiting for their owner, as the brief should honour them now. */
    fun pending(context: Context, now: Long = System.currentTimeMillis()): List<BriefVerbs.Pending> =
        runCatching {
            MedhaDatabase.get(context).actionsPending()
                .filter { now - it.at < HIDE_MAX_MS }
                .map { BriefVerbs.Pending(it.clientId, it.itemId, it.verb, it.until) }
        }.getOrDefault(emptyList())

    // ---- things done today: the Kolam mood draws one petal for each.
    private const val DONE_PREFS = "brief_done"

    private fun dayIndex(now: Long) = Math.floorDiv(now + BriefPolicy.deviceOffset(now), 86_400_000L)

    private fun countDone(context: Context, now: Long) = runCatching {
        val prefs = context.getSharedPreferences(DONE_PREFS, Context.MODE_PRIVATE)
        val today = dayIndex(now)
        val n = if (prefs.getLong("day", -1) == today) prefs.getInt("count", 0) else 0
        prefs.edit().putLong("day", today).putInt("count", n + 1).apply()
    }

    /** How many things were marked Done today, on any surface. */
    fun doneToday(context: Context, now: Long): Int = runCatching {
        val prefs = context.getSharedPreferences(DONE_PREFS, Context.MODE_PRIVATE)
        if (prefs.getLong("day", -1) == dayIndex(now)) prefs.getInt("count", 0) else 0
    }.getOrDefault(0)

    /**
     * Records a person's verb on an item, takes its notification and any
     * scheduled alert down, and redraws. Returns false for an unknown verb.
     */
    fun act(context: Context, clientId: String, itemId: String, verb: String, until: Long?, origin: String): Boolean {
        if (!BriefVerbs.valid(verb) || clientId.isBlank() || itemId.isBlank()) return false
        val now = System.currentTimeMillis()
        val db = MedhaDatabase.get(context)
        runCatching {
            db.actionAdd(now, clientId, itemId, verb, until, origin)
            db.actionsPrune(now - PRUNE_MS)
        }
        if (verb == BriefVerbs.DONE) countDone(context, now)
        if (verb != BriefVerbs.ACCEPT) {
            cancelFor(context, clientId, itemId)
            runCatching {
                db.alertsAll().filter { it.clientId == clientId && JSONObject(it.payload).optString("itemId") == itemId }
                    .forEach {
                        db.alertDelete(it.clientId, it.id)
                        // Handled by the person: report it as swiped, so the client does not post it again.
                        NotificationHub.recordSwipe(context, NotifyLedger.key(it.clientId, it.id))
                    }
            }
            reschedule(context)
        }
        BriefWidgets.refresh(context)
        return true
    }

    /** Notifications are tagged with their item in extras; cancel every one for this item. */
    private fun cancelFor(context: Context, clientId: String, itemId: String) = runCatching {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.activeNotifications.filter {
            it.notification.extras.getString(EXTRA_CLIENT) == clientId &&
                it.notification.extras.getString(EXTRA_ITEM) == itemId
        }.forEach {
            nm.cancel(it.tag, it.id)
            it.notification.extras.getString(EXTRA_NID)?.let { nid ->
                NotificationHub.recordSwipe(context, NotifyLedger.key(clientId, nid))
            }
        }
    }

    // ------------------------------------------------------- heartbeats

    fun beats(context: Context): List<BriefLiveness.Beat> = runCatching {
        BriefLiveness.decode(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_BEATS, null))
    }.getOrDefault(emptyList())

    fun beat(context: Context, clientId: String, everyMs: Long) {
        val wasStale: Boolean
        synchronized(lock) {
            val now = System.currentTimeMillis()
            val before = beats(context)
            wasStale = BriefLiveness.state(before, now) is BriefLiveness.State.Stale
            val after = BriefLiveness.beat(before, BriefLiveness.Beat(clientId, now, everyMs))
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_BEATS, BriefLiveness.encode(after)).apply()
        }
        scheduleStaleRedraw(context)
        // Alarms do not survive a restart and Medha has no boot receiver; the
        // first beat after the server comes back re-arms them (and shows any
        // that came due meanwhile).
        reschedule(context)
        if (wasStale) BriefWidgets.refresh(context)
    }

    /**
     * A brief post counts as a beat ONLY for a client that already beats.
     * Starting the clock here would mark an older client -- one that posts
     * every six hours and never heard of heartbeats -- stale after 30 minutes.
     */
    fun touch(context: Context, clientId: String) {
        val mine = beats(context).firstOrNull { it.clientId == clientId } ?: return
        beat(context, clientId, mine.everyMs)
    }

    fun forgetBeats(context: Context, clientId: String) = synchronized(lock) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_BEATS, BriefLiveness.encode(BriefLiveness.forget(beats(context), clientId))).apply()
    }

    fun liveness(context: Context, now: Long = System.currentTimeMillis()): BriefLiveness.State =
        BriefLiveness.state(beats(context), now)

    /**
     * Redraw the widget the moment the brief would go stale. Inexact on
     * purpose: being a few minutes late to say "stale" costs nothing, and an
     * exact alarm every ten minutes would cost battery for no one.
     */
    private fun scheduleStaleRedraw(context: Context) = runCatching {
        val st = liveness(context) as? BriefLiveness.State.Fresh ?: return@runCatching
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.set(AlarmManager.RTC, st.nextStaleAt + 5_000, PendingIntent.getBroadcast(
            context, 7301, Intent(context, AlertReceiver::class.java).setAction(AlertReceiver.ACTION_STALE), flags()))
    }

    // ------------------------------------------------------------ alerts

    /**
     * Wake once, for the earliest pending alert. Inexact-but-allowed-while-idle
     * rather than exact: an exact alarm needs a permission Medha does not ask
     * for (docs/PLAY-PROTECT.md), and an alert set 30 minutes ahead arriving a
     * few minutes late is still on time. It may wake the phone: showing a
     * reminder is what the wake is for.
     */
    fun reschedule(context: Context) = runCatching {
        val now = System.currentTimeMillis()
        val pending = MedhaDatabase.get(context).alertsAll().map { AlertPlan.Pending(it.clientId, it.id, it.at) }
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(
            context, 7302, Intent(context, AlertReceiver::class.java).setAction(AlertReceiver.ACTION_ALERT), flags())
        val next = AlertPlan.nextWake(pending, now)
        if (next == null) am.cancel(pi) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
        if (AlertPlan.due(pending, now).isNotEmpty()) fire(context)
    }

    /** Show every alert that is due, then set the alarm for the next. */
    fun fire(context: Context) {
        val now = System.currentTimeMillis()
        val db = MedhaDatabase.get(context)
        val all = runCatching { db.alertsAll() }.getOrDefault(emptyList())
        val dueIds = AlertPlan.due(all.map { AlertPlan.Pending(it.clientId, it.id, it.at) }, now)
            .map { it.clientId to it.id }.toSet()
        val hub = NotificationHub(context)
        val acted = pending(context, now).map { it.clientId to it.itemId }.toSet()
        for (a in all.filter { (it.clientId to it.id) in dueIds }) {
            db.alertDelete(a.clientId, a.id)
            val req = runCatching { requestFrom(a.clientId, JSONObject(a.payload)) }.getOrNull() ?: continue
            if (req.itemId != null && (a.clientId to req.itemId) in acted) continue   // handled already
            hub.post(req)
        }
        val left = runCatching { db.alertsAll() }.getOrDefault(emptyList())
        if (left.isNotEmpty()) reschedule(context)
    }

    fun payloadOf(r: NotificationHub.Request): String = JSONObject().apply {
        put("id", r.id); put("title", r.title); put("text", r.text); put("silent", r.silent)
        r.link?.let { put("link", it) }; r.itemId?.let { put("itemId", it) }; r.dueAt?.let { put("dueAt", it) }
    }.toString()

    private fun requestFrom(clientId: String, o: JSONObject) = NotificationHub.Request(
        id = o.getString("id"), title = o.getString("title"), text = o.optString("text"),
        silent = o.optBoolean("silent", false), clientId = clientId,
        link = o.optString("link").ifEmpty { null },
        itemId = o.optString("itemId").ifEmpty { null },
        dueAt = if (o.has("dueAt")) o.getLong("dueAt") else null
    )
}

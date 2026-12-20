package com.adabala.medha.notify

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import androidx.preference.PreferenceManager
import com.adabala.medha.BriefActivity
import com.adabala.medha.R
import com.adabala.medha.ui.HgWidgetData
import com.adabala.medha.ui.HgWidgetPainter

/**
 * Medha's brief, on the home screen, in three sizes.
 *
 * Any paired client writes to it with `PUT /widget/content`. This exists
 * because Samsung's Now Brief has no third-party API — see [BriefPolicy] for
 * the reasoning — so the digest shape has nowhere to go on the platform and
 * Medha provides its own.
 *
 * WHY THREE CLASSES INSTEAD OF ONE RESIZABLE ONE
 *
 * The widget picker lists one entry per provider. However well a single
 * provider resizes, it is still one choice under "Medha", and someone who
 * wants the small one has to place the big one and drag it. Three receivers
 * is the only way to offer three sizes as three things to pick.
 *
 * NOTHING ROTATES
 *
 * Until v0.13.0 the widget paged through the brief on a timer and showed
 * "1/2" in the footer. That is gone, and not as a simplification — it was
 * wrong. A brief is read in a two-second glance, so a rotating one means the
 * row you came to check may not be on screen when you look, and you end up
 * waiting for your own home screen. It was also a hedge against the ordering
 * being wrong; the ordering is now by urgency ([BriefPolicy.rows]), so the
 * top rows are the right rows and the footer names what is underneath them.
 * Auto-advance is driven by the launcher anyway, so a launcher that does not
 * implement it would have shown page one forever.
 *
 * WHAT THIS CLASS IS ALLOWED TO DECIDE
 *
 * Almost nothing. [BriefRender] decides what to draw, because this file
 * cannot be compiled by anything short of Gradle and therefore cannot be
 * tested; everything here is binding a [BriefRender.Face] to views and
 * turning enums into resource ids. If a decision needs a test, it belongs in
 * BriefRender. If it needs `R.anything`, it belongs here.
 */
abstract class BriefWidgetProvider : AppWidgetProvider() {

    /** The layout this size draws into. */
    protected abstract val layout: Int

    /** Which HgFace geometry this size uses. */
    protected abstract val size: HgFace.Size

    /**
     * Tap slots in [layout], top to bottom. Must equal the matching
     * `BriefRender.ROWS_*` and the layout's widgetRow count
     * (check_widget_wiring.py).
     */
    protected abstract val slots: List<Slot>

    /** When the launcher has not said how big the widget is (dp). */
    protected abstract val defaultDp: Pair<Float, Float>

    /** A row's tap target and its Done target. */
    class Slot(val row: Int, val done: Int)

    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) =
        draw(context, mgr, ids)

    override fun onAppWidgetOptionsChanged(context: Context, mgr: AppWidgetManager, id: Int, options: android.os.Bundle) =
        draw(context, mgr, intArrayOf(id))

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == BriefWidgets.ACTION_TICK) {
            BriefWidgets.refresh(context)
            return
        }
        super.onReceive(context, intent)
    }

    private fun draw(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        if (ids.isEmpty()) return

        // Read and decide once for all instances of this size.
        val raw = context
            .getSharedPreferences(NotificationHub.WIDGET_PREFS, Context.MODE_PRIVATE)
            .getString(NotificationHub.WIDGET_KEY, null)
        val now = System.currentTimeMillis()
        // Dismissals and your waiting taps are applied HERE as well as in
        // NotificationHub.brief(): this path does not go through the hub, and
        // a tap must take effect on the surface it was made on.
        val sections = BriefVerbs.apply(
            BriefDismiss.apply(
                if (raw == null) emptyList() else BriefJson.parse(raw, now),
                NotificationHub.dismissals(context),
                now
            ),
            BriefLife.pending(context, now),
            now
        )
        // Per render: the offset changes under DST and across time zones.
        val offset = BriefPolicy.deviceOffset(now)

        // The widget carries the AGENDA: what a person committed to, or has a
        // declared time. The OPEN lane is counted in the brief, not drawn here.
        val agenda = BriefTriage.only(sections, BriefTriage.Lane.AGENDA)
        val actors = BriefLife.beats(context).map { it.clientId }.toSet()

        // Every line, in the list's order (HgFace.order: late, today, week, later,
        // whenever, waiting, meetings already over).
        val face = BriefRender.face(agenda, now, offset, BriefPolicy.MAX_SECTIONS * BriefPolicy.MAX_ITEMS_PER_SECTION)
        val lines = face.lines
        val things = lines.map { BriefStory.Thing(it.title, it.dueAt, it.kind, it.waitingOn, it.dueInferred) }
        val ordered = HgFace.order(things, now, offset).map { lines[it] to things[it] }

        // Ticks held for Undo. A hold whose alarm was lost is committed here.
        val held = BriefActionReceiver.held(context)
        if (BriefUndo.due(held, now - 30_000L).first.isNotEmpty()) {
            context.sendBroadcast(Intent(context, BriefActionReceiver::class.java).setAction(BriefActionReceiver.ACTION_COMMIT))
        }
        val theme = MoodTheme.now(context, now, offset)
        val dayStart = Math.floorDiv(now + offset, 86_400_000L) * 86_400_000L - offset
        val alm = Almanac.day(dayStart, offset)
        val tomorrowFest = Almanac.day(dayStart + 86_400_000L, offset).festival?.te
        val (lit, waxing) = Almanac.moon(now)
        val (count, countLabel) = HgFace.count(things, now, offset)
        // The brief's app has gone quiet: say how old the picture is.
        val asOf = (BriefLife.liveness(context, now) as? BriefLiveness.State.Stale)?.let { BriefStory.clock(it.since, offset) }
        val kolamTotal = things.count { BriefStory.groupOf(it, now, offset).let { g -> g == BriefStory.Group.NOW || g == BriefStory.Group.TODAY } } +
            BriefLife.doneToday(context, now)
        val base = HgWidgetData(
            weekdayTe = Almanac.WEEKDAYS[Math.floorMod(Math.floorDiv(now + offset, 86_400_000L) + 4, 7L).toInt()],
            festivalTe = HgFace.festivalLine(alm.festival?.te, tomorrowFest, HgFace.minuteOfDay(now, offset)),
            tithiTe = alm.tithiTe,
            sunLine = "↑ ${BriefStory.clock(alm.sunrise, offset)}   ↓ ${BriefStory.clock(alm.sunset, offset)}",
            count = count, countLabel = countLabel,
            rows = emptyList(), more = 0,
            level = HgFace.level(HgFace.minuteOfDay(now, offset)),
            marks = HgFace.marks(things, now, offset),
            fever = HgFace.fever(things, now, offset),
            moonLit = lit, moonWaxing = waxing,
            kolamTotal = kolamTotal, kolamDone = BriefLife.doneToday(context, now),
            asOf = asOf
        )
        val painter = HgWidgetPainter(context)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)

        for (id in ids) {
            val opts = mgr.getAppWidgetOptions(id)
            // Portrait: the width is the minimum, the height the maximum.
            val wDp = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0).takeIf { it > 0 }?.toFloat() ?: defaultDp.first
            val hDp = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0).takeIf { it > 0 }?.toFloat() ?: defaultDp.second
            val fit = HgFace.rowsThatFit(size, hDp).coerceAtMost(slots.size)
            val shown = ordered.take(fit)
            val data = base.copy(
                rows = shown.map { (line, thing) ->
                    val w = HgFace.whenOf(thing, line.since, now, offset)
                    val doable = line.id != null && line.clientId in actors
                    HgWidgetData.Row(w.text, w.hot, line.title, doable,
                        glyph = HgFace.glyph(line.kind, line.waitingOn, doable),
                        held = line.id != null && BriefUndo.isHeld(held, line.clientId, line.id, now))
                },
                more = (ordered.size - shown.size).coerceAtLeast(0)
            )
            val v = RemoteViews(context.packageName, layout)
            runCatching { v.setImageViewBitmap(R.id.widgetCanvas, painter.draw(size, wDp, hDp, theme, data, MoodTheme.background(context))) }
            v.setContentDescription(R.id.widgetCanvas, spoken(context, data))
            // The background opens the full brief.
            v.setOnClickPendingIntent(R.id.widgetRoot, briefIntent(context, WidgetCodes.root(id), flags))
            slots.forEachIndexed { i, slot ->
                val line = shown.getOrNull(i)?.first
                if (line == null) {
                    v.setViewVisibility(slot.row, View.GONE)
                    return@forEachIndexed
                }
                v.setViewVisibility(slot.row, View.VISIBLE)
                v.setContentDescription(slot.row, "${data.rows[i].whenText}: ${line.title}")
                bindTap(context, v, slot.row, id, i, line, flags)
                val row = data.rows[i]
                when {
                    row.held -> bindUndo(context, v, slot.done, id, i, line, flags)
                    HgFace.completes(row.glyph, row.doable) -> bindDone(context, v, slot.done, id, i, line, actors, flags)
                    else -> {
                        // The mark says what it is; tapping it opens the item, like the row.
                        v.setViewVisibility(slot.done, View.VISIBLE)
                        v.setContentDescription(slot.done, line.title)
                        bindTap(context, v, slot.done, id, i, line, flags)
                    }
                }
            }
            mgr.updateAppWidget(id, v)
        }

        // Redraw when the picture would change: the mercury every half hour,
        // the phase of the mood, and when a timed thing comes or goes. All
        // RTC alarms, never wakeups: a sleeping phone is never woken for them.
        val step = (now / MERCURY_STEP_MS + 1) * MERCURY_STEP_MS + 1_000L
        val phase = WidgetLook.nextPhaseAt(now, offset) + 1_000L
        val next = things.mapNotNull { it.dueAt }.filter { it > now }.minOrNull()?.plus(1_000L)
        val midnight = dayStart + 86_400_000L + 1_000L
        // 9 PM (tomorrow's count) and 6 PM (tomorrow's festival) change the picture too.
        val night = dayStart + HgFace.NIGHT_FROM * 60_000L + 1_000L
        val eve = dayStart + HgFace.EVE_FROM * 60_000L + 1_000L
        BriefWidgets.scheduleNextChange(context, sections, now, offset,
            listOfNotNull(step, phase, next, midnight, night, eve).filter { it > now }.minOrNull())
    }

    /** What a screen reader says for the picture. */
    private fun spoken(context: Context, d: HgWidgetData): String = buildList {
        add(d.weekdayTe)
        d.festivalTe?.let { add(it) }
        add(HgFace.countWords(d.count, d.countLabel).let { (a, b) -> "${d.count} $a $b" })
        d.asOf?.let { add("as of $it") }
        if (d.fever) add("something is late")
    }.joinToString(". ") + "."

    private companion object {
        const val MERCURY_STEP_MS = 30 * 60_000L
    }

    /** A row's tap: the item's own link when it has one, else the full brief. */
    private fun bindTap(context: Context, v: RemoteViews, view: Int, id: Int, slot: Int, line: BriefRender.Line, flags: Int) {
        val link = BriefJson.safeLinkOrNull(line.link)
        v.setOnClickPendingIntent(view,
            if (link != null) PendingIntent.getActivity(
                context, WidgetCodes.of(id, slot),
                Intent(Intent.ACTION_VIEW, Uri.parse(link))
                    .addCategory(Intent.CATEGORY_BROWSABLE)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                flags
            ) else briefIntent(context, WidgetCodes.of(id, slot), flags))
    }

    /**
     * Done, for items whose app collects verbs. A broadcast, its own request
     * code per widget and slot, and a data URI naming the item: Android
     * ignores extras when matching PendingIntents, so without the URI two
     * rows' Done would collapse into one.
     */
    private fun bindDone(
        context: Context, v: RemoteViews, view: Int, id: Int, slot: Int,
        line: BriefRender.Line, actors: Set<String>, flags: Int
    ) {
        val itemId = line.id
        if (itemId == null || line.clientId !in actors) {
            v.setViewVisibility(view, View.GONE)
            return
        }
        v.setViewVisibility(view, View.VISIBLE)
        v.setContentDescription(view, context.getString(R.string.brief_act_done) + ": " + line.title)
        v.setOnClickPendingIntent(view, PendingIntent.getBroadcast(
            context, WidgetCodes.of(id, slot),
            Intent(context, BriefActionReceiver::class.java)
                .setAction(BriefActionReceiver.ACTION)
                .setData(Uri.parse("medha-brief://act/" + Uri.encode(line.clientId) + "/" + Uri.encode(itemId)))
                .putExtra(BriefActionReceiver.EXTRA_CLIENT, line.clientId)
                .putExtra(BriefActionReceiver.EXTRA_ITEM, itemId)
                .putExtra(BriefActionReceiver.EXTRA_VERB, BriefVerbs.DONE)
                .putExtra(BriefActionReceiver.EXTRA_ORIGIN, "widget"),
            flags
        ))
    }

    /** Undo, in place of the mark, while a tick is held (BriefUndo). */
    private fun bindUndo(context: Context, v: RemoteViews, view: Int, id: Int, slot: Int, line: BriefRender.Line, flags: Int) {
        val itemId = line.id ?: return
        v.setViewVisibility(view, View.VISIBLE)
        v.setContentDescription(view, context.getString(R.string.brief_act_undo) + ": " + line.title)
        v.setOnClickPendingIntent(view, PendingIntent.getBroadcast(
            context, WidgetCodes.of(id, slot),
            Intent(context, BriefActionReceiver::class.java)
                .setAction(BriefActionReceiver.ACTION_UNDO)
                .setData(Uri.parse("medha-brief://undo/" + Uri.encode(line.clientId) + "/" + Uri.encode(itemId)))
                .putExtra(BriefActionReceiver.EXTRA_CLIENT, line.clientId)
                .putExtra(BriefActionReceiver.EXTRA_ITEM, itemId),
            flags
        ))
    }

    /** Opens the full brief. */
    private fun briefIntent(context: Context, code: Int, flags: Int): PendingIntent =
        PendingIntent.getActivity(
            context, code,
            Intent(context, BriefActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            flags
        )
}

/**
 * 4x2 — the default size: the almanac column and three rows.
 *
 * Keeps the class name it had before the three-size split so that widgets
 * already placed on someone's home screen survive the upgrade and simply
 * redraw in the new design. Renaming it would have silently removed them.
 */
class MedhaWidgetProvider : BriefWidgetProvider() {
    override val layout = R.layout.widget_brief_4x2
    override val size = HgFace.Size.S4X2
    override val defaultDp = 358f to 187f
    override val slots = listOf(
        Slot(R.id.widgetRow1, R.id.widgetDone1),
        Slot(R.id.widgetRow2, R.id.widgetDone2),
        Slot(R.id.widgetRow3, R.id.widgetDone3)
    )
}

/** 2x2 — the thermometer, the day, the count and the next thing. */
class MedhaWidget2x2Provider : BriefWidgetProvider() {
    override val layout = R.layout.widget_brief_2x2
    override val size = HgFace.Size.S2X2
    override val defaultDp = 172f to 187f
    override val slots = listOf(
        Slot(R.id.widgetRow1, R.id.widgetDone1)
    )
}

/** 4x4 — a full-height thermometer, the moon and sun, and seven rows. */
class MedhaWidget4x4Provider : BriefWidgetProvider() {
    override val layout = R.layout.widget_brief_4x4
    override val size = HgFace.Size.S4X4
    override val defaultDp = 358f to 386f
    override val slots = listOf(
        Slot(R.id.widgetRow1, R.id.widgetDone1),
        Slot(R.id.widgetRow2, R.id.widgetDone2),
        Slot(R.id.widgetRow3, R.id.widgetDone3),
        Slot(R.id.widgetRow4, R.id.widgetDone4),
        Slot(R.id.widgetRow5, R.id.widgetDone5),
        Slot(R.id.widgetRow6, R.id.widgetDone6),
        Slot(R.id.widgetRow7, R.id.widgetDone7)
    )
}

/**
 * Redraws every placed brief widget, whatever its size.
 *
 * A free-standing object because an AppWidgetProvider is a BroadcastReceiver:
 * the system builds a fresh instance per broadcast, so there is no live
 * object for callers to hold, and three sizes means three component names to
 * poke rather than one.
 */
object BriefWidgets {

    /**
     * Broadcast that means "redraw, the clock moved".
     *
     * Explicit, addressed to [MedhaWidgetProvider], so it needs no
     * intent-filter and no other app can send it.
     */
    const val ACTION_TICK = "com.adabala.medha.action.BRIEF_TICK"

    /** Fixed: one pending tick at a time, each scheduling replacing the last. */
    private const val TICK_REQUEST = 0x7B1EF

    private val PROVIDERS = listOf(
        MedhaWidgetProvider::class.java,
        MedhaWidget2x2Provider::class.java,
        MedhaWidget4x4Provider::class.java
    )

    /**
     * Arms a single redraw for the next moment the brief looks different.
     *
     * INEXACT, and deliberately so. `setExactAndAllowWhileIdle` would need
     * SCHEDULE_EXACT_ALARM, a permission this manifest does not carry and
     * should not acquire for a cosmetic refresh — see docs/PLAY-PROTECT.md
     * for why the permission list stays short on a sideloaded build. A
     * countdown that flips a few minutes after midnight is indistinguishable
     * from one that flips on the second.
     *
     * RTC rather than RTC_WAKEUP for the same reason in the other
     * direction: nobody reads a home screen while the device is asleep, so
     * waking it to repaint one is a cost with no reader. A non-wakeup alarm
     * is delivered at the next wake, which is exactly when someone might
     * look.
     *
     * A null from BriefClock cancels instead of scheduling: an empty brief,
     * or one with nothing dated and nothing expiring, has no next moment to
     * wait for, and leaving a stale alarm armed would redraw for nothing.
     *
     * WHERE THE CHAIN CAN BREAK, STATED PLAINLY
     *
     * Each alarm is one-shot and the redraw it causes arms the next one, so
     * this is a chain rather than a repeating schedule. That self-heals in
     * the good case — removing every widget simply ends it, and the next
     * post starts it again — but it has two gaps:
     *
     *   - Alarms do not survive a reboot. The launcher sends
     *     ACTION_APPWIDGET_UPDATE to restored widgets, which draws and so
     *     re-arms, and that is what this relies on. The belt-and-braces
     *     answer is a RECEIVE_BOOT_COMPLETED receiver; it is deliberately
     *     NOT taken, because adding a permission to a sideloaded build for
     *     a cosmetic refresh is the wrong trade, and docs/PLAY-PROTECT.md
     *     is about keeping that list short.
     *   - If the tick broadcast is dropped under background restrictions,
     *     the chain stops until the next post or onUpdate.
     *
     * Both degrade to the behaviour before this existed, which is a stale
     * countdown, rather than to anything worse.
     */
    fun scheduleNextChange(
        context: Context,
        sections: List<BriefPolicy.Section>,
        now: Long,
        offsetMs: Long,
        /** A sooner moment the words change (minutes counting down, Daylight's phase). */
        extra: Long? = null
    ) {
        runCatching {
            val alarms = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
                ?: return
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    PendingIntent.FLAG_IMMUTABLE
                } else {
                    0
                })
            val pi = PendingIntent.getBroadcast(
                context, TICK_REQUEST,
                Intent(context, MedhaWidgetProvider::class.java).setAction(ACTION_TICK),
                flags
            )
            val at = listOfNotNull(BriefClock.nextChangeAt(sections, now, offsetMs), extra).minOrNull()
            if (at == null) {
                alarms.cancel(pi)
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC, at, pi)
            }
        }
    }

    fun refresh(context: Context) {
        for (cls in PROVIDERS) {
            runCatching {
                val mgr = AppWidgetManager.getInstance(context)
                val ids = mgr.getAppWidgetIds(ComponentName(context, cls))
                if (ids.isNotEmpty()) {
                    context.sendBroadcast(
                        Intent(context, cls).apply {
                            action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                            putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                        }
                    )
                }
            }
        }
    }
}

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
import com.adabala.medha.ui.DayLinePainter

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

    /**
     * Slots in [layout]: the next-thing pill first (widgetRow1), then rows.
     * Must equal the matching `BriefRender.ROWS_*` (check_widget_wiring.py).
     */
    protected abstract val slots: List<Slot>

    /** The 4x4's footer; the smaller sizes have no room for one. */
    protected open val foldId: Int? = null

    /** "+3" on the pill, for sizes with no footer. */
    protected open val moreId: Int? = null

    /** The day line's hour labels; only the 4x4 has the height. */
    protected open val dayLabels: Boolean = false

    /** The width to draw the day line for when the launcher has not said (dp). */
    protected open val defaultWidthDp: Int = 360

    /** The pill (bg, no text) or a row (no bg). */
    protected class Slot(
        val row: Int,
        val title: Int,
        val mark: Int,
        val done: Int,
        val bg: Int? = null
    )

    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) =
        draw(context, mgr, ids)

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == BriefWidgets.ACTION_TICK) {
            BriefWidgets.refresh(context)
            return
        }
        super.onReceive(context, intent)
    }

    /** Generated per palette by tools/gen_widget_layouts.py. */
    private fun panelOf(t: WidgetLook.Theme): Int = when (t.key) {
        "daylight_morning" -> R.drawable.wp_panel_daylight_morning
        "daylight_evening" -> R.drawable.wp_panel_daylight_evening
        "daylight_night" -> R.drawable.wp_panel_daylight_night
        "wallpaper" -> R.drawable.wp_panel_wallpaper
        "midnight" -> R.drawable.wp_panel_midnight
        "bubblegum" -> R.drawable.wp_panel_bubblegum
        "matcha" -> R.drawable.wp_panel_matcha
        "sunset" -> R.drawable.wp_panel_sunset
        "chrome" -> R.drawable.wp_panel_chrome
        else -> R.drawable.wp_panel_daylight_afternoon
    }

    /**
     * The picked palette, as it should look now: Daylight becomes its phase;
     * Wallpaper on Android 12+ takes the system's wallpaper colours (global,
     * so Medha resolving them gives the launcher the same values).
     */
    private fun themeOf(context: Context, now: Long, offset: Long): WidgetLook.Theme {
        val picked = WidgetLook.theme(
            PreferenceManager.getDefaultSharedPreferences(context).getString(WidgetLook.THEME_KEY, null)
        )
        val t = WidgetLook.at(picked, now, offset)
        if (t.key != WidgetLook.WALLPAPER.key || Build.VERSION.SDK_INT < 31) return t
        return runCatching {
            fun c(id: Int) = context.getColor(id)
            t.copy(
                text = c(android.R.color.system_neutral1_900),
                sub = c(android.R.color.system_neutral2_700),
                accent = c(android.R.color.system_accent1_600)
            )
        }.getOrDefault(t)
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
        // declared time. The OPEN lane is counted, never drawn: for an app
        // that collects verbs it is "to review", for others it is "open".
        val agenda = BriefTriage.only(sections, BriefTriage.Lane.AGENDA)
        val open = BriefTriage.only(sections, BriefTriage.Lane.OPEN)
        val actors = BriefLife.beats(context).map { it.clientId }.toSet()
        val review = open.filter { it.clientId in actors }.sumOf { it.items.size }
        val openOther = open.filter { it.clientId !in actors }.sumOf { it.items.size }

        val live = BriefLife.liveness(context, now)
        val stale = live as? BriefLiveness.State.Stale
        val things = agenda.flatMap { s ->
            s.items.map { BriefStory.Thing(it.title, it.dueAt, it.kind, it.waitingOn, it.dueInferred) }
        }
        val story = BriefStory.story(
            things, now, offset,
            staleApp = stale?.let { nameOf(context, it.clientId) }, staleSince = stale?.since,
            heard = live !is BriefLiveness.State.Unknown || things.isNotEmpty(),
            review = review
        )
        val (headline, sub) = BriefWording.shown(context, story)
        val theme = themeOf(context, now, offset)

        // The pill is the next thing that is yours to do; rows continue the list.
        val face = BriefRender.face(agenda, now, offset, slots.size + 4)
        val pill = face.lines.firstOrNull { it.waitingOn == null }
        val rest = face.lines.filter { it !== pill }

        // The day line: the same rule as the headline (DayLine uses
        // BriefStory.groupOf), drawn once per widget width.
        val dayLayout = DayLine.layout(things, now, offset)
        val dayWords = DayLine.describe(dayLayout, BriefStory.clock(now, offset))
        val density = context.resources.displayMetrics.density
        val painter = DayLinePainter(theme.text, theme.sub, theme.accent, theme.hot, density,
            DayLinePainter.font(context), dayLabels)

        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)

        for (id in ids) {
            val v = RemoteViews(context.packageName, layout)
            // The background opens the full brief.
            v.setOnClickPendingIntent(R.id.widgetRoot, briefIntent(context, WidgetCodes.root(id), flags))
            v.setInt(R.id.widgetRoot, "setBackgroundResource", panelOf(theme))
            v.setTextColor(R.id.widgetBrand, theme.accent)
            v.setTextColor(R.id.widgetDate, theme.sub)
            v.setTextViewText(R.id.widgetHeadline, headline)
            v.setTextColor(R.id.widgetHeadline, if (story.hot) theme.hot else theme.text)
            v.setTextViewText(R.id.widgetSub, sub)
            v.setTextColor(R.id.widgetSub, theme.sub)

            // ---- the day line, sized to this widget (padding 30dp)
            runCatching {
                val wDp = mgr.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
                    .takeIf { it > 0 } ?: defaultWidthDp
                v.setImageViewBitmap(R.id.widgetDay, painter.bitmap(
                    ((wDp - 30) * density).toInt(), (DayLinePainter.heightDp(dayLabels) * density).toInt(), dayLayout))
                v.setContentDescription(R.id.widgetDay, dayWords)
            }

            // ---- the pill: the next thing, with Done
            val p = slots[0]
            if (pill == null) {
                v.setViewVisibility(p.row, View.GONE)
            } else {
                v.setViewVisibility(p.row, View.VISIBLE)
                p.bg?.let {
                    v.setInt(it, "setColorFilter", theme.card)
                    v.setInt(it, "setImageAlpha", theme.cardAlpha)
                }
                bindLine(context, v, p, id, 0, pill, now, offset, actors, theme, flags)
            }
            moreId?.let { m ->
                val more = (face.total - (if (pill != null) 1 else 0)).coerceAtLeast(0)
                v.setTextViewText(m, if (more > 0) "+$more" else "")
                v.setTextColor(m, theme.sub)
            }

            // ---- rows (4x4)
            slots.drop(1).forEachIndexed { i, slot ->
                val line = rest.getOrNull(i)
                if (line == null) {
                    v.setViewVisibility(slot.row, View.GONE)
                    return@forEachIndexed
                }
                v.setViewVisibility(slot.row, View.VISIBLE)
                bindLine(context, v, slot, id, i + 1, line, now, offset, actors, theme, flags)
            }

            // ---- footer: what is not on screen
            foldId?.let { fold ->
                val shown = (if (pill != null) 1 else 0) + minOf(rest.size, slots.size - 1)
                val parts = listOfNotNull(
                    (face.total - shown).takeIf { it > 0 }?.let { context.getString(R.string.widget_fold_more, it) },
                    review.takeIf { it > 0 }?.let { context.resources.getQuantityString(R.plurals.widget_fold_review, it, it) },
                    openOther.takeIf { it > 0 }?.let { context.resources.getQuantityString(R.plurals.widget_fold_open, it, it) }
                )
                v.setTextColor(fold, theme.sub)
                if (parts.isEmpty()) v.setViewVisibility(fold, View.GONE)
                else {
                    v.setViewVisibility(fold, View.VISIBLE)
                    v.setTextViewText(fold, parts.joinToString(" · "))
                }
            }
            mgr.updateAppWidget(id, v)
        }

        // Redraw when the words would change: each minute while the
        // headline counts minutes, and at Daylight's next phase.
        val minute = if (story.kind == BriefStory.Kind.NEXT_SOON) (now / 60_000L + 1) * 60_000L + 1_000L else null
        val phase = if (WidgetLook.theme(
                PreferenceManager.getDefaultSharedPreferences(context).getString(WidgetLook.THEME_KEY, null)
            ).key == WidgetLook.DAYLIGHT.key) WidgetLook.nextPhaseAt(now, offset) + 1_000L else null
        val soon = things.mapNotNull { it.dueAt }.filter { it - BriefStory.SOON_MS > now }.minOrNull()
            ?.let { it - BriefStory.SOON_MS }
        // The bead walks along the day line: move it every half hour. The
        // alarm is RTC, not a wakeup, so a sleeping phone is never woken for it.
        val bead = (now / BEAD_STEP_MS + 1) * BEAD_STEP_MS + 1_000L
        BriefWidgets.scheduleNextChange(context, sections, now, offset, listOfNotNull(minute, phase, soon, bead).minOrNull())
    }

    private companion object {
        const val BEAD_STEP_MS = 30 * 60_000L
    }

    /** Title, time and Done for one line, in the palette. */
    private fun bindLine(
        context: Context, v: RemoteViews, slot: Slot, id: Int, index: Int, line: BriefRender.Line,
        now: Long, offset: Long, actors: Set<String>, t: WidgetLook.Theme, flags: Int
    ) {
        val thing = BriefStory.Thing(line.title, line.dueAt, line.kind, line.waitingOn, line.dueInferred)
        val late = BriefStory.late(thing, now, offset)
        val mark = when {
            late -> context.getString(R.string.widget_mark_late)
            line.waitingOn != null -> context.getString(R.string.widget_mark_waiting)
            BriefStory.timed(thing, offset) && BriefPolicy.clockAt(line.dueAt, now, offset) != null ->
                BriefStory.clock(line.dueAt!!, offset)
            else -> line.mark
        }
        v.setTextViewText(slot.title, line.title)
        v.setTextColor(slot.title, t.text)
        v.setTextViewText(slot.mark, mark)
        v.setTextColor(slot.mark, if (late) t.hot else if (slot.bg != null) t.accent else t.sub)
        bindTap(context, v, slot.row, id, index, line, flags)
        bindDone(context, v, slot.done, id, index, line, actors, t, flags)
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
        line: BriefRender.Line, actors: Set<String>, t: WidgetLook.Theme, flags: Int
    ) {
        val itemId = line.id
        if (itemId == null || line.clientId !in actors) {
            v.setViewVisibility(view, View.GONE)
            return
        }
        v.setViewVisibility(view, View.VISIBLE)
        v.setInt(view, "setColorFilter", t.accent)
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

    private fun nameOf(context: Context, clientId: String): String = runCatching {
        com.adabala.medha.auth.ClientRegistry.get(context).unordered()
            .firstOrNull { it.id == clientId }?.name?.trim()?.ifBlank { null }
    }.getOrNull() ?: clientId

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
 * 4x2 — the default size: the headline, the sentence, and the next thing.
 *
 * Keeps the class name it had before the three-size split so that widgets
 * already placed on someone's home screen survive the upgrade and simply
 * redraw in the new design. Renaming it would have silently removed them.
 */
class MedhaWidgetProvider : BriefWidgetProvider() {
    override val layout = R.layout.widget_brief_4x2
    override val moreId: Int? = R.id.widgetMore
    override val slots = listOf(
        Slot(R.id.widgetRow1, R.id.widgetTitle1, R.id.widgetMark1, R.id.widgetDone1, bg = R.id.widgetRowBg1)
    )
}

/** 2x2 — the headline and the next thing. */
class MedhaWidget2x2Provider : BriefWidgetProvider() {
    override val layout = R.layout.widget_brief_2x2
    override val defaultWidthDp = 180
    override val slots = listOf(
        Slot(R.id.widgetRow1, R.id.widgetTitle1, R.id.widgetMark1, R.id.widgetDone1, bg = R.id.widgetRowBg1)
    )
}

/** 4x4 — the headline, the next thing, and what follows. */
class MedhaWidget4x4Provider : BriefWidgetProvider() {
    override val layout = R.layout.widget_brief_4x4
    override val foldId: Int? = R.id.widgetFold
    override val dayLabels = true
    override val slots = listOf(
        Slot(R.id.widgetRow1, R.id.widgetTitle1, R.id.widgetMark1, R.id.widgetDone1, bg = R.id.widgetRowBg1),
        Slot(R.id.widgetRow2, R.id.widgetTitle2, R.id.widgetMark2, R.id.widgetDone2),
        Slot(R.id.widgetRow3, R.id.widgetTitle3, R.id.widgetMark3, R.id.widgetDone3),
        Slot(R.id.widgetRow4, R.id.widgetTitle4, R.id.widgetMark4, R.id.widgetDone4),
        Slot(R.id.widgetRow5, R.id.widgetTitle5, R.id.widgetMark5, R.id.widgetDone5),
        Slot(R.id.widgetRow6, R.id.widgetTitle6, R.id.widgetMark6, R.id.widgetDone6)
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

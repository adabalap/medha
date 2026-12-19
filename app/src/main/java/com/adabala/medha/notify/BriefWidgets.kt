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

    /** Row slots in [layout]. Must equal the matching `BriefRender.ROWS_*`. */
    protected abstract val slots: List<Slot>

    /**
     * The footer view, or null for a size with no room for one.
     *
     * Null rather than "set it invisible": `R.id.widgetFold` does not exist
     * in the 2x2 layout, and a RemoteViews action naming a view the layout
     * does not contain is an error at update time, not a no-op.
     */
    protected open val foldId: Int? = R.id.widgetFold

    /** The ring's drawn size; matches widgetOrbit in this size's layout. */
    protected abstract val orbitDp: Int

    /** Generated per theme by tools/gen_widget_layouts.py. */
    private fun panelOf(t: WidgetLook.Theme): Int = when (t.key) {
        "bubblegum" -> R.drawable.wp_panel_bubblegum
        "matcha" -> R.drawable.wp_panel_matcha
        "sunset" -> R.drawable.wp_panel_sunset
        "chrome" -> R.drawable.wp_panel_chrome
        else -> R.drawable.wp_panel_midnight
    }

    protected class Slot(
        val row: Int,
        val bg: Int,
        val tile: Int,
        val icon: Int,
        val title: Int,
        val text: Int,
        val pill: Int,
        val mark: Int
    )

    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) =
        draw(context, mgr, ids)

    /**
     * Answers the clock tick, and hands everything else to AppWidgetProvider.
     *
     * AppWidgetProvider.onReceive is a dispatcher that turns known widget
     * broadcasts into onUpdate/onDeleted/onEnabled and drops the rest, so an
     * action it does not know is silently discarded unless it is caught
     * first. super.onReceive still runs for every other action, which is
     * what keeps onUpdate working.
     *
     * The tick redraws through [BriefWidgets.refresh] rather than this
     * instance: the alarm is addressed to one provider, but all three sizes
     * went stale together and all three have to come back.
     */
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == BriefWidgets.ACTION_TICK) {
            BriefWidgets.refresh(context)
            return
        }
        super.onReceive(context, intent)
    }

    private fun draw(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        if (ids.isEmpty()) return

        // Read and decide once for all instances of this size: two widgets
        // placed should not pay two deserialisations.
        val raw = context
            .getSharedPreferences(NotificationHub.WIDGET_PREFS, Context.MODE_PRIVATE)
            .getString(NotificationHub.WIDGET_KEY, null)

        val now = System.currentTimeMillis()
        // Dismissals are applied HERE as well as in NotificationHub.brief().
        // This path deliberately does not go through the hub -- a widget
        // redraw should not construct one -- so the filter has to be applied
        // on both reads or a dismissal would work on the screen and not on
        // the home screen, which is the surface it was performed from.
        val sections = BriefVerbs.apply(
            BriefDismiss.apply(
                if (raw == null) emptyList() else BriefJson.parse(raw, now),
                NotificationHub.dismissals(context),
                now
            ),
            // Taps waiting for their owner hide (or promote) the item now.
            BriefLife.pending(context, now),
            now
        )
        // Read per render, not cached: the offset changes under DST and when
        // the phone crosses a timezone, and a brief that bands "today"
        // against last month's offset is wrong in exactly the hours that
        // matter most.
        val offset = BriefPolicy.deviceOffset(now)

        // The widget carries the AGENDA only: things with a time, in time
        // order. Undated items are real and are kept in full on the brief
        // screen; what they are not is something a two-second glance at a
        // home screen has to carry. See BriefTriage for the rule.
        val agenda = BriefTriage.only(sections, BriefTriage.Lane.AGENDA)
        val openCount = BriefTriage.count(sections, BriefTriage.Lane.OPEN)
        val face = BriefRender.face(agenda, now, offset, slots.size)
        // Read per render, like the offset: a preference changed while the
        // widget sits on the home screen has to reach it on the next redraw,
        // and there is no instance of this class for a cache to live on.
        // Mission control (v0.26.0): one ring for every instance of this
        // size, drawn once. It counts the whole agenda, not the rows that fit.
        // Read per render, like the offset: a theme picked in Settings
        // reaches every placed widget on its next redraw.
        val theme = WidgetLook.theme(
            PreferenceManager.getDefaultSharedPreferences(context).getString(WidgetLook.THEME_KEY, null)
        )
        val orbit = OrbitGeometry.layout(WidgetLook.ringDues(agenda), now, offset)
        // One hero for every instance of this size, drawn once.
        val hero = WidgetOrbit.render(context, orbit, orbitDp, theme)
        val (vibe, vibeN) = WidgetLook.vibe(orbit.leftToday, orbit.overdue, orbit.later + openCount)
        val vibeText = when (vibe) {
            WidgetLook.Vibe.OVERDUE -> context.getString(R.string.vibe_overdue, vibeN)
            WidgetLook.Vibe.TODAY -> context.getString(R.string.vibe_today, vibeN)
            WidgetLook.Vibe.CLEAR_LATER -> context.getString(R.string.vibe_clear_later, vibeN)
            WidgetLook.Vibe.EMPTY -> context.getString(R.string.vibe_empty)
        }

        for (id in ids) {
            val v = RemoteViews(context.packageName, layout)

            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
            // Opens the full brief rather than MainActivity: even the 4x4
            // shows a subset, so "tap for the rest" is the point of the
            // gesture.
            v.setOnClickPendingIntent(
                R.id.widgetRoot, briefIntent(context, WidgetCodes.root(id), flags)
            )

            v.setImageViewBitmap(R.id.widgetOrbit, hero)
            v.setInt(R.id.widgetRoot, "setBackgroundResource", panelOf(theme))
            v.setTextColor(R.id.widgetBrand, theme.accent)
            v.setTextColor(R.id.widgetDate, theme.sub)
            v.setTextViewText(R.id.widgetVibe, vibeText)
            v.setTextColor(R.id.widgetVibe, if (vibe == WidgetLook.Vibe.OVERDUE && !theme.dark) theme.hot else theme.text)
            v.setTextColor(R.id.widgetEmpty, theme.sub)
            foldId?.let { v.setTextColor(it, theme.sub) }

            if (face.isEmpty) {
                // "Nothing in the brief" is a lie when seventeen open items
                // are sitting behind the tap. An empty AGENDA means the day
                // is clear, which is worth saying as its own thing, and the
                // open count is what tells the reader there is more here.
                v.setTextViewText(
                    R.id.widgetEmpty,
                    if (openCount > 0) {
                        context.resources.getQuantityString(
                            R.plurals.widget_clear_with_open, openCount, openCount
                        )
                    } else {
                        context.getString(R.string.widget_empty)
                    }
                )
                v.setViewVisibility(R.id.widgetEmpty, View.VISIBLE)
                slots.forEach { v.setViewVisibility(it.row, View.GONE) }
                foldId?.let { v.setViewVisibility(it, View.GONE) }
            } else {
                v.setViewVisibility(R.id.widgetEmpty, View.GONE)

                slots.forEachIndexed { i, slot ->
                    val line = face.lines.getOrNull(i)
                    if (line == null) {
                        v.setViewVisibility(slot.row, View.GONE)
                    } else {
                        v.setViewVisibility(slot.row, View.VISIBLE)
                        v.setTextViewText(slot.title, line.title)
                        v.setTextViewText(slot.text, line.text)
                        v.setTextViewText(
                            slot.mark,
                            // Countdown first, attribution second, and
                            // attribution only when a second app is writing:
                            // with one writer the client id on every line is
                            // noise the user already knows.
                            if (face.contributors > 1) "${line.mark} · ${line.clientId}"
                            else line.mark
                        )
                        // Resolved colours are safe here: a theme is a fixed
                        // palette with no light/dark variant. See WidgetLook.
                        v.setInt(slot.bg, "setColorFilter", theme.bubble)
                        v.setInt(slot.bg, "setImageAlpha", theme.bubbleAlpha)
                        v.setInt(slot.tile, "setColorFilter", WidgetLook.kindColor(WidgetLook.kind(line.kind)))
                        v.setImageViewResource(slot.icon, BriefIcons.icon(line.kind))
                        v.setInt(slot.icon, "setColorFilter", WidgetLook.ON_STICKER)
                        v.setTextColor(slot.title, theme.text)
                        v.setTextColor(slot.text, theme.sub)
                        val hot = line.band == BriefPolicy.Band.OVERDUE
                        v.setInt(slot.pill, "setColorFilter", if (hot) theme.hot else theme.accent)
                        v.setInt(slot.pill, "setImageAlpha", WidgetLook.chipAlpha(line.band))
                        v.setTextColor(
                            slot.mark,
                            when { hot -> theme.onHot; theme.dark -> theme.text; else -> theme.accent }
                        )

                        // The row opens the thing the row is ABOUT.
                        //
                        // Every line already carried a link and the widget
                        // threw it away, so one bank row read "Payment link
                        // in the message. Tap to open it" and tapping it
                        // opened Medha's list instead. The text on the
                        // screen was making a promise the widget did not
                        // keep.
                        //
                        // EVERY row gets an intent, including rows with no
                        // link: a child's click handler SHADOWS the root's,
                        // so a row left unset is not "falls through to the
                        // brief", it is dead. Those fall back explicitly.
                        //
                        // Re-validated here even though PUT /brief and
                        // BriefJson.parse both filter to http(s) already.
                        // This is the only one of the three that hands a
                        // client-supplied string to the launcher to resolve,
                        // and it costs a prefix check.
                        val link = BriefJson.safeLinkOrNull(line.link)
                        v.setOnClickPendingIntent(
                            slot.row,
                            if (link != null) {
                                PendingIntent.getActivity(
                                    context, WidgetCodes.of(id, i),
                                    Intent(Intent.ACTION_VIEW, Uri.parse(link))
                                        .addCategory(Intent.CATEGORY_BROWSABLE)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    flags
                                )
                            } else {
                                briefIntent(context, WidgetCodes.of(id, i), flags)
                            }
                        )
                    }
                }

                foldId?.let { fold ->
                    val claim = face.fold
                    if (claim == null) {
                        v.setViewVisibility(fold, View.GONE)
                    } else {
                        v.setViewVisibility(fold, View.VISIBLE)
                        v.setTextViewText(fold, foldText(context, claim))
                    }
                }
            }
            mgr.updateAppWidget(id, v)
        }

        // Having drawn for this instant, arrange to draw again at the next
        // one that looks different. See BriefClock: with updatePeriodMillis
        // at 0 and no alarm, the widget's urgency was whatever the last
        // posting app left behind, hours or days ago.
        BriefWidgets.scheduleNextChange(context, sections, now, offset)
    }

    /** Opens the full brief, the gesture the header and empty rows keep. */
    private fun briefIntent(context: Context, code: Int, flags: Int): PendingIntent =
        PendingIntent.getActivity(
            context, code,
            Intent(context, BriefActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            flags
        )

    private fun foldText(context: Context, fold: BriefRender.Fold): String = when (fold) {
        is BriefRender.Fold.Overdue ->
            context.getString(R.string.widget_fold_overdue, fold.more, fold.overdue)
        is BriefRender.Fold.Soon ->
            context.getString(R.string.widget_fold_soon, fold.more, fold.soon)
        is BriefRender.Fold.Clear ->
            context.getString(R.string.widget_fold_clear, fold.more)
    }

}

/**
 * 4x2 — the default size.
 *
 * Keeps the class name it had before the three-size split so that widgets
 * already placed on someone's home screen survive the upgrade and simply
 * redraw in the new design. Renaming it would have silently removed them.
 */
class MedhaWidgetProvider : BriefWidgetProvider() {
    override val layout = R.layout.widget_brief_4x2
    override val orbitDp = 104
    override val slots = listOf(
        Slot(R.id.widgetRow1, R.id.widgetRowBg1, R.id.widgetTile1, R.id.widgetIcon1,
            R.id.widgetTitle1, R.id.widgetText1, R.id.widgetPill1, R.id.widgetMark1),
        Slot(R.id.widgetRow2, R.id.widgetRowBg2, R.id.widgetTile2, R.id.widgetIcon2,
            R.id.widgetTitle2, R.id.widgetText2, R.id.widgetPill2, R.id.widgetMark2),
        Slot(R.id.widgetRow3, R.id.widgetRowBg3, R.id.widgetTile3, R.id.widgetIcon3,
            R.id.widgetTitle3, R.id.widgetText3, R.id.widgetPill3, R.id.widgetMark3)
    )
}

/** 2x2 — the next thing, and nothing else. No footer: there is no room. */
class MedhaWidget2x2Provider : BriefWidgetProvider() {
    override val layout = R.layout.widget_brief_2x2
    override val orbitDp = 64
    override val foldId: Int? = null
    override val slots = listOf(
        Slot(R.id.widgetRow1, R.id.widgetRowBg1, R.id.widgetTile1, R.id.widgetIcon1,
            R.id.widgetTitle1, R.id.widgetText1, R.id.widgetPill1, R.id.widgetMark1)
    )
}

/** 4x4 — the horizon. */
class MedhaWidget4x4Provider : BriefWidgetProvider() {
    override val layout = R.layout.widget_brief_4x4
    override val orbitDp = 116
    // Count comes from BriefRender, not a literal: the layout, the
    // capacity and this list are three statements of one number, and
    // check_widget_wiring.py compares all three.
    override val slots = (1..BriefRender.ROWS_4X4).map { n ->
        Slot(
            ROW_IDS[n - 1], BG_IDS[n - 1], TILE_IDS[n - 1], ICON_IDS[n - 1],
            TITLE_IDS[n - 1], TEXT_IDS[n - 1], PILL_IDS[n - 1], MARK_IDS[n - 1]
        )
    }

    private companion object {
        // Listed rather than resolved by name: R.id lookup by string needs
        // Resources.getIdentifier, which R8 cannot see through and which
        // fails silently in a minified release build.
        val ROW_IDS = intArrayOf(
            R.id.widgetRow1, R.id.widgetRow2, R.id.widgetRow3, R.id.widgetRow4,
            R.id.widgetRow5, R.id.widgetRow6, R.id.widgetRow7
        )
        val BG_IDS = intArrayOf(
            R.id.widgetRowBg1, R.id.widgetRowBg2, R.id.widgetRowBg3, R.id.widgetRowBg4,
            R.id.widgetRowBg5, R.id.widgetRowBg6, R.id.widgetRowBg7
        )
        val TILE_IDS = intArrayOf(
            R.id.widgetTile1, R.id.widgetTile2, R.id.widgetTile3, R.id.widgetTile4,
            R.id.widgetTile5, R.id.widgetTile6, R.id.widgetTile7
        )
        val PILL_IDS = intArrayOf(
            R.id.widgetPill1, R.id.widgetPill2, R.id.widgetPill3, R.id.widgetPill4,
            R.id.widgetPill5, R.id.widgetPill6, R.id.widgetPill7
        )
        val ICON_IDS = intArrayOf(
            R.id.widgetIcon1, R.id.widgetIcon2, R.id.widgetIcon3, R.id.widgetIcon4,
            R.id.widgetIcon5, R.id.widgetIcon6, R.id.widgetIcon7
        )
        val TITLE_IDS = intArrayOf(
            R.id.widgetTitle1, R.id.widgetTitle2, R.id.widgetTitle3, R.id.widgetTitle4,
            R.id.widgetTitle5, R.id.widgetTitle6, R.id.widgetTitle7
        )
        val TEXT_IDS = intArrayOf(
            R.id.widgetText1, R.id.widgetText2, R.id.widgetText3, R.id.widgetText4,
            R.id.widgetText5, R.id.widgetText6, R.id.widgetText7
        )
        val MARK_IDS = intArrayOf(
            R.id.widgetMark1, R.id.widgetMark2, R.id.widgetMark3, R.id.widgetMark4,
            R.id.widgetMark5, R.id.widgetMark6, R.id.widgetMark7
        )
    }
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
        offsetMs: Long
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
            val at = BriefClock.nextChangeAt(sections, now, offsetMs)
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

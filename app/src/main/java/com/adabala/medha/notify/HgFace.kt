package com.adabala.medha.notify

/**
 * The geometry and words of the Hg widget (v0.31.0), with no Android in it.
 *
 * The widget is one picture Medha draws (ui/HgPainter) with invisible tap
 * targets laid over it (layouts from tools/gen_widget_layouts.py). Both take
 * their numbers from here, so a Done target always sits on its drawn tick.
 * tools/tests/HgFaceTest.kt checks the boxes, the order of rows and every
 * label.
 *
 * Layout, after the weather widget the brief sits next to on the home screen:
 * the left column is the almanac (the Hg thermometer, పాదరసం Hg, the day's
 * name, a big count, the festival or tithi); the right column is the list.
 */
object HgFace {

    enum class Size(val maxRows: Int) { S2X2(1), S4X2(3), S4X4(7) }

    /** All in dp. */
    const val LEFT_W = 176f
    const val ROW_TOP = 10f
    const val ROW_H = 46f
    const val END_PAD = 6f
    const val CHECK = 40f
    const val SMALL_LEFT = 46f
    const val BOTTOM_PAD = 8f
    /** Space kept under the rows for "+3 more in the brief". */
    const val MORE_H = 18f

    data class Box(val x: Float, val y: Float, val w: Float, val h: Float) {
        val cx get() = x + w / 2
        val cy get() = y + h / 2
    }

    /** How many rows this widget can show at this height (never more than the overlay has). */
    fun rowsThatFit(size: Size, hDp: Float): Int = when (size) {
        Size.S2X2 -> 1
        else -> ((hDp - ROW_TOP - MORE_H) / ROW_H).toInt().coerceIn(1, size.maxRows)
    }

    /** The row boxes, in drawing order. */
    fun rows(size: Size, wDp: Float, hDp: Float): List<Box> = when (size) {
        Size.S2X2 -> listOf(Box(SMALL_LEFT, hDp - BOTTOM_PAD - ROW_H, wDp - SMALL_LEFT - END_PAD, ROW_H))
        else -> (0 until rowsThatFit(size, hDp)).map { i ->
            Box(LEFT_W, ROW_TOP + i * ROW_H, wDp - LEFT_W - END_PAD, ROW_H)
        }
    }

    /** The Done target (and the drawn tick) at the end of a row. */
    fun check(row: Box): Box = Box(row.x + row.w - CHECK, row.y + (row.h - CHECK) / 2, CHECK, CHECK)

    // ---------------------------------------------------------------- the thermometer

    /** 5 AM sits in the bulb, 11 PM at the top of the tube. */
    const val SCALE_FROM_MIN = 5 * 60
    const val SCALE_SPAN_MIN = 18 * 60

    fun level(minuteOfDay: Int): Float =
        ((minuteOfDay - SCALE_FROM_MIN).toFloat() / SCALE_SPAN_MIN).coerceIn(0f, 1f)

    fun minuteOfDay(instant: Long, off: Long): Int = (Math.floorMod(instant + off, 86_400_000L) / 60_000L).toInt()

    data class Mark(val level: Float, val past: Boolean)

    /** Timed things today: still ahead (filled) and already over (hollow). */
    fun marks(things: List<BriefStory.Thing>, now: Long, off: Long): List<Mark> = things.mapNotNull { t ->
        val due = t.dueAt ?: return@mapNotNull null
        if (t.dueInferred || t.waitingOn != null || !BriefStory.timed(t, off)) return@mapNotNull null
        if (BriefStory.day(due, off) != BriefStory.day(now, off)) return@mapNotNull null
        Mark(level(minuteOfDay(due, off)), due < now)
    }

    /** The mercury runs warm when anything is late. */
    fun fever(things: List<BriefStory.Thing>, now: Long, off: Long): Boolean = things.any { BriefStory.late(it, now, off) }

    // ---------------------------------------------------------------- order and words

    private fun rank(g: BriefStory.Group) = when (g) {
        BriefStory.Group.NOW -> 0
        BriefStory.Group.TODAY -> 1
        BriefStory.Group.WEEK -> 2
        BriefStory.Group.LATER -> 3
        BriefStory.Group.ANYTIME -> 4
        BriefStory.Group.WAITING -> 5
        BriefStory.Group.PAST -> 6
        else -> 7
    }

    /**
     * Indices of [things] in the order the list shows them: late, today (timed
     * ones by time, then untimed), this week, later, whenever, waiting on
     * someone, and meetings already over last.
     */
    fun order(things: List<BriefStory.Thing>, now: Long, off: Long): List<Int> =
        things.indices.sortedWith(compareBy<Int>(
            { rank(BriefStory.groupOf(things[it], now, off)) },
            { if (BriefStory.timed(things[it], off)) 0 else 1 },
            { things[it].dueAt ?: Long.MAX_VALUE }
        ))

    data class When(val text: String, val hot: Boolean)

    /** What a row's small label says: when, in words a person uses. */
    fun whenOf(t: BriefStory.Thing, since: Long?, now: Long, off: Long): When {
        if (t.waitingOn != null) return When("waiting on ${t.waitingOn}", false)
        val due = t.dueAt
        if (BriefStory.late(t, now, off)) {
            val days = BriefStory.day(now, off) - BriefStory.day(due!!, off)
            return When(when {
                days <= 0L -> "late · ${BriefStory.clock(due, off)}"
                days == 1L -> "late · yesterday"
                else -> "late · ${days}d"
            }, true)
        }
        if (BriefStory.passed(t, now)) return When("earlier · ${BriefStory.clock(due!!, off)}", false)
        if (due == null || t.dueInferred) {
            return When(since?.let { "since ${dayMonth(it, off)}" } ?: "any time", false)
        }
        val d = BriefStory.day(due, off) - BriefStory.day(now, off)
        return When(when {
            d == 0L && BriefStory.timed(t, off) -> BriefStory.clock(due, off)
            d == 0L -> "today"
            d == 1L -> if (BriefStory.timed(t, off)) "tomorrow ${BriefStory.clock(due, off)}" else "tomorrow"
            d < 7L -> WEEKDAYS[Math.floorMod(BriefStory.day(due, off) + 4, 7L).toInt()]
            else -> dayMonth(due, off)
        }, false)
    }

    /** The big number: things for today, else what is open, else zero. */
    /** From this minute of the day the widget looks at tomorrow (v0.32.0). */
    const val NIGHT_FROM = 21 * 60

    fun count(things: List<BriefStory.Thing>, now: Long, off: Long): Pair<Int, String> {
        val groups = things.map { BriefStory.groupOf(it, now, off) }
        // After 9 PM, "6 things open" helps no one: count what tomorrow holds,
        // unless something is still late tonight (that comes first).
        if (minuteOfDay(now, off) >= NIGHT_FROM && groups.none { it == BriefStory.Group.NOW }) {
            val today = Math.floorDiv(now + off, 86_400_000L)
            val tomorrow = things.count { it.waitingOn == null && it.dueAt != null && !it.dueInferred &&
                Math.floorDiv(it.dueAt + off, 86_400_000L) == today + 1 }
            if (tomorrow > 0) return tomorrow to "tomorrow"
        }
        val today = groups.count { it == BriefStory.Group.NOW || it == BriefStory.Group.TODAY }
        if (today > 0) return today to "today"
        val open = groups.count { it != BriefStory.Group.PAST && it != BriefStory.Group.WAITING }
        return if (open > 0) open to "open" else 0 to "clear"
    }

    private val WEEKDAYS = arrayOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
    private val MONTHS = arrayOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    /** "25 Nov", from the civil date of [instant] in the zone. */
    /**
     * The count's words on the widget, two short lines beside the number,
     * saying what is counted (v0.31.2; "2 today" was vague): "2 things today",
     * "1 thing today", "3 things open" when nothing is due today but things are
     * waiting on you, "0 things today" when the day is clear.
     */
    fun countWords(count: Int, kind: String): Pair<String, String> =
        (if (count == 1) "thing" else "things") to (when (kind) { "open" -> "open"; "tomorrow" -> "tomorrow"; else -> "today" })

    /**
     * The festival line: today's festival; or, from [EVE_FROM] the evening
     * before, "రేపు <tomorrow's>" so it is not a surprise in the morning.
     */
    const val EVE_FROM = 18 * 60
    fun festivalLine(todayTe: String?, tomorrowTe: String?, minute: Int): String? =
        todayTe ?: if (tomorrowTe != null && minute >= EVE_FROM) "రేపు $tomorrowTe" else null

    /**
     * What the mark at the end of a widget row is, by the item's kind. The
     * icon says what the thing IS; only things you can finish look like
     * something to tick (v0.32.0: a ✔ on every row read as "already done").
     */
    enum class Glyph(val completes: Boolean) {
        TASK(true), BILL(true), DATE(true),
        EVENT(false), WAITING(false), NUDGE(false), ALERT(false), NOTE(false)
    }

    /**
     * [doable]: the item has an id and its app collects verbs, so Done can be
     * sent. Without that nothing completes from the widget, whatever the kind.
     */
    fun glyph(kind: String?, waitingOn: String?, doable: Boolean): Glyph = when {
        waitingOn != null -> Glyph.WAITING
        kind == "nudge" -> Glyph.NUDGE
        kind == "event" -> Glyph.EVENT
        kind == "alert" -> Glyph.ALERT
        kind == "bill" -> Glyph.BILL
        kind == "date" -> Glyph.DATE
        doable -> Glyph.TASK
        else -> Glyph.NOTE
    }

    /** Whether tapping the row's mark completes it (otherwise the mark opens the item, like the row). */
    fun completes(g: Glyph, doable: Boolean): Boolean = doable && g.completes

    /** About today steps a day at a time, this far back and ahead. */
    const val ABOUT_BACK = 30
    const val ABOUT_AHEAD = 365
    fun aboutStep(at: Int, by: Int): Int = (at + by).coerceIn(-ABOUT_BACK, ABOUT_AHEAD)

    fun dayMonth(instant: Long, off: Long): String {
        val days = Math.floorDiv(instant + off, 86_400_000L)
        // Civil-from-days (Howard Hinnant), so this stays free of java.time for the JVM tests' sake.
        val z = days + 719468
        val era = Math.floorDiv(z, 146097L)
        val doe = z - era * 146097
        val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = if (mp < 10) mp + 3 else mp - 9
        return "$d ${MONTHS[(m - 1).toInt()]}"
    }
}

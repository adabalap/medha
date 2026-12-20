package com.adabala.medha.notify

/**
 * The day line: today as a thread from midnight to midnight, with a bead for
 * "now" (v0.30.0, replacing the orbit ring).
 *
 * WHY a line and not the ring: the ring needed explaining (an arc, a slash,
 * dots inside and outside), and it sorted items by its own rule -- a bill
 * due "today" arrives as midnight, so at 2 AM the ring called it overdue
 * while its row said "today". The line reads left to right like a day, and
 * it sorts every item with [BriefStory.groupOf], the rule the headline, the
 * brief's groups and the widget rows use. It cannot disagree with them.
 *
 * What it shows:
 *  - how much of today has gone (the lived part of the thread, up to now);
 *  - each timed item still due today, as a bead at its time;
 *  - [late]: a pool at the left end, in the hot colour, with the count;
 *  - [rest]: today's untimed items, as a count at the right end.
 * Undated items ("whenever you have a minute") and items waiting on
 * someone else are not today's, so the line does not draw them.
 *
 * Pure Kotlin: tools/tests/DayLineTest.kt runs against this file with
 * BriefStory.kt. Since v0.31.0 nothing draws it: it stays as the agreement
 * check between the headline and the groups (DayLineTest), while HgFace places
 * the thermometer's marks.
 */
object DayLine {
    const val DAY_MIN = 24 * 60
    /** Beads closer than this (fraction of the day, ~20 min) are nudged apart. */
    const val MIN_GAP = 0.014f

    data class Bead(val index: Int, val at: Float, val kind: String?)

    data class Layout(
        /** Where now is, 0 at midnight to 1 at the next midnight. */
        val now: Float,
        /** Timed items still due today, in time order. */
        val beads: List<Bead>,
        /** Overdue: the pool at the left end. */
        val late: Int,
        /** Due today with no time: the count at the right end. */
        val rest: Int
    )

    private const val MIN = 60_000L

    /** 0..1 through the local day. */
    fun fractionOf(instant: Long, off: Long): Float =
        Math.floorMod(instant + off, DAY_MIN * MIN) / MIN / DAY_MIN.toFloat()

    fun layout(things: List<BriefStory.Thing>, now: Long, off: Long): Layout {
        var late = 0
        var rest = 0
        val raw = ArrayList<Bead>()
        things.forEachIndexed { i, t ->
            when (BriefStory.groupOf(t, now, off)) {
                BriefStory.Group.NOW -> late++
                BriefStory.Group.TODAY ->
                    if (BriefStory.timed(t, off)) raw += Bead(i, fractionOf(t.dueAt!!, off), t.kind) else rest++
                else -> Unit
            }
        }
        return Layout(fractionOf(now, off), spread(raw), late, rest)
    }

    /** Keep two beads at 9:00 two beads, in time order, and never past the end. */
    fun spread(beads: List<Bead>): List<Bead> {
        val sorted = beads.sortedWith(compareBy({ it.at }, { it.index }))
        var last = Float.NEGATIVE_INFINITY
        val out = sorted.map { b ->
            val a = maxOf(b.at, last + MIN_GAP)
            last = a
            b.copy(at = a)
        }
        // Pushed past midnight: slide the run back so the last one sits at the end.
        val over = (out.lastOrNull()?.at ?: 0f) - 1f
        return if (over > 0f) out.map { it.copy(at = it.at - over) } else out
    }

    /** For screen readers: what the picture says. */
    fun describe(l: Layout, nowLabel: String): String = buildList {
        add("Today, now $nowLabel")
        if (l.late > 0) add("${l.late} overdue")
        if (l.beads.isNotEmpty()) add("${l.beads.size} more at set times")
        if (l.rest > 0) add("${l.rest} more today with no set time")
    }.joinToString(". ") + "."
}

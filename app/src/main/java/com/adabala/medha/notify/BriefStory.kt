package com.adabala.medha.notify

import kotlin.math.ceil

/**
 * The brief told as a sentence: a headline that sums up the moment and one
 * sentence of what comes next, plus the lead sentence for each group on the
 * brief screen.
 *
 * WHY: a list of rows makes you read every row to learn one thing -- "do I
 * have to do anything now?". The headline answers that in one glance ("Free
 * until 4 PM", "Dentist in 25 min", "1 bill is overdue") and the sentence
 * says what follows. Every word comes from the items themselves by fixed
 * rules, so it is instant, offline and never wrong; Medha's model may later
 * rephrase it (BriefWording), but only keeping every fact.
 *
 * English on purpose: the titles inside are the person's own words, in any
 * language; the frame around them is short and fixed.
 *
 * Pure Kotlin; tools/tests/BriefStoryTest.kt.
 */
object BriefStory {

    enum class Kind {
        /** The app feeding the brief has gone quiet. */
        STALE,
        /** Something is late. */
        OVERDUE,
        /** A timed item within the hour: the headline counts minutes. */
        NEXT_SOON,
        /** The next timed item is later today: say how long you are free. */
        FREE_UNTIL,
        /** Things for today with no time on them. */
        TODO,
        /** Nothing today; something tomorrow. */
        TOMORROW,
        /** Nothing at all, and the app recently confirmed it. */
        CLEAR,
        /** Never heard from any app. */
        EMPTY
    }

    data class Story(val kind: Kind, val headline: String, val sub: String) {
        /** Overdue and stale are the only headlines drawn in the hot colour. */
        val hot: Boolean get() = kind == Kind.STALE || kind == Kind.OVERDUE
        /** Minutes change every minute: the model never rewords those. */
        val rewordable: Boolean get() = kind in setOf(Kind.OVERDUE, Kind.FREE_UNTIL, Kind.TODO, Kind.TOMORROW, Kind.CLEAR)
    }

    /** What the story needs to know about one item. */
    data class Thing(
        val title: String,
        val dueAt: Long?,
        val kind: String?,
        val waitingOn: String? = null,
        /** A guessed date is never stated as a commitment. */
        val dueInferred: Boolean = false
    )

    const val SOON_MS = 60 * 60_000L
    private const val MIN = 60_000L
    private const val DAY = 24 * 60 * MIN

    fun day(t: Long, off: Long) = Math.floorDiv(t + off, DAY)
    private fun minuteOfDay(t: Long, off: Long) = Math.floorMod(t + off, DAY) / MIN

    /** Has a time of day, not just a date (local midnight means "all day"). */
    fun timed(t: Thing, off: Long): Boolean = t.dueAt != null && !t.dueInferred && minuteOfDay(t.dueAt, off) != 0L

    /** "4 PM", "4:30 PM", "12 PM". */
    fun clock(t: Long, off: Long): String {
        val m = minuteOfDay(t, off)
        val h24 = (m / 60).toInt()
        val mm = (m % 60).toInt()
        val h = if (h24 % 12 == 0) 12 else h24 % 12
        val ap = if (h24 < 12) "AM" else "PM"
        return if (mm == 0) "$h $ap" else "$h:${mm.toString().padStart(2, '0')} $ap"
    }

    /** Late: from an earlier day, or a timed item today whose time has passed. */
    fun late(t: Thing, now: Long, off: Long): Boolean {
        val due = t.dueAt ?: return false
        if (t.dueInferred) return false
        // A meeting whose time has gone is past, not late (v0.31.0): at 9:30 PM
        // the brief said "3 things are late" for a standup and a dentist that
        // were simply over. Only things you still owe -- bills, tasks -- run late.
        if (passed(t, now)) return false
        val d = day(due, off) - day(now, off)
        return d < 0 || (d == 0L && timed(t, off) && due < now)
    }

    private fun wasDue(t: Thing, now: Long, off: Long): String {
        val d = day(now, off) - day(t.dueAt!!, off)
        return when {
            d <= 0L -> "at ${clock(t.dueAt, off)}"
            d == 1L -> "yesterday"
            else -> "$d days ago"
        }
    }

    /** A title short enough for a headline: whole words, at most [max] chars. */
    fun short(title: String, max: Int = 22): String {
        val clean = title.substringBefore(" · ").trim()
        if (clean.length <= max) return clean
        val cut = clean.take(max + 1).substringBeforeLast(' ').trim()
        return if (cut.length >= 6) cut else clean.take(max).trim()
    }

    /**
     * One item for today, by name: "Tpplay ₹500 due today", "Call Ravi today".
     * Names it rather than counting it, because "1 thing for today" makes you
     * open the brief to learn which. Falls back to the count when the title
     * will not fit a headline.
     */
    fun named(t: Thing, max: Int = 34): String {
        val base = t.title.replace(" · ", " ").trim()
        val tail = if (t.kind == "bill") " due today" else " today"
        if (base.length + tail.length <= max) return base + tail
        val cut = short(base, max - tail.length)
        return if (cut.length >= 6) cut + tail else "1 thing for today"
    }

    private fun plural(n: Int, one: String, many: String) = if (n == 1) "1 $one" else "$n $many"

    private fun joinAnd(parts: List<String>): String = when (parts.size) {
        0 -> ""
        1 -> parts[0]
        else -> parts.dropLast(1).joinToString(", ") + " and " + parts.last()
    }

    private fun at(t: Thing, off: Long) = if (timed(t, off)) "${short(t.title, 30)} at ${clock(t.dueAt!!, off)}" else short(t.title, 30)

    private fun partOfDay(now: Long, off: Long): String = when (minuteOfDay(now, off) / 60) {
        in 5..11 -> "morning"
        in 12..16 -> "afternoon"
        in 17..20 -> "evening"
        else -> "night"
    }

    /**
     * The headline and sentence for this moment. [things] in brief order;
     * items waiting on someone else are not yours to do and never lead.
     */
    fun story(
        things: List<Thing>,
        now: Long,
        off: Long,
        staleApp: String? = null,
        staleSince: Long? = null,
        heard: Boolean,
        review: Int = 0
    ): Story {
        if (staleApp != null && staleSince != null) {
            return Story(Kind.STALE, "Not up to date",
                "No update from $staleApp since ${clock(staleSince, off)}. What you see may be out of date.")
        }
        val mine = things.filter { it.waitingOn == null }
        val today = day(now, off)
        // ONE rule for every surface: groupOf. The headline, the day line,
        // the brief's groups and the widget rows all sort an item the same
        // way, so no two of them can disagree about it (v0.30.0: the ring
        // called a bill due today "overdue" at 2 AM while its row said
        // "today", and the headline counted an undated nudge "for today").
        val byGroup = mine.groupBy { groupOf(it, now, off) }
        val lateOnes = byGroup[Group.NOW].orEmpty()
        val todayAll = byGroup[Group.TODAY].orEmpty()
        val upcomingTimed = todayAll.filter { timed(it, off) }.sortedBy { it.dueAt }
        val todayUntimed = todayAll.filter { !timed(it, off) }
        val anytime = byGroup[Group.ANYTIME].orEmpty()

        if (lateOnes.isNotEmpty()) {
            val n = lateOnes.size
            val bills = lateOnes.all { it.kind == "bill" }
            val head = if (bills) (if (n == 1) "1 bill is overdue" else "$n bills are overdue")
            else (if (n == 1) "1 thing is overdue" else "$n things are overdue")
            val first = lateOnes.first()
            val next = upcomingTimed.firstOrNull()
            val then = when {
                next != null -> " Next: ${at(next, off)}."
                todayUntimed.isEmpty() -> " Nothing else today."
                else -> ""
            }
            return Story(Kind.OVERDUE, head, "${short(first.title, 34)} was due ${wasDue(first, now, off)}.$then")
        }

        val next = upcomingTimed.firstOrNull()
        if (next != null) {
            val after = upcomingTimed.drop(1).take(2).map { at(it, off) }
            val extra = if (todayUntimed.isNotEmpty()) " Plus ${plural(todayUntimed.size, "thing", "things")} any time today." else ""
            val mins = ceil((next.dueAt!! - now) / MIN.toDouble()).toLong()
            return if (next.dueAt - now <= SOON_MS) {
                Story(Kind.NEXT_SOON,
                    if (mins <= 1) "${short(next.title)} now" else "${short(next.title)} in $mins min",
                    (if (after.isEmpty()) "Nothing else timed today." else "Then ${joinAnd(after)}.") + extra)
            } else {
                Story(Kind.FREE_UNTIL, "Free until ${clock(next.dueAt, off)}",
                    "Then ${joinAnd(listOf(at(next, off)) + after)}.$extra")
            }
        }

        if (todayUntimed.isNotEmpty()) {
            val n = todayUntimed.size
            val plus = if (anytime.isNotEmpty())
                " Plus ${plural(anytime.size, "thing", "things")} whenever you have a minute." else ""
            if (n == 1) {
                val one = todayUntimed[0]
                return Story(Kind.TODO, named(one), (if (plus.isEmpty()) "Nothing else today." else plus.trim()))
            }
            return Story(Kind.TODO, "$n things for today",
                joinAnd(todayUntimed.take(2).map { short(it.title, 30) }) +
                    (if (n > 2) ", and ${n - 2} more." else ".") + plus)
        }

        val tomorrow = mine.filter { it.dueAt != null && !it.dueInferred && day(it.dueAt, off) == today + 1 }
            .sortedBy { it.dueAt }
        if (tomorrow.isNotEmpty()) {
            return Story(Kind.TOMORROW, "Clear for today",
                "Tomorrow: ${joinAnd(tomorrow.take(2).map { at(it, off) })}" +
                    (if (tomorrow.size > 2) ", and ${tomorrow.size - 2} more." else "."))
        }

        if (!heard && things.isEmpty()) return Story(Kind.EMPTY, "No updates yet", "Apps using Medha post here.")

        val head = when (partOfDay(now, off)) {
            "morning" -> "Nothing due today"
            "afternoon" -> "Clear afternoon"
            "evening" -> "Clear evening"
            else -> "All done for today"
        }
        val waiting = things.firstOrNull { it.waitingOn != null }
        // Next means ahead: a meeting already over is never "next" (it read "Next: …, tomorrow").
        val dated = mine.filter { it.dueAt != null && !it.dueInferred && it.dueAt >= now && !passed(it, now) }.minByOrNull { it.dueAt!! }
        val sub = when {
            anytime.isNotEmpty() -> "${plural(anytime.size, "thing", "things")} whenever you have a minute: " +
                "${short(anytime[0].title, 30)}."
            dated != null -> "Next: ${at(dated, off)}, ${relativeDay(dated.dueAt, now, off)}."
            review > 0 -> "${plural(review, "thing", "things")} to review in the brief."
            waiting != null -> "Still waiting on ${waiting.waitingOn} for ${short(waiting.title, 30)}."
            else -> "Nothing waiting on you."
        }
        return Story(Kind.CLEAR, head, sub)
    }

    /**
     * The day's close, from sunset: "3 done today · 2 carry to tomorrow".
     * What you did comes first. Null before sunset, or when there is nothing
     * to say (nothing done and nothing left).
     */
    fun closing(done: Int, left: Int, now: Long, sunset: Long): String? {
        if (now < sunset || (done <= 0 && left <= 0)) return null
        val a = if (done > 0) "$done done today" else null
        val b = if (left > 0) "$left carry to tomorrow" else if (done > 0) "nothing left for today" else null
        return listOfNotNull(a, b).joinToString(" · ")
    }

    private fun relativeDay(due: Long?, now: Long, off: Long): String {
        if (due == null) return "any time"
        val d = day(due, off) - day(now, off)
        return when {
            d <= 1L -> "tomorrow"
            d < 7L -> "in $d days"
            else -> "in ${d / 7} week" + (if (d / 7 > 1) "s" else "")
        }
    }

    // ------------------------------------------------ brief screen leads

    enum class Group { NOW, TODAY, WEEK, LATER, ANYTIME, WAITING, PAST, REVIEW, OTHER }

    /** The sentence that introduces a group on the brief screen. */
    fun lead(group: Group, count: Int, who: List<String> = emptyList(), app: String? = null): String = when (group) {
        Group.NOW -> if (count == 1) "Needs you now." else "$count things need you now."
        Group.TODAY -> if (count == 1) "Today, 1 thing." else "Today, $count things."
        Group.WEEK -> if (count == 1) "This week, 1 thing." else "This week, $count things."
        Group.LATER -> if (count == 1) "Later, 1 thing." else "Later, $count things."
        Group.ANYTIME -> if (count == 1) "Whenever you have a minute." else "Whenever you have a minute, $count things."
        Group.PAST -> "Earlier today."
        Group.WAITING -> who.distinct().let {
            if (it.size == 1) "Waiting on ${it[0]}." else "Waiting on others, $count things."
        }
        // What it is and what to do, not where it came from.
        Group.REVIEW -> if (count == 1) "Found 1 possible task. Keep it if it is one."
            else "Found $count possible tasks. Keep the real ones."
        Group.OTHER -> if (app != null) "From $app." else "From your other apps."
    }

    /** Which group a line belongs to on the brief screen. Waiting wins: you chase it, you do not do it. */
    /** An event whose start has gone by. */
    fun passed(t: Thing, now: Long): Boolean = t.kind == "event" && !t.dueInferred && t.dueAt != null && t.dueAt < now

    fun groupOf(t: Thing, now: Long, off: Long): Group {
        if (t.waitingOn != null) return Group.WAITING
        if (passed(t, now)) return Group.PAST
        if (late(t, now, off)) return Group.NOW
        val due = t.dueAt ?: return Group.ANYTIME
        if (t.dueInferred) return Group.ANYTIME
        val d = day(due, off) - day(now, off)
        return when {
            d <= 0L -> Group.TODAY
            d < 7L -> Group.WEEK
            else -> Group.LATER
        }
    }
}

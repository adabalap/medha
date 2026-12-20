/**
 * Standalone JVM test for [com.adabala.medha.notify.DayLine], compiled with
 * the real BriefStory.kt: the day line places items correctly, and -- the
 * point of v0.30.0 -- it can never disagree with the headline or the brief's
 * groups about whether something is late, today, or not today at all.
 *
 * Run with: tools/tests/run.sh
 */
import com.adabala.medha.notify.BriefStory
import com.adabala.medha.notify.BriefStory.Group
import com.adabala.medha.notify.BriefStory.Kind
import com.adabala.medha.notify.BriefStory.Thing
import com.adabala.medha.notify.DayLine

private var failures = 0
private var total = 0
private fun check(label: String, condition: Boolean, got: String = "") {
    total++
    if (!condition) { failures++; println("FAIL: $label" + if (got.isNotEmpty()) "\n      got: $got" else "") }
}

fun main() {
    val ist = (5 * 60 + 30) * 60_000L
    val min = 60_000L
    val h = 60 * min
    val day0 = 1797532200000L                 // a local (IST) midnight
    fun at(hh: Int, mm: Int = 0, d: Int = 0) = day0 + d * 24 * h + hh * h + mm * min
    fun near(a: Float, b: Float) = kotlin.math.abs(a - b) < 0.002f

    // ---- the screenshot that started this (20 Dec 2026, 02:26)
    val tpplay = Thing("Tpplay · ₹500", at(0), "bill")              // due today: midnight, no time
    val stalled = Thing("Review your records", null, "nudge")      // a follow-up gone quiet, no date
    val night = at(2, 26)
    val l = DayLine.layout(listOf(tpplay, stalled), night, ist)
    check("a bill due today is not late at 2 AM", l.late == 0, l.toString())
    check("…it is today's, untimed: the count at the right end", l.rest == 1 && l.beads.isEmpty(), l.toString())
    check("an undated nudge is not today's: not drawn", l.late + l.rest + l.beads.size == 1)
    val st = BriefStory.story(listOf(tpplay, stalled), night, ist, null, null, heard = true)
    check("the headline names the one thing for today", st.kind == Kind.TODO && st.headline == "Tpplay ₹500 due today", st.headline)
    check("…and mentions the nudge as not-today", st.sub == "Plus 1 thing whenever you have a minute.", st.sub)
    check("the brief puts the bill under Today and the nudge under Whenever",
        BriefStory.groupOf(tpplay, night, ist) == Group.TODAY && BriefStory.groupOf(stalled, night, ist) == Group.ANYTIME)

    // ---- placement
    check("midnight is the left end", near(DayLine.fractionOf(at(0), ist), 0f))
    check("noon is the middle", near(DayLine.fractionOf(at(12), ist), 0.5f))
    check("6 PM is three quarters", near(DayLine.fractionOf(at(18), ist), 0.75f))
    check("now 2:26 AM sits near the start", near(l.now, (2 * 60 + 26) / 1440f))

    val dentist = Thing("Dentist", at(14, 50), "event")
    val call = Thing("Call Ravi", at(9), "event")
    val clash = Thing("Standup", at(9), "event")
    val passport = Thing("Renew passport", at(0, 0, 5), "date")
    val waiting = Thing("Rental form", at(16), "note", waitingOn = "Ravi")
    val noon = at(12)
    val m = DayLine.layout(listOf(dentist, call, clash, passport, waiting), noon, ist)
    check("meetings whose time has passed are past, not late (9 AM, at noon)", m.late == 0, m.toString())
    val ninePm = DayLine.layout(listOf(call, dentist, Thing("Pick up the parcel", at(19), "event"), Thing("Electricity bill", at(0, 0, -1), "bill")), at(21, 30), ist)
    check("at 9:30 PM only the unpaid bill is late; three finished meetings are not", ninePm.late == 1, ninePm.toString())
    val nightStory = BriefStory.story(listOf(call, dentist, Thing("Pick up the parcel", at(19), "event")), at(21, 30), ist, null, null, heard = true)
    check("…and a day of finished meetings does not say 'things are late'", nightStory.kind != Kind.OVERDUE, nightStory.toString())
    check("a past meeting is grouped as earlier today", BriefStory.groupOf(call, noon, ist) == Group.PAST)
    check("…and late() says no, so rows never colour it as late", !BriefStory.late(call, noon, ist))
    check("a task with a time that has passed is still late (you still owe it)",
        BriefStory.late(Thing("Send the report", at(9), "note"), noon, ist))
    check("a timed item still ahead today is a bead at its time",
        m.beads.size == 1 && near(m.beads[0].at, DayLine.fractionOf(at(14, 50), ist)), m.toString())
    check("next week's item is not on today's line", m.beads.none { it.index == 3 } && m.rest == 0)
    check("an item waiting on someone else is not yours: not drawn", m.beads.none { it.index == 4 })

    val am = DayLine.layout(listOf(call, clash, dentist), at(7), ist)
    check("two items at 9:00 stay two beads, in order",
        am.beads.size == 3 && am.beads.zipWithNext().all { (a, b) -> b.at - a.at >= DayLine.MIN_GAP - 1e-4f }, am.toString())
    val lateNight = DayLine.layout(listOf(Thing("a", at(23, 58), "event"), Thing("b", at(23, 59), "event"),
        Thing("c", at(23, 59), "event")), at(20), ist)
    check("beads pushed past midnight slide back inside the line", lateNight.beads.all { it.at <= 1f }, lateNight.toString())
    check("the inferred date is not a commitment: not drawn as a bead",
        DayLine.layout(listOf(Thing("Guess", at(15), "note", dueInferred = true)), noon, ist).beads.isEmpty())

    // ---- agreement: whatever the mix, the line, the groups and the headline agree
    val pool = listOf(tpplay, stalled, dentist, call, passport, waiting,
        Thing("Yesterday's bill", at(0, 0, -1), "bill"), Thing("Pay rent", at(0, 0, 1), "bill"),
        Thing("Gym", at(18, 30), "event"), Thing("Guess", at(15), "note", dueInferred = true))
    val rnd = java.util.Random(7)
    var agreed = 0
    for (trial in 0 until 400) {
        val pick = pool.filter { rnd.nextBoolean() }
        val now = at(rnd.nextInt(24), rnd.nextInt(60))
        val line = DayLine.layout(pick, now, ist)
        val groups = pick.map { BriefStory.groupOf(it, now, ist) }
        val story = BriefStory.story(pick, now, ist, null, null, heard = true)
        val ok = line.late == groups.count { it == Group.NOW } &&
            line.rest + line.beads.size == groups.count { it == Group.TODAY } &&
            ((story.kind == Kind.OVERDUE) == (line.late > 0)) &&
            (story.kind != Kind.TODO || line.rest > 0) &&
            (story.kind != Kind.CLEAR || (line.late == 0 && line.rest == 0 && line.beads.isEmpty()))
        if (ok) agreed++ else if (agreed + 1 == trial + 1) println("disagree at trial $trial: $pick / $line / $story")
    }
    check("400 random mixes: line, groups and headline always agree", agreed == 400, "$agreed/400")

    // ---- words for screen readers
    check("described in words",
        DayLine.describe(m, "12 PM") == "Today, now 12 PM. 1 more at set times.", DayLine.describe(m, "12 PM"))

    println("DayLineTest: ${total - failures}/$total passed")
    if (failures > 0) System.exit(1)
}

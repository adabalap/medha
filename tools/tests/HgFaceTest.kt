/**
 * Standalone JVM test for [com.adabala.medha.notify.HgFace]: tap targets sit
 * on their drawn rows, rows come in a person's order, labels say when in
 * plain words, and the thermometer reads the clock.
 *
 * Run with: tools/tests/run.sh
 */
import com.adabala.medha.notify.BriefStory.Thing
import com.adabala.medha.notify.HgFace
import com.adabala.medha.notify.HgFace.Size

private var failures = 0
private var total = 0
private fun check(label: String, condition: Boolean, got: String = "") {
    total++
    if (!condition) { failures++; println("FAIL: $label" + if (got.isNotEmpty()) "\n      got: $got" else "") }
}

fun main() {
    val ist = (5 * 60 + 30) * 60_000L
    val min = 60_000L; val h = 60 * min
    val day0 = 1797705000000L                       // Sun 20 Dec 2026, 00:00 IST
    fun at(hh: Int, mm: Int = 0, d: Int = 0) = day0 + d * 24 * h + hh * h + mm * min

    // ---- boxes
    val r42 = HgFace.rows(Size.S4X2, 358f, 187f)
    check("4x2 at the usual size shows three rows", r42.size == 3, r42.toString())
    check("rows start at the right column and stack without gaps", r42.first().x == 176f && r42.zipWithNext().all { (a, b) -> b.y == a.y + a.h })
    check("the last row and '+N more' fit inside the widget", r42.last().y + r42.last().h + HgFace.MORE_H <= 187f)
    check("a Done target is 40dp, at the row's end, centred on it", HgFace.check(r42[0]).let { it.w == 40f && it.x + it.w == r42[0].x + r42[0].w && it.cy == r42[0].cy })
    check("a short 4x2 shows fewer rows, never zero", HgFace.rows(Size.S4X2, 358f, 110f).size == 1)
    check("4x4 shows up to seven", HgFace.rows(Size.S4X4, 358f, 386f).size == 7)
    check("…and never more than its overlay has", HgFace.rows(Size.S4X4, 358f, 900f).size == 7)
    val r22 = HgFace.rows(Size.S2X2, 172f, 187f)
    check("2x2: one row at the bottom, clear of the thermometer's bulb (46dp)", r22.size == 1 && r22[0].x == 46f && r22[0].y + r22[0].h == 187f - 8f)

    // ---- thermometer
    check("5 AM is the bulb", HgFace.level(5 * 60) == 0f)
    check("11 PM is the top", HgFace.level(23 * 60) == 1f)
    check("2 PM is halfway", HgFace.level(14 * 60) == 0.5f)
    check("before 5 AM stays in the bulb; after 11 PM stays at the top", HgFace.level(120) == 0f && HgFace.level(23 * 60 + 50) == 1f)
    check("9:36 AM reads a quarter up", kotlin.math.abs(HgFace.level(HgFace.minuteOfDay(at(9, 36), ist)) - 0.2555f) < 0.001f)
    val stand = Thing("Standup", at(11), "event"); val dent = Thing("Dentist", at(14, 50), "event")
    val bill = Thing("Electricity bill", at(0, 0, -1), "bill"); val fastag = Thing("Recharge FASTag", at(0), "bill")
    val marks = HgFace.marks(listOf(stand, dent, bill, fastag, Thing("Guess", at(15), "note", dueInferred = true)), at(12), ist)
    check("marks are today's timed things only", marks.size == 2, marks.toString())
    check("…the past one hollow, the coming one filled", marks.count { it.past } == 1 && marks.count { !it.past } == 1)
    check("the mercury runs warm when a bill is late", HgFace.fever(listOf(bill), at(12), ist))
    check("…and not for a meeting that is over", !HgFace.fever(listOf(stand), at(12), ist))

    // ---- order
    val vi = Thing("Check with Vi", null, "nudge")
    val ravi = Thing("Rental form", at(16), "note", waitingOn = "Ravi")
    val list = listOf(vi, dent, ravi, fastag, stand, bill)
    val order = HgFace.order(list, at(12), ist).map { list[it].title }
    check("order: late, today timed by time, today untimed, whenever, waiting, over",
        order == listOf("Electricity bill", "Dentist", "Recharge FASTag", "Check with Vi", "Rental form", "Standup"), order.toString())

    // ---- words
    fun w(t: Thing, since: Long? = null, now: Long = at(9, 36)) = HgFace.whenOf(t, since, now, ist)
    check("timed today: the clock", w(Thing("Standup", at(11), "event")).text == "11 AM")
    check("all-day today: 'today'", w(fastag).text == "today")
    check("late since yesterday, hot", w(bill).let { it.text == "late · yesterday" && it.hot })
    check("late three days", w(Thing("Rent", at(0, 0, -3), "bill")).text == "late · 3d")
    check("a timed task gone by today: late at its time", w(Thing("Send report", at(9), "note"), now = at(12)).text == "late · 9 AM")
    check("a meeting gone by: earlier, not late", w(stand, now = at(12)).let { it.text == "earlier · 11 AM" && !it.hot })
    check("tomorrow", w(Thing("Pay rent", at(0, 0, 1), "bill")).text == "tomorrow")
    check("tomorrow at a time", w(Thing("Call", at(10, 0, 1), "event")).text == "tomorrow 10 AM")
    check("this week: the weekday", w(Thing("Passport", at(0, 0, 3), "date")).text == "Wed")
    check("later: day and month", w(Thing("Renewal", at(0, 0, 12), "date")).text == "1 Jan")
    check("undated, open since a day: 'since 25 Nov'", w(vi, since = at(0, 0, -25)).text == "since 25 Nov")
    check("undated, no start: 'any time'", w(vi).text == "any time")
    check("waiting on someone says who", w(ravi).text == "waiting on Ravi")

    // ---- the big number
    check("two things today", HgFace.count(listOf(fastag, Thing("Use new DL", at(0), "note"), vi), at(9, 36), ist) == (2 to "today"))
    check("nothing today: what is open", HgFace.count(listOf(vi, vi), at(9, 36), ist) == (2 to "open"))
    check("nothing at all: clear", HgFace.count(emptyList(), at(9, 36), ist) == (0 to "clear"))
    check("words: 2 things today", HgFace.countWords(2, "today") == ("things" to "today"))
    check("words: 1 thing today", HgFace.countWords(1, "today") == ("thing" to "today"))
    check("words: 3 things open", HgFace.countWords(3, "open") == ("things" to "open"))
    check("words: a clear day is 0 things today", HgFace.countWords(0, "clear") == ("things" to "today"))
    check("About today: a day ahead", HgFace.aboutStep(0, 1) == 1)
    check("About today: stops a year ahead", HgFace.aboutStep(HgFace.ABOUT_AHEAD, 1) == HgFace.ABOUT_AHEAD)
    check("About today: stops a month back", HgFace.aboutStep(-HgFace.ABOUT_BACK, -1) == -HgFace.ABOUT_BACK)
    check("About today: a jump past the end lands on the end", HgFace.aboutStep(300, 200) == HgFace.ABOUT_AHEAD)
    check("a meeting that is over does not count for today", HgFace.count(listOf(stand), at(12), ist) == (0 to "clear"))

    check("day and month across a year end", HgFace.dayMonth(at(0, 0, 12), ist) == "1 Jan" && HgFace.dayMonth(at(0), ist) == "20 Dec")

    // ---- v0.32.0: tomorrow at night, the festival's eve, the row marks
    val tmr = Thing("Dentist", at(10, 0, 1), "event"); val anyT = Thing("Review deck", null, "note")
    check("after 9 PM the count is tomorrow's", HgFace.count(listOf(tmr, anyT), at(21, 5), ist) == (1 to "tomorrow"))
    check("…but not before 9 PM", HgFace.count(listOf(tmr, anyT), at(20, 55), ist).second != "tomorrow")
    check("…and not while something is still late tonight",
        HgFace.count(listOf(tmr, Thing("Pay bill", at(0, 0, -1), "bill")), at(22), ist).second == "today")
    check("…and a guessed date tomorrow does not count", HgFace.count(listOf(Thing("Guess", at(9, 0, 1), "note", dueInferred = true), anyT), at(22), ist).second == "open")
    check("…nor a thing waiting on someone", HgFace.count(listOf(Thing("Quote", at(9, 0, 1), "note", waitingOn = "Ravi"), anyT), at(22), ist).second == "open")
    check("words: 1 thing tomorrow", HgFace.countWords(1, "tomorrow") == ("thing" to "tomorrow"))
    check("festival: today's, all day", HgFace.festivalLine("భోగి", "సంక్రాంతి", 9 * 60) == "భోగి")
    check("festival: tomorrow's, from 6 PM the day before", HgFace.festivalLine(null, "భోగి", 18 * 60) == "రేపు భోగి")
    check("…not in the morning", HgFace.festivalLine(null, "భోగి", 11 * 60) == null)
    check("…nothing either day, nothing", HgFace.festivalLine(null, null, 22 * 60) == null)
    check("a task you can finish gets the box", HgFace.glyph("note", null, true) == HgFace.Glyph.TASK && HgFace.completes(HgFace.Glyph.TASK, true))
    check("a note nobody collects verbs for is just a note, nothing to tick", HgFace.glyph("note", null, false) == HgFace.Glyph.NOTE && !HgFace.completes(HgFace.Glyph.NOTE, false))
    check("a bill is ₹ and completes (Mark as paid)", HgFace.glyph("bill", null, true) == HgFace.Glyph.BILL && HgFace.completes(HgFace.Glyph.BILL, true))
    check("…but not when its app can't hear it", !HgFace.completes(HgFace.glyph("bill", null, false), false))
    check("a dated reminder completes", HgFace.completes(HgFace.glyph("date", null, true), true))
    check("a meeting never 'completes' (it opens)", HgFace.glyph("event", null, true) == HgFace.Glyph.EVENT && !HgFace.completes(HgFace.Glyph.EVENT, true))
    check("waiting on someone shows who, and opens", HgFace.glyph("note", "Ravi", true) == HgFace.Glyph.WAITING && !HgFace.completes(HgFace.Glyph.WAITING, true))
    check("a stalled nudge opens its decision", HgFace.glyph("nudge", null, true) == HgFace.Glyph.NUDGE && !HgFace.completes(HgFace.Glyph.NUDGE, true))
    check("an alert opens", !HgFace.completes(HgFace.glyph("alert", null, true), true))

    println("HgFaceTest: ${total - failures}/$total passed")
    if (failures > 0) System.exit(1)
}

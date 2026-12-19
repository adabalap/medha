/**
 * Standalone JVM test for the brief's lifecycle rules: liveness (BriefLiveness),
 * scheduled alerts (AlertPlan) and the person's verbs (BriefVerbs).
 *
 * Run with: tools/tests/run.sh
 */
import com.adabala.medha.notify.AlertPlan
import com.adabala.medha.notify.BriefLiveness
import com.adabala.medha.notify.BriefLiveness.Beat
import com.adabala.medha.notify.BriefLiveness.State
import com.adabala.medha.notify.BriefPolicy
import com.adabala.medha.notify.BriefVerbs
import com.adabala.medha.notify.BriefVerbs.Snooze
import java.util.Calendar
import java.util.TimeZone

private var failures = 0
private var total = 0
private fun check(label: String, condition: Boolean) {
    total++
    if (!condition) { failures++; println("FAIL: $label") }
}

fun main() {
    val min = 60_000L
    val ist = TimeZone.getTimeZone("Asia/Kolkata")
    fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0) = Calendar.getInstance(ist).apply {
        clear(); set(y, mo - 1, d, h, mi)
    }.timeInMillis
    fun hm(t: Long) = Calendar.getInstance(ist).apply { timeInMillis = t }.let {
        "%02d %02d:%02d".format(it.get(Calendar.DAY_OF_MONTH), it.get(Calendar.HOUR_OF_DAY), it.get(Calendar.MINUTE))
    }

    // ---- liveness
    val t0 = at(2026, 12, 19, 14, 0)
    check("nobody beat: not judged", BriefLiveness.state(emptyList(), t0) == State.Unknown)
    val qs = Beat("qs", t0, 10 * min)
    check("on time is fresh", BriefLiveness.state(listOf(qs), t0 + 29 * min) is State.Fresh)
    check("three missed beats is stale, naming the client and its last beat",
        BriefLiveness.state(listOf(qs), t0 + 30 * min) == State.Stale("qs", t0))
    check("fresh says when it would go stale", (BriefLiveness.state(listOf(qs), t0) as State.Fresh).nextStaleAt == t0 + 30 * min)
    val fast = Beat("fast", t0, 1 * min)
    check("never stale sooner than 15 minutes, however fast the beat",
        BriefLiveness.state(listOf(fast), t0 + 14 * min) is State.Fresh && BriefLiveness.state(listOf(fast), t0 + 15 * min) is State.Stale)
    val two = listOf(Beat("a", t0 - 60 * min, 10 * min), Beat("b", t0 - 90 * min, 10 * min))
    check("the longest-silent client is the one named", (BriefLiveness.state(two, t0) as State.Stale).clientId == "b")
    check("interval is clamped", BriefLiveness.everyMs(1) == BriefLiveness.MIN_EVERY_MS &&
        BriefLiveness.everyMs(999_999) == BriefLiveness.MAX_EVERY_MS && BriefLiveness.everyMs(null) == 10 * min)
    var beats = BriefLiveness.beat(emptyList(), qs)
    beats = BriefLiveness.beat(beats, qs.copy(at = t0 + min))
    check("one beat per client, newest wins", beats.size == 1 && beats[0].at == t0 + min)
    check("encode/decode round trip", BriefLiveness.decode(BriefLiveness.encode(two)) == two)
    check("garbage lines are skipped", BriefLiveness.decode("x\n\tq\na\tnope\t1\nok\t5\t600000") == listOf(Beat("ok", 5, 600000)))
    check("forget removes the client", BriefLiveness.forget(two, "a").map { it.clientId } == listOf("b"))

    // ---- scheduled alerts
    check("no time, or due within a minute: show now",
        AlertPlan.decide(null, t0) == AlertPlan.Decision.NOW && AlertPlan.decide(t0 + 30_000, t0) == AlertPlan.Decision.NOW)
    check("later is scheduled", AlertPlan.decide(t0 + 2 * 60 * min, t0) == AlertPlan.Decision.LATER)
    check("more than 8 days ahead is refused", AlertPlan.decide(t0 + 9L * 24 * 60 * min, t0) == AlertPlan.Decision.TOO_FAR)
    val pend = listOf(AlertPlan.Pending("qs", "b", t0 + 120 * min), AlertPlan.Pending("qs", "a", t0 + 30 * min), AlertPlan.Pending("qs", "c", t0 - min))
    check("due now: only the past one", AlertPlan.due(pend, t0).map { it.id } == listOf("c"))
    check("wake for the earliest future one", AlertPlan.nextWake(pend, t0) == t0 + 30 * min)
    check("nothing waiting, no wake", AlertPlan.nextWake(emptyList(), t0) == null)
    check("at the wake, it is due", AlertPlan.due(pend, t0 + 30 * min).map { it.id } == listOf("c", "a"))

    // ---- verbs: optimistic view
    fun item(id: String?, committed: Boolean = true) = BriefPolicy.Item(title = id ?: "x", text = "", id = id, committed = committed)
    val sec = listOf(BriefPolicy.Section("qs", t0, t0 + 1000, listOf(item("rem-1"), item("act-2", false), item("rem-3"), item(null))),
        BriefPolicy.Section("other", t0, t0 + 1000, listOf(item("rem-1"))))
    val pending = listOf(BriefVerbs.Pending("qs", "rem-1", BriefVerbs.DONE),
        BriefVerbs.Pending("qs", "act-2", BriefVerbs.ACCEPT),
        BriefVerbs.Pending("qs", "rem-3", BriefVerbs.SNOOZE, t0 + 60 * min))
    val seen = BriefVerbs.apply(sec, pending, t0)
    check("done hides the item at once", seen[0].items.none { it.id == "rem-1" })
    check("accept promotes a to-review item to committed", seen[0].items.first { it.id == "act-2" }.committed)
    check("a snooze hides it until it ends", seen[0].items.none { it.id == "rem-3" })
    check("an item with no id cannot be acted on and stays", seen[0].items.any { it.id == null })
    check("another client's item with the same id is untouched", seen[1].items.size == 1)
    check("after the snooze ends, it shows again even before the owner acks",
        BriefVerbs.apply(sec, pending, t0 + 61 * min)[0].items.any { it.id == "rem-3" })
    check("verbs are a closed set", BriefVerbs.valid("done") && BriefVerbs.valid("accept") && !BriefVerbs.valid("delete") && !BriefVerbs.valid(null))

    // ---- snooze times (IST)
    val sat = at(2026, 12, 19, 14, 0)          // a Saturday
    check("later today: three hours (${hm(BriefVerbs.until(Snooze.LATER_TODAY, sat, ist))})",
        BriefVerbs.until(Snooze.LATER_TODAY, sat, ist) == at(2026, 12, 19, 17, 0))
    check("later today at 7 PM: tomorrow morning instead of midnight",
        BriefVerbs.until(Snooze.LATER_TODAY, at(2026, 12, 19, 19, 0), ist) == at(2026, 12, 20, 9, 0))
    check("tomorrow is 09:00", BriefVerbs.until(Snooze.TOMORROW, sat, ist) == at(2026, 12, 20, 9, 0))
    check("weekend on a Saturday is next Saturday 10:00", BriefVerbs.until(Snooze.WEEKEND, sat, ist) == at(2026, 12, 26, 10, 0))
    check("weekend on a Wednesday is this Saturday", BriefVerbs.until(Snooze.WEEKEND, at(2026, 12, 23, 8, 0), ist) == at(2026, 12, 26, 10, 0))
    check("weekend on a Sunday is next Saturday", BriefVerbs.until(Snooze.WEEKEND, at(2026, 12, 20, 8, 0), ist) == at(2026, 12, 26, 10, 0))
    check("notification snooze, timed item today, afternoon: an hour",
        BriefVerbs.quickSnooze(at(2026, 12, 19, 16, 0), sat, ist) == sat + 60 * min)
    check("notification snooze late evening: tomorrow 09:00",
        BriefVerbs.quickSnooze(at(2026, 12, 19, 22, 30), at(2026, 12, 19, 21, 30), ist) == at(2026, 12, 20, 9, 0))
    check("notification snooze, item not today: tomorrow 09:00",
        BriefVerbs.quickSnooze(at(2026, 12, 22, 10, 0), sat, ist) == at(2026, 12, 20, 9, 0))

    println("BriefLifecycleTest: ${total - failures}/$total passed")
    if (failures > 0) kotlin.system.exitProcess(1)
}

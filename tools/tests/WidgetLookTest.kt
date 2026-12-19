/**
 * Standalone JVM test for [com.adabala.medha.notify.WidgetLook]: what the
 * Mission control widget's ring counts and how loud its chips are.
 *
 * Run with: tools/tests/run.sh
 */
import com.adabala.medha.notify.BriefPolicy
import com.adabala.medha.notify.BriefPolicy.Band
import com.adabala.medha.notify.OrbitGeometry
import com.adabala.medha.notify.WidgetLook

private var failures = 0
private var total = 0
private fun check(label: String, condition: Boolean) {
    total++
    if (!condition) { failures++; println("FAIL: $label") }
}

fun main() {
    val ist = (5 * 60 + 30) * 60_000L
    val h = 60 * 60_000L
    val dayStart = 1797532200000L
    val now = dayStart + 9 * h
    fun item(t: String, due: Long?) = BriefPolicy.Item(title = t, text = "", dueAt = due)
    val agenda = listOf(
        BriefPolicy.Section("a", now, now + 24 * h, listOf(item("x", dayStart + 11 * h), item("y", dayStart + 15 * h))),
        BriefPolicy.Section("b", now, now + 24 * h, listOf(item("z", dayStart + 20 * h), item("old", dayStart - 3 * h)))
    )

    val dues = WidgetLook.ringDues(agenda)
    check("the ring counts every agenda item, not just the rows that fit", dues.size == 4)
    check("in section order", dues.first() == dayStart + 11 * h && dues.last() == dayStart - 3 * h)
    val ring = OrbitGeometry.layout(dues, now, ist)
    check("a 2x2 with one row still says three left today", ring.leftToday == 3)
    check("and one overdue", ring.overdue == 1)
    check("no agenda, empty ring", WidgetLook.ringDues(emptyList()).isEmpty())

    check("known kinds keep their colour", WidgetLook.kind("bill") == "bill" && WidgetLook.kind("event") == "event")
    check("unknown and missing kinds read as a note", WidgetLook.kind("weird") == "note" && WidgetLook.kind(null) == "note")

    check("overdue is the loudest chip",
        WidgetLook.chipAlpha(Band.OVERDUE) > WidgetLook.chipAlpha(Band.SOON) &&
            WidgetLook.chipAlpha(Band.SOON) > WidgetLook.chipAlpha(Band.LATER))
    check("no band, no chip", WidgetLook.chipAlpha(null) == 0)
    check("alphas are bytes", listOf(Band.OVERDUE, Band.SOON, Band.LATER, null)
        .all { WidgetLook.chipAlpha(it) in 0..255 } && WidgetLook.TILE_ALPHA in 1..255)

    println("WidgetLookTest: ${total - failures}/$total passed")
    if (failures > 0) kotlin.system.exitProcess(1)
}

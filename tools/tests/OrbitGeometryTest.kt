/**
 * Standalone JVM test for [com.adabala.medha.notify.OrbitGeometry], against
 * the real source file: where each brief item sits on the orbit ring.
 *
 * Run with: tools/tests/run.sh
 */
import com.adabala.medha.notify.OrbitGeometry
import com.adabala.medha.notify.OrbitGeometry.Place

private var failures = 0
private var total = 0
private fun check(label: String, condition: Boolean) {
    total++
    if (!condition) { failures++; println("FAIL: $label") }
}
private fun near(a: Float, b: Float, eps: Float = 0.01f) = kotlin.math.abs(a - b) < eps

fun main() {
    val ist = (5 * 60 + 30) * 60_000L                      // India, UTC+5:30
    val h = 60 * 60_000L
    // 18 Dec 2026, 12:00 IST = 06:30 UTC
    val dayStartIst = 1797532200000L                       // 18 Dec 2026 00:00 IST, in UTC ms
    val noon = dayStartIst + 12 * h

    check("midnight is at the top", near(OrbitGeometry.angleOf(dayStartIst, ist), 0f))
    check("noon is at the bottom", near(OrbitGeometry.angleOf(noon, ist), 180f))
    check("6 pm is on the left", near(OrbitGeometry.angleOf(dayStartIst + 18 * h, ist), 270f))
    check("the phone's own day, not UTC's (05:30 UTC is 11:00 in India)",
        near(OrbitGeometry.angleOf(dayStartIst + 11 * h, ist), 165f))

    val l = OrbitGeometry.layout(
        listOf(dayStartIst + 16 * h,          // 4 pm today: on the ring
               dayStartIst + 9 * h,           // 9 am today, already past: overdue
               dayStartIst - 2 * 24 * h + 10 * h, // two days ago at 10 am: overdue
               dayStartIst + 30 * h,          // tomorrow: later
               null),                         // undated: later
        noon, ist)
    check("now sits at noon", near(l.nowDeg, 180f))
    check("still due today is counted in the middle", l.leftToday == 1)
    check("…overdue counted, including days ago", l.overdue == 2)
    check("…tomorrow and undated are counted, not drawn", l.later == 2 && l.marks.none { it.index == 3 || it.index == 4 })
    val m = l.marks.associateBy { it.index }
    check("4 pm today is on the ring at 240 degrees", m[0]!!.place == Place.ON_RING && near(m[0]!!.angleDeg, 240f))
    check("past due goes outside the ring, at the hour it was due", m[1]!!.place == Place.OUTSIDE && near(m[1]!!.angleDeg, 135f))
    check("…including an item from days ago (10 am)", m[2]!!.place == Place.OUTSIDE && near(m[2]!!.angleDeg, 150f))

    val clash = OrbitGeometry.layout(
        listOf(dayStartIst + 15 * h, dayStartIst + 15 * h, dayStartIst + 15 * h + 60_000L, dayStartIst + 20 * h), noon, ist)
    val a = clash.marks.sortedBy { it.angleDeg }.map { it.angleDeg }
    check("three items at 3 pm stay three dots, spaced apart",
        a.size == 4 && a.zipWithNext().all { (x, y) -> y - x >= OrbitGeometry.MIN_GAP_DEG - 0.01f })
    check("…in the order they were given", clash.marks.sortedBy { it.angleDeg }.take(3).map { it.index } == listOf(0, 1, 2))
    check("…and a dot far from them doesn't move", near(clash.marks.first { it.index == 3 }.angleDeg, 300f))

    val mixed = OrbitGeometry.layout(listOf(dayStartIst + 11 * h, dayStartIst + 13 * h), noon + 30 * 60_000L, ist)
    check("an overdue dot never pushes a dot on the ring (each orbit spaced on its own)",
        near(mixed.marks.first { it.index == 1 }.angleDeg, 195f))

    val late = OrbitGeometry.layout(listOf(dayStartIst + 23 * h + 50 * 60_000L, dayStartIst + 23 * h + 55 * 60_000L), noon, ist)
    check("dots spread past midnight wrap round to the top", late.marks.all { it.angleDeg in 0f..360f })

    val empty = OrbitGeometry.layout(emptyList(), noon, ist)
    check("an empty brief is an empty ring", empty.marks.isEmpty() && empty.leftToday == 0 && empty.overdue == 0)

    println("OrbitGeometryTest: ${total - failures}/$total passed")
    if (failures > 0) kotlin.system.exitProcess(1)
}

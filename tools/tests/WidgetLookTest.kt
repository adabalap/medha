/**
 * Standalone JVM test for [com.adabala.medha.notify.WidgetLook]: the widget's
 * themes are readable, the ring counts the whole day, overdue is the loudest
 * thing on it, and the vibe line picks the worst news first.
 *
 * Run with: tools/tests/run.sh
 */
import com.adabala.medha.notify.BriefPolicy
import com.adabala.medha.notify.BriefPolicy.Band
import com.adabala.medha.notify.OrbitGeometry
import com.adabala.medha.notify.WidgetLook
import com.adabala.medha.notify.WidgetLook.Vibe

private var failures = 0
private var total = 0
private fun check(label: String, condition: Boolean) {
    total++
    if (!condition) { failures++; println("FAIL: $label") }
}
private fun f(d: Double) = String.format("%.2f", d)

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
    check("alphas are bytes", listOf(Band.OVERDUE, Band.SOON, Band.LATER, null).all { WidgetLook.chipAlpha(it) in 0..255 })

    check("overdue beats everything in the vibe", WidgetLook.vibe(3, 1, 5) == (Vibe.OVERDUE to 1))
    check("then what is left today", WidgetLook.vibe(3, 0, 5) == (Vibe.TODAY to 3))
    check("a clear day that has things coming", WidgetLook.vibe(0, 0, 5) == (Vibe.CLEAR_LATER to 5))
    check("and nothing at all", WidgetLook.vibe(0, 0, 0) == (Vibe.EMPTY to 0))

    check("five themes, unique keys", WidgetLook.THEMES.size == 5 && WidgetLook.THEMES.map { it.key }.toSet().size == 5)
    check("an unknown or missing theme falls back to Midnight",
        WidgetLook.theme("nope") == WidgetLook.MIDNIGHT && WidgetLook.theme(null) == WidgetLook.MIDNIGHT)

    // Readability: WCAG AA for text (4.5), 3.0 for secondary and large marks.
    for (t in WidgetLook.THEMES) {
        for (panel in listOf(t.panelTop, t.panelBottom)) {
            val bubble = WidgetLook.blend(t.bubble, t.bubbleAlpha, panel)
            val minTitle = minOf(WidgetLook.contrast(t.text, panel), WidgetLook.contrast(t.text, bubble))
            check("${t.key}: titles readable on panel and bubble (${f(minTitle)})", minTitle >= 4.5)
            val minSub = minOf(WidgetLook.contrast(t.sub, panel), WidgetLook.contrast(t.sub, bubble))
            check("${t.key}: second lines readable (${f(minSub)})", minSub >= 3.0)
            val accent = WidgetLook.contrast(t.accent, panel)
            check("${t.key}: accent stands off the panel (${f(accent)})", accent >= 3.0)
            val soonChip = WidgetLook.blend(t.accent, WidgetLook.chipAlpha(Band.SOON), bubble)
            val chipText = if (t.dark) t.text else t.accent
            check("${t.key}: a soon chip's time is readable (${f(WidgetLook.contrast(chipText, soonChip))})",
                WidgetLook.contrast(chipText, soonChip) >= 3.0)
        }
        check("${t.key}: overdue chip text readable (${f(WidgetLook.contrast(t.onHot, t.hot))})", WidgetLook.contrast(t.onHot, t.hot) >= 4.5)
        check("${t.key}: sticker icons readable on every kind",
            WidgetLook.KINDS.all { WidgetLook.contrast(WidgetLook.ON_STICKER, WidgetLook.kindColor(it)) >= 4.5 })
    }

    println("WidgetLookTest: ${total - failures}/$total passed")
    if (failures > 0) kotlin.system.exitProcess(1)
}

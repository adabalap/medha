/**
 * Standalone JVM test for [com.adabala.medha.notify.WidgetLook]: every
 * palette (and every Daylight phase) is readable, and Daylight changes at
 * the right hours.
 *
 * Run with: tools/tests/run.sh
 */
import com.adabala.medha.notify.WidgetLook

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
    val day0 = 1797532200000L            // a local (IST) midnight

    // ---- choosing
    check("seven palettes on offer, unique keys", WidgetLook.THEMES.size == 7 && WidgetLook.THEMES.map { it.key }.toSet().size == 7)
    check("unset or unknown is Daylight", WidgetLook.theme(null) == WidgetLook.DAYLIGHT && WidgetLook.theme("x") == WidgetLook.DAYLIGHT)
    check("Daylight at 08:00 is morning", WidgetLook.at(WidgetLook.DAYLIGHT, day0 + 8 * h, ist) == WidgetLook.MORNING)
    check("at 13:40 afternoon", WidgetLook.at(WidgetLook.DAYLIGHT, day0 + 13 * h + 40 * 60_000, ist) == WidgetLook.AFTERNOON)
    check("at 19:05 evening", WidgetLook.at(WidgetLook.DAYLIGHT, day0 + 19 * h, ist) == WidgetLook.EVENING)
    check("at 23:55 and 03:00 night", WidgetLook.at(WidgetLook.DAYLIGHT, day0 + 23 * h + 55 * 60_000, ist) == WidgetLook.NIGHT &&
        WidgetLook.at(WidgetLook.DAYLIGHT, day0 + 3 * h, ist) == WidgetLook.NIGHT)
    check("other palettes are themselves at any hour", WidgetLook.at(WidgetLook.MATCHA, day0 + 3 * h, ist) == WidgetLook.MATCHA)
    check("next change after 13:40 is 17:00", WidgetLook.nextPhaseAt(day0 + 13 * h + 40 * 60_000, ist) == day0 + 17 * h)
    check("next change after 22:00 is 05:00 tomorrow", WidgetLook.nextPhaseAt(day0 + 22 * h, ist) == day0 + 29 * h)
    check("exactly at a boundary, the next one", WidgetLook.nextPhaseAt(day0 + 12 * h, ist) == day0 + 17 * h)

    // ---- readability: WCAG AA for text (4.5); 3.0 for the accent and the hot colour.
    for (t in WidgetLook.THEMES.drop(1) + WidgetLook.PHASES) {
        for (panel in listOfNotNull(t.panelTop, t.panelMid, t.panelBottom)) {
            val pill = WidgetLook.blend(t.card, t.cardAlpha, panel)
            val title = minOf(WidgetLook.contrast(t.text, panel), WidgetLook.contrast(t.text, pill))
            check("${t.key}: headline and titles readable (${f(title)})", title >= 4.5)
            val sub = minOf(WidgetLook.contrast(t.sub, panel), WidgetLook.contrast(t.sub, pill))
            check("${t.key}: the sentence readable (${f(sub)})", sub >= 4.5)
            val acc = minOf(WidgetLook.contrast(t.accent, panel), WidgetLook.contrast(t.accent, pill))
            check("${t.key}: accent (brand, time, check) readable (${f(acc)})", acc >= 3.0)
            val hot = minOf(WidgetLook.contrast(t.hot, panel), WidgetLook.contrast(t.hot, pill))
            check("${t.key}: overdue / stale headline readable (${f(hot)})", hot >= 3.0)
        }
    }

    println("WidgetLookTest: ${total - failures}/$total passed")
    if (failures > 0) kotlin.system.exitProcess(1)
}

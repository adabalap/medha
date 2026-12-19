/**
 * Standalone JVM test for [com.adabala.medha.notify.WidgetLook]: every
 * palette is readable, the chip and hero say the right thing in the right
 * order, and the day strip puts things where they happen.
 *
 * Run with: tools/tests/run.sh
 */
import com.adabala.medha.notify.BriefPolicy
import com.adabala.medha.notify.BriefPolicy.Band
import com.adabala.medha.notify.OrbitGeometry
import com.adabala.medha.notify.WidgetLook
import com.adabala.medha.notify.WidgetLook.Eyebrow
import com.adabala.medha.notify.WidgetLook.Hero
import com.adabala.medha.notify.WidgetLook.Status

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
    val dayStart = 1797532200000L            // a local (IST) midnight
    val now = dayStart + 9 * h
    fun item(t: String, due: Long?) = BriefPolicy.Item(title = t, text = "", dueAt = due)
    val agenda = listOf(
        BriefPolicy.Section("a", now, now + 24 * h, listOf(item("x", dayStart + 11 * h), item("y", dayStart + 15 * h))),
        BriefPolicy.Section("b", now, now + 24 * h, listOf(item("z", dayStart + 20 * h), item("old", dayStart - 3 * h)))
    )

    // ---- counts span the whole day, not the rows that fit
    val dues = WidgetLook.ringDues(agenda)
    check("every agenda item counts, not just the rows that fit", dues.size == 4)
    val ring = OrbitGeometry.layout(dues, now, ist)
    check("three left today and one overdue", ring.leftToday == 3 && ring.overdue == 1)

    // ---- status chip: worst news first
    check("stale outranks everything", WidgetLook.status(true, 3, 5) == (Status.STALE to 0))
    check("then overdue", WidgetLook.status(false, 2, 5) == (Status.OVERDUE to 2))
    check("then what is left today", WidgetLook.status(false, 0, 5) == (Status.TODAY to 5))
    check("else clear", WidgetLook.status(false, 0, 0) == (Status.CLEAR to 0))

    // ---- hero
    check("stale replaces the hero even with items", WidgetLook.hero(true, 3, 0, true) == Hero.STALE)
    check("an item when there is one", WidgetLook.hero(false, 1, 4, true) == Hero.ITEM)
    check("nothing to do but things to review", WidgetLook.hero(false, 0, 2, true) == Hero.CLEAR_REVIEW)
    check("all clear only when an app confirmed it recently", WidgetLook.hero(false, 0, 0, true) == Hero.CLEAR)
    check("never heard from anyone: how to start, not 'all clear'", WidgetLook.hero(false, 0, 0, false) == Hero.EMPTY)

    check("overdue band is labelled overdue", WidgetLook.eyebrow(Band.OVERDUE, dayStart - h, now, ist) == Eyebrow.OVERDUE)
    check("later today is next", WidgetLook.eyebrow(Band.SOON, dayStart + 15 * h, now, ist) == Eyebrow.NEXT)
    check("another day is coming up", WidgetLook.eyebrow(Band.LATER, dayStart + 30 * h, now, ist) == Eyebrow.COMING_UP)
    check("no time: whenever you have a minute", WidgetLook.eyebrow(null, null, now, ist) == Eyebrow.ANYTIME)

    // ---- day strip
    val s = WidgetLook.strip(dues, now, ist)
    val span = 18f                                           // 06:00 .. 24:00
    check("now sits at 09:00 of a 06:00-24:00 day", Math.abs(s.now - 3f / span) < 0.001f)
    check("an 11:00 item at its hour", s.dots.any { Math.abs(it.at - 5f / span) < 0.001f && !it.late })
    check("an item from yesterday sits at the left edge, late", s.dots.any { it.at == 0f && it.late })
    check("tomorrow's items are not on today's strip",
        WidgetLook.strip(listOf(dayStart + 30 * h), now, ist).dots.isEmpty())
    val early = WidgetLook.strip(listOf(dayStart + 4 * h), dayStart + 5 * h, ist)
    check("a 04:00 item stretches the strip to start at 04:00", early.dots.single().at == 0f && Math.abs(early.now - 1f / 20f) < 0.001f)
    check("an item earlier today and not done is late", WidgetLook.strip(listOf(dayStart + 7 * h), now, ist).dots.single().late)

    // ---- palettes
    check("six palettes, unique keys", WidgetLook.THEMES.size == 6 && WidgetLook.THEMES.map { it.key }.toSet().size == 6)
    check("an unknown or missing palette is Wallpaper",
        WidgetLook.theme("nope") == WidgetLook.WALLPAPER && WidgetLook.theme(null) == WidgetLook.WALLPAPER)
    check("known kinds keep their colour; anything else is a note",
        WidgetLook.kind("bill") == "bill" && WidgetLook.kind("weird") == "note" && WidgetLook.kind(null) == "note")

    // Readability: WCAG AA for text (4.5); 3.0 for secondary text and marks.
    for (t in WidgetLook.THEMES) {
        for (panel in listOf(t.panelTop, t.panelBottom)) {
            val card = WidgetLook.blend(t.card, t.cardAlpha, panel)
            val title = minOf(WidgetLook.contrast(t.text, panel), WidgetLook.contrast(t.text, card))
            check("${t.key}: titles readable on panel and hero card (${f(title)})", title >= 4.5)
            val sub = minOf(WidgetLook.contrast(t.sub, panel), WidgetLook.contrast(t.sub, card))
            check("${t.key}: second lines readable (${f(sub)})", sub >= 3.0)
            val acc = minOf(WidgetLook.contrast(t.accent, panel), WidgetLook.contrast(t.accent, card))
            check("${t.key}: accent (labels, checks) readable (${f(acc)})", acc >= 3.0)
            val hot = WidgetLook.contrast(t.hot, panel)
            check("${t.key}: overdue / stale colour readable (${f(hot)})", hot >= 3.0)
            val worst = WidgetLook.KINDS.minOf { WidgetLook.contrast(WidgetLook.kindColor(it, t.dark), panel) }
            check("${t.key}: kind dots hold 3:1 on the panel (${f(worst)})", worst >= 3.0)
        }
    }

    println("WidgetLookTest: ${total - failures}/$total passed")
    if (failures > 0) kotlin.system.exitProcess(1)
}

/**
 * Standalone JVM test for [com.adabala.medha.notify.WidgetLook] (v0.31.0
 * moods): every colour of every mood and phase is readable on every stop of
 * its gradient and on the card over it; the phase follows the clock; old
 * palette names land on a mood.
 *
 * Run with: tools/tests/run.sh
 */
import com.adabala.medha.notify.WidgetLook
import com.adabala.medha.notify.WidgetLook.Phase

private var failures = 0
private var total = 0
private fun check(label: String, condition: Boolean, got: String = "") {
    total++
    if (!condition) { failures++; println("FAIL: $label" + if (got.isNotEmpty()) "\n      got: $got" else "") }
}

fun main() {
    val ist = (5 * 60 + 30) * 60_000L
    val day0 = 1797532200000L
    fun at(h: Int, m: Int = 0) = day0 + h * 3_600_000L + m * 60_000L

    check("five moods, Almanac first (the default)", WidgetLook.MOODS.map { it.key } ==
        listOf("almanac", "sky", "kolam", "quicksilver", "wallpaper"))

    // ---- readability on every stop and on the card over every stop
    for (mood in WidgetLook.MOODS) for (p in Phase.values()) {
        val t = mood.of(p)
        val grounds = listOf(t.top, t.mid, t.bottom).flatMap { s -> listOf(s, WidgetLook.over(t.card, s)) }
        fun worst(c: Int) = grounds.minOf { g -> WidgetLook.contrast(WidgetLook.over(c, g), g) }
        val name = "${mood.key}/${p.name.lowercase()}"
        check("$name: text 4.5:1", worst(t.text) >= 4.5, "%.2f".format(worst(t.text)))
        check("$name: secondary text 4.5:1", worst(t.sub) >= 4.5, "%.2f".format(worst(t.sub)))
        check("$name: accent 3:1", worst(t.accent) >= 3.0, "%.2f".format(worst(t.accent)))
        check("$name: late 3:1", worst(t.hot) >= 3.0, "%.2f".format(worst(t.hot)))
        check("$name: the day's name 3:1", worst(t.disp) >= 3.0, "%.2f".format(worst(t.disp)))
        check("$name: button text on its button 4.5:1", WidgetLook.contrast(t.on, t.disp) >= 4.5,
            "%.2f".format(WidgetLook.contrast(t.on, t.disp)))
        check("$name: late is not the accent (it must mean one thing)", t.hot != t.accent)
        // The highlight ("today", "since 17 Nov") must be a colour, not one more white or grey.
        check("$name: accent is a colour, apart from the text", WidgetLook.chroma(t.accent) >= 60 &&
            WidgetLook.chroma(t.accent) - WidgetLook.chroma(t.text) >= 50, "accent chroma ${WidgetLook.chroma(t.accent)}")
        check("$name: dark flag matches the panel", t.dark == (WidgetLook.contrast(t.top, 0xFF000000.toInt()) < WidgetLook.contrast(t.top, -1)))
    }

    // ---- the mercury shows: at least three of its five stops reach 3:1 on
    // every panel stop, seen through the glass (v0.31.2's was faint)
    for (mood in WidgetLook.MOODS) for (p in Phase.values()) for (fever in listOf(false, true)) {
        val t = mood.of(p)
        val name = "${mood.key}/${p.name.lowercase()}${if (fever) " (late)" else ""}"
        val grounds = listOf(t.top, t.mid, t.bottom).map { WidgetLook.over(WidgetLook.glassFill(t), it) }
        val strong = WidgetLook.mercury(t, fever).count { m -> grounds.all { g -> WidgetLook.contrast(m, g) >= 3.0 } }
        check("$name: mercury stands out from its glass", strong >= 3, "$strong of 5 stops at 3:1")
        check("$name: mercury is opaque", WidgetLook.mercury(t, fever).all { (it ushr 24) == 0xFF })
    }

    // ---- the widget background levels stay readable over any wallpaper
    check("background levels are Solid, Soft, See-through", WidgetLook.BG_LEVELS.toList() == listOf(100, 85, 70))
    check("an odd saved value snaps to a level", WidgetLook.bgLevel(90) == 85 && WidgetLook.bgLevel(10) == 70 && WidgetLook.bgLevel(100) == 100)
    for (mood in WidgetLook.MOODS) for (p in Phase.values()) for (pct in WidgetLook.BG_LEVELS) {
        val t = mood.of(p)
        val drawn = WidgetLook.bgOpacity(t, pct)
        val a = drawn * 255 / 100
        // The worst wallpapers: white, black, and a mid grey.
        val panels = listOf(-1, 0xFF000000.toInt(), 0xFF808080.toInt()).flatMap { wall ->
            listOf(t.top, t.mid, t.bottom).map { WidgetLook.blend(it, a, wall) } }
        val worst = panels.minOf { WidgetLook.contrast(t.text, it) }
        check("${mood.key}/${p.name.lowercase()} at $pct% (drawn $drawn%): text 4.5:1 over any wallpaper", worst >= 4.5, "%.2f".format(worst))
        check("${mood.key}/${p.name.lowercase()} at $pct%: never more see-through than asked", drawn >= pct)
    }
    check("Solid is solid", WidgetLook.MOODS.all { m -> Phase.values().all { WidgetLook.bgOpacity(m.of(it), 100) == 100 } })
    check("Almanac by day can be properly see-through", WidgetLook.bgOpacity(WidgetLook.ALMANAC.day, 70) == 70)
    check("Sky by day stays nearly solid (white text on blue)", WidgetLook.bgOpacity(WidgetLook.SKY.day, 70) >= 90)

    // ---- the clock
    check("5 AM is dawn", WidgetLook.phaseAt(at(5), ist) == Phase.DAWN)
    check("7:59 AM is still dawn", WidgetLook.phaseAt(at(7, 59), ist) == Phase.DAWN)
    check("8 AM is day", WidgetLook.phaseAt(at(8), ist) == Phase.DAY)
    check("4 PM is dusk", WidgetLook.phaseAt(at(16), ist) == Phase.DUSK)
    check("7 PM is night", WidgetLook.phaseAt(at(19), ist) == Phase.NIGHT)
    check("2 AM is night", WidgetLook.phaseAt(at(2), ist) == Phase.NIGHT)
    check("the next change after 9:36 AM is 4 PM", WidgetLook.nextPhaseAt(at(9, 36), ist) == at(16))
    check("the next change after 10 PM is 5 AM tomorrow", WidgetLook.nextPhaseAt(at(22), ist) == at(29))

    // ---- shift on and off
    check("changes with the day: 9 PM is the night palette", WidgetLook.at(WidgetLook.ALMANAC, at(21), ist).phase == Phase.NIGHT)
    check("…switched off: the day palette all day", WidgetLook.at(WidgetLook.ALMANAC, at(21), ist, shift = false).phase == Phase.DAY)
    check("…except Wallpaper, which goes dark at night like the system", WidgetLook.at(WidgetLook.WALLPAPER, at(21), ist, shift = false).dark)

    // ---- saved names from before
    check("'daylight' (v0.29 default) becomes Almanac", WidgetLook.mood("daylight") === WidgetLook.ALMANAC)
    check("'wallpaper' stays Wallpaper", WidgetLook.mood("wallpaper") === WidgetLook.WALLPAPER)
    check("a retired palette becomes Almanac", WidgetLook.mood("bubblegum") === WidgetLook.ALMANAC)
    check("unset becomes Almanac", WidgetLook.mood(null) === WidgetLook.ALMANAC)
    check("a mood's own key round-trips", WidgetLook.MOODS.all { WidgetLook.mood(it.key) === it })

    println("WidgetLookTest: ${total - failures}/$total passed")
    if (failures > 0) System.exit(1)
}

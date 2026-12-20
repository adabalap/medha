package com.adabala.medha.notify

/**
 * Moods (v0.31.0): how the brief looks, on the widget and the brief screen.
 *
 * Five moods -- Almanac, Sky, Kolam, Quicksilver, Wallpaper -- each with four
 * phases of the day (dawn 5-8, day 8-16, dusk 16-19, night 19-5). With
 * "Changes with the day" on (the default) the brief takes the phase for now;
 * off, it keeps the day phase (Wallpaper keeps its night variant for dark
 * hours either way, since it follows the system). A mood changes how things
 * look, never where they are.
 *
 * Every colour pair is checked in tools/tests/WidgetLookTest.kt against every
 * stop of its gradient AND the card on it: text and secondary text 4.5:1;
 * accent, late, and the day's name 3:1 (they are large or bold). Sky and
 * Quicksilver were deepened from the prototype for that reason: white text on
 * the bright ends of those gradients was unreadable. The accent must also be a
 * colour, not another white (v0.31.2): Quicksilver's was white, so its "today"
 * labels had no highlight; it is mint now, and the test checks every mood.
 *
 * Colours are ARGB; [Theme.sub] and [Theme.card] may carry alpha (they are
 * drawn on the widget bitmap, which composites them).
 */
object WidgetLook {

    enum class Phase { DAWN, DAY, DUSK, NIGHT }

    data class Theme(
        val mood: String,
        val phase: Phase,
        val dark: Boolean,
        val top: Int, val mid: Int, val bottom: Int,
        val text: Int, val sub: Int,
        /** The day's name and the primary button. */
        val disp: Int,
        val accent: Int,
        val card: Int,
        /** Late, and nothing else. */
        val hot: Int,
        /** Text on a [disp]-coloured button. */
        val on: Int
    ) {
        val key: String get() = "${mood}_${phase.name.lowercase()}"
        /** The thermometer's glass: drawn in the text colour at low alpha. */
        val glass: Int get() = text
    }

    data class Mood(val key: String, val dawn: Theme, val day: Theme, val dusk: Theme, val night: Theme) {
        fun of(p: Phase) = when (p) { Phase.DAWN -> dawn; Phase.DAY -> day; Phase.DUSK -> dusk; Phase.NIGHT -> night }
    }

    private fun c(v: Long) = v.toInt()
    private fun t(mood: String, p: Phase, dark: Boolean, top: Long, mid: Long, bottom: Long, text: Long, sub: Long,
                  disp: Long, accent: Long, card: Long, hot: Long, on: Long) =
        Theme(mood, p, dark, c(top), c(mid), c(bottom), c(text), c(sub), c(disp), c(accent), c(card), c(hot), c(on))

    val ALMANAC = Mood("almanac",
        t("almanac", Phase.DAWN, false, 0xFFFFF5EC, 0xFFFDF1F0, 0xFFFBEDF4, 0xFF2A1F3D, 0xFF6A5D7C, 0xFF3A2A7A, 0xFFA86A06, 0xC7FFFFFF, 0xFFC0392B, 0xFFFFFFFF),
        t("almanac", Phase.DAY, false, 0xFFFFFFFF, 0xFFF8F7FD, 0xFFF2EFFB, 0xFF1E1A33, 0xFF6D6890, 0xFF2E2A6B, 0xFFA86A06, 0xFFF1EEFA, 0xFFC0392B, 0xFFFFFFFF),
        t("almanac", Phase.DUSK, false, 0xFFF8ECEA, 0xFFF3E7EE, 0xFFEEE2F1, 0xFF2B1E2E, 0xFF6E5A68, 0xFF7A2E4A, 0xFFB4560B, 0xB3FFFFFF, 0xFFC0392B, 0xFFFFFFFF),
        t("almanac", Phase.NIGHT, true, 0xFF16142B, 0xFF1C1938, 0xFF231E46, 0xFFEEEAFB, 0xFFA49FC8, 0xFFEBC874, 0xFFEBC874, 0x12FFFFFF, 0xFFFF8A65, 0xFF16142B))
    val SKY = Mood("sky",
        t("sky", Phase.DAWN, true, 0xFF46558F, 0xFF725689, 0xFF8C5068, 0xFFFFFFFF, 0xEBFFFFFF, 0xFFFFFFFF, 0xFFFFCF8A, 0x381E1E46, 0xFFFFD0C0, 0xFF46558F),
        t("sky", Phase.DAY, true, 0xFF2C5A9C, 0xFF3A64A3, 0xFF46699F, 0xFFFFFFFF, 0xEBFFFFFF, 0xFFFFFFFF, 0xFFFFD46B, 0x3D14285A, 0xFFFFC2B0, 0xFF2C5A9C),
        t("sky", Phase.DUSK, true, 0xFF3D3880, 0xFF7A4884, 0xFF9E4C66, 0xFFFFFFFF, 0xEBFFFFFF, 0xFFFFFFFF, 0xFFFFC870, 0x40281446, 0xFFFFD0C0, 0xFF3D3880),
        t("sky", Phase.NIGHT, true, 0xFF141B38, 0xFF243258, 0xFF2E3D66, 0xFFEEF2FF, 0xBFDCE4FF, 0xFFFFFFFF, 0xFFAFC6FF, 0x12FFFFFF, 0xFFFFB09A, 0xFF141B38))
    val KOLAM = Mood("kolam",
        t("kolam", Phase.DAWN, true, 0xFF3E312B, 0xFF362B26, 0xFF2E2522, 0xFFF6F1EA, 0xFFC9BCAE, 0xFFFFFFFF, 0xFFF2B53A, 0x14FFFFFF, 0xFFFF7B63, 0xFF2E2522),
        t("kolam", Phase.DAY, true, 0xFF35343F, 0xFF2F2E39, 0xFF2A2933, 0xFFF4F2F8, 0xFFBDBACB, 0xFFFFFFFF, 0xFFF2B53A, 0x14FFFFFF, 0xFFFF7B63, 0xFF2A2933),
        t("kolam", Phase.DUSK, true, 0xFF3D2C37, 0xFF342630, 0xFF2C2029, 0xFFF8EEF2, 0xFFCDB5C0, 0xFFFFFFFF, 0xFFFF9D57, 0x14FFFFFF, 0xFFFF7B63, 0xFF2C2029),
        t("kolam", Phase.NIGHT, true, 0xFF1C1B29, 0xFF181724, 0xFF15141F, 0xFFEDEBF7, 0xFFA9A6C2, 0xFFF1EDFF, 0xFFE9C46A, 0x12FFFFFF, 0xFFFF8A65, 0xFF15141F))
    val QUICKSILVER = Mood("quicksilver",
        t("quicksilver", Phase.DAWN, true, 0xFF9E2E5C, 0xFF7A33A0, 0xFF4E33B6, 0xFFFFFFFF, 0xEBFFFFFF, 0xFFFFFFFF, 0xFF9CF0DA, 0x26FFFFFF, 0xFFFFE08A, 0xFF4E33B6),
        t("quicksilver", Phase.DAY, true, 0xFF0D5872, 0xFF3D38BE, 0xFF5A31A3, 0xFFFFFFFF, 0xEBFFFFFF, 0xFFFFFFFF, 0xFF9CF0DA, 0x26FFFFFF, 0xFFFFE08A, 0xFF3D38BE),
        t("quicksilver", Phase.DUSK, true, 0xFFA22D42, 0xFF862764, 0xFF552A88, 0xFFFFFFFF, 0xEBFFFFFF, 0xFFFFFFFF, 0xFF9CF0DA, 0x26FFFFFF, 0xFFFFE08A, 0xFF552A88),
        t("quicksilver", Phase.NIGHT, true, 0xFF120F2E, 0xFF302B63, 0xFF3E2A6B, 0xFFFFFFFF, 0xE0FFFFFF, 0xFFFFFFFF, 0xFF9CF0DA, 0x1AFFFFFF, 0xFFFFB38A, 0xFF302B63))
    private val WALL_DAY = t("wallpaper", Phase.DAY, false, 0xFFF3EDFC, 0xFFF3EDFC, 0xFFF3EDFC, 0xFF1D1A2B, 0xFF615C80, 0xFF4A3DA8, 0xFF5B4BC4, 0xFFFFFFFF, 0xFFB3261E, 0xFFFFFFFF)
    /** Follows the wallpaper on Android 12+ (BriefWidgets swaps in the system colours); these are its fallback. */
    val WALLPAPER = Mood("wallpaper", WALL_DAY.copy(phase = Phase.DAWN), WALL_DAY, WALL_DAY.copy(phase = Phase.DUSK),
        t("wallpaper", Phase.NIGHT, true, 0xFF2A2547, 0xFF2A2547, 0xFF2A2547, 0xFFEEEAFB, 0xFFB2ACD6, 0xFFCFC5FF, 0xFFB7A8FF, 0xFF36305C, 0xFFFF8A65, 0xFF2A2547))

    /** What the picker offers, in order; Almanac is the default. */
    val MOODS = listOf(ALMANAC, SKY, KOLAM, QUICKSILVER, WALLPAPER)
    const val THEME_KEY = "widget_theme"
    const val SHIFT_KEY = "widget_shift"

    /** A saved key, including the v0.29/v0.30 palette names, to its mood. Unknown or unset: Almanac. */
    fun mood(key: String?): Mood = MOODS.firstOrNull { it.key == key } ?: when (key) {
        "wallpaper" -> WALLPAPER
        "midnight" -> ALMANAC          // a dark palette: Almanac's night is the nearest
        else -> ALMANAC                // daylight, bubblegum, matcha, sunset, chrome
    }

    private const val HOUR = 60 * 60_000L
    private const val DAY = 24 * HOUR
    /** Local hours at which the phase changes: dawn, day, dusk, night. */
    val PHASE_STARTS = intArrayOf(5, 8, 16, 19)

    fun phaseAt(now: Long, off: Long): Phase = when ((Math.floorMod(now + off, DAY) / HOUR).toInt()) {
        in 5..7 -> Phase.DAWN
        in 8..15 -> Phase.DAY
        in 16..18 -> Phase.DUSK
        else -> Phase.NIGHT
    }

    /** The theme to draw now. */
    fun at(mood: Mood, now: Long, off: Long, shift: Boolean = true): Theme {
        val p = phaseAt(now, off)
        return when {
            shift -> mood.of(p)
            mood === WALLPAPER && p == Phase.NIGHT -> mood.night
            else -> mood.day
        }
    }

    /** When the phase next changes, so the widget can redraw then. */
    fun nextPhaseAt(now: Long, off: Long): Long {
        val dayStart = Math.floorDiv(now + off, DAY) * DAY - off
        return (PHASE_STARTS.map { dayStart + it * HOUR } + (dayStart + DAY + PHASE_STARTS[0] * HOUR)).first { it > now }
    }

    // ---- the thermometer's colours (pure, so the test can check them) ----

    /**
     * Mercury, as five stops across the column (dark edge, body, shine, body,
     * dark edge). Deep violet on light paper; bright lavender-white on dark
     * and coloured paper (v0.31.3: v0.31.2's lavender sat too close to the
     * violet moods); red when something is late, brighter on dark paper.
     * WidgetLookTest: at least three stops reach 3:1 on every stop of every
     * mood, seen through the glass.
     */
    fun mercury(t: Theme, fever: Boolean): IntArray = c5(when {
        fever && t.dark -> longArrayOf(0xFFE0453A, 0xFFFFB3A3, 0xFFFFF1EC, 0xFFFFC2B5, 0xFFE85848)
        fever -> longArrayOf(0xFF7A1410, 0xFFD23A22, 0xFFFF9C85, 0xFFD23A22, 0xFF8E1A12)
        t.dark -> longArrayOf(0xFF8C7DF0, 0xFFDCD3FF, 0xFFFFFFFF, 0xFFE6E0FF, 0xFF9586F2)
        else -> longArrayOf(0xFF2A1D6E, 0xFF4E3AB8, 0xFF9C88F5, 0xFF5A45C8, 0xFF30227C)
    })
    private fun c5(v: LongArray) = IntArray(v.size) { v[it].toInt() }

    /** Inside the glass: a shade on dark paper (the mercury shows against it), a tint on light. */
    fun glassFill(t: Theme): Int = if (t.dark) 0x33000000 else (t.text and 0x00FFFFFF) or (0x0F shl 24)

    /** Widget background strength, percent opaque. Solid is the default; the floor keeps text readable. */
    const val BG_KEY = "widget_bg"
    val BG_LEVELS = intArrayOf(100, 85, 70)
    fun bgLevel(pct: Int): Int = BG_LEVELS.minByOrNull { kotlin.math.abs(it - pct) } ?: 100

    /**
     * How opaque to draw [t]'s panel for the chosen level: the level, or more
     * if this theme's text would drop below 4.5:1 over a white, black or grey
     * wallpaper at that level. Worked out from the theme's own colours, so a
     * new mood (or the system's wallpaper colours) is covered without a table:
     * Almanac goes to 60%, Sky stays nearly solid.
     */
    fun bgOpacity(t: Theme, pct: Int): Int {
        fun readable(p: Int): Boolean {
            val a = p * 255 / 100
            return listOf(-1, 0xFF000000.toInt(), 0xFF808080.toInt()).all { wall ->
                listOf(t.top, t.mid, t.bottom).all { contrast(t.text, blend(it, a, wall)) >= 4.5 } }
        }
        var p = bgLevel(pct)
        while (p < 100 && !readable(p)) p += 5
        return p.coerceAtMost(100)
    }

    // ---- readability, so a new mood cannot ship unreadable ----

    private fun lum(c: Int): Double {
        fun ch(v: Int): Double { val s = v / 255.0; return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
        return 0.2126 * ch((c shr 16) and 0xFF) + 0.7152 * ch((c shr 8) and 0xFF) + 0.0722 * ch(c and 0xFF)
    }

    /** How coloured a colour is: max - min of its channels, 0 for greys. */
    fun chroma(c: Int): Int {
        val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
        return maxOf(r, g, b) - minOf(r, g, b)
    }

    /** WCAG contrast ratio of two opaque colours. */
    fun contrast(a: Int, b: Int): Double {
        val x = lum(a); val y = lum(b)
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }

    /** [over] at [alpha] (0..255) composited on opaque [under]. */
    fun blend(over: Int, alpha: Int, under: Int): Int {
        fun mix(sh: Int) = (((over shr sh) and 0xFF) * alpha + ((under shr sh) and 0xFF) * (255 - alpha)) / 255
        return (0xFF shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }

    /** An ARGB colour (alpha honoured) as it looks on opaque [under]. */
    fun over(c: Int, under: Int): Int = blend(c or (0xFF shl 24), (c ushr 24) and 0xFF, under)
}

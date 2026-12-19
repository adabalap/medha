package com.adabala.medha.notify

/**
 * The widget's palettes, and which one applies now. Pure Kotlin, so
 * tools/tests/WidgetLookTest.kt checks every palette's text for contrast
 * without a device. (What the widget SAYS is BriefStory's job.)
 *
 * Colours are resolved ARGB ints sent with setColorFilter / setTextColor.
 * Safe because each palette is fixed (no light/dark variant): Medha and the
 * launcher would resolve the same values. Wallpaper's values here are its
 * Android 8.1-11 fallback; on 12+ BriefWidgets swaps in the system's
 * wallpaper colours, which are global, so the same holds.
 */
object WidgetLook {

    /** One palette. [hot] means overdue or stale and nothing else, in every palette. */
    data class Theme(
        val key: String,
        val dark: Boolean,
        val panelTop: Int, val panelBottom: Int,
        val text: Int, val sub: Int,
        val accent: Int,
        /** The next-thing pill: [card] at [cardAlpha] over the panel. */
        val card: Int, val cardAlpha: Int,
        val hot: Int,
        /** A third gradient stop, for the softer Daylight washes. */
        val panelMid: Int? = null
    )

    // ---- Daylight: the default. The wash follows the time of day.
    val MORNING = Theme("daylight_morning", false,
        0xFFFFE3C8.toInt(), 0xFFE9D9FB.toInt(), 0xFF2A1C2E.toInt(), 0xFF5E4A5C.toInt(),
        0xFFA2461E.toInt(), 0xFFFFFFFF.toInt(), 170, 0xFFB3261E.toInt(), panelMid = 0xFFFBD3DF.toInt())
    val AFTERNOON = Theme("daylight_afternoon", false,
        0xFFD8ECFF.toInt(), 0xFFF3E1F5.toInt(), 0xFF14213D.toInt(), 0xFF46516D.toInt(),
        0xFF2649B5.toInt(), 0xFFFFFFFF.toInt(), 170, 0xFFB3261E.toInt(), panelMid = 0xFFE3E1FF.toInt())
    val EVENING = Theme("daylight_evening", false,
        0xFFE9DDFF.toInt(), 0xFFFCE3DA.toInt(), 0xFF25183F.toInt(), 0xFF5A4B76.toInt(),
        0xFF5F36B4.toInt(), 0xFFFFFFFF.toInt(), 170, 0xFFB3261E.toInt(), panelMid = 0xFFF3D9EC.toInt())
    val NIGHT = Theme("daylight_night", true,
        0xFF1D1F4A.toInt(), 0xFF4A2C6E.toInt(), 0xFFF4F0FF.toInt(), 0xFFD2CCF0.toInt(),
        0xFFB8A6FF.toInt(), 0xFFFFFFFF.toInt(), 36, 0xFFFF9F43.toInt(), panelMid = 0xFF2C2462.toInt())
    val PHASES = listOf(MORNING, AFTERNOON, EVENING, NIGHT)

    /** The picker's entry for Daylight; [at] turns it into the phase for now. */
    val DAYLIGHT = AFTERNOON.copy(key = "daylight")

    /** Follows the wallpaper on Android 12+; this lavender is the fallback. */
    val WALLPAPER = Theme("wallpaper", false,
        0xFFEEE8FF.toInt(), 0xFFE3D9FB.toInt(), 0xFF1D1A2B.toInt(), 0xFF5E5874.toInt(),
        0xFF5B4BC4.toInt(), 0xFFFFFFFF.toInt(), 158, 0xFFB3261E.toInt())
    val MIDNIGHT = Theme("midnight", true,
        0xFF0F1230.toInt(), 0xFF1E2260.toInt(), 0xFFF5F3FF.toInt(), 0xFFAEABDD.toInt(),
        0xFF9D8CFF.toInt(), 0xFFFFFFFF.toInt(), 22, 0xFFFF9F43.toInt())
    val BUBBLEGUM = Theme("bubblegum", false,
        0xFFFFD3EA.toInt(), 0xFFE4D4FF.toInt(), 0xFF2A1240.toInt(), 0xFF6E4585.toInt(),
        0xFFB01F6B.toInt(), 0xFFFFFFFF.toInt(), 150, 0xFFB3261E.toInt())
    val MATCHA = Theme("matcha", false,
        0xFFEAF5DC.toInt(), 0xFFCDE6B4.toInt(), 0xFF17301A.toInt(), 0xFF425B3B.toInt(),
        0xFF2F6E32.toInt(), 0xFFFFFFFF.toInt(), 150, 0xFFB23A07.toInt())
    val SUNSET = Theme("sunset", false,
        0xFFFFC29F.toInt(), 0xFFFF8FB3.toInt(), 0xFF2B0A24.toInt(), 0xFF5E1E3E.toInt(),
        0xFF6A23A8.toInt(), 0xFFFFFFFF.toInt(), 150, 0xFF9E0F1B.toInt())
    val CHROME = Theme("chrome", false,
        0xFFEEF2F7.toInt(), 0xFFC3CEDD.toInt(), 0xFF0E1526.toInt(), 0xFF46526A.toInt(),
        0xFF2448D8.toInt(), 0xFFFFFFFF.toInt(), 170, 0xFFC8102E.toInt())

    /** What the picker offers, in order. */
    val THEMES = listOf(DAYLIGHT, WALLPAPER, MIDNIGHT, BUBBLEGUM, MATCHA, SUNSET, CHROME)
    const val THEME_KEY = "widget_theme"

    /** Unknown or unset: Daylight. */
    fun theme(key: String?): Theme = THEMES.firstOrNull { it.key == key } ?: DAYLIGHT

    private const val HOUR = 60 * 60_000L
    private const val DAY = 24 * HOUR
    /** Local hours at which Daylight changes: morning, afternoon, evening, night. */
    val PHASE_STARTS = intArrayOf(5, 12, 17, 21)

    private fun hourOf(now: Long, off: Long) = (Math.floorMod(now + off, DAY) / HOUR).toInt()

    fun phase(now: Long, off: Long): Theme = when (hourOf(now, off)) {
        in 5..11 -> MORNING
        in 12..16 -> AFTERNOON
        in 17..20 -> EVENING
        else -> NIGHT
    }

    /** The palette to draw now: Daylight resolves to its phase; every other palette is itself. */
    fun at(t: Theme, now: Long, off: Long): Theme = if (t.key == DAYLIGHT.key) phase(now, off) else t

    /** When Daylight next changes phase, so the widget can redraw then. */
    fun nextPhaseAt(now: Long, off: Long): Long {
        val dayStart = Math.floorDiv(now + off, DAY) * DAY - off
        return (PHASE_STARTS.map { dayStart + it * HOUR } + (dayStart + DAY + PHASE_STARTS[0] * HOUR))
            .first { it > now }
    }

    // ---- readability, so a new palette cannot ship unreadable ----

    private fun lum(c: Int): Double {
        fun ch(v: Int): Double { val s = v / 255.0; return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
        return 0.2126 * ch((c shr 16) and 0xFF) + 0.7152 * ch((c shr 8) and 0xFF) + 0.0722 * ch(c and 0xFF)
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
}

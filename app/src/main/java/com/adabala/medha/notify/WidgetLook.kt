package com.adabala.medha.notify

/**
 * Everything about the home-screen widget's look that is a DECISION rather
 * than drawing: the themes, what the ring counts, how loud a chip is, and the
 * one-line vibe. Pure Kotlin, so tools/tests/WidgetLookTest.kt checks it
 * without a device — including that every theme's text is readable.
 *
 * Colours here are resolved ARGB ints, sent to the launcher with
 * setColorFilter / setTextColor. That is safe ONLY because a theme is a fixed
 * palette with no light/dark variant: Medha and the launcher would resolve
 * the same values anyway. (The old themed widget could not do this, because
 * its surfaces followed the system theme.)
 */
object WidgetLook {

    /**
     * One palette. [hot] is for overdue and nothing else, in every theme, so
     * "this needs you" never depends on which theme is picked.
     */
    data class Theme(
        val key: String,
        val dark: Boolean,
        val panelTop: Int, val panelBottom: Int,
        val text: Int, val sub: Int,
        val accent: Int, val track: Int,
        val bubble: Int, val bubbleAlpha: Int,
        val hot: Int, val onHot: Int
    )

    val MIDNIGHT = Theme("midnight", true,
        0xFF0F1230.toInt(), 0xFF1E2260.toInt(), 0xFFF5F3FF.toInt(), 0xFFAEABDD.toInt(),
        0xFF9D8CFF.toInt(), 0xFF2C3170.toInt(), 0xFFFFFFFF.toInt(), 20,
        0xFFFF9F43.toInt(), 0xFF1A1030.toInt())
    val BUBBLEGUM = Theme("bubblegum", false,
        0xFFFFD3EA.toInt(), 0xFFE4D4FF.toInt(), 0xFF2A1240.toInt(), 0xFF6E4585.toInt(),
        0xFFD6287F.toInt(), 0xFFF2B8DA.toInt(), 0xFFFFFFFF.toInt(), 150,
        0xFFC22E0E.toInt(), 0xFFFFFFFF.toInt())
    val MATCHA = Theme("matcha", false,
        0xFFEAF5DC.toInt(), 0xFFCDE6B4.toInt(), 0xFF17301A.toInt(), 0xFF4F6B47.toInt(),
        0xFF2F7D32.toInt(), 0xFFBFDCA6.toInt(), 0xFFFFFFFF.toInt(), 150,
        0xFFB23A07.toInt(), 0xFFFFFFFF.toInt())
    val SUNSET = Theme("sunset", false,
        0xFFFFC29F.toInt(), 0xFFFF8FB3.toInt(), 0xFF2B0A24.toInt(), 0xFF6A2546.toInt(),
        0xFF7B2FBF.toInt(), 0x66FFFFFF, 0xFFFFFFFF.toInt(), 120,
        0xFFB3121F.toInt(), 0xFFFFFFFF.toInt())
    val CHROME = Theme("chrome", false,
        0xFFEEF2F7.toInt(), 0xFFC3CEDD.toInt(), 0xFF0E1526.toInt(), 0xFF4A5670.toInt(),
        0xFF2F5BFF.toInt(), 0xFFB6C2D4.toInt(), 0xFFFFFFFF.toInt(), 170,
        0xFFE5174F.toInt(), 0xFFFFFFFF.toInt())

    val THEMES = listOf(MIDNIGHT, BUBBLEGUM, MATCHA, SUNSET, CHROME)
    const val THEME_KEY = "widget_theme"

    fun theme(key: String?): Theme = THEMES.firstOrNull { it.key == key } ?: MIDNIGHT

    /** Sticker colours for an item's kind; vivid on every theme. */
    fun kindColor(kind: String): Int = when (kind) {
        "bill" -> 0xFFFFC93C.toInt()
        "event" -> 0xFF4CC9F0.toInt()
        "date" -> 0xFFB79CFF.toInt()
        "alert" -> 0xFFFF5D8F.toInt()
        "done" -> 0xFF2EC4B6.toInt()
        else -> 0xFFC9D1DE.toInt()
    }
    /** The icon on a sticker: dark on every kind colour above. */
    const val ON_STICKER = 0xFF15131F.toInt()

    /** Kinds the widget has a colour for; anything else reads as a note. */
    val KINDS = setOf("bill", "date", "event", "alert", "done", "note")

    fun kind(raw: String?): String = if (raw != null && raw in KINDS) raw else "note"

    /**
     * Every agenda item's due time, not just the rows that fit. A 2x2 shows
     * one row; its ring must still say "4 left today", or the one glance the
     * widget exists for undercounts the day.
     */
    fun ringDues(agenda: List<BriefPolicy.Section>): List<Long?> =
        agenda.flatMap { s -> s.items.map { it.dueAt } }

    /**
     * Chip wash per band, 0..255. Overdue is the only loud one, so the hot
     * colour on the home screen always means the same thing.
     */
    fun chipAlpha(band: BriefPolicy.Band?): Int = when (band) {
        BriefPolicy.Band.OVERDUE -> 255
        BriefPolicy.Band.SOON -> 46
        BriefPolicy.Band.LATER -> 26
        null -> 0
    }

    /** The status line under the brand, worst news first. */
    enum class Vibe { OVERDUE, TODAY, CLEAR_LATER, EMPTY }

    fun vibe(leftToday: Int, overdue: Int, later: Int): Pair<Vibe, Int> = when {
        overdue > 0 -> Vibe.OVERDUE to overdue
        leftToday > 0 -> Vibe.TODAY to leftToday
        later > 0 -> Vibe.CLEAR_LATER to later
        else -> Vibe.EMPTY to 0
    }

    // ---- readability, so a new theme cannot ship unreadable ----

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

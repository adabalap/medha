package com.adabala.medha.notify

/**
 * Everything about the home-screen widget that is a DECISION rather than
 * drawing: the palettes, what the status chip says, what the hero shows and
 * how it is labelled, and where things sit on the day strip. Pure Kotlin, so
 * tools/tests/WidgetLookTest.kt checks it without a device -- including that
 * every palette's text is readable.
 *
 * v0.28.0 design: a status chip, a hero card for the one thing to do next
 * (with Done), a slim strip of today, and compact rows. The ring and the
 * slogans are gone: every element either says something or does something.
 *
 * Colours are resolved ARGB ints sent with setColorFilter / setTextColor.
 * Safe because each palette is fixed (no light/dark variant): Medha and the
 * launcher would resolve the same values. The Wallpaper palette's static
 * values are its Android 8.1-11 fallback; on 12+ BriefWidgets swaps in the
 * system's wallpaper colours, which are global, so the same holds.
 */
object WidgetLook {

    /** One palette. [hot] means overdue or stale and nothing else, in every palette. */
    data class Theme(
        val key: String,
        val dark: Boolean,
        val panelTop: Int, val panelBottom: Int,
        val text: Int, val sub: Int,
        val accent: Int, val track: Int,
        /** The hero card: [card] at [cardAlpha] over the panel. */
        val card: Int, val cardAlpha: Int,
        val hot: Int
    )

    /** Follows the wallpaper on Android 12+; this lavender is the fallback. */
    val WALLPAPER = Theme("wallpaper", false,
        0xFFEEE8FF.toInt(), 0xFFE3D9FB.toInt(), 0xFF1D1A2B.toInt(), 0xFF5E5874.toInt(),
        0xFF5B4BC4.toInt(), 0xFFD4CCF5.toInt(), 0xFFFFFFFF.toInt(), 158,
        0xFFB3261E.toInt())
    val MIDNIGHT = Theme("midnight", true,
        0xFF0F1230.toInt(), 0xFF1E2260.toInt(), 0xFFF5F3FF.toInt(), 0xFFAEABDD.toInt(),
        0xFF9D8CFF.toInt(), 0xFF2C3170.toInt(), 0xFFFFFFFF.toInt(), 22,
        0xFFFF9F43.toInt())
    val BUBBLEGUM = Theme("bubblegum", false,
        0xFFFFD3EA.toInt(), 0xFFE4D4FF.toInt(), 0xFF2A1240.toInt(), 0xFF6E4585.toInt(),
        0xFFB01F6B.toInt(), 0xFFF2B8DA.toInt(), 0xFFFFFFFF.toInt(), 150,
        0xFFB3261E.toInt())
    val MATCHA = Theme("matcha", false,
        0xFFEAF5DC.toInt(), 0xFFCDE6B4.toInt(), 0xFF17301A.toInt(), 0xFF4F6B47.toInt(),
        0xFF2F6E32.toInt(), 0xFFBFDCA6.toInt(), 0xFFFFFFFF.toInt(), 150,
        0xFFB23A07.toInt())
    val SUNSET = Theme("sunset", false,
        0xFFFFC29F.toInt(), 0xFFFF8FB3.toInt(), 0xFF2B0A24.toInt(), 0xFF5E1E3E.toInt(),
        0xFF6A23A8.toInt(), 0x66FFFFFF, 0xFFFFFFFF.toInt(), 150,
        0xFF9E0F1B.toInt())
    val CHROME = Theme("chrome", false,
        0xFFEEF2F7.toInt(), 0xFFC3CEDD.toInt(), 0xFF0E1526.toInt(), 0xFF46526A.toInt(),
        0xFF2448D8.toInt(), 0xFFB6C2D4.toInt(), 0xFFFFFFFF.toInt(), 170,
        0xFFC8102E.toInt())

    val THEMES = listOf(WALLPAPER, MIDNIGHT, BUBBLEGUM, MATCHA, SUNSET, CHROME)
    const val THEME_KEY = "widget_theme"

    /** Unknown or unset: Wallpaper, which blends with whatever home screen it lands on. */
    fun theme(key: String?): Theme = THEMES.firstOrNull { it.key == key } ?: WALLPAPER

    /**
     * A row's dot: the item's kind. Two tone sets, because one mid-tone was
     * invisible somewhere: a yellow bill dot on a pink panel. Deep tones on
     * light panels, bright ones on dark; each holds WCAG's 3:1 for graphics
     * on every palette (WidgetLookTest).
     */
    fun kindColor(kind: String, dark: Boolean): Int = if (dark) when (kind) {
        "bill" -> 0xFFFFC93C.toInt()
        "event" -> 0xFF4CC9F0.toInt()
        "date" -> 0xFFB79CFF.toInt()
        "alert" -> 0xFFFF6B9A.toInt()
        "done" -> 0xFF3DD9C5.toInt()
        else -> 0xFFA8B0C0.toInt()
    } else when (kind) {
        "bill" -> 0xFF6E4700.toInt()
        "event" -> 0xFF07577F.toInt()
        "date" -> 0xFF5A3FC0.toInt()
        "alert" -> 0xFF840E3C.toInt()
        "done" -> 0xFF00564B.toInt()
        else -> 0xFF485063.toInt()
    }

    val KINDS = setOf("bill", "date", "event", "alert", "done", "note")
    fun kind(raw: String?): String = if (raw != null && raw in KINDS) raw else "note"

    /** Every agenda item's due time, not just the rows that fit: the counts are the whole day. */
    fun ringDues(agenda: List<BriefPolicy.Section>): List<Long?> =
        agenda.flatMap { s -> s.items.map { it.dueAt } }

    // ------------------------------------------------------------ status chip

    enum class Status { STALE, OVERDUE, TODAY, CLEAR }

    /** Worst news first. Stale outranks everything: nothing else on the widget can be trusted. */
    fun status(stale: Boolean, overdue: Int, leftToday: Int): Pair<Status, Int> = when {
        stale -> Status.STALE to 0
        overdue > 0 -> Status.OVERDUE to overdue
        leftToday > 0 -> Status.TODAY to leftToday
        else -> Status.CLEAR to 0
    }

    // ------------------------------------------------------------------ hero

    enum class Hero {
        /** The next thing to do, with Done. */
        ITEM,
        /** The app feeding the brief has gone quiet; rows below may be out of date. */
        STALE,
        /** Nothing to do, but things are waiting under To review. */
        CLEAR_REVIEW,
        /** Nothing to do, and the app has recently confirmed it. */
        CLEAR,
        /** Nothing has ever been posted and no app beats: say how to get started. */
        EMPTY
    }

    fun hero(stale: Boolean, lines: Int, review: Int, heard: Boolean): Hero = when {
        stale -> Hero.STALE
        lines > 0 -> Hero.ITEM
        review > 0 -> Hero.CLEAR_REVIEW
        heard -> Hero.CLEAR
        else -> Hero.EMPTY
    }

    /** The hero's small label: why this item is the one shown. */
    enum class Eyebrow { OVERDUE, NEXT, COMING_UP, ANYTIME }

    fun eyebrow(band: BriefPolicy.Band?, dueAt: Long?, now: Long, offsetMs: Long): Eyebrow = when {
        band == BriefPolicy.Band.OVERDUE -> Eyebrow.OVERDUE
        dueAt == null -> Eyebrow.ANYTIME
        dayOf(dueAt, offsetMs) == dayOf(now, offsetMs) -> Eyebrow.NEXT
        else -> Eyebrow.COMING_UP
    }

    // ------------------------------------------------------------- day strip

    private const val HOUR = 60 * 60_000L
    private const val DAY = 24 * HOUR
    /** The strip starts at 06:00 unless now or an item is earlier. */
    const val STRIP_START_HOUR = 6

    private fun dayOf(t: Long, offsetMs: Long): Long = Math.floorDiv(t + offsetMs, DAY)

    data class Dot(val at: Float, val late: Boolean)
    data class Strip(val now: Float, val dots: List<Dot>)

    /**
     * Today, from 06:00 (or the first hour that matters, if earlier) to
     * midnight, in the phone's zone. Positions are 0..1. Items from earlier
     * days that are still open sit at the left edge, late. Items after today
     * are not on today's strip.
     */
    fun strip(dues: List<Long?>, now: Long, offsetMs: Long): Strip {
        val dayStart = dayOf(now, offsetMs) * DAY - offsetMs
        val dayEnd = dayStart + DAY
        val today = dues.filterNotNull().filter { it in dayStart until dayEnd }
        val firstHour = (listOf(now) + today).minOf { (it - dayStart) / HOUR }
        val start = dayStart + minOf(STRIP_START_HOUR.toLong(), firstHour) * HOUR
        val span = (dayEnd - start).toFloat()
        fun pos(t: Long) = ((t - start) / span).coerceIn(0f, 1f)
        val dots = dues.filterNotNull().mapNotNull { t ->
            when {
                t < dayStart -> Dot(0f, true)
                t < dayEnd -> Dot(pos(t), t < now)
                else -> null
            }
        }
        return Strip(pos(now), dots)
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

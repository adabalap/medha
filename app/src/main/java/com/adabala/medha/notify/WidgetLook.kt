package com.adabala.medha.notify

/**
 * The decisions behind the Mission control widget that are not drawing:
 * what the ring counts and how loud each row's chip is. Pure Kotlin, so
 * tools/tests/WidgetLookTest.kt checks it without a device.
 */
object WidgetLook {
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

    /** Tile wash behind the kind icon, 0..255. Quiet: the icon carries it. */
    const val TILE_ALPHA = 46

    /**
     * Chip wash per band, 0..255. Overdue is the only loud one, so saffron
     * on the home screen always means the same thing.
     */
    fun chipAlpha(band: BriefPolicy.Band?): Int = when (band) {
        BriefPolicy.Band.OVERDUE -> 64
        BriefPolicy.Band.SOON -> 40
        BriefPolicy.Band.LATER -> 22
        null -> 0
    }
}

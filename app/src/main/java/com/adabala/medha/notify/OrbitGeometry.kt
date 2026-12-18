package com.adabala.medha.notify

/**
 * Where each brief item sits on the orbit ring: today as a 24-hour circle.
 *
 * The brief's signature (Mission control direction, Dec 2026). Midnight is at
 * the top and the day runs clockwise. The part of the ring already lived is
 * drawn as an arc up to a "now" marker; what is still due today sits ON the
 * ring at its time; what is overdue sits OUTSIDE it, at the hour it was due;
 * later and undated items are counted, not drawn, because a ring of today
 * cannot place them honestly.
 *
 * Pure Kotlin, no Android imports: tools/tests/OrbitGeometryTest.kt runs
 * against this exact file, and the view (ui/OrbitRingView) only draws what
 * this returns.
 */
object OrbitGeometry {
    const val DAY_MS = 24L * 60 * 60 * 1000
    /** Marks closer than this are nudged apart, so two at 9:00 stay two dots. */
    const val MIN_GAP_DEG = 9f

    enum class Place { ON_RING, OUTSIDE }

    data class Mark(val index: Int, val angleDeg: Float, val place: Place)

    data class Layout(
        /** Where "now" is, clockwise from midnight at the top. */
        val nowDeg: Float,
        val marks: List<Mark>,
        /** Still due today: the number in the middle. */
        val leftToday: Int,
        val overdue: Int,
        /** Due after today, or with no date: counted under the ring. */
        val later: Int
    )

    /** Degrees clockwise from midnight for an instant, in the phone's local day. */
    fun angleOf(instant: Long, offsetMs: Long): Float {
        val local = Math.floorMod(instant + offsetMs, DAY_MS)
        return local.toFloat() / DAY_MS * 360f
    }

    fun layout(dues: List<Long?>, now: Long, offsetMs: Long): Layout {
        val dayStart = Math.floorDiv(now + offsetMs, DAY_MS) * DAY_MS - offsetMs
        val dayEnd = dayStart + DAY_MS
        val raw = ArrayList<Mark>()
        var left = 0; var over = 0; var later = 0
        dues.forEachIndexed { i, due ->
            when {
                due == null -> later++
                due < now -> { over++; raw += Mark(i, angleOf(due, offsetMs), Place.OUTSIDE) }
                due < dayEnd -> { left++; raw += Mark(i, angleOf(due, offsetMs), Place.ON_RING) }
                else -> later++
            }
        }
        return Layout(angleOf(now, offsetMs), spread(raw), left, over, later)
    }

    /**
     * Nudge marks on the same orbit apart by at least [MIN_GAP_DEG], keeping
     * their order around the ring. Each orbit is spread on its own: an
     * overdue dot outside the ring never pushes a dot on it.
     */
    fun spread(marks: List<Mark>): List<Mark> =
        marks.groupBy { it.place }.flatMap { (_, group) ->
            val sorted = group.sortedWith(compareBy({ it.angleDeg }, { it.index }))
            var last = Float.NEGATIVE_INFINITY
            sorted.map { m ->
                val a = maxOf(m.angleDeg, last + MIN_GAP_DEG)
                last = a
                m.copy(angleDeg = a % 360f)
            }
        }.sortedBy { it.index }
}

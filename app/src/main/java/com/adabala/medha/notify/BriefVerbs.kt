package com.adabala.medha.notify

import java.util.Calendar
import java.util.TimeZone

/**
 * What a person can do to a brief item from where they see it, and how the
 * answer travels back to the app that owns the item.
 *
 * WHY: Medha used to keep its own "dismissed" list, which the owning app
 * never heard about: the item stayed open in Quicksilver, kept being posted,
 * and Medha kept hiding it -- two versions of the truth. Now a tap records a
 * verb against the item's id, the owner collects it (GET /brief/actions),
 * applies it where the item really lives, posts its new brief and acks.
 * Until the ack, Medha hides the item so the tap feels instant; after it, the
 * owner's brief is the only word.
 *
 * Pure Kotlin; tools/tests/BriefVerbsTest.kt.
 */
object BriefVerbs {
    const val DONE = "done"
    const val SNOOZE = "snooze"
    /** The app inferred a task that is not one. Also feedback on extraction. */
    const val NOT_TASK = "not_task"
    /** A to-review item confirmed: it becomes a real commitment. */
    const val ACCEPT = "accept"
    val ALL = listOf(DONE, SNOOZE, NOT_TASK, ACCEPT)

    fun valid(verb: String?): Boolean = verb in ALL

    data class Pending(val clientId: String, val itemId: String, val verb: String, val until: Long? = null)

    /**
     * Sections as a person should see them while their taps are in flight:
     * done / not-a-task / snoozed items hidden, accepted ones promoted to
     * committed. Items without an id cannot be acted on and pass through.
     */
    fun apply(sections: List<BriefPolicy.Section>, pending: List<Pending>, now: Long): List<BriefPolicy.Section> {
        if (pending.isEmpty()) return sections
        val by = pending.associateBy { it.clientId + "\u0000" + it.itemId }
        return sections.map { s ->
            s.copy(items = s.items.mapNotNull { item ->
                val p = item.id?.let { by[s.clientId + "\u0000" + it] } ?: return@mapNotNull item
                when (p.verb) {
                    ACCEPT -> item.copy(committed = true)
                    SNOOZE -> if (p.until != null && p.until <= now) item else null
                    else -> null
                }
            })
        }
    }

    enum class Snooze { LATER_TODAY, TOMORROW, WEEKEND }

    /**
     * When a snooze ends, in the phone's zone.
     * Later today: three hours, but not past 21:00 (then tomorrow morning).
     * Tomorrow: 09:00 tomorrow. Weekend: Saturday 10:00 (next week's if today
     * is already Saturday or Sunday).
     */
    fun until(choice: Snooze, now: Long, zone: TimeZone = TimeZone.getDefault()): Long {
        val c = Calendar.getInstance(zone).apply { timeInMillis = now }
        fun at(daysAhead: Int, hour: Int): Long = Calendar.getInstance(zone).apply {
            timeInMillis = now
            add(Calendar.DAY_OF_YEAR, daysAhead)
            set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return when (choice) {
            Snooze.LATER_TODAY -> {
                val later = now + 3 * 60 * 60_000L
                if (later <= at(0, 21)) later else at(1, 9)
            }
            Snooze.TOMORROW -> at(1, 9)
            Snooze.WEEKEND -> {
                val dow = c.get(Calendar.DAY_OF_WEEK)
                val ahead = when (dow) {
                    Calendar.SATURDAY -> 7
                    Calendar.SUNDAY -> 6
                    else -> Calendar.SATURDAY - dow
                }
                at(ahead, 10)
            }
        }
    }

    /**
     * The one-tap snooze on a notification: an hour, for a timed item due
     * today while there is evening left (before 22:00); otherwise tomorrow
     * at 09:00.
     */
    fun quickSnooze(dueAt: Long?, now: Long, zone: TimeZone = TimeZone.getDefault()): Long {
        fun cal(t: Long) = Calendar.getInstance(zone).apply { timeInMillis = t }
        val inHour = now + 60 * 60_000L
        val today = cal(now)
        val sameDay = dueAt != null && cal(dueAt).let {
            it.get(Calendar.YEAR) == today.get(Calendar.YEAR) &&
                it.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR)
        }
        val h = cal(inHour)
        val stillToday = h.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR) && h.get(Calendar.HOUR_OF_DAY) < 22
        return if (sameDay && stillToday) inHour else until(Snooze.TOMORROW, now, zone)
    }
}

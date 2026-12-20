package com.adabala.medha.notify

/**
 * Notifications that should appear at a time, not when the client happened
 * to post them.
 *
 * WHY: Quicksilver used to post "Dentist at 2:50 PM" whenever its pass first
 * saw "today" -- often the morning -- and then never again. Now a client
 * sends `at`, Medha keeps the alert and shows it then. One alarm, for the
 * earliest pending alert, so the phone wakes once per alert, not per client.
 *
 * Pure Kotlin; tools/tests/AlertPlanTest.kt.
 */
object AlertPlan {
    /** Anything due within this is shown now rather than scheduled. */
    const val NOW_SLACK_MS = 60_000L
    /** Further ahead than this is refused: the client will post it again. */
    const val MAX_AHEAD_MS = 8L * 24 * 60 * 60_000L
    const val MAX_PENDING = 100

    data class Pending(val clientId: String, val id: String, val at: Long)

    enum class Decision { NOW, LATER, TOO_FAR }

    fun decide(at: Long?, now: Long): Decision = when {
        at == null || at <= now + NOW_SLACK_MS -> Decision.NOW
        at > now + MAX_AHEAD_MS -> Decision.TOO_FAR
        else -> Decision.LATER
    }

    /** Due now: show these. */
    fun due(pending: List<Pending>, now: Long): List<Pending> =
        pending.filter { it.at <= now + NOW_SLACK_MS }.sortedBy { it.at }

    /** When to wake next, or null when nothing waits. */
    fun nextWake(pending: List<Pending>, now: Long): Long? =
        pending.filter { it.at > now + NOW_SLACK_MS }.minOfOrNull { it.at }
}

package com.adabala.medha.notify

/**
 * Which of a client's notifications are on the phone right now, and which
 * the user swiped away. Pure Kotlin; tools/tests/NotifyLedgerTest.kt.
 *
 * WHY: a client remembers what it posted and does not post the same thing
 * twice. But Android drops notifications behind its back — a reboot, a
 * force-stop, an update — and the client kept believing they were showing,
 * so a bill due today simply never came back. A client that re-posts
 * everything on a timer has the opposite fault: what the user swiped away
 * reappears. Medha is the only party that can tell the two apart, because
 * only Medha gets the swipe (the notification's delete intent). So it keeps
 * the swipes and answers GET /notify/active with all three states.
 */
object NotifyLedger {
    const val MAX_IDS = 50
    const val MAX_ID_LEN = 128
    /** Swipes remembered at most; the oldest go first. */
    const val MAX_SWIPES = 200

    fun key(clientId: String, id: String) = "$clientId/$id"

    /** `?ids=a,b,c` → distinct, trimmed, bounded. */
    fun parseIds(raw: String?): List<String> =
        (raw ?: "").split(',').map { it.trim() }
            .filter { it.isNotEmpty() && it.length <= MAX_ID_LEN }
            .distinct().take(MAX_IDS)

    fun decode(stored: String?): List<String> =
        (stored ?: "").split('\n').filter { it.isNotEmpty() }

    fun encode(swipes: List<String>): String = swipes.joinToString("\n")

    /** Record a swipe; newest last, bounded. */
    fun swiped(swipes: List<String>, key: String): List<String> =
        (swipes.filter { it != key } + key).takeLast(MAX_SWIPES)

    /** Posting or cancelling again ends what a swipe said about it. */
    fun forget(swipes: List<String>, key: String): List<String> = swipes.filter { it != key }

    data class Report(
        val showing: List<String>,
        val swiped: List<String>,
        val gone: List<String>,
        /** Held by Medha for later (v0.28.0); showing includes these too. */
        val scheduled: List<String> = emptyList()
    )

    /**
     * [isShowing] answers for one id (Medha maps it to the platform's
     * notification id). Showing wins over a stale swipe record: if it is on
     * the screen, it is on the screen.
     */
    fun report(clientId: String, ids: List<String>, swipes: List<String>, isShowing: (String) -> Boolean): Report {
        val sw = swipes.toHashSet()
        val showing = ArrayList<String>(); val swiped = ArrayList<String>(); val gone = ArrayList<String>()
        for (id in ids) when {
            isShowing(id) -> showing += id
            key(clientId, id) in sw -> swiped += id
            else -> gone += id
        }
        return Report(showing, swiped, gone)
    }
}

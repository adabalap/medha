package com.adabala.medha.notify

/**
 * Whether the apps that feed the brief are still talking to Medha.
 *
 * WHY: a brief section expires after its TTL, and before this, an expired
 * brief and an empty one looked the same -- the widget said "all clear"
 * while Quicksilver was down and a bill was due. A to-do surface that turns
 * green when it breaks teaches you to stop looking at it.
 *
 * A client that sends heartbeats (POST /widget/heartbeat, or any brief post)
 * is judged on them: silent for [STALE_MISSES] intervals, and the brief says
 * so instead of claiming the day is clear. A client that never beat is not
 * judged at all, so older clients behave exactly as before.
 *
 * Pure Kotlin; tools/tests/BriefLivenessTest.kt.
 */
object BriefLiveness {
    const val MIN_EVERY_MS = 60_000L
    const val MAX_EVERY_MS = 6 * 60 * 60_000L
    const val DEFAULT_EVERY_MS = 10 * 60_000L
    const val STALE_MISSES = 3
    /** Never stale sooner than this, so one slow pass is not an alarm. */
    const val MIN_STALE_MS = 15 * 60_000L
    const val MAX_CLIENTS = 20

    data class Beat(val clientId: String, val at: Long, val everyMs: Long)

    sealed class State {
        /** Nobody has ever beaten: judge nothing, behave as before. */
        object Unknown : State()
        /** Every beating client is on time. */
        data class Fresh(val nextStaleAt: Long) : State()
        /** [clientId] has gone quiet; [since] is its last beat. */
        data class Stale(val clientId: String, val since: Long) : State()
    }

    fun everyMs(seconds: Long?): Long =
        ((seconds ?: (DEFAULT_EVERY_MS / 1000)) * 1000).coerceIn(MIN_EVERY_MS, MAX_EVERY_MS)

    fun staleAt(b: Beat): Long = b.at + maxOf(STALE_MISSES * b.everyMs, MIN_STALE_MS)

    /** The longest-silent stale client wins: it is the one to name. */
    fun state(beats: List<Beat>, now: Long): State {
        if (beats.isEmpty()) return State.Unknown
        val stale = beats.filter { now >= staleAt(it) }.minByOrNull { it.at }
        return if (stale != null) State.Stale(stale.clientId, stale.at)
        else State.Fresh(beats.minOf { staleAt(it) })
    }

    /** Record a beat: one per client, newest wins, bounded. */
    fun beat(beats: List<Beat>, b: Beat): List<Beat> =
        (beats.filter { it.clientId != b.clientId } + b).sortedBy { it.at }.takeLast(MAX_CLIENTS)

    fun forget(beats: List<Beat>, clientId: String): List<Beat> = beats.filter { it.clientId != clientId }

    fun encode(beats: List<Beat>): String = beats.joinToString("\n") { "${it.clientId}\t${it.at}\t${it.everyMs}" }

    fun decode(raw: String?): List<Beat> = (raw ?: "").split('\n').mapNotNull { line ->
        val p = line.split('\t')
        if (p.size != 3 || p[0].isEmpty()) return@mapNotNull null
        val at = p[1].toLongOrNull() ?: return@mapNotNull null
        val every = p[2].toLongOrNull() ?: return@mapNotNull null
        Beat(p[0], at, every.coerceIn(MIN_EVERY_MS, MAX_EVERY_MS))
    }
}

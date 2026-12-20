package com.adabala.medha.notify

import org.json.JSONArray
import org.json.JSONObject

/**
 * A Done from the brief screen (swipe, or the long-press menu) is held for a
 * few seconds before it is recorded, so the Snackbar's Undo can take it back
 * (v0.32.0 for the widget; since v0.33.0 the widget opens items and the brief
 * screen is where things are done). A Done that reaches the owning app cannot
 * be recalled: the app acts on it.
 *
 * While held, the row leaves the brief and reads "Done" on the widget. When
 * [HOLD_MS] has passed the tick is committed through BriefLife.act. Undo
 * drops it; nothing was ever sent.
 *
 * A notification's Done button is a deliberate two-step (pull down, then
 * tap) and stays immediate.
 *
 * Pure over a JSON string so the harness runs it; the store is a prefs key.
 */
object BriefUndo {
    const val HOLD_MS = 6_000L

    data class Held(val client: String, val item: String, val at: Long)

    fun parse(raw: String?): List<Held> = runCatching {
        val a = JSONObject(raw ?: "{}").optJSONArray("held") ?: return@runCatching emptyList<Held>()
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val c = o.optString("c", ""); val it = o.optString("i", "")
            if (c.isBlank() || it.isBlank()) null else Held(c, it, o.optLong("t", 0L))
        }
    }.getOrDefault(emptyList())

    fun write(held: List<Held>): String = JSONObject().put("held", JSONArray().apply {
        held.forEach { put(JSONObject().put("c", it.client).put("i", it.item).put("t", it.at)) }
    }).toString()

    /** Hold a tick; a second tick on the same item restarts its hold. */
    fun hold(raw: String?, client: String, item: String, now: Long): String =
        write(parse(raw).filterNot { it.client == client && it.item == item } + Held(client, item, now))

    /** Take a tick back. */
    fun undo(raw: String?, client: String, item: String): String =
        write(parse(raw).filterNot { it.client == client && it.item == item })

    /** Whether this item is being held (its row shows Done · Undo). */
    fun isHeld(raw: String?, client: String, item: String, now: Long): Boolean =
        parse(raw).any { it.client == client && it.item == item && now - it.at < HOLD_MS }

    /** The ticks whose hold is over, to commit now, and what stays held. */
    fun due(raw: String?, now: Long): Pair<List<Held>, String> {
        val (over, still) = parse(raw).partition { now - it.at >= HOLD_MS }
        return over to write(still)
    }

    /** When the next hold ends, or null if nothing is held. */
    fun nextAt(raw: String?): Long? = parse(raw).minOfOrNull { it.at + HOLD_MS }
}

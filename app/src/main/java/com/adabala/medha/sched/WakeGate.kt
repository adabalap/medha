package com.adabala.medha.sched

/**
 * Keeps the CPU awake only while the model is working.
 *
 * Medha used to take a partial wake lock when its service started and hold it
 * for up to 12 hours, busy or not: the phone could not sleep for as long as
 * Medha ran, which is all day. A request only needs the CPU while the engine
 * is actually generating (a long answer with the screen off must not stall
 * halfway), and a model load while it loads. Waiting in the queue, or for the
 * phone to cool down or charge, needs nothing.
 *
 * Reference-counted so overlapping holders (a model load and the request that
 * waits for it) share one lock: it goes on at the first [acquire] and off at
 * the last [release]. [hold] does the real work -- the service hands in a
 * PowerManager wake lock; tests hand in a recorder. Pure Kotlin, so
 * tools/tests/WakeGateTest.kt runs against this exact file.
 */
class WakeGate(private val hold: (Boolean) -> Unit) {
    private var holders = 0

    /** How many holders are inside right now. */
    val count: Int
        @Synchronized get() = holders

    @Synchronized
    fun acquire() {
        if (holders++ == 0) runCatching { hold(true) }
    }

    /** Extra releases are ignored, so a double close can't switch off someone else's hold. */
    @Synchronized
    fun release() {
        if (holders == 0) return
        if (--holders == 0) runCatching { hold(false) }
    }

    /** Runs [block] holding the gate, released however it ends. */
    inline fun <T> held(block: () -> T): T {
        acquire()
        try { return block() } finally { release() }
    }

    /** Service shutdown: drop every hold at once. */
    @Synchronized
    fun releaseAll() {
        if (holders > 0) { holders = 0; runCatching { hold(false) } }
    }

    companion object {
        /**
         * The platform lock is also given this timeout, so a holder that never
         * releases (a native call that wedges) cannot keep the phone awake for
         * more than this. Longer than any one request's own timeout.
         */
        const val SAFETY_CAP_MS = 30L * 60 * 1000

        /** For code with nothing to keep awake (and the JVM tests). */
        val NONE = WakeGate { }
    }
}

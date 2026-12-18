/**
 * Standalone JVM test for [com.adabala.medha.sched.WakeGate], against the real
 * source file. The wake lock must be on exactly while something is inside the
 * gate, and off the rest of the time: Medha used to hold it for 12 hours from
 * service start, so the phone never slept.
 *
 * Run with: tools/tests/run.sh
 */
import com.adabala.medha.sched.WakeGate

private var failures = 0
private var total = 0

private fun check(label: String, condition: Boolean) {
    total++
    if (!condition) { failures++; println("FAIL: $label") }
}

fun main() {
    val calls = mutableListOf<Boolean>()
    val gate = WakeGate { on -> calls += on }

    check("starts off: nothing is held until someone needs the CPU", calls.isEmpty() && gate.count == 0)

    gate.acquire()
    check("the first holder turns the lock on", calls == listOf(true))
    gate.acquire()
    check("a second, overlapping holder does not take it again", calls == listOf(true) && gate.count == 2)
    gate.release()
    check("the lock stays on while one holder remains", calls == listOf(true))
    gate.release()
    check("the last holder turns it off", calls == listOf(true, false) && gate.count == 0)

    gate.release()
    check("an extra release is ignored (no negative count, no second off)", calls == listOf(true, false) && gate.count == 0)

    calls.clear()
    val out = gate.held { "answer" }
    check("held { } returns the block's value and releases", out == "answer" && calls == listOf(true, false))

    calls.clear()
    val thrown = runCatching { gate.held<Unit> { error("native call failed") } }.exceptionOrNull()
    check("held { } releases when the block throws, and rethrows", thrown is IllegalStateException && calls == listOf(true, false) && gate.count == 0)

    calls.clear()
    gate.acquire(); gate.acquire(); gate.acquire()
    gate.releaseAll()
    check("releaseAll turns it off once, whatever the count", calls == listOf(true, false) && gate.count == 0)
    gate.release()
    check("…and later releases stay harmless", calls == listOf(true, false))

    var boom = 0
    val failing = WakeGate { boom++; throw RuntimeException("platform refused") }
    failing.acquire(); failing.release()
    check("a platform error turning the lock on or off never breaks the caller", boom == 2 && failing.count == 0)

    // Many threads in and out: on and off alternate and it ends off.
    val seq = java.util.Collections.synchronizedList(mutableListOf<Boolean>())
    val g2 = WakeGate { on -> seq += on }
    val threads = (1..8).map { Thread { repeat(500) { g2.held { Thread.yield() } } } }
    threads.forEach { it.start() }; threads.forEach { it.join() }
    val alternates = seq.zipWithNext().all { (a, b) -> a != b }
    check("under concurrency: ends released, and on/off strictly alternate (${seq.size} switches)",
        g2.count == 0 && seq.isNotEmpty() && seq.first() && !seq.last() && alternates)

    check("the safety cap outlasts a request but not a night (30 min)", WakeGate.SAFETY_CAP_MS == 30L * 60 * 1000)

    println("WakeGateTest: ${total - failures}/$total passed")
    if (failures > 0) kotlin.system.exitProcess(1)
}

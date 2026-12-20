/**
 * Standalone JVM test for [com.adabala.medha.notify.NotifyLedger]: telling
 * a notification Android dropped from one the user swiped away.
 *
 * Run with: tools/tests/run.sh
 */
import com.adabala.medha.notify.NotifyLedger

private var failures = 0
private var total = 0
private fun check(label: String, condition: Boolean) {
    total++
    if (!condition) { failures++; println("FAIL: $label") }
}

fun main() {
    check("ids are trimmed, de-duplicated, blanks dropped",
        NotifyLedger.parseIds(" a, b,,a ,c") == listOf("a", "b", "c"))
    check("no ids parameter is no ids", NotifyLedger.parseIds(null).isEmpty())
    check("overlong ids are refused", NotifyLedger.parseIds("x".repeat(129) + ",ok") == listOf("ok"))
    check("at most 50 ids", NotifyLedger.parseIds((1..80).joinToString(",")).size == NotifyLedger.MAX_IDS)

    var sw = NotifyLedger.swiped(emptyList(), "hg/a")
    sw = NotifyLedger.swiped(sw, "hg/b")
    sw = NotifyLedger.swiped(sw, "hg/a")
    check("a second swipe moves to the end, not a duplicate", sw == listOf("hg/b", "hg/a"))
    check("encode/decode round trip", NotifyLedger.decode(NotifyLedger.encode(sw)) == sw)
    check("decode of nothing is nothing", NotifyLedger.decode(null).isEmpty() && NotifyLedger.decode("").isEmpty())
    check("forget removes only that key", NotifyLedger.forget(sw, "hg/a") == listOf("hg/b"))
    val many = (1..250).fold(emptyList<String>()) { acc, i -> NotifyLedger.swiped(acc, "c/$i") }
    check("swipes are bounded, oldest dropped", many.size == NotifyLedger.MAX_SWIPES && many.first() == "c/51" && many.last() == "c/250")

    val r = NotifyLedger.report("hg", listOf("live", "swept", "dropped"), listOf("hg/swept", "other/dropped")) { it == "live" }
    check("showing is showing", r.showing == listOf("live"))
    check("a swiped id is swiped", r.swiped == listOf("swept"))
    check("dropped by Android is gone, so the client re-posts it", r.gone == listOf("dropped"))
    check("another client's swipe does not count", "dropped" !in r.swiped)
    val again = NotifyLedger.report("hg", listOf("swept"), listOf("hg/swept")) { true }
    check("on screen beats a stale swipe record", again.showing == listOf("swept") && again.swiped.isEmpty())

    println("NotifyLedgerTest: ${total - failures}/$total passed")
    if (failures > 0) kotlin.system.exitProcess(1)
}

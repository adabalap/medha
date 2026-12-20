// BriefUndo: a widget tick is held a few seconds so it can be taken back.
import com.adabala.medha.notify.BriefUndo

private var total = 0
private var failures = 0
private fun check(label: String, condition: Boolean, got: String = "") {
    total++
    if (!condition) { failures++; println("FAIL: $label" + if (got.isNotEmpty()) "  (got: $got)" else "") }
}

fun main() {
    val t0 = 1_800_000_000_000L
    var s = BriefUndo.hold(null, "hg", "act-1", t0)
    check("a tick is held", BriefUndo.isHeld(s, "hg", "act-1", t0 + 1_000))
    check("…only that item", !BriefUndo.isHeld(s, "hg", "act-2", t0 + 1_000) && !BriefUndo.isHeld(s, "other", "act-1", t0 + 1_000))
    check("…and not after the hold", !BriefUndo.isHeld(s, "hg", "act-1", t0 + BriefUndo.HOLD_MS))
    check("nothing is due during the hold", BriefUndo.due(s, t0 + 5_999).first.isEmpty())
    val (due, rest) = BriefUndo.due(s, t0 + BriefUndo.HOLD_MS)
    check("after the hold it is due, once", due.map { it.item } == listOf("act-1") && BriefUndo.parse(rest).isEmpty())
    check("Undo takes it back: nothing to send", BriefUndo.due(BriefUndo.undo(s, "hg", "act-1"), t0 + 60_000).first.isEmpty())
    s = BriefUndo.hold(s, "hg", "act-2", t0 + 2_000)
    check("two holds, each its own clock", BriefUndo.due(s, t0 + 6_500).first.map { it.item } == listOf("act-1"))
    check("next hold end is the earliest", BriefUndo.nextAt(s) == t0 + BriefUndo.HOLD_MS)
    s = BriefUndo.hold(s, "hg", "act-1", t0 + 4_000)
    check("ticking again restarts its hold (no duplicate)", BriefUndo.parse(s).count { it.item == "act-1" } == 1 &&
        BriefUndo.due(s, t0 + 6_500).first.isEmpty())
    check("undo of one leaves the other", BriefUndo.parse(BriefUndo.undo(s, "hg", "act-1")).map { it.item } == listOf("act-2"))
    check("a damaged store reads as empty, never a crash", BriefUndo.parse("{not json").isEmpty() && BriefUndo.nextAt("") == null)
    check("round trip keeps every field", BriefUndo.parse(BriefUndo.write(listOf(BriefUndo.Held("c", "i", 42L)))) == listOf(BriefUndo.Held("c", "i", 42L)))
    println("BriefUndoTest: ${total - failures}/$total passed")
    if (failures > 0) kotlin.system.exitProcess(1)
}

/**
 * Standalone JVM test for [com.adabala.medha.notify.WordingGuard]: the
 * model's warmer wording is shown only when it kept every fact.
 *
 * Run with: tools/tests/run.sh
 */
import com.adabala.medha.notify.WordingGuard

private var failures = 0
private var total = 0
private fun check(label: String, condition: Boolean) {
    total++
    if (!condition) { failures++; println("FAIL: $label") }
}

fun main() {
    val h = "Free until 4 PM"
    val s = "Then Sign the lease at 4 PM and Pick up the parcel at 7 PM."
    fun ok(nh: String, ns: String, od: Boolean = false, head: String = h, sub: String = s) = WordingGuard.keeps(head, sub, nh, ns, od)

    check("a faithful rewording passes", ok("You're free till 4 PM", "Then sign the lease at 4 PM, and pick up the parcel at 7 PM."))
    check("a changed time fails", !ok("You're free till 5 PM", "Then sign the lease at 5 PM, and pick up the parcel at 7 PM."))
    check("AM for PM fails", !ok("Free until 4 AM", "Then sign the lease at 4 AM and pick up the parcel at 7 PM."))
    check("a dropped time fails", !ok("Free until 4 PM", "Then sign the lease, and pick up the parcel later."))
    check("an invented number fails", !ok("Free until 4 PM", "Then sign the lease at 4 PM and pick up 2 parcels at 7 PM."))
    check("a dropped name fails", !ok("Free for now", "Waiting on someone for the form.", head = "Clear evening", sub = "Still waiting on Ravi for The rental form."))
    check("a kept name in another case passes", ok("A quiet evening", "Still waiting on ravi for the rental form.", head = "Clear evening", sub = "Still waiting on Ravi for The rental form."))
    check("a Telugu title must survive", !ok("1 thing for today", "Just one small thing.", head = "1 thing for today", sub = "పాలు కొనాలి."))
    check("and passes when it does", ok("1 thing today", "Remember: పాలు కొనాలి.", head = "1 thing for today", sub = "పాలు కొనాలి."))
    check("overdue must still read as late",
        !ok("A bill to sort", "Electricity bill from yesterday, then sign the lease at 4 PM.", od = true,
            head = "1 bill is overdue", sub = "Electricity bill was due yesterday. Next: Sign the lease at 4 PM."))
    check("and passes when it does",
        ok("1 bill is overdue", "Electricity was due yesterday; next, sign the lease at 4 PM.", od = true,
            head = "1 bill is overdue", sub = "Electricity bill was due yesterday. Next: Sign the lease at 4 PM."))
    check("a headline too long fails", !ok("You have a wonderfully free afternoon until 4 PM", s))
    check("blank fails", !ok("", s) && !ok(h, " "))

    check("parses two plain lines", WordingGuard.parse("Free till 4 PM\nThen the lease at 4 PM.") == ("Free till 4 PM" to "Then the lease at 4 PM."))
    check("strips labels, quotes and markdown", WordingGuard.parse("**Headline:** \"Free till 4 PM\"\n\nSentence: Then the lease.") == ("Free till 4 PM" to "Then the lease."))
    check("one line is not an answer", WordingGuard.parse("Free till 4 PM") == null)
    check("the prompt carries both lines verbatim", WordingGuard.prompt(h, s).endsWith("Headline: $h\nSentence: $s"))

    // ---- sense, not only facts (v0.32.0): the 20 Dec rewording that passed
    val ch = "Clear evening"; val cs = "6 things whenever you have a minute: Review your records and avail."
    check("a title fused into the count is refused (\"…and avail 6 things\")",
        !WordingGuard.keeps(ch, cs, "Evening Tasks", "Review your records and avail 6 things whenever you have a minute.", false, clear = true))
    check("…even with a clear headline", !WordingGuard.keeps(ch, cs, "A clear evening", "Review your records and avail 6 things whenever you have a minute.", false, clear = true))
    check("a clear evening may not become 'Evening Tasks'",
        !WordingGuard.keeps(ch, cs, "Evening Tasks", "6 things whenever you have a minute: Review your records and avail.", false, clear = true))
    check("a warm, faithful version still passes",
        WordingGuard.keeps(ch, cs, "A free evening", "6 things whenever you have a minute, starting with Review your records and avail.", false, clear = true))
    check("'Plus 6 things' is a proper join",
        WordingGuard.keeps(ch, cs, "Clear evening ahead", "Plus 6 things whenever you have a minute: Review your records and avail.", false, clear = true))
    check("a count opening the sentence is fine", WordingGuard.keeps("2 things for today", "Call Ravi and Pay rent.", "2 things today", "Call Ravi, then Pay rent.", false))

    println("WordingGuardTest: ${total - failures}/$total passed")
    if (failures > 0) kotlin.system.exitProcess(1)
}

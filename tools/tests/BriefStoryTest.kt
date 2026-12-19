/**
 * Standalone JVM test for [com.adabala.medha.notify.BriefStory]: the
 * headline answers "do I have to do anything now?" correctly in every state,
 * and the brief screen's lead sentences match their groups.
 *
 * Run with: tools/tests/run.sh
 */
import com.adabala.medha.notify.BriefStory
import com.adabala.medha.notify.BriefStory.Group
import com.adabala.medha.notify.BriefStory.Kind
import com.adabala.medha.notify.BriefStory.Thing

private var failures = 0
private var total = 0
private fun check(label: String, condition: Boolean, got: String = "") {
    total++
    if (!condition) { failures++; println("FAIL: $label" + if (got.isNotEmpty()) "\n      got: $got" else "") }
}

fun main() {
    val ist = (5 * 60 + 30) * 60_000L
    val min = 60_000L
    val h = 60 * min
    val day0 = 1797532200000L                 // a local (IST) midnight
    fun at(hh: Int, mm: Int = 0, d: Int = 0) = day0 + d * 24 * h + hh * h + mm * min
    fun s(things: List<Thing>, now: Long, heard: Boolean = true, review: Int = 0,
          stale: String? = null, since: Long? = null) =
        BriefStory.story(things, now, ist, stale, since, heard, review)

    val dentist = Thing("Dentist · Dr Rao", at(14, 50), "event")
    val lease = Thing("Sign the lease", at(16), "event")
    val parcel = Thing("Pick up the parcel", at(19), "event")
    val bill = Thing("Electricity bill · ₹1,240", at(0, 0, -1), "bill")
    val passport = Thing("Renew passport", at(0, 0, 5), "date")
    val form = Thing("The rental form", null, "note", waitingOn = "Ravi")
    val tickets = Thing("Book train tickets", null, "note")

    // ---- clock and words
    check("4 PM", BriefStory.clock(at(16), ist) == "4 PM")
    check("4:30 PM", BriefStory.clock(at(16, 30), ist) == "4:30 PM")
    check("noon and midnight", BriefStory.clock(at(12), ist) == "12 PM" && BriefStory.clock(at(0, 5), ist) == "12:05 AM")
    check("a short title keeps whole words", BriefStory.short("Check with the Vi service representative about it") == "Check with the Vi")
    check("the detail after a middle dot is dropped", BriefStory.short("Dentist · Dr Rao") == "Dentist")

    // ---- the headline, in order of what matters
    val st = s(listOf(dentist), at(13), stale = "Quicksilver", since = at(10, 10))
    check("stale first: says who and since when", st.kind == Kind.STALE && st.sub.contains("Quicksilver") && st.sub.contains("10:10 AM") && st.hot)

    val od = s(listOf(bill, lease), at(13))
    check("an overdue bill leads: '1 bill is overdue'", od.kind == Kind.OVERDUE && od.headline == "1 bill is overdue" && od.hot)
    check("it says when it was due and what is next", od.sub == "Electricity bill was due yesterday. Next: Sign the lease at 4 PM.", od.sub)
    val od2 = s(listOf(Thing("Call the bank", at(9), "event")), at(13))
    check("a timed item today whose time has passed is overdue too", od2.kind == Kind.OVERDUE && od2.headline == "1 thing is overdue"
        && od2.sub == "Call the bank was due at 9 AM. Nothing else today.", od2.sub)
    check("an all-day item today is not overdue at 1 PM", s(listOf(Thing("Pay rent", at(0), "date")), at(13)).kind == Kind.TODO)

    val soon = s(listOf(dentist, lease, parcel), at(14, 25))
    check("within the hour, it counts minutes", soon.kind == Kind.NEXT_SOON && soon.headline == "Dentist in 25 min", soon.headline)
    check("then what follows", soon.sub == "Then Sign the lease at 4 PM and Pick up the parcel at 7 PM.", soon.sub)
    check("minutes are never handed to the model", !soon.rewordable)
    check("at the minute itself: 'now'", s(listOf(dentist), at(14, 50) - 30_000).headline == "Dentist now")

    val free = s(listOf(lease, parcel, tickets), at(13, 40))
    check("more than an hour away: free until", free.kind == Kind.FREE_UNTIL && free.headline == "Free until 4 PM", free.headline)
    check("with the timed ones and the untimed count", free.sub == "Then Sign the lease at 4 PM and Pick up the parcel at 7 PM. Plus 1 thing any time.", free.sub)
    check("free-until may be reworded", free.rewordable)

    val todo = s(listOf(tickets, Thing("Collect the old SIM", null, "note"), Thing("Call mom", null, "note")), at(11))
    check("no times today: a count of what is for today", todo.kind == Kind.TODO && todo.headline == "3 things for today"
        && todo.sub == "Book train tickets and Collect the old SIM, and 1 more.", todo.sub)

    val tm = s(listOf(Thing("Dentist", at(9, 0, 1), "event"), passport), at(23, 55))
    check("nothing left today, something tomorrow", tm.kind == Kind.TOMORROW && tm.headline == "Clear for today"
        && tm.sub == "Tomorrow: Dentist at 9 AM.", tm.sub)

    check("clear evening, waiting on someone",
        s(listOf(form), at(19)).let { it.kind == Kind.CLEAR && it.headline == "Clear evening" && it.sub == "Still waiting on Ravi for The rental form." })
    check("clear, with things to review", s(emptyList(), at(9), review = 3).sub == "3 things to review in the brief.")
    check("late night, nothing at all", s(emptyList(), at(23, 30)).headline == "All done for today")
    check("clear, but something later this week", s(listOf(passport), at(10)).sub == "Next: Renew passport, in 5 days.")
    check("never heard and nothing posted: how to start, never 'clear'",
        s(emptyList(), at(10), heard = false).kind == Kind.EMPTY)
    check("waiting items never lead the headline", s(listOf(form, lease), at(13, 40)).headline == "Free until 4 PM")
    check("a guessed date is never a commitment", s(listOf(Thing("Maybe call", at(9), "event", dueInferred = true)), at(13)).kind == Kind.TODO)

    // ---- brief screen groups and leads
    check("groups: late, today, week, later, anytime, waiting",
        listOf(bill, lease, passport, Thing("x", at(0, 0, 20), "date"), tickets, form).map { BriefStory.groupOf(it, at(13), ist) } ==
            listOf(Group.NOW, Group.TODAY, Group.WEEK, Group.LATER, Group.ANYTIME, Group.WAITING))
    check("leads read as sentences", BriefStory.lead(Group.NOW, 1) == "Needs you now." && BriefStory.lead(Group.TODAY, 2) == "Today, 2 things.")
    check("waiting on one person names them", BriefStory.lead(Group.WAITING, 2, listOf("Ravi", "Ravi")) == "Waiting on Ravi.")
    check("waiting on several does not", BriefStory.lead(Group.WAITING, 2, listOf("Ravi", "the bank")) == "Waiting on others, 2 things.")
    check("review names the app", BriefStory.lead(Group.REVIEW, 3, app = "Quicksilver") == "3 things to review from Quicksilver.")

    println("BriefStoryTest: ${total - failures}/$total passed")
    if (failures > 0) kotlin.system.exitProcess(1)
}

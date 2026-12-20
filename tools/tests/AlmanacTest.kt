/**
 * Standalone JVM test for [com.adabala.medha.notify.Almanac]: sunrise, sunset,
 * tithi, tithi end and moon against PyEphem (computed for Hyderabad at the
 * centre of the Sun, -50', no refraction model -- the almanac convention), and
 * festivals against the dates Drik Panchang publishes.
 *
 * Run with: tools/tests/run.sh
 */
import com.adabala.medha.notify.Almanac
import com.adabala.medha.notify.Almanac.Festival
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

private var failures = 0
private var total = 0
private fun check(label: String, condition: Boolean, got: String = "") {
    total++
    if (!condition) { failures++; println("FAIL: $label" + if (got.isNotEmpty()) "\n      got: $got" else "") }
}

/** date, sunrise, sunset (minutes after local midnight), tithi index at sunrise, elongation, tithi end (minutes after that midnight), lit fraction */
private data class Fx(val date: String, val rise: Double, val set: Double, val tithi: Int, val elong: Double, val end: Double, val lit: Float)

fun main() {
    val ist = (5 * 60 + 30) * 60_000L
    fun start(d: String) = LocalDate.parse(d).atStartOfDay().toInstant(ZoneOffset.ofHoursMinutes(5, 30)).toEpochMilli()
    fun minsOf(ms: Long, d: String) = (ms - start(d)) / 60_000.0
    val fixtures = listOf(
        Fx("2026-12-20", 399.5, 1067.5, 10, 124.559, 1215.6, 0.784f),
        Fx("2026-12-21", 400.0, 1068.0, 11, 137.800, 1057.4, 0.870f),
        Fx("2027-01-14", 408.0, 1082.0, 5, 68.506, 839.7, 0.317f),
        Fx("2027-03-08", 388.7, 1105.4, 29, 355.915, 900.1, 0.001f),
        Fx("2027-04-07", 365.3, 1111.5, 0, 0.373, 1709.6, 0.000f),
        Fx("2027-06-21", 341.4, 1134.1, 16, 201.769, 636.3, 0.964f),
        Fx("2027-08-15", 357.8, 1123.2, 12, 155.119, 474.9, 0.954f),
        Fx("2027-09-04", 361.4, 1108.8, 3, 44.553, 746.9, 0.144f),
        Fx("2027-10-29", 372.1, 1067.3, 29, 353.075, 1147.1, 0.004f),
        Fx("2027-11-07", 375.7, 1063.5, 8, 97.534, 1764.8, 0.566f),
        Fx("2026-12-31", 404.4, 1073.4, 22, 273.116, 753.5, 0.473f),
    )
    var worstSun = 0.0; var worstEnd = 0.0; var worstLit = 0.0
    for (f in fixtures) {
        val day = Almanac.day(start(f.date), ist)
        val dr = kotlin.math.abs(minsOf(day.sunrise, f.date) - f.rise); val ds = kotlin.math.abs(minsOf(day.sunset, f.date) - f.set)
        worstSun = maxOf(worstSun, dr, ds)
        check("${f.date}: sunrise within 2 min", dr <= 2.0, "${minsOf(day.sunrise, f.date)} vs ${f.rise}")
        check("${f.date}: sunset within 2 min", ds <= 2.0, "${minsOf(day.sunset, f.date)} vs ${f.set}")
        // At a tithi boundary (within 0.3° of a 12° step) the index is a coin toss for any model.
        if ((f.elong % 12.0).let { it > 0.3 && it < 11.7 }) check("${f.date}: tithi at sunrise", day.tithi == f.tithi, "${day.tithi} vs ${f.tithi}")
        val de = kotlin.math.abs(minsOf(day.tithiEnds, f.date) - f.end); worstEnd = maxOf(worstEnd, de)
        check("${f.date}: tithi ends within 10 min", de <= 10.0, "${minsOf(day.tithiEnds, f.date)} vs ${f.end}")
        val lit = Almanac.moon(day.sunrise).first; worstLit = maxOf(worstLit, kotlin.math.abs((lit - f.lit).toDouble()))
        check("${f.date}: moon lit within 1%", kotlin.math.abs(lit - f.lit) <= 0.01f, "$lit vs ${f.lit}")
    }
    println("  worst: sun ${"%.2f".format(worstSun)} min, tithi end ${"%.2f".format(worstEnd)} min, moon ${"%.4f".format(worstLit)}")

    // ---- the next festival, for About today's jump (v0.31.2)
    val t0 = System.nanoTime()
    val next = Almanac.nextFestival(start("2026-12-20"), ist)
    val ms = (System.nanoTime() - t0) / 1e6
    check("next festival after 20 Dec 2026 exists", next != null)
    if (next != null) {
        val gap = ((next.first - start("2026-12-20")) / 86_400_000L).toInt()
        check("…is after the day itself", gap >= 1, "$gap")
        check("…and none in between", (1 until gap).none { Almanac.day(start("2026-12-20") + it * 86_400_000L, ist).festival != null })
        check("…is Bhogi or Sankranti in January 2027", next.second.festival?.en?.let { it.contains("Bhogi") || it.contains("Sankranti") } == true &&
            LocalDate.ofEpochDay((next.first + ist) / 86_400_000L).toString().startsWith("2027-01"), "${next.second.festival?.en} at +$gap days")
        // From the day before a festival, the jump lands on it.
        check("…from the day before, the jump is one day", Almanac.nextFestival(next.first - 86_400_000L, ist)?.first == next.first)
    }
    check("the jump is quick enough to run on tap (under 400 ms here)", ms < 400, "%.0f ms".format(ms))
    check("nothing within 0 days is null", Almanac.nextFestival(start("2026-12-20"), ist, within = 0) == null)

    // ---- today, by name
    val today = Almanac.day(start("2026-12-20"), ist)
    check("20 Dec 2026 is Shukla Ekadashi", today.tithiTe == "శుక్ల ఏకాదశి", today.tithiTe)
    check("…in Margashira", Almanac.MONTHS[today.month] == "మార్గశిరం", Almanac.MONTHS[today.month])
    check("…and Mukkoti (Vaikuntha) Ekadashi", today.festival == Festival.VAIKUNTHA_EKADASHI, today.festival.toString())
    check("the moon is growing and three-quarters lit", Almanac.moon(today.sunrise).let { it.second && it.first in 0.76f..0.80f })

    // ---- festivals against published dates (Drik Panchang; officeholidays for Telangana)
    val published = mapOf(
        "2026-12-20" to Festival.VAIKUNTHA_EKADASHI,
        "2027-01-14" to Festival.BHOGI, "2027-01-15" to Festival.SANKRANTI, "2027-01-16" to Festival.KANUMA,
        "2027-04-07" to Festival.UGADI, "2027-04-15" to Festival.RAMA_NAVAMI,
        "2027-09-04" to Festival.VINAYAKA_CHAVITHI,
        "2026-10-20" to Festival.VIJAYADASHAMI, "2027-10-09" to Festival.VIJAYADASHAMI,
        "2026-11-08" to Festival.DEEPAVALI, "2027-10-29" to Festival.DEEPAVALI)
    // Beyond the scan: nothing in the engine is a list, so a later year must come out right too.
    val later = mapOf("2028-09-27" to Festival.VIJAYADASHAMI, "2028-10-17" to Festival.DEEPAVALI)
    for ((d, fest) in later) {
        val got = Almanac.day(start(d), ist).festival
        check("$d is ${fest.en} (Drik Panchang)", got == fest, got.toString())
    }
    for ((d, fest) in published) {
        val got = Almanac.day(start(d), ist).festival
        check("$d is ${fest.en}", got == fest, got.toString())
    }
    // …and only on those days: scan Oct 2026 - Dec 2027, each festival once a year.
    val seen = HashMap<Festival, MutableList<String>>()
    var d = LocalDate.parse("2026-10-01")
    while (d.isBefore(LocalDate.parse("2027-12-31"))) {
        Almanac.day(start(d.toString()), ist).festival?.let { seen.getOrPut(it) { mutableListOf() } += d.toString() }
        d = d.plusDays(1)
    }
    for ((fest, days) in seen) {
        val expected = published.filterValues { it == fest }.keys.sorted()
        // Dhanurmasam comes round again in mid-Dec 2027, so the scan may find next year's Mukkoti Ekadashi too.
        val ok = if (fest == Festival.VAIKUNTHA_EKADASHI) days.first() == "2026-12-20" && days.drop(1).all { it >= "2027-12-16" }
                 else days == expected
        check("${fest.en} falls only on its published days in the scan", ok, days.toString())
    }

    check("names: Pournami and Amavasya stand alone; others carry their paksha",
        Almanac.tithiName(14) == "పౌర్ణమి" && Almanac.tithiName(29) == "అమావాస్య" && Almanac.tithiName(15) == "కృష్ణ పాడ్యమి")

    // ---- Rahu kalam (v0.32.0), against published Hyderabad times (vedicfeed, newkerala), ±3 min
    fun hm(ms: Long) = LocalDateTime.ofEpochSecond((ms + ist) / 1000, 0, ZoneOffset.UTC).let { it.hour * 60 + it.minute }
    fun wd(d: String) = LocalDate.parse(d).dayOfWeek.value % 7
    for ((d, from, to) in listOf(
        Triple("2026-12-15", 14 * 60 + 57, 16 * 60 + 21),   // Tue: 02:57-04:21 PM
        Triple("2026-12-24", 13 * 60 + 38, 15 * 60 + 2),    // Thu: 01:38-03:02 PM
        Triple("2026-12-31", 13 * 60 + 42, 15 * 60 + 5),    // Thu: 01:42-03:05 PM
        Triple("2026-12-10", 13 * 60 + 32, 14 * 60 + 55),   // Thu: 1:32-2:55 PM
        Triple("2026-12-09", 12 * 60 + 8, 13 * 60 + 31))) { // Wed: 12:08-1:31 PM
        val r = Almanac.rahu(Almanac.day(start(d), ist), wd(d))
        check("Rahu kalam $d", kotlin.math.abs(hm(r.first) - from) <= 3 && kotlin.math.abs(hm(r.second) - to) <= 3,
            "%02d:%02d-%02d:%02d".format(hm(r.first) / 60, hm(r.first) % 60, hm(r.second) / 60, hm(r.second) % 60))
    }
    val sun20 = Almanac.day(start("2026-12-20"), ist)
    val r20 = Almanac.rahu(sun20, 0)
    check("Sunday's Rahu kalam ends at sunset (the 8th part)", kotlin.math.abs(r20.second - sun20.sunset) < 2_000)
    check("Monday's is the 2nd part", Almanac.rahu(sun20, 1).first - sun20.sunrise == (sun20.sunset - sun20.sunrise) / 8)
    check("every weekday's window is an eighth of daylight, inside it", (0..6).all { w ->
        val (a, b) = Almanac.rahu(sun20, w); a >= sun20.sunrise && b <= sun20.sunset + 1 && kotlin.math.abs((b - a) - (sun20.sunset - sun20.sunrise) / 8) < 2 })

    println("AlmanacTest: ${total - failures}/$total passed")
    if (failures > 0) System.exit(1)
}

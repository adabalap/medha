package com.adabala.medha.notify

import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * The almanac line on the brief (v0.31.0): sunrise and sunset, the tithi and
 * when it ends, the moon, the Telugu lunar month and the day's festival --
 * computed on the phone, offline, for a place (Hyderabad by default).
 *
 * Positions follow Meeus, Astronomical Algorithms (2nd ed.): the Sun from
 * ch. 25 (low accuracy, ~0.01°), the Moon from ch. 47 with the 50 largest
 * longitude terms (~0.01-0.02°). The tithi is the Moon-Sun elongation in 12°
 * steps; at ~12.2°/day relative motion, 0.02° is about 2-3 minutes on a tithi
 * end. Sunrise/sunset use the centre of the Sun at -0.833° (refraction plus
 * semi-diameter), as almanacs do. tools/tests/AlmanacTest.kt checks every
 * value against PyEphem fixtures and every festival against published dates
 * (Drik Panchang).
 *
 * Festivals are found by their own rules -- lunar month, tithi, and the time
 * of day the tithi must hold (sunrise for Ugadi and Ekadashi, midday for
 * Rama Navami and Vinayaka Chavithi, afternoon for Vijayadashami, evening for
 * Deepavali), and the Sun's sidereal sign for Sankranti and Dhanurmasam --
 * so there is no list to go stale each year.
 *
 * Pure Kotlin: no Android, no network.
 */
object Almanac {

    data class Place(val lat: Double, val lon: Double)
    val HYDERABAD = Place(17.385, 78.4867)

    enum class Festival(val te: String, val en: String, val about: String) {
        VAIKUNTHA_EKADASHI("ముక్కోటి ఏకాదశి", "Mukkoti Ekadashi",
            "Vaikuntha Dwaram, the gate to the inner sanctum, opens at Vishnu temples. A fasting day; the fast is broken after sunrise tomorrow."),
        BHOGI("భోగి", "Bhogi", "The first day of Sankranti: the old goes into the morning bonfire."),
        SANKRANTI("మకర సంక్రాంతి", "Makara Sankranti", "The Sun enters Makara: the main day of the harvest festival."),
        KANUMA("కనుమ", "Kanuma", "The third day of Sankranti, for the cattle and the harvest."),
        UGADI("ఉగాది", "Ugadi", "The Telugu new year: Ugadi pachadi, six tastes for the year ahead."),
        RAMA_NAVAMI("శ్రీరామ నవమి", "Sri Rama Navami", "Rama's birth, on Chaitra Shukla Navami."),
        VINAYAKA_CHAVITHI("వినాయక చవితి", "Vinayaka Chavithi", "Ganesha's festival, on Bhadrapada Shukla Chaturthi."),
        VIJAYADASHAMI("విజయదశమి", "Vijayadashami", "The tenth day after Navaratri: a day to begin new things."),
        DEEPAVALI("దీపావళి", "Deepavali", "The festival of lights, on Ashvayuja Amavasya.")
    }

    data class Day(
        val sunrise: Long,
        val sunset: Long,
        /** 0..29 at sunrise: 0-14 Shukla Pratipada..Pournami, 15-29 Krishna Pratipada..Amavasya. */
        val tithi: Int,
        val tithiEnds: Long,
        /** Lunar month, amanta: 0 Chaitra .. 11 Phalguna. */
        val month: Int,
        val adhika: Boolean,
        val festival: Festival?
    ) {
        val tithiTe: String get() = tithiName(tithi)
    }

    /** Fraction of the Moon lit, and whether it is growing, at an instant. */
    fun moon(instant: Long): Pair<Float, Boolean> {
        val e = elongation(jd(instant))
        return ((1 - cos(rad(e))) / 2).toFloat() to (e < 180.0)
    }

    private val TITHI = arrayOf("పాడ్యమి", "విదియ", "తదియ", "చవితి", "పంచమి", "షష్ఠి", "సప్తమి",
        "అష్టమి", "నవమి", "దశమి", "ఏకాదశి", "ద్వాదశి", "త్రయోదశి", "చతుర్దశి")
    val MONTHS = arrayOf("చైత్రం", "వైశాఖం", "జ్యేష్ఠం", "ఆషాఢం", "శ్రావణం", "భాద్రపదం",
        "ఆశ్వయుజం", "కార్తీకం", "మార్గశిరం", "పుష్యం", "మాఘం", "ఫాల్గుణం")
    val WEEKDAYS = arrayOf("ఆదివారం", "సోమవారం", "మంగళవారం", "బుధవారం", "గురువారం", "శుక్రవారం", "శనివారం")

    fun tithiName(t: Int): String = when (t) {
        14 -> "పౌర్ణమి"
        29 -> "అమావాస్య"
        else -> (if (t < 15) "శుక్ల " else "కృష్ణ ") + TITHI[t % 15]
    }

    /**
     * The almanac for the local day that starts at [dayStart] (local midnight,
     * as epoch ms) with [off] the zone offset in ms.
     */
    fun day(dayStart: Long, off: Long, place: Place = HYDERABAD): Day {
        val (rise, set) = sun(dayStart, off, place)
        val t = tithiAt(rise)
        val nm = newMoonBefore(rise)
        val month = (rashi(nm) + 1) % 12
        val adhika = rashi(nm + SYNODIC_MS) == rashi(nm)
        return Day(rise, set, t, tithiEnd(rise, t), month, adhika, festival(dayStart, off, place, rise, set, month, adhika))
    }

    /**
     * Rahu kalam (రాహుకాలం) for a day: daylight (sunrise to sunset) in eight
     * equal parts, and the part named for the weekday -- Monday the 2nd,
     * Saturday the 3rd, Friday the 4th, Wednesday the 5th, Thursday the 6th,
     * Tuesday the 7th, Sunday the 8th. [weekday] 0 = Sunday. Uses the real
     * sunrise and sunset, as panchangams do, not a fixed 6-to-6 day.
     */
    fun rahu(d: Day, weekday: Int): Pair<Long, Long> {
        val part = (d.sunset - d.sunrise) / 8.0
        val n = intArrayOf(8, 2, 7, 5, 6, 4, 3)[Math.floorMod(weekday, 7)]
        val from = d.sunrise + (part * (n - 1)).toLong()
        return from to (d.sunrise + (part * n).toLong())
    }

    /**
     * The first local day after the one starting at [dayStart] that has a
     * festival, within [within] days, as (its dayStart, its Day); null if none.
     */
    fun nextFestival(dayStart: Long, off: Long, within: Int = 400, place: Place = HYDERABAD): Pair<Long, Day>? {
        for (i in 1..within) {
            val ds = dayStart + i * DAY_MS
            val d = day(ds, off, place)
            if (d.festival != null) return ds to d
        }
        return null
    }

    // ---------------------------------------------------------------- festivals

    private fun festival(dayStart: Long, off: Long, place: Place, rise: Long, set: Long, month: Int, adhika: Boolean): Festival? {
        // Sankranti: the day whose sunset first follows the Sun's entry into sidereal Makara.
        val (_, prevSet) = sun(dayStart - DAY_MS, off, place)
        val (_, nextSet) = sun(dayStart + DAY_MS, off, place)
        val (_, prev2Set) = sun(dayStart - 2 * DAY_MS, off, place)
        fun entersMakara(fromSet: Long, toSet: Long) = siderealSun(fromSet) < 270.0 && siderealSun(toSet) >= 270.0 && siderealSun(fromSet) > 180.0
        if (entersMakara(prevSet, set)) return Festival.SANKRANTI
        if (entersMakara(set, nextSet)) return Festival.BHOGI
        if (entersMakara(prev2Set, prevSet)) return Festival.KANUMA

        if (adhika) return null
        // A tithi can hold at the same time on two days; the festival is the first.
        fun first(tithi: Int, kala: (Long, Long) -> Long): Boolean {
            if (tithiAt(kala(rise, set)) != tithi) return false
            val (pr, ps) = sun(dayStart - DAY_MS, off, place)
            return tithiAt(kala(pr, ps)) != tithi
        }
        return when {
            tithiAt(rise) == 10 && siderealSun(rise) in 240.0..270.0 -> Festival.VAIKUNTHA_EKADASHI
            month == 0 && first(0) { r, _ -> r } -> Festival.UGADI
            month == 0 && first(8) { r, s -> r + (s - r) / 2 } -> Festival.RAMA_NAVAMI
            month == 5 && first(3) { r, s -> r + (s - r) / 2 } -> Festival.VINAYAKA_CHAVITHI
            month == 6 && first(9) { r, s -> r + ((s - r) * 0.7).toLong() } -> Festival.VIJAYADASHAMI
            month == 6 && first(29) { _, s -> s + 48 * MIN_MS } -> Festival.DEEPAVALI
            else -> null
        }
    }

    // ---------------------------------------------------------------- tithi

    fun tithiAt(instant: Long): Int = (elongation(jd(instant)) / 12.0).toInt().coerceIn(0, 29)

    /** When the tithi [t] that holds at [from] ends: the elongation reaches (t+1)·12°. */
    fun tithiEnd(from: Long, t: Int): Long {
        val target = ((t + 1) * 12.0) % 360.0
        fun gap(ms: Long): Double = ((elongation(jd(ms)) - target + 540.0) % 360.0) - 180.0
        var lo = from
        var hi = from + (DAY_MS * 1.6).toLong()
        repeat(48) {
            val mid = lo + (hi - lo) / 2
            if (gap(mid) < 0) lo = mid else hi = mid
        }
        return hi
    }

    private fun newMoonBefore(instant: Long): Long {
        val e = elongation(jd(instant))
        var guess = instant - (e / 12.19 * DAY_MS).toLong()
        repeat(4) {
            val g = ((elongation(jd(guess)) + 180.0) % 360.0) - 180.0
            guess -= (g / 12.19 * DAY_MS).toLong()
        }
        return guess
    }

    // ---------------------------------------------------------------- sun rise/set

    /** Sunrise and sunset (epoch ms) on the local day starting at [dayStart]. */
    fun sun(dayStart: Long, off: Long, place: Place): Pair<Long, Long> {
        fun event(rising: Boolean): Long {
            var t = dayStart + 12 * HOUR_MS          // local clock noon: close enough to start from
            repeat(4) {
                val j = jd(t)
                val tt = (j - 2451545.0) / 36525.0
                val lam = sunLongitude(tt)
                val eps = 23.439291 - 0.0130042 * tt
                val dec = asin(sin(rad(eps)) * sin(rad(lam)))
                val ra = deg(atan2(cos(rad(eps)) * sin(rad(lam)), cos(rad(lam))))
                val l0 = norm(280.46646 + 36000.76983 * tt + 0.0003032 * tt * tt)
                val eqMin = 4.0 * (((l0 - 0.0057183 - ra + 540.0) % 360.0) - 180.0)
                val phi = rad(place.lat)
                val cosH = (sin(rad(-0.833)) - sin(phi) * sin(dec)) / (cos(phi) * cos(dec))
                val h = deg(acos(cosH.coerceIn(-1.0, 1.0)))
                val utcDayStart = floor(t / DAY_MS.toDouble()).toLong() * DAY_MS
                // Solar noon in UTC minutes on that UTC date.
                val noonMin = 720.0 - 4.0 * place.lon - eqMin
                val evMin = noonMin + (if (rising) -4.0 * h else 4.0 * h)
                val cand = utcDayStart + (evMin * MIN_MS).toLong()
                // Keep the event on the asked local day.
                t = when {                                     // both are instants
                    cand < dayStart -> cand + DAY_MS
                    cand >= dayStart + DAY_MS -> cand - DAY_MS
                    else -> cand
                }
            }
            return t
        }
        return event(true) to event(false)
    }

    // ---------------------------------------------------------------- positions

    fun jd(ms: Long): Double = ms / 86_400_000.0 + 2440587.5

    /** Moon minus Sun, ecliptic longitude, 0..360°. */
    fun elongation(jd: Double): Double {
        val t = (jd - 2451545.0) / 36525.0
        return norm(moonLongitude(t) - sunLongitude(t))
    }

    /** Apparent-enough solar longitude (true longitude less aberration), degrees. */
    fun sunLongitude(t: Double): Double {
        val l0 = 280.46646 + 36000.76983 * t + 0.0003032 * t * t
        val m = rad(357.52911 + 35999.05029 * t - 0.0001537 * t * t)
        val c = (1.914602 - 0.004817 * t - 0.000014 * t * t) * sin(m) +
            (0.019993 - 0.000101 * t) * sin(2 * m) + 0.000289 * sin(3 * m)
        return norm(l0 + c - 0.00569)
    }

    /** Sidereal (Lahiri) solar longitude at an instant. */
    fun siderealSun(instant: Long): Double {
        val j = jd(instant)
        val ayanamsa = 23.853 + (j - 2451545.0) / 365.25 * 0.013964
        return norm(sunLongitude((j - 2451545.0) / 36525.0) - ayanamsa)
    }

    private fun rashi(instant: Long): Int = (siderealSun(instant) / 30.0).toInt() % 12

    // Meeus table 47.A, the 50 largest terms: D, M, M', F, coefficient (1e-6 °).
    private val TERMS = arrayOf(
        intArrayOf(0, 0, 1, 0, 6288774), intArrayOf(2, 0, -1, 0, 1274027), intArrayOf(2, 0, 0, 0, 658314),
        intArrayOf(0, 0, 2, 0, 213618), intArrayOf(0, 1, 0, 0, -185116), intArrayOf(0, 0, 0, 2, -114332),
        intArrayOf(2, 0, -2, 0, 58793), intArrayOf(2, -1, -1, 0, 57066), intArrayOf(2, 0, 1, 0, 53322),
        intArrayOf(2, -1, 0, 0, 45758), intArrayOf(0, 1, -1, 0, -40923), intArrayOf(1, 0, 0, 0, -34720),
        intArrayOf(0, 1, 1, 0, -30383), intArrayOf(2, 0, 0, -2, 15327), intArrayOf(0, 0, 1, 2, -12528),
        intArrayOf(0, 0, 1, -2, 10980), intArrayOf(4, 0, -1, 0, 10675), intArrayOf(0, 0, 3, 0, 10034),
        intArrayOf(4, 0, -2, 0, 8548), intArrayOf(2, 1, -1, 0, -7888), intArrayOf(2, 1, 0, 0, -6766),
        intArrayOf(1, 0, -1, 0, -5163), intArrayOf(1, 1, 0, 0, 4987), intArrayOf(2, -1, 1, 0, 4036),
        intArrayOf(2, 0, 2, 0, 3994), intArrayOf(4, 0, 0, 0, 3861), intArrayOf(2, 0, -3, 0, 3665),
        intArrayOf(0, 1, -2, 0, -2689), intArrayOf(2, 0, -1, 2, -2602), intArrayOf(2, -1, -2, 0, 2390),
        intArrayOf(1, 0, 1, 0, -2348), intArrayOf(2, -2, 0, 0, 2236), intArrayOf(0, 1, 2, 0, -2120),
        intArrayOf(0, 2, 0, 0, -2069), intArrayOf(2, -2, -1, 0, 2048), intArrayOf(2, 0, 1, -2, -1773),
        intArrayOf(2, 0, 0, 2, -1595), intArrayOf(4, -1, -1, 0, 1215), intArrayOf(0, 0, 2, 2, -1110),
        intArrayOf(3, 0, -1, 0, -892), intArrayOf(2, 1, 1, 0, -810), intArrayOf(4, -1, -2, 0, 759),
        intArrayOf(0, 2, -1, 0, -713), intArrayOf(2, 2, -1, 0, -700), intArrayOf(2, 1, -2, 0, 691),
        intArrayOf(2, -1, 0, -2, 596), intArrayOf(4, 0, 1, 0, 549), intArrayOf(0, 0, 4, 0, 537),
        intArrayOf(4, -1, 0, 0, 520), intArrayOf(1, 0, -2, 0, -487)
    )

    fun moonLongitude(t: Double): Double {
        val t2 = t * t; val t3 = t2 * t; val t4 = t3 * t
        val lp = 218.3164477 + 481267.88123421 * t - 0.0015786 * t2 + t3 / 538841.0 - t4 / 65194000.0
        val d = 297.8501921 + 445267.1114034 * t - 0.0018819 * t2 + t3 / 545868.0 - t4 / 113065000.0
        val m = 357.5291092 + 35999.0502909 * t - 0.0001536 * t2 + t3 / 24490000.0
        val mp = 134.9633964 + 477198.8675055 * t + 0.0087414 * t2 + t3 / 69699.0 - t4 / 14712000.0
        val f = 93.2720950 + 483202.0175233 * t - 0.0036539 * t2 - t3 / 3526000.0 + t4 / 863310000.0
        val e = 1 - 0.002516 * t - 0.0000074 * t2
        var sum = 0.0
        for (r in TERMS) {
            val arg = rad(r[0] * d + r[1] * m + r[2] * mp + r[3] * f)
            val ef = when (kotlin.math.abs(r[1])) { 1 -> e; 2 -> e * e; else -> 1.0 }
            sum += r[4] * ef * sin(arg)
        }
        val a1 = 119.75 + 131.849 * t
        val a2 = 53.09 + 479264.290 * t
        sum += 3958 * sin(rad(a1)) + 1962 * sin(rad(lp - f)) + 318 * sin(rad(a2))
        return norm(lp + sum / 1_000_000.0)
    }

    // ---------------------------------------------------------------- helpers

    const val MIN_MS = 60_000L
    const val HOUR_MS = 3_600_000L
    const val DAY_MS = 86_400_000L
    private const val SYNODIC_MS = (29.530588853 * 86_400_000L).toLong()
    private fun rad(d: Double) = d * PI / 180.0
    private fun deg(r: Double) = r * 180.0 / PI
    private fun norm(d: Double) = ((d % 360.0) + 360.0) % 360.0
}

package com.adabala.medha

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import com.adabala.medha.notify.BriefVerbs
import com.adabala.medha.notify.BriefLife
import com.adabala.medha.notify.WidgetLook
import com.adabala.medha.notify.BriefLiveness
import com.adabala.medha.notify.BriefWording
import com.adabala.medha.notify.BriefStory
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.adabala.medha.databinding.ActivityBriefBinding
import com.adabala.medha.notify.BriefJson
import com.adabala.medha.notify.BriefDismiss
import com.adabala.medha.notify.BriefIcons
import com.adabala.medha.ui.HgBeadView
import com.adabala.medha.notify.BriefActionReceiver
import com.adabala.medha.notify.BriefUndo
import com.google.android.material.snackbar.Snackbar
import androidx.core.view.ViewCompat
import com.adabala.medha.connect.SavePolicy
import com.adabala.medha.data.MedhaDatabase
import com.adabala.medha.diag.Diagnostics
import com.adabala.medha.notify.BriefPolicy
import com.adabala.medha.notify.BriefRender
import com.adabala.medha.notify.Almanac
import com.adabala.medha.notify.HgFace
import com.adabala.medha.notify.MoodTheme
import com.adabala.medha.notify.WidgetThemePicker
import com.adabala.medha.ui.HgArt
import com.adabala.medha.ui.HgFonts
import com.adabala.medha.ui.HgMoonView
import com.adabala.medha.ui.motionOff
import android.widget.FrameLayout
import android.transition.TransitionManager
import com.adabala.medha.notify.BriefTriage
import com.adabala.medha.notify.NotificationHub
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * The whole brief, grouped by the app that wrote it.
 *
 * Reached by tapping the home-screen widget. That gesture is load-bearing:
 * the widget draws [BriefPolicy.PAGE_ROWS] rows of up to
 * [BriefPolicy.MAX_ROWS] and rotates through the rest, so this is the only
 * place the overflow can be read without waiting for it to come around. It
 * is the same behaviour the system's own brief has when tapped.
 *
 * Laid out to match that: a headline, a prose line, then one rounded card
 * per app introduced by a sentence. The earlier version was a toolbar over a
 * bare list, which on a nearly-empty brief read as a broken screen rather
 * than as "nothing to report".
 *
 * Rows are built in code rather than from an adapter. The content is bounded
 * in [BriefPolicy] — twelve rows across at most eight sections — so view
 * recycling buys nothing and an adapter would be more moving parts than
 * twelve text rows justify.
 */
class BriefActivity : AppCompatActivity() {

    private lateinit var binding: ActivityBriefBinding
    private val hub by lazy { NotificationHub(applicationContext) }

    /** Clients that collect verbs (they send heartbeats); refreshed each render. */
    private var actors: Set<String> = emptySet()

    /** The mood being drawn (MoodTheme), resolved each render. */
    private var T: WidgetLook.Theme = WidgetLook.ALMANAC.day

    /** The mercury rises once per opening, not on every redraw. */
    private var risen = false

    /** Things done today at the last render: a new one draws its Kolam petal. */
    private var lastDone = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Material You, on this screen too. Must run before any view is
        // inflated: it swaps the theme's colour roles for the ones derived
        // from the wallpaper, and anything already inflated keeps the old
        // ones. A no-op below API 31, where there is no system palette.
        // No DynamicColors here: the brief keeps its own Mission control surfaces (Theme.Medha.Brief).
        binding = ActivityBriefBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // No top bar (v0.31.1): back closes the screen, it refreshes itself
        // each minute while open, and "Clear everything" sits at the foot.

        // About today steps a day at a time; the heading, once away, returns.
        binding.briefAboutPrev.setOnClickListener { stepAbout(HgFace.aboutStep(aboutAt, -1)) }
        binding.briefAboutNextDay.setOnClickListener { stepAbout(HgFace.aboutStep(aboutAt, 1)) }
        binding.briefAboutHead.setOnClickListener { if (aboutAt != 0) stepAbout(0) }
        binding.briefAboutFest.setOnClickListener { nextFest?.let { stepAbout(HgFace.aboutStep(0, it)) } }
    }

    /** Days from today that About today shows; back to today on each return to the screen. */
    private var aboutAt = 0
    /** The next festival after the shown day, in days from today; cached per shown day. */
    private var nextFest: Int? = null
    private var nextFestFor: Long = Long.MIN_VALUE

    private fun stepAbout(to: Int) {
        if (to == aboutAt) return
        aboutAt = to
        val off = java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()).toLong()
        if (!binding.briefAbout.motionOff()) TransitionManager.beginDelayedTransition(binding.briefAbout)
        renderAbout(System.currentTimeMillis(), off)
    }

    /**
     * About today, or the day [aboutAt] days away: its tithi, moon, sun and
     * festival, and a line to the next festival. Every day has a tithi and a
     * moon, so ‹ › step one day; the festival line is the jump.
     */
    private fun renderAbout(now: Long, offset: Long) {
        val today = Math.floorDiv(now + offset, 86_400_000L) * 86_400_000L - offset
        val shown = today + aboutAt * 86_400_000L
        val alm = Almanac.day(shown, offset)
        val at = if (aboutAt == 0) now else (alm.sunrise + alm.sunset) / 2
        val (lit, waxing) = Almanac.moon(at)
        binding.briefAboutHead.text = when (aboutAt) {
            0 -> getString(R.string.brief_about_today)
            1 -> getString(R.string.brief_about_tomorrow)
            -1 -> getString(R.string.brief_about_yesterday)
            else -> android.text.format.DateFormat.format("EEEE, d MMMM", shown + 12 * 3_600_000L).toString()
        }
        binding.briefAboutHead.setTextColor(if (aboutAt == 0) T.sub else T.accent)
        binding.briefAboutPrev.alpha = if (aboutAt <= -HgFace.ABOUT_BACK) 0.3f else 1f
        binding.briefAboutNextDay.alpha = if (aboutAt >= HgFace.ABOUT_AHEAD) 0.3f else 1f
        binding.briefMoon.show(lit, waxing, T.accent, HgArt.withAlpha(T.sub, 0x47))
        val ends = BriefStory.clock(alm.tithiEnds, offset).let {
            if (Math.floorDiv(alm.tithiEnds + offset, 86_400_000L) > Math.floorDiv(shown + offset, 86_400_000L)) "$it ${getString(R.string.brief_about_tomorrow).lowercase()}" else it
        }
        binding.briefAboutTitle.text = alm.festival?.te ?: alm.tithiTe
        binding.briefAboutTithi.text = if (alm.festival != null) getString(R.string.brief_tithi_until, alm.tithiTe, ends)
            else "${Almanac.MONTHS[alm.month]} · ${(lit * 100).toInt()}% · ${getString(R.string.brief_tithi_until, alm.tithiTe, ends).substringAfter(" · ")}"
        binding.briefAboutText.text = alm.festival?.about ?: ""
        binding.briefAboutText.visibility = if (alm.festival != null) View.VISIBLE else View.GONE
        // The sun's place only for today; other days show the arc and its times.
        binding.briefSunArc.show(T, if (aboutAt != 0) -1f else ((now - alm.sunrise).toFloat() / (alm.sunset - alm.sunrise)).let { if (it < 0f || it > 1f) -1f else it },
            BriefStory.clock(alm.sunrise, offset), BriefStory.clock(alm.sunset, offset))
        // The jump to the next festival after the shown day (computed once per day shown).
        if (nextFestFor != shown) {
            nextFestFor = shown
            nextFest = Almanac.nextFestival(shown, offset, within = HgFace.ABOUT_AHEAD - aboutAt)
                ?.let { ((it.first - today) / 86_400_000L).toInt() }
        }
        val nf = nextFest
        binding.briefAboutFest.visibility = if (nf == null) View.GONE else View.VISIBLE
        if (nf != null) {
            val d = Almanac.day(today + nf * 86_400_000L, offset)
            binding.briefAboutFest.text = getString(R.string.brief_about_fest_next, d.festival?.te ?: "",
                HgFace.dayMonth(today + nf * 86_400_000L + 12 * 3_600_000L, offset))
        }
        binding.briefAboutFest.setTextColor(T.accent)
    }

    /**
     * Re-read on every resume rather than observed.
     *
     * The brief is written over HTTP by clients outside this activity and
     * ages out on read, so what was correct when the screen was created is
     * not necessarily correct when the user comes back to it. A listener
     * would be more machinery for a screen whose whole lifetime is a few
     * seconds of reading.
     */
    override fun onResume() {
        super.onResume()
        aboutAt = 0
        render()
        tick.removeCallbacks(redraw)
        tick.postDelayed(redraw, msToNextMinute())
    }

    override fun onPause() {
        super.onPause()
        tick.removeCallbacks(redraw)
    }

    /** While the screen is open it stays current: the time, the mercury, what apps posted. */
    private val tick = android.os.Handler(android.os.Looper.getMainLooper())
    private val redraw = object : Runnable {
        override fun run() {
            render()
            tick.postDelayed(this, msToNextMinute())
        }
    }
    private fun msToNextMinute() = 60_000L - System.currentTimeMillis() % 60_000L + 250L

    private fun render() {
        val now = System.currentTimeMillis()
        // A Done held for Undo (BriefUndo) has left the brief already.
        val heldRaw = BriefActionReceiver.held(this)
        val sections = hub.brief().map { s ->
            s.copy(items = s.items.filterNot { it.id != null && BriefUndo.isHeld(heldRaw, s.clientId, it.id, now) })
        }
        val container = binding.briefContainer
        // Once per render, not once per row.
        refreshNameCache()
        // Apps that collect your verbs (they send heartbeats, v0.28.0):
        // their rows get Done / Accept / Not a task.
        actors = BriefLife.beats(this).map { it.clientId }.toSet()
        container.removeAllViews()
        hintPlaced = false
        val offset = BriefPolicy.deviceOffset(now)

        // TWO lanes, drawn differently on purpose. The agenda is what needs
        // doing: one list, told in groups that each open with a sentence
        // ("Needs you now.", "Today, 2 things.", "Waiting on Ravi."). Open
        // items are what apps mentioned that nobody committed to: bucketed
        // by the app, as To review for apps that collect verbs.
        val agenda = BriefTriage.only(sections, BriefTriage.Lane.AGENDA)
        val open = BriefTriage.only(sections, BriefTriage.Lane.OPEN)
        val face = BriefRender.face(agenda, now, offset, EVERYTHING)

        // ---- the story: the same headline and sentence as the widget
        val live = BriefLife.liveness(this, now)
        val stale = live as? BriefLiveness.State.Stale
        val review = open.filter { it.clientId in actors }.sumOf { it.items.size }
        val things = face.lines.map { thingOf(it) }
        val story = BriefStory.story(
            things, now, offset,
            staleApp = stale?.let { nameCache[it.clientId] ?: it.clientId }, staleSince = stale?.since,
            heard = live !is BriefLiveness.State.Unknown || things.isNotEmpty(), review = review
        )
        val (headline, sub) = BriefWording.shown(this, story)
        T = MoodTheme.now(this, now, offset)
        applyTheme()
        binding.briefStory.text = headline
        binding.briefStory.setTextColor(if (story.hot) T.hot else T.text)
        binding.briefStorySub.text = sub
        binding.briefStorySub.setTextColor(T.sub)
        binding.briefEmpty.visibility = if (story.kind == BriefStory.Kind.EMPTY) View.VISIBLE else View.GONE

        // ---- the almanac and the count (after the weather app's opening)
        val dayStart = Math.floorDiv(now + offset, 86_400_000L) * 86_400_000L - offset
        val alm = Almanac.day(dayStart, offset)
        val (lit, waxing) = Almanac.moon(now)
        val weekday = Almanac.WEEKDAYS[Math.floorMod(Math.floorDiv(now + offset, 86_400_000L) + 4, 7L).toInt()]
        binding.briefBrand.text = android.text.SpannableStringBuilder().apply {
            append("పాదరసం", android.text.style.ForegroundColorSpan(T.accent), 0)
            append("  |  ", android.text.style.ForegroundColorSpan(HgArt.withAlpha(T.sub, 0x66)), 0)
            append("Hg", android.text.style.ForegroundColorSpan(T.sub), 0)
        }
        binding.briefWeekday.text = weekday
        val (count, kindOfCount) = HgFace.count(things, now, offset)
        binding.briefCount.text = count.toString()
        binding.briefCountLabel.text = getString(when (kindOfCount) {
            "today" -> if (count == 1) R.string.brief_count_today_one else R.string.brief_count_today
            "open" -> R.string.brief_count_open
            "tomorrow" -> if (count == 1) R.string.brief_count_tomorrow_one else R.string.brief_count_tomorrow
            else -> R.string.brief_count_clear
        })
        binding.briefSun.text = "↑ ${BriefStory.clock(alm.sunrise, offset)}   ↓ ${BriefStory.clock(alm.sunset, offset)}\n" +
            android.text.format.DateFormat.format("EEEE, d MMMM", now)
        val festLine = HgFace.festivalLine(alm.festival?.te, Almanac.day(dayStart + 86_400_000L, offset).festival?.te,
            HgFace.minuteOfDay(now, offset))
        binding.briefFestival.visibility = if (festLine != null) View.VISIBLE else View.GONE
        binding.briefFestival.text = festLine ?: ""
        binding.briefThermo.show(T, HgFace.level(HgFace.minuteOfDay(now, offset)), HgFace.marks(things, now, offset),
            HgFace.fever(things, now, offset), BriefStory.clock(now, offset), rise = !risen,
            spoken = "Mercury at ${BriefStory.clock(now, offset)}" + if (HgFace.fever(things, now, offset)) ", running warm: something is late" else "")
        risen = true

        // ---- the day's close, from sunset: what you did first, then what carries
        val doneToday = BriefLife.doneToday(this, now)
        val left = things.count { BriefStory.groupOf(it, now, offset).let { g -> g == BriefStory.Group.NOW || g == BriefStory.Group.TODAY } }
        val close = BriefStory.closing(doneToday, left, now, alm.sunset)
        binding.briefClose.visibility = if (close != null) View.VISIBLE else View.GONE
        binding.briefClose.text = close ?: ""
        binding.briefClose.setTextColor(T.accent)

        // ---- the Kolam mood's muggu: one petal per thing on today's list
        val done = BriefLife.doneToday(this, now)
        val todayCount = things.count { BriefStory.groupOf(it, now, offset).let { g -> g == BriefStory.Group.NOW || g == BriefStory.Group.TODAY } }
        binding.briefKolam.visibility = if (T.mood == "kolam") View.VISIBLE else View.GONE
        if (T.mood == "kolam") binding.briefKolam.show(todayCount + done, done, T.accent, HgArt.withAlpha(T.text, 0x29), lastDone in 0 until done)
        lastDone = done

        // ---- the summary: greeting and today hour by hour
        binding.briefGreeting.text = getString(when (WidgetLook.phaseAt(now, offset)) {
            WidgetLook.Phase.DAWN -> R.string.brief_greet_morning
            WidgetLook.Phase.DAY -> if (HgFace.minuteOfDay(now, offset) < 12 * 60) R.string.brief_greet_morning else R.string.brief_greet_afternoon
            WidgetLook.Phase.DUSK -> R.string.brief_greet_evening
            WidgetLook.Phase.NIGHT -> R.string.brief_greet_night
        })
        renderStrip(face.lines, now, offset, lit, waxing)

        // ---- the one thing
        val first = pickFirst(face.lines, now, offset)
        renderFirst(first, now, offset)

        // ---- about today (‹ › step through the days)
        renderAbout(now, offset)

        // ---- the agenda, in groups that each open with a sentence
        val origins = face.lines.map { originOf(it) }.distinct().size
        val groups = face.lines.filter { it !== first }.groupBy { BriefStory.groupOf(thingOf(it), now, offset) }
        for (g in listOf(BriefStory.Group.NOW, BriefStory.Group.TODAY, BriefStory.Group.WEEK,
            BriefStory.Group.LATER, BriefStory.Group.ANYTIME, BriefStory.Group.WAITING, BriefStory.Group.PAST)) {
            val lines = groups[g] ?: continue
            val who = lines.mapNotNull { it.waitingOn }
            container.addView(leadView(BriefStory.lead(g, lines.size, who), g == BriefStory.Group.NOW, container))
            // Waiting rows name who, unless the lead already did.
            val shown = if (g == BriefStory.Group.WAITING && who.distinct().size > 1) lines.map { l ->
                val w = getString(R.string.brief_waiting_on, l.waitingOn)
                l.copy(text = if (l.text.isBlank()) w else "$w · ${l.text}")
            } else lines
            // Attribute when more than one ORIGIN is on screen, not more
            // than one client: every notification-sourced row shares the
            // client "notifications" while coming from WhatsApp, Teams...
            container.addView(bandCard(shown, origins > 1, container))
        }

        renderOpenItems(open, now, offset, container)
        renderMoods()
    }

    // ------------------------------------------------------------------ v0.31.0 sections

    private fun cardBg(radius: Float = 28f) = android.graphics.drawable.GradientDrawable().apply {
        cornerRadius = radius * resources.displayMetrics.density
        setColor(T.card)
    }

    /** The mood on every surface of the screen: the panel behind, cards, text. */
    private fun applyTheme() {
        binding.root.background = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TL_BR, intArrayOf(T.top, T.mid, T.bottom))
        listOf(binding.briefSummary, binding.briefAbout, binding.briefMoods).forEach { it.background = cardBg() }
        binding.briefRule.setBackgroundColor(HgArt.withAlpha(T.text, 0x1F))
        binding.briefWeekday.setTextColor(T.disp)
        binding.briefCount.setTextColor(T.text)
        binding.briefCountLabel.setTextColor(T.text)
        binding.briefSun.setTextColor(T.sub)
        binding.briefFestival.setTextColor(T.accent)
        binding.briefGreeting.setTextColor(T.disp)
        binding.briefAboutHead.setTextColor(if (aboutAt == 0) T.sub else T.accent)
        binding.briefAboutPrev.setTextColor(T.text)
        binding.briefAboutNextDay.setTextColor(T.text)
        binding.briefAboutFest.setTextColor(T.accent)
        binding.briefAboutTitle.setTextColor(T.disp)
        binding.briefAboutTithi.setTextColor(T.sub)
        binding.briefAboutText.setTextColor(T.sub)
        binding.briefEmpty.setTextColor(T.sub)
        binding.briefStorySub.setTextColor(T.sub)
        binding.briefClose.setTextColor(T.accent)
        window.statusBarColor = T.top
        androidx.core.view.WindowCompat.getInsetsController(window, binding.root).isAppearanceLightStatusBars = !T.dark
    }

    /** Today hour by hour, like the weather app's hourly strip: now, then each thing at its time. */
    private fun renderStrip(lines: List<BriefRender.Line>, now: Long, offset: Long, lit: Float, waxing: Boolean) {
        val strip = binding.briefStrip
        strip.removeAllViews()
        val today = lines.filter {
            BriefStory.groupOf(thingOf(it), now, offset).let { g ->
                g == BriefStory.Group.NOW || g == BriefStory.Group.TODAY || g == BriefStory.Group.PAST }
        }.sortedWith(compareBy({ if (BriefStory.late(thingOf(it), now, offset)) 0 else 1 }, { it.dueAt ?: Long.MAX_VALUE }))
        val before = today.filter { BriefStory.late(thingOf(it), now, offset) || BriefStory.passed(thingOf(it), now) }
        val after = today - before.toSet()
        fun col(top: String, topColor: Int, icon: View, name: String, dim: Boolean = false, line: BriefRender.Line? = null) =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER_HORIZONTAL
                minimumWidth = dp(78)
                setPadding(dp(4), 0, dp(4), 0)
                alpha = if (dim) 0.5f else 1f
                addView(TextView(context).apply { text = top; textSize = 13f; setTextColor(topColor); typeface = HgFonts(context).soraBold
                    gravity = android.view.Gravity.CENTER })
                addView(icon, LinearLayout.LayoutParams(dp(36), dp(36)).apply { topMargin = dp(8) })
                addView(TextView(context).apply { text = name; textSize = 12f; setTextColor(T.sub); maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END; gravity = android.view.Gravity.CENTER
                    maxWidth = dp(76) }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
                if (line != null) setOnClickListener { openItem(line) }
            }
        fun tile(kind: String?, tint: Int) = FrameLayout(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(HgArt.withAlpha(tint, 0x26)) }
            addView(ImageView(context).apply { setImageResource(BriefIcons.icon(kind)); setColorFilter(tint) },
                FrameLayout.LayoutParams(dp(18), dp(18), android.view.Gravity.CENTER))
        }
        fun lineCol(l: BriefRender.Line): View {
            val late = BriefStory.late(thingOf(l), now, offset)
            val top = when {
                late -> "late"
                l.dueAt != null && BriefStory.timed(thingOf(l), offset) -> BriefStory.clock(l.dueAt, offset).removeSuffix(" AM").removeSuffix(" PM")
                else -> "today"
            }
            return col(top, if (late) T.hot else T.text, tile(l.kind, if (late) T.hot else T.accent),
                l.title.substringBefore(" · ").take(28), dim = BriefStory.passed(thingOf(l), now), line = l)
        }
        before.forEach { strip.addView(lineCol(it)) }
        val moon = HgMoonView(this).apply { show(lit, waxing, T.accent, HgArt.withAlpha(T.sub, 0x47)) }
        strip.addView(col(getString(R.string.brief_now), T.accent, FrameLayout(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(HgArt.withAlpha(T.accent, 0x26)) }
            addView(moon, FrameLayout.LayoutParams(dp(20), dp(20), android.view.Gravity.CENTER))
        }, BriefStory.clock(now, offset)))
        after.forEach { strip.addView(lineCol(it)) }
    }

    /** The one thing worth doing now: late, else next timed, else first today, else the oldest open. */
    private fun pickFirst(lines: List<BriefRender.Line>, now: Long, offset: Long): BriefRender.Line? {
        val mine = lines.filter { it.waitingOn == null }
        return mine.firstOrNull { BriefStory.late(thingOf(it), now, offset) }
            ?: mine.filter { BriefStory.groupOf(thingOf(it), now, offset) == BriefStory.Group.TODAY && BriefStory.timed(thingOf(it), offset) }
                .minByOrNull { it.dueAt ?: Long.MAX_VALUE }
            ?: mine.firstOrNull { BriefStory.groupOf(thingOf(it), now, offset) == BriefStory.Group.TODAY }
            ?: mine.filter { BriefStory.groupOf(thingOf(it), now, offset) == BriefStory.Group.ANYTIME }.firstOrNull()
    }

    private fun renderFirst(line: BriefRender.Line?, now: Long, offset: Long) {
        val holder = binding.briefFirst
        holder.removeAllViews()
        if (line == null) { holder.visibility = View.GONE; return }
        holder.visibility = View.VISIBLE
        val t = thingOf(line)
        val late = BriefStory.late(t, now, offset)
        val label = getString(when {
            late -> R.string.brief_first_late
            line.dueAt != null && BriefStory.timed(t, offset) -> R.string.brief_first_next
            BriefStory.groupOf(t, now, offset) == BriefStory.Group.TODAY -> R.string.brief_first_today
            else -> R.string.brief_first_start
        })
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg()
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }
        card.addView(TextView(this).apply { text = label; textSize = 12.5f; setTextColor(if (late) T.hot else T.accent); typeface = HgFonts(context).soraBold })
        card.addView(TextView(this).apply { text = line.title; textSize = 19f; setTextColor(T.text); setTypeface(HgFonts(context).bodyMedium)
            setPadding(0, dp(8), 0, 0) })
        val meta = listOfNotNull(
            line.dueAt?.takeIf { BriefStory.timed(t, offset) }?.let { BriefStory.clock(it, offset) },
            line.text.takeIf { it.isNotBlank() } ?: line.mark.takeIf { it.isNotBlank() }
        ).joinToString(" · ")
        if (meta.isNotBlank()) card.addView(TextView(this).apply { text = meta; textSize = 13.5f; setTextColor(if (late) T.hot else T.sub)
            setPadding(0, dp(4), 0, 0) })
        val acts = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(14), 0, 0) }
        val doable = line.id != null && line.clientId in actors
        if (doable) {
            acts.addView(pill(getString(R.string.brief_act_done), T.disp, T.on) { act(line, BriefVerbs.DONE, null, card) })
            acts.addView(pill(getString(R.string.brief_not_now), HgArt.withAlpha(T.disp, 0x21), T.disp) {
                act(line, BriefVerbs.SNOOZE, BriefVerbs.until(BriefVerbs.Snooze.LATER_TODAY, System.currentTimeMillis()), card)
            })
        }
        acts.addView(pill(getString(R.string.brief_open_note), android.graphics.Color.TRANSPARENT, T.disp) { openItem(line) })
        card.addView(acts)
        if (doable) card.setOnLongClickListener { showVerbs(line); true }
        holder.addView(card)
    }

    /** A rounded button in the mood's colours, 40dp tall. */
    /**
     * A rounded choice. [fit]: the pill has a fixed share of a row (Solid /
     * Soft / See-through), so its label stays on one line and shrinks to fit
     * (down to 11sp) rather than wrapping and being cut ("See-throu / gh").
     */
    private fun pill(label: String, bg: Int, fg: Int, fit: Boolean = false, onClick: () -> Unit): View = TextView(this).apply {
        text = label; textSize = 14f; setTextColor(fg); setTypeface(HgFonts(context).bodyMedium)
        gravity = android.view.Gravity.CENTER
        minHeight = dp(40); minWidth = dp(64)
        setPadding(dp(if (fit) 8 else 16), 0, dp(if (fit) 8 else 16), 0)
        if (fit) {
            maxLines = 1
            androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                this, 11, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(20).toFloat(); setColor(bg) }
        isClickable = true; isFocusable = true
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(-2, dp(40)).apply { marginEnd = dp(8) }
    }

    /** Five swatches and the "Changes with the day" switch. */
    private fun renderMoods() {
        val box = binding.briefMoods
        box.removeAllViews()
        box.addView(TextView(this).apply { text = getString(R.string.brief_mood_head); textSize = 12.5f; setTextColor(T.sub); typeface = HgFonts(context).soraBold })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        val now = System.currentTimeMillis()
        val offset = BriefPolicy.deviceOffset(now)
        val current = WidgetLook.mood(androidx.preference.PreferenceManager.getDefaultSharedPreferences(this).getString(WidgetLook.THEME_KEY, null))
        for (m in WidgetLook.MOODS) {
            val mt = WidgetLook.at(m, now, offset, MoodTheme.shift(this))
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                isClickable = true; isFocusable = true
                contentDescription = WidgetThemePicker.label(this@BriefActivity, m)
                setOnClickListener { MoodTheme.setMood(this@BriefActivity, m.key); risen = false; render() }
            }
            cell.addView(View(this).apply {
                background = android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR, intArrayOf(mt.top, mt.mid, mt.bottom)).apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    if (m === current) setStroke(dp(3), T.disp) else setStroke(dp(1), HgArt.withAlpha(T.text, 0x33))
                }
            }, LinearLayout.LayoutParams(dp(46), dp(46)))
            cell.addView(TextView(this).apply {
                text = WidgetThemePicker.label(this@BriefActivity, m).substringBefore(" (")
                textSize = 11.5f; setTextColor(if (m === current) T.text else T.sub); gravity = android.view.Gravity.CENTER
            }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
            row.addView(cell)
        }
        box.addView(row)
        box.addView(com.google.android.material.materialswitch.MaterialSwitch(this).apply {
            text = getString(R.string.widget_mood_shift); setTextColor(T.text)
            isChecked = MoodTheme.shift(this@BriefActivity)
            setOnCheckedChangeListener { _, on -> MoodTheme.setShift(this@BriefActivity, on); render() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        // The widget's background: Solid by default; Soft and See-through let the
        // wallpaper show. One control, three steps, each checked readable in WidgetLookTest.
        box.addView(TextView(this).apply { text = getString(R.string.widget_bg_head); textSize = 12.5f; setTextColor(T.sub); typeface = HgFonts(context).soraBold },
            LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(14) })
        val bgRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
        val bgNow = MoodTheme.background(this)
        for ((pct, label) in listOf(100 to R.string.widget_bg_solid, 85 to R.string.widget_bg_soft, 70 to R.string.widget_bg_clear)) {
            val on = pct == bgNow
            bgRow.addView(pill(getString(label), if (on) T.disp else HgArt.withAlpha(T.text, 0x14), if (on) T.on else T.text, fit = true) {
                MoodTheme.setBackground(this, pct); renderMoods()
            }.apply { contentDescription = getString(label) + if (on) ", " + getString(R.string.widget_bg_selected) else "" },
                LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(8) })
        }
        box.addView(bgRow)
        // Rarely wanted and not undoable at a glance: at the foot, quiet, confirmed.
        box.addView(pill(getString(R.string.brief_clear_all), android.graphics.Color.TRANSPARENT, T.sub) { confirmClearAll() },
            LinearLayout.LayoutParams(-2, dp(40)).apply { topMargin = dp(8) })
    }

    /**
     * The leftovers, bucketed by the app that produced them.
     *
     * Everything here failed both ways into the agenda: nobody committed to
     * it and it carries no declared time. That is almost always one app
     * being noisy, which is why the buckets exist and why each one can be
     * cleared in a single action -- the alternative is dismissing forty
     * rows one at a time, which nobody does, so the list just grows until
     * the screen is useless.
     *
     * Drawn BELOW the agenda and under its own heading, never mixed into
     * it. The ranked list at the top is the thing this screen is for.
     */
    private fun renderOpenItems(
        open: List<BriefPolicy.Section>,
        now: Long,
        offset: Long,
        container: ViewGroup
    ) {
        if (open.isEmpty()) return
        val lines = BriefRender.face(open, now, offset, EVERYTHING).lines
        if (lines.isEmpty()) return

        BriefRender.byOrigin(lines).forEach { (key, group) ->
            // An app that collects verbs asked us to show these as To review:
            // things it found but nobody committed to. One tap to accept or
            // reject each, instead of a bucket-wide dismiss.
            val review = group.all { it.clientId in actors && it.id != null }
            if (review) {
                container.addView(deck(group, container))
                return@forEach
            }
            container.addView(originHeader(key, group, container, review))
            // Already under the app's own heading, so repeating it on every
            // row is noise.
            container.addView(bandCard(group, false, container, review))
        }
    }

    /**
     * Found in your notes, as a deck (v0.31.0): one card at a time, Keep or
     * Not a task, the card flicks away and the next rises. Two cards peek
     * underneath so you can see how many are left.
     */
    private fun deck(group: List<BriefRender.Line>, parent: ViewGroup): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(22), 0, 0)
        addView(TextView(context).apply {
            text = getString(R.string.brief_deck_head, group.size); textSize = 17f; setTextColor(T.text)
            setPadding(dp(2), 0, dp(2), dp(10))
        })
        val stack = FrameLayout(context)
        val top = group.first()
        for (depth in minOf(2, group.size - 1) downTo 1) {
            stack.addView(View(context).apply { background = cardBg(22f); alpha = 1f - depth * 0.3f },
                FrameLayout.LayoutParams(-1, dp(132)).apply {
                    topMargin = dp(8 * depth); marginStart = dp(10 * depth); marginEnd = dp(10 * depth)
                })
        }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg(22f)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            addView(TextView(context).apply { text = top.title; textSize = 15.5f; setTextColor(T.text); setTypeface(HgFonts(context).bodyMedium)
                maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END })
            if (top.text.isNotBlank()) addView(TextView(context).apply { text = top.text; textSize = 12.5f; setTextColor(T.sub)
                maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(0, dp(3), 0, 0) })
            val acts = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, dp(12), 0, 0) }
            acts.addView(pill(getString(R.string.brief_act_keep), T.disp, T.on) { flick(this, true) { act(top, BriefVerbs.ACCEPT, null) } })
            acts.addView(pill(getString(R.string.brief_act_not_task), android.graphics.Color.TRANSPARENT, T.disp) {
                flick(this, false) { act(top, BriefVerbs.NOT_TASK, null) } })
            acts.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            acts.addView(TextView(context).apply { text = getString(R.string.brief_deck_pos, group.size); textSize = 12f; setTextColor(T.sub) })
            addView(acts)
            setOnClickListener { openItem(top) }
        }
        stack.addView(card, FrameLayout.LayoutParams(-1, -2))
        addView(stack)
    }

    /** The top card leaves: right for Keep, left for Not a task. */
    private fun flick(card: View, keep: Boolean, then: () -> Unit) {
        if (card.motionOff()) { then(); return }
        card.animate().translationX((if (keep) 1 else -1) * card.width * 1.2f).rotation(if (keep) 9f else -9f).alpha(0f)
            .setDuration(420).withEndAction(then).start()
    }

    private fun thingOf(l: BriefRender.Line) =
        BriefStory.Thing(l.title, l.dueAt, l.kind, l.waitingOn, l.dueInferred)

    /** A group's opening sentence. Overdue keeps its fixed colour: a wallpaper must not make it look calm. */
    private fun leadView(text: String, hot: Boolean, parent: ViewGroup): View = TextView(this).apply {
        this.text = text
        textSize = 17f
        setPadding(dp(2), dp(26), dp(2), dp(10))
        setTextColor(if (hot) T.hot else T.text)
    }

    private fun originHeader(
        key: String,
        group: List<BriefRender.Line>,
        parent: ViewGroup,
        review: Boolean = false
    ): View = layoutInflater.inflate(R.layout.item_brief_band, parent, false).apply {
        val shown = group.firstOrNull()?.let { originOf(it) } ?: key
        findViewById<TextView>(R.id.bandLabel).also {
            // A sentence, like the agenda's groups.
            it.text = BriefStory.lead(if (review) BriefStory.Group.REVIEW else BriefStory.Group.OTHER, group.size, app = shown)
            it.textSize = 17f
            it.letterSpacing = 0f
            it.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.NORMAL)
            it.setTextColor(T.text)
        }
        // The sentence carries the count.
        findViewById<TextView>(R.id.bandCount).text = ""
        // To review rows each carry their own Accept / Not a task.
        findViewById<View>(R.id.bandDismiss).also {
            it.visibility = if (review) View.GONE else View.VISIBLE
            it.setOnClickListener { confirmDismissOrigin(key, shown, group.size) }
        }
    }

    /**
     * Dismissing everything one app produced.
     *
     * Confirmed, like the band version and for the same reason: it removes
     * several things at once and nothing shows what a mistake cost until
     * the next render.
     *
     * Matched on BriefRender.originKey rather than the displayed name, so
     * two apps whose labels happen to read the same are still two buckets,
     * and a label that changes between renders cannot make the button miss.
     */
    private fun confirmDismissOrigin(key: String, shown: String, count: Int) {
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.dismiss_group_title, shown))
            .setMessage(getString(R.string.dismiss_group_body, count))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.dismiss) { _, _ ->
                val keys = BriefDismiss.keysOf(hub.brief()) { section, item ->
                    BriefTriage.laneOf(item) == BriefTriage.Lane.OPEN &&
                        (item.source?.takeIf { it.isNotBlank() } ?: section.clientId) == key
                }
                hub.dismiss(keys)
                toast(getString(R.string.dismissed_many, keys.size))
                render()
            }
            .show()
    }

    /** One band's lines, in a rounded card. */
    private fun bandCard(
        lines: List<BriefRender.Line>,
        attribute: Boolean,
        parent: ViewGroup,
        review: Boolean = false
    ): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = cardBg(26f)
        setPadding(dp(16), dp(4), dp(16), dp(4))
        // Until the first Done, say how: there is no tick to find any more.
        if (!review && !hintPlaced && !prefs().getBoolean(PREF_SWIPE_LEARNT, false) &&
            lines.any { it.id != null && it.clientId in actors }) {
            hintPlaced = true
            addView(TextView(context).apply {
                text = getString(R.string.brief_swipe_hint); textSize = 12.5f; setTextColor(T.sub)
                setPadding(0, dp(10), 0, dp(2))
            })
        }
        lines.forEach { addView(row(it, attribute, parent, review)) }
    }

    private fun row(line: BriefRender.Line, attribute: Boolean, parent: ViewGroup, review: Boolean = false): View =
        layoutInflater.inflate(R.layout.item_brief_row, parent, false).apply {
            val itemId = line.id
            if (itemId != null && line.clientId in actors) {
                if (review) {
                    findViewById<View>(R.id.rowReview).visibility = View.VISIBLE
                    findViewById<View>(R.id.rowKeep).setOnClickListener { act(line, BriefVerbs.ACCEPT, null, this) }
                    findViewById<View>(R.id.rowNotTask).setOnClickListener { act(line, BriefVerbs.NOT_TASK, null, this) }
                } else {
                    // Done is a swipe to the right (or hold for every verb), with
                    // Undo; and an accessibility action for TalkBack and switches.
                    swipeToDone(this, line)
                    ViewCompat.addAccessibilityAction(this, getString(R.string.brief_act_done)) { _, _ -> markDone(line, this); true }
                }
                setOnLongClickListener { showVerbs(line); true }
            }
            val nowMs = System.currentTimeMillis()
            val hot = BriefStory.late(thingOf(line), nowMs, BriefPolicy.deviceOffset(nowMs))
            findViewById<HgBeadView>(R.id.rowBead).show(HgFace.bead(line.kind, line.waitingOn, hot), T)
            findViewById<TextView>(R.id.rowTitle).also { it.text = line.title; it.setTextColor(T.text) }
            findViewById<TextView>(R.id.rowText).also {
                it.text = line.text
                it.setTextColor(T.sub)
                it.visibility = if (line.text.isBlank()) View.GONE else View.VISIBLE
            }
            findViewById<android.widget.Button>(R.id.rowKeep).also {
                it.backgroundTintList = android.content.res.ColorStateList.valueOf(T.disp); it.setTextColor(T.on)
            }
            findViewById<android.widget.Button>(R.id.rowNotTask).setTextColor(T.disp)
            // Late by the same rule as the headline and the day line
            // (BriefStory.late): a bill due today is not late at 2 AM, and a
            // 9 AM meeting is late at 10 even though its day is today.
            val late = BriefStory.late(thingOf(line), System.currentTimeMillis(), BriefPolicy.deviceOffset(System.currentTimeMillis()))
            findViewById<TextView>(R.id.rowMark).also {
                it.text = line.mark
                it.visibility = if (line.mark.isBlank()) View.GONE else View.VISIBLE
                it.setTextColor(if (late) T.hot else T.accent)
            }
            // Attribution only when a second app is writing. With one writer
            // the client id on every line is noise the user already knows.
            findViewById<TextView>(R.id.rowFrom).also {
                it.setTextColor(T.sub)
                it.visibility = if (attribute) View.VISIBLE else View.GONE
                if (attribute) it.text = getString(R.string.brief_from, originOf(line))
            }
            setOnClickListener { openItem(line) }
        }

    /**
     * Records your verb for the app that owns the item (BriefLife.act): it
     * is hidden here at once and the app applies it on its next pass. Off
     * the main thread: it may be the first database open.
     */
    private fun act(line: BriefRender.Line, verb: String, until: Long?, from: View? = null) {
        if (verb == BriefVerbs.DONE) { markDone(line, from); return }
        val itemId = line.id ?: return
        val app = applicationContext
        // Motion that explains (v0.31.0): the row dims and lifts away, then the
        // list closes over the gap and the headline rewrites itself. Instant
        // when animations are off.
        if (from != null && !from.motionOff()) {
            from.animate().alpha(0f).translationX(if (verb == BriefVerbs.NOT_TASK) -from.width * 0.3f else 0f)
                .translationY(if (verb == BriefVerbs.NOT_TASK) 0f else -dp(6).toFloat()).setDuration(260).start()
        }
        Thread {
            BriefLife.act(app, line.clientId, itemId, verb, until, "brief")
            runOnUiThread {
                if (!binding.root.motionOff()) TransitionManager.beginDelayedTransition(binding.root as ViewGroup)
                toast(when (verb) {
                    BriefVerbs.SNOOZE -> getString(R.string.brief_snoozed_toast,
                        android.text.format.DateFormat.format("EEE h:mm a", until ?: 0L).toString())
                    BriefVerbs.NOT_TASK -> getString(R.string.brief_not_task_toast)
                    else -> getString(R.string.brief_accepted_toast)
                })
                render()
            }
        }.start()
    }

    /**
     * Done, with Undo: the row slides away, the brief closes over it, and the
     * tick is held for [BriefUndo.HOLD_MS] (BriefActionReceiver.hold) while a
     * Snackbar offers Undo. Nothing reaches the owning app until the hold ends.
     */
    private fun markDone(line: BriefRender.Line, from: View?) {
        val itemId = line.id ?: return
        val app = applicationContext
        prefs().edit().putBoolean(PREF_SWIPE_LEARNT, true).apply()
        val gone = Runnable {
            Thread {
                BriefActionReceiver.hold(app, line.clientId, itemId)
                runOnUiThread {
                    if (!binding.root.motionOff()) TransitionManager.beginDelayedTransition(binding.root as ViewGroup)
                    render()
                    Snackbar.make(binding.root, getString(R.string.brief_done_short, line.title), BriefUndo.HOLD_MS.toInt())
                        .setAction(R.string.brief_act_undo) {
                            Thread { BriefActionReceiver.undo(app, line.clientId, itemId); runOnUiThread { render() } }.start()
                        }
                        .setBackgroundTint(T.disp).setTextColor(T.on).setActionTextColor(T.on)
                        .show()
                }
            }.start()
        }
        if (from != null && !from.motionOff() && from.isAttachedToWindow) {
            from.animate().translationX(from.width.toFloat()).alpha(0f).setDuration(200).withEndAction(gone).start()
        } else gone.run()
    }

    /**
     * Swipe a row right to mark it done. Vertical scrolling always wins: the
     * drag is claimed only once it is clearly sideways (past the touch slop
     * and at least 1.5x as wide as tall), and only to the right. Short of
     * 35% of the row it springs back. Taps and long-presses work as before.
     */
    @android.annotation.SuppressLint("ClickableViewAccessibility")   // the accessibility action above is the non-touch path
    private fun swipeToDone(v: View, line: BriefRender.Line) {
        val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop
        var x0 = 0f; var y0 = 0f; var swiping = false
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY; swiping = false; false }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - x0; val dy = e.rawY - y0
                    if (!swiping && dx > slop && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.5f) {
                        swiping = true
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                        view.cancelLongPress(); view.isPressed = false
                    }
                    if (swiping) {
                        val tx = maxOf(0f, dx)
                        view.translationX = tx
                        view.alpha = 1f - minOf(0.6f, tx / maxOf(1, view.width))
                    }
                    swiping
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    if (!swiping) false else {
                        swiping = false
                        if (e.actionMasked == android.view.MotionEvent.ACTION_UP && e.rawX - x0 > view.width * 0.35f) markDone(line, view)
                        else view.animate().translationX(0f).alpha(1f).setDuration(180).start()
                        true
                    }
                }
                else -> false
            }
        }
    }

    /** Long-press: every verb, with the three snooze choices spelled out. */
    private fun showVerbs(line: BriefRender.Line) {
        val now = System.currentTimeMillis()
        val choices = listOf(
            getString(R.string.brief_act_done) to { act(line, BriefVerbs.DONE, null) },
            getString(R.string.brief_snooze_later) to
                { act(line, BriefVerbs.SNOOZE, BriefVerbs.until(BriefVerbs.Snooze.LATER_TODAY, now)) },
            getString(R.string.brief_snooze_tomorrow) to
                { act(line, BriefVerbs.SNOOZE, BriefVerbs.until(BriefVerbs.Snooze.TOMORROW, now)) },
            getString(R.string.brief_snooze_weekend) to
                { act(line, BriefVerbs.SNOOZE, BriefVerbs.until(BriefVerbs.Snooze.WEEKEND, now)) },
            getString(R.string.brief_act_not_task) to { act(line, BriefVerbs.NOT_TASK, null) },
            getString(R.string.brief_act_open) to { openItem(line) }
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(line.title)
            .setItems(choices.map { it.first }.toTypedArray()) { _, which -> choices[which].second() }
            .show()
    }

    /**
     * What a tap on a line does.
     *
     * If the posting app supplied a link, open it. Otherwise show the item
     * in full — Medha cannot launch the app that wrote it, because it stores
     * a hashed namespace rather than the caller's package and will not guess
     * from a client id. For a paired web app it does know the origin, so
     * that is offered.
     *
     * The link has already been filtered to http(s) on write and again on
     * read; it is checked once more here because this is the line that
     * actually starts an activity.
     */
    private fun openItem(line: BriefRender.Line) {
        val link = line.link?.takeIf { BriefJson.isSafeLink(it) }
        if (link != null) {
            if (launch(link)) return
            // Fall through to the sheet rather than failing silently: a
            // device with no browser is rare but a dead tap is worse.
        }
        showDetail(line, link)
    }

    private fun launch(url: String): Boolean = runCatching {
        startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addCategory(Intent.CATEGORY_BROWSABLE)
        )
        true
    }.getOrElse { e ->
        if (e is ActivityNotFoundException) false else false
    }

    private fun showDetail(line: BriefRender.Line, link: String?) {
        val body = buildString {
            if (line.text.isNotBlank()) append(line.text).append("\n\n")
            // The countdown, not the post age: when a thing is due is what
            // the sheet is being opened to find out.
            append(getString(R.string.brief_item_meta, originOf(line), line.mark))
            if (link != null) append("\n").append(link)
        }

        // A notification-sourced line gets Save as its primary action: it is
        // the one thing on the brief that nothing else is keeping. Lines a
        // client posted already live in that client, so they keep Close.
        val saveable = SavePolicy.offersSave(line.clientId)

        val b = MaterialAlertDialogBuilder(this)
            .setTitle(line.title)
            .setMessage(body)
            // Not confirmed: one item is cheap to lose, the sheet showed
            // exactly what it was, and a confirmation on every single
            // dismissal is how a feature becomes one nobody uses.
        val reports = line.id != null && line.clientId in actors
        if (reports) {
            // The owning app collects verbs: Done goes back to it, rather than
            // a dismissal only this phone knows about.
            b.setNegativeButton(R.string.brief_act_done) { _, _ -> act(line, BriefVerbs.DONE, null) }
        } else b
            .setNegativeButton(R.string.dismiss) { _, _ ->
                // line.id first: BriefDismiss.apply() keys on the id when the
                // client sent one, so computing the title-based key here
                // would store a mark that matches nothing — Dismiss would
                // animate, the row would return on the next render, and
                // there would be no error anywhere.
                hub.dismiss(
                    listOf(BriefDismiss.key(line.clientId, line.id, line.title, line.dueAt))
                )
                toast(getString(R.string.dismissed_one))
                render()
            }

        // Three slots, four candidate actions, so one has to give. Close is
        // the one: back and a tap outside both close a Material dialog, which
        // makes it the only action here with another way to do it. It keeps
        // its slot whenever there is room.
        //
        //   posted by a client        Close · Dismiss · [Open]
        //   from the shade, no link   Save  · Dismiss · Close
        //   from the shade, link      Save  · Dismiss · Open
        //
        // Only a paired web app has an origin Medha can offer to open.
        val origin = webOriginFor(line.clientId)
        if (saveable) {
            b.setPositiveButton(R.string.brief_item_save) { _, _ -> save(line) }
        } else {
            b.setPositiveButton(R.string.close, null)
        }
        if (link != null) {
            b.setNeutralButton(R.string.brief_item_open) { _, _ -> launch(link) }
        } else if (origin != null) {
            b.setNeutralButton(R.string.brief_item_open_app) { _, _ -> launch(origin) }
        } else if (saveable) {
            b.setNeutralButton(R.string.close, null)
        }
        b.show()
    }

    /**
     * Hands a line to the save outbox, exactly as it reads.
     *
     * Verbatim by design: what this becomes — a note, a checklist, a
     * reminder — is decided in Quicksilver, by a person, and a decision
     * made on a rewritten copy is made on evidence that was already edited.
     *
     * Off the main thread because this can be the first thing in the app to
     * open the database, and that first open may run the v6 migration.
     * A plain Thread rather than a coroutine scope: the app has no
     * lifecycle-runtime dependency, and one insert does not justify adding
     * one.
     */
    private fun save(line: BriefRender.Line) {
        val now = System.currentTimeMillis()
        val row = SavePolicy.row(originOf(line), line.title, line.text, line.postedAt, now, line.kind, line.link)
            ?: return toast(getString(R.string.brief_save_nothing))
        val app = applicationContext
        Thread {
            // -1 is "this exact save is already waiting" (the UNIQUE index
            // refused it), which is an answer, not an error; -2 is ours for
            // "the write itself failed".
            val id = runCatching {
                MedhaDatabase.get(app).saveAdd(
                    now, row.postedAt, row.origin, row.title, row.text, row.truncated, row.fp,
                    row.kind, row.link
                )
            }.getOrElse { e ->
                Diagnostics.w(TAG, "save failed: ${e.message}")
                -2L
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                toast(getString(when {
                    id > 0L -> R.string.brief_saved
                    id == -1L -> R.string.brief_already_saved
                    else -> R.string.brief_save_failed
                }))
            }
        }.start()
    }

    /**
     * What to call a row's origin, in a person's words.
     *
     * Three sources, in order: the app a notification came from, the
     * posting client's registered NAME, and finally its id. Only the first
     * two are names; the third is a fallback that should be rare.
     *
     * Every row used to show the id, so the screen said "from admin" and
     * "from notifications" — a registry key and an internal bucket, and
     * neither is something the reader can do anything with. "admin" is
     * Quicksilver; "notifications" was WhatsApp, Teams and Outlook all at
     * once, which is the part a per-item source fixes rather than a
     * rename.
     *
     * The registry is read once per render and cached for that render:
     * resolving per row would re-read it for every line on the screen.
     */
    private var nameCache: Map<String, String> = emptyMap()

    private fun refreshNameCache() {
        nameCache = runCatching {
            com.adabala.medha.auth.ClientRegistry.get(this)
                .unordered()
                .associate { it.id to it.name.trim().ifBlank { it.id } }
        }.getOrDefault(emptyMap())
    }

    private fun originOf(line: BriefRender.Line): String =
        line.source?.takeIf { it.isNotBlank() }
            ?: nameCache[line.clientId]
            ?: line.clientId

    private fun webOriginFor(clientId: String): String? =
        runCatching {
            com.adabala.medha.auth.ClientRegistry.get(this)
                .unordered()
                .firstOrNull { it.id == clientId }
                ?.webOrigin
                ?.takeIf { BriefJson.isSafeLink(it) }
        }.getOrNull()

    /**
     * Clears every section, not just one.
     *
     * This is the user's home screen and the brief is the one surface other
     * apps can put content on it, so they get a way to empty it without
     * working out which app wrote what and revoking it. Confirmed first,
     * because it discards other apps' content and they cannot tell.
     */
    private fun confirmClearAll() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.brief_clear_all)
            .setMessage(R.string.brief_clear_all_body)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.brief_clear_all_confirm) { _, _ ->
                hub.clearAllBrief()
                render()
            }
            .show()
    }

    private companion object {
        /**
         * Capacity for "show me all of it".
         *
         * The store is bounded at eight sections of five, so this is the real
         * ceiling rather than a generous guess, and the screen never silently
         * drops a row the way a smaller number would.
         */
        const val EVERYTHING =
            BriefPolicy.MAX_SECTIONS * BriefPolicy.MAX_ITEMS_PER_SECTION

        const val TAG = "BriefActivity"

        /** Set by the first Done; until then the brief shows how (one quiet line). */
        const val PREF_SWIPE_LEARNT = "brief_swipe_learnt"
    }

    private fun prefs() = androidx.preference.PreferenceManager.getDefaultSharedPreferences(this)

    /** The how-to line shows at most once per render, above the first row that can be done. */
    private var hintPlaced = false

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    // Deliberately a second copy of MainActivity's helper rather than a shared
    // extension. A one-line wrapper is not worth a new file, and moving
    // MainActivity's would mean editing a 1500-line Activity to fix a compile
    // error in this one -- which is exactly how v0.17.0 lost the add-client
    // flow.
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}

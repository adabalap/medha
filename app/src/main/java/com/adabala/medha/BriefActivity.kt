package com.adabala.medha

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.LinearGradient
import android.graphics.Shader
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import com.adabala.medha.notify.BriefVerbs
import com.adabala.medha.notify.BriefLife
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.doOnLayout
import com.adabala.medha.databinding.ActivityBriefBinding
import com.adabala.medha.notify.BriefJson
import com.adabala.medha.notify.BriefDismiss
import com.adabala.medha.notify.BriefIcons
import com.adabala.medha.connect.SavePolicy
import com.adabala.medha.data.MedhaDatabase
import com.adabala.medha.diag.Diagnostics
import com.adabala.medha.notify.BriefPolicy
import com.adabala.medha.notify.BriefRender
import com.adabala.medha.notify.OrbitGeometry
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

    private var orbitShown = false
    /** Clients that collect verbs (they send heartbeats); refreshed each render. */
    private var actors: Set<String> = emptySet()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Material You, on this screen too. Must run before any view is
        // inflated: it swaps the theme's colour roles for the ones derived
        // from the wallpaper, and anything already inflated keeps the old
        // ones. A no-op below API 31, where there is no system palette.
        // No DynamicColors here: the brief keeps its own Mission control surfaces (Theme.Medha.Brief).
        binding = ActivityBriefBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // finish(), not navigateUp(): this is opened from a home-screen
        // widget, so there is no parent in the back stack to go up to. Back
        // and the close button both return to the launcher, which is what
        // the system brief does.
        paintHeadline()

        binding.briefToolbar.setNavigationOnClickListener { finish() }
        binding.briefToolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.brief_refresh -> { render(); true }
                R.id.brief_clear_all -> { confirmClearAll(); true }
                else -> false
            }
        }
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
        render()
    }

    /**
     * Sweeps the headline through the brief's own palette.
     *
     * The colours are the kind_* ones the rows already use, not a set picked
     * for this one view, so the headline reads as the top of the same screen
     * rather than decoration bolted onto it. They carry values-night
     * variants, so dark mode re-resolves them when the activity is recreated
     * and nothing here has to know which mode it is in.
     *
     * Only the BRAND is painted. It sits in a capsule beside the tagline,
     * which stays in secondary text: a gradient across the whole sentence
     * made the capsule noisy and left nothing for "పాదరసం" to stand out
     * against.
     *
     * doOnLayout, not post: a shader needs the view's width, and at the end
     * of onCreate that is still zero. The brand is wrap_content and capped
     * at one line, so its width is exactly the text and the sweep lands on
     * the glyphs rather than trailing off into empty space.
     */
    private fun paintHeadline() {
        binding.briefHeadline.doOnLayout { v ->
            val tv = v as android.widget.TextView
            val w = tv.width.toFloat()
            if (w <= 0f) return@doOnLayout
            tv.paint.shader = LinearGradient(
                0f, 0f, w, 0f,
                intArrayOf(
                    ContextCompat.getColor(this, R.color.kind_date),
                    ContextCompat.getColor(this, R.color.kind_bill),
                    ContextCompat.getColor(this, R.color.kind_event)
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            tv.invalidate()
        }
    }

    private fun render() {
        val now = System.currentTimeMillis()
        val sections = hub.brief()
        val container = binding.briefContainer
        // Once per render, not once per row.
        refreshNameCache()
        // Apps that collect your verbs (they send heartbeats, v0.28.0):
        // their rows get Done / Accept / Not a task.
        actors = BriefLife.beats(this).map { it.clientId }.toSet()
        container.removeAllViews()

        if (sections.isEmpty()) {
            binding.briefEmpty.visibility = View.VISIBLE
            binding.briefSubtitle.visibility = View.GONE
            binding.briefOverdue.visibility = View.GONE
            binding.briefOrbit.show(OrbitGeometry.layout(emptyList(), now, BriefPolicy.deviceOffset(now)), animate = false)
            return
        }

        binding.briefEmpty.visibility = View.GONE
        binding.briefSubtitle.visibility = View.VISIBLE

        val offset = BriefPolicy.deviceOffset(now)

        // TWO lanes, drawn differently on purpose.
        //
        // The agenda is what needs doing, and it stays ONE ranked list
        // banded by urgency -- the same ordering the widget draws, from the
        // same function, with the capacity opened up. This screen is what a
        // widget tap opens into, so a row must not move between the two.
        //
        // Open items are the leftovers: things an app mentioned that nobody
        // committed to and that carry no declared time. There the question
        // is not "what do I do" but "what is all this", so they are bucketed
        // by the app they came from and each bucket can be cleared in one
        // action. Bucketing the AGENDA that way would turn it back into an
        // inbox -- see BriefRender.byOrigin.
        val agenda = BriefTriage.only(sections, BriefTriage.Lane.AGENDA)
        val open = BriefTriage.only(sections, BriefTriage.Lane.OPEN)

        val face = BriefRender.face(
            agenda, now, offset, EVERYTHING
        )
        // The ring: settle onto it once per opening, then just redraw.
        binding.briefOrbit.show(OrbitGeometry.layout(face.lines.map { it.dueAt }, now, offset), animate = !orbitShown)
        orbitShown = true

        binding.briefSubtitle.text = resources.getQuantityString(
            R.plurals.brief_subtitle, face.contributors, face.contributors, face.total
        )

        if (face.overdue > 0) {
            binding.briefOverdue.visibility = View.VISIBLE
            binding.briefOverdue.text = getString(R.string.widget_overdue, face.overdue)
        } else {
            binding.briefOverdue.visibility = View.GONE
        }

        // Grouped by band, in band order. groupBy preserves encounter order
        // and the list is already banded, so the groups come out urgent
        // first without a second sort.
        val origins = face.lines.map { originOf(it) }.distinct().size
        // Waiting on someone else is a different kind of "to do": you chase,
        // you do not do. Pulled out of the urgency bands into its own group.
        val (waiting, mine) = face.lines.partition { it.waitingOn != null }
        mine.groupBy { it.band }.forEach { (band, lines) ->
            container.addView(bandHeader(band, lines.size, container))
            // Attribute when more than one ORIGIN is on screen, not more
            // than one client. Every notification-sourced row shares the
            // single client "notifications" while actually coming from
            // WhatsApp, Teams and Outlook, so counting clients hid exactly
            // the attribution worth showing.
            container.addView(bandCard(lines, origins > 1, container))
        }

        if (waiting.isNotEmpty()) {
            container.addView(waitingHeader(waiting.size, container))
            container.addView(bandCard(waiting.map { l ->
                val who = getString(R.string.brief_waiting_on, l.waitingOn)
                l.copy(text = if (l.text.isBlank()) who else "$who · ${l.text}")
            }, origins > 1, container))
        }

        renderOpenItems(open, now, offset, container)
    }

    private fun waitingHeader(count: Int, parent: ViewGroup): View =
        layoutInflater.inflate(R.layout.item_brief_band, parent, false).apply {
            findViewById<TextView>(R.id.bandLabel).also {
                it.setText(R.string.brief_waiting_header)
                it.setTextColor(getColor(R.color.band_later))
            }
            findViewById<TextView>(R.id.bandCount).text = getString(R.string.band_count, count)
            findViewById<View>(R.id.bandDismiss).visibility = View.GONE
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

        container.addView(openHeader(lines.size, container))
        BriefRender.byOrigin(lines).forEach { (key, group) ->
            // An app that collects verbs asked us to show these as To review:
            // things it found but nobody committed to. One tap to accept or
            // reject each, instead of a bucket-wide dismiss.
            val review = group.all { it.clientId in actors && it.id != null }
            container.addView(originHeader(key, group, container, review))
            // Already under the app's own heading, so repeating it on every
            // row is noise.
            container.addView(bandCard(group, false, container, review))
        }
    }

    private fun openHeader(count: Int, parent: ViewGroup): View =
        layoutInflater.inflate(R.layout.item_brief_band, parent, false).apply {
            findViewById<TextView>(R.id.bandLabel).also {
                it.setText(R.string.brief_open_items)
                it.setTextColor(getColor(R.color.band_later))
            }
            findViewById<TextView>(R.id.bandCount).text =
                getString(R.string.band_count, count)
            // No dismiss on this one: "clear everything nobody asked for"
            // across every app at once is a bigger action than it looks,
            // and the per-app buttons below say what they will take.
            findViewById<View>(R.id.bandDismiss).visibility = View.GONE
        }

    private fun originHeader(
        key: String,
        group: List<BriefRender.Line>,
        parent: ViewGroup,
        review: Boolean = false
    ): View = layoutInflater.inflate(R.layout.item_brief_band, parent, false).apply {
        val shown = group.firstOrNull()?.let { originOf(it) } ?: key
        findViewById<TextView>(R.id.bandLabel).also {
            it.text = if (review) getString(R.string.brief_to_review, shown) else shown
            it.setTextColor(getColor(if (review) R.color.brief_accent else R.color.band_later))
        }
        findViewById<TextView>(R.id.bandCount).text =
            getString(R.string.band_count, group.size)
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

    private fun bandHeader(band: BriefPolicy.Band?, count: Int, parent: ViewGroup): View =
        layoutInflater.inflate(R.layout.item_brief_band, parent, false).apply {
            findViewById<TextView>(R.id.bandLabel).also {
                it.setText(BriefIcons.label(band))
                // The one colour on this screen that does not follow the
                // system palette, for the same reason it does not in the
                // widget: a wallpaper must not be able to make "overdue"
                // look calm.
                it.setTextColor(getColor(BriefIcons.labelColor(band)))
            }
            findViewById<TextView>(R.id.bandCount).text =
                getString(R.string.band_count, count)
            findViewById<View>(R.id.bandDismiss).setOnClickListener {
                confirmDismissBand(band, count)
            }
        }

    /**
     * Dismissing a whole band.
     *
     * Confirmed, because it removes several things at once and the user
     * cannot see what a mistake cost until the next render. Not confirmed
     * for a single row: one item is cheap to lose and the sheet already
     * showed exactly what it was.
     */
    private fun confirmDismissBand(band: BriefPolicy.Band?, count: Int) {
        val label = getString(BriefIcons.label(band))
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.dismiss_group_title, label))
            .setMessage(getString(R.string.dismiss_group_body, count))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.dismiss) { _, _ ->
                val now = System.currentTimeMillis()
                val offset = BriefPolicy.deviceOffset(now)
                val keys = BriefDismiss.keysOf(hub.brief()) { _, item ->
                    BriefPolicy.bandOf(item.dueAt, now, offset) == band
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
        background = getDrawable(R.drawable.bg_brief_card)
        setPadding(dp(16), dp(4), dp(16), dp(4))
        lines.forEach { addView(row(it, attribute, parent, review)) }
    }

    private fun row(line: BriefRender.Line, attribute: Boolean, parent: ViewGroup, review: Boolean = false): View =
        layoutInflater.inflate(R.layout.item_brief_row, parent, false).apply {
            val itemId = line.id
            if (itemId != null && line.clientId in actors) {
                val primary = findViewById<ImageButton>(R.id.rowPrimary)
                val secondary = findViewById<ImageButton>(R.id.rowSecondary)
                primary.visibility = View.VISIBLE
                if (review) {
                    primary.contentDescription = getString(R.string.brief_act_accept)
                    primary.setOnClickListener { act(line, BriefVerbs.ACCEPT, null) }
                    secondary.visibility = View.VISIBLE
                    secondary.setOnClickListener { act(line, BriefVerbs.NOT_TASK, null) }
                } else {
                    primary.setOnClickListener { act(line, BriefVerbs.DONE, null) }
                }
                setOnLongClickListener { showVerbs(line); true }
            }
            findViewById<ImageView>(R.id.rowTile).setImageResource(BriefIcons.tile(line.kind))
            findViewById<ImageView>(R.id.rowPill).setImageResource(BriefIcons.pill(line.band))
            findViewById<ImageView>(R.id.rowIcon).setImageResource(BriefIcons.icon(line.kind))
            findViewById<TextView>(R.id.rowTitle).text = line.title
            findViewById<TextView>(R.id.rowText).also {
                it.text = line.text
                it.visibility = if (line.text.isBlank()) View.GONE else View.VISIBLE
            }
            findViewById<TextView>(R.id.rowMark).also {
                it.text = line.mark
                it.setTextColor(getColor(BriefIcons.labelColor(line.band)))
            }
            // Attribution only when a second app is writing. With one writer
            // the client id on every line is noise the user already knows.
            findViewById<TextView>(R.id.rowFrom).also {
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
    private fun act(line: BriefRender.Line, verb: String, until: Long?) {
        val itemId = line.id ?: return
        val app = applicationContext
        Thread {
            BriefLife.act(app, line.clientId, itemId, verb, until, "brief")
            runOnUiThread {
                toast(when (verb) {
                    BriefVerbs.DONE -> getString(R.string.brief_done_toast, originOf(line))
                    BriefVerbs.SNOOZE -> getString(R.string.brief_snoozed_toast,
                        android.text.format.DateFormat.format("EEE h:mm a", until ?: 0L).toString())
                    BriefVerbs.NOT_TASK -> getString(R.string.brief_not_task_toast)
                    else -> getString(R.string.brief_accepted_toast)
                })
                render()
            }
        }.start()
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
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    // Deliberately a second copy of MainActivity's helper rather than a shared
    // extension. A one-line wrapper is not worth a new file, and moving
    // MainActivity's would mean editing a 1500-line Activity to fix a compile
    // error in this one -- which is exactly how v0.17.0 lost the add-client
    // flow.
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}

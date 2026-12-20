package com.adabala.medha.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.res.ResourcesCompat
import com.adabala.medha.R
import com.adabala.medha.notify.HgFace
import com.adabala.medha.notify.WidgetLook
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** The typefaces the brief draws with; the system's Telugu face covers body Telugu. */
class HgFonts(private val context: Context) {
    private fun f(id: Int) = runCatching { ResourcesCompat.getFont(context, id) }.getOrNull()
    val sora: Typeface = f(R.font.sora_regular) ?: Typeface.DEFAULT
    val soraBold: Typeface = f(R.font.sora_semibold) ?: Typeface.DEFAULT_BOLD
    val telugu: Typeface = f(R.font.ramabhadra) ?: Typeface.DEFAULT_BOLD
    val body: Typeface = Typeface.DEFAULT
    val bodyMedium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
}

/**
 * The drawn pieces of the brief (v0.31.0), shared by the home-screen widget
 * ([HgWidgetPainter]) and the brief screen's views, so both show the same
 * thermometer, moon and ticks. Sizes are in px; callers pass [d] = density.
 */
object HgArt {

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }

    fun withAlpha(c: Int, a: Int) = (c and 0x00FFFFFF) or (a shl 24)

    /** The panel: a three-stop gradient corner to corner, rounded. */
    /**
     * [p] with a gradient and the given opacity. Always use this for a shader:
     * a Paint's alpha also fades its shader, and [p] is shared, so a gradient
     * set straight on it drew at whatever alpha the last fill left (v0.31.2:
     * the widget panel at ~15% after the first redraw, the mercury always faint).
     */
    private fun shade(s: Shader, alpha: Int = 0xFF): Paint {
        p.color = (alpha.coerceIn(0, 255) shl 24)
        p.shader = s
        return p
    }

    fun panel(c: Canvas, w: Float, h: Float, t: WidgetLook.Theme, radius: Float, alpha: Int = 0xFF) {
        c.drawRoundRect(RectF(0f, 0f, w, h), radius, radius,
            shade(LinearGradient(0f, 0f, w, h, intArrayOf(t.top, t.mid, t.bottom), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP), alpha))
        p.shader = null
    }

    /**
     * The glass of the Hg thermometer as one outline (v0.31.1): a rounded top,
     * the tube's sides, and a smooth flare into the bulb on both sides, so tube
     * and bulb read as a single piece of glass. The mercury is the same outline
     * inset, which keeps it centred in the tube at any size.
     */
    private fun glassPath(cx: Float, top: Float, a: Float, by: Float, r: Float): Path {
        val th = Math.asin((a / r).coerceAtMost(0.99f).toDouble())
        val e = th + 0.28
        val jy = by - Math.sqrt((r * r - a * a).toDouble()).toFloat()
        val eDeg = Math.toDegrees(e).toFloat()
        return Path().apply {
            moveTo(cx - a, top + a)
            arcTo(RectF(cx - a, top, cx + a, top + 2 * a), 180f, 180f)
            lineTo(cx + a, jy - r * 0.35f)
            quadTo(cx + a, jy, cx + r * sin(e).toFloat(), by - r * cos(e).toFloat())
            arcTo(RectF(cx - r, by - r, cx + r, by + r), -90f + eDeg, 360f - 2 * eDeg)
            quadTo(cx - a, jy, cx - a, jy - r * 0.35f)
            close()
        }
    }

    /**
     * The Hg thermometer. [level] 0 (5 AM, in the bulb) .. 1 (11 PM, the top).
     * Bright silver mercury, deeper silver on light paper, red when [fever]
     * (something is late). Marks beside the glass for timed things today,
     * hollow once past. [nowText] sits in a pill beside the meniscus, moved in
     * so it never leaves [maxRight].
     */
    fun thermometer(
        c: Canvas, cx: Float, top: Float, bottom: Float, tubeW: Float, bulbR: Float, level: Float,
        marks: List<HgFace.Mark>, fever: Boolean, t: WidgetLook.Theme, d: Float, fonts: HgFonts,
        labels: Boolean = false, nowText: String? = null, maxRight: Float = Float.MAX_VALUE,
        band: Pair<Float, Float>? = null
    ) {
        val a = tubeW / 2
        val by = bottom - bulbR
        val lightPaper = !t.dark
        val y0 = by - bulbR * 0.35f - 4 * d
        val y1 = top + a + 2 * d
        fun yAt(l: Float) = y0 - (y0 - y1) * l.coerceIn(0f, 1f)

        // Glass.
        val glass = glassPath(cx, top, a, by, bulbR)
        p.style = Paint.Style.FILL
        p.color = WidgetLook.glassFill(t)
        c.drawPath(glass, p)
        stroke.strokeWidth = 1.4f * d
        stroke.color = if (lightPaper) withAlpha(t.text, 0x4D) else 0x73FFFFFF
        c.drawPath(glass, stroke)

        // Mercury: the same outline, inset, cut at the level.
        val ia = a * 0.62f
        val ir = bulbR * 0.76f
        val ly = yAt(level)
        // Mercury: deep violet on light paper, bright on dark, red when late (WidgetLook.mercury).
        val metal = WidgetLook.mercury(t, fever)
        c.save()
        c.clipRect(cx - bulbR - d, ly - ia, cx + bulbR + d, bottom + d)
        c.drawPath(glassPath(cx, ly - ia, ia, by, ir),
            shade(LinearGradient(cx - ir, 0f, cx + ir, 0f, metal, floatArrayOf(0f, 0.28f, 0.48f, 0.66f, 1f), Shader.TileMode.CLAMP)))
        p.shader = null
        c.restore()

        // Light on the glass: a small glint on the bulb only. The long streak
        // down the tube read as a second, thinner gauge beside the mercury
        // (v0.32.0), and the eye had to work out which line was the reading.
        stroke.color = 0x8CFFFFFF.toInt(); stroke.strokeWidth = maxOf(1.2f * d, a * 0.22f)
        c.drawArc(RectF(cx - bulbR * 0.54f, by - bulbR * 0.54f, cx - bulbR * 0.10f, by - bulbR * 0.10f), 189f, 90f, false, stroke)

        // Hg on the bulb.
        val hg = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = fonts.soraBold; textSize = bulbR * 0.62f; textAlign = Paint.Align.CENTER
            color = if (lightPaper || (fever && !t.dark)) 0xFFFFFFFF.toInt() else 0xFF2B2F3A.toInt()
        }
        c.drawText("Hg", cx, by + bulbR * 0.22f, hg)

        // The scale: notches on the glass; words to the left when there is room.
        val notch = if (lightPaper) withAlpha(t.text, 0x73) else 0x99FFFFFF.toInt()
        val words = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = fonts.sora; textSize = 11f * d; color = t.sub; textAlign = Paint.Align.RIGHT }
        for ((min, word) in listOf(360 to "6 AM", 720 to "noon", 1080 to "6 PM")) {
            val ny = yAt(HgFace.level(min))
            stroke.color = notch; stroke.strokeWidth = 1.2f * d
            c.drawLine(cx + a - d, ny, cx + a - a * 0.55f, ny, stroke)
            if (labels) c.drawText(word, cx - a - 8 * d, ny + 4 * d, words)
        }

        // Rahu kalam: a faint bar just left of the glass, across its levels.
        if (band != null) {
            p.color = withAlpha(t.hot, 0x66)
            val bx = cx - a - 7 * d
            c.drawRoundRect(RectF(bx, yAt(band.second), bx + 3 * d, yAt(band.first)), 1.5f * d, 1.5f * d, p)
        }

        // Timed things today, beside the glass.
        for (m in marks) {
            val my = yAt(m.level)
            val mx = cx + a + 6 * d
            if (m.past) { stroke.color = t.sub; stroke.strokeWidth = 1.2f * d; c.drawCircle(mx, my, 2.8f * d, stroke) }
            else { p.color = t.accent; c.drawCircle(mx, my, 3f * d, p) }
        }

        // Now, in a pill beside the meniscus, never past maxRight.
        if (nowText != null) {
            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = fonts.soraBold; textSize = 12.5f * d; color = t.text }
            val pw = tp.measureText(nowText) + 16 * d
            val px = minOf(cx + a + 12 * d, maxRight - pw - 2 * d)
            p.color = if (lightPaper) withAlpha(t.text, 0x14) else 0x29FFFFFF
            c.drawRoundRect(RectF(px, ly - 11 * d, px + pw, ly + 11 * d), 11 * d, 11 * d, p)
            c.drawText(nowText, px + 8 * d, ly + 4.5f * d, tp)
        }
    }

    /** The Moon as it is: [lit] 0..1, the right side lit while growing. */
    fun moon(c: Canvas, cx: Float, cy: Float, r: Float, lit: Float, waxing: Boolean, litColor: Int, darkColor: Int) {
        p.color = darkColor; c.drawCircle(cx, cy, r, p)
        val k = 1f - 2f * lit                           // terminator: +1 new .. -1 full
        val path = Path()
        val side = if (waxing) 1f else -1f
        // Outer limb: the lit half.
        path.addArc(RectF(cx - r, cy - r, cx + r, cy + r), -90f, 180f * side)
        // Terminator back to the top: an ellipse of half-width |k|·r, bulging away from the lit limb when gibbous.
        val rx = abs(k) * r
        // From the bottom: through the left (+180) for a growing gibbous or a shrinking crescent,
        // through the right (-180) for a growing crescent or a shrinking gibbous.
        val gibbous = k < 0
        path.arcTo(RectF(cx - rx, cy - r, cx + rx, cy + r), 90f, if (gibbous == waxing) 180f else -180f)
        path.close()
        p.color = litColor; c.drawPath(path, p)
    }

    /** A tick in a circle; filled when [done]. */
    fun check(c: Canvas, cx: Float, cy: Float, r: Float, color: Int, onColor: Int, done: Boolean, d: Float) {
        if (done) { p.color = color; c.drawCircle(cx, cy, r, p) }
        else { stroke.color = color; stroke.strokeWidth = 1.6f * d; c.drawCircle(cx, cy, r, stroke) }
        stroke.color = if (done) onColor else color; stroke.strokeWidth = 1.8f * d
        stroke.strokeJoin = Paint.Join.ROUND
        val s = r / 9.2f
        val path = Path().apply { moveTo(cx - 4.4f * s, cy + 0.3f * s); lineTo(cx - 1.4f * s, cy + 3.3f * s); lineTo(cx + 4.5f * s, cy - 2.9f * s) }
        c.drawPath(path, stroke)
    }

    /** The day's muggu: one petal per thing on today's list, drawn as each is done. */
    fun kolam(c: Canvas, cx: Float, cy: Float, r: Float, total: Int, done: Int, col: Int, faint: Int, d: Float, drawn: Float = 1f) {
        p.color = faint
        for (i in -3..3) for (j in -3..3) if (abs(i) + abs(j) <= 4) c.drawCircle(cx + i * r / 3.2f, cy + j * r / 3.2f, 1.4f * d, p)
        val n = maxOf(total, 4)
        for (k in 0 until n) {
            val a = k.toFloat() / n * 2 * PI.toFloat() - PI.toFloat() / 2
            val a1 = a - PI.toFloat() / n * 0.85f; val a2 = a + PI.toFloat() / n * 0.85f
            val path = Path().apply {
                moveTo(cx, cy)
                quadTo(cx + cos(a1) * r * 0.95f, cy + sin(a1) * r * 0.95f, cx + cos(a) * r, cy + sin(a) * r)
                quadTo(cx + cos(a2) * r * 0.95f, cy + sin(a2) * r * 0.95f, cx, cy)
            }
            val isDone = k < done
            stroke.color = if (isDone) col else faint
            stroke.strokeWidth = (if (isDone) 1.8f else 1f) * d
            if (isDone && k == done - 1 && drawn < 1f) {
                val m = android.graphics.PathMeasure(path, false)
                val part = Path(); m.getSegment(0f, m.length * drawn, part, true); c.drawPath(part, stroke)
            } else c.drawPath(path, stroke)
        }
        if (total > 0 && done >= total) { stroke.color = col; stroke.strokeWidth = 1.6f * d; c.drawCircle(cx, cy, r * 1.12f, stroke) }
    }

    /** Text in a box: wraps to [maxLines], ellipsised. Returns the height used. */
    fun text(c: Canvas, s: CharSequence, x: Float, y: Float, w: Float, paint: TextPaint, maxLines: Int = 1, spacing: Float = 1f): Float {
        if (w <= 0) return 0f
        val l = StaticLayout.Builder.obtain(s, 0, s.length, paint, w.toInt())
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(maxLines).setEllipsize(TextUtils.TruncateAt.END)
            .setLineSpacing(0f, spacing).setIncludePad(false).build()
        c.save(); c.translate(x, y); l.draw(c); c.restore()
        return l.height.toFloat()
    }
}

/** What the widget shows, decided elsewhere (BriefWidgets, from HgFace and BriefStory). */
data class HgWidgetData(
    val weekdayTe: String,
    /** The festival in Telugu, if today has one. */
    val festivalTe: String?,
    val tithiTe: String,
    val sunLine: String,
    val count: Int,
    val countLabel: String,
    val rows: List<Row>,
    val more: Int,
    val level: Float,
    val marks: List<HgFace.Mark>,
    val fever: Boolean,
    val moonLit: Float,
    val moonWaxing: Boolean,
    val kolamTotal: Int,
    val kolamDone: Int,
    /** "as of 2:10 PM" when the brief's app has gone quiet; null when current. */
    val asOf: String? = null
) {
    /**
     * [glyph] says what the row is (HgFace.glyph); [held] is a tick being
     * held for Undo (BriefUndo), drawn as "Done" with Undo in place of the mark.
     */
    data class Row(val whenText: String, val hot: Boolean, val title: String, val doable: Boolean,
                   val glyph: HgFace.Glyph = HgFace.Glyph.NOTE, val held: Boolean = false)
}

/** Draws the whole Hg widget into one bitmap, exactly the size of its slot. */
class HgWidgetPainter(private val context: Context) {
    private val fonts by lazy { HgFonts(context) }

    fun draw(size: HgFace.Size, wDp: Float, hDp: Float, t: WidgetLook.Theme, data: HgWidgetData, bgPct: Int = 100): Bitmap {
        val d = context.resources.displayMetrics.density
        val fs = context.resources.configuration.fontScale.coerceIn(0.85f, 1.15f)
        val w = (wDp * d).toInt().coerceAtLeast(1); val h = (hDp * d).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        HgArt.panel(c, w.toFloat(), h.toFloat(), t, 28 * d, WidgetLook.bgOpacity(t, bgPct) * 255 / 100)

        fun tp(face: Typeface, sp: Float, color: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face; textSize = sp * d * fs; this.color = color }

        if (t.mood == "kolam") {
            val kx = if (size == HgFace.Size.S2X2) w * 0.62f else (HgFace.LEFT_W * 0.62f) * d
            HgArt.kolam(c, kx, h * 0.55f, minOf(w, h) * 0.28f, data.kolamTotal, data.kolamDone, t.accent, HgArt.withAlpha(t.text, 0x2E), d)
        }

        val small = size == HgFace.Size.S2X2
        // The thermometer, thick and centred in its strip (v0.31.1).
        val stripCx = (if (small) 23f else 27f) * d
        HgArt.thermometer(c, stripCx, 12 * d, h - 10 * d, (if (small) 18f else 20f) * d, (if (small) 14f else 16f) * d,
            data.level, data.marks, data.fever, t, d, fonts)

        // ---- the almanac column
        val lx = (if (small) HgFace.SMALL_LEFT else 52f) * d
        val lw = (if (small) w.toFloat() else HgFace.LEFT_W * d) - lx - 6 * d
        var y = 11 * d
        val brand = android.text.SpannableStringBuilder().apply {
            append("పాదరసం", android.text.style.ForegroundColorSpan(t.accent), 0)
            append("  |  ", android.text.style.ForegroundColorSpan(HgArt.withAlpha(t.sub, 0x66)), 0)
            append("Hg", android.text.style.ForegroundColorSpan(t.sub), 0)
        }
        y += HgArt.text(c, brand, lx, y, lw, tp(fonts.soraBold, 11.5f, t.sub)) + 3 * d
        y += HgArt.text(c, data.weekdayTe, lx, y, lw, tp(fonts.telugu, if (small) 19f else 21f, t.disp)) + 2 * d
        val big = tp(fonts.soraBold, if (small) 36f else 42f, t.text).apply { letterSpacing = -0.04f }
        val num = data.count.toString()
        val base = y + big.textSize * 0.92f
        c.drawText(num, lx, base, big)
        // What is counted, in two short lines beside the number: "things / today".
        val (w1, w2) = HgFace.countWords(data.count, data.countLabel)
        val wordP = tp(fonts.body, if (small) 12f else 13f, t.sub)
        val wx = lx + big.measureText(num) + 6 * d
        c.drawText(w1, wx, base - wordP.textSize * 1.1f, wordP)
        c.drawText(w2, wx, base, wordP)

        if (!small) {
            val tailP = tp(fonts.body, 12f, t.sub)
            val festP = tp(fonts.body, 13f, t.accent)
            var by = h - 12 * d
            // Bottom-up: tithi (or the sun line), then the festival above it.
            if (size == HgFace.Size.S4X4) {
                by -= HgArt.text(c, data.sunLine, lx, by - 15 * d, lw, tailP).let { 15 * d }
                HgArt.moon(c, lx + 9 * d, by - 18 * d, 9 * d, data.moonLit, data.moonWaxing, t.accent, HgArt.withAlpha(t.sub, 0x55))
                c.drawText("${(data.moonLit * 100).toInt()}% lit", lx + 24 * d, by - 14 * d, tailP)
                by -= 30 * d
            }
            HgArt.text(c, data.tithiTe, lx, by - 15 * d, lw, tailP)
            if (data.festivalTe != null) HgArt.text(c, data.festivalTe, lx, by - 32 * d, lw, festP)
        }

        // ---- the list
        val boxes = HgFace.rows(size, wDp, hDp)
        val sep = Paint().apply { color = HgArt.withAlpha(t.text, 0x1F); strokeWidth = d }
        boxes.forEachIndexed { i, b ->
            val row = data.rows.getOrNull(i) ?: return@forEachIndexed
            val bx = b.x * d; val byy = b.y * d; val bw = b.w * d
            val chk = HgFace.check(b)
            val textW = bw - chk.w * d - 4 * d
            c.drawText(if (row.held) DONE else row.whenText, bx, byy + 12 * d, tp(fonts.soraBold, 10.5f, if (row.hot && !row.held) t.hot else t.accent))
            HgArt.text(c, row.title, bx, byy + 15 * d, textW, tp(fonts.bodyMedium, 13f, if (row.held) HgArt.withAlpha(t.text, 0x80) else t.text),
                maxLines = if (small) 2 else 2, spacing = 0.95f)
            if (row.held) {
                // Held for Undo: the row says Done, the mark becomes Undo.
                val up = tp(fonts.soraBold, 11.5f, t.accent)
                val uw = up.measureText(UNDO)
                c.drawText(UNDO, chk.cx * d - uw / 2, chk.cy * d + 4 * d, up)
            } else {
                drawGlyph(c, row.glyph, chk.cx * d, chk.cy * d, d, if (row.hot) t.hot else t.sub)
            }
            if (!small && i < boxes.size - 1 && data.rows.getOrNull(i + 1) != null) c.drawLine(bx, byy + b.h * d, bx + bw, byy + b.h * d, sep)
        }
        if (!small && data.more > 0) {
            val last = boxes.last()
            val my = (last.y + last.h) * d + 13 * d
            if (my < h - 4 * d) c.drawText("+${data.more} more in the brief", last.x * d, my, tp(fonts.body, 11.5f, t.sub))
        }
        // The brief's app has gone quiet: say how old this is, in the top
        // right corner, rather than show old items as if they were current.
        if (data.asOf != null) {
            val ap = tp(fonts.soraBold, 10.5f, t.hot)
            val txt = "as of ${data.asOf}"
            c.drawText(txt, w - ap.measureText(txt) - 14 * d, h - 9 * d, ap)
        }
        return bmp
    }

    /**
     * The mark at a row's end, by what the row is. A task you can finish is
     * an empty box (the one mark that looks like a control, because it is
     * one); everything else is the kind's icon, shared with the brief screen
     * (BriefIcons) so one shape means one thing in both places.
     */
    private fun drawGlyph(c: Canvas, g: HgFace.Glyph, cx: Float, cy: Float, d: Float, color: Int) {
        if (g == HgFace.Glyph.TASK) {
            val r = 8.5f * d
            val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.8f * d; this.color = color }
            c.drawRoundRect(RectF(cx - r, cy - r, cx + r, cy + r), 4.5f * d, 4.5f * d, sp)
            return
        }
        val res = when (g) {
            HgFace.Glyph.BILL -> R.drawable.ic_kind_bill
            HgFace.Glyph.DATE -> R.drawable.ic_kind_date
            HgFace.Glyph.EVENT -> R.drawable.ic_kind_event
            HgFace.Glyph.WAITING -> R.drawable.ic_kind_waiting
            HgFace.Glyph.NUDGE -> R.drawable.ic_kind_nudge
            HgFace.Glyph.ALERT -> R.drawable.ic_kind_alert
            else -> R.drawable.ic_kind_note
        }
        val dr = androidx.core.content.ContextCompat.getDrawable(context, res)?.mutate() ?: return
        dr.setTint(color)
        val half = (10 * d).toInt()
        dr.setBounds((cx - half).toInt(), (cy - half).toInt(), (cx + half).toInt(), (cy + half).toInt())
        dr.draw(c)
    }

    private companion object {
        const val DONE = "Done"
        const val UNDO = "Undo"
    }
}

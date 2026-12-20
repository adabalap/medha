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
    fun panel(c: Canvas, w: Float, h: Float, t: WidgetLook.Theme, radius: Float) {
        p.shader = LinearGradient(0f, 0f, w, h, intArrayOf(t.top, t.mid, t.bottom), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawRoundRect(RectF(0f, 0f, w, h), radius, radius, p)
        p.shader = null
    }

    /**
     * The Hg thermometer. [level] 0 (5 AM, in the bulb) .. 1 (11 PM, the top).
     * Silver mercury that reads on its paper; red when [fever] (something is
     * late). Marks on the glass for timed things today; hollow once past.
     */
    fun thermometer(
        c: Canvas, x: Float, y: Float, w: Float, h: Float, level: Float, marks: List<HgFace.Mark>,
        fever: Boolean, t: WidgetLook.Theme, d: Float, fonts: HgFonts,
        ticks: Boolean = true, labels: Boolean = false, nowText: String? = null
    ) {
        val cx = x + w / 2
        val bulbR = w * 0.42f
        val bulbY = y + h - bulbR - 1.5f * d
        val tubeW = w * 0.40f
        val inner = tubeW * 0.62f
        val top = y + 3 * d
        val y0 = bulbY - bulbR * 0.55f
        val span = y0 - top - tubeW / 2
        fun yAt(l: Float) = y0 - span * l.coerceIn(0f, 1f)

        val glass = t.glass
        // Scale: 6 AM, noon, 6 PM.
        if (ticks) {
            stroke.strokeWidth = 1.2f * d; stroke.color = t.sub
            for ((min, word) in listOf(360 to "6 AM", 720 to "noon", 1080 to "6 PM")) {
                val ty = yAt(HgFace.level(min))
                c.drawLine(cx - tubeW / 2 - 5 * d, ty, cx - tubeW / 2 - 1.5f * d, ty, stroke)
                if (labels) {
                    val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = fonts.sora; textSize = 10.5f * d; color = t.sub; textAlign = Paint.Align.RIGHT }
                    c.drawText(word, cx - tubeW / 2 - 9 * d, ty + 3.6f * d, tp)
                }
            }
        }
        // Glass.
        p.color = withAlpha(glass, 0x14); p.style = Paint.Style.FILL
        val tube = RectF(cx - tubeW / 2, top, cx + tubeW / 2, bulbY)
        c.drawRoundRect(tube, tubeW / 2, tubeW / 2, p)
        c.drawCircle(cx, bulbY, bulbR, p)
        stroke.strokeWidth = 1.2f * d; stroke.color = withAlpha(glass, 0x61)
        c.drawRoundRect(tube, tubeW / 2, tubeW / 2, stroke)
        c.drawCircle(cx, bulbY, bulbR, stroke)

        // Mercury.
        val lightPaper = WidgetLook.contrast(t.top, 0xFF000000.toInt()) > 10.0
        val metal = when {
            fever -> intArrayOf(0xFFFFD9CC.toInt(), 0xFFFF7A59.toInt(), 0xFFB3261E.toInt())
            lightPaper -> intArrayOf(0xFFE6E9EF.toInt(), 0xFF8E97A7.toInt(), 0xFF3B4251.toInt())
            else -> intArrayOf(0xFFFFFFFF.toInt(), 0xFFC3C9D4.toInt(), 0xFF6B7385.toInt())
        }
        val lv = yAt(level)
        p.shader = LinearGradient(cx - inner / 2, 0f, cx + inner / 2, 0f, metal, null, Shader.TileMode.CLAMP)
        c.drawRoundRect(RectF(cx - inner / 2, lv, cx + inner / 2, bulbY), inner / 2, inner / 2, p)
        p.shader = LinearGradient(cx - bulbR, 0f, cx + bulbR, 0f, metal, null, Shader.TileMode.CLAMP)
        c.drawCircle(cx, bulbY, bulbR * 0.74f, p)
        p.shader = null
        // The glint down the column.
        p.color = 0x8CFFFFFF.toInt()
        val glint = (bulbY - lv - bulbR).coerceAtLeast(0f)
        if (glint > 0) c.drawRoundRect(RectF(cx - inner / 2 + inner * 0.18f, lv + 2 * d, cx - inner / 2 + inner * 0.40f, lv + 2 * d + glint), d, d, p)
        // Hg on the bulb.
        val hg = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = fonts.soraBold; textSize = bulbR * 0.62f; color = 0xFFFFFFFF.toInt(); textAlign = Paint.Align.CENTER }
        c.drawText("Hg", cx, bulbY + hg.textSize * 0.36f, hg)

        // Marks for timed things today.
        for (m in marks) {
            val my = yAt(m.level)
            if (m.past) { stroke.color = t.sub; stroke.strokeWidth = 1.2f * d; c.drawCircle(cx + tubeW / 2 + 5 * d, my, 2.8f * d, stroke) }
            else { p.color = t.accent; c.drawCircle(cx + tubeW / 2 + 5 * d, my, 3f * d, p) }
        }
        if (nowText != null) {
            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = fonts.soraBold; textSize = 12f * d; color = t.text }
            c.drawText(nowText, cx + tubeW / 2 + 12 * d, lv + 4 * d, tp)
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
    val kolamDone: Int
) {
    data class Row(val whenText: String, val hot: Boolean, val title: String, val doable: Boolean)
}

/** Draws the whole Hg widget into one bitmap, exactly the size of its slot. */
class HgWidgetPainter(private val context: Context) {
    private val fonts by lazy { HgFonts(context) }

    fun draw(size: HgFace.Size, wDp: Float, hDp: Float, t: WidgetLook.Theme, data: HgWidgetData): Bitmap {
        val d = context.resources.displayMetrics.density
        val fs = context.resources.configuration.fontScale.coerceIn(0.85f, 1.15f)
        val w = (wDp * d).toInt().coerceAtLeast(1); val h = (hDp * d).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        HgArt.panel(c, w.toFloat(), h.toFloat(), t, 28 * d)

        fun tp(face: Typeface, sp: Float, color: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face; textSize = sp * d * fs; this.color = color }

        if (t.mood == "kolam") {
            val kx = if (size == HgFace.Size.S2X2) w * 0.62f else (HgFace.LEFT_W * 0.62f) * d
            HgArt.kolam(c, kx, h * 0.55f, minOf(w, h) * 0.28f, data.kolamTotal, data.kolamDone, t.accent, HgArt.withAlpha(t.text, 0x2E), d)
        }

        val small = size == HgFace.Size.S2X2
        val thermoW = (if (small) 24f else 28f) * d
        val thermoX = (if (small) 8f else 10f) * d
        HgArt.thermometer(c, thermoX, 10 * d, thermoW, h - 20 * d, data.level, data.marks, data.fever, t, d, fonts)

        // ---- the almanac column
        val lx = thermoX + thermoW + 8 * d
        val lw = (if (small) w.toFloat() else HgFace.LEFT_W * d) - lx - 6 * d
        var y = 11 * d
        val brand = android.text.SpannableStringBuilder().apply {
            append("పాదరసం", android.text.style.ForegroundColorSpan(t.accent), 0)
            append("  Hg", android.text.style.ForegroundColorSpan(t.sub), 0)
        }
        y += HgArt.text(c, brand, lx, y, lw, tp(fonts.soraBold, 11.5f, t.sub)) + 3 * d
        y += HgArt.text(c, data.weekdayTe, lx, y, lw, tp(fonts.telugu, if (small) 19f else 21f, t.disp)) + 2 * d
        val big = tp(fonts.soraBold, if (small) 36f else 42f, t.text).apply { letterSpacing = -0.04f }
        val num = data.count.toString()
        val base = y + big.textSize * 0.92f
        c.drawText(num, lx, base, big)
        c.drawText(" " + data.countLabel, lx + big.measureText(num), base, tp(fonts.body, 13f, t.sub))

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
            c.drawText(row.whenText, bx, byy + 12 * d, tp(fonts.soraBold, 10.5f, if (row.hot) t.hot else t.accent))
            HgArt.text(c, row.title, bx, byy + 15 * d, textW, tp(fonts.bodyMedium, 13f, t.text), maxLines = if (small) 2 else 2, spacing = 0.95f)
            if (row.doable) HgArt.check(c, chk.cx * d, chk.cy * d, 11 * d, t.accent, t.on, false, d)
            if (!small && i < boxes.size - 1 && data.rows.getOrNull(i + 1) != null) c.drawLine(bx, byy + b.h * d, bx + bw, byy + b.h * d, sep)
        }
        if (!small && data.more > 0) {
            val last = boxes.last()
            val my = (last.y + last.h) * d + 13 * d
            if (my < h - 4 * d) c.drawText("+${data.more} more in the brief", last.x * d, my, tp(fonts.body, 11.5f, t.sub))
        }
        return bmp
    }
}

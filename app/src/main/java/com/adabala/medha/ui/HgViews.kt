package com.adabala.medha.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.provider.Settings
import android.text.TextPaint
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import com.adabala.medha.notify.HgFace
import com.adabala.medha.notify.WidgetLook

/** True when the person has turned animations off (Settings → Accessibility → Remove animations). */
fun View.motionOff(): Boolean = runCatching {
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
}.getOrDefault(false)

/**
 * The brief screen's Hg thermometer (v0.31.0): the widget's, large, with hour
 * words and the time beside the mercury. On opening, the mercury rises from
 * the bulb to now.
 */
class HgThermometerView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val fonts by lazy { HgFonts(context) }
    private var theme: WidgetLook.Theme? = null
    private var target = 0f
    private var shown = 0f
    private var marks: List<HgFace.Mark> = emptyList()
    private var fever = false
    private var nowText: String? = null
    private var anim: ValueAnimator? = null

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES }

    fun show(t: WidgetLook.Theme, level: Float, marks: List<HgFace.Mark>, fever: Boolean, nowText: String, rise: Boolean, spoken: String) {
        theme = t; target = level; this.marks = marks; this.fever = fever; this.nowText = nowText
        contentDescription = spoken
        anim?.cancel()
        if (rise && !motionOff()) {
            anim = ValueAnimator.ofFloat(0f, level).apply {
                duration = 1100; interpolator = DecelerateInterpolator(1.6f)
                addUpdateListener { shown = it.animatedValue as Float; invalidate() }
                start()
            }
        } else { shown = level; invalidate() }
    }

    override fun onDraw(canvas: Canvas) {
        val t = theme ?: return
        val d = resources.displayMetrics.density
        val tubeW = 38 * d
        val bulbR = 30 * d
        // Room on the right for the time pill, on the left for the hour words; the glass between.
        val pill = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = fonts.soraBold; textSize = 12.5f * d }
            .measureText(nowText ?: "") + 16 * d
        val cx = (width - pill - 12 * d - tubeW / 2).coerceAtLeast(bulbR + 44 * d)
        HgArt.thermometer(canvas, cx, 2 * d, height - 2 * d, tubeW, bulbR, shown, marks, fever, t, d, fonts,
            labels = true, nowText = if (shown >= target - 0.001f) nowText else null, maxRight = width.toFloat())
    }
}

/** The Moon as it is tonight. */
/** A row's bead on the brief screen: the same drop as the widget's (HgArt.bead). */
class HgBeadView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private var bead = HgFace.Bead.SOLID
    private var theme: WidgetLook.Theme? = null

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    fun show(b: HgFace.Bead, t: WidgetLook.Theme) { bead = b; theme = t; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val t = theme ?: return
        val d = resources.displayMetrics.density
        HgArt.bead(canvas, width / 2f, height / 2f, minOf(width, height) / 2f - 0.5f * d, bead, t, d)
    }
}

class HgMoonView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private var lit = 0f; private var waxing = true; private var litColor = 0; private var darkColor = 0
    fun show(lit: Float, waxing: Boolean, litColor: Int, darkColor: Int) {
        this.lit = lit; this.waxing = waxing; this.litColor = litColor; this.darkColor = darkColor
        contentDescription = "Moon ${(lit * 100).toInt()}% lit, ${if (waxing) "growing" else "shrinking"}"
        invalidate()
    }
    override fun onDraw(canvas: Canvas) {
        val r = minOf(width, height) / 2f
        HgArt.moon(canvas, width / 2f, height / 2f, r, lit, waxing, litColor, darkColor)
    }
}

/** Sunrise to sunset as an arc, the sun where it is now. */
class HgSunArcView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val fonts by lazy { HgFonts(context) }
    private var frac = -1f; private var rise = ""; private var set = ""; private var theme: WidgetLook.Theme? = null
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

    fun show(t: WidgetLook.Theme, fraction: Float, riseText: String, setText: String) {
        theme = t; frac = fraction; rise = riseText; set = setText
        contentDescription = "Sunrise $riseText, sunset $setText"
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val t = theme ?: return
        val d = resources.displayMetrics.density
        val w = width.toFloat(); val base = height - 22 * d
        val left = 18 * d; val right = w - 18 * d; val top = 8 * d
        stroke.color = HgArt.withAlpha(t.sub, 0x73); stroke.strokeWidth = 1.6f * d
        canvas.drawArc(RectF(left, top, right, base * 2 - top), 180f, 180f, false, stroke)
        stroke.color = HgArt.withAlpha(t.sub, 0x59); stroke.strokeWidth = d
        canvas.drawLine(6 * d, base, w - 6 * d, base, stroke)
        if (frac in 0f..1f) {
            val a = Math.PI * (1 - frac)
            val cx = (left + right) / 2 + ((right - left) / 2 * Math.cos(a)).toFloat()
            val cy = base - ((base - top) * Math.sin(a)).toFloat()
            fill.color = t.accent; canvas.drawCircle(cx, cy, 7 * d, fill)
            stroke.color = t.accent; stroke.strokeWidth = 1.6f * d
            for (k in 0 until 8) {
                val r = Math.PI / 4 * k
                canvas.drawLine(cx + (10 * d * Math.cos(r)).toFloat(), cy + (10 * d * Math.sin(r)).toFloat(),
                    cx + (13 * d * Math.cos(r)).toFloat(), cy + (13 * d * Math.sin(r)).toFloat(), stroke)
            }
        }
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = fonts.sora; textSize = 11.5f * d; color = t.sub }
        canvas.drawText("↑ $rise", left, height - 4 * d, tp)
        tp.textAlign = Paint.Align.RIGHT
        canvas.drawText("$set ↓", right, height - 4 * d, tp)
    }
}

/** The Kolam mood's muggu behind the top of the brief; a petal draws itself when something is done. */
class HgKolamView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private var total = 0; private var done = 0; private var col = 0; private var faint = 0; private var drawn = 1f
    private var anim: ValueAnimator? = null
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    fun show(total: Int, done: Int, col: Int, faint: Int, drawNewest: Boolean) {
        this.total = total; this.done = done; this.col = col; this.faint = faint
        anim?.cancel()
        if (drawNewest && done > 0 && !motionOff()) {
            anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1100; interpolator = DecelerateInterpolator()
                addUpdateListener { drawn = it.animatedValue as Float; invalidate() }
                start()
            }
        } else { drawn = 1f; invalidate() }
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        HgArt.kolam(canvas, width * 0.78f, height * 0.42f, minOf(width, height) * 0.3f, total, done, col, faint, d, drawn)
    }
}

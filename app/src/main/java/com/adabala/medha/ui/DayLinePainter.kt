package com.adabala.medha.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.adabala.medha.R
import com.adabala.medha.notify.DayLine

/**
 * Draws [DayLine] -- once, for both places it appears: the brief screen
 * ([DayLineView]) and the home-screen widget ([bitmap], since RemoteViews
 * cannot host a custom view). One painter, so the two never drift apart.
 *
 * The signature is the "now" bead: a drop of quicksilver (పాదరసం, the
 * agent's name), silver with a highlight, that rides the thread through the
 * day. Everything else stays quiet: a hairline thread, the part of today
 * already lived in the palette's accent, beads for timed items, a hot pool
 * at the left for what is late and a ringed count at the right for what is
 * left today with no time.
 */
class DayLinePainter(
    private val ink: Int,
    private val faint: Int,
    private val accent: Int,
    private val hot: Int,
    private val density: Float,
    private val font: Typeface?,
    /** Hour labels under the thread (brief screen, 4x4 widget). */
    private val labels: Boolean
) {
    private fun dp(v: Float) = v * density

    private val thread = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val count = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; isFakeBoldText = font == null }

    fun draw(c: Canvas, w: Float, h: Float, l: DayLine.Layout) {
        val r = dp(8.5f)
        val cy = if (labels) dp(13f) else h / 2f
        // The ends: a hot pool for what is late, a ring for what is left today.
        val left = if (l.late > 0) r * 2 + dp(8f) else dp(7f)
        val right = w - (if (l.rest > 0) r * 2 + dp(8f) else dp(7f))
        val span = (right - left).coerceAtLeast(1f)
        val x = { f: Float -> left + span * f.coerceIn(0f, 1f) }

        // Thread, then the lived part of today.
        thread.strokeWidth = dp(2.5f)
        thread.color = withAlpha(faint, 0x55)
        c.drawLine(left, cy, right, cy, thread)
        thread.color = withAlpha(accent, 0xB0)
        c.drawLine(left, cy, x(l.now), cy, thread)

        // 6 AM, noon and 6 PM: dots on the thread; words under it when there is room.
        label.typeface = font; label.textSize = dp(10.5f); label.color = faint
        fill.shader = null
        for ((f, word) in listOf(0.25f to "6 AM", 0.5f to "noon", 0.75f to "6 PM")) {
            fill.color = withAlpha(faint, 0x99)
            c.drawCircle(x(f), cy, dp(1.4f), fill)
            if (labels) c.drawText(word, x(f), cy + dp(19f), label)
        }

        // Timed items still due today.
        for (b in l.beads) {
            fill.color = accent
            c.drawCircle(x(b.at), cy, dp(4.5f), fill)
        }

        count.typeface = font; count.textSize = dp(10.5f)
        if (l.late > 0) {
            fill.color = hot
            c.drawCircle(r + dp(1f), cy, r, fill)
            count.color = Color.WHITE
            c.drawText(l.late.toString(), r + dp(1f), cy + dp(3.7f), count)
        }
        if (l.rest > 0) {
            val cx = w - r - dp(1.5f)
            ring.strokeWidth = dp(1.6f); ring.color = accent
            c.drawCircle(cx, cy, r - dp(0.8f), ring)
            count.color = accent
            c.drawText(l.rest.toString(), cx, cy + dp(3.7f), count)
        }

        // Now: the quicksilver bead.
        val nx = x(l.now); val br = dp(7.5f)
        fill.color = Color.BLACK
        fill.shader = null
        fill.setShadowLayer(dp(2.2f), 0f, dp(1f), 0x55000000)
        c.drawCircle(nx, cy, br, fill)
        fill.clearShadowLayer()
        fill.shader = RadialGradient(nx - br * 0.35f, cy - br * 0.4f, br * 1.35f,
            intArrayOf(0xFFFFFFFF.toInt(), 0xFFE3E7EE.toInt(), 0xFFA3ABB9.toInt(), 0xFF5D6575.toInt()),
            floatArrayOf(0f, 0.28f, 0.7f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(nx, cy, br, fill)
        fill.shader = null
        ring.strokeWidth = dp(0.8f); ring.color = withAlpha(ink, 0x40)
        c.drawCircle(nx, cy, br, ring)
    }

    /** The widget's copy: a bitmap exactly the size of its slot. */
    fun bitmap(wPx: Int, hPx: Int, l: DayLine.Layout): Bitmap =
        Bitmap.createBitmap(wPx.coerceAtLeast(1), hPx.coerceAtLeast(1), Bitmap.Config.ARGB_8888).also {
            draw(Canvas(it), wPx.toFloat(), hPx.toFloat(), l)
        }

    private fun withAlpha(c: Int, a: Int) = (c and 0x00FFFFFF) or (a shl 24)

    companion object {
        /** Height of the line's slot, in dp. */
        fun heightDp(labels: Boolean) = if (labels) 34f else 24f

        fun font(context: Context): Typeface? =
            runCatching { ResourcesCompat.getFont(context, R.font.sora_regular) }.getOrNull()
    }
}

/** The brief screen's day line, in the brief's own colours (light and dark). */
class DayLineView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {
    private var layout: DayLine.Layout? = null
    private val painter by lazy {
        val c = { id: Int -> ContextCompat.getColor(context, id) }
        DayLinePainter(c(R.color.brief_headline), c(R.color.orbit_haze), c(R.color.brief_accent),
            c(R.color.band_overdue), resources.displayMetrics.density, DayLinePainter.font(context), labels = true)
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        // The bead's shadow needs a software layer.
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    fun show(l: DayLine.Layout, nowLabel: String) {
        layout = l
        contentDescription = DayLine.describe(l, nowLabel)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val l = layout ?: return
        painter.draw(canvas, width.toFloat(), height.toFloat(), l)
    }
}

package com.adabala.medha.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.adabala.medha.R
import com.adabala.medha.notify.OrbitGeometry
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * The brief's orbit ring: today as a 24-hour circle (see notify/OrbitGeometry).
 *
 * The part of today already lived is an arc up to the "now" marker; what is
 * still due today sits on the ring at its time; what is overdue sits outside
 * it in the overdue colour. The middle says how many are left today. Colours
 * are the brief's own resources, so dark and light both follow values-night,
 * and overdue keeps the fixed urgency colour.
 *
 * Motion: the marks settle onto the ring once when the brief opens, in about
 * a third of a second, and nothing moves after that. ValueAnimator follows the
 * system's animation scale, so Remove animations turns it off. No loop, no
 * timer: it redraws only when the brief does.
 */
class OrbitRingView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var layout: OrbitGeometry.Layout? = null
    private var settle = 1f
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val lived = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val now = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val box = RectF()

    init {
        val c = { id: Int -> ContextCompat.getColor(context, id) }
        track.color = c(R.color.orbit_track)
        lived.color = c(R.color.brief_accent); lived.alpha = 150
        now.color = c(R.color.brief_headline)
        big.color = c(R.color.brief_headline)
        small.color = c(R.color.orbit_haze)
        val sora = runCatching { ResourcesCompat.getFont(context, R.font.sora_semibold) }.getOrNull()
        if (sora != null) { big.typeface = sora }
        small.typeface = runCatching { ResourcesCompat.getFont(context, R.font.sora_regular) }.getOrNull()
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    /** New data. [animate] once, when the brief opens; refreshes just redraw. */
    fun show(l: OrbitGeometry.Layout, animate: Boolean) {
        layout = l
        contentDescription = context.getString(R.string.orbit_desc, l.leftToday, l.overdue, l.later)
        if (animate && l.marks.isNotEmpty()) {
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 340; interpolator = DecelerateInterpolator()
                addUpdateListener { settle = it.animatedValue as Float; invalidate() }
            }.start()
        } else { settle = 1f; invalidate() }
    }

    override fun onDraw(canvas: Canvas) {
        val l = layout ?: return
        val d = resources.displayMetrics.density
        val cx = width / 2f; val cy = height / 2f
        val r = min(width, height) / 2f - 30 * d
        val stroke = 9 * d
        track.strokeWidth = stroke; lived.strokeWidth = stroke; now.strokeWidth = 2 * d
        box.set(cx - r, cy - r, cx + r, cy + r)
        canvas.drawCircle(cx, cy, r, track)
        // Angles: 0 = midnight at the top, clockwise. Canvas measures from 3 o'clock.
        canvas.drawArc(box, -90f, l.nowDeg, false, lived)
        val at = { deg: Float, radius: Float ->
            val rad = Math.toRadians((deg - 90f).toDouble())
            floatArrayOf(cx + radius * cos(rad).toFloat(), cy + radius * sin(rad).toFloat())
        }
        val n1 = at(l.nowDeg, r - stroke); val n2 = at(l.nowDeg, r + stroke * 1.4f)
        canvas.drawLine(n1[0], n1[1], n2[0], n2[1], now)
        for (m in l.marks) {
            val outside = m.place == OrbitGeometry.Place.OUTSIDE
            val radius = if (outside) r + 14 * d else r
            dot.color = ContextCompat.getColor(context, if (outside) R.color.band_overdue else R.color.brief_accent)
            val p = at(m.angleDeg, radius)
            canvas.drawCircle(p[0], p[1], (if (outside) 6.5f else 6f) * d * settle, dot)
        }
        val (num, label) = when {
            l.leftToday > 0 -> l.leftToday.toString() to context.getString(R.string.orbit_left_today)
            l.overdue > 0 -> l.overdue.toString() to context.getString(R.string.orbit_overdue)
            else -> "0" to context.getString(R.string.orbit_clear)
        }
        big.textSize = 34 * d; small.textSize = 12 * d
        canvas.drawText(num, cx, cy + 6 * d, big)
        canvas.drawText(label, cx, cy + 26 * d, small)
        if (l.later > 0) {
            canvas.drawText(context.getString(R.string.orbit_later, l.later), cx, cy + r + 26 * d, small)
        }
    }
}

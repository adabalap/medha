package com.adabala.medha.notify

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.adabala.medha.R
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * The widget's hero tile, drawn to a bitmap: a rounded tile, the 24-hour
 * orbit ring, and the day's one number in Sora.
 *
 * A bitmap because a launcher can only show what RemoteViews allows: no
 * custom views, and a widget's TextViews cannot load an app font (the host
 * inflates them in a restricted context and silently drops android:fontFamily
 * font resources). The bitmap is the one place the widget gets Medha's type.
 *
 * Same geometry and meaning as the brief screen's ring (OrbitGeometry): the
 * day lived so far as an arc, today's items on the ring, overdue ones outside
 * it in the theme's hot colour. Capped at 2.5x density so the 4x4's tile
 * stays well inside RemoteViews' bitmap budget.
 */
object WidgetOrbit {
    fun render(context: Context, layout: OrbitGeometry.Layout, sizeDp: Int, t: WidgetLook.Theme): Bitmap {
        val d = min(context.resources.displayMetrics.density, 2.5f)
        val px = (sizeDp * d).toInt().coerceAtLeast(48)
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val u = px / 100f                                   // drawn on a 100-unit grid

        // The tile: the same wash as the row bubbles, so the hero reads as
        // one more block of the bento rather than a floating graphic.
        val tile = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = t.bubble; alpha = (t.bubbleAlpha * 1.1f).toInt().coerceAtMost(255)
        }
        c.drawRoundRect(RectF(2 * u, 2 * u, 98 * u, 98 * u), 26 * u, 26 * u, tile)

        val cx = 50 * u; val cy = 50 * u; val r = 33 * u; val stroke = 6.5f * u
        val box = RectF(cx - r, cy - r, cx + r, cy + r)
        val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = stroke; color = t.track
        }
        c.drawCircle(cx, cy, r, track)
        val lived = Paint(track).apply { color = t.accent; alpha = 200; strokeCap = Paint.Cap.ROUND }
        if (layout.nowDeg > 0.5f) c.drawArc(box, -90f, layout.nowDeg, false, lived)

        fun at(deg: Float, radius: Float): Pair<Float, Float> {
            val rad = Math.toRadians((deg - 90f).toDouble())
            return (cx + radius * cos(rad).toFloat()) to (cy + radius * sin(rad).toFloat())
        }
        val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        for (m in layout.marks) {
            val outside = m.place == OrbitGeometry.Place.OUTSIDE
            dot.color = if (outside) t.hot else t.accent
            val (x, y) = at(m.angleDeg, if (outside) r + 9.5f * u else r)
            c.drawCircle(x, y, 4.4f * u, dot)
        }
        // "Now": a small bead at the head of the lived arc.
        val (nx, ny) = at(layout.nowDeg, r)
        dot.color = t.text
        c.drawCircle(nx, ny, 2.4f * u, dot)

        val (num, label) = when {
            layout.leftToday > 0 -> layout.leftToday.toString() to context.getString(R.string.orbit_left_today)
            layout.overdue > 0 -> layout.overdue.toString() to context.getString(R.string.orbit_overdue)
            else -> "✓" to context.getString(R.string.orbit_clear_short)
        }
        val semibold = runCatching { ResourcesCompat.getFont(context, R.font.sora_semibold) }.getOrNull()
            ?: Typeface.DEFAULT_BOLD
        val regular = runCatching { ResourcesCompat.getFont(context, R.font.sora_regular) }.getOrNull()
        val big = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER; typeface = semibold; textSize = 28 * u
            color = if (layout.leftToday == 0 && layout.overdue > 0) t.hot else t.text
        }
        val small = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER; typeface = regular; textSize = 7.8f * u; color = t.sub
        }
        c.drawText(num, cx, cy + 6 * u, big)
        c.drawText(label, cx, cy + 19 * u, small)
        return bmp
    }
}

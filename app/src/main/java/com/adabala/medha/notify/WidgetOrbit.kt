package com.adabala.medha.notify

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.adabala.medha.R
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * The orbit ring for the home-screen widget, drawn to a bitmap.
 *
 * A launcher can only show the views RemoteViews allows, so the ring the brief
 * screen draws live (ui/OrbitRingView) is drawn here once per widget redraw
 * and handed over as an image. Same geometry (OrbitGeometry), same meaning:
 * the day so far as an arc, today's items on the ring, overdue outside it,
 * the count left today in the middle.
 *
 * Colours are resolved here, in Medha's process, which is safe ONLY because
 * the widget is a fixed night panel: its mc_* colours are the same in light
 * and dark mode (see colors.xml), so nothing depends on the launcher's theme.
 * The bitmap is capped at 2.5x density so a 4x4 ring stays well under
 * RemoteViews' bitmap budget.
 */
object WidgetOrbit {
    fun render(context: Context, layout: OrbitGeometry.Layout, sizeDp: Int): Bitmap {
        val d = min(context.resources.displayMetrics.density, 2.5f)
        val px = (sizeDp * d).toInt().coerceAtLeast(48)
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val col = { id: Int -> ContextCompat.getColor(context, id) }
        val cx = px / 2f; val cy = px / 2f
        val stroke = px * 0.065f
        val r = px / 2f - stroke * 2.4f
        val box = RectF(cx - r, cy - r, cx + r, cy + r)
        val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = stroke; color = col(R.color.mc_track)
        }
        val lived = Paint(track).apply { color = col(R.color.mc_violet); alpha = 150; strokeCap = Paint.Cap.ROUND }
        c.drawCircle(cx, cy, r, track)
        if (layout.nowDeg > 0.5f) c.drawArc(box, -90f, layout.nowDeg, false, lived)

        val at = { deg: Float, radius: Float ->
            val rad = Math.toRadians((deg - 90f).toDouble())
            floatArrayOf(cx + radius * cos(rad).toFloat(), cy + radius * sin(rad).toFloat())
        }
        val now = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = col(R.color.mc_text); strokeWidth = stroke * 0.32f; strokeCap = Paint.Cap.ROUND
        }
        val n1 = at(layout.nowDeg, r - stroke * 0.9f); val n2 = at(layout.nowDeg, r + stroke * 1.3f)
        c.drawLine(n1[0], n1[1], n2[0], n2[1], now)

        val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        for (m in layout.marks) {
            val outside = m.place == OrbitGeometry.Place.OUTSIDE
            dot.color = col(if (outside) R.color.mc_saffron else R.color.mc_violet)
            val p = at(m.angleDeg, if (outside) r + stroke * 1.55f else r)
            c.drawCircle(p[0], p[1], stroke * (if (outside) 0.78f else 0.72f), dot)
        }

        val (num, label) = when {
            layout.leftToday > 0 -> layout.leftToday.toString() to context.getString(R.string.orbit_left_today)
            layout.overdue > 0 -> layout.overdue.toString() to context.getString(R.string.orbit_overdue)
            else -> "0" to context.getString(R.string.orbit_clear_short)
        }
        val sora = runCatching { ResourcesCompat.getFont(context, R.font.sora_semibold) }.getOrNull() ?: Typeface.DEFAULT_BOLD
        val big = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER; typeface = sora; textSize = px * 0.26f
            color = col(if (layout.leftToday == 0 && layout.overdue > 0) R.color.mc_saffron else R.color.mc_text)
        }
        val small = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER; textSize = px * 0.085f; color = col(R.color.mc_haze)
            typeface = runCatching { ResourcesCompat.getFont(context, R.font.sora_regular) }.getOrNull()
        }
        c.drawText(num, cx, cy + big.textSize * 0.30f, big)
        c.drawText(label, cx, cy + big.textSize * 0.30f + small.textSize * 1.6f, small)
        return bmp
    }
}

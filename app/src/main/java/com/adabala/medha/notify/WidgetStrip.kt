package com.adabala.medha.notify

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.min

/**
 * Today as a slim line: the part already lived in the accent, a dot for each
 * item at its hour (late ones in the palette's hot colour), and a tick at
 * now. Geometry from WidgetLook.strip; this only draws it.
 *
 * A bitmap because RemoteViews has no custom drawing. Sized for the widest
 * widget and shown with fitCenter, so it keeps its proportions on narrower
 * ones. Capped at 2.5x density to stay small.
 */
object WidgetStrip {
    const val WIDTH_DP = 330
    const val HEIGHT_DP = 14

    fun render(context: Context, s: WidgetLook.Strip, t: WidgetLook.Theme): Bitmap {
        val d = min(context.resources.displayMetrics.density, 2.5f)
        val w = (WIDTH_DP * d).toInt()
        val h = (HEIGHT_DP * d).toInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val r = 3.6f * d                          // dot radius
        val left = r + d
        val right = w - r - d
        val cy = h / 2f
        fun x(f: Float) = left + (right - left) * f
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = t.track }
        val th = 2f * d
        c.drawRoundRect(RectF(left, cy - th / 2, right, cy + th / 2), th, th, line)
        line.color = t.accent; line.alpha = 140
        c.drawRoundRect(RectF(left, cy - th / 2, x(s.now), cy + th / 2), th, th, line)
        val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        for (p in s.dots.sortedBy { it.late }) {          // late ones drawn last, on top
            dot.color = if (p.late) t.hot else t.accent
            c.drawCircle(x(p.at), cy, r, dot)
        }
        val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = t.text; strokeWidth = 2f * d; strokeCap = Paint.Cap.ROUND }
        c.drawLine(x(s.now), cy - 5f * d, x(s.now), cy + 5f * d, tick)
        return bmp
    }
}

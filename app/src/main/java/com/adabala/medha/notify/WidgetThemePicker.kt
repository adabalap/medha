package com.adabala.medha.notify

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.preference.PreferenceManager
import com.adabala.medha.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * The mood picker (v0.31.0), opened from Settings, from the widget's own
 * "Customise" (long-press → pencil, via WidgetThemeActivity) and from the
 * foot of the brief screen. Each mood is shown as a swatch of what it would
 * draw right now, with its accent and late colours, so you pick by looking.
 * The last row is the "Changes with the day" switch.
 */
object WidgetThemePicker {

    fun label(activity: Activity, m: WidgetLook.Mood): String = activity.getString(
        when (m.key) {
            "sky" -> R.string.widget_mood_sky
            "kolam" -> R.string.widget_mood_kolam
            "quicksilver" -> R.string.widget_mood_quicksilver
            "wallpaper" -> R.string.widget_mood_wallpaper
            else -> R.string.widget_mood_almanac
        }
    )

    /** [onDone] gets true when a mood was picked, false when dismissed. */
    fun show(activity: Activity, onDone: (Boolean) -> Unit = {}) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(activity)
        val moods = WidgetLook.MOODS
        val current = WidgetLook.mood(prefs.getString(WidgetLook.THEME_KEY, null))
        val dp = activity.resources.displayMetrics.density
        var picked = false

        val adapter = object : BaseAdapter() {
            override fun getCount() = moods.size + 1
            override fun getItem(position: Int): Any = if (position < moods.size) moods[position] else "shift"
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding((24 * dp).toInt(), (10 * dp).toInt(), (24 * dp).toInt(), (10 * dp).toInt())
                    minimumHeight = (64 * dp).toInt()
                }
                if (position == moods.size) {
                    row.addView(TextView(activity).apply {
                        text = activity.getString(R.string.widget_mood_shift)
                        textSize = 16f
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    row.addView(TextView(activity).apply {
                        text = if (prefs.getBoolean(WidgetLook.SHIFT_KEY, true)) "✓" else ""
                        textSize = 18f
                    })
                    return row
                }
                // The swatch shows what the mood would draw right now.
                val now = System.currentTimeMillis()
                val entry = moods[position]
                val t = WidgetLook.at(entry, now, BriefPolicy.deviceOffset(now), prefs.getBoolean(WidgetLook.SHIFT_KEY, true))
                val swatch = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(t.top, t.mid, t.bottom))
                        .apply { cornerRadius = 14 * dp }
                    layoutParams = LinearLayout.LayoutParams((72 * dp).toInt(), (44 * dp).toInt())
                }
                for (c in intArrayOf(t.accent, t.hot)) {
                    swatch.addView(ImageView(activity).apply {
                        setImageDrawable(GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(c) })
                        layoutParams = LinearLayout.LayoutParams((12 * dp).toInt(), (12 * dp).toInt())
                            .apply { marginStart = (3 * dp).toInt(); marginEnd = (3 * dp).toInt() }
                    })
                }
                row.addView(swatch)
                row.addView(TextView(activity).apply {
                    text = label(activity, entry)
                    textSize = 16f
                    setPadding((16 * dp).toInt(), 0, 0, 0)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                if (entry === current) row.addView(TextView(activity).apply { text = "✓"; textSize = 18f })
                return row
            }
        }

        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.widget_theme_title)
            .setAdapter(adapter) { _, which ->
                if (which == moods.size) {
                    prefs.edit().putBoolean(WidgetLook.SHIFT_KEY, !prefs.getBoolean(WidgetLook.SHIFT_KEY, true)).apply()
                    BriefWidgets.refresh(activity.applicationContext)
                    picked = true
                    return@setAdapter
                }
                val m = moods[which]
                prefs.edit().putString(WidgetLook.THEME_KEY, m.key).apply()
                BriefWidgets.refresh(activity.applicationContext)
                android.widget.Toast.makeText(
                    activity, activity.getString(R.string.widget_theme_saved, label(activity, m)),
                    android.widget.Toast.LENGTH_SHORT
                ).show()
                picked = true
            }
            .setNegativeButton(R.string.close, null)
            .setOnDismissListener { onDone(picked) }
            .show()
    }
}

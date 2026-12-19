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
 * The one widget-theme picker, opened from Settings and from the widget's own
 * "Customise" (long-press → pencil, via WidgetThemeActivity). Each choice is
 * shown as a swatch of the real panel gradient with its accent and hot dots,
 * so you pick by looking, not by reading a name.
 */
object WidgetThemePicker {

    fun label(activity: Activity, t: WidgetLook.Theme): String = activity.getString(
        when (t.key) {
            "bubblegum" -> R.string.widget_theme_bubblegum
            "matcha" -> R.string.widget_theme_matcha
            "sunset" -> R.string.widget_theme_sunset
            "chrome" -> R.string.widget_theme_chrome
            "midnight" -> R.string.widget_theme_midnight
            "wallpaper" -> R.string.widget_theme_wallpaper
            else -> R.string.widget_theme_daylight
        }
    )

    /** [onDone] gets true when a theme was picked, false when dismissed. */
    fun show(activity: Activity, onDone: (Boolean) -> Unit = {}) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(activity)
        val themes = WidgetLook.THEMES
        val current = WidgetLook.theme(prefs.getString(WidgetLook.THEME_KEY, null))
        val dp = activity.resources.displayMetrics.density
        var picked = false

        val adapter = object : BaseAdapter() {
            override fun getCount() = themes.size
            override fun getItem(position: Int) = themes[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                // Daylight's swatch shows the phase it would draw right now.
                val now = System.currentTimeMillis()
                val t = WidgetLook.at(themes[position], now, BriefPolicy.deviceOffset(now))
                val entry = themes[position]
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding((24 * dp).toInt(), (10 * dp).toInt(), (24 * dp).toInt(), (10 * dp).toInt())
                    minimumHeight = (64 * dp).toInt()
                }
                // Swatch: the panel gradient, with the accent and hot colours as dots.
                val swatch = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    background = GradientDrawable(
                        GradientDrawable.Orientation.TL_BR, listOfNotNull(t.panelTop, t.panelMid, t.panelBottom).toIntArray()
                    ).apply { cornerRadius = 14 * dp }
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
                if (entry == current) row.addView(TextView(activity).apply { text = "✓"; textSize = 18f })
                return row
            }
        }

        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.widget_theme_title)
            .setAdapter(adapter) { _, which ->
                val t = themes[which]
                prefs.edit().putString(WidgetLook.THEME_KEY, t.key).apply()
                BriefWidgets.refresh(activity.applicationContext)
                android.widget.Toast.makeText(
                    activity, activity.getString(R.string.widget_theme_saved, label(activity, t)),
                    android.widget.Toast.LENGTH_SHORT
                ).show()
                picked = true
            }
            .setNegativeButton(R.string.close, null)
            .setOnDismissListener { onDone(picked) }
            .show()
    }
}

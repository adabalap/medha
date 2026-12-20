package com.adabala.medha.notify

import android.content.Context
import android.os.Build
import androidx.preference.PreferenceManager

/**
 * The mood to draw now, for the widget and the brief screen alike: the
 * picked mood (WidgetLook.THEME_KEY), its phase if "Changes with the day" is
 * on, and on Android 12+ the system's wallpaper colours for the Wallpaper
 * mood (global, so Medha resolving them gives the launcher the same values).
 */
object MoodTheme {

    fun now(context: Context, now: Long, offset: Long): WidgetLook.Theme {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val mood = WidgetLook.mood(prefs.getString(WidgetLook.THEME_KEY, null))
        val t = WidgetLook.at(mood, now, offset, prefs.getBoolean(WidgetLook.SHIFT_KEY, true))
        if (mood !== WidgetLook.WALLPAPER || Build.VERSION.SDK_INT < 31) return t
        return runCatching {
            fun c(id: Int) = context.getColor(id)
            if (t.dark) t.copy(
                top = c(android.R.color.system_neutral1_900), mid = c(android.R.color.system_neutral1_900),
                bottom = c(android.R.color.system_neutral1_800), text = c(android.R.color.system_neutral1_50),
                sub = c(android.R.color.system_neutral2_200), disp = c(android.R.color.system_accent1_200),
                accent = c(android.R.color.system_accent1_200), card = c(android.R.color.system_neutral1_800),
                on = c(android.R.color.system_accent1_900))
            else t.copy(
                top = c(android.R.color.system_accent1_50), mid = c(android.R.color.system_accent1_50),
                bottom = c(android.R.color.system_accent2_100), text = c(android.R.color.system_neutral1_900),
                sub = c(android.R.color.system_neutral2_700), disp = c(android.R.color.system_accent1_700),
                accent = c(android.R.color.system_accent1_600), card = c(android.R.color.system_neutral1_10),
                on = c(android.R.color.system_accent1_10))
        }.getOrDefault(t)
    }

    fun setMood(context: Context, key: String) {
        PreferenceManager.getDefaultSharedPreferences(context).edit().putString(WidgetLook.THEME_KEY, key).apply()
        BriefWidgets.refresh(context)
    }

    fun shift(context: Context): Boolean =
        PreferenceManager.getDefaultSharedPreferences(context).getBoolean(WidgetLook.SHIFT_KEY, true)

    fun setShift(context: Context, on: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(context).edit().putBoolean(WidgetLook.SHIFT_KEY, on).apply()
        BriefWidgets.refresh(context)
    }

    /** The widget's background strength, percent (Solid 100, Soft 85, See-through 70). */
    fun background(context: Context): Int =
        WidgetLook.bgLevel(PreferenceManager.getDefaultSharedPreferences(context).getInt(WidgetLook.BG_KEY, 100))

    fun setBackground(context: Context, pct: Int) {
        PreferenceManager.getDefaultSharedPreferences(context).edit().putInt(WidgetLook.BG_KEY, WidgetLook.bgLevel(pct)).apply()
        BriefWidgets.refresh(context)
    }
}

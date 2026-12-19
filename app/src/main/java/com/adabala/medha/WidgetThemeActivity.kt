package com.adabala.medha

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.adabala.medha.notify.WidgetThemePicker

/**
 * The widget's own "Customise" (Android 12+: long-press the widget, tap the
 * pencil). Declared as each brief widget's configure activity with
 * widgetFeatures="reconfigurable|configuration_optional", so it never stands
 * between you and placing a widget on Android 12+. On Android 8.1-11 the
 * launcher shows it once when the widget is placed; closing it still places
 * the widget, in the current theme.
 *
 * Transparent: it is only a host for the picker dialog.
 */
class WidgetThemeActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val widgetId = intent?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        // OK whether or not a theme is picked: cancelling a configure activity
        // on Android 11 and older would REMOVE the widget being placed.
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        if (savedInstanceState == null) WidgetThemePicker.show(this) { finish() }
    }
}

package dev.kpui.examples.android

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import dev.kpui.Kpui
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.weather.WeatherModel
import dev.kpui.examples.apps.weather.WeatherWidgetLook
import dev.kpui.examples.apps.weather.WeatherWidgetSettings

/**
 * A weather widget's settings (its background and type), which the home screen opens from its
 * edit mode. The widget can do without: it is put down on the sky, and this is for changing it.
 */
class WeatherWidgetSettingsActivity : Activity() {
    private var model: WeatherModel? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val kind = WeatherWidgets.kindOf(this, id)
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        // Leaving with back keeps the widget as it was; it stays on the home screen either way.
        setResult(RESULT_OK, result)
        if (kind == null) {
            finish()
            return
        }
        val model = WeatherModel(weatherService(), Kpui.settings("weather")).also { model = it }
        val place = model.place
        val initial = WeatherWidgetLook.read(WeatherWidgets.looks[id.toString()])
        setKpuiContent {
            WeatherWidgetSettings(kind, place, place?.let { model.forecasts[it.id] }, System.currentTimeMillis(), initial, units = model.units) { look ->
                WeatherWidgets.looks[id.toString()] = look.line()
                WeatherWidgets.update(this, id)
                finish()
            }
        }
    }

    override fun onDestroy() {
        model?.release()
        super.onDestroy()
    }
}

package dev.kpui.examples.android

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.widget.RemoteViews
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.Kpui
import dev.kpui.android.renderBitmap
import dev.kpui.examples.android.shared.R
import dev.kpui.examples.apps.weather.WeatherModel
import dev.kpui.examples.apps.weather.WeatherWidget
import dev.kpui.examples.apps.weather.WeatherWidgetKind
import dev.kpui.examples.apps.weather.WeatherWidgetLook
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The weather now and the next four days (4×2). */
class WeatherForecastWidget : WeatherWidgetProvider(WeatherWidgetKind.Forecast)

/** The weather now, small (2×2). */
class WeatherSmallWidget : WeatherWidgetProvider(WeatherWidgetKind.Small)

/** The weather now in one row (2×1). */
class WeatherStripWidget : WeatherWidgetProvider(WeatherWidgetKind.Strip)

/** The time and the date beside the weather now (4×2). */
class WeatherClockWidget : WeatherWidgetProvider(WeatherWidgetKind.Clock)

/**
 * A home-screen widget of the weather (APPS-ROADMAP.md, W5): kpui draws it into a bitmap
 * ([renderBitmap]), since `RemoteViews` carry pictures, not views; the clock's time and date
 * are the system's `TextClock`s over it, which move on by themselves every minute. A tap opens
 * the app; its look (the sky or transparent, light or dark type) is set in
 * [WeatherWidgetSettingsActivity]. The picture is drawn again when Android asks (every half hour, a new size), when the
 * app goes to the background, and after the widget fetched a forecast older than half an hour.
 */
abstract class WeatherWidgetProvider(private val kind: WeatherWidgetKind) : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        WeatherWidgets.update(context, manager, ids, kind, fetch = true, pending = goAsync())
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        for (id in ids) WeatherWidgets.looks.remove(id.toString())
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        WeatherWidgets.update(context, manager, intArrayOf(id), kind, fetch = false, pending = goAsync())
    }
}

/** Draws the weather's widgets. */
object WeatherWidgets {
    /** Each widget's look ([WeatherWidgetLook.line]) by its app widget id. */
    val looks get() = Kpui.settings("weather-widgets")

    /** The kind of the widget [id], from its provider; `null` for one that is not the weather's. */
    fun kindOf(context: Context, id: Int): WeatherWidgetKind? {
        val provider = AppWidgetManager.getInstance(context).getAppWidgetInfo(id)?.provider ?: return null
        return providers.entries.firstOrNull { it.value.name == provider.className }?.key
    }

    /** Draws the widget [id] again, as after its settings changed. */
    fun update(context: Context, id: Int) {
        val kind = kindOf(context, id) ?: return
        update(context, AppWidgetManager.getInstance(context), intArrayOf(id), kind, fetch = false, pending = null)
    }

    private val providers = mapOf(
        WeatherWidgetKind.Forecast to WeatherForecastWidget::class.java,
        WeatherWidgetKind.Small to WeatherSmallWidget::class.java,
        WeatherWidgetKind.Clock to WeatherClockWidget::class.java,
        WeatherWidgetKind.Strip to WeatherStripWidget::class.java,
    )

    /** Draws every weather widget on the home screen again, from what the app keeps. */
    fun updateAll(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        for ((kind, provider) in providers) {
            val ids = manager.getAppWidgetIds(ComponentName(context, provider))
            if (ids.isNotEmpty()) update(context, manager, ids, kind, fetch = false, pending = null)
        }
    }

    /**
     * Draws [ids] of [kind] from the kept forecasts, and with [fetch] fetches the stale ones
     * first (at most [FETCH_MILLIS], within the receiver's time) and draws again.
     */
    internal fun update(
        context: Context,
        manager: AppWidgetManager,
        ids: IntArray,
        kind: WeatherWidgetKind,
        fetch: Boolean,
        pending: android.content.BroadcastReceiver.PendingResult?,
    ) {
        val app = context.applicationContext
        val model = WeatherModel(weatherService(), Kpui.settings("weather"))
        draw(app, manager, ids, kind, model)
        if (!fetch) {
            model.release()
            pending?.finish()
            return
        }
        MainScope().launch {
            try {
                model.refresh(force = false)
                withTimeoutOrNull(FETCH_MILLIS) {
                    while (model.loading.isNotEmpty()) delay(200)
                }
                draw(app, manager, ids, kind, model)
            } finally {
                model.release()
                pending?.finish()
            }
        }
    }

    @OptIn(ExperimentalKpuiApi::class)
    private fun draw(context: Context, manager: AppWidgetManager, ids: IntArray, kind: WeatherWidgetKind, model: WeatherModel) {
        val place = model.place
        val forecast = place?.let { model.forecasts[it.id] }
        val density = context.resources.displayMetrics.density
        val now = System.currentTimeMillis()
        for (id in ids) {
            val (width, height) = size(manager.getAppWidgetOptions(id), kind)
            val look = WeatherWidgetLook.read(looks[id.toString()])
            val picture = renderBitmap(width, height, density) {
                WeatherWidget(place, forecast, kind, now, drawClock = kind != WeatherWidgetKind.Clock, look = look, units = model.units)
            }
            val layout = if (kind == WeatherWidgetKind.Clock) R.layout.weather_widget_clock else R.layout.weather_widget
            val views = RemoteViews(context.packageName, layout)
            views.setImageViewBitmap(R.id.weather_widget_picture, picture)
            if (kind == WeatherWidgetKind.Clock) {
                views.setTextColor(R.id.weather_widget_time, look.ink.argb)
                views.setTextColor(R.id.weather_widget_date, look.soft.argb)
            }
            val open = Intent(context, WeatherActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            views.setOnClickPendingIntent(
                R.id.weather_widget_root,
                PendingIntent.getActivity(context, kind.ordinal, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            )
            manager.updateAppWidget(id, views)
        }
    }

    // The size the home screen gives the widget, in dp: Android 12 lists the sizes it may take,
    // the portrait one first; before it, the width of portrait and the height of landscape.
    private fun size(options: Bundle, kind: WeatherWidgetKind): Pair<Float, Float> {
        if (Build.VERSION.SDK_INT >= 31) {
            @Suppress("DEPRECATION")
            val sizes = options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
            val first = sizes?.firstOrNull()
            if (first != null && first.width > 0f && first.height > 0f) return first.width to first.height
        }
        val w = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
        val h = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
        if (w > 0 && h > 0) return w.toFloat() to h.toFloat()
        return when (kind) {
            WeatherWidgetKind.Small -> 160f to 160f
            WeatherWidgetKind.Strip -> 125f to 60f
            else -> 320f to 170f
        }
    }

    private const val FETCH_MILLIS = 8_000L
}

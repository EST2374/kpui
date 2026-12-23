package dev.kpui.examples.android

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.SizeF
import android.widget.RemoteViews
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.android.renderBitmap
import dev.kpui.examples.android.shared.R
import dev.kpui.examples.apps.health.HealthScreen
import dev.kpui.examples.apps.steps.StepsWidget
import dev.kpui.examples.apps.steps.StepsWidgetContent
import java.util.Calendar

/**
 * The step counter's home-screen widget (APPS-ROADMAP.md, W13): today's steps, the goal and the
 * last seven days, in a picture that kpui draws. A tap opens the steps. It is drawn again when
 * steps were written down and when a day begins, and never wakes the phone for it.
 */
class StepsTodayWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            // A day began, or the clock was set to another one.
            StepsWidgets.MIDNIGHT, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> StepsWidgets.update(context)
            else -> super.onReceive(context, intent)
        }
    }

    // The home screen lost its picture, as after a restart or an update of the app.
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = StepsWidgets.update(context, always = true)

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = StepsWidgets.update(context)

    override fun onDisabled(context: Context) = StepsWidgets.sleep(context)
}

/** Draws the step counter's widgets. Runs on the main thread, as the receivers and the model do. */
object StepsWidgets {
    internal const val MIDNIGHT = "dev.kpui.examples.steps.MIDNIGHT"

    // What each widget shows, so that a quarter of an hour at the desk draws nothing.
    private data class Shown(val says: StepsWidgetContent, val width: Float, val height: Float, val density: Float, val night: Boolean)

    private val shown = HashMap<Int, Shown>()

    /** Draws every widget again that says something else now, or [always] every one. */
    fun update(context: Context, always: Boolean = false) {
        val app = context.applicationContext
        val manager = AppWidgetManager.getInstance(app) ?: return
        val ids = manager.getAppWidgetIds(ComponentName(app, StepsTodayWidget::class.java))
        if (ids.isEmpty()) return
        try {
            val model = Steps.of(app)
            model.tick()
            val says = StepsWidgetContent.of(model, Steps.mayRead(app))
            for (id in ids) draw(app, manager, id, says, always)
            shown.keys.retainAll(ids.toSet())
            waitForMidnight(app)
        } catch (e: RuntimeException) {
            // The steps are counted all the same.
            Log.w("kpui-steps", "Could not draw the widget", e)
        }
    }

    @OptIn(ExperimentalKpuiApi::class)
    private fun draw(context: Context, manager: AppWidgetManager, id: Int, says: StepsWidgetContent, always: Boolean) {
        val (width, height) = size(manager.getAppWidgetOptions(id))
        val density = context.resources.displayMetrics.density
        val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val now = Shown(says, width, height, density, night)
        if (!always && shown[id] == now) return
        fun picture(dark: Boolean) = renderBitmap(width, height, density) { StepsWidget(says, width, height, dark) }

        val views = RemoteViews(context.packageName, R.layout.steps_widget)
        if (Build.VERSION.SDK_INT >= 31) {
            // Both looks, of which the home screen shows the one of the hour.
            views.setIcon(R.id.steps_widget_picture, "setImageIcon", Icon.createWithBitmap(picture(false)), Icon.createWithBitmap(picture(true)))
        } else {
            views.setImageViewBitmap(R.id.steps_widget_picture, picture(night))
        }
        views.setContentDescription(R.id.steps_widget_picture, says.spoken)
        views.setOnClickPendingIntent(
            android.R.id.background,
            PendingIntent.getActivity(context, 0, HealthActivity.intent(context, HealthScreen.Steps), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
        )
        manager.updateAppWidget(id, views)
        shown[id] = now
    }

    // The size the home screen gives the widget, in dp (see WeatherWidgets).
    private fun size(options: Bundle): Pair<Float, Float> {
        if (Build.VERSION.SDK_INT >= 31) {
            @Suppress("DEPRECATION")
            val first = options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)?.firstOrNull()
            if (first != null && first.width > 0f && first.height > 0f) return first.width to first.height
        }
        val w = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
        val h = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
        return if (w > 0 && h > 0) w.toFloat() to h.toFloat() else 320f to 170f
    }

    private fun midnight(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 0, Intent(context, StepsTodayWidget::class.java).setAction(MIDNIGHT), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    // Without waking the phone, and to the minutes Android likes: somebody who looks at the widget
    // right after midnight sees yesterday's steps a little longer.
    private fun waitForMidnight(context: Context) {
        val at = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        context.getSystemService(AlarmManager::class.java).set(AlarmManager.RTC, at.timeInMillis, midnight(context))
    }

    /** Asks for nothing any more, when the last widget is gone. */
    internal fun sleep(context: Context) {
        shown.clear()
        context.getSystemService(AlarmManager::class.java).cancel(midnight(context))
    }
}

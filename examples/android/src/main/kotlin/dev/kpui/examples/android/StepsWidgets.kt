package dev.kpui.examples.android

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.util.Log
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.Size
import dev.kpui.android.renderWidget
import dev.kpui.android.widgetSize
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
    private data class Shown(val says: StepsWidgetContent, val size: Size, val density: Float, val night: Boolean)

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
        val size = widgetSize(manager.getAppWidgetOptions(id), Size(320f, 170f))
        val density = context.resources.displayMetrics.density
        val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val now = Shown(says, size, density, night)
        if (!always && shown[id] == now) return
        val open = PendingIntent.getActivity(
            context, 0, HealthActivity.intent(context, HealthScreen.Steps), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val views = renderWidget(context, size, open) { dark -> StepsWidget(says, size.width, size.height, dark) }
        manager.updateAppWidget(id, views)
        shown[id] = now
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

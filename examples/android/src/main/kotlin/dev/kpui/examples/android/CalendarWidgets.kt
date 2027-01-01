package dev.kpui.examples.android

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.CalendarContract
import android.text.format.DateFormat
import android.util.Log
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.Size
import dev.kpui.android.renderWidget
import dev.kpui.android.widgetSize
import dev.kpui.examples.apps.calendar.CalendarEvent
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarRings
import dev.kpui.examples.apps.calendar.CalendarWidget
import dev.kpui.examples.apps.calendar.CalendarWidgetPlan
import dev.kpui.examples.apps.calendar.WallTime
import java.util.TimeZone
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

/**
 * The calendar's home-screen widget (APPS-ROADMAP.md, W12): what comes next. As the weather's it
 * is a picture that kpui draws ([renderWidget]); a tap on an event opens that event. It is drawn
 * again when an event begins or ends and at midnight, but only once the phone is awake anyway,
 * and when the calendars change; nothing runs in between.
 */
class CalendarAgendaWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            // The minute asked for came, or the clock was set to another one.
            CalendarWidgets.TICK, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> refresh(context)
            else -> super.onReceive(context, intent)
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        // After a restart nothing waits for changes any more.
        CalendarChangesJob.wait(context)
        refresh(context)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = refresh(context)

    override fun onDisabled(context: Context) {
        CalendarWidgets.sleep(context)
        CalendarChangesJob.wait(context)
    }

    private fun refresh(context: Context) {
        val pending = goAsync()
        CalendarWidgets.update(context).invokeOnCompletion { pending.finish() }
    }
}

/** Draws the calendar's widgets. Runs on the main thread, as the receivers do. */
object CalendarWidgets {
    internal const val TICK = "dev.kpui.examples.calendar.WIDGET"

    private val scope = MainScope()

    private fun ids(context: Context): IntArray =
        AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, CalendarAgendaWidget::class.java))

    /** Whether the calendar is on a home screen. */
    fun any(context: Context): Boolean = ids(context).isNotEmpty()

    /** Draws every calendar widget again, and asks to be told when the next one is due. */
    fun update(context: Context): Job {
        val app = context.applicationContext
        return scope.launch {
            val ids = ids(app)
            if (ids.isEmpty()) return@launch
            val zone = TimeZone.getDefault()
            val now = WallTime.of(System.currentTimeMillis(), zone)
            try {
                val own = OwnCalendars.of(app)
                val today = WallTime.day(now)
                var events: List<CalendarEvent>? = null
                var colors = emptyMap<String, Int>()
                if (own.showsAny || AndroidCalendars.allowed(app)) {
                    colors = CalendarModel.shown(CalendarAlarms.settings, own.all.calendars()).associate { it.id to it.color }
                    events = own.all.events(today, today + CalendarWidgetPlan.DAYS).filter { it.calendar in colors }
                }
                for (id in ids) draw(app, id, events, now) { it.color ?: colors[it.calendar] ?: 0x7A7A7A }
                wake(app, WallTime.millis(CalendarWidgetPlan.nextChange(events.orEmpty(), now), zone))
            } catch (e: RuntimeException) {
                Log.w("kpui-calendar", "Could not draw the widget", e)
            }
        }
    }

    @OptIn(ExperimentalKpuiApi::class)
    private fun draw(context: Context, id: Int, events: List<CalendarEvent>?, now: Long, color: (CalendarEvent) -> Int) {
        val manager = AppWidgetManager.getInstance(context)
        val size = widgetSize(manager.getAppWidgetOptions(id), Size(320f, 170f))
        val plan = events?.let { CalendarWidgetPlan.of(it, now, size.width, size.height, DateFormat.is24HourFormat(context), color) }
        val views = renderWidget(
            context, size, open(context, Intent(context, CalendarActivity::class.java), "app"),
            tap = { part ->
                when (part) {
                    CalendarWidget.ADD -> {
                        val add = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                        open(context, add.setClass(context, CalendarActivity::class.java), null)
                    }
                    is CalendarEvent -> CalendarRings.link(part.id, part.start).let { open(context, CalendarActivity.event(context, it), it) }
                    else -> null
                }
            },
        ) { dark -> CalendarWidget(plan, dark) }
        manager.updateAppWidget(id, views)
    }

    // [key] tells intents apart that differ only in their extras, which Android does not compare.
    private fun open(context: Context, intent: Intent, key: String?): PendingIntent {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (key != null) intent.data = Uri.fromParts("kpui-calendar", key, null)
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun tick(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 0, Intent(context, CalendarAgendaWidget::class.java).setAction(TICK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    // Without waking the phone: nobody looks at the widget while it sleeps.
    private fun wake(context: Context, at: Long) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        // Any other alarm Android 12 may keep back for ten minutes, in which an event that is over would still say "Now".
        if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) alarms.setExact(AlarmManager.RTC, at, tick(context))
        else alarms.set(AlarmManager.RTC, at, tick(context))
    }

    /** Asks for nothing any more, when the last widget is gone. */
    internal fun sleep(context: Context) = context.getSystemService(AlarmManager::class.java).cancel(tick(context))
}

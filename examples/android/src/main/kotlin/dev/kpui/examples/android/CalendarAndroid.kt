package dev.kpui.examples.android

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import android.provider.CalendarContract.CalendarAlerts
import android.provider.ContactsContract
import android.util.Log
import dev.kpui.Kpui
import dev.kpui.android.AndroidNotifications
import dev.kpui.examples.android.shared.R
import dev.kpui.examples.apps.calendar.CalendarEvent
import dev.kpui.examples.apps.calendar.CalendarNotes
import dev.kpui.examples.apps.calendar.CalendarPlatform
import dev.kpui.examples.apps.calendar.CalendarRings
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.apps.clock.LinkedAlarm
import dev.kpui.examples.apps.launcher.AppJob
import java.util.TimeZone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The calendar's link to the clock (APPS-ROADMAP.md, W12) in the parts that run without a
 * screen: the clock knows the next few alarms of each event that rings, and this plans them
 * anew when one rang, after a restart, and when the calendars changed in another app or by a
 * sync ([CalendarChangesJob]).
 */
object CalendarAlarms {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** What the calendar app keeps for itself: which events ring, and what it shows. */
    val settings get() = Kpui.settings("calendar")

    /** Hands [alarms] to the clock and waits for changes while there are any. Runs on the main thread. */
    fun ring(context: Context, alarms: List<LinkedAlarm>) {
        val clock = Clocks.of(context)
        // The clock is not bothered by a calendar that never rang.
        if (alarms.isNotEmpty() || clock.alarms.any { it.link.isNotEmpty() }) clock.setLinked(alarms)
        CalendarChangesJob.wait(context)
    }

    /** Plans the alarms anew; [receiver]'s broadcast is held open until that is done. */
    fun plan(context: Context, receiver: BroadcastReceiver) {
        // The app's own calendars remind by themselves: after a restart nothing would wake them.
        val own = OwnCalendars.of(context)
        val rings = CalendarRings(settings).any
        if (!rings && !own.showsAny) return
        if (!rings) {
            val pending = receiver.goAsync()
            own.remind { pending.finish() }
            return
        }
        own.remind {}
        val pending = receiver.goAsync()
        plan(context).invokeOnCompletion { pending.finish() }
    }

    /** Plans the alarms anew. */
    fun plan(context: Context): Job = scope.launch {
        // Without the permission nothing is known, which is no reason to take alarms away.
        if (!AndroidCalendars.allowed(context) && !OwnCalendars.of(context).showsAny) return@launch
        try {
            val now = WallTime.of(System.currentTimeMillis(), TimeZone.getDefault())
            ring(context, CalendarRings(settings).plan(OwnCalendars.of(context).all, now))
        } catch (e: RuntimeException) {
            Log.w("kpui-calendar", "Could not plan the alarms", e)
        }
    }
}

/** Waits for a change in the calendars and the birthdays, without keeping the app alive, plans the alarms and reminders again and draws the widgets. */
class CalendarChangesJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val drawn = CalendarWidgets.update(this)
        // Android reminds of what is in its store itself, but not of birthdays.
        if (OwnCalendars.of(this).birthdays.on) OwnCalendars.of(this).remind {}
        CalendarAlarms.plan(this).invokeOnCompletion {
            drawn.invokeOnCompletion {
                // A job that waits for changes hears of one only, so it is set up anew.
                wait(this, again = true)
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true

    companion object {
        private const val ID = 0x43414C

        /** Waits for changes while something here follows them, an alarm, a widget or the birthdays, and stops waiting otherwise. */
        fun wait(context: Context, again: Boolean = false) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            val birthdays = OwnCalendars.of(context).birthdays.on
            if (!birthdays && !CalendarRings(CalendarAlarms.settings).any && !CalendarWidgets.any(context)) {
                jobs.cancel(ID)
                return
            }
            val stores = listOfNotNull(CalendarContract.CONTENT_URI, if (birthdays) ContactsContract.AUTHORITY_URI else null)
            if (!again && jobs.allPendingJobs.any { it.id == ID && it.triggerContentUris?.size == stores.size }) return
            jobs.schedule(
                JobInfo.Builder(ID, ComponentName(context, CalendarChangesJob::class.java))
                    .apply { for (store in stores) addTriggerContentUri(JobInfo.TriggerContentUri(store, JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS)) }
                    // After a sync's last change, not each of them.
                    .setTriggerContentUpdateDelay(5_000L)
                    .setTriggerContentMaxDelay(60_000L)
                    .build(),
            )
        }
    }
}

/** The calendar's [CalendarPlatform] on Android: kpui's clock, its maps, and the other calendar apps. */
class AndroidCalendarPlatform(private val context: Context) : CalendarPlatform {
    override val canRing: Boolean get() = true
    override fun ring(alarms: List<LinkedAlarm>) = CalendarAlarms.ring(context, alarms)

    override val canNotify: Boolean get() = true
    override val otherReminder: String? by lazy { otherCalendar(context) }

    // The maps chosen in the launcher ("Your apps"), else kpui's own, which look the words up.
    override val openPlace: (String) -> Unit = { place ->
        val maps = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(place)))
        try {
            context.startActivity(ChosenApps.made(maps, AppJob.Maps, context) ?: maps.setClass(context, MapsActivity::class.java))
        } catch (e: ActivityNotFoundException) {
            Log.w("kpui-calendar", "No maps", e)
        }
    }

    // The phone's contacts app, as the launcher's search opens somebody.
    override val openPerson: (String) -> Unit = { person ->
        val contact = person.toLongOrNull()?.let { ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, it) }
        try {
            if (contact != null) context.startActivity(Intent(Intent.ACTION_VIEW, contact))
        } catch (e: ActivityNotFoundException) {
            Log.w("kpui-calendar", "No contacts app", e)
        }
    }

    companion object {
        /** The name of another calendar app on the phone, which reminds of the same events. */
        fun otherCalendar(context: Context): String? {
            val any = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR)
            return context.packageManager.queryIntentActivities(any, 0)
                .firstOrNull { it.activityInfo.packageName != context.packageName }
                ?.loadLabel(context.packageManager)?.toString()
        }
    }
}

/**
 * Shows the notification of an event when the calendar store says that it is time. The store
 * tells every calendar app, so this stays quiet while another one is there ([CalendarPlatform]),
 * unless the user switched it on.
 */
class CalendarReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != CalendarContract.ACTION_EVENT_REMINDER || !AndroidCalendars.allowed(context)) return
        // `content://com.android.calendar/<the moment>`; anyone could send one, and gets only what is due then.
        val at = intent.data?.lastPathSegment?.toLongOrNull() ?: intent.getLongExtra(CalendarAlerts.ALARM_TIME, 0L).takeIf { it > 0L } ?: return
        val settings = CalendarAlarms.settings
        if (!(settings.boolean("notifies") ?: (AndroidCalendarPlatform.otherCalendar(context) == null))) return
        val hidden = settings.lines("calendars").filter { it.startsWith("-") }.mapTo(HashSet()) { it.drop(1) }
        val zone = TimeZone.getDefault()
        val columns = arrayOf(
            CalendarAlerts.EVENT_ID, CalendarAlerts.CALENDAR_ID, CalendarAlerts.TITLE, CalendarAlerts.BEGIN, CalendarAlerts.END,
            CalendarAlerts.ALL_DAY, CalendarAlerts.EVENT_LOCATION,
        )
        val due = LinkedHashMap<String, CalendarEvent>()
        try {
            context.contentResolver.query(CalendarAlerts.CONTENT_URI, columns, "${CalendarAlerts.ALARM_TIME}=?", arrayOf(at.toString()), null)?.use { c ->
                while (c.moveToNext()) {
                    val allDay = c.getInt(5) != 0
                    fun wall(millis: Long) = if (allDay) millis.floorDiv(60_000L) else WallTime.of(millis, zone)
                    val event = CalendarEvent(
                        c.getLong(0).toString(), c.getLong(1).toString(), c.getString(2).orEmpty(), wall(c.getLong(3)), wall(c.getLong(4)), allDay,
                        c.getString(6).orEmpty(),
                    )
                    if (event.calendar !in hidden) due[CalendarNotes.id(event)] = event
                }
            }
        } catch (e: RuntimeException) {
            Log.w("kpui-calendar", "Could not read what is due", e)
            return
        }
        OwnCalendars.notifyOf(context, due.values)
    }
}

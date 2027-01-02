package dev.kpui.examples.android

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.text.format.DateFormat
import android.util.Log
import dev.kpui.Kpui
import dev.kpui.NotificationResponse
import dev.kpui.android.AndroidNotifications
import dev.kpui.backend.Backend
import dev.kpui.backend.DeviceInfo
import dev.kpui.backend.FileSyncStore
import dev.kpui.examples.android.shared.R
import dev.kpui.examples.apps.calendar.BirthdayCalendar
import dev.kpui.examples.apps.calendar.HolidayCalendar
import dev.kpui.examples.apps.calendar.CalendarEvent
import dev.kpui.examples.apps.calendar.CalendarNotes
import dev.kpui.examples.apps.calendar.CalendarReminders
import dev.kpui.examples.apps.calendar.CalendarRings
import dev.kpui.examples.apps.calendar.CalendarSource
import dev.kpui.examples.apps.calendar.CalendarSync
import dev.kpui.examples.apps.calendar.JoinedCalendars
import dev.kpui.examples.apps.calendar.RemindLater
import dev.kpui.examples.apps.calendar.StoredCalendars
import dev.kpui.examples.apps.calendar.SubscribedCalendars
import dev.kpui.examples.apps.calendar.UrlCalendarFetch
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.platform.JavaFolder
import java.io.File
import java.util.TimeZone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** This phone's account on kpui-backend, one for the notes, the calendar and the contacts. */
fun phoneBackend(context: Context): Backend {
    val home = PhoneHomeNetwork.of(context)
    return Backend.shared(home, appInfo(context)) {
        DeviceInfo(Build.MODEL.take(64).ifBlank { "Android" }, "android")
    }.also { if (it.savePlace == null) it.savePlace = AndroidSavePlace(context.applicationContext) }
}

/**
 * The calendars this app keeps itself, in step with the user's kpui-backend ([CalendarSync]), and
 * beside them the phone's ([AndroidCalendars]), those the user subscribed to on the web
 * ([web]) the contacts' [birthdays] and the public [holidays]. There is one of it in the process, for the calendar's screen and for what runs without
 * one: the sync once in an hour ([CalendarSyncJob]) and the reminders ([OwnReminderReceiver]).
 * Android's store reminds only of what is in it.
 * Everything here runs on the main thread, as receivers and activities do.
 */
class OwnCalendars private constructor(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val folder = File(context.filesDir, "calendars")
    private val stored = StoredCalendars(JavaFolder(folder), account = { CalendarSync.place(phoneBackend(context), "kpui, on this phone") })

    /** The sync, for the calendar's account screen. */
    val sync = CalendarSync(stored, phoneBackend(context), FileSyncStore(File(folder, ".kpui-sync.json")))

    /** The calendars that others publish on the web. They only show, and remind where the user asked for it. */
    val web = SubscribedCalendars(JavaFolder(File(folder, SubscribedCalendars.FOLDER)), UrlCalendarFetch())

    /** The birthdays of the phone's contacts, once the user wants them here. */
    val birthdays = BirthdayCalendar(AndroidBirthdays(context), CalendarAlarms.settings)

    /** The public holidays of the places the user chose. */
    val holidays = HolidayCalendar(CalendarAlarms.settings)

    /** Whether there are calendars of the app's own: with an account, or left from one. */
    val any: Boolean get() = sync.signedIn || folder.list()?.any { !it.startsWith(".") } == true

    /** Whether there is anything to show without the phone's calendars. */
    val showsAny: Boolean get() = any || web.any || birthdays.on || holidays.on

    /** Whether something is to be fetched once in an hour ([CalendarSyncJob]). */
    val fetches: Boolean get() = sync.signedIn || web.any

    /** The phone's calendars, the app's own, those from the web, the birthdays and the public holidays. */
    val all: CalendarSource = withOthers(JoinedCalendars(AndroidCalendars(context), stored) { any })

    private fun withOthers(source: CalendarSource) = JoinedCalendars.withHolidays(
        JoinedCalendars.withBirthdays(JoinedCalendars.withSubscriptions(source, web), birthdays), holidays,
    )

    private val later = RemindLater(CalendarAlarms.settings)

    /** Whether a reminder that the user put off waits ([RemindLater]), of any calendar. */
    val remindsLater: Boolean get() = later.any

    private var planning: Job? = null

    init {
        stored.observe(::changed)
        // Only the calendar's screen listens to the server all the time.
        sync.pause()
        phoneBackend(context).onAccountChange { CalendarSyncJob.plan(context, it || web.any) }
        web.observe {
            changed()
            CalendarSyncJob.plan(context, fetches)
        }
        birthdays.observe {
            changed()
            CalendarChangesJob.wait(context)
        }
        holidays.observe(::changed)
    }

    // What rings and reminds, and the widgets, after a change here or elsewhere.
    private fun changed() {
        // A sync writes many events, one after the other.
        planning?.cancel()
        planning = scope.launch {
            delay(1_000L)
            if (CalendarRings(CalendarAlarms.settings).any) CalendarAlarms.plan(context)
            CalendarWidgets.update(context)
            remind()
        }
    }

    /** Shows what became due since the last time, and asks to be woken for what is due next ([CalendarReminders.round]). */
    suspend fun remind() {
        val owns = any || birthdays.reminds || holidays.reminds || (web.any && web.reminds())
        // What was put off may be the phone's, of which Android reminds only once.
        if (!owns && !later.any) return
        val settings = CalendarAlarms.settings
        val zone = TimeZone.getDefault()
        val now = WallTime.of(System.currentTimeMillis(), zone)
        val own = withOthers(JoinedCalendars(NoCalendars, stored))
        val round = CalendarReminders.round(own, settings[REMINDED]?.toLongOrNull(), now, CalendarReminders.hidden(settings), later, all)
        settings[REMINDED] = now.toString()
        notifyOf(context, round.now)
        // Nothing of its own to look ahead for.
        if (!owns && round.next == null) return
        // Without anything due it looks again in time for what may come after.
        wake(WallTime.millis(round.next ?: (now + CalendarReminders.LOOKS_AHEAD - WallTime.DAY), zone), exact = round.next != null)
    }

    private fun wake(at: Long, exact: Boolean) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val wake = PendingIntent.getBroadcast(
            context, 0, Intent(context, OwnReminderReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        try {
            if (exact) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, wake) else alarms.set(AlarmManager.RTC, at, wake)
        } catch (e: SecurityException) {
            // No exact alarms allowed: the reminder comes, a few minutes late at worst.
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, wake)
        }
    }

    /** Runs [remind], and [then] when that is done. */
    fun remind(then: () -> Unit) {
        scope.launch {
            try {
                remind()
            } catch (e: RuntimeException) {
                Log.w(TAG, "Could not remind of events", e)
            }
        }.invokeOnCompletion { then() }
    }

    /** A button of a notification was pressed: ticks its task off ([CalendarNotes.DONE]), or shows it again later ([RemindLater]). */
    fun respond(response: NotificationResponse) {
        val link = response.target.orEmpty().removePrefix(CalendarNotes.TARGET)
        val minutes = RemindLater.asked(response.action)
        if (minutes != null) {
            later.add(link, WallTime.of(System.currentTimeMillis(), TimeZone.getDefault()) + minutes)
            AndroidNotifications(context).cancel(response.id)
            remind {}
        }
        if (response.action != CalendarNotes.DONE) return
        scope.launch {
            CalendarNotes.done(all, link)
            AndroidNotifications(context).cancel(response.id)
        }
    }

    /** Syncs once and fetches the calendars from the web, and runs [then] when that is done. */
    fun syncOnce(then: () -> Unit): Job = scope.launch {
        if (sync.signedIn) launch { sync.sync.syncNow() }
        // Less than the hour between two rounds, which Android does not keep to the minute.
        launch { web.refresh(HOUR / 2) }
    }.also { job -> job.invokeOnCompletion { then() } }

    companion object {
        private const val TAG = "kpui-calendar"
        private const val REMINDED = "reminded"
        private const val HOUR = 3_600_000L

        @Volatile
        private var made: OwnCalendars? = null

        /** The one of the process, made for [context] the first time. */
        fun of(context: Context): OwnCalendars = made ?: synchronized(this) {
            made ?: OwnCalendars(context.applicationContext).also { made = it }
        }

        /** Shows the notifications of [events]. */
        fun notifyOf(context: Context, events: Collection<CalendarEvent>) {
            if (events.isEmpty()) return
            val host = AppNotifications(context, CalendarActivity::class.java, smallIcon = R.drawable.ic_calendar_notification, open = { notification ->
                CalendarActivity.event(context, notification.target.orEmpty().removePrefix(CalendarNotes.TARGET))
            })
            val today = WallTime.day(WallTime.of(System.currentTimeMillis(), TimeZone.getDefault()))
            for (event in events) host.post(CalendarNotes.of(event, today, DateFormat.is24HourFormat(context)))
        }
    }

    // In the place of the phone's calendars, which Android reminds of itself.
    private object NoCalendars : CalendarSource {
        override suspend fun calendars() = emptyList<dev.kpui.examples.apps.calendar.CalendarInfo>()
        override suspend fun events(from: Long, to: Long) = emptyList<CalendarEvent>()
        override suspend fun draft(id: String, start: Long) = null
        override suspend fun save(draft: dev.kpui.examples.apps.calendar.EventDraft, scope: dev.kpui.examples.apps.calendar.EditScope) = null
        override suspend fun delete(id: String, start: Long, scope: dev.kpui.examples.apps.calendar.EditScope) = false
    }
}

/** Woken when an event of the app's own calendars, one of a calendar from the web, a birthday or a public holiday is due. */
class OwnReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        OwnCalendars.of(context).remind { pending.finish() }
    }
}

/**
 * Runs before anything else in the process, as every provider does, and holds nothing: Android
 * may start the process only for a button of a notification, and somebody must listen
 * for it then. The application is not the place, since the released apps without a calendar share it.
 */
class CalendarStart : ContentProvider() {
    override fun onCreate(): Boolean {
        val context = context ?: return false
        Kpui.notifications.onResponse(CalendarNotes.channel.id) { OwnCalendars.of(context).respond(it) }
        return true
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, arguments: Array<String>?, order: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, arguments: Array<String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, arguments: Array<String>?): Int = 0
}

/**
 * Brings the calendars in step about once in an hour while the app is closed, so that an event
 * written on the computer reminds on the phone, and fetches the calendars from the web. It runs
 * only while an account is signed in or there is a calendar from the web, and when the phone is
 * online; Android puts it together with other work.
 */
class CalendarSyncJob : JobService() {
    private var round: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val own = OwnCalendars.of(this)
        if (!own.fetches) {
            plan(this, false)
            return false
        }
        round = own.syncOnce { jobFinished(params, false) }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        round?.cancel()
        return true
    }

    companion object {
        private const val ID = 0x43414D
        private const val HOUR = 3_600_000L

        /** Syncs from now on every hour, or not any more. */
        fun plan(context: Context, on: Boolean) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            if (!on) {
                jobs.cancel(ID)
                return
            }
            if (jobs.allPendingJobs.any { it.id == ID }) return
            jobs.schedule(
                JobInfo.Builder(ID, ComponentName(context, CalendarSyncJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(HOUR)
                    .setPersisted(true)
                    .build(),
            )
        }
    }
}

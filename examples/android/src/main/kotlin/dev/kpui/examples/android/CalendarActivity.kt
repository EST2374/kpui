package dev.kpui.examples.android

import android.app.Activity
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.CalendarContract.Events
import dev.kpui.Kpui
import dev.kpui.android.KpuiView
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarRings
import dev.kpui.examples.apps.calendar.CalendarView
import dev.kpui.examples.apps.calendar.EventDraft
import dev.kpui.examples.apps.calendar.Repeat
import dev.kpui.examples.apps.calendar.WallTime
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * The calendar of APPS-ROADMAP.md (W12), on the phone's own calendar store ([AndroidCalendars])
 * and the calendars it keeps in step with kpui-backend itself ([OwnCalendars]).
 * It answers what other apps ask of a calendar (`ACTION_INSERT` with `Events.CONTENT_URI`,
 * `ACTION_VIEW` of an event or of a moment), the launcher's tap on its date, the taps on its
 * notifications, and the clock's on an alarm that belongs to an event.
 */
class CalendarActivity : Activity() {
    private lateinit var view: KpuiView
    private val own by lazy { OwnCalendars.of(this) }
    private val model by lazy {
        CalendarModel(
            own.all, AndroidAsker(this) { view }, AndroidClockTime(this), CalendarAlarms.settings, AndroidCalendarPlatform(this),
            // Calendar counts Sunday as 1; the app's days start with Monday.
            firstDayOfWeek = (Calendar.getInstance(Locale.getDefault()).firstDayOfWeek + 5) % 7 + 1,
            hasOwn = { own.any },
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        view = setKpuiContent { CalendarView(model, sync = own.sync) }
        // The screens come back after Android dropped the activity in the background.
        view.keepState("screens", model.stateSaver())
        if (savedInstanceState == null) follow(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        follow(intent)
    }

    override fun onResume() {
        super.onResume()
        model.resume()
        own.sync.start()
        CalendarSyncJob.plan(this, own.sync.signedIn)
    }

    override fun onPause() {
        model.pause()
        own.sync.pause()
        // The home screen comes next: with what was changed here, the calendars switched on or off too.
        CalendarWidgets.update(this)
        super.onPause()
    }

    override fun onDestroy() {
        model.release()
        super.onDestroy()
    }

    private fun follow(intent: Intent?) {
        intent ?: return
        intent.getStringExtra(LINK)?.let { link ->
            intent.removeExtra(LINK)
            model.openLink(link)
            return
        }
        val path = intent.data?.pathSegments.orEmpty()
        when (intent.action) {
            Intent.ACTION_INSERT, Intent.ACTION_EDIT -> if (path.size < 2) add(intent) else view(intent)
            Intent.ACTION_VIEW -> when (path.firstOrNull()) {
                "time" -> model.showDay(WallTime.day(WallTime.of(path.getOrNull(1)?.toLongOrNull() ?: System.currentTimeMillis(), TimeZone.getDefault())))
                "events" -> view(intent)
            }
        }
    }

    // An event of the store, at the time the other app names or else the one it is at next.
    private fun view(intent: Intent) {
        val id = runCatching { ContentUris.parseId(intent.data!!) }.getOrNull()?.toString() ?: return
        val begin = intent.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, -1L)
        model.openEvent(id, if (begin >= 0) WallTime.of(begin, TimeZone.getDefault()) else null)
    }

    // The event another app wants added, in the editor: only the user saves it.
    private fun add(intent: Intent) {
        val zone = TimeZone.getDefault()
        val allDay = intent.getBooleanExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, false)
        fun time(key: String): Long? = intent.getLongExtra(key, -1L).takeIf { it >= 0 }?.let { WallTime.of(it, zone) }
        val from = time(CalendarContract.EXTRA_EVENT_BEGIN_TIME) ?: ((model.now / 60 + 1) * 60)
        val to = time(CalendarContract.EXTRA_EVENT_END_TIME)?.takeIf { it >= from }
        val start = if (allDay) WallTime.day(from) * WallTime.DAY else from
        val end = when {
            !allDay -> to ?: (from + 60)
            // The end is the first day after it, where one is named.
            to != null -> maxOf(WallTime.day(to + WallTime.DAY - 1) * WallTime.DAY, start + WallTime.DAY)
            else -> start + WallTime.DAY
        }
        val rule = intent.getStringExtra(Events.RRULE)?.takeIf { it.isNotBlank() }
        val repeat = rule?.let { Repeat.read(it, WallTime.day(start)) { at -> WallTime.day(WallTime.of(at, zone)) } }
        val draft = EventDraft(
            title = intent.getStringExtra(Events.TITLE).orEmpty(), start = start, end = end, allDay = allDay,
            location = intent.getStringExtra(Events.EVENT_LOCATION).orEmpty(), notes = intent.getStringExtra(Events.DESCRIPTION).orEmpty(),
            repeat = repeat, otherRule = if (repeat == null) rule else null, notify = listOf(if (allDay) -540 else 15),
        )
        model.whenLoaded { model.create(draft) }
    }

    companion object {
        private const val LINK = "dev.kpui.examples.calendar.EVENT"

        /** Opens the event a [CalendarRings.link] names. */
        fun event(context: Context, link: String): Intent = Intent(context, CalendarActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(LINK, link)
    }
}

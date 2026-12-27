package dev.kpui.examples.android

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Colors
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import android.provider.CalendarContract.Reminders
import android.util.Log
import dev.kpui.Subscription
import dev.kpui.examples.apps.calendar.CalendarEvent
import dev.kpui.examples.apps.calendar.CalendarInfo
import dev.kpui.examples.apps.calendar.CalendarSource
import dev.kpui.examples.apps.calendar.EditScope
import dev.kpui.examples.apps.calendar.EventColors
import dev.kpui.examples.apps.calendar.EventDraft
import dev.kpui.examples.apps.calendar.Repeat
import dev.kpui.examples.apps.calendar.Series
import dev.kpui.examples.apps.calendar.StoreEvent
import dev.kpui.examples.apps.calendar.WallTime
import java.util.TimeZone
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The phone's calendars from `CalendarContract` (needs `READ_CALENDAR` and `WRITE_CALENDAR`), the
 * store every calendar app and every account share: DAVx⁵ writes a CalDAV server's calendars
 * into it, and takes what is changed here back to the server. A phone without any account has no
 * calendar at all; then "On this phone" is offered, and made when the first event is saved.
 *
 * The store counts moments, the app the wall clock's minutes ([WallTime]); whole days are UTC
 * days in the store, whatever zone the phone is in.
 */
class AndroidCalendars(context: Context) : CalendarSource {
    private val context = context.applicationContext
    private val resolver = this.context.contentResolver
    private val zone: TimeZone get() = TimeZone.getDefault()

    override suspend fun calendars(): List<CalendarInfo> = read(emptyList()) {
        val columns = arrayOf(
            Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.CALENDAR_COLOR, Calendars.ACCOUNT_NAME,
            Calendars.ACCOUNT_TYPE, Calendars.CALENDAR_ACCESS_LEVEL, Calendars.VISIBLE,
        )
        val found = ArrayList<Pair<Boolean, CalendarInfo>>()
        resolver.query(Calendars.CONTENT_URI, columns, null, null, "${Calendars.ACCOUNT_NAME}, ${Calendars._ID}")?.use { c ->
            while (c.moveToNext()) {
                val local = c.getString(4) == CalendarContract.ACCOUNT_TYPE_LOCAL
                found += local to CalendarInfo(
                    id = c.getLong(0).toString(), name = c.getString(1).orEmpty().ifBlank { "Calendar" }, color = c.getInt(2) and 0xFFFFFF,
                    account = if (local) THIS_PHONE else c.getString(3).orEmpty(),
                    writable = c.getInt(5) >= Calendars.CAL_ACCESS_CONTRIBUTOR, shown = c.getInt(6) != 0,
                )
            }
        }
        val own = found.filter { it.first }.map { it.second }
        // The phone's own first: the default for a new event is no one's cloud.
        (if (own.none { it.writable }) listOf(CalendarInfo(NEW_LOCAL, LOCAL_NAME, LOCAL_COLOR, THIS_PHONE)) else emptyList()) +
            own.sortedByDescending { it.writable } + found.filter { !it.first }.map { it.second }
    }

    override suspend fun events(from: Long, to: Long): List<CalendarEvent> = instances(from, to, null)

    override suspend fun next(id: String, from: Long, count: Int): List<CalendarEvent> =
        instances(from, from + 400, id.toLongOrNull() ?: return emptyList()).filter { it.firstDay >= from }.take(count)

    // The times between two days, of every event or of the event [only].
    private suspend fun instances(from: Long, to: Long, only: Long?): List<CalendarEvent> = read(emptyList()) {
        val zone = zone
        val uri = Instances.CONTENT_URI.buildUpon().let {
            // A day more on both sides, since whole days are UTC's in the store.
            ContentUris.appendId(it, WallTime.millis(from * WallTime.DAY, zone) - DAY_MILLIS)
            ContentUris.appendId(it, WallTime.millis((to + 1) * WallTime.DAY, zone) + DAY_MILLIS)
        }.build()
        val columns = arrayOf(
            Instances.EVENT_ID, Instances.CALENDAR_ID, Instances.TITLE, Instances.BEGIN, Instances.END, Instances.ALL_DAY,
            Instances.EVENT_LOCATION, Instances.DISPLAY_COLOR, Instances.RRULE, Instances.RDATE, Instances.STATUS, Instances.SELF_ATTENDEE_STATUS,
        )
        val out = ArrayList<CalendarEvent>()
        val where = only?.let { "${Instances.EVENT_ID}=?" }
        resolver.query(uri, columns, where, only?.let { arrayOf(it.toString()) }, "${Instances.BEGIN}, ${Instances.EVENT_ID}")?.use { c ->
            while (c.moveToNext()) {
                // Called off, or an invitation the user turned down.
                if (!c.isNull(10) && c.getInt(10) == Events.STATUS_CANCELED) continue
                if (c.getInt(11) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
                val allDay = c.getInt(5) != 0
                val event = CalendarEvent(
                    id = c.getLong(0).toString(), calendar = c.getLong(1).toString(), title = c.getString(2).orEmpty(),
                    start = wall(c.getLong(3), allDay, zone), end = wall(c.getLong(4), allDay, zone), allDay = allDay,
                    location = c.getString(6).orEmpty(), color = if (c.isNull(7)) null else c.getInt(7) and 0xFFFFFF,
                    repeats = !c.getString(8).isNullOrEmpty() || !c.getString(9).isNullOrEmpty(),
                )
                if (event.firstDay <= to && event.lastDay >= from) out += event
            }
        }
        out
    }

    private fun wall(millis: Long, allDay: Boolean, zone: TimeZone): Long =
        if (allDay) millis.floorDiv(60_000L) else WallTime.of(millis, zone)

    private fun moment(minute: Long, allDay: Boolean, zone: TimeZone): Long =
        if (allDay) minute * 60_000L else WallTime.millis(minute, zone)

    /** One row of the store's events, with what a change needs to know of it. */
    private class Row(
        val event: EventDraft, val zone: String, val rule: String?, val exception: Boolean,
        /** The account's name when it is one of the phone's own, which nothing syncs. */
        val local: String?, val syncId: String?,
    )

    private fun row(id: Long): Row? {
        val columns = arrayOf(
            Events.CALENDAR_ID, Events.TITLE, Events.DTSTART, Events.DTEND, Events.DURATION, Events.ALL_DAY, Events.EVENT_TIMEZONE,
            Events.EVENT_LOCATION, Events.DESCRIPTION, Events.RRULE, Events.RDATE, Events.DELETED, Events.ORIGINAL_ID,
            Events.ACCOUNT_NAME, Events.ACCOUNT_TYPE, Events._SYNC_ID, Events.EVENT_COLOR,
        )
        return resolver.query(ContentUris.withAppendedId(Events.CONTENT_URI, id), columns, null, null, null)?.use { c ->
            if (!c.moveToFirst() || c.getInt(11) != 0) return@use null
            val allDay = c.getInt(5) != 0
            val zone = zone
            val begin = c.getLong(2)
            val start = wall(begin, allDay, zone)
            // An event that repeats has a length instead of an end.
            val length = if (!c.isNull(3)) c.getLong(3) - begin else CalendarDuration.millis(c.getString(4)) ?: if (allDay) DAY_MILLIS else 0L
            val rule = c.getString(9)?.takeIf { it.isNotEmpty() }
            val more = !c.getString(10).isNullOrEmpty()
            val own = c.getString(6).orEmpty()
            // A rule counts its days in the event's zone: where that has another day than the
            // phone's, its weekdays are not the ones seen here.
            val sameDay = allDay || own.isEmpty() || WallTime.day(WallTime.of(begin, TimeZone.getTimeZone(own))) == WallTime.day(start)
            val repeat = if (rule != null && !more && sameDay) Repeat.read(rule, WallTime.day(start)) { WallTime.day(WallTime.of(it, zone)) } else null
            Row(
                EventDraft(
                    id = id.toString(), calendar = c.getLong(0).toString(), title = c.getString(1).orEmpty(), start = start, end = start + length / 60_000L,
                    allDay = allDay, location = c.getString(7).orEmpty(), notes = c.getString(8).orEmpty(), repeat = repeat,
                    otherRule = if (repeat != null) null else rule ?: if (more) c.getString(10) else null, notify = reminders(id),
                    color = if (c.isNull(16)) null else c.getInt(16) and 0xFFFFFF,
                ),
                own, rule, !c.isNull(12),
                local = c.getString(13).takeIf { c.getString(14) == CalendarContract.ACCOUNT_TYPE_LOCAL }, syncId = c.getString(15),
            )
        }
    }

    // The minutes before the start, the ones a mail or a server takes care of left out.
    private fun reminders(id: Long): List<Int> {
        val out = ArrayList<Int>()
        resolver.query(
            Reminders.CONTENT_URI, arrayOf(Reminders.MINUTES), "${Reminders.EVENT_ID}=? AND ${Reminders.METHOD}=${Reminders.METHOD_ALERT}",
            arrayOf(id.toString()), Reminders._ID,
        )?.use { c -> while (c.moveToNext()) out += c.getInt(0) }
        return out.distinct()
    }

    override suspend fun draft(id: String, start: Long): EventDraft? = read(null) {
        val event = row(id.toLongOrNull() ?: return@read null)?.event ?: return@read null
        event.copy(start = start, end = start + event.end - event.start, occurrence = start)
    }

    override suspend fun file(id: String, start: Long, scope: EditScope): String? = read(null) {
        val number = id.toLongOrNull() ?: return@read null
        var uid: String? = null
        val columns = arrayOf(
            Events.TITLE, Events.EVENT_LOCATION, Events.DESCRIPTION, Events.DTSTART, Events.DTEND, Events.DURATION, Events.ALL_DAY, Events.EVENT_TIMEZONE,
            Events.RRULE, Events.RDATE, Events.EXDATE, Events.ORIGINAL_INSTANCE_TIME, Events.STATUS, Events.UID_2445,
        )
        fun events(where: String, seriesAllDay: Boolean): List<StoreEvent> {
            val out = ArrayList<StoreEvent>()
            resolver.query(Events.CONTENT_URI, columns, "$where AND ${Events.DELETED}=0", arrayOf(id), null)?.use { c ->
                while (c.moveToNext()) {
                    val calledOff = !c.isNull(12) && c.getInt(12) == Events.STATUS_CANCELED
                    val instead = if (c.isNull(11)) null else c.getLong(11)
                    // One that was called off may have nothing left but the time it stands for.
                    val begin = if (c.isNull(3)) instead ?: continue else c.getLong(3)
                    val allDay = if (c.isNull(3)) seriesAllDay else c.getInt(6) != 0
                    val length = if (!c.isNull(4)) c.getLong(4) - begin else CalendarDuration.millis(c.getString(5)) ?: if (allDay) DAY_MILLIS else 0L
                    if (uid == null) uid = c.getString(13)
                    out += StoreEvent(
                        c.getString(0).orEmpty(), c.getString(1).orEmpty(), c.getString(2).orEmpty(), begin, length, allDay, c.getString(7).orEmpty(),
                        c.getString(8), c.getString(9), c.getString(10), instead, calledOff,
                    )
                }
            }
            return out
        }
        val event = events("${Events._ID}=?", false).singleOrNull() ?: return@read null
        val zone = zone
        val now = System.currentTimeMillis()
        // One that was changed by itself is an event of its own for somebody else.
        if (event.instead != null) event.alone().file(uid?.let { "$it-${event.instead}" }, emptyList(), start, EditScope.All, zone, now)
        else event.file(uid, events("${Events.ORIGINAL_ID}=?", event.allDay), start, scope, zone, now)
    }

    // -----------------------------------------------------------------------------------------
    // Writing
    // -----------------------------------------------------------------------------------------

    override suspend fun save(draft: EventDraft, scope: EditScope): String? = read(null) {
        val id = draft.id?.toLongOrNull() ?: return@read insert(draft)
        val old = row(id) ?: return@read null
        val from = draft.occurrence ?: old.event.start
        when {
            !old.event.repeats || scope == EditScope.All || scope == EditScope.Following && from == old.event.start ->
                if (update(id, old, draft)) id.toString() else null
            scope == EditScope.One -> exception(id, old, draft, from)
            else -> {
                val repeat = old.event.repeat ?: return@read null
                val rest = insert(Series.following(old.event.start, repeat, draft)) ?: return@read null
                // The new series stands: if the old one did not end, both would show.
                if (!end(id, old, repeat, from)) {
                    resolver.delete(ContentUris.withAppendedId(Events.CONTENT_URI, rest.toLong()), null, null)
                    return@read null
                }
                rest
            }
        }
    }

    private fun insert(draft: EventDraft): String? {
        val calendar = if (draft.calendar == NEW_LOCAL) makeLocal() else draft.calendar.toLongOrNull()
        val values = ContentValues().apply {
            put(Events.CALENDAR_ID, calendar ?: return null)
            put(Events.TITLE, draft.title)
            put(Events.EVENT_LOCATION, draft.location)
            put(Events.DESCRIPTION, draft.notes)
            putTime(draft, draft.zone ?: zone.id)
            if (draft.color != null) putColor(draft.color, calendar)
        }
        val id = resolver.insert(Events.CONTENT_URI, values)?.let(ContentUris::parseId) ?: return null
        writeReminders(id, draft.notify)
        return id.toString()
    }

    // The start, the end or the length, and the rule, as the store wants them together.
    private fun ContentValues.putTime(event: EventDraft, eventZone: String) {
        val zone = zone
        val start = moment(event.start, event.allDay, zone)
        val end = moment(event.end, event.allDay, zone)
        put(Events.DTSTART, start)
        put(Events.ALL_DAY, if (event.allDay) 1 else 0)
        put(Events.EVENT_TIMEZONE, if (event.allDay) "UTC" else eventZone)
        val rule = event.repeat?.rule(WallTime.day(event.start), if (event.allDay) null else { day -> WallTime.millis((day + 1) * WallTime.DAY, zone) - 1000L }) ?: event.otherRule
        if (rule != null) {
            put(Events.RRULE, rule)
            put(Events.DURATION, CalendarDuration.text(end - start, event.allDay))
            putNull(Events.DTEND)
        } else {
            put(Events.DTEND, end)
            putNull(Events.RRULE)
            putNull(Events.DURATION)
        }
    }

    // An account may have colours of its own for events, as Google's do: then its sync knows one only by
    // its key, and the closest of them has to do. The others take any.
    private fun ContentValues.putColor(color: Int?, calendar: Long) {
        val keys = HashMap<Int, String>()
        if (color != null) resolver.query(
            ContentUris.withAppendedId(Calendars.CONTENT_URI, calendar), arrayOf(Calendars.ACCOUNT_NAME, Calendars.ACCOUNT_TYPE), null, null, null,
        )?.use { c ->
            if (c.moveToFirst()) resolver.query(
                Colors.CONTENT_URI, arrayOf(Colors.COLOR, Colors.COLOR_KEY),
                "${Colors.ACCOUNT_NAME}=? AND ${Colors.ACCOUNT_TYPE}=? AND ${Colors.COLOR_TYPE}=${Colors.TYPE_EVENT}", arrayOf(c.getString(0), c.getString(1)), null,
            )?.use { known -> while (known.moveToNext()) keys[known.getInt(0) and 0xFFFFFF] = known.getString(1) }
        }
        val key = color?.let { EventColors.closest(it, keys.keys) }?.let(keys::get)
        // The store puts the colour of a key beside it itself.
        put(Events.EVENT_COLOR_KEY, key)
        if (key == null) put(Events.EVENT_COLOR, color?.let { 0xFF000000.toInt() or it })
    }

    private fun update(id: Long, old: Row, draft: EventDraft): Boolean {
        val was = old.event
        val now = if (draft.otherRule != null) {
            // The rule stays as it is; only the hours move.
            Series.moved(was.start, null, draft.copy(repeat = null))
        } else {
            Series.moved(was.start, was.repeat, draft)
        }
        val values = ContentValues()
        if (now.title != was.title) values.put(Events.TITLE, now.title)
        if (now.location != was.location) values.put(Events.EVENT_LOCATION, now.location)
        if (now.notes != was.notes) values.put(Events.DESCRIPTION, now.notes)
        if (now.color != was.color) values.putColor(now.color, was.calendar.toLong())
        val moved = now.start != was.start || now.end != was.end || now.allDay != was.allDay || now.repeat != was.repeat || now.otherRule != was.otherRule
        if (moved) {
            // Extra dates (RDATE) are a rule of their own that is not written again.
            if (now.otherRule != null && old.rule == null) return false
            values.putTime(now, old.zone.takeIf { it.isNotEmpty() && !was.allDay } ?: zone.id)
        }
        // The times changed or called off by themselves stand for one of the series' own. When
        // that moves they would show beside it. Before the series, since the store works the
        // times out anew with a change of the series and not with one of these.
        if (was.repeats && !now.repeats) dropExceptions(id, old, Long.MIN_VALUE)
        else if (now.start != was.start || now.allDay != was.allDay) moveExceptions(id, was, now)
        // An empty change would be refused.
        if (values.size() > 0 && resolver.update(ContentUris.withAppendedId(Events.CONTENT_URI, id), values, null, null) == 0) return false
        if (now.notify != was.notify) writeReminders(id, now.notify)
        return true
    }

    // The series [id]'s times that were changed or called off by themselves: their own ids, and
    // when they would have been.
    private fun exceptions(id: Long): List<Pair<Long, Long>> {
        val out = ArrayList<Pair<Long, Long>>()
        resolver.query(
            Events.CONTENT_URI, arrayOf(Events._ID, Events.ORIGINAL_INSTANCE_TIME), "${Events.ORIGINAL_ID}=? AND ${Events.DELETED}=0", arrayOf(id.toString()), null,
        )?.use { c -> while (c.moveToNext()) out += c.getLong(0) to c.getLong(1) }
        return out
    }

    private fun moveExceptions(id: Long, was: EventDraft, now: EventDraft) {
        val zone = zone
        for ((exception, at) in exceptions(id)) {
            val time = moment(wall(at, was.allDay, zone) + now.start - was.start, now.allDay, zone)
            val values = ContentValues().apply {
                put(Events.ORIGINAL_INSTANCE_TIME, time)
                put(Events.ORIGINAL_ALL_DAY, if (now.allDay) 1 else 0)
            }
            resolver.update(ContentUris.withAppendedId(Events.CONTENT_URI, exception), values, null, null)
        }
    }

    // Takes the exceptions of a series that has ended before the moment [from] with it.
    private fun dropExceptions(id: Long, old: Row, from: Long) {
        for ((exception, at) in exceptions(id)) if (at >= from) remove(exception, old)
    }

    /**
     * Gives the series [id] a name that its exceptions can point to. The store finds them by the
     * id a server gave the series; in a calendar of the phone's own there is none, and the first
     * exception would make every other time disappear.
     */
    private fun name(id: Long, old: Row) {
        if (old.local == null || old.syncId != null) return
        val values = ContentValues().apply { put(Events._SYNC_ID, UUID.randomUUID().toString()) }
        resolver.update(ContentUris.withAppendedId(Events.CONTENT_URI, id).asLocal(old.local), values, null, null)
    }

    // Takes an event out. One with a name would only be marked for a server to hear of, which a
    // calendar of the phone's own does not have.
    private fun remove(id: Long, old: Row): Boolean {
        val uri = ContentUris.withAppendedId(Events.CONTENT_URI, id)
        // A server's go with their series, by the store or the sync.
        if (old.local != null && !old.exception) for ((exception, _) in exceptions(id)) resolver.delete(ContentUris.withAppendedId(Events.CONTENT_URI, exception).asLocal(old.local), null, null)
        return resolver.delete(old.local?.let { uri.asLocal(it) } ?: uri, null, null) > 0
    }

    // What only a sync adapter may do. For the phone's own accounts any app may act as one.
    private fun Uri.asLocal(account: String): Uri = buildUpon()
        .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
        .appendQueryParameter(Calendars.ACCOUNT_NAME, account)
        .appendQueryParameter(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
        .build()

    // One time of a series as an event of its own: the store copies the series' event and keeps
    // the two together, so that a server learns of it as an exception.
    private fun exception(id: Long, old: Row, draft: EventDraft, from: Long): String? {
        val zone = zone
        val start = moment(draft.start, draft.allDay, zone)
        val values = ContentValues().apply {
            put(Events.ORIGINAL_INSTANCE_TIME, moment(from, old.event.allDay, zone))
            put(Events.TITLE, draft.title)
            put(Events.EVENT_LOCATION, draft.location)
            put(Events.DESCRIPTION, draft.notes)
            put(Events.DTSTART, start)
            // A length, not an end: the store works the end out as it copies.
            put(Events.DURATION, CalendarDuration.text(moment(draft.end, draft.allDay, zone) - start, draft.allDay))
            put(Events.ALL_DAY, if (draft.allDay) 1 else 0)
            put(Events.EVENT_TIMEZONE, if (draft.allDay) "UTC" else old.zone.takeIf { it.isNotEmpty() && !old.event.allDay } ?: zone.id)
            // It would come out as tentative otherwise.
            put(Events.STATUS, Events.STATUS_CONFIRMED)
        }
        name(id, old)
        val made = resolver.insert(ContentUris.withAppendedId(Events.CONTENT_EXCEPTION_URI, id), values)?.let(ContentUris::parseId) ?: return null
        // Afterwards, since the store fails on an exception that comes with the key of a colour (Android 12).
        if (draft.color != old.event.color) {
            val color = ContentValues().apply { putColor(draft.color, old.event.calendar.toLong()) }
            resolver.update(ContentUris.withAppendedId(Events.CONTENT_URI, made), color, null, null)
        }
        if (draft.notify != old.event.notify) writeReminders(made, draft.notify)
        return made.toString()
    }

    // Ends the series [old] before the time that starts at [from].
    private fun end(id: Long, old: Row, repeat: Repeat, from: Long): Boolean {
        val values = ContentValues().apply {
            putTime(old.event.copy(repeat = Series.endedBefore(repeat, WallTime.day(from))), old.zone.ifEmpty { zone.id })
        }
        if (resolver.update(ContentUris.withAppendedId(Events.CONTENT_URI, id), values, null, null) == 0) return false
        dropExceptions(id, old, moment(from, old.event.allDay, zone))
        return true
    }

    private fun writeReminders(id: Long, minutes: List<Int>) {
        resolver.delete(Reminders.CONTENT_URI, "${Reminders.EVENT_ID}=? AND ${Reminders.METHOD}=${Reminders.METHOD_ALERT}", arrayOf(id.toString()))
        for (before in minutes) resolver.insert(
            Reminders.CONTENT_URI,
            ContentValues().apply {
                put(Reminders.EVENT_ID, id)
                put(Reminders.MINUTES, before)
                put(Reminders.METHOD, Reminders.METHOD_ALERT)
            },
        )
    }

    override suspend fun delete(id: String, start: Long, scope: EditScope): Boolean = read(false) {
        val number = id.toLongOrNull() ?: return@read false
        val old = row(number) ?: return@read false
        val uri = ContentUris.withAppendedId(Events.CONTENT_URI, number)
        when {
            // One that was changed by itself goes as called off, or the series' own time would come back.
            old.exception -> resolver.update(uri, ContentValues().apply { put(Events.STATUS, Events.STATUS_CANCELED) }, null, null) > 0
            !old.event.repeats || scope == EditScope.All || scope == EditScope.Following && start == old.event.start -> remove(number, old)
            scope == EditScope.One -> {
                name(number, old)
                resolver.insert(
                    ContentUris.withAppendedId(Events.CONTENT_EXCEPTION_URI, number),
                    ContentValues().apply {
                        put(Events.ORIGINAL_INSTANCE_TIME, moment(start, old.event.allDay, zone))
                        put(Events.STATUS, Events.STATUS_CANCELED)
                    },
                ) != null
            }
            else -> old.event.repeat?.let { end(number, old, it, start) } ?: false
        }
    }

    // A calendar of the phone's own, which no account syncs.
    private fun makeLocal(): Long? {
        val values = ContentValues().apply {
            put(Calendars.ACCOUNT_NAME, LOCAL_ACCOUNT)
            put(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(Calendars.OWNER_ACCOUNT, LOCAL_ACCOUNT)
            put(Calendars.NAME, "kpui")
            put(Calendars.CALENDAR_DISPLAY_NAME, LOCAL_NAME)
            put(Calendars.CALENDAR_COLOR, 0xFF000000.toInt() or LOCAL_COLOR)
            put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_OWNER)
            put(Calendars.CALENDAR_TIME_ZONE, zone.id)
            put(Calendars.VISIBLE, 1)
            put(Calendars.SYNC_EVENTS, 1)
        }
        return resolver.insert(Calendars.CONTENT_URI.asLocal(LOCAL_ACCOUNT), values)?.let(ContentUris::parseId)
    }

    override fun observe(onChange: () -> Unit): Subscription {
        val main = Handler(Looper.getMainLooper())
        // A sync writes hundreds of rows, each with a notification: one load after the last.
        val load = Runnable(onChange)
        val observer = object : ContentObserver(main) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                main.removeCallbacks(load)
                main.postDelayed(load, SETTLE_MILLIS)
            }
        }
        // Refused without the permission, which `load` in the model waits for.
        runCatching { resolver.registerContentObserver(CalendarContract.CONTENT_URI, true, observer) }
        return Subscription {
            main.removeCallbacks(load)
            resolver.unregisterContentObserver(observer)
        }
    }

    // Off the main thread; [otherwise] when the permission was taken back, or the store refused.
    private suspend fun <T> read(otherwise: T, block: () -> T): T = withContext(Dispatchers.IO) {
        try {
            block()
        } catch (e: RuntimeException) {
            Log.w("kpui-calendar", "The calendar store refused", e)
            otherwise
        }
    }

    companion object {
        private const val DAY_MILLIS = 86_400_000L
        private const val SETTLE_MILLIS = 400L
        private const val NEW_LOCAL = "local"
        private const val THIS_PHONE = "This phone"
        private const val LOCAL_NAME = "On this phone"
        private const val LOCAL_ACCOUNT = "kpui"
        private const val LOCAL_COLOR = 0x2E8B57

        /** Whether the calendars may be read. */
        fun allowed(context: Context): Boolean =
            context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
    }
}

/** The lengths of events that repeat, as the store writes them (RFC 5545): `PT1H30M`, `P1D`, `P5400S`. */
internal object CalendarDuration {
    fun text(millis: Long, allDay: Boolean): String = if (allDay) "P${millis / 86_400_000L}D" else "P${millis / 1000L}S"

    /** [text] in milliseconds, or `null` when it is none. */
    fun millis(text: String?): Long? {
        val parts = Regex("""([+-]?)P(?:(\d+)W)?(?:(\d+)D)?T?(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?""").matchEntire(text?.trim().orEmpty()) ?: return null
        fun part(index: Int) = parts.groupValues[index].toLongOrNull() ?: 0L
        val seconds = ((part(2) * 7 + part(3)) * 24 + part(4)) * 3600 + part(5) * 60 + part(6)
        return seconds * if (parts.groupValues[1] == "-") -1000L else 1000L
    }
}

package dev.kpui.examples.apps.calendar

import java.security.MessageDigest
import java.util.TimeZone

/**
 * An event as Android's calendar store keeps it, in moments and in lines of iCalendar without
 * their names, for handing it to somebody else as a calendar file ([file]). It is here and not
 * beside the store so that it can be tested without one.
 *
 * @property start the moment it starts, in milliseconds; for an [allDay] one its midnight in UTC.
 * @property length how long it lasts, in milliseconds.
 * @property zone the name of the time zone its hours are in; an unknown one means UTC.
 * @property rule the rule it repeats by, `null` for one that takes place once.
 * @property dates further starts, and [without] starts that were taken out, each as the store
 *   writes them: `Europe/Vienna;20261224T090000,20261231T090000`, or without a zone.
 * @property instead for a time of a series that was changed by itself, the moment it stands for.
 * @property calledOff whether it does not take place.
 */
class StoreEvent(
    val title: String,
    val location: String,
    val notes: String,
    val start: Long,
    val length: Long,
    val allDay: Boolean,
    val zone: String,
    val rule: String? = null,
    val dates: String? = null,
    val without: String? = null,
    val instead: Long? = null,
    val calledOff: Boolean = false,
) {
    /**
     * The event as the text of a calendar file, with the times of it in [changed]: the one time
     * that starts at the minute [from] on the clock of [device], or with [EditScope.All] every
     * one. [uid] is the name another program gave it, where it has one.
     */
    fun file(uid: String?, changed: List<StoreEvent>, from: Long, scope: EditScope, device: TimeZone, now: Long): String? {
        // One made on the phone has no name; it gets one that is the same each time it is shared.
        val name = uid?.trim()?.ifEmpty { null } ?: MessageDigest.getInstance("SHA-256").digest("$title\n$start\n$location".toByteArray())
            .take(16).joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
        val events = listOf(component(name, this)) + changed.map { it.component(name, this) }
        val root = IcalComponent("VCALENDAR", listOf(IcalLine("VERSION", "2.0"), IcalLine("PRODID", "-//kpui//Calendar//EN")), events)
        return IcalItem(ICalendar.write(root), device).forOthers(null, from, scope, now)
    }

    /** A changed time of a series as an event of its own. */
    fun alone(): StoreEvent = StoreEvent(title, location, notes, start, length, allDay, zone)

    private fun component(uid: String, series: StoreEvent): IcalComponent {
        val begin = time(start)
        var event = IcalComponent("VEVENT", listOf(IcalLine("UID", uid), begin.line("DTSTART")))
        if (length > 0L) event = event.with("DTEND", time(start + length).line("DTEND"))
        event = event.withText("SUMMARY", title).withText("LOCATION", location).withText("DESCRIPTION", notes)
        if (instead != null) event = event.with("RECURRENCE-ID", series.time(instead).line("RECURRENCE-ID"))
        if (calledOff) event = event.with("STATUS", IcalLine("STATUS", "CANCELLED"))
        val lines = rule.orEmpty().lines().filter { it.isNotBlank() }.map { IcalLine("RRULE", it.trim()) } + times("RDATE", dates) + times("EXDATE", without)
        return event.copy(lines = event.lines + lines)
    }

    private fun time(millis: Long): IcalTime {
        val at = millis.floorDiv(1000L)
        if (allDay) return IcalTime(at, TimeForm.Date, UtcZone)
        val known = PlatformZone.named(zone).takeIf { '/' in zone }?.let(::PlatformZone) ?: return IcalTime(at, TimeForm.Utc, UtcZone)
        return IcalTime(known.local(at), TimeForm.Zoned, known, known.zone.id)
    }

    private fun times(name: String, text: String?): List<IcalLine> = text.orEmpty().lines().filter { it.isNotBlank() }.map { line ->
        val zone = line.substringBefore(';', "").trim()
        val values = line.substringAfter(';').trim()
        // The store writes the midnight of a whole day as a moment.
        if (allDay) IcalLine("$name;VALUE=DATE", values.split(',').joinToString(",") { it.trim().take(8) })
        else IcalLine(if (zone.isEmpty()) name else "$name;TZID=$zone", values)
    }
}

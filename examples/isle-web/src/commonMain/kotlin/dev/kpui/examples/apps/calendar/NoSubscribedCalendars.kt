package dev.kpui.examples.apps.calendar

import dev.kpui.Entity

/**
 * What the calendar names of the calendars from the web. A browser lets a page read another
 * server's file only where that server allows it, which calendars' servers do not, so nothing
 * makes one here, and the pages do not offer to add any.
 */
class SubscribedCalendars private constructor(source: CalendarSource) : CalendarSource by source {
    val any: Boolean get() = false

    fun subscribe(address: String): String = throw UnsupportedOperationException("No subscribing to $address in the browser")
    fun remind(@Suppress("UNUSED_PARAMETER") id: String, @Suppress("UNUSED_PARAMETER") leads: CalendarLeads): Boolean = false
    fun refresh(@Suppress("UNUSED_PARAMETER") age: Long) {}
}

/** What the dialog that would add one holds. */
class CalendarSubscribing internal constructor(address: String) : Entity() {
    var address: String by state(address)
    var problem: String? by state(null)
        internal set
    var busy: Boolean by state(false)
        internal set
}

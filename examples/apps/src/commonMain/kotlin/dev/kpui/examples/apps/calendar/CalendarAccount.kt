package dev.kpui.examples.apps.calendar

import dev.kpui.Div
import dev.kpui.Entity
import dev.kpui.ParentElement
import dev.kpui.Subscription
import dev.kpui.View
import dev.kpui.examples.platform.IOException

/**
 * What the calendar shows of a sync with an account, where the host has one ([CalendarView]):
 * `CalendarSync` on the JVM's desktop and on Android, which keeps the calendars in step with
 * kpui-backend. Without one they stay on this device, and the pages offer no "Sync".
 */
interface CalendarAccount {
    /** Whether an account is signed in, so that the calendars are on its server too. */
    val signedIn: Boolean

    /** The account screen, with the back arrow of the calendar's screens. */
    fun view(onBack: () -> Unit): View

    /** Calls [changed] when an account signs in or out, with whether one is signed in then. */
    fun onAccountChange(changed: (signedIn: Boolean) -> Unit): Subscription

    /** Adds what the user has to know before the sync goes on, if there is anything; [look] changes its box. */
    fun ParentElement.notice(look: Div.() -> Unit)
}

/**
 * The calendars that others publish at an address on the web, as the calendar's pages need them:
 * a school's timetable, public holidays. They only show. A host that has a folder to keep them in
 * hands them over, [SubscribedCalendars] on the JVM's desktop, on Android and in the program for
 * Linux; without them, as in a browser, the pages do not offer to add any.
 */
interface CalendarSubscriptions : CalendarSource {
    /** Whether there is any, without reading them. */
    val any: Boolean

    /**
     * Subscribes to the calendar at [address] and returns its id. Throws an [IOException] whose
     * message says in words what went wrong. One that is subscribed to already is fetched again.
     */
    suspend fun subscribe(address: String): String

    /** Reminds of the events of the calendar [id] as [leads] says, on this device; answers whether that could be kept. */
    suspend fun remind(id: String, leads: CalendarLeads): Boolean

    /** Fetches every calendar that was not fetched in the last [age] milliseconds; one that cannot be reached stays as it was. */
    suspend fun refresh(age: Long = 0L)
}

/** What the dialog that subscribes to a calendar holds: the [address], and what went wrong with it. */
class CalendarSubscribing internal constructor(address: String) : Entity() {
    var address: String by state(address)
    var problem: String? by state(null)
        internal set

    /** Whether the calendar is being fetched. */
    var busy: Boolean by state(false)
        internal set
}

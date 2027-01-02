package dev.kpui.examples.apps.calendar

import dev.kpui.Div
import dev.kpui.ParentElement
import dev.kpui.Subscription
import dev.kpui.View
import dev.kpui.backend.Backend
import dev.kpui.backend.Sync
import dev.kpui.backend.SyncStore
import dev.kpui.backend.outdatedNote
import dev.kpui.examples.apps.sync.FolderStore
import dev.kpui.examples.apps.sync.FolderSync
import dev.kpui.examples.apps.sync.ShelvesCollection
import dev.kpui.examples.apps.sync.SyncedText
import dev.kpui.examples.apps.sync.accountView
import java.util.TimeZone

/**
 * The calendars of [source] on kpui-backend (its roadmap B14): with an account signed in, they
 * and their events are the same on all its devices, and in every program that reads the server's
 * CalDAV. Without one the calendars stay on this device, as before.
 *
 * An event travels as the iCalendar text it is kept as, so nothing another program wrote is
 * lost. Which events ring like an alarm stays on each device ([CalendarRings]).
 */
class CalendarSync(
    source: StoredCalendars,
    /** The account, shared with the app's other users of the backend. */
    val backend: Backend,
    store: SyncStore,
    now: () -> Long = System::currentTimeMillis,
    listen: Boolean = true,
) : CalendarAccount {
    private val folder = FolderSync(
        source.store, backend,
        ShelvesCollection("calendars", source.store, backend, "Calendar") { TimeZone.getDefault().id.takeIf { '/' in it }?.let { mapOf("time_zone" to it) }.orEmpty() },
        // Events, and the tasks of other programs, which this app only keeps.
        "calendar_items", "calendar_id", "icalendar", IcalText, store, now, listen, FolderStore.Shelf(FolderStore.FIRST, first.name, first.color),
    )

    /** The sync itself; its status shows on the account screen. */
    val sync: Sync get() = folder.sync

    override val signedIn: Boolean get() = backend.signedIn

    /** Keeps the calendars in step from now on, while the app is on screen. */
    fun start() = sync.start()

    /** Stops listening while the app is not on screen; what was changed still goes. */
    fun pause() = sync.pause()

    override fun view(onBack: () -> Unit): View = accountView(sync, backend, onBack)

    override fun onAccountChange(changed: (signedIn: Boolean) -> Unit): Subscription = backend.onAccountChange(changed)

    override fun ParentElement.notice(look: Div.() -> Unit) = outdatedNote(sync, look)

    /** Stops syncing; the account stays signed in. */
    fun release() = folder.release()

    companion object {
        /** The calendar a device or an account starts with. */
        val first: CalendarInfo get() = StoredCalendars.first

        /** Where the calendars are kept, as the app's list of them says it: on this device, or on the account's server too. */
        fun place(backend: Backend, device: String): String = FolderSync.place(backend, device)
    }
}

/** The contract's rules for `calendar_items`. */
private object IcalText : SyncedText {
    override fun uid(text: String): String? = IcalItem(text, TimeZone.getDefault()).uid

    // The last time any part was changed.
    override fun changedAt(text: String): String = ICalendar.parse(text)?.children.orEmpty()
        .maxOfOrNull { (it.line("LAST-MODIFIED") ?: it.line("DTSTAMP"))?.value?.trim().orEmpty() }.orEmpty()

    override fun merge(base: String, local: String, remote: String): String? = IcalMerge.merge(base, local, remote)
}

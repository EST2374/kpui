package dev.kpui.examples.apps.calendar

import dev.kpui.Subscription
import dev.kpui.View
import dev.kpui.backend.Sync

/**
 * What the calendar's pages name of its sync with kpui-backend, which needs the JVM's files and
 * sockets. In the browser there is none: nothing makes one, and the pages offer no "Sync".
 */
class CalendarSync private constructor() {
    class Account internal constructor() {
        fun onAccountChange(changed: (Boolean) -> Unit): Subscription = Subscription {}
    }

    val backend = Account()
    val sync: Sync get() = throw UnsupportedOperationException("No sync in the browser")
    val signedIn: Boolean get() = false

    fun view(onBack: () -> Unit): View = throw UnsupportedOperationException("No sync in the browser")
}

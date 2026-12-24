package dev.kpui.examples.apps.contacts

import dev.kpui.ParentElement
import dev.kpui.View

/** The account that keeps the contacts on a server too, as the contacts page needs it; without one the page offers none. */
interface ContactsAccount {
    /** Whether an account is signed in, so that a change here reaches the user's other devices. */
    val signedIn: Boolean

    /** The account's screen, with the back arrow of the app's screens. */
    fun view(onBack: () -> Unit): View

    /** The screen is about to show: what it says about the phone may be out of date. */
    fun refresh() {}

    /** Adds to [place], above the contacts, what keeps them from the server until something is updated; mostly nothing. */
    fun note(place: ParentElement) {}
}

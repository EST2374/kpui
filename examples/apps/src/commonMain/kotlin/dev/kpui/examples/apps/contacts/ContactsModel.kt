package dev.kpui.examples.apps.contacts

import dev.kpui.Entity
import dev.kpui.Subscription

/**
 * The contacts an app shows, kept as state and loaded again when they change on the phone.
 * [start] it once the app may read them; until then it holds nothing.
 */
class ContactsModel(private val source: ContactSource) : Entity() {
    var contacts: List<Contact> by state(emptyList())
        private set

    /** Whether the first load has come back, to tell "none" from "not yet". */
    var loaded: Boolean by state(false)
        private set

    /** What the search field holds. */
    var query: String by state("")

    private var watching: Subscription? = null

    /** The contacts that match [query], in name order. */
    val shown: List<Contact> get() {
        val q = query
        val all = contacts
        return if (q.isBlank()) all else all.filter { it.matches(q) }
    }

    /** Loads the contacts and follows their changes; calling it again only loads again. */
    fun start() {
        if (watching == null) watching = own(source.observe { load() })
        load()
    }

    /** [number] as the phone's country writes it. */
    fun format(number: String): String = source.format(number)

    private fun load() {
        launch {
            contacts = source.contacts()
            loaded = true
        }
    }
}

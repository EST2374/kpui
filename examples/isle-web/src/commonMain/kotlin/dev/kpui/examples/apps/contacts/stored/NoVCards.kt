package dev.kpui.examples.apps.contacts.stored

import dev.kpui.examples.apps.contacts.ContactDraft

/** What the calendar's birthdays name of a contact in a file. A page has no folders to read one from, so nothing makes one. */
internal class VCard(val text: String) {
    val name: String get() = ""
    val person: ContactDraft get() = throw UnsupportedOperationException("No contacts in files in the browser")
}

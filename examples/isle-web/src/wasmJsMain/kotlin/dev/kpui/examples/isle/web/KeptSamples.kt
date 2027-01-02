// What the apps that keep things start with, put into the page's files on the first visit.
package dev.kpui.examples.isle.web

import dev.kpui.SettingsStore
import dev.kpui.Subscription
import dev.kpui.backend.Sync
import dev.kpui.examples.apps.SampleDates
import dev.kpui.examples.apps.calendar.BirthdaySource
import dev.kpui.examples.apps.calendar.CalendarSource
import dev.kpui.examples.apps.calendar.IcalItem
import dev.kpui.examples.apps.calendar.IcalTask
import dev.kpui.examples.apps.calendar.JoinedCalendars
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.calendar.StoredBirthdays
import dev.kpui.examples.apps.calendar.StoredCalendars
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.apps.contacts.ContactDraft
import dev.kpui.examples.apps.contacts.ContactSource
import dev.kpui.examples.apps.contacts.DraftNumber
import dev.kpui.examples.apps.contacts.SampleContacts
import dev.kpui.examples.apps.contacts.stored.StoredContacts
import dev.kpui.examples.apps.contacts.stored.VCard
import dev.kpui.examples.apps.notes.FolderNoteStore
import dev.kpui.examples.apps.notes.NoteStore
import dev.kpui.examples.apps.notes.SampleNotes
import dev.kpui.examples.apps.notes.Shelf
import dev.kpui.examples.apps.skins.SkinFolder
import dev.kpui.examples.apps.sync.FolderStore
import dev.kpui.examples.platform.JavaFolder
import java.io.File
import java.util.TimeZone
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

/** The notes of the page, [SampleNotes] at first; which of them are pinned goes into [settings]. */
internal fun keptNotes(settings: SettingsStore): NoteStore {
    val folder = File(KeptFiles.FOLDER, "notes")
    val store = FolderNoteStore(JavaFolder(folder))
    firstTime(folder) {
        // As old as the samples say, counted from today.
        val later = now() - SampleDates.DEC_6_2026_NOON
        for (note in SampleNotes.notes) store.write(note.copy(modified = note.modified + later))
        for (note in SampleNotes.trash) store.write(note.copy(modified = note.modified + later), Shelf.Trash)
        settings["pinned"] = SampleNotes.pinned
    }
    return store
}

/**
 * The calendars of the page, those of [MemoryCalendars.sample] around [today] at first. The
 * calendars nobody can write into, as the holidays, are not kept but made up anew each time.
 */
internal fun keptCalendars(today: Long): CalendarSource {
    val folder = File(KeptFiles.FOLDER, "calendars")
    val sample = MemoryCalendars.sample(today)
    val (own, others) = sample.infos.partition { it.writable }
    firstTime(folder) {
        val zone = TimeZone.getDefault()
        val store = FolderStore(JavaFolder(folder), ".ics") { it }
        own.forEachIndexed { index, it -> store.write(FolderStore.Shelf(it.id, it.name, it.color, index)) }
        for (event in sample.all.filter { event -> own.any { it.id == event.calendar } }) {
            val key = Sync.uuid7(now())
            val task = event.task
            val text = if (task != null) IcalTask.create(event, key, zone, now()) else IcalItem.create(event, key, zone, now())
            // A new task is open; one that is done was ticked off.
            val ticked = task?.done?.let { done -> IcalItem(text, zone).task?.tick(true, WallTime.millis(done, zone), WallTime.day(done))?.text }
            store.write(key, event.calendar, ticked ?: text)
        }
    }
    val fixed = MemoryCalendars(others, sample.all.filter { event -> others.any { it.id == event.calendar } })
    val stored = StoredCalendars(JavaFolder(folder), account = { PLACE })
    followOthers(folder, stored.store)
    return JoinedCalendars(fixed, stored)
}

/** Where the skins of [app] that have pictures are: none on the first visit. */
internal fun keptSkins(app: String) = SkinFolder(JavaFolder(File(KeptFiles.FOLDER, "skins/$app")))

/** Where the page's contacts are. */
internal val contactsFolder = File(KeptFiles.FOLDER, "contacts")

/** The birthdays of the page's contacts, for its calendar. */
internal object KeptBirthdays : BirthdaySource by StoredBirthdays(JavaFolder(contactsFolder)) {
    // Of what the contacts in this page change the calendar hears when it is opened again.
    override fun observe(onChange: () -> Unit): Subscription = KeptFiles.onOthers(contactsFolder, onChange)
}

/** The contacts of the page, which the phone app and the contacts app share. */
internal val pageContacts: ContactSource by lazy { keptContacts() }

/** The contacts in [contactsFolder], [SampleContacts] at first. */
internal fun keptContacts(): ContactSource {
    firstTime(contactsFolder) {
        val store = FolderStore(JavaFolder(contactsFolder), ".vcf") { it }
        store.write(StoredContacts.first)
        for (person in SampleContacts.defaults) {
            val key = Sync.uuid7(now())
            val draft = ContactDraft(name = person.name, numbers = person.numbers.map { DraftNumber(it.number, it.label) }, starred = person.starred)
            store.write(key, StoredContacts.first.key, VCard.create(draft, key, now()))
        }
    }
    return StoredContacts(JavaFolder(contactsFolder), place = { PLACE }).also { followOthers(contactsFolder, it.store) }
}

// What the apps call the place where the page's things are.
private const val PLACE = "This browser"

// The store reads its files once; what another page of the site writes into them it has to be told.
private fun followOthers(folder: File, store: FolderStore<*>) {
    val scope = MainScope()
    KeptFiles.onOthers(folder) { scope.launch { store.loadAgain() } }
}

// A file says that the samples were there: who deletes them all does not want them back.
private fun firstTime(folder: File, fill: () -> Unit) {
    val mark = File(folder, ".samples")
    if (mark.exists()) return
    folder.mkdirs()
    fill()
    mark.writeText("The samples were put here on the first visit.\n")
}

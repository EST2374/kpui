// What the apps that keep things start with, put into the page's files on the first visit.
package dev.kpui.examples.isle.web

import dev.kpui.SettingsStore
import dev.kpui.backend.Sync
import dev.kpui.examples.apps.SampleDates
import dev.kpui.examples.apps.calendar.CalendarSource
import dev.kpui.examples.apps.calendar.IcalItem
import dev.kpui.examples.apps.calendar.IcalTask
import dev.kpui.examples.apps.calendar.JoinedCalendars
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.calendar.StoredCalendars
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.apps.notes.FolderNoteStore
import dev.kpui.examples.apps.notes.NoteStore
import dev.kpui.examples.apps.notes.SampleNotes
import dev.kpui.examples.apps.notes.Shelf
import dev.kpui.examples.apps.sync.FolderStore
import java.io.File
import java.util.TimeZone

/** The notes of the page, [SampleNotes] at first; which of them are pinned goes into [settings]. */
internal fun keptNotes(settings: SettingsStore): NoteStore {
    val folder = File(KeptFiles.FOLDER, "notes")
    val store = FolderNoteStore(folder)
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
        val store = FolderStore(folder, ".ics") { it }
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
    return JoinedCalendars(fixed, StoredCalendars(folder, account = { "This browser" }))
}

// A file says that the samples were there: who deletes them all does not want them back.
private fun firstTime(folder: File, fill: () -> Unit) {
    val mark = File(folder, ".samples")
    if (mark.exists()) return
    folder.mkdirs()
    fill()
    mark.writeText("The samples were put here on the first visit.\n")
}

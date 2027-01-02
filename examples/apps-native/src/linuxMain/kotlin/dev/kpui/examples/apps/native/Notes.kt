package dev.kpui.examples.apps.native

import dev.kpui.Kpui
import dev.kpui.examples.apps.ClockDates
import dev.kpui.examples.apps.notes.FolderNoteStore
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesPlatform
import dev.kpui.examples.apps.notes.NotesView
import dev.kpui.examples.apps.notes.notesSkins
import dev.kpui.examples.platform.PosixFolder
import dev.kpui.native.application

/**
 * The notes app. Without arguments it shows made-up notes and keeps nothing; `--folder=` names a
 * folder of Markdown files, which the JVM's desktop app can have open under the same argument. Its
 * pins, colours and skins are kept with the JVM app's.
 */
fun notes(args: Array<String>) {
    prepare()
    val folder = argument(args, "folder")
    val store = folder?.let { FolderNoteStore(PosixFolder(it)) }
    val model = if (store != null) NotesModel(store, Kpui.settings("notes"), ClockDates(), LinuxNotes)
    else NotesModel(platform = LinuxNotes)
    val skins = notesSkins(Kpui.settings("notes"), skinFolder("notes"))
    // No way to hand a file on yet: the text of a skin that is made here can be copied.
    skins.hand = null
    application {
        window(title = "Notes", width = 420, height = 780) { NotesView(model, skins = skins) }.onClosed = {
            skins.release()
            // The note being written is saved by it, and is on the disk before the program ends.
            model.release()
            store?.flush()
        }
        model.start()
    }
}

private object LinuxNotes : NotesPlatform {
    override fun openLink(url: String) {
        openAddress(url)
    }
}

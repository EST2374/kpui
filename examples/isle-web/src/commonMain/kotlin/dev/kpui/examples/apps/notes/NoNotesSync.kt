package dev.kpui.examples.apps.notes

import dev.kpui.View
import dev.kpui.backend.Sync

/** As the calendar's: the notes' sync needs the JVM, and in the browser nothing makes one. */
class NotesSync private constructor() {
    val sync: Sync get() = throw UnsupportedOperationException("No sync in the browser")

    fun view(onBack: () -> Unit): View = throw UnsupportedOperationException("No sync in the browser")
}

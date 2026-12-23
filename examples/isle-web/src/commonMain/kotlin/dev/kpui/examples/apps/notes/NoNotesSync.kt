package dev.kpui.examples.apps.notes

import dev.kpui.View

/** As the calendar's: the notes' sync needs the JVM, and in the browser nothing makes one. */
class NotesSync private constructor() {
    fun view(onBack: () -> Unit): View = throw UnsupportedOperationException("No sync in the browser")
}

package dev.kpui.examples.apps.chat

import dev.kpui.examples.apps.Dates
import java.io.OutputStream

/** Stands in for the chats as a file, which are written with the backend client's JSON: the page keeps no files and never offers it. */
internal class ChatExport(@Suppress("UNUSED_PARAMETER") me: Person, @Suppress("UNUSED_PARAMETER") dates: Dates) {
    @Suppress("UNUSED_PARAMETER")
    suspend fun write(backend: ChatBackend, out: OutputStream, progress: (done: Int, of: Int) -> Unit) {}

    companion object {
        fun archiveName(@Suppress("UNUSED_PARAMETER") dates: Dates): String = "chats.zip"
    }
}

package dev.kpui.backend

import dev.kpui.Div
import dev.kpui.ParentElement
import dev.kpui.Window
import java.io.OutputStream

/** What the pages name of the sync with kpui-backend, which needs the JVM's sockets: nothing makes one in the browser. */
class Sync private constructor()

/** Where a file can be kept: nowhere on a page, so nothing here is one. */
interface SavePlace {
    suspend fun save(window: Window, name: String, write: suspend (OutputStream) -> Unit): Boolean
}

fun ParentElement.outdatedNote(@Suppress("UNUSED_PARAMETER") sync: Sync, @Suppress("UNUSED_PARAMETER") look: Div.() -> Unit = {}) {}

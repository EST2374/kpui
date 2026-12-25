package dev.kpui.backend

import dev.kpui.Div
import dev.kpui.ParentElement

/** What the pages name of the sync with kpui-backend, which needs the JVM's sockets: nothing makes one in the browser. */
class Sync private constructor()

fun ParentElement.outdatedNote(@Suppress("UNUSED_PARAMETER") sync: Sync, @Suppress("UNUSED_PARAMETER") look: Div.() -> Unit = {}) {}

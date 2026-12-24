package dev.kpui.examples.apps.notes

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

// On the JVM `Dispatchers.IO` is a member; here it is the extension of kotlinx/coroutines/Io.kt,
// which a file would have to import.
internal val Dispatchers.IO: CoroutineDispatcher get() = Dispatchers.Default

internal typealias Thread = java.util.concurrent.Thread

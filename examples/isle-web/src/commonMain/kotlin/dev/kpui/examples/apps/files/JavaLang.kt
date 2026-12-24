package dev.kpui.examples.apps.files

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

// On the JVM `Dispatchers.IO` is a member; here it is the extension of kotlinx/coroutines/Io.kt,
// which a file would have to import.
internal val Dispatchers.IO: CoroutineDispatcher get() = Dispatchers.Default

// The JVM brings java.lang into every file; in the browser the package says where its System is.
internal typealias System = java.lang.System

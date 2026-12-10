package dev.kpui

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/** A page runs Kotlin on one thread (workers have heaps of their own), so one token is enough. */
private object PageThread

internal actual fun currentThread(): Any = PageThread

// The browser has an event loop of its own, and kotlinx.coroutines runs Dispatchers.Main on it.
internal actual fun platformUiDispatcher(): CoroutineDispatcher? = Dispatchers.Main

// One thread: nobody to wait for.
internal actual class ThreadLock actual constructor() {
    actual fun lock() {}
    actual fun unlock() {}
}

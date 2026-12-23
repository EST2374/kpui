package dev.kpui

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.locks.ReentrantLock

internal actual fun currentThread(): Any = Thread.currentThread()

// kotlinx-coroutines-swing makes this the AWT event thread, where the desktop host draws.
internal actual fun platformUiDispatcher(): CoroutineDispatcher? = Dispatchers.Main

internal actual suspend fun <T> onReadThread(read: () -> T): T = withContext(Dispatchers.IO) { read() }

internal actual class ThreadLock actual constructor() {
    private val lock = ReentrantLock()
    actual fun lock() = lock.lock()
    actual fun unlock() = lock.unlock()
}

internal actual fun restThread(millis: Long): Boolean {
    Thread.sleep(millis)
    return true
}

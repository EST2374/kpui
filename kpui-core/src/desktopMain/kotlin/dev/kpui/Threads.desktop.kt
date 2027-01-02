package dev.kpui

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.locks.LockSupport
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

internal actual fun othersAtWork(): Boolean {
    var group = Thread.currentThread().threadGroup ?: return false
    while (true) group = group.parent ?: break
    val threads = arrayOfNulls<Thread>(group.activeCount() + 16)
    group.enumerate(threads)
    // The workers of Dispatchers.Default and IO; one that has nothing to do is parked.
    return threads.any {
        it != null && it !== Thread.currentThread() && it.name.startsWith("DefaultDispatcher-worker") &&
            (it.state == Thread.State.RUNNABLE || it.state == Thread.State.BLOCKED || waitsForALock(it))
    }
}

// A thread at a ThreadLock is parked like one that has nothing to do, and stays so after the lock is
// free until the system lets it run. It may be handing a coroutine back, which takes that lock.
private fun waitsForALock(thread: Thread): Boolean =
    LockSupport.getBlocker(thread)?.javaClass?.name?.startsWith(ReentrantLock::class.java.name) == true

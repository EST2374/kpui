package dev.kpui

import kotlin.native.concurrent.ThreadLocal
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/** One instance per thread, which is all [currentThread] needs: something to compare by identity. */
@ThreadLocal
private object ThreadToken

internal actual fun currentThread(): Any = ThreadToken

// There is no Dispatchers.Main on the native desktop; the host's event loop sets Kpui.uiDispatcher.
internal actual fun platformUiDispatcher(): CoroutineDispatcher? = null

// A file read blocks its worker for the length of the read; Default's pool takes that.
internal actual suspend fun <T> onReadThread(read: () -> T): T = withContext(Dispatchers.Default) { read() }

// atomicfu's lock, which kotlinx.coroutines brings along on Kotlin/Native: it parks a waiting
// thread, and the thread that holds it may take it again.
internal actual class ThreadLock actual constructor() {
    private val lock = SynchronizedObject()
    actual fun lock() = lock.lock()
    actual fun unlock() = lock.unlock()
}

internal actual fun restThread(millis: Long): Boolean {
    runBlocking { delay(millis) }
    return true
}

// Kotlin/Native does not tell what another thread does.
internal actual fun othersAtWork(): Boolean = false

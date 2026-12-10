package dev.kpui

import kotlin.native.concurrent.ThreadLocal
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.coroutines.CoroutineDispatcher

/** One instance per thread, which is all [currentThread] needs: something to compare by identity. */
@ThreadLocal
private object ThreadToken

internal actual fun currentThread(): Any = ThreadToken

// There is no Dispatchers.Main on the native desktop; the host's event loop sets Kpui.uiDispatcher.
internal actual fun platformUiDispatcher(): CoroutineDispatcher? = null

// atomicfu's lock, which kotlinx.coroutines brings along on Kotlin/Native: it parks a waiting
// thread, and the thread that holds it may take it again.
internal actual class ThreadLock actual constructor() {
    private val lock = SynchronizedObject()
    actual fun lock() = lock.lock()
    actual fun unlock() = lock.unlock()
}

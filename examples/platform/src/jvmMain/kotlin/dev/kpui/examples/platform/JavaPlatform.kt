package dev.kpui.examples.platform

import java.util.TimeZone
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher

actual typealias IOException = java.io.IOException

actual class WorkQueue actual constructor(name: String) {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, name).apply { isDaemon = true } }

    actual val dispatcher: CoroutineDispatcher = worker.asCoroutineDispatcher()

    actual fun execute(task: () -> Unit) = worker.execute(task)

    actual fun flush() {
        // Not for ever: this is called as the program ends, and a disk may hang.
        worker.submit {}.get(10, TimeUnit.SECONDS)
    }
}

actual class Lock {
    private val lock = java.util.concurrent.locks.ReentrantLock()

    actual fun lock() = lock.lock()

    actual fun unlock() = lock.unlock()
}

actual val waitingDispatcher: CoroutineDispatcher get() = Dispatchers.IO

actual val systemLanguage: String get() = java.util.Locale.getDefault().language

actual val systemCountry: String get() = java.util.Locale.getDefault().country

actual fun sha1(bytes: ByteArray): ByteArray = java.security.MessageDigest.getInstance("SHA-1").digest(bytes)

actual val systemClock: WallClock = object : WallClock {
    override fun now(): Long = System.currentTimeMillis()

    override fun offset(millis: Long): Long = TimeZone.getDefault().getOffset(millis).toLong()

    // The language's way of writing the time; Android's own switch for it needs a Context.
    override val twelveHours: Boolean
        get() = (java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT) as? java.text.SimpleDateFormat)?.toPattern()?.contains('a') == true
}

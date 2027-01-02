package dev.kpui.examples.platform

import kotlin.coroutines.EmptyCoroutineContext
import kotlin.time.Clock
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString.Companion.toByteString
import platform.posix.LC_TIME
import platform.posix.getenv
import platform.posix.localtime_r
import platform.posix.setlocale
import platform.posix.strftime
import platform.posix.time_tVar
import platform.posix.tm
import platform.posix.tzset

actual open class IOException actual constructor(message: String?, cause: Throwable?) : Exception(message, cause) {
    actual constructor(message: String?) : this(message, null)
}

@OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
actual class WorkQueue actual constructor(name: String) {
    actual val dispatcher: CoroutineDispatcher = newSingleThreadContext(name)

    actual fun execute(task: () -> Unit) = dispatcher.dispatch(EmptyCoroutineContext, Runnable {
        // Said as Java's threads say it. Left to the thread here, it would end the program.
        try {
            task()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    })

    actual fun flush() {
        // Not for ever: this is called as the program ends, and a disk may hang.
        runBlocking { withTimeoutOrNull(10_000) { withContext(dispatcher) {} } }
    }
}

actual class Lock {
    private val lock = SynchronizedObject()

    actual fun lock() = lock.lock()

    actual fun unlock() = lock.unlock()
}

actual val waitingDispatcher: CoroutineDispatcher get() = Dispatchers.IO

actual val systemLanguage: String by lazy {
    // As gettext reads it; "C" and "POSIX" are no language.
    val locale = listOf("LC_ALL", "LC_MESSAGES", "LANG").firstNotNullOfOrNull { name -> getenv(name)?.toKString()?.takeIf { it.isNotEmpty() } }
    languageOf(locale)
}

internal fun languageOf(locale: String?): String =
    locale.orEmpty().takeWhile { it in 'a'..'z' || it in 'A'..'Z' }.lowercase().takeIf { it.length in 2..3 } ?: "en"

actual val systemCountry: String by lazy {
    // LC_ADDRESS is the C library's own word for where the user lives; most systems say it with LANG alone.
    countryOf(listOf("LC_ALL", "LC_ADDRESS", "LANG").firstNotNullOfOrNull { name -> getenv(name)?.toKString()?.takeIf { it.isNotEmpty() } })
}

/** The country in a locale's name: "AT" in `de_AT.UTF-8@euro`, nothing in `C` and in `de`. */
internal fun countryOf(locale: String?): String =
    locale.orEmpty().substringBefore('.').substringBefore('@').substringAfter('_', "").uppercase().takeIf { it.length == 2 && it.all { c -> c in 'A'..'Z' } }.orEmpty()

actual fun sha1(bytes: ByteArray): ByteArray = bytes.toByteString().sha1().toByteArray()

actual fun sha256(bytes: ByteArray): ByteArray = bytes.toByteString().sha256().toByteArray()

// "MemAvailable" is the kernel's own estimate of what a program can take without others being swapped out.
actual fun memoryLeft(): Long? = try {
    availableIn(PosixFolder("/proc").read("meminfo").decodeToString())
} catch (_: IOException) {
    null
}

/** The bytes `/proc/meminfo` counts as available, or `null` where its text does not say. */
internal fun availableIn(meminfo: String): Long? =
    meminfo.lineSequence().firstOrNull { it.startsWith("MemAvailable:") }
        ?.substringAfter(':')?.trim()?.substringBefore(' ')?.toLongOrNull()?.let { it * 1024 }

actual val systemClock: WallClock = object : WallClock {
    override fun now(): Long = Clock.System.now().toEpochMilliseconds()

    override fun offset(millis: Long): Long = memScoped {
        // localtime_r need not look whether the zone was changed since the program started.
        tzset()
        val at = alloc<time_tVar> { value = millis.floorDiv(1000L) }
        val local = alloc<tm>()
        if (localtime_r(at.ptr, local.ptr) == null) 0L else local.tm_gmtoff * 1000L
    }

    override val twelveHours: Boolean by lazy {
        // A program starts in the "C" locale, whatever the user's is.
        setlocale(LC_TIME, "")
        memScoped {
            val evening = alloc<tm> { tm_hour = 19 }
            val text = allocArray<ByteVar>(64)
            strftime(text, 64.convert(), "%X", evening.ptr)
            "19" !in text.toKString()
        }
    }
}

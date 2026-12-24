package dev.kpui.examples.apps.logs

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

// What the JVM brings into every file, for the log viewer.

internal val Dispatchers.IO: CoroutineDispatcher get() = Dispatchers.Default

/** A page has one thread, so nothing has to wait for another. */
internal inline fun <T> synchronized(@Suppress("UNUSED_PARAMETER") lock: Any, block: () -> T): T = block()

internal enum class Charsets { UTF_8, ISO_8859_1 }

/** The text of [length] of [bytes] from [offset] on; what is no UTF-8 becomes the replacement character. */
internal fun String(bytes: ByteArray, offset: Int, length: Int, charset: Charsets): String = when (charset) {
    Charsets.UTF_8 -> bytes.decodeToString(offset, offset + length)
    Charsets.ISO_8859_1 -> CharArray(length) { (bytes[offset + it].toInt() and 0xff).toChar() }.concatToString()
}

/** The memory a page may take: a browser does not say, so this is what every one gives. */
internal class Runtime private constructor() {
    fun maxMemory(): Long = 1L shl 30
    fun totalMemory(): Long = 0
    fun freeMemory(): Long = 0

    companion object {
        private val one = Runtime()
        fun getRuntime(): Runtime = one
    }
}

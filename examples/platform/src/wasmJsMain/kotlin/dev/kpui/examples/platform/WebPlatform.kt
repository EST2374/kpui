@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package dev.kpui.examples.platform

import kotlin.time.Clock
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import okio.ByteString.Companion.toByteString

actual open class IOException actual constructor(message: String?, cause: Throwable?) : Exception(message, cause) {
    actual constructor(message: String?) : this(message, null)
}

/** Does the work before it returns. */
actual class WorkQueue actual constructor(name: String) {
    actual val dispatcher: CoroutineDispatcher get() = Dispatchers.Default

    actual fun execute(task: () -> Unit) = task()

    actual fun flush() {}
}

/** A page has one thread. */
actual class Lock {
    actual fun lock() {}

    actual fun unlock() {}
}

actual val waitingDispatcher: CoroutineDispatcher get() = Dispatchers.Default

actual suspend fun postJson(address: String, json: String, agent: String): Int = throw IOException("No requests here yet: $address")

actual val systemClock: WallClock = object : WallClock {
    override fun now(): Long = Clock.System.now().toEpochMilliseconds()

    // JavaScript counts the minutes to UTC, not from it.
    override fun offset(millis: Long): Long = -(minutesToUtc(millis.toDouble()) * 60_000).toLong()

    override val twelveHours: Boolean by lazy { readsTwelveHours() }
}

private fun minutesToUtc(millis: Double): Double = js("new Date(millis).getTimezoneOffset()")

private fun readsTwelveHours(): Boolean = js("new Intl.DateTimeFormat(undefined, { hour: 'numeric' }).resolvedOptions().hour12 === true")

private fun browserLanguage(): String = js("navigator.language || ''")

actual val systemLanguage: String get() = browserLanguage().substringBefore('-').lowercase().ifEmpty { "en" }

// "de-AT", and "zh-Hant-TW" with how it is written in between.
actual val systemCountry: String get() = browserLanguage().split('-').drop(1).firstOrNull { it.length == 2 }?.uppercase().orEmpty()

actual fun sha1(bytes: ByteArray): ByteArray = bytes.toByteString().sha1().toByteArray()

actual fun sha256(bytes: ByteArray): ByteArray = bytes.toByteString().sha256().toByteArray()

// A browser does not say what a page may take.
actual fun memoryLeft(): Long? = null

actual fun latin1(bytes: ByteArray, from: Int, length: Int): String =
    CharArray(length) { (bytes[from + it].toInt() and 0xFF).toChar() }.concatToString()

// The browser's TextDecoder, which knows the encodings of the web by the names pages give them.
actual fun textIn(bytes: ByteArray, charset: String): String? {
    val decoder = jsDecoder(charset) ?: return null
    val array = jsBytes(bytes.size)
    for (i in bytes.indices) jsPut(array, i, bytes[i].toInt() and 0xFF)
    return jsDecode(decoder, array)
}

private fun jsDecoder(label: String): JsAny? = js("(() => { try { return new TextDecoder(label); } catch (e) { return null; } })()")

private fun jsBytes(length: Int): JsAny = js("new Uint8Array(length)")

private fun jsPut(array: JsAny, index: Int, value: Int) {
    js("array[index] = value")
}

private fun jsDecode(decoder: JsAny, bytes: JsAny): String = js("decoder.decode(bytes)")

internal actual suspend fun get(address: String, agent: String, headers: Map<String, String>, wait: Duration, most: Int): HttpAnswer =
    throw IOException("A page asks through its browser: $address")

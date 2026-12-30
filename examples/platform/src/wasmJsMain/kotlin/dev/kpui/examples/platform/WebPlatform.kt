@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package dev.kpui.examples.platform

import kotlin.time.Clock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

actual open class IOException actual constructor(message: String?, cause: Throwable?) : Exception(message, cause) {
    actual constructor(message: String?) : this(message, null)
}

/** Does the work before it returns. */
actual class WorkQueue actual constructor(name: String) {
    actual val dispatcher: CoroutineDispatcher get() = Dispatchers.Default

    actual fun execute(task: () -> Unit) = task()

    actual fun flush() {}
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

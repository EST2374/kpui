package dev.kpui.examples.apps.maps

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.util.Formatter
import java.util.Locale
import java.util.RecentMap

// What the JVM brings into every file, for the maps app.

internal typealias System = java.lang.System
internal typealias Math = java.lang.Math
internal typealias Integer = java.lang.Integer
internal typealias Character = java.lang.Character

internal val Dispatchers.IO: CoroutineDispatcher get() = Dispatchers.Default

/** A page has one thread, so nothing has to be shown to another. */
internal annotation class Volatile

/** Nor has anything to wait for one. */
internal inline fun <T> synchronized(@Suppress("UNUSED_PARAMETER") lock: Any, block: () -> T): T = block()

internal enum class Charsets { UTF_8 }

internal fun String.toByteArray(@Suppress("UNUSED_PARAMETER") charset: Charsets): ByteArray = encodeToByteArray()
internal fun ByteArray.toString(@Suppress("UNUSED_PARAMETER") charset: Charsets): String = decodeToString()
internal fun String(bytes: ByteArray, @Suppress("UNUSED_PARAMETER") charset: Charsets): String = bytes.decodeToString()
internal fun String(bytes: ByteArray, offset: Int, length: Int, @Suppress("UNUSED_PARAMETER") charset: Charsets): String =
    bytes.decodeToString(offset, offset + length)
internal fun String(chars: CharArray): String = chars.concatToString()

internal fun String.lowercase(@Suppress("UNUSED_PARAMETER") locale: Locale): String = lowercase()
internal fun String.format(@Suppress("UNUSED_PARAMETER") locale: Locale, vararg values: Any?): String = Formatter.format(this, *values)
internal fun String.Companion.format(@Suppress("UNUSED_PARAMETER") locale: Locale, pattern: String, vararg values: Any?): String =
    Formatter.format(pattern, *values)

/** Java's map in the order of use; there is no other with these three. */
internal fun <K, V> LinkedHashMap(@Suppress("UNUSED_PARAMETER") size: Int, @Suppress("UNUSED_PARAMETER") load: Float, byUse: Boolean): MutableMap<K, V> {
    require(byUse) { "LinkedHashMap() keeps the order of writing" }
    return RecentMap()
}

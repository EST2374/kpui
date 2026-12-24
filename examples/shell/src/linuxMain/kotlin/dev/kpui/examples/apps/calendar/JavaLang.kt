package dev.kpui.examples.apps.calendar

import kotlin.time.Clock

// What the JVM brings into every file, for the calendar's code (see build.gradle.kts).

internal object System {
    fun currentTimeMillis(): Long = Clock.System.now().toEpochMilliseconds()
}

internal object Math {
    fun abs(value: Int): Int = if (value < 0) -value else value
}

internal enum class Charsets { ISO_8859_1 }

/** The text of [bytes] with a character for each byte: how old programs wrote calendar files. */
internal fun String(bytes: ByteArray, @Suppress("UNUSED_PARAMETER") charset: Charsets): String =
    CharArray(bytes.size) { (bytes[it].toInt() and 0xff).toChar() }.concatToString()

/** The character at [index], both halves of it where it is made of two. */
internal fun String.codePointAt(index: Int): Int {
    val high = this[index]
    val low = getOrNull(index + 1)
    return if (low == null || !high.isHighSurrogate() || !low.isLowSurrogate()) high.code
    else 0x10000 + ((high.code - 0xD800) shl 10) + (low.code - 0xDC00)
}

internal fun StringBuilder.appendCodePoint(point: Int) {
    if (point < 0x10000) append(point.toChar())
    else append((0xD800 + ((point - 0x10000) shr 10)).toChar()).append((0xDC00 + ((point - 0x10000) and 0x3FF)).toChar())
}

internal object Character {
    fun charCount(point: Int): Int = if (point < 0x10000) 1 else 2
}

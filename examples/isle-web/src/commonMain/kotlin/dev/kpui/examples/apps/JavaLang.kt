package dev.kpui.examples.apps

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

// On the JVM `Dispatchers.IO` is a member; here it is the extension of kotlinx/coroutines/Io.kt,
// which a file would have to import.
internal val Dispatchers.IO: CoroutineDispatcher get() = Dispatchers.Default

// The JVM's `Charsets` and `String.toByteArray(Charset)`, for the one charset the apps name.
internal object Charsets {
    val UTF_8: String = "UTF-8"
}

internal fun String.toByteArray(charset: String): ByteArray {
    require(charset == Charsets.UTF_8) { "Only UTF-8, not $charset" }
    return encodeToByteArray()
}

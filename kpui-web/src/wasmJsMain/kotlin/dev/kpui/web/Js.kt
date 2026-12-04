package dev.kpui.web

import kotlin.js.Promise

// Small pieces of JavaScript that Kotlin/Wasm reaches by name. Each crossing costs a call, so
// what is read in bulk (the pixels of a canvas) is copied by the browser into one typed array
// and read from there.

internal fun jsLength(array: JsAny): Int = js("array.length")

internal fun jsByte(array: JsAny, index: Int): Int = js("array[index]")

/** The bytes of a `Uint8Array`. */
internal fun JsAny.toByteArray(): ByteArray = ByteArray(jsLength(this)) { jsByte(this, it).toByte() }

internal fun jsInt(array: JsAny, index: Int): Int = js("array[index]")

/** A new `Uint8Array` with [size] bytes. */
internal fun jsBytes(size: Int): JsAny = js("new Uint8Array(size)")

internal fun jsSetByte(array: JsAny, index: Int, value: Int) { js("array[index] = value") }

/** The bytes of [array] as a `Uint8Array`, copied one at a time: for small files only. */
internal fun ByteArray.toUint8Array(): JsAny {
    val out = jsBytes(size)
    for (i in indices) jsSetByte(out, i, this[i].toInt())
    return out
}

/** Fetches [url] and answers with its bytes as an `ArrayBuffer`; rejects on an HTTP error. */
internal fun jsFetchBytes(url: String): Promise<JsAny> = js(
    """fetch(url).then(r => { if (!r.ok) throw new Error(url + ': ' + r.status); return r.arrayBuffer(); })""",
)

/** A copy of a typed array, which stays valid when the memory it was a view of grows. */
internal fun jsCopy(array: JsAny): JsAny = js("array.slice()")

/**
 * The font table [table] as big-endian numbers: what [Face.referenceTable] returns. That is a view
 * of HarfBuzz's memory, which a later call can move: read it at once, or keep a [jsCopy].
 */
internal class Table(private val bytes: JsAny?) {
    val size: Int = if (bytes == null) 0 else jsLength(bytes)

    fun u16(offset: Int): Int =
        if (offset + 2 > size) 0 else (jsByte(bytes!!, offset) shl 8) or jsByte(bytes, offset + 1)

    fun s16(offset: Int): Int = u16(offset).toShort().toInt()

    fun u8(offset: Int): Int = if (offset + 1 > size) 0 else jsByte(bytes!!, offset)

    fun s8(offset: Int): Int = u8(offset).toByte().toInt()

    fun u32(offset: Int): Int = (u16(offset) shl 16) or u16(offset + 2)
}

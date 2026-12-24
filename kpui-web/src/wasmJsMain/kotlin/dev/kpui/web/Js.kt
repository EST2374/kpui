@file:OptIn(UnsafeWasmMemoryApi::class)

package dev.kpui.web

import kotlin.js.Promise
import kotlin.wasm.unsafe.UnsafeWasmMemoryApi
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator

// Small pieces of JavaScript that Kotlin/Wasm reaches by name. Each crossing costs a call, so
// what is read in bulk (the pixels of a canvas) is copied by the browser into one typed array
// and read from there.

internal fun jsLength(array: JsAny): Int = js("array.length")

internal fun jsByte(array: JsAny, index: Int): Int = js("array[index]")

/** The bytes of a `Uint8Array`, in pieces through linear memory, which never shrinks again. */
internal fun JsAny.toByteArray(): ByteArray {
    val out = ByteArray(jsLength(this))
    withScopedMemoryAllocator { allocator ->
        val at = allocator.allocate(minOf(out.size, PIECE))
        for (start in out.indices step PIECE) {
            val size = minOf(PIECE, out.size - start)
            jsPieceToMemory(wasmMemory, this, start, at.address.toInt(), size)
            var p = at
            for (i in start until start + size) {
                out[i] = p.loadByte()
                p += 1
            }
        }
    }
    return out
}

internal fun jsInt(array: JsAny, index: Int): Int = js("array[index]")

/** A new `Uint8Array` with [size] bytes. */
internal fun jsBytes(size: Int): JsAny = js("new Uint8Array(size)")

/** These bytes as a `Uint8Array`, in pieces through linear memory. */
internal fun ByteArray.toUint8Array(): JsAny {
    val out = jsBytes(size)
    withScopedMemoryAllocator { allocator ->
        val at = allocator.allocate(minOf(size, PIECE))
        for (start in indices step PIECE) {
            val length = minOf(PIECE, size - start)
            copyInto(at, this, start, length)
            jsPieceFromMemory(wasmMemory, out, start, at.address.toInt(), length)
        }
    }
    return out
}

private const val PIECE = 1 shl 16

private fun jsPieceToMemory(memory: JsAny, array: JsAny, start: Int, address: Int, size: Int) {
    js("new Uint8Array(memory.buffer, address, size).set(array.subarray(start, start + size))")
}

private fun jsPieceFromMemory(memory: JsAny, array: JsAny, start: Int, address: Int, size: Int) {
    js("array.set(new Uint8Array(memory.buffer, address, size), start)")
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

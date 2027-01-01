package dev.kpui.examples.messenger.web

import kotlin.wasm.unsafe.UnsafeWasmMemoryApi
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator

// Bytes between Kotlin and the browser. Each crossing costs a call, so they go in pieces through
// linear memory, which never shrinks again and so is not asked for all of a large file at once.

/** The bytes of a `Uint8Array`. */
@OptIn(UnsafeWasmMemoryApi::class)
internal fun bytesIn(array: JsAny): ByteArray {
    val out = ByteArray(lengthOf(array))
    withScopedMemoryAllocator { allocator ->
        val at = allocator.allocate(minOf(out.size, PIECE))
        for (start in out.indices step PIECE) {
            val size = minOf(PIECE, out.size - start)
            pieceToMemory(wasmMemory, array, start, at.address.toInt(), size)
            for (i in 0 until size) out[start + i] = (at + i).loadByte()
        }
    }
    return out
}

/** [bytes] as a `Uint8Array`. */
@OptIn(UnsafeWasmMemoryApi::class)
internal fun arrayOf(bytes: ByteArray): JsAny {
    val out = newArray(bytes.size)
    withScopedMemoryAllocator { allocator ->
        val at = allocator.allocate(minOf(bytes.size, PIECE))
        for (start in bytes.indices step PIECE) {
            val size = minOf(PIECE, bytes.size - start)
            for (i in 0 until size) (at + i).storeByte(bytes[start + i])
            pieceFromMemory(wasmMemory, out, start, at.address.toInt(), size)
        }
    }
    return out
}

private const val PIECE = 1 shl 16

private fun lengthOf(array: JsAny): Int = js("array.length")

private fun newArray(size: Int): JsAny = js("new Uint8Array(size)")

private fun pieceToMemory(memory: JsAny, array: JsAny, start: Int, address: Int, size: Int) {
    js("new Uint8Array(memory.buffer, address, size).set(array.subarray(start, start + size))")
}

private fun pieceFromMemory(memory: JsAny, array: JsAny, start: Int, address: Int, size: Int) {
    js("array.set(new Uint8Array(memory.buffer, address, size), start)")
}

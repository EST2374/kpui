package dev.kpui.examples.platform

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
import kotlinx.cinterop.ptr
import kotlinx.cinterop.set
import kotlinx.cinterop.toLong
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.iconv.iconv
import platform.iconv.iconv_close
import platform.iconv.iconv_open
import platform.posix.EILSEQ
import platform.posix.EINVAL
import platform.posix.errno
import platform.posix.size_t
import platform.posix.size_tVar

actual fun latin1(bytes: ByteArray, from: Int, length: Int): String =
    CharArray(length) { (bytes[from + it].toInt() and 0xFF).toChar() }.concatToString()

// The C library's iconv, into UTF-8, which Kotlin reads.
actual fun textIn(bytes: ByteArray, charset: String): String? {
    val converter = iconv_open("UTF-8", charset)
    // (iconv_t) -1: no encoding of that name.
    if (converter.toLong() == -1L) return null
    try {
        if (bytes.isEmpty()) return ""
        // A byte becomes three at most: a character of an encoding with one byte each, or the replacement character.
        val out = ByteArray(bytes.size * 3 + 8)
        var written = 0
        memScoped {
            bytes.usePinned { from ->
                out.usePinned { to ->
                    val source = alloc<CPointerVar<ByteVar>>().apply { value = from.addressOf(0) }
                    val sourceLeft = alloc<size_tVar>().apply { value = bytes.size.convert() }
                    val target = alloc<CPointerVar<ByteVar>>().apply { value = to.addressOf(0) }
                    val targetLeft = alloc<size_tVar>().apply { value = out.size.convert() }
                    while (sourceLeft.value > 0u) {
                        if (iconv(converter, source.ptr, sourceLeft.ptr, target.ptr, targetLeft.ptr) != NO_TEXT) continue
                        // No text in this encoding (EILSEQ), or cut off in a character at the end (EINVAL).
                        if ((errno != EILSEQ && errno != EINVAL) || targetLeft.value < 3u) break
                        for (byte in REPLACEMENT) {
                            target.value!![0] = byte
                            target.value = target.value!! + 1
                        }
                        targetLeft.value -= 3u
                        source.value = source.value!! + 1
                        sourceLeft.value -= 1u
                    }
                    written = out.size - targetLeft.value.toInt()
                }
            }
        }
        return out.decodeToString(0, written)
    } finally {
        iconv_close(converter)
    }
}

// What iconv answers when it could not go on: (size_t) -1.
private val NO_TEXT: size_t = ULong.MAX_VALUE

// U+FFFD in UTF-8.
private val REPLACEMENT = byteArrayOf(0xEF.toByte(), 0xBF.toByte(), 0xBD.toByte())

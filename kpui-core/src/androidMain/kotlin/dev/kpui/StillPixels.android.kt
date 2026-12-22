package dev.kpui

import android.graphics.BitmapFactory

internal actual fun decodeStillPixels(bytes: ByteArray): StillPixels {
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        ?: throw IllegalArgumentException("Android cannot decode this image")
    val argb = IntArray(bitmap.width * bitmap.height)
    // getPixels gives colours not premultiplied; the frames are composed premultiplied.
    bitmap.getPixels(argb, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    for (i in argb.indices) {
        val c = argb[i]
        val a = c ushr 24
        if (a == 255) continue
        argb[i] = if (a == 0) 0 else {
            (a shl 24) or ((((c shr 16) and 0xFF) * a + 127) / 255 shl 16) or
                ((((c shr 8) and 0xFF) * a + 127) / 255 shl 8) or (((c and 0xFF) * a + 127) / 255)
        }
    }
    val result = StillPixels(bitmap.width, bitmap.height, argb)
    bitmap.recycle()
    return result
}

package dev.kpui

import android.graphics.Bitmap

internal actual fun imageOfPixels(width: Int, height: Int, argb: IntArray): Image {
    // Android takes colours not premultiplied; the frames are composed premultiplied. A GIF's
    // are opaque or clear, so only a WebP's soft edges are worked back here.
    var colors = argb
    for (i in argb.indices) {
        val c = argb[i]
        val a = c ushr 24
        if (a == 0 || a == 255) continue
        if (colors === argb) colors = argb.copyOf()
        colors[i] = (a shl 24) or (minOf(255, ((c shr 16) and 0xFF) * 255 / a) shl 16) or
            (minOf(255, ((c shr 8) and 0xFF) * 255 / a) shl 8) or minOf(255, (c and 0xFF) * 255 / a)
    }
    return Image(width, height, Bitmap.createBitmap(colors, width, height, Bitmap.Config.ARGB_8888))
}

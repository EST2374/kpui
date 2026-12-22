package dev.kpui

import android.graphics.Bitmap

internal actual fun imagePixels(image: Image): IntArray? {
    val bitmap = image.platformImage as? Bitmap ?: return null
    val pixels = IntArray(image.width * image.height)
    return try {
        // Colours with alpha apart, whatever the bitmap keeps inside.
        bitmap.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
        pixels
    } catch (e: IllegalStateException) {
        // A bitmap that lives on the GPU has no pixels to hand out.
        null
    }
}

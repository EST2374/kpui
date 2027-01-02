package dev.kpui

import android.graphics.BitmapFactory

actual fun decodeImage(bytes: ByteArray): Image {
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        ?: throw IllegalArgumentException("The bytes are not a decodable image")
    return Image(bitmap.width, bitmap.height, bitmap)
}

actual fun decodeImage(bytes: ByteArray, width: Int, height: Int): Image {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, width, height) }
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        ?: throw IllegalArgumentException("The bytes are not a decodable image")
    return Image(bitmap.width, bitmap.height, bitmap)
}

/**
 * The largest power of two to divide the picture's sides by that still covers the box: decoders
 * sample by powers of two, quickly. The EXIF orientation may turn the picture after decoding, so
 * it covers the box either way round.
 */
internal fun sampleSize(pictureW: Int, pictureH: Int, width: Int, height: Int): Int {
    if (pictureW <= 0 || pictureH <= 0) return 1
    val upright = maxOf(width.toFloat() / pictureW, height.toFloat() / pictureH)
    val turned = maxOf(height.toFloat() / pictureW, width.toFloat() / pictureH)
    val scale = maxOf(upright, turned)
    // A place of no size asks for as little as there can be, and halving would not end.
    if (scale <= 0f) return 1
    var sample = 1
    while (sample * 2 * scale <= 1f) sample *= 2
    return sample
}

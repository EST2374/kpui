package dev.kpui

import android.graphics.BitmapFactory

actual fun decodeImage(bytes: ByteArray): Image {
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        ?: throw IllegalArgumentException("The bytes are not a decodable image")
    return Image(bitmap.width, bitmap.height, bitmap)
}

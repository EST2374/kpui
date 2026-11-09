package dev.kpui

actual fun decodeImage(bytes: ByteArray): Image {
    val image = org.jetbrains.skia.Image.makeFromEncoded(bytes)
    return Image(image.width, image.height, image)
}

package dev.kpui

// As the images of `NativeImageDecoder` are: RGBA bytes, which the GPU renderer's store takes.
internal actual fun imageOfPixels(width: Int, height: Int, argb: IntArray): Image = Image(width, height, rgbaBytes(argb))

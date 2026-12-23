package dev.kpui

// As the images of `WebImageDecoder` are: RGBA bytes, which the renderers' image store takes.
internal actual fun imageOfPixels(width: Int, height: Int, argb: IntArray): Image = Image(width, height, rgbaBytes(argb))

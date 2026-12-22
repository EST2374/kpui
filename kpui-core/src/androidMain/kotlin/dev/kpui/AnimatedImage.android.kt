package dev.kpui

import android.graphics.Bitmap

internal actual fun imageOfPixels(width: Int, height: Int, argb: IntArray): Image =
    Image(width, height, Bitmap.createBitmap(argb, width, height, Bitmap.Config.ARGB_8888))

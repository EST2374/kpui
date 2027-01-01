package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO

/**
 * The colours the window draws within [bounds], as RRGGBB, with how many points of its picture
 * have each. The inside of a letter and of a line has the colour it was given, only its edges are
 * mixed with what is behind it.
 */
internal fun HeadlessWindow.coloursIn(bounds: Rect): Map<Int, Int> {
    val image = ImageIO.read(ByteArrayInputStream(renderPng()))
    val counts = HashMap<Int, Int>()
    for (y in (bounds.top * scale).toInt() until (bounds.bottom * scale).toInt().coerceAtMost(image.height)) {
        for (x in (bounds.left * scale).toInt() until (bounds.right * scale).toInt().coerceAtMost(image.width)) {
            counts.merge(image.getRGB(x, y) and 0xFFFFFF, 1, Int::plus)
        }
    }
    return counts
}

/** This colour as [coloursIn] counts it. */
internal val Color.drawn: Int get() = argb and 0xFFFFFF

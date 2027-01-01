package dev.kpui.native

import dev.kpui.Edges
import dev.kpui.Rect

/**
 * The room to leave at the edges of a window of [width] by [height] so that nothing lies under
 * [cutouts], the parts of it that the display does not show: each keeps the edge free that costs
 * the least, so a camera at the top the strip it is in, and the same one the side when the phone
 * is turned.
 */
internal fun edgesAround(cutouts: List<Rect>, width: Float, height: Float): Edges {
    var top = 0f
    var right = 0f
    var bottom = 0f
    var left = 0f
    for (box in cutouts) {
        val fromTop = box.y + box.height
        val fromBottom = height - box.y
        val fromLeft = box.x + box.width
        val fromRight = width - box.x
        when (minOf(minOf(fromTop, fromBottom), minOf(fromLeft, fromRight))) {
            fromTop -> top = maxOf(top, fromTop)
            fromBottom -> bottom = maxOf(bottom, fromBottom)
            fromLeft -> left = maxOf(left, fromLeft)
            else -> right = maxOf(right, fromRight)
        }
    }
    return Edges(top, right, bottom, left)
}

package dev.kpui.examples.apps.maps

import dev.kpui.*

/**
 * The mark of a station or a stop on the map: a badge [size] wide with its middle at [x], [y],
 * in the colour lines of [mode] have throughout the app, and in it the front of what stops
 * there. [edge], the colour of the land, keeps it apart from the tracks it lies on.
 *
 * The pictures are made of quads and not of an icon's path: dozens of them move with the map
 * in every frame, and every renderer draws quads in one go where it works out a path anew.
 */
internal fun PaintScope.stopMark(mode: LegMode, x: Float, y: Float, size: Float, edge: Color) {
    val ink = Color.White
    val color = mode.color
    // The pictures are drawn on a field of 16 by 16.
    val unit = size / 16f
    val left = x - size / 2f
    val top = y - size / 2f
    fun box(boxX: Float, boxY: Float, width: Float, height: Float, radius: Float, fill: Color) =
        quad(Rect(left + boxX * unit, top + boxY * unit, width * unit, height * unit), fill, radius = radius * unit)

    // The underground is the round one: the shape is told apart sooner than the picture.
    val round = if (mode == LegMode.Subway) 8f else 4f
    quad(Rect(left - EDGE, top - EDGE, size + 2f * EDGE, size + 2f * EDGE), edge, radius = round * unit + EDGE)
    box(0f, 0f, 16f, 16f, round, color)
    when (mode) {
        LegMode.Subway -> {
            box(4.6f, 3.2f, 6.8f, 7.8f, 2.6f, ink)
            box(5.8f, 5f, 4.4f, 2.6f, 0.7f, color)
            box(5.8f, 8.6f, 1.3f, 1.3f, 0.65f, color)
            box(8.9f, 8.6f, 1.3f, 1.3f, 0.65f, color)
            // The track it stands on.
            box(4.4f, 12f, 7.2f, 1f, 0.5f, ink)
        }
        LegMode.Tram -> {
            // The bow on the wire, which only a tram has.
            box(5.2f, 1.8f, 5.6f, 1f, 0.5f, ink)
            box(7.5f, 2.4f, 1f, 2f, 0f, ink)
            box(4.6f, 4.1f, 6.8f, 8.6f, 1.8f, ink)
            box(5.8f, 5.5f, 4.4f, 3.4f, 0.6f, color)
            box(7.2f, 10.1f, 1.6f, 1.4f, 0.7f, color)
            box(5.6f, 13.2f, 4.8f, 1f, 0.5f, ink)
        }
        LegMode.Bus, LegMode.Coach -> {
            // Mirrors at its sides, wheels below.
            box(1.9f, 5.4f, 1f, 2.6f, 0.5f, ink)
            box(13.1f, 5.4f, 1f, 2.6f, 0.5f, ink)
            box(3.5f, 3f, 9f, 9f, 1.6f, ink)
            box(4.8f, 4.5f, 6.4f, 3.6f, 0.6f, color)
            box(4.9f, 9.4f, 1.4f, 1.3f, 0.65f, color)
            box(9.7f, 9.4f, 1.4f, 1.3f, 0.65f, color)
            box(4.4f, 11.4f, 2f, 2.2f, 0.7f, ink)
            box(9.6f, 11.4f, 2f, 2.2f, 0.7f, ink)
        }
        LegMode.Ferry -> {
            // A funnel, the deck with its windows, the hull and the water under it.
            box(8.6f, 2f, 1.8f, 2.6f, 0.4f, ink)
            box(4.8f, 4f, 6.8f, 4.4f, 1f, ink)
            box(5.8f, 5.2f, 1.9f, 1.6f, 0.4f, color)
            box(8.6f, 5.2f, 1.9f, 1.6f, 0.4f, color)
            box(2.4f, 7.9f, 11.2f, 1.6f, 0.5f, ink)
            box(3.4f, 7.9f, 9.2f, 3.7f, 1.8f, ink)
            box(3.2f, 12.7f, 9.6f, 1f, 0.5f, ink)
        }
        else -> {
            box(4f, 2.8f, 8f, 8.8f, 2f, ink)
            box(5.2f, 4.4f, 5.6f, 3.2f, 0.6f, color)
            box(5.3f, 8.8f, 1.5f, 1.5f, 0.75f, color)
            box(9.2f, 8.8f, 1.5f, 1.5f, 0.75f, color)
            // Its feet on the rails.
            box(4.6f, 12.2f, 2f, 1.2f, 0.5f, ink)
            box(9.4f, 12.2f, 2f, 1.2f, 0.5f, ink)
        }
    }
}

// How far the land's colour reaches around a mark, in points.
private const val EDGE = 1f

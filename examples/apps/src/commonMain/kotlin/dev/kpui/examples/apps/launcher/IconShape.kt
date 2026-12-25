package dev.kpui.examples.apps.launcher

import dev.kpui.Corners

/**
 * How the launcher cuts app icons. The platform's half draws the icons ([AppCatalog.shapeIcons]);
 * the tiles that stand for a missing one and the folders are cut the same way.
 */
enum class IconShape(
    /** What the settings call it. */
    val title: String,
    // In parts of the icon's side: the corners, and the one at the top right.
    private val corner: Float,
    private val topRight: Float = corner,
) {
    /** The shape the phone gives every icon. */
    System("As on the phone", 0.3f),
    Round("Round", 0.5f),
    Soft("Soft", 0.32f),
    Square("Square", 0.12f),

    /** kpui's own: round, with one corner nearly square. */
    Drop("Drop", 0.5f, 0.1f);

    /** The corners of an icon [side] wide; for [System] those of the tiles, which the phone does not draw. */
    fun corners(side: Float): Corners = Corners(corner * side, topRight * side, corner * side, corner * side)
}

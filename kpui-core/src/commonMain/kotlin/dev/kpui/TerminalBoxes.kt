package dev.kpui

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

// Line-drawing and block characters of a terminal, drawn as boxes instead of glyphs.
//
// Programs build frames, tables and bars out of them and count on each one reaching the edges
// of its cell. A font's glyph does so only at the line height the font was made for: in a cell
// that is a pixel taller or at a size where the outline lands between pixels, rows of a frame
// show hairline gaps and its lines are grey where they should be solid. So a grid draws these
// itself, with every edge on a device pixel.

/**
 * Whether a terminal grid draws [ch] itself: Unicode's Box Drawing block without its three
 * diagonals, which stay the font's, and the Block Elements.
 */
internal fun isTerminalBox(ch: Int): Boolean = ch in 0x2500..0x259F && ch !in 0x2571..0x2573

/**
 * The lines of the box-drawing character [ch] as two bits per arm, from the lowest: left, up,
 * right, down. An arm is absent (0), light, heavy or double. 0 for a character that is not
 * made of such arms (dashes, arcs, diagonals).
 */
internal fun terminalBoxArms(ch: Int): Int = if (ch in 0x2500..0x257F) ARMS[ch - 0x2500] else 0

/**
 * Draws [ch] ([isTerminalBox]) into the cell at ([x], [y]), whose edges are on device pixels.
 * [thin] is how wide a light line is and [scale] how many device pixels a unit has: every edge
 * is put on a pixel, so that the lines of neighbouring cells meet without a gap or a seam.
 * A shade (U+2591 to U+2593) fills the cell; its [fill] says how dense it is. [color] is
 * [fill] for the arcs, which are drawn as borders. Allocates nothing.
 */
internal fun Scene.terminalBox(
    ch: Int,
    x: Float,
    y: Float,
    width: Float,
    height: Float,
    thin: Float,
    scale: Float,
    fill: Fill,
    color: Color,
) {
    when {
        ch >= 0x2580 -> blocks(ch, x, y, width, height, scale, fill)
        ch in 0x256D..0x2570 -> arc(ch, x, y, width, height, thin, scale, color)
        else -> {
            val arms = ARMS[ch - 0x2500]
            if (arms != 0) {
                lines(arms, x, y, width, height, thin, scale, fill)
            } else {
                dashes(ch, x, y, width, height, thin, scale, fill)
            }
        }
    }
}

private const val LIGHT = 1
private const val HEAVY = 2
private const val DOUBLE = 3

// Left, up, right and down of U+2500 to U+257F as digits, in the order of the code points.
private val ARMS: IntArray = run {
    val table =
        "1010 2020 0101 0202 0000 0000 0000 0000 0000 0000 0000 0000 0011 0021 0012 0022 " +
            "1001 2001 1002 2002 0110 0120 0210 0220 1100 2100 1200 2200 0111 0121 0211 0112 " +
            "0212 0221 0122 0222 1101 2101 1201 1102 1202 2201 2102 2202 1011 2011 1021 2021 " +
            "1012 2012 1022 2022 1110 2110 1120 2120 1210 2210 1220 2220 1111 2111 1121 2121 " +
            "1211 1112 1212 2211 1221 2112 1122 2221 2122 2212 1222 2222 0000 0000 0000 0000 " +
            "3030 0303 0031 0013 0033 3001 1003 3003 0130 0310 0330 3100 1300 3300 0131 0313 " +
            "0333 3101 1303 3303 3031 1013 3033 3130 1310 3330 3131 1313 3333 0000 0000 0000 " +
            "0000 0000 0000 0000 1000 0100 0010 0001 2000 0200 0020 0002 1020 0102 2010 0201 "
    IntArray(128) { i ->
        val at = i * 5
        (table[at] - '0') or ((table[at + 1] - '0') shl 2) or ((table[at + 2] - '0') shl 4) or ((table[at + 3] - '0') shl 6)
    }
}

private fun floorTo(value: Float, scale: Float): Float = floor(value * scale + 0.001f) / scale

private fun roundTo(value: Float, scale: Float): Float = floor(value * scale + 0.5f) / scale

// A line of each weight lies in the middle of the cell: [light], [heavy] and [double] are where
// one starts across its direction, [t] is how wide a light one is. A heavy line is twice as
// wide, a double one two light lines with one's width between them, so a light line passes
// between the two.

private fun outerStart(weight: Int, light: Float, heavy: Float, double: Float): Float = when (weight) {
    LIGHT -> light
    HEAVY -> heavy
    else -> double
}

private fun outerEnd(weight: Int, light: Float, heavy: Float, double: Float, t: Float): Float = when (weight) {
    LIGHT -> light + t
    HEAVY -> heavy + 2f * t
    else -> double + 3f * t
}

// Where one of the two lines of a double arm that comes from the left or from above ends. The
// arm on that line's side ([side]) meets it in a corner; without one the line goes on around
// the arm on the other side ([other]).
private fun laneEnd(side: Int, other: Int, light: Float, heavy: Float, double: Float, t: Float): Float = when {
    side == DOUBLE -> double + t
    side != 0 -> outerEnd(side, light, heavy, double, t)
    other != 0 -> outerEnd(other, light, heavy, double, t)
    else -> light + t
}

// The same for an arm that comes from the right or from below: where its line starts.
private fun laneStart(side: Int, other: Int, light: Float, heavy: Float, double: Float, t: Float): Float = when {
    side == DOUBLE -> double + 2f * t
    side != 0 -> outerStart(side, light, heavy, double)
    other != 0 -> outerStart(other, light, heavy, double)
    else -> light
}

// Where a light or heavy arm from the left or from above ends: past the arms across it ([a] and
// [b]), so that a corner is filled. An arm that ends at a double line which goes through
// (`╢`) stops at the nearer of its two lines.
private fun armEnd(a: Int, b: Int, opposite: Int, light: Float, heavy: Float, double: Float, t: Float): Float = when {
    a == 0 && b == 0 -> light + t
    opposite == 0 && a == DOUBLE && b == DOUBLE -> double + t
    a == 0 -> outerEnd(b, light, heavy, double, t)
    b == 0 -> outerEnd(a, light, heavy, double, t)
    else -> max(outerEnd(a, light, heavy, double, t), outerEnd(b, light, heavy, double, t))
}

private fun armStart(a: Int, b: Int, opposite: Int, light: Float, heavy: Float, double: Float, t: Float): Float = when {
    a == 0 && b == 0 -> light
    opposite == 0 && a == DOUBLE && b == DOUBLE -> double + 2f * t
    a == 0 -> outerStart(b, light, heavy, double)
    b == 0 -> outerStart(a, light, heavy, double)
    else -> min(outerStart(a, light, heavy, double), outerStart(b, light, heavy, double))
}

private fun Scene.lines(arms: Int, x: Float, y: Float, width: Float, height: Float, t: Float, scale: Float, fill: Fill) {
    val left = arms and 3
    val up = (arms shr 2) and 3
    val right = (arms shr 4) and 3
    val down = (arms shr 6) and 3
    val lx = x + floorTo((width - t) / 2f, scale)
    val hx = x + floorTo((width - 2f * t) / 2f, scale)
    val dx = x + floorTo((width - 3f * t) / 2f, scale)
    val ly = y + floorTo((height - t) / 2f, scale)
    val hy = y + floorTo((height - 2f * t) / 2f, scale)
    val dy = y + floorTo((height - 3f * t) / 2f, scale)
    val endX = x + width
    val endY = y + height

    // A line that goes straight through is one box. A double one does so only alone: where
    // lines cross it, its two lines turn into theirs.
    if (left != 0 && left == right && (left != DOUBLE || (up == 0 && down == 0))) {
        horizontal(left, x, endX, x, endX, ly, hy, dy, t, fill)
    } else {
        if (left != 0) {
            val first = if (left == DOUBLE) laneEnd(up, down, lx, hx, dx, t) else armEnd(up, down, right, lx, hx, dx, t)
            val second = if (left == DOUBLE) laneEnd(down, up, lx, hx, dx, t) else first
            horizontal(left, x, first, x, second, ly, hy, dy, t, fill)
        }
        if (right != 0) {
            val first = if (right == DOUBLE) laneStart(up, down, lx, hx, dx, t) else armStart(up, down, left, lx, hx, dx, t)
            val second = if (right == DOUBLE) laneStart(down, up, lx, hx, dx, t) else first
            horizontal(right, first, endX, second, endX, ly, hy, dy, t, fill)
        }
    }
    if (up != 0 && up == down && (up != DOUBLE || (left == 0 && right == 0))) {
        vertical(up, y, endY, y, endY, lx, hx, dx, t, fill)
    } else {
        if (up != 0) {
            val first = if (up == DOUBLE) laneEnd(left, right, ly, hy, dy, t) else armEnd(left, right, down, ly, hy, dy, t)
            val second = if (up == DOUBLE) laneEnd(right, left, ly, hy, dy, t) else first
            vertical(up, y, first, y, second, lx, hx, dx, t, fill)
        }
        if (down != 0) {
            val first = if (down == DOUBLE) laneStart(left, right, ly, hy, dy, t) else armStart(left, right, up, ly, hy, dy, t)
            val second = if (down == DOUBLE) laneStart(right, left, ly, hy, dy, t) else first
            vertical(down, first, endY, second, endY, lx, hx, dx, t, fill)
        }
    }
}

// An arm along x from [from] to [to]; the second pair is the lower line of a double one.
private fun Scene.horizontal(
    weight: Int,
    from: Float,
    to: Float,
    from2: Float,
    to2: Float,
    light: Float,
    heavy: Float,
    double: Float,
    t: Float,
    fill: Fill,
) {
    when (weight) {
        LIGHT -> fill(from, light, to - from, t, fill)
        HEAVY -> fill(from, heavy, to - from, 2f * t, fill)
        else -> {
            fill(from, double, to - from, t, fill)
            fill(from2, double + 2f * t, to2 - from2, t, fill)
        }
    }
}

// An arm along y from [from] to [to]; the second pair is the right line of a double one.
private fun Scene.vertical(
    weight: Int,
    from: Float,
    to: Float,
    from2: Float,
    to2: Float,
    light: Float,
    heavy: Float,
    double: Float,
    t: Float,
    fill: Fill,
) {
    when (weight) {
        LIGHT -> fill(light, from, t, to - from, fill)
        HEAVY -> fill(heavy, from, 2f * t, to - from, fill)
        else -> {
            fill(double, from, t, to - from, fill)
            fill(double + 2f * t, from2, t, to2 - from2, fill)
        }
    }
}

// U+2504 to U+250B (three and four dashes) and U+254C to U+254F (two): in each group of four a
// light and a heavy horizontal one, then a light and a heavy vertical one. Every dash ends
// with its gap, a third of both, so the dashes of cells in a row keep one rhythm.
private fun Scene.dashes(ch: Int, x: Float, y: Float, width: Float, height: Float, t: Float, scale: Float, fill: Fill) {
    val count: Int
    val kind: Int
    when {
        ch in 0x2504..0x2507 -> { count = 3; kind = ch - 0x2504 }
        ch in 0x2508..0x250B -> { count = 4; kind = ch - 0x2508 }
        ch in 0x254C..0x254F -> { count = 2; kind = ch - 0x254C }
        else -> return
    }
    val thickness = if (kind % 2 == 1) 2f * t else t
    val pixel = 1f / scale
    if (kind < 2) {
        val top = y + floorTo((height - thickness) / 2f, scale)
        val gap = max(pixel, roundTo(width / count / 3f, scale))
        for (i in 0 until count) {
            val from = x + roundTo(width * i / count, scale)
            val next = x + roundTo(width * (i + 1) / count, scale)
            // In a cell too narrow for the gaps a dash is still a pixel.
            val to = min(next, max(from + pixel, next - gap))
            if (to > from) fill(from, top, to - from, thickness, fill)
        }
    } else {
        val left = x + floorTo((width - thickness) / 2f, scale)
        val gap = max(pixel, roundTo(height / count / 3f, scale))
        for (i in 0 until count) {
            val from = y + roundTo(height * i / count, scale)
            val next = y + roundTo(height * (i + 1) / count, scale)
            val to = min(next, max(from + pixel, next - gap))
            if (to > from) fill(left, from, thickness, to - from, fill)
        }
    }
}

// U+256D to U+2570, a light corner that is rounded: the corner of a box with a border, of which
// the cell shows a quarter. The box's straight sides leave the cell where a light line of the
// next cell goes on.
private fun Scene.arc(ch: Int, x: Float, y: Float, width: Float, height: Float, t: Float, scale: Float, color: Color) {
    val lx = x + floorTo((width - t) / 2f, scale)
    val ly = y + floorTo((height - t) / 2f, scale)
    val toRight = ch == 0x256D || ch == 0x2570
    val toBottom = ch == 0x256D || ch == 0x256E
    val radius = min(
        if (toRight) x + width - lx else lx + t - x,
        if (toBottom) y + height - ly else ly + t - y,
    )
    // The box goes on past the cell by this much, so that its other corners are outside.
    val far = radius + t
    val boxLeft = if (toRight) lx else x - far
    val boxRight = if (toRight) x + width + far else lx + t
    val boxTop = if (toBottom) ly else y - far
    val boxBottom = if (toBottom) y + height + far else ly + t
    pushClip(x, y, width, height)
    ring(boxLeft, boxTop, boxRight - boxLeft, boxBottom - boxTop, radius, t, color)
    popClip()
}

// U+2580 to U+259F: halves, eighths, shades and quadrants of the cell.
private fun Scene.blocks(ch: Int, x: Float, y: Float, width: Float, height: Float, scale: Float, fill: Fill) {
    val pixel = 1f / scale
    val middleX = x + roundTo(width / 2f, scale)
    val middleY = y + roundTo(height / 2f, scale)
    val endX = x + width
    val endY = y + height
    when (ch) {
        0x2580 -> fill(x, y, width, middleY - y, fill)
        in 0x2581..0x2588 -> {
            // The lower eighths, up to the whole cell.
            val top = min(y + roundTo(height * (0x2588 - ch) / 8f, scale), endY - pixel)
            fill(x, top, width, endY - top, fill)
        }
        in 0x2589..0x258F -> {
            // The left seven eighths down to one.
            val right = max(x + roundTo(width * (0x2590 - ch) / 8f, scale), x + pixel)
            fill(x, y, right - x, height, fill)
        }
        0x2590 -> fill(middleX, y, endX - middleX, height, fill)
        0x2591, 0x2592, 0x2593 -> fill(x, y, width, height, fill)
        0x2594 -> fill(x, y, width, max(pixel, roundTo(height / 8f, scale)), fill)
        0x2595 -> {
            val eighth = max(pixel, roundTo(width / 8f, scale))
            fill(endX - eighth, y, eighth, height, fill)
        }
        else -> {
            val quadrants = QUADRANTS[ch - 0x2596]
            val upper = quadrants and 3
            val lower = (quadrants shr 2) and 3
            if (upper == 3) {
                fill(x, y, width, middleY - y, fill)
            } else {
                if (upper == 1) fill(x, y, middleX - x, middleY - y, fill)
                if (upper == 2) fill(middleX, y, endX - middleX, middleY - y, fill)
            }
            if (lower == 3) {
                fill(x, middleY, width, endY - middleY, fill)
            } else {
                if (lower == 1) fill(x, middleY, middleX - x, endY - middleY, fill)
                if (lower == 2) fill(middleX, middleY, endX - middleX, endY - middleY, fill)
            }
        }
    }
}

// U+2596 to U+259F: upper left 1, upper right 2, lower left 4, lower right 8.
private val QUADRANTS = intArrayOf(4, 8, 1, 13, 9, 7, 11, 2, 6, 14)

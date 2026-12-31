package dev.kpui.examples.apps.maps

import dev.kpui.Color
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Draws a [TilePicture] in Kotlin alone, for a system that has no Skia and no canvas of its own (the
 * native programs): its background and its shapes. It leaves out the names, which are drawn only
 * from level 14 on; the weather's radar, whose map this is for, shows none so near.
 *
 * Each shape becomes a picture of how much of every pixel it covers, by the area its edges cut off (as
 * FreeType fills letters), and then a layer of its colour. What of a shape lies on itself counts
 * once, and a ring that turns the other way is a hole. Anything can be drawn at the same time on
 * several threads, each with a painter of its own.
 */
class TilePainter {
    private var side = 0
    private var cover = FloatArray(0)

    // The rows and columns the shape at hand touches.
    private var top = 0
    private var bottom = 0
    private var left = 0
    private var right = 0

    /** The picture's pixels, row after row: red, green, blue and alpha, a byte each, and none lets anything through. */
    fun paint(picture: TilePicture): ByteArray {
        side = picture.pixels
        // One more column for what an edge at the right side leaves to the next pixel.
        if (cover.size < (side + 1) * side) cover = FloatArray((side + 1) * side)
        val out = ByteArray(side * side * 4)
        val ground = picture.background
        for (i in 0 until side * side) {
            out[4 * i] = ground.red.toByte()
            out[4 * i + 1] = ground.green.toByte()
            out[4 * i + 2] = ground.blue.toByte()
            out[4 * i + 3] = -1
        }
        for (shape in picture.shapes) {
            shape.fill?.let { color ->
                begin()
                fill(shape)
                lay(color, out)
            }
            shape.stroke?.let { color ->
                begin()
                stroke(shape)
                lay(color, out)
            }
        }
        return out
    }

    private fun begin() {
        top = side
        bottom = 0
        left = side
        right = 0
    }

    // -----------------------------------------------------------------------------------------
    // What a shape covers
    // -----------------------------------------------------------------------------------------

    private fun fill(shape: TileShape) {
        val at = shape.coords
        var from = 0
        for (end in shape.ends) {
            var x = at[2 * end - 2]
            var y = at[2 * end - 1]
            for (i in from until end) {
                edge(x, y, at[2 * i], at[2 * i + 1])
                x = at[2 * i]
                y = at[2 * i + 1]
            }
            from = end
        }
    }

    private fun stroke(shape: TileShape) {
        val half = shape.width / 2
        if (half <= 0f) return
        var from = 0
        for (end in shape.ends) {
            if (end - from > 1) {
                if (shape.dash > 0f) dashes(shape.coords, from, end, shape.closed, shape.dash, half) else line(shape.coords, from, end, shape.closed, half)
            }
            from = end
        }
    }

    // A line of [half] the width to either side: a box along each part, with the corners between
    // them round, and round ends unless it is closed.
    private fun line(at: FloatArray, from: Int, end: Int, closed: Boolean, half: Float) {
        val count = end - from
        val parts = if (closed) count else count - 1
        // The direction of the part before, and of the first one.
        var dx = 0f
        var dy = 0f
        var firstX = 0f
        var firstY = 0f
        var begun = false
        for (part in 0 until parts) {
            val a = from + part
            val b = from + (part + 1) % count
            val x0 = at[2 * a]
            val y0 = at[2 * a + 1]
            val x1 = at[2 * b]
            val y1 = at[2 * b + 1]
            val length = sqrt((x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0))
            if (length < SHORT) continue
            val nx = (x1 - x0) / length
            val ny = (y1 - y0) / length
            box(x0, y0, x1, y1, nx, ny, half)
            if (begun) {
                corner(x0, y0, dx, dy, nx, ny, half)
            } else {
                begun = true
                firstX = nx
                firstY = ny
                if (!closed) cap(x0, y0, -nx, -ny, half)
            }
            dx = nx
            dy = ny
        }
        if (!begun) return
        val last = if (closed) from else end - 1
        if (closed) corner(at[2 * last], at[2 * last + 1], dx, dy, firstX, firstY, half) else cap(at[2 * last], at[2 * last + 1], dx, dy, half)
    }

    // Dashes and gaps of the same length, cut straight, a dash first.
    private fun dashes(at: FloatArray, from: Int, end: Int, closed: Boolean, dash: Float, half: Float) {
        val count = end - from
        var drawn = true
        var rest = dash
        var dx = 0f
        var dy = 0f
        // Whether a dash goes on from the part before, around the corner.
        var around = false
        for (part in 0 until if (closed) count else count - 1) {
            val a = from + part
            val b = from + (part + 1) % count
            val x0 = at[2 * a]
            val y0 = at[2 * a + 1]
            val length = sqrt((at[2 * b] - x0) * (at[2 * b] - x0) + (at[2 * b + 1] - y0) * (at[2 * b + 1] - y0))
            if (length < SHORT) continue
            val nx = (at[2 * b] - x0) / length
            val ny = (at[2 * b + 1] - y0) / length
            if (around) corner(x0, y0, dx, dy, nx, ny, half)
            var done = 0f
            while (done < length) {
                val step = min(rest, length - done)
                if (drawn) box(x0 + nx * done, y0 + ny * done, x0 + nx * (done + step), y0 + ny * (done + step), nx, ny, half)
                done += step
                rest -= step
                if (rest <= SHORT) {
                    drawn = !drawn
                    rest = dash
                }
            }
            around = drawn && rest < dash
            dx = nx
            dy = ny
        }
    }

    // Every piece of a line turns the same way round, so that none takes away from another.
    private fun box(x0: Float, y0: Float, x1: Float, y1: Float, nx: Float, ny: Float, half: Float) {
        val ox = -ny * half
        val oy = nx * half
        edge(x0 - ox, y0 - oy, x1 - ox, y1 - oy)
        edge(x1 - ox, y1 - oy, x1 + ox, y1 + oy)
        edge(x1 + ox, y1 + oy, x0 + ox, y0 + oy)
        edge(x0 + ox, y0 + oy, x0 - ox, y0 - oy)
    }

    // The wedge outside a corner at [x], [y], from the direction [ax], [ay] to [bx], [by].
    private fun corner(x: Float, y: Float, ax: Float, ay: Float, bx: Float, by: Float, half: Float) {
        val cross = ax * by - ay * bx
        val dot = ax * bx + ay * by
        if (abs(cross) < STRAIGHT && dot > 0) return
        val turn = atan2(cross, dot)
        if (turn > 0) arc(x, y, ay * half, -ax * half, turn, by * half, -bx * half, half) else arc(x, y, -by * half, bx * half, -turn, -ay * half, ax * half, half)
    }

    // Half a circle around the end [x], [y] of a line that comes from the direction opposite to [dx], [dy].
    private fun cap(x: Float, y: Float, dx: Float, dy: Float, half: Float) {
        arc(x, y, dy * half, -dx * half, PI.toFloat(), -dy * half, dx * half, half)
    }

    // The part of a disc around [x], [y] from the point [sx], [sy] by [angle] to [ex], [ey], both as seen from the middle.
    private fun arc(x: Float, y: Float, sx: Float, sy: Float, angle: Float, ex: Float, ey: Float, half: Float) {
        // So many parts that none is further from the circle than can be seen.
        val widest = 2 * acos(max(0f, 1 - SEEN / max(half, SEEN)))
        val parts = ceil(angle / widest).toInt().coerceIn(1, 64)
        val c = cos(angle / parts)
        val s = sin(angle / parts)
        var px = sx
        var py = sy
        edge(x, y, x + sx, y + sy)
        for (i in 1..parts) {
            val qx = if (i == parts) ex else px * c - py * s
            val qy = if (i == parts) ey else px * s + py * c
            edge(x + px, y + py, x + qx, y + qy)
            px = qx
            py = qy
        }
        edge(x + ex, y + ey, x, y)
    }

    // -----------------------------------------------------------------------------------------
    // Edges into pixels
    // -----------------------------------------------------------------------------------------

    // An edge of an outline. What lies to the right of it is inside, or outside again, by the way it goes.
    private fun edge(fromX: Float, fromY: Float, toX: Float, toY: Float) {
        if (fromY == toY) return
        val sign = if (toY > fromY) 1f else -1f
        var x0 = if (sign > 0) fromX else toX
        var y0 = if (sign > 0) fromY else toY
        var x1 = if (sign > 0) toX else fromX
        var y1 = if (sign > 0) toY else fromY
        val most = side.toFloat()
        if (y1 <= 0f || y0 >= most) return
        val slope = (x1 - x0) / (y1 - y0)
        if (y0 < 0f) {
            x0 -= y0 * slope
            y0 = 0f
        }
        if (y1 > most) {
            x1 += (most - y1) * slope
            y1 = most
        }
        if (min(x0, x1) >= most) {
            // Nothing of the picture is to the right of it.
            return
        }
        // Cut where it crosses the picture's sides: beyond the left one it counts as lying on it.
        if (x0 < 0f != x1 < 0f && x0 != x1) {
            val y = (y0 - x0 / slope).coerceIn(y0, y1)
            if (x0 < 0f) { inside(0f, y0, 0f, y, sign); inside(0f, y, min(x1, most), y1, sign, slope) } else { inside(x0, y0, 0f, y, sign, slope); inside(0f, y, 0f, y1, sign) }
        } else if (x0 < 0f) {
            inside(0f, y0, 0f, y1, sign)
        } else {
            inside(x0, y0, x1, y1, sign, slope)
        }
    }

    private fun inside(startX: Float, y0: Float, endX: Float, y1: Float, sign: Float, slope: Float = 0f) {
        if (y1 <= y0) return
        val first = floor(y0).toInt().coerceAtMost(side - 1)
        val last = (ceil(y1).toInt() - 1).coerceIn(first, side - 1)
        top = min(top, first)
        bottom = max(bottom, last + 1)
        val most = side.toFloat()
        val lowest = min(startX, endX)
        left = min(left, floor(lowest.coerceIn(0f, most)).toInt())
        right = max(right, min(side, floor(max(startX, endX).coerceIn(0f, most)).toInt() + 2))
        for (row in first..last) {
            val from = max(y0, row.toFloat())
            val to = min(y1, row + 1f)
            val height = to - from
            if (height <= 0f) continue
            val a = (startX + (from - y0) * slope).coerceIn(0f, most)
            val b = (startX + (to - y0) * slope).coerceIn(0f, most)
            row(row * (side + 1), min(a, b), max(a, b), height * sign)
        }
    }

    // A part of an edge within one row, from [x0] to [x1], that is [height] of a pixel high: how
    // much it adds to each pixel it crosses, and to all to the right of them.
    private fun row(at: Int, x0: Float, x1: Float, height: Float) {
        val first = x0.toInt()
        val last = x1.toInt()
        if (first >= side) return
        if (first == last) {
            val inside = 1 - ((x0 + x1) / 2 - first)
            cover[at + first] += height * inside
            cover[at + first + 1] += height * (1 - inside)
            return
        }
        val each = height / (x1 - x0)
        // How much of the area right of the edge the pixels up to here have had.
        var had = 0f
        var before = 0f
        var x = first
        while (x <= last && x < side) {
            // The edge's height within this pixel, and the area to its right there.
            val l = max(x0, x.toFloat())
            val r = min(x1, x + 1f)
            val here = (r - l) * each
            val area = before + here * (1 - ((l + r) / 2 - x))
            cover[at + x] += area - had
            had = area
            before += here
            x++
        }
        cover[at + x] += height - had
    }

    // Puts [color] where the shape is, and empties what it covers for the next one.
    private fun lay(color: Color, out: ByteArray) {
        if (top >= bottom) return
        val red = color.red
        val green = color.green
        val blue = color.blue
        val alpha = color.alpha / 255f
        for (row in top until bottom) {
            val line = row * (side + 1)
            var sum = 0f
            for (x in left until side) {
                sum += cover[line + x]
                // Behind the last edge everything stays as it is, which is outside for a whole outline.
                if (x >= right && abs(sum) < NOTHING) break
                val much = min(abs(sum), 1f) * alpha
                if (much < NOTHING) continue
                val i = 4 * (row * side + x)
                out[i] = mix(out[i], red, much)
                out[i + 1] = mix(out[i + 1], green, much)
                out[i + 2] = mix(out[i + 2], blue, much)
            }
            cover.fill(0f, line + left, line + side + 1)
        }
    }

    private fun mix(under: Byte, over: Int, much: Float): Byte {
        val before = under.toInt() and 0xFF
        return (before + (over - before) * much + 0.5f).toInt().toByte()
    }

    private companion object {
        // Pixels: a part of a line this short has no direction.
        const val SHORT = 1e-4f

        // The sine of a turn too small to leave a gap.
        const val STRAIGHT = 1e-3f

        // How far a round corner may be from a circle, in pixels.
        const val SEEN = 0.03f

        // Less of a pixel than its eight bits can show.
        const val NOTHING = 1f / 512
    }
}

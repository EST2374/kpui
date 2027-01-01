package dev.kpui.gpu

import dev.kpui.FinishLight
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * What a triangle with a finish shows at a pixel, for [CpuRenderer]: the fragment shader
 * `finish_triangle_fragment` of [Shaders] line for line, and both the program that Skia and
 * Android run (`FinishShader` in kpui-core), which has the words on what is worked out here.
 */
internal class FinishPixel {
    /** What [shade] worked out: the colour, times its alpha, and the alpha. */
    val shown = FloatArray(4)

    private var d = FloatArray(0)
    private var at = 0
    private var light = 0
    private val n = FloatArray(3)
    private val v = FloatArray(3)
    private val f0 = FloatArray(3)
    private val lit = FloatArray(3)
    private val extra = FloatArray(3)
    private val color = FloatArray(4)
    private val along = FloatArray(3)
    private val down = FloatArray(3)

    /** Begins with the instance at [at] of [d], after whose triangles its light is. */
    fun begin(d: FloatArray, at: Int) {
        this.d = d
        this.at = at
        light = 4 * d[at + FinishTriangleInstance.LIGHT].toInt()
    }

    /**
     * Works out the pixel that is by [l0], [l1] and [l2] of the way at each corner on the screen.
     * [look] gives what one of the pictures shows at a place. False where there is nothing.
     */
    inline fun shade(l0: Float, l1: Float, l2: Float, look: (picture: Int, x: Float, y: Float) -> FloatArray): Boolean {
        // By how far each corner is, so that what lies between them is where the camera sees it.
        val c = at + FinishTriangleInstance.CORNERS_IN_SPACE
        var b0 = l0 / d[c + 2]
        var b1 = l1 / d[c + 6]
        var b2 = l2 / d[c + 10]
        val all = b0 + b1 + b2
        b0 /= all; b1 /= all; b2 /= all
        val q = at + FinishTriangleInstance.PLACES
        val x = d[q] * b0 + d[q + 2] * b1 + d[q + 4] * b2
        val y = d[q + 1] * b0 + d[q + 3] * b1 + d[q + 5] * b2
        val tint = at + TriangleInstance.COLORS
        for (i in 0 until 4) color[i] = d[tint + i] * b0 + d[tint + 4 + i] * b1 + d[tint + 8 + i] * b2
        if (has(0)) {
            val seen = look(0, x, y)
            // Where the picture shows nothing there is no depth either; less than half a step of
            // alpha is nothing, however a GPU rounds.
            if (seen[3] < 0.002f) return false
            for (i in 0 until 3) color[i] *= seen[i] / seen[3]
            color[3] *= seen[3]
        }
        var metal = d[at + FinishTriangleInstance.METALLIC]
        var rough = d[at + FinishTriangleInstance.ROUGHNESS]
        var open = 1f
        if (has(1)) {
            val seen = look(1, x, y)
            open = seen[0]
            rough *= seen[1]
            metal *= seen[2]
        }
        face(b0, b1, b2)
        if (has(2)) {
            val seen = look(2, x, y)
            tilt(seen[0], seen[1])
        }
        for (i in 0 until 3) extra[i] = d[at + FinishTriangleInstance.GLOW + i]
        if (has(3)) {
            val seen = look(3, x, y)
            for (i in 0 until 3) extra[i] *= seen[i]
        }
        for (i in 0 until 3) extra[i] *= extra[i]
        light(
            d[c] * b0 + d[c + 4] * b1 + d[c + 8] * b2,
            d[c + 1] * b0 + d[c + 5] * b1 + d[c + 9] * b2,
            d[c + 2] * b0 + d[c + 6] * b1 + d[c + 10] * b2,
            metal, rough, open,
        )
        return true
    }

    fun has(picture: Int) = d[at + FinishTriangleInstance.PARTS + 4 * picture + 2] > 0f

    fun face(b0: Float, b1: Float, b2: Float) {
        val f = at + FinishTriangleInstance.FACES
        for (i in 0 until 3) n[i] = d[f + i] * b0 + d[f + 4 + i] * b1 + d[f + 8 + i] * b2
        toLength(n)
    }

    /** Turns the way the surface faces as the picture of the normals has it, whose red and green are [red] and [green]. */
    fun tilt(red: Float, green: Float) {
        val c = at + FinishTriangleInstance.CORNERS_IN_SPACE
        val q = at + FinishTriangleInstance.PLACES
        val u1 = d[q + 2] - d[q]; val v1 = d[q + 3] - d[q + 1]
        val u2 = d[q + 4] - d[q]; val v2 = d[q + 5] - d[q + 1]
        val turn = sign(u1 * v2 - v1 * u2)
        if (turn == 0f) return
        for (i in 0 until 3) {
            val e1 = d[c + 4 + i] - d[c + i]
            val e2 = d[c + 8 + i] - d[c + i]
            along[i] = (e1 * v2 - e2 * v1) * turn
            down[i] = (e2 * u1 - e1 * u2) * turn
        }
        val a = dot(n, along)
        val b = dot(n, down)
        for (i in 0 until 3) { along[i] -= n[i] * a; down[i] -= n[i] * b }
        val scale = d[at + FinishTriangleInstance.NORMAL_SCALE]
        val leanX = (red * 2f - 1f - 1f / 255f) * scale
        val leanY = (green * 2f - 1f - 1f / 255f) * scale
        val rest = sqrt(max(1f - leanX * leanX - leanY * leanY, 0.02f))
        val x = leanX / sqrt(max(dot(along, along), 1e-20f))
        val y = leanY / sqrt(max(dot(down, down), 1e-20f))
        for (i in 0 until 3) n[i] = n[i] * rest + along[i] * x - down[i] * y
        toLength(n)
    }

    /** Lights the pixel at the place ([x], [y], [z]) and leaves what it shows in [shown]. */
    fun light(x: Float, y: Float, z: Float, metal: Float, share: Float, open: Float) {
        val far = sqrt(x * x + y * y + z * z)
        v[0] = -x / far; v[1] = -y / far; v[2] = -z / far
        val nv = max(dot(n, v), 0.02f)
        val rough = share.coerceIn(0.05f, 1f)
        val a = rough * rough
        for (i in 0 until 3) f0[i] = 0.04f + (color[i] * color[i] - 0.04f) * metal
        val sun = max(n[0] * number(0, 0) + n[1] * number(0, 1) + n[2] * number(0, 2), 0f)
        for (i in 0 until 3) lit[i] = number(2, i) * open + number(1, i) * sun
        shine(number(0, 0), number(0, 1), number(0, 2), nv, a, number(1, 0), number(1, 1), number(1, 2))
        for (lamp in 0 until min(FinishLight.LAMPS, number(0, 3).toInt())) {
            val row = 8 + 2 * lamp
            var toX = number(row, 0) - x
            var toY = number(row, 1) - y
            var toZ = number(row, 2) - z
            val length = sqrt(toX * toX + toY * toY + toZ * toZ)
            if (length >= number(row, 3) || length == 0f) continue
            toX /= length; toY /= length; toZ /= length
            val left = 1f - length / number(row, 3)
            val aim = 8 + 2 * FinishLight.LAMPS + lamp
            val along = toX * number(aim, 0) + toY * number(aim, 1) + toZ * number(aim, 2)
            val cone = (1f + number(aim, 3) - along * number(row + 1, 3)).coerceIn(0f, 1f)
            val fade = left * left * cone
            val facing = max(n[0] * toX + n[1] * toY + n[2] * toZ, 0f)
            for (i in 0 until 3) lit[i] += number(row + 1, i) * fade * facing
            shine(toX, toY, toZ, nv, a, number(row + 1, 0) * fade, number(row + 1, 1) * fade, number(row + 1, 2) * fade)
        }
        val rx = 1f - rough
        val k = min(rx * rx, 2f.pow(-9.28f * nv)) * rx + 0.0425f - 0.0275f * rough
        val scale = -1.04f * k + 1.04f - 0.572f * rough
        val more = 1.04f * k - 0.04f + 0.022f * rough
        // Where what it mirrors lies: the way to the camera, thrown back by the surface.
        val nn = 2f * dot(n, v)
        val up = (nn * n[0] - v[0]) * number(4, 0) + (nn * n[1] - v[1]) * number(4, 1) + (nn * n[2] - v[2]) * number(4, 2)
        val spread = 0.05f + 0.95f * rough
        val high = smooth(0f, 0.6f + 0.4f * rough, up)
        val above = smooth(-spread, spread * 0.6f, up)
        val fog = if (number(1, 3) > 0f) ((far - number(2, 3)) / (number(3, 3) - number(2, 3))).coerceIn(0f, 1f) else 0f
        val alpha = color[3]
        for (i in 0 until 3) {
            val sky = number(6, i) + (number(5, i) - number(6, i)) * high
            val seen = number(7, i) + (sky - number(7, i)) * above
            val plain = min(color[i] * lit[i], 1f)
            val sum = plain * plain * (1f - metal) + extra[i] + (f0[i] * scale + more) * seen * seen * open
            val value = min(sqrt(sum), 1f)
            shown[i] = (value + (number(3, i) - value) * fog) * alpha
        }
        shown[3] = alpha
    }

    /** Adds the highlight of a light that comes from ([lx], [ly], [lz]) in a colour as it is shown. */
    private fun shine(lx: Float, ly: Float, lz: Float, nv: Float, a: Float, red: Float, green: Float, blue: Float) {
        var hx = lx + v[0]; var hy = ly + v[1]; var hz = lz + v[2]
        val length = sqrt(hx * hx + hy * hy + hz * hz)
        if (length == 0f) return
        hx /= length; hy /= length; hz /= length
        val nl = max(n[0] * lx + n[1] * ly + n[2] * lz, 0f)
        val nh = max(n[0] * hx + n[1] * hy + n[2] * hz, 0f)
        val vh = max(v[0] * hx + v[1] * hy + v[2] * hz, 0f)
        val a2 = a * a
        val spread = nh * nh * (a2 - 1f) + 1f
        val seen = 0.5f / max(nl * sqrt(nv * nv * (1f - a2) + a2) + nv * sqrt(nl * nl * (1f - a2) + a2), 1e-4f)
        val strength = a2 / (spread * spread) * seen * nl
        val rim = (1f - vh).pow(5)
        extra[0] += (f0[0] + (1f - f0[0]) * rim) * strength * red * red
        extra[1] += (f0[1] + (1f - f0[1]) * rim) * strength * green * green
        extra[2] += (f0[2] + (1f - f0[2]) * rim) * strength * blue * blue
    }

    private fun number(row: Int, i: Int) = d[light + 4 * row + i]

    private fun smooth(from: Float, to: Float, value: Float): Float {
        val t = ((value - from) / (to - from)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun dot(a: FloatArray, b: FloatArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]

    private fun toLength(a: FloatArray) {
        val length = sqrt(dot(a, a))
        if (length > 0f) for (i in 0 until 3) a[i] /= length
    }
}

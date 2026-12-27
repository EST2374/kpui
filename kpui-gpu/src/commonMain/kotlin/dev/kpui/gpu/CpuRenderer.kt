package dev.kpui.gpu

import dev.kpui.BlendMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Draws a [GpuFrame] on the CPU, pixel by pixel, with the math of the GPU renderer's shaders:
 * the shaders are this code, written once more in a shading language. It is far too slow for a
 * window, and that is not what it is for. It is the reference the tests hold against the Skia
 * renderer, on machines without a GPU too (CI), and the place where the math of a pipeline is
 * worked out and checked before it goes into a shader.
 *
 * Pixels are premultiplied ARGB, eight bits a channel, as Skia keeps them; each draw is blended
 * over what is there and rounded to eight bits, also as Skia does it. Coverage of an edge is
 * the signed distance to it, clamped to one pixel: half a pixel either side.
 *
 * [images] has the pixels of the frame's images; the [SceneBatcher] must have used the same.
 */
class CpuRenderer(private val atlas: GlyphAtlas, private val images: ImageStore? = null) {
    private val layers = ArrayList<IntArray>()

    /** Draws [frame] over [target], which holds `frame.width * frame.height` pixels. */
    fun render(frame: GpuFrame, target: IntArray) {
        require(target.size >= frame.width * frame.height) { "The target is smaller than the frame" }
        var depth = 0
        var current = target
        for (c in 0 until frame.commandCount) {
            when (frame.kind(c)) {
                GpuFrame.DRAW_QUADS -> for (i in 0 until frame.count(c)) quad(frame, frame.first(c) + i, current)
                GpuFrame.DRAW_HOLES -> for (i in 0 until frame.count(c)) hole(frame, frame.first(c) + i, current)
                GpuFrame.DRAW_SHADOWS -> for (i in 0 until frame.count(c)) shadow(frame, frame.first(c) + i, current)
                GpuFrame.DRAW_GLYPHS -> {
                    val page = atlas.pages[frame.texture(c)]
                    for (i in 0 until frame.count(c)) glyph(frame, frame.first(c) + i, page, current)
                }
                GpuFrame.DRAW_IMAGES -> {
                    val store = images ?: continue
                    val id = frame.texture(c)
                    for (i in 0 until frame.count(c)) image(frame, frame.first(c) + i, store, id, current)
                }
                GpuFrame.DRAW_TRIANGLES -> for (i in 0 until frame.count(c)) triangle(frame, frame.first(c) + i, current, null)
                GpuFrame.DRAW_PICTURE_TRIANGLES ->
                    for (i in 0 until frame.count(c)) triangle(frame, frame.first(c) + i, current, null, frame.texture(c))
                GpuFrame.DRAW_FINISH_TRIANGLES ->
                    for (i in 0 until frame.count(c)) triangle(frame, frame.first(c) + i, current, null, frame.texture(c), finished = true)
                GpuFrame.DRAW_DEPTH_TRIANGLES, GpuFrame.DRAW_DEPTH_PICTURE_TRIANGLES, GpuFrame.DRAW_DEPTH_FINISH_TRIANGLES -> {
                    // A depth buffer of their operation's own, at the furthest before it begins.
                    val pixels = frame.width * frame.height
                    if (depths.size < pixels) depths = FloatArray(pixels)
                    if (!frame.sharesDepth(c)) depths.fill(1f, 0, pixels)
                    val picture = if (frame.drawsImage(c)) frame.texture(c) else -1
                    for (i in 0 until frame.count(c)) triangle(frame, frame.first(c) + i, current, depths, picture, frame.kind(c) == GpuFrame.DRAW_DEPTH_FINISH_TRIANGLES)
                }
                GpuFrame.BEGIN_LAYER -> {
                    if (layers.size <= depth) layers.add(IntArray(frame.width * frame.height))
                    val layer = layers[depth]
                    if (layer.size < frame.width * frame.height) layers[depth] = IntArray(frame.width * frame.height)
                    layers[depth].fill(0)
                    if (GpuFrame.LAYER_FLOATS * (depth + 1) > layerData.size) layerData = layerData.copyOf(layerData.size * 2)
                    frame.layerInstance(c, layerData, GpuFrame.LAYER_FLOATS * depth)
                    depth++
                    current = layers[depth - 1]
                }
                GpuFrame.END_LAYER -> {
                    if (depth == 0) continue
                    depth--
                    val layer = layers[depth]
                    current = if (depth == 0) target else layers[depth - 1]
                    val data = GpuFrame.LAYER_FLOATS * depth
                    val scale = if (layerData[data + 1] <= 0f) 1f else layerData[data + 1]
                    mode = BlendMode.entries[layerData[data + GpuFrame.LAYER_BLEND].toInt()]
                    if (scale == 1f && layerData[data + 4] == 1f && layerData[data + 5] == 0f) {
                        composite(layer, current, layerData[data], frame.width * frame.height)
                    } else {
                        compositeMoved(frame, layer, current, data, scale)
                    }
                }
            }
        }
    }

    // How the layer that is laid down mixes with what is under it.
    private var mode = BlendMode.Normal

    /** Lays a pixel of a layer down as [mode] says. */
    private fun mix(onto: IntArray, pixel: Int, r: Float, g: Float, b: Float, a: Float) {
        if (mode == BlendMode.Normal) return blend(onto, pixel, r, g, b, a)
        BlendPixel.mix(mode, onto[pixel], r, g, b, a)
        val out = BlendPixel.out
        // Over nothing: what is mixed holds what was there.
        onto[pixel] = 0
        blend(onto, pixel, out[0], out[1], out[2], out[3])
    }

    private var depths = FloatArray(0)
    // What `GpuFrame.layerInstance` writes for each layer that is open.
    private var layerData = FloatArray(GpuFrame.LAYER_FLOATS * 8)

    /**
     * Draws [layer] onto [onto] as the layer whose numbers start at [data] in [layerData] asks:
     * [scale] times as large and turned around its point, through its clip. Each pixel of the
     * target takes what the layer has where it came from, between the four pixels around that
     * place, and nothing from beyond the layer's edges.
     */
    private fun compositeMoved(frame: GpuFrame, layer: IntArray, onto: IntArray, data: Int, scale: Float) {
        val width = frame.width
        val height = frame.height
        val opacity = layerData[data]
        val originX = layerData[data + 2]
        val originY = layerData[data + 3]
        val cos = layerData[data + 4]
        val sin = layerData[data + 5]
        forPixels(frame, layerData, data + 8, 0f, 0f, width.toFloat(), height.toFloat()) { px, py, clip, pixel ->
            val dx = px - originX
            val dy = py - originY
            // Back by the angle, then by the size.
            val sx = originX + (dx * cos + dy * sin) / scale - 0.5f
            val sy = originY + (dy * cos - dx * sin) / scale - 0.5f
            val y0 = floor(sy).toInt()
            val fy = sy - y0
            val x0 = floor(sx).toInt()
            val fx = sx - x0
            if (y0 >= -1 && y0 < height && x0 >= -1 && x0 < width) {
                val p00 = texel(layer, x0, y0, width, height)
                val p10 = texel(layer, x0 + 1, y0, width, height)
                val p01 = texel(layer, x0, y0 + 1, width, height)
                val p11 = texel(layer, x0 + 1, y0 + 1, width, height)
                if (p00 or p10 or p01 or p11 != 0 || mode.cuts) {
                    val w00 = (1f - fx) * (1f - fy)
                    val w10 = fx * (1f - fy)
                    val w01 = (1f - fx) * fy
                    val w11 = fx * fy
                    val a = (p00 ushr 24) * w00 + (p10 ushr 24) * w10 + (p01 ushr 24) * w01 + (p11 ushr 24) * w11
                    val r = ((p00 ushr 16) and 0xFF) * w00 + ((p10 ushr 16) and 0xFF) * w10 +
                        ((p01 ushr 16) and 0xFF) * w01 + ((p11 ushr 16) and 0xFF) * w11
                    val g = ((p00 ushr 8) and 0xFF) * w00 + ((p10 ushr 8) and 0xFF) * w10 +
                        ((p01 ushr 8) and 0xFF) * w01 + ((p11 ushr 8) and 0xFF) * w11
                    val b = (p00 and 0xFF) * w00 + (p10 and 0xFF) * w10 + (p01 and 0xFF) * w01 + (p11 and 0xFF) * w11
                    val k = opacity * clip / 255f
                    mix(onto, pixel, r * k, g * k, b * k, a * k)
                }
            }
        }
    }

    private fun texel(layer: IntArray, x: Int, y: Int, width: Int, height: Int): Int =
        if (x < 0 || y < 0 || x >= width || y >= height) 0 else layer[y * width + x]

    private fun composite(layer: IntArray, onto: IntArray, opacity: Float, size: Int) {
        for (i in 0 until size) {
            val p = layer[i]
            // A mask cuts where it has nothing.
            if (p == 0 && !mode.cuts) continue
            mix(
                onto, i,
                ((p ushr 16) and 0xFF) / 255f * opacity, ((p ushr 8) and 0xFF) / 255f * opacity,
                (p and 0xFF) / 255f * opacity, ((p ushr 24) and 0xFF) / 255f * opacity,
            )
        }
    }

    // -----------------------------------------------------------------------------------------
    // Quads
    // -----------------------------------------------------------------------------------------

    private fun quad(frame: GpuFrame, index: Int, target: IntArray) {
        val d = frame.quads.data
        val at = index * QuadInstance.SIZE
        val x = d[at]
        val y = d[at + 1]
        val right = x + d[at + 2]
        val bottom = y + d[at + 3]
        val tl = d[at + 4]
        val tr = d[at + 5]
        val br = d[at + 6]
        val bl = d[at + 7]
        val bt = d[at + 8]
        val brw = d[at + 9]
        val bb = d[at + 10]
        val blw = d[at + 11]
        val borderAlpha = d[at + QuadInstance.BORDER_COLOR + 3]
        val hasBorder = borderAlpha > 0f && (bt > 0f || brw > 0f || bb > 0f || blw > 0f)
        // The inner edge of the border; its corners are rounded less by the widths that meet there.
        val ix0 = x + blw
        val iy0 = y + bt
        val ix1 = right - brw
        val iy1 = bottom - bb
        val innerEmpty = ix1 <= ix0 || iy1 <= iy0
        val itl = max(0f, tl - max(bt, blw))
        val itr = max(0f, tr - max(bt, brw))
        val ibr = max(0f, br - max(bb, brw))
        val ibl = max(0f, bl - max(bb, blw))

        val clipAt = at + QuadInstance.CLIP_RECT
        forPixels(frame, d, clipAt, x - 1f, y - 1f, right + 1f, bottom + 1f) { px, py, clip, pixel ->
            val outer = boxCoverage(px, py, x, y, right, bottom, tl, tr, br, bl)
            if (outer <= 0f) return@forPixels
            fillAt(d, at, px, py)
            var r = fr * fa * outer
            var g = fg * fa * outer
            var b = fb * fa * outer
            var a = fa * outer
            if (hasBorder) {
                val inner = if (innerEmpty) 0f else boxCoverage(px, py, ix0, iy0, ix1, iy1, itl, itr, ibr, ibl)
                val cover = outer * (1f - inner) * borderAlpha
                // The border is drawn over the fill, as two draws would be.
                val keep = 1f - cover
                r = d[at + 12] * cover + r * keep
                g = d[at + 13] * cover + g * keep
                b = d[at + 14] * cover + b * keep
                a = cover + a * keep
            }
            blend(target, pixel, r * clip, g * clip, b * clip, a * clip)
        }
    }

    /** Takes away what is in [target] where the box of quad [index] lies. */
    private fun hole(frame: GpuFrame, index: Int, target: IntArray) {
        val d = frame.quads.data
        val at = index * QuadInstance.SIZE
        val x = d[at]
        val y = d[at + 1]
        val right = x + d[at + 2]
        val bottom = y + d[at + 3]
        forPixels(frame, d, at + QuadInstance.CLIP_RECT, x - 1f, y - 1f, right + 1f, bottom + 1f) { px, py, clip, pixel ->
            val keep = 1f - boxCoverage(px, py, x, y, right, bottom, d[at + 4], d[at + 5], d[at + 6], d[at + 7]) * clip
            if (keep >= 1f) return@forPixels
            val p = target[pixel]
            var left = 0
            for (shift in 0..24 step 8) left = left or ((((p ushr shift) and 0xFF) * keep + 0.5f).toInt() shl shift)
            target[pixel] = left
        }
    }

    // The fill colour of the pixel being drawn, not premultiplied; set by [fillAt].
    private var fr = 0f
    private var fg = 0f
    private var fb = 0f
    private var fa = 0f

    /** The fill of the quad at [at] for the point ([px], [py]): its one colour, or the gradient there. */
    private fun fillAt(d: FloatArray, at: Int, px: Float, py: Float) {
        val count = d[at + QuadInstance.STOP_COUNT].toInt()
        val colors = at + QuadInstance.STOP_COLORS
        if (count <= 1) {
            fr = d[colors]; fg = d[colors + 1]; fb = d[colors + 2]; fa = d[colors + 3]
            return
        }
        val x0 = d[at + QuadInstance.GRADIENT]
        val y0 = d[at + QuadInstance.GRADIENT + 1]
        val dx = d[at + QuadInstance.GRADIENT + 2] - x0
        val dy = d[at + QuadInstance.GRADIENT + 3] - y0
        val length = dx * dx + dy * dy
        val t = if (length > 0f) ((px - x0) * dx + (py - y0) * dy) / length else 0f
        val positions = at + QuadInstance.STOP_POSITIONS
        if (t <= d[positions]) {
            fr = d[colors]; fg = d[colors + 1]; fb = d[colors + 2]; fa = d[colors + 3]
            return
        }
        for (i in 1 until count) {
            val p1 = d[positions + i]
            if (t <= p1) {
                val p0 = d[positions + i - 1]
                val k = if (p1 > p0) (t - p0) / (p1 - p0) else 1f
                val c0 = colors + 4 * (i - 1)
                val c1 = colors + 4 * i
                fr = d[c0] + (d[c1] - d[c0]) * k
                fg = d[c0 + 1] + (d[c1 + 1] - d[c0 + 1]) * k
                fb = d[c0 + 2] + (d[c1 + 2] - d[c0 + 2]) * k
                fa = d[c0 + 3] + (d[c1 + 3] - d[c0 + 3]) * k
                return
            }
        }
        val last = colors + 4 * (count - 1)
        fr = d[last]; fg = d[last + 1]; fb = d[last + 2]; fa = d[last + 3]
    }

    // -----------------------------------------------------------------------------------------
    // Shadows
    // -----------------------------------------------------------------------------------------

    private fun shadow(frame: GpuFrame, index: Int, target: IntArray) {
        val d = frame.shadows.data
        val at = index * ShadowInstance.SIZE
        val x = d[at]
        val y = d[at + 1]
        val right = x + d[at + 2]
        val bottom = y + d[at + 3]
        val sigma = d[at + ShadowInstance.SIGMA]
        val reach = 3f * sigma + 1f
        val hx = d[at + ShadowInstance.HOLE]
        val hy = d[at + ShadowInstance.HOLE + 1]
        val hr = hx + d[at + ShadowInstance.HOLE + 2]
        val hb = hy + d[at + ShadowInstance.HOLE + 3]
        val r = d[at + 8]
        val g = d[at + 9]
        val b = d[at + 10]
        val a = d[at + 11]
        val clipAt = at + ShadowInstance.CLIP_RECT
        forPixels(frame, d, clipAt, x - reach, y - reach, right + reach, bottom + reach) { px, py, clip, pixel ->
            val hole = boxCoverage(px, py, hx, hy, hr, hb, d[at + 28], d[at + 29], d[at + 30], d[at + 31])
            if (hole >= 1f) return@forPixels
            val shade = if (sigma < MIN_SIGMA) {
                boxCoverage(px, py, x, y, right, bottom, d[at + 4], d[at + 5], d[at + 6], d[at + 7])
            } else {
                val centerX = (x + right) / 2f
                val centerY = (y + bottom) / 2f
                // Each quarter of the box blurs with the radius of its own corner.
                val corner = if (px < centerX) {
                    if (py < centerY) d[at + 4] else d[at + 7]
                } else {
                    if (py < centerY) d[at + 5] else d[at + 6]
                }
                blurredBox(px - centerX, py - centerY, (right - x) / 2f, (bottom - y) / 2f, sigma, corner)
            }
            val cover = shade * (1f - hole) * clip * a
            if (cover <= 0f) return@forPixels
            blend(target, pixel, r * cover, g * cover, b * cover, cover)
        }
    }

    /**
     * How much of a box of half size ([halfWidth], [halfHeight]) with corners of [corner],
     * blurred with a Gaussian of [sigma], covers the point ([x], [y]) from its centre. Exact
     * along x, with the error function; sampled in four steps along y. This is Evan Wallace's
     * method, the one GPUI uses: no texture and no second pass.
     */
    private fun blurredBox(
        x: Float,
        y: Float,
        halfWidth: Float,
        halfHeight: Float,
        sigma: Float,
        corner: Float,
    ): Float {
        val radius = min(corner, min(halfWidth, halfHeight))
        val low = y - halfHeight
        val high = y + halfHeight
        val start = (-3f * sigma).coerceIn(low, high)
        val end = (3f * sigma).coerceIn(low, high)
        val step = (end - start) / 4f
        var sampleY = start + step * 0.5f
        var value = 0f
        for (i in 0 until 4) {
            value += blurredRow(x, y - sampleY, sigma, radius, halfWidth, halfHeight) * gaussian(sampleY, sigma) * step
            sampleY += step
        }
        return value.coerceIn(0f, 1f)
    }

    private fun blurredRow(
        x: Float,
        y: Float,
        sigma: Float,
        corner: Float,
        halfWidth: Float,
        halfHeight: Float,
    ): Float {
        val delta = min(halfHeight - corner - abs(y), 0f)
        val curved = halfWidth - corner + sqrt(max(0f, corner * corner - delta * delta))
        val scale = sqrt(0.5f) / sigma
        return 0.5f * (erf((x + curved) * scale) - erf((x - curved) * scale))
    }

    private fun gaussian(x: Float, sigma: Float): Float =
        exp(-(x * x) / (2f * sigma * sigma)) / (sqrt(2f * PI.toFloat()) * sigma)

    /** The error function, to within 0.0005: Abramowitz and Stegun 7.1.27. */
    private fun erf(x: Float): Float {
        val a = abs(x)
        var t = 1f + (0.278393f + (0.230389f + 0.078108f * (a * a)) * a) * a
        t *= t
        val value = 1f - 1f / (t * t)
        return if (x < 0f) -value else value
    }

    // -----------------------------------------------------------------------------------------
    // Glyphs
    // -----------------------------------------------------------------------------------------

    private fun glyph(frame: GpuFrame, index: Int, page: GlyphAtlas.Page, target: IntArray) {
        val d = frame.glyphs.data
        val at = index * GlyphInstance.SIZE
        val x = d[at]
        val y = d[at + 1]
        val tileX = d[at + GlyphInstance.TILE].toInt()
        val tileY = d[at + GlyphInstance.TILE + 1].toInt()
        val r = d[at + 8]
        val g = d[at + 9]
        val b = d[at + 10]
        val a = d[at + 11]
        val size = atlas.pageSize
        val pixels = page.pixels
        forPixels(frame, d, at + GlyphInstance.CLIP_RECT, x, y, x + d[at + 2], y + d[at + 3]) { px, py, clip, pixel ->
            // The tile shows texel for pixel: the instance is on whole pixels.
            val u = tileX + floor(px - x).toInt()
            val v = tileY + floor(py - y).toInt()
            if (page.color) {
                val texel = 4 * (v * size + u)
                val k = a * clip / 255f
                val alpha = (pixels[texel + 3].toInt() and 0xFF) * k
                if (alpha <= 0f) return@forPixels
                blend(
                    target, pixel,
                    (pixels[texel].toInt() and 0xFF) * k, (pixels[texel + 1].toInt() and 0xFF) * k,
                    (pixels[texel + 2].toInt() and 0xFF) * k, alpha,
                )
            } else {
                val cover = (pixels[v * size + u].toInt() and 0xFF) / 255f * a * clip
                if (cover <= 0f) return@forPixels
                blend(target, pixel, r * cover, g * cover, b * cover, cover)
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Images
    // -----------------------------------------------------------------------------------------

    private fun image(frame: GpuFrame, index: Int, store: ImageStore, id: Int, target: IntArray) {
        val d = frame.images.data
        val at = index * ImageInstance.SIZE
        val x = d[at]
        val y = d[at + 1]
        val width = d[at + 2]
        val height = d[at + 3]
        val right = x + width
        val bottom = y + height
        val sx = d[at + ImageInstance.SOURCE]
        val sy = d[at + ImageInstance.SOURCE + 1]
        val sw = d[at + ImageInstance.SOURCE + 2]
        val sh = d[at + ImageInstance.SOURCE + 3]
        val opacity = d[at + ImageInstance.OPACITY]
        val red = d[at + ImageInstance.TINT]
        val green = d[at + ImageInstance.TINT + 1]
        val blue = d[at + ImageInstance.TINT + 2]
        val pixels = store.pixels(id)
        val imageWidth = store.width(id)
        val imageHeight = store.height(id)
        // Samples are taken from inside the source rectangle only, as Skia's strict drawing
        // does: the texels at its edge repeat beyond it instead of what lies next to it.
        val u0 = sx + 0.5f
        val u1 = max(u0, sx + sw - 0.5f)
        val v0 = sy + 0.5f
        val v1 = max(v0, sy + sh - 0.5f)
        forPixels(frame, d, at + ImageInstance.CLIP_RECT, x - 1f, y - 1f, right + 1f, bottom + 1f) { px, py, clip, pixel ->
            val shape = boxCoverage(
                px, py, x, y, right, bottom,
                d[at + ImageInstance.RADII], d[at + ImageInstance.RADII + 1],
                d[at + ImageInstance.RADII + 2], d[at + ImageInstance.RADII + 3],
            )
            val cover = shape * clip * opacity
            if (cover <= 0f) return@forPixels
            // Bilinear: the four texels around the point of the source under the pixel's centre.
            val u = (sx + (px - x) / width * sw).coerceIn(u0, u1) - 0.5f
            val v = (sy + (py - y) / height * sh).coerceIn(v0, v1) - 0.5f
            val fu = floor(u)
            val fv = floor(v)
            val wx = u - fu
            val wy = v - fv
            val ix0 = fu.toInt().coerceIn(0, imageWidth - 1)
            val ix1 = (fu.toInt() + 1).coerceIn(0, imageWidth - 1)
            val iy0 = fv.toInt().coerceIn(0, imageHeight - 1)
            val iy1 = (fv.toInt() + 1).coerceIn(0, imageHeight - 1)
            val t00 = 4 * (iy0 * imageWidth + ix0)
            val t10 = 4 * (iy0 * imageWidth + ix1)
            val t01 = 4 * (iy1 * imageWidth + ix0)
            val t11 = 4 * (iy1 * imageWidth + ix1)
            val k = cover / 255f
            fun sample(c: Int): Float {
                val top = (pixels[t00 + c].toInt() and 0xFF) * (1f - wx) + (pixels[t10 + c].toInt() and 0xFF) * wx
                val low = (pixels[t01 + c].toInt() and 0xFF) * (1f - wx) + (pixels[t11 + c].toInt() and 0xFF) * wx
                return (top * (1f - wy) + low * wy) * k
            }
            val a = sample(3)
            if (red < -1f) {
                filtered(d, at + ImageInstance.FILTER, sample(0) / cover, sample(1) / cover, sample(2) / cover, a / cover, cover, target, pixel)
                return@forPixels
            }
            if (a <= 0f) return@forPixels
            if (red < 0f) blend(target, pixel, sample(0), sample(1), sample(2), a) else blend(target, pixel, red * a, green * a, blue * a, a)
        }
    }

    /**
     * Blends a pixel of an image, [r], [g] and [b] multiplied with its alpha [a], after it went
     * through the colour matrix at [m] of [d]: that is for plain colours, so the alpha is taken
     * out before and put in again.
     */
    private fun filtered(d: FloatArray, m: Int, r: Float, g: Float, b: Float, a: Float, cover: Float, target: IntArray, pixel: Int) {
        val plain = if (a > 0f) 1f / a else 0f
        fun channel(row: Int): Float {
            val at = m + 4 * row
            return ((d[at] * r + d[at + 1] * g + d[at + 2] * b) * plain + d[at + 3] * a + d[m + 16 + row]).coerceIn(0f, 1f)
        }
        val alpha = channel(3) * cover
        if (alpha > 0f) blend(target, pixel, channel(0) * alpha, channel(1) * alpha, channel(2) * alpha, alpha)
    }

    // -----------------------------------------------------------------------------------------
    // Triangles
    // -----------------------------------------------------------------------------------------

    /**
     * A triangle as a GPU rasterises it without multisampling: a pixel is in when its centre
     * is inside, and a centre exactly on an edge counts for the top and left edges only, so
     * that two triangles sharing an edge draw each pixel along it once. The colours of the
     * corners, premultiplied, are blended by where the centre lies between them. With a
     * [depth] buffer, so are the corners' depths, and a pixel is drawn only where its depth is
     * no further than the buffer's, which then takes it (WebGPU's `less-equal`). With a
     * [picture] of the store, the colours are multiplied by what it shows there, and a pixel
     * where it shows nothing is left out, depth and all. A [finished] one is lit at each pixel
     * instead ([FinishPixel]), with [picture] as the texture of all its pictures.
     */
    private fun triangle(frame: GpuFrame, index: Int, target: IntArray, depth: FloatArray?, picture: Int = -1, finished: Boolean = false) {
        val instances = if (finished) frame.finishTriangles else if (picture < 0) frame.triangles else frame.pictureTriangles
        val d = instances.data
        val at = index * instances.stride
        val x0 = d[at]
        val y0 = d[at + 1]
        var x1 = d[at + 2]
        var y1 = d[at + 3]
        var x2 = d[at + 4]
        var y2 = d[at + 5]
        var c1 = at + TriangleInstance.COLORS + 4
        var c2 = at + TriangleInstance.COLORS + 8
        val c0 = at + TriangleInstance.COLORS
        val z0 = d[at + TriangleInstance.DEPTHS]
        var z1 = d[at + TriangleInstance.DEPTHS + 1]
        var z2 = d[at + TriangleInstance.DEPTHS + 2]
        // Where the corners' places in the picture are.
        val p0 = at + PictureTriangleInstance.PLACES
        var p1 = p0 + 2
        var p2 = p0 + 4
        var area = (x1 - x0) * (y2 - y0) - (y1 - y0) * (x2 - x0)
        if (area == 0f) return
        if (area < 0f) {
            // The same triangle the other way round, so that inside is where all edges are positive.
            val tx = x1; x1 = x2; x2 = tx
            val ty = y1; y1 = y2; y2 = ty
            val tc = c1; c1 = c2; c2 = tc
            val tz = z1; z1 = z2; z2 = tz
            val tp = p1; p1 = p2; p2 = tp
            area = -area
        }
        // With y downwards and the corners clockwise on screen, a top edge runs right along a
        // row and a left edge runs up.
        val topLeft0 = isTopLeft(x1, y1, x2, y2)
        val topLeft1 = isTopLeft(x2, y2, x0, y0)
        val topLeft2 = isTopLeft(x0, y0, x1, y1)
        val r0 = d[c0] * d[c0 + 3]; val g0 = d[c0 + 1] * d[c0 + 3]; val b0 = d[c0 + 2] * d[c0 + 3]; val a0 = d[c0 + 3]
        val r1 = d[c1] * d[c1 + 3]; val g1 = d[c1 + 1] * d[c1 + 3]; val b1 = d[c1 + 2] * d[c1 + 3]; val a1 = d[c1 + 3]
        val r2 = d[c2] * d[c2 + 3]; val g2 = d[c2 + 1] * d[c2 + 3]; val b2 = d[c2 + 2] * d[c2 + 3]; val a2 = d[c2 + 3]
        val left = min(x0, min(x1, x2))
        val top = min(y0, min(y1, y2))
        val right = max(x0, max(x1, x2))
        val bottom = max(y0, max(y1, y2))
        // The shares of the corners as the instance has them, not turned round.
        val turned = p1 != p0 + 2
        if (finished) finish.begin(d, at)
        forPixels(frame, d, at + TriangleInstance.CLIP_RECT, left, top, right, bottom) { px, py, clip, pixel ->
            val w0 = edge(x1, y1, x2, y2, px, py)
            val w1 = edge(x2, y2, x0, y0, px, py)
            val w2 = edge(x0, y0, x1, y1, px, py)
            if (w0 < 0f || w1 < 0f || w2 < 0f) return@forPixels
            if ((w0 == 0f && !topLeft0) || (w1 == 0f && !topLeft1) || (w2 == 0f && !topLeft2)) return@forPixels
            val l0 = w0 / area
            val l1 = w1 / area
            val l2 = w2 / area
            if (finished) {
                if (!finish.shade(l0, if (turned) l2 else l1, if (turned) l1 else l2) { n, u, v -> look(images!!, picture, d, at, n, u, v) }) return@forPixels
            } else if (picture >= 0) {
                look(
                    images!!, picture, d, at,
                    d[p0] * l0 + d[p1] * l1 + d[p2] * l2, d[p0 + 1] * l0 + d[p1 + 1] * l1 + d[p2 + 1] * l2,
                )
                // Less than half a step of alpha is nothing, however a GPU rounds.
                if (seen[3] < 0.002f) return@forPixels
            }
            if (depth != null) {
                val z = z0 * l0 + z1 * l1 + z2 * l2
                if (z > depth[pixel]) return@forPixels
                depth[pixel] = z
            }
            if (finished) {
                val shown = finish.shown
                blend(target, pixel, shown[0] * clip, shown[1] * clip, shown[2] * clip, shown[3] * clip)
                return@forPixels
            }
            blend(
                target, pixel,
                (r0 * l0 + r1 * l1 + r2 * l2) * clip * seen[0],
                (g0 * l0 + g1 * l1 + g2 * l2) * clip * seen[1],
                (b0 * l0 + b1 * l1 + b2 * l2) * clip * seen[2],
                (a0 * l0 + a1 * l1 + a2 * l2) * clip * seen[3],
            )
        }
        seen.fill(1f)
    }

    // What the picture of the triangle being drawn shows, premultiplied; all 1 without one.
    private val seen = FloatArray(4) { 1f }
    private val finish = FinishPixel()

    /** What picture [n] of the triangle with a finish at [at] of [d] shows, in a texture with several. */
    private fun look(store: ImageStore, id: Int, d: FloatArray, at: Int, n: Int, x: Float, y: Float): FloatArray {
        val how = d[at + FinishTriangleInstance.HOW + n].toInt()
        look(store, id, d, at + FinishTriangleInstance.PARTS + 4 * n, how % 9, how >= 9, x, y)
        return seen
    }

    /** Puts into [seen] what picture [id] shows at ([x], [y]), as the instance at [at] of [d] has it. */
    private fun look(store: ImageStore, id: Int, d: FloatArray, at: Int, x: Float, y: Float) = look(
        store, id, d, at + PictureTriangleInstance.PART,
        d[at + PictureTriangleInstance.REPEATS].toInt(), d[at + PictureTriangleInstance.SMOOTH] > 0f, x, y,
    )

    /** The same of the picture whose part of the texture is at [part] of [d]. */
    private fun look(store: ImageStore, id: Int, d: FloatArray, part: Int, repeats: Int, smooth: Boolean, x: Float, y: Float) {
        val left = d[part].toInt()
        val top = d[part + 1].toInt()
        val width = d[part + 2].toInt()
        val height = d[part + 3].toInt()
        // Bilinear: the four texels around the place, or the one it is in.
        val u = x * width - if (smooth) 0.5f else 0f
        val v = y * height - if (smooth) 0.5f else 0f
        val fu = floor(u)
        val fv = floor(v)
        val wx = if (smooth) u - fu else 0f
        val wy = if (smooth) v - fv else 0f
        val x0 = left + wrap(fu.toInt(), width, repeats % 3)
        val x1 = left + wrap(fu.toInt() + 1, width, repeats % 3)
        val y0 = top + wrap(fv.toInt(), height, repeats / 3)
        val y1 = top + wrap(fv.toInt() + 1, height, repeats / 3)
        val pixels = store.pixels(id)
        val row = store.width(id)
        for (c in 0 until 4) {
            val high = (pixels[4 * (y0 * row + x0) + c].toInt() and 0xFF) * (1f - wx) + (pixels[4 * (y0 * row + x1) + c].toInt() and 0xFF) * wx
            val low = (pixels[4 * (y1 * row + x0) + c].toInt() and 0xFF) * (1f - wx) + (pixels[4 * (y1 * row + x1) + c].toInt() and 0xFF) * wx
            seen[c] = (high * (1f - wy) + low * wy) / 255f
        }
    }

    /** Which of [size] texels [i] is, beyond them as [repeat] says ([PictureTriangleInstance.CLAMP] and so on). */
    private fun wrap(i: Int, size: Int, repeat: Int): Int = when (repeat) {
        PictureTriangleInstance.REPEAT -> i.mod(size)
        PictureTriangleInstance.MIRROR -> i.mod(2 * size).let { if (it < size) it else 2 * size - 1 - it }
        else -> i.coerceIn(0, size - 1)
    }

    // -----------------------------------------------------------------------------------------
    // Shared
    // -----------------------------------------------------------------------------------------

    /**
     * Calls [shade] for each pixel of the box from ([left], [top]) to ([right], [bottom]) that
     * is in the frame and in the clip stored at [clipAt] in [data], with the pixel's centre,
     * how much of it the clip leaves, and its index in the target.
     */
    private inline fun forPixels(
        frame: GpuFrame,
        data: FloatArray,
        clipAt: Int,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        shade: (Float, Float, Float, Int) -> Unit,
    ) {
        val cl = data[clipAt]
        val ct = data[clipAt + 1]
        val cr = data[clipAt + 2]
        val cb = data[clipAt + 3]
        val rounded = data[clipAt + 4] > 0f || data[clipAt + 5] > 0f || data[clipAt + 6] > 0f || data[clipAt + 7] > 0f
        val x0 = max(floor(max(left, cl - 1f)).toInt(), 0)
        val y0 = max(floor(max(top, ct - 1f)).toInt(), 0)
        val x1 = min(ceil(min(right, cr + 1f)).toInt(), frame.width)
        val y1 = min(ceil(min(bottom, cb + 1f)).toInt(), frame.height)
        for (py in y0 until y1) {
            val cy = py + 0.5f
            for (px in x0 until x1) {
                val cx = px + 0.5f
                val clip = if (rounded) {
                    val distance = roundedBox(
                        cx, cy, cl, ct, cr, cb, data[clipAt + 4], data[clipAt + 5], data[clipAt + 6], data[clipAt + 7],
                    )
                    coverage(distance)
                } else {
                    // A clip on whole pixels is all or nothing; one between them covers in part.
                    (min(cx + 0.5f, cr) - max(cx - 0.5f, cl)).coerceIn(0f, 1f) *
                        (min(cy + 0.5f, cb) - max(cy - 0.5f, ct)).coerceIn(0f, 1f)
                }
                if (clip > 0f) shade(cx, cy, clip, py * frame.width + px)
            }
        }
    }

    private companion object {
        /** Below this a shadow's blur is too small to show: its edge is drawn sharp. */
        const val MIN_SIGMA = 0.05f

        /**
         * Signed distance from ([px], [py]) to a box from ([x0], [y0]) to ([x1], [y1]) whose
         * corners are rounded by the given radii, each clamped to half the shorter side.
         * Negative inside.
         */
        fun roundedBox(
            px: Float, py: Float, x0: Float, y0: Float, x1: Float, y1: Float,
            tl: Float, tr: Float, br: Float, bl: Float,
        ): Float {
            val halfWidth = (x1 - x0) / 2f
            val halfHeight = (y1 - y0) / 2f
            val qx = px - (x0 + x1) / 2f
            val qy = py - (y0 + y1) / 2f
            val corner = if (qx < 0f) (if (qy < 0f) tl else bl) else (if (qy < 0f) tr else br)
            val radius = min(corner, min(halfWidth, halfHeight))
            val dx = abs(qx) - halfWidth + radius
            val dy = abs(qy) - halfHeight + radius
            val outside = sqrt(max(dx, 0f) * max(dx, 0f) + max(dy, 0f) * max(dy, 0f))
            return outside + min(max(dx, dy), 0f) - radius
        }

        /** Twice the area of the triangle a, b, p: positive when p is to the right of a to b on screen. */
        fun edge(ax: Float, ay: Float, bx: Float, by: Float, px: Float, py: Float): Float =
            (bx - ax) * (py - ay) - (by - ay) * (px - ax)

        /** Whether the edge from a to b of a clockwise triangle (on screen) is a top or a left one. */
        fun isTopLeft(ax: Float, ay: Float, bx: Float, by: Float): Boolean =
            (ay == by && bx > ax) || by < ay

        /** How much of a pixel lies inside an edge at signed [distance] from its centre. */
        fun coverage(distance: Float): Float = (0.5f - distance).coerceIn(0f, 1f)

        /**
         * How much of the pixel centred at ([px], [py]) a rounded box covers. The distance to
         * the nearest edge says it well where one edge crosses the pixel, and only there: a box
         * thinner than a pixel, an underline, has two, and would come out too heavy. So it is
         * at most the area of the pixel inside the box's rectangle, which is exact for straight
         * edges and corners, while the distance shapes the rounded ones.
         */
        fun boxCoverage(
            px: Float, py: Float, x0: Float, y0: Float, x1: Float, y1: Float,
            tl: Float, tr: Float, br: Float, bl: Float,
        ): Float {
            val area = (min(px + 0.5f, x1) - max(px - 0.5f, x0)).coerceIn(0f, 1f) *
                (min(py + 0.5f, y1) - max(py - 0.5f, y0)).coerceIn(0f, 1f)
            if (area <= 0f) return 0f
            return min(area, coverage(roundedBox(px, py, x0, y0, x1, y1, tl, tr, br, bl)))
        }

        /** Draws a premultiplied colour over pixel [index] of [target] and rounds to eight bits. */
        fun blend(target: IntArray, index: Int, r: Float, g: Float, b: Float, a: Float) {
            val dst = target[index]
            val keep = 1f - a
            val outA = a * 255f + ((dst ushr 24) and 0xFF) * keep
            val outR = r * 255f + ((dst ushr 16) and 0xFF) * keep
            val outG = g * 255f + ((dst ushr 8) and 0xFF) * keep
            val outB = b * 255f + (dst and 0xFF) * keep
            target[index] = (channel(outA) shl 24) or (channel(outR) shl 16) or (channel(outG) shl 8) or channel(outB)
        }

        private fun channel(value: Float): Int = value.roundToInt().coerceIn(0, 255)
    }
}

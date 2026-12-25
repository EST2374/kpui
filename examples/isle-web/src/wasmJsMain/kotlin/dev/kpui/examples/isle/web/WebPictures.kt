// The pictures of the made-up photos, the made-up document and the launcher's icons, which the
// desktop draws with Skia and a phone has.
package dev.kpui.examples.isle.web

import dev.kpui.*
import dev.kpui.examples.apps.gallery.MediaItem
import dev.kpui.examples.apps.gallery.Pixels
import dev.kpui.examples.apps.pdf.SamplePdf
import dev.kpui.examples.apps.toolbox.AppIcon
import kotlin.js.Promise
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.wasm.unsafe.UnsafeWasmMemoryApi
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator

/** A landscape in two colours under a sun, another for each [item]. */
internal fun landscape(item: MediaItem, width: Int, height: Int): Image {
    val hue = (item.id * 47 % 360).toFloat()
    val sky = hsla(hue, 0.55f, 0.72f).argb
    val ground = hsla((hue + 40) % 360, 0.45f, 0.38f).argb
    val sun = 0xFFFFF1B8.toInt()
    val argb = IntArray(width * height)
    for (y in 0 until height) for (x in 0 until width) {
        fun inside(cx: Float, cy: Float, r: Float): Boolean {
            val dx = x + 0.5f - cx * width
            val dy = y + 0.5f - cy * height
            return dx * dx + dy * dy < r * r * height * height
        }
        argb[y * width + x] = when {
            inside(0.72f, 0.28f, 0.12f) -> sun
            inside(0.3f, 1.05f, 0.55f) || inside(0.85f, 1.1f, 0.5f) -> ground
            else -> sky
        }
    }
    return imageOf(Pixels(width, height, argb))
}

/** [pixels] as the browser's renderers want an image: the bytes red, green, blue and alpha, premultiplied. */
internal fun imageOf(pixels: Pixels): Image {
    val out = ByteArray(pixels.argb.size * 4)
    for (i in pixels.argb.indices) {
        val p = pixels.argb[i]
        val a = p ushr 24
        out[4 * i] = ((p shr 16 and 0xff) * a / 255).toByte()
        out[4 * i + 1] = ((p shr 8 and 0xff) * a / 255).toByte()
        out[4 * i + 2] = ((p and 0xff) * a / 255).toByte()
        out[4 * i + 3] = a.toByte()
    }
    return Image(pixels.width, pixels.height, out)
}

/** [icon] as a picture with rounded corners, as a phone hands its icons to the launcher. */
internal fun pictureOf(icon: AppIcon, side: Int): Image {
    // The middle 72 of the 108 units: what a phone shows of an adaptive icon.
    val context = paper(side, side, side / 72f, side / 72f, -18f, -18f)
    round(context, 72f * 0.28f)
    blend(context, icon.from.css, icon.to.css)
    for (layer in icon.layers) drawPath(context, layer.path, layer.stroke ?: 0f, layer.color.css)
    return Image(side, side, bytesOf(context, side, side))
}

private val Color.css: String get() = "rgba(${argb shr 16 and 0xff}, ${argb shr 8 and 0xff}, ${argb and 0xff}, ${(argb ushr 24) / 255f})"

/**
 * A page of the made-up [document], or the part [region] of it, drawn on a canvas of the
 * browser's from the document's lines: each letter in its cell, so that what a search marks
 * lies on the words.
 */
internal fun pdfPicture(document: SamplePdf, page: Int, region: Rect): ImageRequest = object : ImageRequest() {
    override val key: Any = Triple(document.id, page, region)

    override suspend fun load(width: Int, height: Int): Image {
        val size = document.pages[page]
        val partWidth = size.width * region.width
        val partHeight = size.height * region.height
        var scale = max(width / partWidth, height / partHeight)
        val pixels = partWidth * scale * partHeight * scale
        if (pixels > MAX_PIXELS) scale *= sqrt(MAX_PIXELS / pixels)
        val w = max(1, ceil(partWidth * scale).toInt())
        val h = max(1, ceil(partHeight * scale).toInt())
        val context = paper(w, h, w / partWidth, h / partHeight, -size.width * region.x, -size.height * region.y)
        // Links in a link's blue and underlined, as documents mostly set them.
        val links = document.pageLinks(page).flatMap { it.boxes }
        for (box in links) fillRect(context, LINK, box.x, box.y + box.height * 0.9f, box.width, 0.8f)
        for (line in document.lines(page)) {
            line.text.forEachIndexed { index, letter ->
                if (letter == ' ') return@forEachIndexed
                val middle = line.x + (index + 0.5f) * line.advance
                val inLink = links.any { middle >= it.x && middle <= it.x + it.width && line.y + 1f >= it.y && line.y + 1f <= it.y + it.height }
                fillText(context, if (inLink) LINK else INK, "${line.size}px monospace", letter.toString(), middle, line.y + line.size)
            }
        }
        return Image(w, h, bytesOf(context, w, h))
    }
}

private const val MAX_PIXELS = 4_000_000f
private const val INK = "#1b1b1b"
private const val LINK = "#1a56c4"

@OptIn(UnsafeWasmMemoryApi::class)
internal fun bytesOf(context: JsAny, width: Int, height: Int): ByteArray = withScopedMemoryAllocator { allocator ->
    val at = allocator.allocate(width * height * 4)
    copyPixels(wasmMemory, context, at.address.toInt(), width, height)
    val out = ByteArray(width * height * 4)
    for (i in out.indices) out[i] = (at + i).loadByte()
    out
}

/** The bytes of a `Uint8Array`. */
@OptIn(UnsafeWasmMemoryApi::class)
internal fun bytesIn(array: JsAny): ByteArray = withScopedMemoryAllocator { allocator ->
    val out = ByteArray(lengthOf(array))
    val at = allocator.allocate(out.size)
    copyBytes(wasmMemory, array, at.address.toInt())
    for (i in out.indices) out[i] = (at + i).loadByte()
    out
}

private fun lengthOf(array: JsAny): Int = js("array.length")

private fun copyBytes(memory: JsAny, array: JsAny, address: Int) { js("new Uint8Array(memory.buffer).set(array, address)") }

/** The picture in the browser's [file] on a canvas, upright and with no side longer than [side]; null where it is none. */
internal fun drawnWithin(file: JsAny, side: Int): Promise<JsAny?> = js(
    """createImageBitmap(file).then(picture => {
        const scale = Math.min(1, side / Math.max(picture.width, picture.height));
        const paper = new OffscreenCanvas(Math.max(1, Math.round(picture.width * scale)), Math.max(1, Math.round(picture.height * scale)));
        const context = paper.getContext('2d', { willReadFrequently: true });
        context.imageSmoothingQuality = 'high';
        context.drawImage(picture, 0, 0, paper.width, paper.height);
        picture.close();
        return context;
    }, () => null)""",
)

/** What is drawn on the canvas of [context], for the photo editor. */
@OptIn(UnsafeWasmMemoryApi::class)
internal fun pixelsOn(context: JsAny): Pixels {
    val width = widthOf(context)
    val height = heightOf(context)
    val argb = IntArray(width * height)
    // In strips: the memory a page once took it never gives back.
    for (top in 0 until height step STRIP) withScopedMemoryAllocator { allocator ->
        val rows = minOf(STRIP, height - top)
        val at = allocator.allocate(width * rows * 4)
        copyRows(wasmMemory, context, at.address.toInt(), top, width, rows)
        for (i in 0 until width * rows) {
            val abgr = (at + 4 * i).loadInt()
            argb[top * width + i] = (abgr and 0xFF00FF00.toInt()) or (abgr and 0xFF shl 16) or (abgr shr 16 and 0xFF)
        }
    }
    return Pixels(width, height, argb)
}

/** [pixels] as a JPEG file, a `Blob`. */
@OptIn(UnsafeWasmMemoryApi::class)
internal fun jpegOf(pixels: Pixels): Promise<JsAny> {
    val context = newCanvas(pixels.width, pixels.height)
    for (top in 0 until pixels.height step STRIP) withScopedMemoryAllocator { allocator ->
        val rows = minOf(STRIP, pixels.height - top)
        val at = allocator.allocate(pixels.width * rows * 4)
        for (i in 0 until pixels.width * rows) {
            val argb = pixels.argb[top * pixels.width + i]
            (at + 4 * i).storeInt((argb and 0xFF00FF00.toInt()) or (argb and 0xFF shl 16) or (argb shr 16 and 0xFF))
        }
        putRows(wasmMemory, context, at.address.toInt(), top, pixels.width, rows)
    }
    return blobOf(context)
}

private const val STRIP = 256

private fun newCanvas(width: Int, height: Int): JsAny = js("new OffscreenCanvas(width, height).getContext('2d', { willReadFrequently: true })")

private fun copyRows(memory: JsAny, context: JsAny, address: Int, top: Int, width: Int, height: Int) {
    js("new Uint8Array(memory.buffer).set(context.getImageData(0, top, width, height).data, address)")
}

private fun putRows(memory: JsAny, context: JsAny, address: Int, top: Int, width: Int, height: Int) {
    js("context.putImageData(new ImageData(new Uint8ClampedArray(memory.buffer.slice(address, address + width * height * 4)), width, height), 0, top)")
}

private fun blobOf(context: JsAny): Promise<JsAny> = js("context.canvas.convertToBlob({ type: 'image/jpeg', quality: 0.92 })")

/** The JPEG file [blob] with [part], a part of such a file, as its first. */
@OptIn(UnsafeWasmMemoryApi::class)
internal fun jpegWith(blob: JsAny, part: ByteArray): JsAny = withScopedMemoryAllocator { allocator ->
    val at = allocator.allocate(part.size)
    for (i in part.indices) (at + i).storeByte(part[i])
    jsJpegWith(wasmMemory, blob, at.address.toInt(), part.size)
}

private fun jsJpegWith(memory: JsAny, blob: JsAny, address: Int, size: Int): JsAny =
    js("new Blob([blob.slice(0, 2), memory.buffer.slice(address, address + size), blob.slice(2)], { type: 'image/jpeg' })")

/** A picture out of the video in the browser's [file], covering [width] × [height] pixels or at its own size, on a canvas; null where it cannot be played. */
internal fun firstPictureOf(file: JsAny, width: Int, height: Int): Promise<JsAny?> = js(
    """new Promise(done => {
        const video = document.createElement('video'), address = URL.createObjectURL(file);
        const answer = context => {
            clearTimeout(late);
            video.onloadeddata = video.onseeked = video.onerror = null;
            video.removeAttribute('src');
            video.load();
            URL.revokeObjectURL(address);
            done(context);
        };
        const late = setTimeout(() => answer(null), 10000);
        video.muted = true;
        video.playsInline = true;
        video.preload = 'auto';
        video.onerror = () => answer(null);
        // The very first picture is often black.
        video.onloadeddata = () => { video.currentTime = Math.min(1, (video.duration || 0) / 2); };
        video.onseeked = () => {
            const scale = Math.min(1, Math.max(width / video.videoWidth, height / video.videoHeight));
            if (!(scale > 0)) return answer(null);
            const paper = new OffscreenCanvas(Math.max(1, Math.round(video.videoWidth * scale)), Math.max(1, Math.round(video.videoHeight * scale)));
            const context = paper.getContext('2d', { willReadFrequently: true });
            context.drawImage(video, 0, 0, paper.width, paper.height);
            answer(context);
        };
        video.src = address;
    })""",
)

private fun copyPixels(memory: JsAny, context: JsAny, address: Int, width: Int, height: Int) {
    js("new Uint8Array(memory.buffer, address, width * height * 4).set(context.getImageData(0, 0, width, height).data)")
}

/** A white canvas whose units are the page's points, moved to the part wanted. */
private fun paper(width: Int, height: Int, scaleX: Float, scaleY: Float, x: Float, y: Float): JsAny = js(
    """(() => {
        const context = new OffscreenCanvas(width, height).getContext('2d', { willReadFrequently: true });
        context.fillStyle = '#fff';
        context.fillRect(0, 0, width, height);
        context.scale(scaleX, scaleY);
        context.translate(x, y);
        context.textAlign = 'center';
        return context;
    })()""",
)

private fun fillRect(context: JsAny, color: String, x: Float, y: Float, width: Float, height: Float) {
    js("{ context.fillStyle = color; context.fillRect(x, y, width, height); }")
}

private fun fillText(context: JsAny, color: String, font: String, text: String, x: Float, y: Float) {
    js("{ context.fillStyle = color; context.font = font; context.fillText(text, x, y); }")
}

/** Fills the whole icon, blending from the top left to the bottom right. */
private fun blend(context: JsAny, from: String, to: String) {
    js("{ const g = context.createLinearGradient(18, 18, 90, 90); g.addColorStop(0, from); g.addColorStop(1, to); context.fillStyle = g; context.fillRect(0, 0, 108, 108); }")
}

/** Fills the SVG path [path], or draws it as a line [stroke] wide. */
private fun drawPath(context: JsAny, path: String, stroke: Float, color: String) {
    js(
        """{
            const shape = new Path2D(path);
            context.lineWidth = stroke;
            context.lineCap = context.lineJoin = 'round';
            context.fillStyle = context.strokeStyle = color;
            if (stroke > 0) context.stroke(shape); else context.fill(shape);
        }""",
    )
}

/** Leaves only the shown square of an icon, its corners cut by [radius]; what lies outside is empty. */
private fun round(context: JsAny, radius: Float) {
    js("{ context.clearRect(0, 0, 108, 108); context.beginPath(); context.roundRect(18, 18, 72, 72, radius); context.clip(); }")
}

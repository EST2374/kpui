package dev.kpui.examples.messenger

import dev.kpui.Image
import dev.kpui.examples.apps.gallery.PhotoHead
import dev.kpui.examples.messenger.web.arrayOf
import dev.kpui.examples.messenger.web.bytesIn
import kotlinx.coroutines.await
import kotlin.js.Promise
import kotlin.math.max
import kotlin.math.roundToInt

// Pictures and videos as a browser reads and writes them: it decodes, on a canvas of its own, and
// answers later. A picture of the page is its pixels, red, green, blue and alpha, premultiplied.

internal actual suspend fun readPicture(bytes: ByteArray, width: Int, height: Int): Image? {
    if (pictureType(bytes) == null) return null
    val (wide, high) = pictureSize(bytes)
    if (wide.toLong() * high > MOST_PIXELS) return null
    // Known or not, no side of it has to be longer than what is asked for; the browser says no to what it can't hold.
    val canvas = jsDecoded(arrayOf(bytes), width, height).await<JsAny?>() ?: return null
    return Image(jsWidth(canvas), jsHeight(canvas), premultiplied(bytesIn(jsPixels(canvas))))
}

internal actual suspend fun writePicture(image: Image, side: Int, exact: Boolean): Encoded {
    val pixels = image.platformImage as? ByteArray ?: error("This picture has no pixels to write")
    val clear = (3 until pixels.size step 4).any { pixels[it] != OPAQUE }
    val part = side.toFloat() / max(image.width, image.height)
    val width = if (part < 1f) max(1, (image.width * part).roundToInt()) else image.width
    val height = if (part < 1f) max(1, (image.height * part).roundToInt()) else image.height
    val png = exact || clear
    val type = if (png) "image/png" else "image/jpeg"
    val file = jsEncoded(arrayOf(if (clear) straight(pixels) else pixels), image.width, image.height, width, height, type, QUALITY).await<JsAny>()
    return Encoded(bytesIn(file), type, width, height)
}

internal actual suspend fun videoStill(bytes: ByteArray): VideoStill? {
    val found = jsVideoStill(arrayOf(bytes), STILL_AT_MILLIS / 1000.0).await<JsAny?>() ?: return null
    val canvas = jsStillCanvas(found)
    val image = Image(jsWidth(canvas), jsHeight(canvas), bytesIn(jsPixels(canvas)))
    return VideoStill(image, image.width, image.height, jsStillMillis(found).toLong())
}

/** How many pixels the picture in [bytes] says it has, each way; 0 where its first bytes don't say. */
internal fun pictureSize(bytes: ByteArray): Pair<Int, Int> {
    fun at(index: Int) = if (index < bytes.size) bytes[index].toInt() and 0xFF else 0
    fun little(index: Int, count: Int) = (0 until count).fold(0) { sum, i -> sum or (at(index + i) shl (8 * i)) }
    return when (pictureType(bytes)) {
        "image/gif" -> little(6, 2) to little(8, 2)
        "image/webp" -> when (bytes.decodeToString(12, minOf(16, bytes.size))) {
            "VP8X" -> little(24, 3) + 1 to little(27, 3) + 1
            "VP8L" -> (little(21, 4) and 0x3FFF) + 1 to ((little(21, 4) ushr 14) and 0x3FFF) + 1
            "VP8 " -> (little(26, 2) and 0x3FFF) to (little(28, 2) and 0x3FFF)
            else -> 0 to 0
        }
        else -> PhotoHead.of(bytes.copyOf(minOf(bytes.size, PhotoHead.BYTES))).let { it.width to it.height }
    }
}

private const val OPAQUE: Byte = -1
private const val QUALITY = 0.86

// As the browser hands pixels out: each colour as it is, whatever shows through.
private fun premultiplied(pixels: ByteArray): ByteArray {
    for (i in 0 until pixels.size step 4) {
        val alpha = pixels[i + 3].toInt() and 0xFF
        if (alpha == 255) continue
        for (c in 0 until 3) pixels[i + c] = ((pixels[i + c].toInt() and 0xFF) * alpha / 255).toByte()
    }
    return pixels
}

private fun straight(pixels: ByteArray): ByteArray {
    val out = pixels.copyOf()
    for (i in 0 until out.size step 4) {
        val alpha = out[i + 3].toInt() and 0xFF
        if (alpha == 255 || alpha == 0) continue
        for (c in 0 until 3) out[i + c] = minOf(255, (out[i + c].toInt() and 0xFF) * 255 / alpha).toByte()
    }
    return out
}

/** The picture in [bytes] on a canvas, upright, so that it covers [width] × [height] pixels or whole where it is smaller; null where the browser can't read it. */
private fun jsDecoded(bytes: JsAny, width: Int, height: Int): Promise<JsAny?> = js(
    """createImageBitmap(new Blob([bytes])).then(picture => {
        const scale = Math.min(1, Math.max(width / picture.width, height / picture.height));
        const paper = new OffscreenCanvas(Math.max(1, Math.round(picture.width * scale)), Math.max(1, Math.round(picture.height * scale)));
        const context = paper.getContext('2d', { willReadFrequently: true });
        context.imageSmoothingQuality = 'high';
        context.drawImage(picture, 0, 0, paper.width, paper.height);
        picture.close();
        return paper;
    }).catch(() => null)""",
)

private fun jsWidth(canvas: JsAny): Int = js("canvas.width")

private fun jsHeight(canvas: JsAny): Int = js("canvas.height")

private fun jsPixels(canvas: JsAny): JsAny = js("new Uint8Array(canvas.getContext('2d').getImageData(0, 0, canvas.width, canvas.height).data.buffer)")

/** The [pixels] of a picture [fromWidth] × [fromHeight] as a file of [type], [width] × [height] pixels: a `Uint8Array`. */
private fun jsEncoded(pixels: JsAny, fromWidth: Int, fromHeight: Int, width: Int, height: Int, type: String, quality: Double): Promise<JsAny> = js(
    """(() => {
        const whole = new OffscreenCanvas(fromWidth, fromHeight);
        whole.getContext('2d').putImageData(new ImageData(new Uint8ClampedArray(pixels.buffer, pixels.byteOffset, pixels.length), fromWidth, fromHeight), 0, 0);
        let paper = whole;
        if (width !== fromWidth || height !== fromHeight) {
            paper = new OffscreenCanvas(width, height);
            const context = paper.getContext('2d');
            context.imageSmoothingQuality = 'high';
            context.drawImage(whole, 0, 0, width, height);
        }
        return paper.convertToBlob({ type, quality }).then(file => file.arrayBuffer()).then(buffer => new Uint8Array(buffer));
    })()""",
)

/** What the video in [bytes] shows at [second], or at its start where it is shorter, with how long it plays; null where the browser can't play it. */
private fun jsVideoStill(bytes: JsAny, second: Double): Promise<JsAny?> = js(
    """new Promise(done => {
        const video = document.createElement('video'), address = URL.createObjectURL(new Blob([bytes]));
        const answer = found => {
            clearTimeout(late);
            video.onloadeddata = video.onseeked = video.onerror = null;
            video.removeAttribute('src');
            video.load();
            URL.revokeObjectURL(address);
            done(found);
        };
        const late = setTimeout(() => answer(null), 10000);
        video.muted = true;
        video.playsInline = true;
        video.preload = 'auto';
        video.onerror = () => answer(null);
        video.onloadeddata = () => { video.currentTime = video.duration > second ? second : 0; };
        video.onseeked = () => {
            if (!video.videoWidth || !video.videoHeight) return answer(null);
            const paper = new OffscreenCanvas(video.videoWidth, video.videoHeight);
            paper.getContext('2d', { willReadFrequently: true }).drawImage(video, 0, 0);
            answer({ paper, millis: Number.isFinite(video.duration) ? Math.round(video.duration * 1000) : 0 });
        };
        video.src = address;
    })""",
)

private fun jsStillCanvas(found: JsAny): JsAny = js("found.paper")

private fun jsStillMillis(found: JsAny): Double = js("found.millis")

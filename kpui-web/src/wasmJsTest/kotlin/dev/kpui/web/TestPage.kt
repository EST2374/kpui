package dev.kpui.web

import kotlinx.coroutines.await
import kotlin.js.Promise

// What the tests ask of the test server (karma.config.d/kpui.js) and of the browser: fonts,
// the JVM's screenshots, and somewhere to keep the pictures drawn.

private fun fetchJson(url: String): Promise<JsAny> = js("fetch(url).then(r => r.json())")

private fun fontUrl(list: JsAny, index: Int): String = js("list[index].url")

private fun fontIndex(list: JsAny, index: Int): Int = js("list[index].index")

private var testFonts: WebFonts? = null

/** The fonts of the machine that the JVM's screenshots were drawn in, registered once. */
internal suspend fun machineFonts(): WebFonts {
    testFonts?.let { return it }
    val fonts = WebFonts()
    // The JVM draws what none of these fonts has as a box, and the browser's own fonts would
    // draw it, differently on every machine; so these tests leave them out.
    fonts.browserFallback = false
    val list = fetchJson("/kpui/fonts").await<JsAny>()
    for (i in 0 until jsLength(list)) fonts.load(fontUrl(list, i), fontIndex(list, i))
    testFonts = fonts
    return fonts
}

/** A picture as [width] by [height] ARGB values, row after row. */
internal class Picture(val width: Int, val height: Int, val argb: IntArray)

/**
 * Fetches and decodes a PNG of 8-bit RGB or RGBA, not interlaced, as the JVM writes its
 * screenshots. Decoded here rather than by the browser, whose decoders convert colours
 * differently in its modes (a headless Chrome without a GPU gives other values).
 */
private fun decodePng(url: String): Promise<JsAny?> = js(
    """(async () => {
        const r = await fetch(url);
        if (!r.ok) return null;
        const bytes = new Uint8Array(await r.arrayBuffer());
        const view = new DataView(bytes.buffer);
        let width = 0, height = 0, channels = 0;
        const data = [];
        for (let at = 8; at < bytes.length;) {
            const length = view.getUint32(at);
            const type = String.fromCharCode(...bytes.subarray(at + 4, at + 8));
            const body = bytes.subarray(at + 8, at + 8 + length);
            if (type === 'IHDR') {
                width = view.getUint32(at + 8);
                height = view.getUint32(at + 12);
                if (body[8] !== 8 || body[12] !== 0 || (body[9] !== 2 && body[9] !== 6)) throw new Error(url + ': unsupported PNG');
                channels = body[9] === 6 ? 4 : 3;
            } else if (type === 'IDAT') {
                data.push(body);
            }
            at += 12 + length;
        }
        const raw = new Uint8Array(await new Response(new Blob(data).stream().pipeThrough(new DecompressionStream('deflate'))).arrayBuffer());
        const stride = width * channels;
        const pixels = new Uint8Array(stride * height);
        for (let y = 0; y < height; y++) {
            const filter = raw[y * (stride + 1)];
            const line = raw.subarray(y * (stride + 1) + 1, (y + 1) * (stride + 1));
            const out = y * stride;
            for (let x = 0; x < stride; x++) {
                const a = x >= channels ? pixels[out + x - channels] : 0;
                const b = y > 0 ? pixels[out - stride + x] : 0;
                const c = x >= channels && y > 0 ? pixels[out - stride + x - channels] : 0;
                let v = line[x];
                if (filter === 1) v += a;
                else if (filter === 2) v += b;
                else if (filter === 3) v += (a + b) >> 1;
                else if (filter === 4) {
                    const p = a + b - c, pa = Math.abs(p - a), pb = Math.abs(p - b), pc = Math.abs(p - c);
                    v += pa <= pb && pa <= pc ? a : pb <= pc ? b : c;
                }
                pixels[out + x] = v & 255;
            }
        }
        const argb = new Int32Array(width * height);
        for (let i = 0; i < argb.length; i++) {
            const p = i * channels;
            const alpha = channels === 4 ? pixels[p + 3] : 255;
            argb[i] = (alpha << 24) | (pixels[p] << 16) | (pixels[p + 1] << 8) | pixels[p + 2];
        }
        return { width, height, argb };
    })()""",
)

private fun pictureWidth(picture: JsAny): Int = js("picture.width")
private fun pictureHeight(picture: JsAny): Int = js("picture.height")
private fun pictureArgb(picture: JsAny): JsAny = js("picture.argb")

/** The JVM's screenshot [name] (`screenshots/<name>.png`), or null if there is none. */
internal suspend fun screenshot(name: String): Picture? {
    val picture = decodePng("/kpui/screenshot/$name.png").await<JsAny?>() ?: return null
    val argb = pictureArgb(picture)
    return Picture(pictureWidth(picture), pictureHeight(picture), IntArray(jsLength(argb)) { jsInt(argb, it) })
}

private fun newInts(size: Int): JsAny = js("new Int32Array(size)")
private fun setInt(array: JsAny, index: Int, value: Int): Unit = js("array[index] = value")

private fun postPng(name: String, width: Int, height: Int, argb: JsAny): Promise<JsAny?> = js(
    """(() => {
        const canvas = new OffscreenCanvas(width, height);
        const context = canvas.getContext('2d');
        const image = context.createImageData(width, height);
        for (let i = 0; i < argb.length; i++) {
            const c = argb[i];
            image.data[4 * i] = (c >>> 16) & 255;
            image.data[4 * i + 1] = (c >>> 8) & 255;
            image.data[4 * i + 2] = c & 255;
            image.data[4 * i + 3] = (c >>> 24) & 255;
        }
        context.putImageData(image, 0, 0);
        return canvas.convertToBlob({ type: 'image/png' })
            .then(blob => fetch('/kpui/picture/' + name, { method: 'POST', body: blob }))
            .then(() => null);
    })()""",
)

/** Keeps [argb] (opaque) as `kpui-web/build/web-gallery/<name>.png`. */
internal suspend fun keepPicture(name: String, width: Int, height: Int, argb: IntArray) {
    val array = newInts(argb.size)
    for (i in argb.indices) setInt(array, i, argb[i])
    postPng("$name.png", width, height, array).await<JsAny?>()
}

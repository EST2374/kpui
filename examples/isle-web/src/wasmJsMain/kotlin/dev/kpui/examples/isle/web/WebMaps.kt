// What the maps app asks of a phone or a computer, done by the browser: requests to the servers,
// drawing a tile, and where the user is.
package dev.kpui.examples.isle.web

import dev.kpui.Image
import dev.kpui.PermissionAnswer
import dev.kpui.PermissionRequest
import dev.kpui.PermissionState
import dev.kpui.PlatformRequest
import dev.kpui.SettingsStore
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.maps.GeoLink
import dev.kpui.examples.apps.maps.GeoPoint
import dev.kpui.examples.apps.maps.HttpAnswer
import dev.kpui.examples.apps.maps.MapFix
import dev.kpui.examples.apps.maps.MapHttp
import dev.kpui.examples.apps.maps.MapsModel
import dev.kpui.examples.apps.maps.MapsPlatform
import dev.kpui.examples.apps.maps.SampleMapServer
import dev.kpui.examples.apps.maps.SampleTown
import dev.kpui.examples.apps.maps.TilePicture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.await
import java.io.IOException
import kotlin.js.Promise
import kotlin.wasm.unsafe.UnsafeWasmMemoryApi
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator

/** The maps app on the real map, or with [sample] on its made-up island, which asks no server. */
internal fun mapsModel(settings: SettingsStore, sample: Boolean, asker: PlatformAsker): MapsModel {
    if (!sample) return MapsModel(BrowserHttp, settings = settings, platform = BrowserMaps, asker = BrowserLocation)
    // The island lies where the equator meets the first meridian, in the middle of the world's square.
    return MapsModel(SampleMapServer().apply { gzips = false }, settings = SettingsStore.inMemory(mapOf("camera" to "0.5\t0.5\t15.0")), platform = SampleMaps, asker = asker)
}

/**
 * The servers' answers through the browser, which keeps them as long as they allow: the app
 * needs no store of its own here. A page may not say who it is in `User-Agent`; the browser
 * names the page in `Referer`, which the servers' terms take instead. Of what the app wants to
 * send with a request only `Accept` goes along: for anything else the browser would ask the
 * server first whether it may, and it unpacks answers by itself.
 */
internal object BrowserHttp : MapHttp {
    override suspend fun get(url: String, headers: Map<String, String>): HttpAnswer {
        val answer = try {
            jsGet(url, headers["Accept"] ?: "*/*").await<JsAny>()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // The browser says no more than that there is no answer.
            throw IOException("No answer from $url")
        }
        return HttpAnswer(status(answer), bytesOf(answer))
    }
}

/** The browser as the maps app's platform. */
private open class WebMaps : MapsPlatform {
    override fun follow(onFix: (MapFix) -> Unit): AutoCloseable {
        val watch = watchPosition { latitude, longitude, accuracy, heading, speed ->
            onFix(MapFix(GeoPoint(latitude, longitude), accuracy.toFloat(), heading.known(), speed.known()))
        }
        return AutoCloseable { clearWatch(watch) }
    }

    // JavaScript hands on what the device does not know as NaN.
    private fun Double.known(): Float? = if (isNaN()) null else toFloat()

    /** A page can hand a place to no other app, so OpenStreetMap's own page shows it. */
    override fun open(link: String): Boolean {
        val point = GeoLink.parse(link)?.point
        openAddress(if (point == null) link else "https://www.openstreetmap.org/?mlat=${point.latitude}&mlon=${point.longitude}#map=17/${point.latitude}/${point.longitude}")
        return true
    }

    override val drawTiles: (TilePicture) -> Image? = ::drawTile
}

private object BrowserMaps : WebMaps()

/** On the island the user stands beside the town hall. */
private object SampleMaps : WebMaps() {
    override fun follow(onFix: (MapFix) -> Unit): AutoCloseable {
        onFix(MapFix(SampleTown.point(-260.0, -180.0), accuracy = 15f))
        return AutoCloseable {}
    }
}

/** Asks the browser whether the page may know where the user is; the browser asks the user. */
private object BrowserLocation : PlatformAsker {
    @Suppress("UNCHECKED_CAST")
    override suspend fun <A> ask(request: PlatformRequest<A>): A {
        check(request is PermissionRequest) { "The maps app asks for the location only, not $request" }
        val state = when (jsLocationState(request.ask).await<JsString>().toString()) {
            "granted" -> PermissionState.Granted
            "denied" -> PermissionState.DeniedForGood
            else -> PermissionState.Denied
        }
        return PermissionAnswer(request.permissions.associateWith { state }) as A
    }

    /** A page cannot open the browser's settings. */
    override suspend fun openSettings() {}
}

/**
 * Draws one tile of the vector map with a canvas of the browser's: what [picture] lists, in its
 * order. A tile has thousands of points and hundreds of shapes, so they cross into JavaScript in
 * one piece and in one call, and the picture comes back the same way.
 */
@OptIn(UnsafeWasmMemoryApi::class)
internal fun drawTile(picture: TilePicture): Image = withScopedMemoryAllocator { allocator ->
    val side = picture.pixels
    val list = allocator.allocate(4 * picture.shapes.sumOf { SHAPE + it.ends.size + it.coords.size })
    var at = list
    fun put(bits: Int) {
        at.storeInt(bits)
        at += 4
    }
    for (shape in picture.shapes) {
        put(shape.fill?.argb ?: 0)
        put(shape.stroke?.argb ?: 0)
        put(shape.width.toRawBits())
        put(shape.dash.toRawBits())
        put(if (shape.closed) 1 else 0)
        put(shape.ends.size)
        for (end in shape.ends) put(end)
        for (coord in shape.coords) put(coord.toRawBits())
    }
    val context = tilePaper(side, picture.background.argb)
    drawShapes(wasmMemory, context, list.address.toInt() / 4, picture.shapes.size)
    for (text in picture.texts) drawName(context, text.text, text.x, text.y, text.angle, text.size, text.color.argb, text.halo.argb)
    Image(side, side, bytesOf(context, side, side))
}

/** How many numbers of a shape stand before its outlines. */
private const val SHAPE = 6

private fun tilePaper(side: Int, background: Int): JsAny = js(
    """(() => {
        const context = new OffscreenCanvas(side, side).getContext('2d', { willReadFrequently: true, alpha: false });
        context.fillStyle = '#' + (background & 0xffffff).toString(16).padStart(6, '0');
        context.fillRect(0, 0, side, side);
        context.lineJoin = 'round';
        context.textAlign = 'center';
        context.textBaseline = 'middle';
        return context;
    })()""",
)

private fun drawShapes(memory: JsAny, context: JsAny, start: Int, count: Int) {
    js(
        """{
            const whole = new Int32Array(memory.buffer), real = new Float32Array(memory.buffer);
            const css = (c) => 'rgba(' + (c >> 16 & 255) + ',' + (c >> 8 & 255) + ',' + (c & 255) + ',' + (c >>> 24) / 255 + ')';
            let at = start;
            for (let i = 0; i < count; i++) {
                const fill = whole[at], stroke = whole[at + 1], width = real[at + 2], dash = real[at + 3];
                const closed = whole[at + 4] === 1, outlines = whole[at + 5];
                at += 6;
                let end = at;
                at += outlines;
                context.beginPath();
                for (let n = 0, point = 0; n < outlines; n++, end++) {
                    context.moveTo(real[at], real[at + 1]);
                    at += 2;
                    for (point++; point < whole[end]; point++, at += 2) context.lineTo(real[at], real[at + 1]);
                    if (closed) context.closePath();
                }
                if (fill !== 0) {
                    context.fillStyle = css(fill);
                    context.fill();
                }
                if (stroke !== 0) {
                    context.strokeStyle = css(stroke);
                    context.lineWidth = width;
                    // Streets end and bend round; a dashed line's dashes are cut straight.
                    context.lineCap = dash > 0 || closed ? 'butt' : 'round';
                    context.setLineDash(dash > 0 ? [dash, dash] : []);
                    context.stroke();
                }
            }
        }""",
    )
}

/** Writes [text] with its middle on [x], [y], over a rim of [halo] that keeps it apart from the lines under it. */
private fun drawName(context: JsAny, text: String, x: Float, y: Float, angle: Float, size: Float, color: Int, halo: Int) {
    js(
        """{
            const css = (c) => 'rgba(' + (c >> 16 & 255) + ',' + (c >> 8 & 255) + ',' + (c & 255) + ',' + (c >>> 24) / 255 + ')';
            context.save();
            context.translate(x, y);
            context.rotate(angle * Math.PI / 180);
            context.font = size + 'px Inter, "Noto Sans", system-ui, sans-serif';
            context.setLineDash([]);
            context.lineWidth = size * 0.28;
            context.strokeStyle = css(halo);
            context.strokeText(text, 0, 0);
            context.fillStyle = css(color);
            context.fillText(text, 0, 0);
            context.restore();
        }""",
    )
}

private fun jsGet(url: String, accept: String): Promise<JsAny> = js(
    "fetch(url, { headers: { Accept: accept } }).then(async r => ({ status: r.status, bytes: new Uint8Array(await r.arrayBuffer()) }))",
)

private fun status(answer: JsAny): Int = js("answer.status")

private fun size(answer: JsAny): Int = js("answer.bytes.length")

@OptIn(UnsafeWasmMemoryApi::class)
private fun bytesOf(answer: JsAny): ByteArray = withScopedMemoryAllocator { allocator ->
    val out = ByteArray(size(answer))
    val at = allocator.allocate(out.size)
    copyAnswer(wasmMemory, answer, at.address.toInt())
    for (i in out.indices) out[i] = (at + i).loadByte()
    out
}

private fun copyAnswer(memory: JsAny, answer: JsAny, address: Int) {
    js("new Uint8Array(memory.buffer).set(answer.bytes, address)")
}

private fun watchPosition(onFix: (latitude: Double, longitude: Double, accuracy: Double, heading: Double, speed: Double) -> Unit): Int = js(
    """navigator.geolocation.watchPosition(
        ({ coords: c }) => onFix(c.latitude, c.longitude, c.accuracy, c.heading ?? NaN, c.speed ?? NaN),
        () => {},
        { enableHighAccuracy: true, maximumAge: 5000 },
    )""",
)

private fun clearWatch(watch: Int) { js("navigator.geolocation.clearWatch(watch)") }

/** `granted`, `denied` or `prompt`; with [ask] the user is asked where nothing is decided yet. */
private fun jsLocationState(ask: Boolean): Promise<JsString> = js(
    """(async () => {
        if (!navigator.geolocation) return 'denied';
        const state = async () => (await navigator.permissions.query({ name: 'geolocation' })).state;
        if (!ask) return state();
        // Asking is reading the position once; that it cannot be found now is no refusal.
        return new Promise(done => navigator.geolocation.getCurrentPosition(
            () => done('granted'),
            async (error) => done(error.code !== 1 ? 'granted' : await state() === 'denied' ? 'denied' : 'prompt'),
            { maximumAge: 60000, timeout: 10000 },
        ));
    })()""",
)

package dev.kpui.web

import dev.kpui.ThemeManager
import dev.kpui.ThemeMode
import dev.kpui.examples.gallery.GalleryView
import dev.kpui.gpu.GlyphAtlas
import dev.kpui.gpu.GpuFrame
import dev.kpui.gpu.ImageStore
import dev.kpui.gpu.SceneBatcher
import kotlinx.coroutines.await
import kotlinx.coroutines.test.runTest
import kotlin.js.Promise
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.minutes

/**
 * What a gallery frame costs in the browser (roadmap M10, part 4), measured as
 * `examples/native --bench` measures it on the native desktop, so the two can be set side by
 * side: the gallery at 1100 × 760 and twice its resolution, drawn frame after frame, with the
 * CPU reference (what a browser with neither WebGPU nor WebGL 2 shows), with WebGPU and with
 * WebGL 2 (what a browser without WebGPU shows), each GPU frame waiting until the GPU is done.
 *
 * It runs only under `./gradlew :kpui-web:bench`, which opens a Chrome window: a headless
 * Chrome draws WebGPU on SwiftShader, whose times say nothing about a visitor's browser. In the
 * ordinary test run it returns at once. The numbers go to the console as `WEB BENCH` lines and
 * to `kpui-web/build/results/gallery-bench.json`.
 */
class GalleryBenchTest {
    @Test
    fun galleryFrames() = runTest(timeout = 30.minutes) {
        if (!jsBenchRequested()) return@runTest
        ThemeManager.mode = ThemeMode.Light
        val fonts = machineFonts()
        val host = HeadlessWindow(fonts, WIDTH, HEIGHT, scale = SCALE) { GalleryView() }
        val results = StringBuilder()
        try {
            host.render()

            // The CPU reference: layout, paint, batching and the pipelines run on the CPU.
            val cpu = DoubleArray(CPU_FRAMES)
            for (i in cpu.indices) {
                val start = jsNow()
                host.renderFrame()
                cpu[i] = jsNow() - start
            }
            report(results, "cpu", "the CPU reference", cpu)

            val gpu = assertNotNull(WebGpuContext.create(), "no WebGPU adapter (Chrome needs --enable-unsafe-webgpu)")
            val adapter = jsAdapterName().await<JsString>().toString()
            val atlas = GlyphAtlas(WebGlyphRasterizer(fonts), paths = WebPathRasterizer())
            val images = ImageStore { it.platformImage as? ByteArray }
            val batcher = SceneBatcher(atlas, images)
            val renderer = WebGpuRenderer(gpu, atlas, images)
            val target = OffscreenTarget(gpu, host.pixelWidth, host.pixelHeight)
            val frame = GpuFrame()
            val white = floatArrayOf(1f, 1f, 1f, 1f)
            val total = DoubleArray(GPU_FRAMES)
            val draw = DoubleArray(GPU_FRAMES)
            val submit = DoubleArray(GPU_FRAMES)
            val wait = DoubleArray(GPU_FRAMES)
            try {
                // As on the native desktop: each frame lays out and paints the window again,
                // batches, records and submits the draw calls, and waits for the GPU.
                suspend fun gpuFrame(i: Int) {
                    val t0 = jsNow()
                    val scene = host.window.draw(WIDTH.toFloat(), HEIGHT.toFloat(), SCALE)
                    val t1 = jsNow()
                    batcher.batch(scene, SCALE, host.pixelWidth, host.pixelHeight, frame)
                    renderer.render(frame, target, white)
                    val t2 = jsNow()
                    jsWorkDone(gpu.queue).await<JsAny?>()
                    val t3 = jsNow()
                    if (i >= 0) {
                        total[i] = t3 - t0
                        draw[i] = t1 - t0
                        submit[i] = t2 - t1
                        wait[i] = t3 - t2
                    }
                }
                // The first frame uploads the atlas and builds the pipelines; WebGPU only logs
                // what it rejects, so that frame fails here if anything was.
                gpu.checked {
                    batcher.batch(host.window.draw(WIDTH.toFloat(), HEIGHT.toFloat(), SCALE), SCALE, host.pixelWidth, host.pixelHeight, frame)
                    renderer.render(frame, target, white)
                }
                repeat(WARM_UP) { gpuFrame(-1) }
                for (i in 0 until GPU_FRAMES) gpuFrame(i)
                report(results, "webgpu", "WebGPU ($adapter)", total)
                report(results, "webgpu-draw", "  of it Window.draw (layout and paint)", draw)
                report(results, "webgpu-submit", "  of it batching, uploads and submitting", submit)
                report(results, "webgpu-wait", "  of it waiting for the GPU", wait)

                // A page does not wait for each frame: it submits and returns to the event loop.
                // Frames submitted back to back, with one wait at the end of each run of
                // [RUN], show what a frame costs once the round trip to the GPU process
                // overlaps. Long runs, since Firefox answers the wait only every 100 ms.
                val pipelined = DoubleArray(RUNS)
                for (run in pipelined.indices) {
                    val start = jsNow()
                    repeat(RUN) {
                        batcher.batch(host.window.draw(WIDTH.toFloat(), HEIGHT.toFloat(), SCALE), SCALE, host.pixelWidth, host.pixelHeight, frame)
                        renderer.render(frame, target, white)
                    }
                    jsWorkDone(gpu.queue).await<JsAny?>()
                    pipelined[run] = (jsNow() - start) / RUN
                }
                report(results, "webgpu-pipelined", "WebGPU, $RUN frames per wait", pipelined)
            } finally {
                target.close()
                renderer.close()
                gpu.close()
            }
            val glAdapter = webGl(host, fonts, results)
            jsKeepResult(
                "gallery-bench.json",
                "{\"size\": \"${WIDTH}x$HEIGHT at ${SCALE}x\", \"userAgent\": \"${jsUserAgent()}\", " +
                    "\"adapter\": \"$adapter\", \"webglAdapter\": \"$glAdapter\", ${results.removeSuffix(", ")}}",
            ).await<JsAny?>()
        } finally {
            host.dispose()
            ThemeManager.mode = ThemeMode.System
        }
    }

    /**
     * The same frames with WebGL 2, as a browser without WebGPU draws them; returns the GPU's
     * name. WebGL has no promise for work done: reading a pixel back waits for the frame.
     */
    private fun webGl(host: HeadlessWindow, fonts: WebFonts, results: StringBuilder): String {
        val gl = assertNotNull(WebGlContext.create(), "no WebGL 2")
        val adapter = jsGlAdapterName(gl.gl)
        val atlas = GlyphAtlas(WebGlyphRasterizer(fonts), paths = WebPathRasterizer())
        val images = ImageStore { it.platformImage as? ByteArray }
        val batcher = SceneBatcher(atlas, images)
        val renderer = WebGlRenderer(gl, atlas, images)
        val target = WebGlTarget(gl, host.pixelWidth, host.pixelHeight)
        val frame = GpuFrame()
        val white = floatArrayOf(1f, 1f, 1f, 1f)
        val total = DoubleArray(GPU_FRAMES)
        val draw = DoubleArray(GPU_FRAMES)
        val submit = DoubleArray(GPU_FRAMES)
        val wait = DoubleArray(GPU_FRAMES)
        try {
            fun glFrame(i: Int) {
                val t0 = jsNow()
                val scene = host.window.draw(WIDTH.toFloat(), HEIGHT.toFloat(), SCALE)
                val t1 = jsNow()
                batcher.batch(scene, SCALE, host.pixelWidth, host.pixelHeight, frame)
                renderer.render(frame, target, white)
                val t2 = jsNow()
                jsGlRead(gl.gl, target.framebuffer, 1, 1)
                val t3 = jsNow()
                if (i >= 0) {
                    total[i] = t3 - t0
                    draw[i] = t1 - t0
                    submit[i] = t2 - t1
                    wait[i] = t3 - t2
                }
            }
            repeat(WARM_UP) { glFrame(-1) }
            check(gl.error() == 0) { "WebGL error" }
            for (i in 0 until GPU_FRAMES) glFrame(i)
            report(results, "webgl", "WebGL 2 ($adapter)", total)
            report(results, "webgl-draw", "  of it Window.draw (layout and paint)", draw)
            report(results, "webgl-submit", "  of it batching, uploads and the draw calls", submit)
            report(results, "webgl-wait", "  of it waiting for the GPU", wait)

            val pipelined = DoubleArray(RUNS)
            for (run in pipelined.indices) {
                val start = jsNow()
                repeat(RUN) {
                    batcher.batch(host.window.draw(WIDTH.toFloat(), HEIGHT.toFloat(), SCALE), SCALE, host.pixelWidth, host.pixelHeight, frame)
                    renderer.render(frame, target, white)
                }
                jsGlRead(gl.gl, target.framebuffer, 1, 1)
                pipelined[run] = (jsNow() - start) / RUN
            }
            report(results, "webgl-pipelined", "WebGL 2, $RUN frames per wait", pipelined)
        } finally {
            target.close()
            renderer.close()
            gl.close()
        }
        return adapter
    }

    /** Prints the mean, median and 95th percentile of [times] and adds them to [json]. */
    private fun report(json: StringBuilder, key: String, label: String, times: DoubleArray) {
        val sorted = times.sortedArray()
        val mean = times.average()
        val median = sorted[sorted.size / 2]
        val p95 = sorted[minOf(sorted.size - 1, (sorted.size * 95 + 99) / 100 - 1)]
        println("WEB BENCH gallery ${WIDTH}x$HEIGHT at ${SCALE.toInt()}x, $label: mean ${ms(mean)}, median ${ms(median)}, p95 ${ms(p95)} ms per frame (${times.size} frames)")
        json.append("\"$key\": {\"mean\": ${ms(mean)}, \"median\": ${ms(median)}, \"p95\": ${ms(p95)}, \"frames\": ${times.size}}, ")
    }

    /** Milliseconds with two decimals, as text. */
    private fun ms(value: Double): String {
        val hundredths = kotlin.math.round(value * 100).toLong()
        return "${hundredths / 100}.${(hundredths % 100).toString().padStart(2, '0')}"
    }

    private companion object {
        const val WIDTH = 1100
        const val HEIGHT = 760
        const val SCALE = 2f
        const val CPU_FRAMES = 5
        const val WARM_UP = 5
        const val GPU_FRAMES = 100
        const val RUN = 100
        const val RUNS = 5
    }
}

/**
 * Whether karma.config.d/kpui.js was told to measure (`:kpui-web:bench`). Kotlin's test runner
 * takes the client's arguments for itself and leaves them in `originalArgs`.
 */
private fun jsBenchRequested(): Boolean = js(
    "(() => { const c = (window.__karma__ && window.__karma__.config) || {}; return (c.originalArgs || c.args || []).includes('--kpui-bench'); })()",
)

private fun jsNow(): Double = js("performance.now()")

/** Resolves once the GPU has finished all work submitted to [queue]. */
private fun jsWorkDone(queue: JsAny): Promise<JsAny?> = js("queue.onSubmittedWorkDone()")

/** The adapter the browser picks for a page, as its vendor and architecture say. */
private fun jsAdapterName(): Promise<JsString> = js(
    """navigator.gpu.requestAdapter().then(a => {
        if (!a) return 'none';
        const i = a.info || {};
        return [i.vendor, i.architecture, i.description].filter(s => s).join(' ') || 'unknown';
    })""",
)

/** The GPU behind a WebGL context, where the browser tells a page. */
private fun jsGlAdapterName(gl: JsAny): String = js(
    "(() => { const info = gl.getExtension('WEBGL_debug_renderer_info'); return String(info ? gl.getParameter(info.UNMASKED_RENDERER_WEBGL) : gl.getParameter(gl.RENDERER)); })()",
)

private fun jsUserAgent(): String = js("navigator.userAgent")

/** Keeps [text] in kpui-web/build/results/[name] through the test server. */
private fun jsKeepResult(name: String, text: String): Promise<JsAny?> =
    js("fetch('/kpui/result/' + name, { method: 'POST', body: text }).then(() => null)")

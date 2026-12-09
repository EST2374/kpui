package dev.kpui.examples.native

import dev.kpui.*
import dev.kpui.examples.gallery.FirstFrameProbe
import dev.kpui.examples.gallery.GalleryView
import dev.kpui.gpu.GlyphAtlas
import dev.kpui.gpu.GpuFrame
import dev.kpui.gpu.ImageStore
import dev.kpui.gpu.SceneBatcher
import dev.kpui.native.FreeTypeGlyphRasterizer
import dev.kpui.native.FreeTypePathRasterizer
import dev.kpui.native.HeadlessWindow
import dev.kpui.native.OffscreenTarget
import dev.kpui.native.WgpuContext
import dev.kpui.native.WgpuRenderer
import dev.kpui.native.application
import kotlin.system.exitProcess
import kotlin.time.TimeSource
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.toKString
import platform.posix.fclose
import platform.posix.fgets
import platform.posix.fopen

/**
 * The gallery in a window; Ctrl+Shift+I shows the inspector. With `--bench` it draws the gallery offscreen instead, frame after
 * frame at the size of the window and twice its resolution, and prints what a frame costs on the
 * CPU and on the GPU. With `--startup` it ends after its first frame and prints the memory it
 * held then, for comparing its start with the JVM program's (roadmap M6).
 */
fun main(args: Array<String>) {
    if ("--bench" in args) return bench()
    // The inspector (roadmap D5), as in the JVM's examples.
    Kpui.keymap.bind("ctrl-shift-i", ToggleInspector)
    val startup = "--startup" in args
    application {
        window(title = "kpui Gallery", width = 1100, height = 760) {
            if (startup) FirstFrameProbe(GalleryView()) { reportAndExit() } else GalleryView()
        }
    }
}

/** Prints the resident memory now and at most so far, and ends the program. */
private fun reportAndExit() {
    val file = fopen("/proc/self/status", "r")
    val memory = ArrayList<String>()
    if (file != null) {
        memScoped {
            val line = allocArray<ByteVar>(256)
            while (fgets(line, 256, file) != null) {
                val text = line.toKString().trim()
                if (text.startsWith("VmRSS") || text.startsWith("VmHWM")) memory.add(text.replace(Regex("\\s+"), " "))
            }
        }
        fclose(file)
    }
    println("first frame: ${memory.joinToString(", ")}")
    exitProcess(0)
}

private fun bench() {
    val host = HeadlessWindow(1100, 760, scale = 2f) { GalleryView() }
    host.render()
    val frames = 20
    var start = TimeSource.Monotonic.markNow()
    repeat(frames) { host.renderFrame() }
    println("gallery 1100x760 at 2x on the CPU: ${start.elapsedNow() / frames} per frame")

    val context = WgpuContext.shared ?: return println("no WebGPU adapter: no GPU numbers")
    val atlas = GlyphAtlas(FreeTypeGlyphRasterizer(), paths = FreeTypePathRasterizer())
    val images = ImageStore { it.platformImage as? ByteArray }
    val batcher = SceneBatcher(atlas, images)
    val renderer = WgpuRenderer(context, atlas, images = images)
    val target = OffscreenTarget(context, 2200, 1520)
    val frame = GpuFrame()
    val white = floatArrayOf(1f, 1f, 1f, 1f)
    // Each frame lays out and paints the window again, batches and draws, and waits for the GPU.
    fun gpuFrame() {
        val scene = host.window.draw(1100f, 760f, 2f)
        batcher.batch(scene, 2f, 2200, 1520, frame)
        renderer.render(frame, target, white)
        context.finish()
    }
    repeat(5) { gpuFrame() }
    start = TimeSource.Monotonic.markNow()
    repeat(100) { gpuFrame() }
    println("gallery 1100x760 at 2x with WebGPU (${context.backend}, ${context.adapterName}): ${start.elapsedNow() / 100} per frame")
    // A window does not wait for each frame either: frames submitted back to back, one wait per
    // hundred, as the browser's GalleryBenchTest measures them (kpui-web).
    start = TimeSource.Monotonic.markNow()
    repeat(5) {
        repeat(100) {
            batcher.batch(host.window.draw(1100f, 760f, 2f), 2f, 2200, 1520, frame)
            renderer.render(frame, target, white)
        }
        context.finish()
    }
    println("gallery 1100x760 at 2x with WebGPU, 100 frames per wait: ${start.elapsedNow() / 500} per frame")
    target.close()
    renderer.close()
    host.dispose()
}

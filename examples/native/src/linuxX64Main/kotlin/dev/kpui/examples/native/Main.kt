package dev.kpui.examples.native

import dev.kpui.examples.gallery.GalleryView
import dev.kpui.native.HeadlessWindow
import dev.kpui.native.application
import kotlin.time.TimeSource

/**
 * The gallery in a window. With `--bench` it draws the gallery offscreen instead, frame after
 * frame at the size of the window and twice its resolution, and prints what a frame costs.
 */
fun main(args: Array<String>) {
    if ("--bench" in args) return bench()
    application {
        window(title = "kpui Gallery", width = 1100, height = 760) { GalleryView() }
    }
}

private fun bench() {
    val host = HeadlessWindow(1100, 760, scale = 2f) { GalleryView() }
    host.render()
    val frames = 20
    val start = TimeSource.Monotonic.markNow()
    repeat(frames) { host.renderFrame() }
    val perFrame = start.elapsedNow() / frames
    println("gallery 1100x760 at 2x: $perFrame per frame, drawn on the CPU")
    host.dispose()
}

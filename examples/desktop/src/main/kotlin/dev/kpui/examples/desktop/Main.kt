package dev.kpui.examples.desktop

import dev.kpui.desktop.application
import dev.kpui.examples.gallery.FirstFrameProbe
import dev.kpui.examples.gallery.GalleryView
import java.io.File
import kotlin.system.exitProcess

/**
 * The gallery in a window. With `--startup` the program ends after its first frame and prints
 * the memory it held then, for comparing its start with the native program's (roadmap M6).
 */
fun main(args: Array<String>) = application {
    val startup = "--startup" in args
    window(title = "kpui Gallery", width = 1100, height = 760) {
        if (startup) FirstFrameProbe(GalleryView()) { reportAndExit() } else GalleryView()
    }
}

/** Prints the resident memory now and at most so far (Linux), and ends the program. */
private fun reportAndExit() {
    val status = File("/proc/self/status").takeIf { it.exists() }?.readLines().orEmpty()
    val memory = status.filter { it.startsWith("VmRSS") || it.startsWith("VmHWM") }.joinToString(", ") { it.replace(Regex("\\s+"), " ") }
    println("first frame: $memory")
    exitProcess(0)
}

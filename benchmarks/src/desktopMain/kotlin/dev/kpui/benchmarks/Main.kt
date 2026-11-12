package dev.kpui.benchmarks

import dev.kpui.View
import dev.kpui.Window
import dev.kpui.desktop.HeadlessWindow
import java.io.File
import java.lang.management.ManagementFactory
import kotlin.system.exitProcess

/** Runs the scenarios on the JVM, off-screen, with Skia's CPU rasteriser doing the replay. */
class DesktopBenchmarkHost : BenchmarkHost {
    // The standard ThreadMXBean has no allocation counter; HotSpot's extension of it does.
    private val threads = ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
    private val thread = Thread.currentThread()

    override fun open(width: Int, height: Int, root: () -> View): BenchmarkWindow =
        DesktopBenchmarkWindow(HeadlessWindow(width, height, root = root))

    override fun nanoTime(): Long = System.nanoTime()

    override fun allocatedBytes(): Long = threads?.getThreadAllocatedBytes(thread.threadId()) ?: -1L

    override fun collectGarbage() = System.gc()
}

/** A [BenchmarkWindow] on top of [HeadlessWindow]. */
class DesktopBenchmarkWindow(val headless: HeadlessWindow) : BenchmarkWindow {
    override val window: Window get() = headless.window
    override val frameRequested: Boolean get() = headless.frameRequested

    override fun renderFrame() { headless.renderFrame() }

    override fun dispose() = headless.dispose()
}

/**
 * `./gradlew :benchmarks:run` ends up here. Arguments: the directory for the JSON results,
 * then optionally the names of the scenarios to run (default: all).
 */
fun main(args: Array<String>) {
    val directory = File(args.firstOrNull() ?: "build/results")
    directory.mkdirs()
    val runner = BenchmarkRunner(DesktopBenchmarkHost())
    val selected = args.drop(1).ifEmpty { runner.scenarios }
    val environment = linkedMapOf(
        "runtime" to "JVM ${System.getProperty("java.vm.name")} ${System.getProperty("java.vm.version")}",
        "os" to "${System.getProperty("os.name")} ${System.getProperty("os.arch")}",
        "processors" to Runtime.getRuntime().availableProcessors().toString(),
        "renderer" to "Skia CPU raster (HeadlessWindow)",
    )

    val started = System.nanoTime()
    val results = selected.map { scenario ->
        val result = runner.run(scenario)
        File(directory, "$scenario.json").writeText(result.toJson(environment))
        result
    }
    // A picture of each view that was measured, to check that the numbers describe what they
    // claim to.
    for (scenario in selected.distinctBy(runner::viewOf)) {
        val window = runner.open(scenario) as DesktopBenchmarkWindow
        window.headless.screenshot(File(directory, "${runner.viewOf(scenario)}-view.png"))
        window.dispose()
    }

    println()
    print(results.toTable())
    println()
    println("${environment.values.joinToString(" · ")}; took ${(System.nanoTime() - started) / 1_000_000_000} s")
    println("Results: ${directory.absolutePath}")

    val idleFrames = results.firstOrNull { it.name == "idle" }?.measurements?.sumOf { it.samples.size } ?: 0
    if (idleFrames != 0) {
        System.err.println("FAILED: the idle scenario drew $idleFrames frame(s); an unchanged window must draw none.")
        exitProcess(1)
    }
}

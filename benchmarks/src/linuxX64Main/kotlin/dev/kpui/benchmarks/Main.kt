package dev.kpui.benchmarks

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import platform.posix.S_IRWXU
import platform.posix._SC_NPROCESSORS_ONLN
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fputs
import platform.posix.getenv
import platform.posix.mkdir
import platform.posix.sysconf
import platform.posix.uname
import platform.posix.utsname
import kotlin.system.exitProcess
import kotlin.time.TimeSource

/**
 * `./gradlew :benchmarks:runNative` ends up here: the scenarios of the JVM run, on Kotlin/Native
 * (roadmap M9). Arguments: the directory for the JSON results, then optionally the names of the
 * scenarios to run (default: all). `--gc <name>` and `--allocator <name>` name the collector
 * and allocator the program was linked with, for the report; the runtime cannot tell.
 *
 * The scenes are replayed with WebGPU, as in a native window; `KPUI_RENDERER=cpu` replays them
 * with the CPU reference instead, and the results go into the directory's `cpu` folder.
 */
@OptIn(ExperimentalForeignApi::class)
fun main(arguments: Array<String>) {
    val options = arguments.toMutableList()
    fun option(name: String): String? = options.indexOf(name).takeIf { it >= 0 }?.let { index ->
        options.removeAt(index)
        options.removeAt(index)
    }
    val gc = option("--gc") ?: "cms"
    val allocator = option("--allocator") ?: "custom"

    val wanted = getenv("KPUI_RENDERER")?.toKString() ?: "gpu"
    val host: NativeBenchmarkHost = when (wanted) {
        "gpu" -> NativeGpuBenchmarkHost.open() ?: fail("no WebGPU adapter to replay the scenes with.")
        "cpu" -> NativeCpuBenchmarkHost()
        else -> fail("unknown renderer '$wanted'; choose gpu or cpu.")
    }
    val base = options.firstOrNull() ?: "build/results/native"
    val directory = if (wanted == "cpu") "$base/cpu" else base
    makeDirectories(directory)
    val runner = BenchmarkRunner(host)
    val selected = options.drop(1).ifEmpty { runner.scenarios }
    val environment = linkedMapOf(
        "runtime" to "Kotlin/Native ${KotlinVersion.CURRENT}, release, gc $gc, allocator $allocator",
        "os" to operatingSystem(),
        "processors" to sysconf(_SC_NPROCESSORS_ONLN).toString(),
        "renderer" to host.description,
    )

    val started = TimeSource.Monotonic.markNow()
    val results = selected.map { scenario ->
        val result = runner.run(scenario)
        writeText("$directory/$scenario.json", result.toJson(environment))
        result
    }
    // A picture of each view that was measured, to check that the numbers describe what they
    // claim to.
    for (scenario in selected.distinctBy(runner::viewOf)) {
        val window = runner.open(scenario)
        host.screenshot(window, "$directory/${runner.viewOf(scenario)}-view.png")
        window.dispose()
    }
    host.close()

    println()
    print(results.toTable())
    println()
    println("${environment.values.joinToString(" · ")}; took ${started.elapsedNow().inWholeSeconds} s")
    println("Results: $directory")

    val idleFrames = results.firstOrNull { it.name == "idle" }?.measurements?.sumOf { it.samples.size } ?: 0
    if (idleFrames != 0) fail("the idle scenario drew $idleFrames frame(s); an unchanged window must draw none.")
}

private fun fail(message: String): Nothing {
    println("FAILED: $message")
    exitProcess(1)
}

@OptIn(ExperimentalForeignApi::class)
private fun operatingSystem(): String = memScoped {
    val name = alloc<utsname>()
    if (uname(name.ptr) != 0) "unknown" else "${name.sysname.toKString()} ${name.release.toKString()} ${name.machine.toKString()}"
}

/** Creates [path] and the directories above it that are missing, as `mkdir -p` does. */
@OptIn(ExperimentalForeignApi::class)
private fun makeDirectories(path: String) {
    var at = path.indexOf('/', 1)
    while (true) {
        val part = if (at < 0) path else path.substring(0, at)
        mkdir(part, S_IRWXU.toUInt())
        if (at < 0) return
        at = path.indexOf('/', at + 1)
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun writeText(path: String, text: String) {
    val file = fopen(path, "w") ?: fail("cannot write $path")
    fputs(text, file)
    fclose(file)
}

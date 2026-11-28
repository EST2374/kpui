package dev.kpui.benchmarks.compose

import dev.kpui.benchmarks.ScenarioResult
import dev.kpui.benchmarks.toJson
import dev.kpui.benchmarks.toTable
import java.io.File
import kotlin.math.roundToLong
import kotlin.system.exitProcess
import org.jetbrains.skia.EncodedImageFormat

/**
 * `./gradlew :benchmarks:compose:run` ends up here. Arguments: the directory for the JSON
 * results (kpui's `benchmarks/build/results/compose`), then optionally the scenarios to run.
 * When kpui's results of the same scenarios lie in the parent directory, it also prints the
 * two side by side.
 */
fun main(args: Array<String>) {
    val directory = File(args.firstOrNull() ?: "build/results/compose")
    directory.mkdirs()
    val runner = ComposeRunner()
    val selected = args.drop(1).ifEmpty { runner.scenarios }
    val environment = linkedMapOf(
        "runtime" to "JVM ${System.getProperty("java.vm.name")} ${System.getProperty("java.vm.version")}",
        "os" to "${System.getProperty("os.name")} ${System.getProperty("os.arch")}",
        "processors" to Runtime.getRuntime().availableProcessors().toString(),
        "renderer" to "Compose Desktop ${composeVersion()} (ImageComposeScene, Skia CPU raster)",
    )

    val started = System.nanoTime()
    val results = selected.map { scenario ->
        val result = runner.run(scenario)
        File(directory, "$scenario.json").writeText(result.toJson(environment))
        result
    }
    // Pictures to put beside kpui's, to check that both draw the same thing.
    for (scenario in selected.distinctBy(runner::viewOf)) {
        val scene = runner.open(scenario)
        val picture = scene.picture()
        File(directory, "${runner.viewOf(scenario)}-view.png").writeBytes(picture.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        picture.close()
        scene.close()
    }

    println()
    print(results.toTable())
    println()
    println("${environment.values.joinToString(" · ")}; took ${(System.nanoTime() - started) / 1_000_000_000} s")
    println("Results: ${directory.absolutePath}")
    comparison(results, directory.parentFile)?.let {
        println()
        println("Against kpui's results in ${directory.parentFile.absolutePath} (medians; kpui ÷ Compose below 1 means kpui is faster):")
        println()
        print(it)
    }

    val idleFrames = results.firstOrNull { it.name == "idle" }?.measurements?.sumOf { it.samples.size } ?: 0
    if (idleFrames != 0) {
        System.err.println("FAILED: the idle scenario drew $idleFrames frame(s); an unchanged scene must draw none.")
        exitProcess(1)
    }
}

private fun composeVersion(): String =
    androidx.compose.ui.ImageComposeScene::class.java.`package`?.implementationVersion ?: "1.12"

/**
 * A Markdown table of frame time, latency and allocation of kpui and Compose, from kpui's JSON
 * results in [kpuiDirectory]; `null` when there are none for the scenarios run here.
 */
private fun comparison(compose: List<ScenarioResult>, kpuiDirectory: File): String? {
    val rows = ArrayList<List<String>>()
    for (result in compose) {
        val file = File(kpuiDirectory, "${result.name}.json")
        if (!file.isFile) continue
        val kpui = readMedians(file.readText())
        for (measurement in result.measurements) {
            val other = kpui[measurement.name] ?: continue
            if (measurement.samples.isEmpty()) continue
            val frame = measurement.samples.map { it.frameNanos }.sorted().let { it[(it.size - 1) / 2] }
            val latencies = measurement.samples.filter { it.inputNanos >= 0L }.map { it.inputNanos + it.frameNanos }.sorted()
            val latency = if (latencies.size == measurement.samples.size) latencies[(latencies.size - 1) / 2] else -1L
            val allocated = measurement.samples.map { it.allocatedBytes }.sorted().let { it[(it.size - 1) / 2] }
            rows.add(
                listOf(
                    "${result.name} / ${measurement.name}",
                    millis(other.getValue("frameNanos")), millis(frame), ratio(other.getValue("frameNanos"), frame),
                    millis(other["latencyNanos"] ?: -1L), millis(latency),
                    bytes(other.getValue("allocatedBytes")), bytes(allocated),
                ),
            )
        }
    }
    if (rows.isEmpty()) return null
    val header = listOf("scenario", "kpui ms", "Compose ms", "kpui ÷ Compose", "kpui latency", "Compose latency", "kpui alloc", "Compose alloc")
    return buildString {
        append(header.joinToString(" | ", "| ", " |")).append('\n')
        append(header.indices.joinToString(" | ", "| ", " |") { if (it == 0) "---" else "---:" }).append('\n')
        for (row in rows) append(row.joinToString(" | ", "| ", " |")).append('\n')
    }
}

/** The median of each metric of each measurement in a result written by `toJson`. */
private fun readMedians(json: String): Map<String, Map<String, Long>> {
    val result = LinkedHashMap<String, Map<String, Long>>()
    val measurement = Regex("""\{\s*"name": "([^"]+)",(.*?)\n    }""", RegexOption.DOT_MATCHES_ALL)
    val metric = Regex(""""(\w+)": \{"median": (-?\d+)""")
    for (match in measurement.findAll(json)) {
        result[match.groupValues[1]] = metric.findAll(match.groupValues[2]).associate { it.groupValues[1] to it.groupValues[2].toLong() }
    }
    return result
}

private fun millis(nanos: Long): String = if (nanos < 0L) "n/a" else String.format(java.util.Locale.ROOT, "%.2f", nanos / 1_000_000.0)

private fun ratio(kpui: Long, compose: Long): String = if (compose <= 0L) "n/a" else String.format(java.util.Locale.ROOT, "%.2f", kpui.toDouble() / compose)

private fun bytes(count: Long): String = when {
    count < 0L -> "n/a"
    count < 10_000L -> "$count B"
    count < 10_000_000L -> "${(count / 1_000.0).roundToLong()} kB"
    else -> "${(count / 100_000.0).roundToLong() / 10.0} MB"
}

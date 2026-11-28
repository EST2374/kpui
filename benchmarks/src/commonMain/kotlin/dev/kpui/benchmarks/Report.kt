package dev.kpui.benchmarks

import kotlin.math.ceil
import kotlin.math.roundToLong

/** Median and 95th percentile of one metric over the frames of a [Measurement]. */
class Summary(val median: Long, val p95: Long)

/** Summarises [values]; an empty list gives zeros. Percentiles use the nearest-rank method. */
fun summarize(values: List<Long>): Summary {
    if (values.isEmpty()) return Summary(0L, 0L)
    val sorted = values.sorted()
    fun rank(fraction: Double) = sorted[(ceil(fraction * sorted.size).toInt() - 1).coerceIn(0, sorted.lastIndex)]
    return Summary(rank(0.5), rank(0.95))
}

private class Metric(val key: String, val value: (FrameSample) -> Long)

private val Metrics = listOf(
    Metric("frameNanos") { it.frameNanos },
    Metric("renderNanos") { it.renderNanos },
    Metric("layoutNanos") { it.layoutNanos },
    Metric("paintNanos") { it.paintNanos },
    Metric("replayNanos") { it.replayNanos },
    Metric("waitNanos") { it.waitNanos },
    Metric("allocatedBytes") { it.allocatedBytes },
    Metric("drawOps") { it.drawOps.toLong() },
    Metric("viewsRendered") { it.viewsRendered.toLong() },
    Metric("inputNanos") { it.inputNanos },
    Metric("latencyNanos", ::latency),
)

/** Input-to-pixel latency of [sample]: the input that caused it and the frame, `-1` without input. */
private fun latency(sample: FrameSample): Long =
    if (sample.inputNanos < 0L) -1L else sample.inputNanos + sample.frameNanos

/**
 * Collections during the frames of [samples] and their pauses in all, or `null` where the host
 * cannot tell. Totals, not medians: most frames see no collection, and the median would hide the
 * few that do.
 */
private fun collected(samples: List<FrameSample>): Collections? =
    if (samples.isEmpty() || samples.any { it.collections < 0L }) null
    else Collections(samples.sumOf { it.collections }, samples.sumOf { it.collectionPauseNanos })

/**
 * The result of one scenario as a JSON document. [environment] describes the machine and
 * runtime, since numbers from different ones cannot be compared. A metric the host cannot
 * measure (the phases of a Compose frame, the latency of a frame no input caused) is `-1`.
 */
fun ScenarioResult.toJson(environment: Map<String, String>): String = buildString {
    append("{\n")
    append("  \"scenario\": ").append(quote(name)).append(",\n")
    append("  \"environment\": {")
    environment.entries.forEachIndexed { index, (key, value) ->
        append(if (index == 0) "\n" else ",\n")
        append("    ").append(quote(key)).append(": ").append(quote(value))
    }
    append(if (environment.isEmpty()) "},\n" else "\n  },\n")
    append("  \"measurements\": [")
    measurements.forEachIndexed { index, measurement ->
        append(if (index == 0) "\n" else ",\n")
        append("    {\n")
        append("      \"name\": ").append(quote(measurement.name)).append(",\n")
        append("      \"description\": ").append(quote(measurement.description)).append(",\n")
        append("      \"frames\": ").append(measurement.samples.size)
        for (metric in Metrics) {
            val summary = summarize(measurement.samples.map(metric.value))
            append(",\n      ").append(quote(metric.key)).append(": {\"median\": ").append(summary.median)
            append(", \"p95\": ").append(summary.p95).append("}")
        }
        val collections = collected(measurement.samples)
        if (collections != null) {
            append(",\n      \"collections\": {\"count\": ").append(collections.count)
            append(", \"pauseNanos\": ").append(collections.pauseNanos).append("}")
        }
        append("\n    }")
    }
    append("\n  ]\n}\n")
}

private fun quote(text: String): String = buildString {
    append('"')
    for (char in text) {
        when {
            char == '"' -> append("\\\"")
            char == '\\' -> append("\\\\")
            char == '\n' -> append("\\n")
            char < ' ' -> append("\\u").append(char.code.toString(16).padStart(4, '0'))
            else -> append(char)
        }
    }
    append('"')
}

/**
 * All results as a Markdown table, ready to paste into a pull request. Times are medians in
 * milliseconds, with the 95th percentile of the whole frame next to its median. `latency` is
 * input to pixels: handling the input that caused the frame, and the frame. `gc pauses` is
 * the number of collections during the measured frames and how many milliseconds they stopped
 * the program in all. What a host cannot measure shows as `n/a`.
 */
fun List<ScenarioResult>.toTable(): String {
    val header = listOf(
        "scenario", "frames", "frame ms", "p95 ms", "latency", "render", "layout", "paint", "replay", "gpu wait", "alloc/frame", "gc pauses", "draw ops", "views",
    )
    val rows = ArrayList<List<String>>()
    for (result in this) {
        for (measurement in result.measurements) {
            val samples = measurement.samples
            fun median(value: (FrameSample) -> Long) = summarize(samples.map(value)).median
            // A metric is unknown when any frame lacks it; a median of a mix would mislead.
            fun time(value: (FrameSample) -> Long) = if (samples.any { value(it) < 0L }) "n/a" else millis(median(value))
            fun count(value: (FrameSample) -> Long) = if (samples.any { value(it) < 0L }) "n/a" else median(value).toString()
            val label = "${result.name} / ${measurement.name}"
            if (samples.isEmpty()) {
                rows.add(listOf(label, "0") + List(header.size - 2) { "–" })
                continue
            }
            rows.add(
                listOf(
                    label,
                    samples.size.toString(),
                    millis(median { it.frameNanos }),
                    millis(summarize(samples.map { it.frameNanos }).p95),
                    time(::latency),
                    time { it.renderNanos },
                    time { it.layoutNanos },
                    time { it.paintNanos },
                    time { it.replayNanos },
                    time { it.waitNanos },
                    bytes(median { it.allocatedBytes }),
                    collected(samples)?.let { "${it.count} / ${millis(it.pauseNanos)}" } ?: "n/a",
                    count { it.drawOps.toLong() },
                    count { it.viewsRendered.toLong() },
                ),
            )
        }
    }
    val widths = header.indices.map { column -> maxOf(header[column].length, rows.maxOfOrNull { it[column].length } ?: 0) }
    fun line(cells: List<String>) = cells.indices.joinToString(" | ", "| ", " |") { column ->
        // Names read best left-aligned, numbers right-aligned.
        if (column == 0) cells[column].padEnd(widths[column]) else cells[column].padStart(widths[column])
    }
    return buildString {
        append(line(header)).append('\n')
        append(widths.indices.joinToString(" | ", "| ", " |") { column ->
            if (column == 0) "-".repeat(widths[column]) else "-".repeat(widths[column] - 1) + ":"
        }).append('\n')
        for (row in rows) append(line(row)).append('\n')
    }
}

/** Nanoseconds as milliseconds with two decimals, without platform-specific formatting. */
private fun millis(nanos: Long): String {
    val hundredths = (nanos / 10_000.0).roundToLong()
    return "${hundredths / 100}.${(hundredths % 100).toString().padStart(2, '0')}"
}

private fun bytes(count: Long): String = when {
    count < 0L -> "n/a"
    count < 10_000L -> "$count B"
    count < 10_000_000L -> "${(count / 1_000.0).roundToLong()} kB"
    else -> "${(count / 100_000.0).roundToLong() / 10.0} MB"
}

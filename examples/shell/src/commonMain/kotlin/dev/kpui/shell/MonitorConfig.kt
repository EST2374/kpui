package dev.kpui.shell

import kotlin.math.abs

/** A monitor as Hyprland knows it. [modes] are "3072x1920@120.00". */
data class Monitor(
    val name: String,
    val description: String,
    val width: Int,
    val height: Int,
    val rate: Float,
    val x: Int,
    val y: Int,
    val scale: Float,
    val transform: Int,
    val disabled: Boolean,
    val modes: List<String>,
    /** [modes] with the rates as exactly as the compositor tells them, which is how it wants them back; Hyprland finds the nearest itself. */
    val exactModes: List<String> = modes,
) {
    /** The sizes it can show, largest first, each with its rates, fastest first. */
    val sizes: List<Pair<String, List<String>>>
        get() = modes.map { it.removeSuffix("Hz") }.groupBy({ it.substringBefore('@') }, { it.substringAfter('@', "") }).toList()
            .sortedByDescending { (size, _) -> size.split('x').fold(1L) { all, side -> all * (side.toLongOrNull() ?: 0L) } }
            .map { (size, rates) -> size to rates.distinct().sortedByDescending { it.toFloatOrNull() ?: 0f } }
}

/** One `hl.monitor({...})` of Hyprland's configuration: its fields as they are written, without quotes. */
data class MonitorRule(val fields: Map<String, String>) {
    val output: String get() = fields["output"].orEmpty()

    /** Sets [key], or takes it out for null. */
    fun with(key: String, value: String?): MonitorRule = MonitorRule(if (value == null) fields - key else fields + (key to value))
}

/** The rule that describes [monitor] as it is now, to start changing it from. */
fun ruleOf(monitor: Monitor): MonitorRule = MonitorRule(
    linkedMapOf(
        "output" to monitor.name,
        "mode" to "${monitor.width}x${monitor.height}@${fixed(monitor.rate)}",
        "position" to "${monitor.x}x${monitor.y}",
        "scale" to number(monitor.scale),
    ),
)

/** The monitors that mirror another one by the rules [before] and show something of their own by those [after]. */
fun endedMirrors(before: List<MonitorRule>, after: List<MonitorRule>): List<String> {
    fun mirrors(rule: MonitorRule) = rule.fields["mirror"].orEmpty().let { it.isNotEmpty() && it != "none" }
    val ones = before.filter(::mirrors).map { it.output }.filter { it.isNotEmpty() }
    return ones.filter { name -> after.none { it.output == name && (mirrors(it) || it.fields["disabled"] == "true") } }
}

/** "120.00": how Hyprland writes rates. */
fun fixed(rate: Float): String {
    val hundredths = (abs(rate) * 100f + 0.5f).toInt()
    return "${hundredths / 100}.${(hundredths % 100).toString().padStart(2, '0')}"
}

private fun number(value: Float): String = value.toString().removeSuffix(".0")

/**
 * The monitors' part of Hyprland's Lua configuration. Only the `hl.monitor({...})` blocks are
 * read and written; what stands before the first and after the last stays as it is, and so do
 * fields the panel does not know.
 */
class MonitorConfig private constructor(private val before: String, val rules: List<MonitorRule>, private val after: String) {
    fun write(rules: List<MonitorRule>): String = before + rules.joinToString("\n\n", transform = ::block) + after

    private fun block(rule: MonitorRule): String {
        val keys = ORDER.filter { it in rule.fields } + rule.fields.keys.filter { it !in ORDER }.sorted()
        val width = keys.maxOfOrNull { it.length } ?: 0
        return keys.joinToString("", "hl.monitor({\n", "})") { key ->
            val value = rule.fields.getValue(key)
            val bare = key in BARE && (value == "true" || value == "false" || value.toDoubleOrNull() != null)
            "    ${key.padEnd(width)} = ${if (bare) value else "\"${value.replace("\\", "\\\\").replace("\"", "\\\"")}\""},\n"
        }
    }

    companion object {
        private const val START = "hl.monitor({"
        private val ORDER = listOf("output", "mode", "position", "scale", "transform", "mirror", "vrr", "bitdepth", "cm", "disabled")

        /** Written without quotes when they look like a number or a boolean. */
        private val BARE = setOf("scale", "transform", "bitdepth", "vrr", "disabled", "sdrbrightness", "sdrsaturation", "min_luminance", "max_luminance", "supports_wide_color", "supports_hdr")
        private val FIELD = Regex("(\\w+)\\s*=\\s*(\"((?:[^\"\\\\]|\\\\.)*)\"|'([^']*)'|[-\\w.]+)")

        fun parse(text: String): MonitorConfig {
            val rules = ArrayList<MonitorRule>()
            var before: String? = null
            var at = 0
            while (true) {
                val start = text.indexOf(START, at)
                if (start < 0) break
                val end = text.indexOf("})", start)
                if (end < 0) break
                if (before == null) before = text.substring(0, start)
                val body = text.substring(start + START.length, end).lines().joinToString("\n") { it.substringBefore("--") }
                rules.add(MonitorRule(FIELD.findAll(body).associate { match ->
                    val (key, raw, double, single) = match.destructured
                    key to when (raw.first()) {
                        '"' -> double.replace("\\\"", "\"").replace("\\\\", "\\")
                        '\'' -> single
                        else -> raw
                    }
                }))
                at = end + 2
            }
            if (before != null) return MonitorConfig(before, rules, text.substring(at))
            return MonitorConfig(if (text.isBlank()) "" else text.trimEnd() + "\n\n", rules, "\n")
        }
    }
}

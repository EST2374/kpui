package dev.kpui.examples.apps.calculator

import dev.kpui.Entity
import dev.kpui.examples.platform.Decimal

/**
 * A unit a category converts from and to: its [name] as the pills and menus show it, and how a
 * value in it becomes one in the category's base unit, `value × factor + offset`. Only the
 * temperature scales have an [offset]; for every other unit it is 0 and [factor] is what one
 * of the unit is worth in the base unit.
 */
data class ConvertUnit(val name: String, val factor: Double, val offset: Double = 0.0)

/**
 * What the calculator converts between: eight categories of everyday units, each [label]led
 * for its chip, with its [units] in the order of its menu. The first two units are the pair a
 * category starts with. Each category's base unit is the one whose factor is 1 (m, g, °C, m²,
 * l, m/s, s, B); for temperature that is °C, so °F and K carry an [ConvertUnit.offset].
 */
enum class ConverterCategory(val label: String, val units: List<ConvertUnit>) {
    Length("Length", listOf(
        ConvertUnit("km", 1000.0), ConvertUnit("m", 1.0), ConvertUnit("cm", 0.01),
        ConvertUnit("mm", 0.001), ConvertUnit("mi", 1609.344), ConvertUnit("yd", 0.9144),
        ConvertUnit("ft", 0.3048), ConvertUnit("in", 0.0254),
    )),
    Mass("Mass", listOf(
        ConvertUnit("kg", 1000.0), ConvertUnit("g", 1.0), ConvertUnit("mg", 0.001),
        ConvertUnit("t", 1_000_000.0), ConvertUnit("lb", 453.59237), ConvertUnit("oz", 28.349523125),
    )),
    Temperature("Temperature", listOf(
        ConvertUnit("°C", 1.0), ConvertUnit("°F", 5.0 / 9.0, -160.0 / 9.0), ConvertUnit("K", 1.0, -273.15),
    )),
    Area("Area", listOf(
        ConvertUnit("km²", 1_000_000.0), ConvertUnit("m²", 1.0), ConvertUnit("cm²", 0.0001),
        ConvertUnit("ha", 10_000.0), ConvertUnit("acre", 4046.8564224), ConvertUnit("mi²", 2_589_988.110336),
    )),
    Volume("Volume", listOf(
        ConvertUnit("l", 1.0), ConvertUnit("ml", 0.001), ConvertUnit("m³", 1000.0),
        ConvertUnit("gal", 3.785411784), ConvertUnit("ft³", 28.316846592),
    )),
    Speed("Speed", listOf(
        ConvertUnit("km/h", 1.0 / 3.6), ConvertUnit("m/s", 1.0), ConvertUnit("mph", 0.44704),
        ConvertUnit("kn", 1852.0 / 3600.0),
    )),
    Time("Time", listOf(
        ConvertUnit("d", 86_400.0), ConvertUnit("h", 3600.0), ConvertUnit("min", 60.0),
        ConvertUnit("s", 1.0), ConvertUnit("ms", 0.001),
    )),
    Data("Data", listOf(
        ConvertUnit("GB", 1e9), ConvertUnit("MB", 1e6), ConvertUnit("KB", 1000.0), ConvertUnit("B", 1.0),
    )),
}

/**
 * [value] in [from] as a value in [to]: into the category's base unit with [from]'s factor
 * and offset, and out of it by undoing [to]'s, so that 32 °F are 0 °C and 0 °C are 273.15 K.
 * Both units must be of the same category.
 */
fun convert(value: Double, from: ConvertUnit, to: ConvertUnit): Double =
    (value * from.factor + from.offset - to.offset) / to.factor

/**
 * The unit converter the calculator shows in place of the expression while it is open: a
 * category, the unit typed in ([from]) and the one shown ([to]), and the [input] as it is
 * typed — a plain number, kept the way the keys write it (a point, an ASCII `-`). The
 * calculator's digit keys feed [press]; the other keys do nothing here. [CalculatorModel] owns
 * it and releases it with itself; the calculator's view reads its state, so a change of it
 * draws that view again.
 */
class ConverterModel : Entity() {
    /** Whether the converter shows instead of the expression and its preview. */
    var open: Boolean by state(false)

    /** What is converted. */
    var category: ConverterCategory by state(ConverterCategory.Length)
        private set

    /** The unit [input] names. */
    var from: ConvertUnit by state(ConverterCategory.Length.units.first())
        private set

    /** The unit the result shows. */
    var to: ConvertUnit by state(ConverterCategory.Length.units[1])
        private set

    /** What is typed: digits with at most one point and a leading `-`, or nothing yet. */
    var input: String by state("")
        private set

    /** [input] as a number, or `null` while nothing (or only a minus) stands there. */
    val value: Double? get() = input.toDoubleOrNull()

    /** [value] converted from [from] to [to], or `null` with nothing typed. */
    val result: Double? get() = value?.let { convert(it, from, to) }

    /**
     * What stands beside [to]: the [result], and with nothing typed what the pale "0" in the
     * input's place comes to (0 °C are 32 °F), so that the row is never empty. `null` only for
     * a lone minus.
     */
    val shownResult: Double? get() = result ?: if (input.isEmpty()) convert(0.0, from, to) else null

    /** Whether [press] does anything with the key [label]; the pad dims the keys it ignores. */
    fun accepts(label: String): Boolean = label in MEANT || label.length == 1 && label[0].isDigit()

    /**
     * A key of the calculator's pad: digits and the point write [input], `⌫` takes the last
     * character back, `C` empties it, `±` turns its minus on and off. Every other key
     * (`+`, `sin`, `=` …) has no meaning here and is ignored.
     */
    fun press(label: String) {
        when {
            label == "C" -> input = ""
            label == "⌫" -> input = input.dropLast(1)
            label == "±" -> input = if (input.startsWith("-")) input.substring(1) else "-$input"
            // A point on nothing, or on a lone minus, starts with a zero: "0.", "-0.".
            label == "." -> if (!input.contains('.')) input += if (input.isEmpty() || input == "-") "0." else "."
            label.length == 1 && label[0].isDigit() -> {
                // "0" then "5" is "5", as on the calculator.
                if (input == "0") input = label else if (input.length < MAX_INPUT) input += label
            }
        }
    }

    /** Converts between the units of [category], keeping what is typed. */
    fun choose(category: ConverterCategory) {
        if (category == this.category) return
        this.category = category
        from = category.units.first()
        to = category.units[1]
    }

    /** Reads [input] as [unit], showing the result in [to]. */
    fun chooseFrom(unit: ConvertUnit) {
        from = unit
    }

    /** Shows the result as [unit]. */
    fun chooseTo(unit: ConvertUnit) {
        to = unit
    }

    /** Exchanges the two units and their values, as the button between the rows does. */
    fun swap() {
        // What was typed named the other unit now; the number the user sees keeps its meaning,
        // so it becomes the input, written the way inputs are written.
        val shown = result
        val f = from
        from = to
        to = f
        if (shown != null) input = written(shown)
    }

    /** [value] as [input] writes it: a point, no grouping, an ASCII minus. */
    private fun written(value: Double): String {
        if (!value.isFinite()) return ""
        // Twelve significant digits, as the display rounds, take a Double's last bits away.
        val text = Arithmetic.format(Decimal(value), digits = 12, group = "")
        return text.takeIf { it.toDoubleOrNull() != null } ?: ""
    }

    companion object {
        /** The most characters the digit keys write into [input]. */
        const val MAX_INPUT = 15

        /** The keys beside the digits that [press] acts on. */
        private val MEANT = setOf("C", "⌫", "±", ".")
    }
}

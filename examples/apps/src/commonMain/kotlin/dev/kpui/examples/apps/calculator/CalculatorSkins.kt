package dev.kpui.examples.apps.calculator

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.kpuiThemes
import dev.kpui.examples.apps.reasonOf
import dev.kpui.skin.*

/** A key: its place in a skin, and what it presses in the model of the mode that is open. */
class CalculatorKey(val slot: ActionSlot, val press: String)

/**
 * What the calculator promises its skins: everything on its screens, by names that stay. All of it
 * is required, but for what there is another way to: a skin that left out a key would take away
 * what it does. `docs/SKINS.md` has it for designers.
 */
object CalculatorContract : SkinContract("calculator", version = 1, OWN_LOOK) {
    // With the drop that the apps are designed with (AppLook without a choice).
    override val light: Theme = kpuiThemes().light.withCorners(CornerStyle.Drop, 10.px)
    override val dark: Theme = kpuiThemes().dark.withCorners(CornerStyle.Drop, 10.px)

    /** What is typed. The app draws it itself: a tap sets the caret, and a long one gets smaller. */
    val primary = area("display.primary", role = "display", label = "Calculation", room = Size(200f, 56f), sample = "128")
    val result = value("display.result", role = "result", label = "Result", sample = "1,024")
    val history = area("history.list", role = "history", label = "History", room = Size(160f, 72f), required = false)

    val historyButton = toggle("tools.history", role = "tool", label = "History", icon = AppIcons.Clock)
    val converterButton = toggle("tools.converter", role = "tool", label = "Converter", icon = AppIcons.Convert)
    val programmerButton = toggle("tools.programmer", role = "tool", label = "Programmer", icon = ProgrammerIcon)
    val scientificButton = toggle("tools.scientific", role = "tool", label = "Scientific", icon = ScientificIcon)
    val feedbackButton = area("tools.feedback", role = "tool", label = "Feedback", room = Size(40f, 48f))
    val backspaceButton = action("tools.backspace", role = "tool", label = "Delete", icon = AppIcons.Backspace)

    /** The way to another skin, and so out of every one. */
    val lookButton = action("tools.look", role = "tool", label = "Look", icon = SkinIcon)

    private fun key(id: String, role: String, label: String, sign: String, press: String = sign) =
        CalculatorKey(action("keypad.$id", role, label, sign), press)

    val point = key("point", "digit", "Decimal point", ".")
    val clear = key("clear", "clear", "Clear", "C")
    val equals = key("equals", "equals", "Equals", "=")
    private val digits = (0..9).map { key("digit.$it", "digit", "$it", "$it") }
    private val sign = key("sign", "digit", "Plus or minus", "+/−", "±")

    /** What calculates with two numbers on every screen that calculates. */
    private val operators = listOf(key("divide", "operator", "Divided by", "÷"), key("times", "operator", "Times", "×"), key("minus", "operator", "Minus", "−"), key("plus", "operator", "Plus", "+"))
    private val parts = listOf(key("brackets", "operator", "Brackets", "( )", "()"), key("percent", "operator", "Per cent", "%"))

    /** The keys of the basic screen, which the scientific one and the converter have too. */
    val keys: List<CalculatorKey> = digits + point + sign + clear + parts + operators + equals

    /** Upright, without the scientific keys: what the calculator opens with. */
    val basic = screen("basic", slots)

    /** "DEG" while angles are in degrees. */
    val angle = value("display.angle", role = "note", label = "Angles", sample = "DEG", required = false, collapses = true)

    val second = toggle("keypad.second", role = "function", label = "Second functions", sign = "2nd")
    val hyperbolic = toggle("keypad.hyp", role = "function", label = "Hyperbolic", sign = "hyp")
    val angleUnit = action("keypad.angle", role = "function", label = "Degrees or radians", sign = "Deg")
    val sine = key("sin", "function", "Sine", "sin")
    val cosine = key("cos", "function", "Cosine", "cos")
    val tangent = key("tan", "function", "Tangent", "tan")
    val square = key("square", "function", "Squared", "x²")
    val modulo = key("mod", "function", "Remainder", "mod")

    /** The scientific keys that press something; [second], [hyperbolic] and [angleUnit] change what others do. */
    val functions: List<CalculatorKey> = listOf(
        sine, cosine, tangent, square,
        key("power", "function", "To the power of", "xʸ", "^"), key("root", "function", "Square root", "√"), key("cbrt", "function", "Cube root", "∛"),
        key("inverse", "function", "One divided by", "1/x"), key("abs", "function", "Absolute value", "|x|", "abs"),
        key("ln", "function", "Natural logarithm", "ln"), key("log", "function", "Logarithm", "log"), key("log2", "function", "Logarithm to the base two", "log₂"),
        key("powe", "function", "E to the power of", "eˣ", "e^"), key("pow10", "function", "Ten to the power of", "10ˣ", "10^"), key("e", "function", "Euler's number", "e"),
        key("pi", "function", "Pi", "π"), key("factorial", "function", "Factorial", "x!", "!"),
        key("ncr", "function", "Combinations", "nCr"), key("npr", "function", "Permutations", "nPr"), modulo, key("rand", "function", "Random number", "Rand", "rand"),
    )
    private val science: List<Slot> = listOf(second, hyperbolic, angleUnit) + functions.map { it.slot }

    /** All the scientific keys in little room: their groups, and one row with those of the chosen group. */
    val scienceKeys = area("science.keys", role = "choices", label = "Scientific keys", room = Size(300f, 88f), sample = "sin cos tan", required = false, covers = science)

    private val display = listOf<Slot>(primary, result)
    private val modes = listOf<Slot>(historyButton, converterButton, programmerButton)
    private val always = listOf<Slot>(feedbackButton, backspaceButton)
    private val keySlots = keys.map { it.slot }

    /** Upright, with the scientific keys. */
    val scientific = screen("scientific", display + angle + modes + scientificButton + always + lookButton + scienceKeys + science + keySlots)

    /** On its side, where there is room for the scientific keys at all times. */
    val sideways = screen("sideways", display + angle + modes + always + lookButton + scienceKeys + science + keySlots, wide = true)

    /** All that was calculated, and the button that deletes it. */
    val historyPage = area("history.page", role = "history", label = "History", room = Size(240f, 140f))

    val past = screen("history", display + angle + modes + scientificButton + always + lookButton + historyPage)

    /** What can be converted, as chips. */
    val categories = area("convert.categories", role = "choices", label = "What to convert", room = Size(264f, 66f), sample = "Length Mass")
    val convertValue = area("convert.value", role = "display", label = "Value", room = Size(150f, 44f), sample = "2.5")
    val convertResult = area("convert.result", role = "result", label = "Converted", room = Size(150f, 34f), sample = "2,500")
    val convertFrom = area("convert.from", role = "unit", label = "Unit of the value", room = Size(76f, 44f), sample = "km", clipped = false)
    val convertTo = area("convert.to", role = "unit", label = "Unit of the result", room = Size(76f, 44f), sample = "m", clipped = false)
    val convertSwap = action("convert.swap", role = "swap", label = "Swap the units", icon = AppIcons.Convert)

    /** The converter takes a number and nothing else, so a skin may leave out the keys that calculate. */
    val converter = screen(
        "converter", modes + scientificButton + always + categories + convertValue + convertResult + convertFrom + convertTo + convertSwap + keySlots,
        optional = (parts + operators + equals).map { it.slot },
    )

    val programmerTyped = area("programmer.typed", role = "display", label = "Calculation", room = Size(200f, 48f), sample = "FF")

    /** What is calculated, in each base; a tap types in it. The binary one may take several lines. */
    val bases: Map<NumberBase, AreaSlot> = NumberBase.entries.associateWith { base ->
        area("programmer.${base.name.lowercase()}", role = "base", label = base.label, room = Size(140f, if (base == NumberBase.Bin) 38f else 28f), sample = base.label)
    }
    val hexDigits: List<CalculatorKey> = ('a'..'f').map { key("hex.$it", "digit", "${it.uppercaseChar()}", "${it.uppercaseChar()}", "$it") }
    val bitKeys: List<CalculatorKey> = listOf(
        key("and", "function", "And", "AND"), key("or", "function", "Or", "OR"), key("xor", "function", "Exclusive or", "XOR"), key("not", "function", "Not", "NOT"),
        key("shl", "function", "Shift left", "<<"), key("shr", "function", "Shift right", ">>"), modulo,
    )

    /** The keys of the programmer's mode: whole numbers, in four bases. */
    val programmerKeys: List<CalculatorKey> = digits + hexDigits + bitKeys + sign + clear + operators + equals

    val programmer = screen("programmer", modes + always + programmerTyped + bases.values + programmerKeys.map { it.slot })

    // What the app writes into its own parts: each of the choices it gives.
    override val ownRoles: List<String> get() = listOf("chip")
}

/** The app's own look, as a manifest like any other. */
private const val OWN_LOOK = """{
  "format": 1, "app": "calculator", "contract": 1, "id": "default", "name": "kpui",
  "styles": {
    "display":  { "text": "text", "size": 52, "weight": "light", "align": "end" },
    "result":   { "text": "textMuted", "size": 28, "align": "end" },
    "note":     { "text": "textMuted", "size": 12, "weight": "medium" },
    "history":  { "text": "textMuted", "size": 16, "align": "end" },
    "tool":     { "text": "textMuted", "size": 24, "radius": 24, "corners": "round" },
    "digit":    { "fill": "surface", "text": "text", "size": 30, "radius": 20 },
    "operator": { "fill": "surface", "text": "accent", "size": 28, "radius": 20 },
    "clear":    { "fill": "surface", "text": "danger", "size": 28, "radius": 20 },
    "equals":   { "fill": "accent", "text": "onAccent", "size": 30, "radius": 20 },
    "function": { "fill": "surface", "text": "text", "size": 18, "weight": "medium", "radius": 16, "fillOn": "accent", "textOn": "onAccent" },
    "choices":  { "text": "textMuted" },
    "chip":     { "fill": "surface", "text": "textMuted", "size": 13, "weight": "medium", "radius": 16, "corners": "round", "fillOn": "accent", "textOn": "onAccent" },
    "unit":     { "fill": "surface", "text": "text", "size": 16, "weight": "medium", "radius": 22, "corners": "round" },
    "swap":     { "text": "accent", "size": 22, "radius": 24, "corners": "round" },
    "base":     { "text": "textMuted", "size": 16, "radius": 12, "fillOn": "surface", "textOn": "accent" }
  },
  "screens": {
    "basic": [{ "root": { "column": [
      { "column": [
        { "row": [{ "space": 1 }, { "slot": "tools.look" }], "pad": [4, 14, 0, 0] },
        { "column": [{ "slot": "display.primary", "weight": 1 }, { "slot": "display.result" }], "gap": 6, "pad": [0, 24, 8, 24], "weight": 1 }
      ], "weight": 1 },
      { "row": [
        { "slot": "tools.history" }, { "slot": "tools.converter" }, { "slot": "tools.programmer" }, { "slot": "tools.scientific" },
        { "space": 1 }, { "slot": "tools.feedback" }, { "slot": "tools.backspace" }
      ], "pad": [2, 14] },
      { "grid": [
        ["keypad.clear",   "keypad.brackets", "keypad.percent", "keypad.divide"],
        ["keypad.digit.7", "keypad.digit.8",  "keypad.digit.9", "keypad.times"],
        ["keypad.digit.4", "keypad.digit.5",  "keypad.digit.6", "keypad.minus"],
        ["keypad.digit.1", "keypad.digit.2",  "keypad.digit.3", "keypad.plus"],
        ["keypad.sign",    "keypad.digit.0",  "keypad.point",   "keypad.equals"]
      ], "gap": 10, "pad": [0, 14, 14, 14], "weight": 1.6 }
    ] } }],

    "scientific": [
      { "styles": { "function": { "size": 15 } }, "root": { "column": [
        { "column": [
          { "row": [{ "space": 1 }, { "slot": "tools.look" }], "pad": [4, 14, 0, 0] },
          { "column": [{ "slot": "display.primary", "weight": 1 }, { "slot": "display.result" }], "gap": 6, "pad": [0, 24, 8, 24], "weight": 1 }
        ], "weight": 1 },
        { "row": [
          { "slot": "tools.history" }, { "slot": "tools.converter" }, { "slot": "tools.programmer" }, { "slot": "tools.scientific" },
          { "slot": "display.angle" }, { "space": 1 }, { "slot": "tools.feedback" }, { "slot": "tools.backspace" }
        ], "pad": [2, 14] },
        { "column": [{ "slot": "science.keys" }], "pad": [0, 14, 8, 14] },
        { "grid": [
          ["keypad.clear",   "keypad.brackets", "keypad.percent", "keypad.divide"],
          ["keypad.digit.7", "keypad.digit.8",  "keypad.digit.9", "keypad.times"],
          ["keypad.digit.4", "keypad.digit.5",  "keypad.digit.6", "keypad.minus"],
          ["keypad.digit.1", "keypad.digit.2",  "keypad.digit.3", "keypad.plus"],
          ["keypad.sign",    "keypad.digit.0",  "keypad.point",   "keypad.equals"]
        ], "gap": 10, "pad": [0, 14, 14, 14], "weight": 1.8 }
      ] } },
      { "when": "short", "styles": { "display": { "size": 40 }, "result": { "size": 22 }, "function": { "size": 15 }, "digit": { "size": 28 }, "operator": { "size": 26 }, "clear": { "size": 26 }, "equals": { "size": 28 } },
        "root": { "column": [
        { "column": [{ "slot": "display.primary", "weight": 1 }, { "slot": "display.result" }], "gap": 4, "pad": [4, 24, 4, 24], "weight": 1 },
        { "row": [
          { "slot": "tools.history", "weight": 1 }, { "slot": "tools.converter", "weight": 1 }, { "slot": "tools.programmer", "weight": 1 }, { "slot": "tools.scientific", "weight": 1 },
          { "slot": "tools.look", "weight": 1 }, { "slot": "tools.feedback", "weight": 1 }, { "slot": "tools.backspace", "weight": 1 }
        ], "pad": [0, 10] },
        { "column": [{ "slot": "science.keys" }], "pad": [0, 14, 8, 14] },
        { "grid": [
          ["keypad.clear",   "keypad.brackets", "keypad.percent", "keypad.divide"],
          ["keypad.digit.7", "keypad.digit.8",  "keypad.digit.9", "keypad.times"],
          ["keypad.digit.4", "keypad.digit.5",  "keypad.digit.6", "keypad.minus"],
          ["keypad.digit.1", "keypad.digit.2",  "keypad.digit.3", "keypad.plus"],
          ["keypad.sign",    "keypad.digit.0",  "keypad.point",   "keypad.equals"]
        ], "gap": 8, "pad": [0, 14, 12, 14], "weight": 2.6 }
      ] } }
    ],

    "sideways": [{
      "styles": {
        "display": { "size": 34 }, "result": { "size": 20 }, "function": { "size": 15 },
        "digit": { "size": 28 }, "operator": { "size": 26 }, "clear": { "size": 26 }, "equals": { "size": 28 }
      },
      "root": { "column": [
        { "row": [
          { "slot": "tools.history" }, { "slot": "tools.converter" }, { "slot": "tools.programmer" }, { "slot": "tools.look" }, { "slot": "tools.feedback" },
          { "slot": "display.angle" },
          { "column": [{ "slot": "display.primary" }, { "slot": "display.result" }], "weight": 1 },
          { "slot": "tools.backspace" }
        ], "gap": 2, "pad": [0, 14, 2, 14] },
        { "row": [
          { "grid": [
            ["keypad.second",    "keypad.hyp",   "keypad.angle", "keypad.pi",   "keypad.e",       "keypad.rand"],
            ["keypad.sin",       "keypad.cos",   "keypad.tan",   "keypad.ln",   "keypad.log",     "keypad.log2"],
            ["keypad.square",    "keypad.power", "keypad.root",  "keypad.cbrt", "keypad.inverse", "keypad.abs"],
            ["keypad.factorial", "keypad.ncr",   "keypad.npr",   "keypad.mod",  "keypad.powe",    "keypad.pow10"]
          ], "gap": 6, "weight": 1.2 },
          { "grid": [
            ["keypad.clear",   "keypad.brackets", "keypad.percent", "keypad.divide"],
            ["keypad.digit.7", "keypad.digit.8",  "keypad.digit.9", "keypad.times"],
            ["keypad.digit.4", "keypad.digit.5",  "keypad.digit.6", "keypad.minus"],
            ["keypad.digit.1", "keypad.digit.2",  "keypad.digit.3", "keypad.plus"],
            ["keypad.sign",    "keypad.digit.0",  "keypad.point",   "keypad.equals"]
          ], "gap": 6, "weight": 1 }
        ], "gap": 10, "pad": [0, 14, 10, 14], "weight": 1 }
      ] }
    }],

    "history": [
      { "root": { "column": [
        { "column": [
          { "row": [{ "space": 1 }, { "slot": "tools.look" }], "pad": [4, 14, 0, 0] },
          { "column": [{ "slot": "display.primary", "weight": 1 }, { "slot": "display.result" }], "gap": 6, "pad": [0, 24, 8, 24], "weight": 1 }
        ], "weight": 1 },
        { "row": [
          { "slot": "tools.history" }, { "slot": "tools.converter" }, { "slot": "tools.programmer" }, { "slot": "tools.scientific" },
          { "space": 1 }, { "slot": "tools.feedback" }, { "slot": "tools.backspace" }
        ], "pad": [2, 14] },
        { "column": [{ "slot": "history.page", "weight": 1 }], "pad": [0, 14, 14, 14], "weight": 1.6 }
      ] } },
      { "when": "wide", "styles": { "display": { "size": 34 }, "result": { "size": 20 } }, "root": { "column": [
        { "row": [
          { "slot": "tools.history" }, { "slot": "tools.converter" }, { "slot": "tools.programmer" }, { "slot": "tools.scientific" }, { "slot": "tools.look" }, { "slot": "tools.feedback" },
          { "column": [{ "slot": "display.primary" }, { "slot": "display.result" }], "weight": 1 },
          { "slot": "tools.backspace" }
        ], "gap": 2, "pad": [0, 14] },
        { "column": [{ "slot": "history.page", "weight": 1 }], "pad": [0, 14, 10, 14], "weight": 1 }
      ] } }
    ],

    "converter": [
      { "styles": { "display": { "size": 36 }, "result": { "weight": "light" } }, "root": { "column": [
        { "column": [
          { "space": 1 },
          { "slot": "convert.categories" },
          { "row": [{ "slot": "convert.value", "weight": 1 }, { "slot": "convert.from" }], "gap": 10, "pad": [6, 0, 0, 0] },
          { "row": [{ "space": 1 }, { "slot": "convert.swap", "width": 76 }] },
          { "row": [{ "slot": "convert.result", "weight": 1 }, { "slot": "convert.to" }], "gap": 10 }
        ], "pad": [8, 20], "weight": 1 },
        { "row": [
          { "slot": "tools.history" }, { "slot": "tools.converter" }, { "slot": "tools.programmer" }, { "slot": "tools.scientific" },
          { "space": 1 }, { "slot": "tools.feedback" }, { "slot": "tools.backspace" }
        ], "pad": [2, 14] },
        { "grid": [
          ["keypad.clear",   "keypad.brackets", "keypad.percent", "keypad.divide"],
          ["keypad.digit.7", "keypad.digit.8",  "keypad.digit.9", "keypad.times"],
          ["keypad.digit.4", "keypad.digit.5",  "keypad.digit.6", "keypad.minus"],
          ["keypad.digit.1", "keypad.digit.2",  "keypad.digit.3", "keypad.plus"],
          ["keypad.sign",    "keypad.digit.0",  "keypad.point",   "keypad.equals"]
        ], "gap": 10, "pad": [0, 14, 14, 14], "weight": 1.6 }
      ] } },
      { "when": "short", "styles": { "display": { "size": 32 }, "result": { "size": 24, "weight": "light" }, "digit": { "size": 28 }, "operator": { "size": 26 }, "clear": { "size": 26 }, "equals": { "size": 28 } },
        "root": { "column": [
        { "column": [
          { "slot": "convert.categories" },
          { "row": [{ "slot": "convert.value", "weight": 1 }, { "slot": "convert.from" }], "gap": 10, "pad": [6, 0, 0, 0] },
          { "row": [{ "space": 1 }, { "slot": "convert.swap", "width": 76, "height": 44 }] },
          { "row": [{ "slot": "convert.result", "weight": 1 }, { "slot": "convert.to" }], "gap": 10 }
        ], "pad": [8, 20, 4, 20] },
        { "row": [
          { "slot": "tools.history" }, { "slot": "tools.converter" }, { "slot": "tools.programmer" }, { "slot": "tools.scientific" },
          { "space": 1 }, { "slot": "tools.feedback" }, { "slot": "tools.backspace" }
        ], "pad": [0, 14] },
        { "grid": [
          ["keypad.clear",   "keypad.brackets", "keypad.percent", "keypad.divide"],
          ["keypad.digit.7", "keypad.digit.8",  "keypad.digit.9", "keypad.times"],
          ["keypad.digit.4", "keypad.digit.5",  "keypad.digit.6", "keypad.minus"],
          ["keypad.digit.1", "keypad.digit.2",  "keypad.digit.3", "keypad.plus"],
          ["keypad.sign",    "keypad.digit.0",  "keypad.point",   "keypad.equals"]
        ], "gap": 8, "pad": [0, 14, 12, 14], "weight": 1 }
      ] } },
      { "when": "wide", "styles": { "display": { "size": 32 }, "result": { "size": 24, "weight": "light" }, "digit": { "size": 28 }, "operator": { "size": 26 }, "clear": { "size": 26 }, "equals": { "size": 28 } },
        "root": { "row": [
        { "column": [
          { "space": 1 },
          { "slot": "convert.categories" },
          { "row": [{ "slot": "convert.value", "weight": 1 }, { "slot": "convert.from" }], "gap": 10, "pad": [6, 0, 0, 0] },
          { "row": [{ "space": 1 }, { "slot": "convert.swap", "width": 76 }] },
          { "row": [{ "slot": "convert.result", "weight": 1 }, { "slot": "convert.to" }], "gap": 10 },
          { "row": [
            { "slot": "tools.history", "weight": 1 }, { "slot": "tools.converter", "weight": 1 }, { "slot": "tools.programmer", "weight": 1 }, { "slot": "tools.scientific", "weight": 1 },
            { "slot": "tools.feedback", "weight": 1 }, { "slot": "tools.backspace", "weight": 1 }
          ], "pad": [8, 0, 0, 0] }
        ], "pad": [8, 10, 4, 14], "weight": 1 },
        { "grid": [
          ["keypad.clear",   "keypad.brackets", "keypad.percent", "keypad.divide"],
          ["keypad.digit.7", "keypad.digit.8",  "keypad.digit.9", "keypad.times"],
          ["keypad.digit.4", "keypad.digit.5",  "keypad.digit.6", "keypad.minus"],
          ["keypad.digit.1", "keypad.digit.2",  "keypad.digit.3", "keypad.plus"],
          ["keypad.sign",    "keypad.digit.0",  "keypad.point",   "keypad.equals"]
        ], "gap": 6, "pad": [12, 14, 12, 4], "weight": 1 }
      ] } }
    ],

    "programmer": [
      { "styles": { "display": { "size": 36 }, "digit": { "size": 30 }, "operator": { "size": 28 }, "clear": { "size": 28 }, "equals": { "size": 30 } },
        "root": { "column": [
        { "column": [
          { "slot": "programmer.typed", "weight": 1 },
          { "slot": "programmer.hex" }, { "slot": "programmer.dec" }, { "slot": "programmer.oct" }, { "slot": "programmer.bin" }
        ], "gap": 2, "pad": [8, 20, 0, 20], "weight": 1 },
        { "row": [
          { "slot": "tools.history" }, { "slot": "tools.converter" }, { "slot": "tools.programmer" },
          { "space": 1 }, { "slot": "tools.feedback" }, { "slot": "tools.backspace" }
        ], "pad": [0, 14] },
        { "grid": [
          ["keypad.hex.a", "keypad.and",     "keypad.or",      "keypad.xor",     "keypad.clear"],
          ["keypad.hex.b", "keypad.not",     "keypad.shl",     "keypad.shr",     "keypad.divide"],
          ["keypad.hex.c", "keypad.digit.7", "keypad.digit.8", "keypad.digit.9", "keypad.times"],
          ["keypad.hex.d", "keypad.digit.4", "keypad.digit.5", "keypad.digit.6", "keypad.minus"],
          ["keypad.hex.e", "keypad.digit.1", "keypad.digit.2", "keypad.digit.3", "keypad.plus"],
          ["keypad.hex.f", "keypad.sign",    "keypad.digit.0", "keypad.mod",     "keypad.equals"]
        ], "gap": 8, "pad": [0, 14, 12, 14], "weight": 1.7 }
      ] } },
      { "when": "wide", "styles": { "display": { "size": 28 }, "function": { "size": 15 }, "digit": { "size": 25 }, "operator": { "size": 25 }, "clear": { "size": 25 }, "equals": { "size": 25 } },
        "root": { "row": [
        { "column": [
          { "slot": "programmer.typed", "weight": 1 },
          { "slot": "programmer.hex" }, { "slot": "programmer.dec" }, { "slot": "programmer.oct" }, { "slot": "programmer.bin" },
          { "row": [
            { "slot": "tools.history" }, { "slot": "tools.converter" }, { "slot": "tools.programmer" },
            { "space": 1 }, { "slot": "tools.feedback" }, { "slot": "tools.backspace" }
          ] }
        ], "pad": [4, 10, 4, 14], "weight": 1 },
        { "grid": [
          ["keypad.hex.a", "keypad.and",     "keypad.or",      "keypad.xor",     "keypad.clear"],
          ["keypad.hex.b", "keypad.not",     "keypad.shl",     "keypad.shr",     "keypad.divide"],
          ["keypad.hex.c", "keypad.digit.7", "keypad.digit.8", "keypad.digit.9", "keypad.times"],
          ["keypad.hex.d", "keypad.digit.4", "keypad.digit.5", "keypad.digit.6", "keypad.minus"],
          ["keypad.hex.e", "keypad.digit.1", "keypad.digit.2", "keypad.digit.3", "keypad.plus"],
          ["keypad.hex.f", "keypad.sign",    "keypad.digit.0", "keypad.mod",     "keypad.equals"]
        ], "gap": 6, "pad": [12, 14, 12, 4], "weight": 1 }
      ] } }
    ]
  }
}"""

/** Colours, corners and a font, on the app's own arrangement: stage 1. */
private const val PAPER = """{
  "format": 1, "app": "calculator", "contract": 1,
  "id": "dev.kpui.paper", "name": "Paper", "author": "kpui",
  "tokens": {
    "colors": {
      "light": { "window": "#fbf7ee", "surface": "#f1eadb", "text": "#2a2420", "textMuted": "#6b6054", "accent": "#9a3b26", "onAccent": "#fff8ec", "danger": "#a3222b" },
      "dark": { "window": "#1b1815", "surface": "#2a2521", "text": "#efe6d8", "textMuted": "#b3a797", "accent": "#e79a7e", "onAccent": "#2a120a", "danger": "#ff8f85" }
    },
    "sizes": { "keyCorners": 12 },
    "corners": "square", "font": "serif"
  },
  "styles": {
    "digit":    { "fill": "window", "size": 34, "radius": "keyCorners" },
    "operator": { "radius": "keyCorners" },
    "clear":    { "radius": "keyCorners" },
    "equals":   { "size": 34, "radius": "keyCorners" },
    "function": { "radius": "keyCorners" }
  }
}"""

/** A pocket calculator: a display behind glass, keys like buttons, one set of colours for day and night. */
private const val POCKET = """{
  "format": 1, "app": "calculator", "contract": 1,
  "id": "dev.kpui.pocket", "name": "Pocket", "author": "kpui",
  "tokens": {
    "colors": {
      "dark": {
        "window": "#1e1c1b", "surface": "#383431", "text": "#f5f1ea", "textMuted": "#b8b0a6", "accent": "#f2c230", "onAccent": "#1e1c1b", "danger": "#ff8a75",
        "glass": "#b9c2a8", "ink": "#1d2118", "brown": "#6b4a35", "red": "#8c2f26"
      }
    },
    "sizes": { "keyCorners": 28, "gap": 8, "edge": 14 },
    "corners": "round"
  },
  "styles": {
    "glass":    { "fill": "glass", "radius": 10 },
    "display":  { "text": "ink", "size": 44, "weight": "normal", "font": "mono" },
    "result":   { "text": "#3f4638", "size": 24, "font": "mono" },
    "digit":    { "radius": "keyCorners" },
    "operator": { "fill": "brown", "text": "text", "radius": "keyCorners" },
    "clear":    { "fill": "red", "text": "text", "radius": "keyCorners" },
    "equals":   { "radius": "keyCorners" },
    "function": { "fill": "window", "border": "surface", "radius": "keyCorners" },
    "swap":     { "fill": "brown", "text": "text", "radius": "keyCorners" }
  },
  "screens": {
    "basic": [{ "root": { "column": [
      { "column": [{ "slot": "display.primary", "weight": 1 }, { "slot": "display.result" }], "style": "glass", "pad": [8, 16], "weight": 1 },
      { "row": [
        { "slot": "tools.history" }, { "slot": "tools.converter" }, { "slot": "tools.programmer" }, { "slot": "tools.scientific" },
        { "space": 1 }, { "slot": "tools.feedback" }, { "slot": "tools.look" }
      ] },
      { "grid": [
        ["keypad.clear",   "keypad.brackets", "keypad.percent", "tools.backspace"],
        ["keypad.digit.7", "keypad.digit.8",  "keypad.digit.9", "keypad.divide"],
        ["keypad.digit.4", "keypad.digit.5",  "keypad.digit.6", "keypad.times"],
        ["keypad.digit.1", "keypad.digit.2",  "keypad.digit.3", "keypad.minus"],
        ["keypad.sign",    "keypad.digit.0",  "keypad.point",   "keypad.plus"],
        ["keypad.equals",  "keypad.equals",   "keypad.equals",  "keypad.equals"]
      ], "gap": "gap", "weight": 2.3 }
    ], "gap": "gap", "pad": "edge" } }],

    "scientific": [{ "styles": {
      "display": { "size": 36 }, "result": { "size": 18 }, "function": { "size": 15, "radius": 22 },
      "digit": { "size": 26, "radius": 22 }, "operator": { "size": 24, "radius": 22 }, "clear": { "size": 24, "radius": 22 }, "equals": { "size": 30, "radius": 22 }
    }, "root": { "column": [
      { "column": [{ "slot": "display.primary", "weight": 1 }, { "slot": "display.result" }], "style": "glass", "pad": [0, 14, 4, 14], "weight": 1 },
      { "row": [
        { "slot": "tools.history" }, { "slot": "tools.converter" }, { "slot": "tools.programmer" }, { "slot": "tools.scientific" }, { "slot": "display.angle" },
        { "space": 1 }, { "slot": "tools.feedback" }, { "slot": "tools.look" }
      ] },
      { "grid": [
        ["keypad.second",    "keypad.hyp",     "keypad.angle",   "keypad.pi",     "keypad.e",        "keypad.rand"],
        ["keypad.sin",       "keypad.cos",     "keypad.tan",     "keypad.ln",     "keypad.log",      "keypad.log2"],
        ["keypad.square",    "keypad.power",   "keypad.root",    "keypad.cbrt",   "keypad.inverse",  "keypad.abs"],
        ["keypad.factorial", "keypad.ncr",     "keypad.npr",     "keypad.mod",    "keypad.powe",     "keypad.pow10"],
        ["keypad.digit.7",   "keypad.digit.8", "keypad.digit.9", "keypad.divide", "keypad.clear",    "tools.backspace"],
        ["keypad.digit.4",   "keypad.digit.5", "keypad.digit.6", "keypad.times",  "keypad.brackets", "keypad.percent"],
        ["keypad.digit.1",   "keypad.digit.2", "keypad.digit.3", "keypad.minus",  "keypad.equals",   "keypad.equals"],
        ["keypad.sign",      "keypad.digit.0", "keypad.point",   "keypad.plus",   "keypad.equals",   "keypad.equals"]
      ], "gap": 5, "weight": 4.3 }
    ], "gap": 2, "pad": [8, 10] } }],

    "sideways": [{ "styles": {
      "display": { "size": 32 }, "result": { "size": 18 }, "function": { "size": 15, "radius": 22 },
      "digit": { "size": 26, "radius": 22 }, "operator": { "size": 24, "radius": 22 }, "clear": { "size": 24, "radius": 22 }, "equals": { "size": 30, "radius": 22 }
    }, "root": { "column": [
      { "row": [
        { "slot": "tools.history" }, { "slot": "tools.converter" }, { "slot": "tools.programmer" }, { "slot": "tools.look" }, { "slot": "tools.feedback" }, { "slot": "display.angle" },
        { "row": [{ "slot": "display.primary", "weight": 1 }, { "slot": "display.result" }], "style": "glass", "gap": 10, "pad": [2, 12], "weight": 1 }
      ] },
      { "grid": [
        ["keypad.second", "keypad.sin", "keypad.square",  "keypad.ln",   "keypad.factorial", "keypad.digit.7", "keypad.digit.8", "keypad.digit.9", "keypad.divide", "tools.backspace"],
        ["keypad.hyp",    "keypad.cos", "keypad.power",   "keypad.log",  "keypad.ncr",       "keypad.digit.4", "keypad.digit.5", "keypad.digit.6", "keypad.times",  "keypad.clear"],
        ["keypad.angle",  "keypad.tan", "keypad.root",    "keypad.log2", "keypad.npr",       "keypad.digit.1", "keypad.digit.2", "keypad.digit.3", "keypad.minus",  "keypad.brackets"],
        ["keypad.pi",     "keypad.abs", "keypad.cbrt",    "keypad.powe", "keypad.mod",       "keypad.sign",    "keypad.digit.0", "keypad.point",   "keypad.plus",   "keypad.percent"],
        ["keypad.e",      "keypad.rand", "keypad.inverse", "keypad.pow10", null,             "keypad.equals",  "keypad.equals",  "keypad.equals",  "keypad.equals", "keypad.equals"]
      ], "gap": 5, "weight": 1 }
    ], "gap": 8, "pad": [8, 12] } }],

    "converter": [{ "styles": { "display": { "size": 40 }, "result": { "size": 28 } }, "root": { "column": [
      { "slot": "convert.categories" },
      { "column": [
        { "space": 1 },
        { "row": [{ "slot": "convert.value", "weight": 1 }, { "slot": "convert.from" }], "gap": 10 },
        { "space": 0.6 },
        { "row": [{ "slot": "convert.result", "weight": 1 }, { "slot": "convert.to" }], "gap": 10 },
        { "space": 1 }
      ], "style": "glass", "pad": [4, 14], "weight": 1 },
      { "row": [
        { "slot": "tools.history" }, { "slot": "tools.converter" }, { "slot": "tools.programmer" }, { "slot": "tools.scientific" }, { "space": 1 }, { "slot": "tools.feedback" }
      ] },
      { "grid": [
        ["keypad.digit.7", "keypad.digit.8", "keypad.digit.9", "keypad.clear"],
        ["keypad.digit.4", "keypad.digit.5", "keypad.digit.6", "tools.backspace"],
        ["keypad.digit.1", "keypad.digit.2", "keypad.digit.3", "convert.swap"],
        ["keypad.sign",    "keypad.digit.0", "keypad.point",   "convert.swap"]
      ], "gap": "gap", "weight": 2 }
    ], "gap": "gap", "pad": "edge" } }],

    "programmer": [{ "styles": {
      "display": { "size": 30 }, "function": { "size": 15 },
      "base": { "text": "#3f4638", "font": "mono", "radius": 6, "fillOn": "ink", "textOn": "glass" },
      "digit": { "size": 26 }, "operator": { "size": 26 }, "clear": { "size": 26 }, "equals": { "size": 26 }
    }, "root": { "column": [
      { "column": [
        { "slot": "programmer.typed", "weight": 1 },
        { "slot": "programmer.hex" }, { "slot": "programmer.dec" }, { "slot": "programmer.oct" }, { "slot": "programmer.bin" }
      ], "style": "glass", "pad": [2, 6, 4, 6], "weight": 1 },
      { "row": [
        { "slot": "tools.history" }, { "slot": "tools.converter" }, { "slot": "tools.programmer" }, { "space": 1 }, { "slot": "tools.feedback" }, { "slot": "tools.backspace" }
      ] },
      { "grid": [
        ["keypad.hex.a", "keypad.hex.b",   "keypad.hex.c",   "keypad.and", "keypad.or",     "keypad.clear"],
        ["keypad.hex.d", "keypad.hex.e",   "keypad.hex.f",   "keypad.xor", "keypad.not",    "keypad.divide"],
        ["keypad.digit.7", "keypad.digit.8", "keypad.digit.9", "keypad.shl", "keypad.shr",  "keypad.times"],
        ["keypad.digit.4", "keypad.digit.5", "keypad.digit.6", "keypad.mod", "keypad.sign",   "keypad.minus"],
        ["keypad.digit.1", "keypad.digit.2", "keypad.digit.3", "keypad.equals", "keypad.equals", "keypad.plus"],
        ["keypad.digit.0", "keypad.digit.0", "keypad.digit.0", "keypad.equals", "keypad.equals", "keypad.plus"]
      ], "gap": 6, "weight": 1.6 }
    ], "gap": 4, "pad": [10, 12] } }]
  }
}"""

/** A till: what was calculated stays on the roll above the keys, and the signs are on the left. */
private const val TILL_ROLL = """{
  "format": 1, "app": "calculator", "contract": 1,
  "id": "dev.kpui.till-roll", "name": "Till roll", "author": "kpui",
  "tokens": {
    "colors": {
      "light": {
        "window": "#e88a5c", "surface": "#fff4e6", "text": "#241a12", "textMuted": "#3f2c1f", "accent": "#5a1f0c", "onAccent": "#fff4e6", "danger": "#7a0f0f",
        "paper": "#fffaf0", "faded": "#6b5d50", "dark": "#3a1a0e"
      }
    },
    "sizes": { "gap": 8, "edge": 12, "keyCorners": 40 },
    "corners": "round"
  },
  "styles": {
    "paper":    { "fill": "paper", "radius": 4 },
    "history":  { "text": "faded", "size": 16, "font": "mono" },
    "display":  { "size": 38, "weight": "normal", "font": "mono" },
    "result":   { "text": "faded", "size": 22, "font": "mono" },
    "tool":     { "text": "text" },
    "digit":    { "size": 28, "radius": "keyCorners" },
    "operator": { "fill": "dark", "text": "surface", "radius": "keyCorners" },
    "clear":    { "fill": "dark", "text": "#ffb59f", "radius": "keyCorners" },
    "equals":   { "fill": "text", "text": "paper", "size": 34, "radius": "keyCorners" },
    "function": { "radius": "keyCorners" }
  },
  "screens": {
    "basic": [{ "root": { "column": [
      { "column": [
        { "slot": "history.list", "weight": 1 }, { "slot": "display.primary" }, { "slot": "display.result" }
      ], "style": "paper", "pad": [6, 12], "weight": 1 },
      { "row": [
        { "slot": "tools.history" }, { "slot": "tools.converter" }, { "slot": "tools.programmer" }, { "slot": "tools.scientific" },
        { "space": 1 }, { "slot": "tools.feedback" }, { "slot": "tools.look" }
      ] },
      { "row": [
        { "grid": [["keypad.plus"], ["keypad.minus"], ["keypad.times"], ["keypad.divide"], ["keypad.percent"]], "gap": "gap", "weight": 1 },
        { "grid": [
          ["keypad.clear",   "keypad.brackets", "tools.backspace"],
          ["keypad.digit.7", "keypad.digit.8",  "keypad.digit.9"],
          ["keypad.digit.4", "keypad.digit.5",  "keypad.digit.6"],
          ["keypad.digit.1", "keypad.digit.2",  "keypad.digit.3"],
          ["keypad.sign",    "keypad.digit.0",  "keypad.point"]
        ], "gap": "gap", "weight": 3 }
      ], "gap": "gap", "weight": 1.55 },
      { "row": [{ "slot": "keypad.equals", "weight": 1 }] }
    ], "gap": "gap", "pad": "edge" } }],

    "history": [{ "root": { "column": [
      { "column": [
        { "column": [{ "slot": "history.page", "weight": 1 }], "weight": 1 }, { "slot": "display.primary" }, { "slot": "display.result" }
      ], "style": "paper", "pad": [6, 12], "weight": 1 },
      { "row": [
        { "slot": "tools.history" }, { "slot": "tools.converter" }, { "slot": "tools.programmer" }, { "slot": "tools.scientific" },
        { "space": 1 }, { "slot": "tools.feedback" }, { "slot": "tools.look" }, { "slot": "tools.backspace" }
      ] }
    ], "gap": "gap", "pad": "edge" } }]
  }
}"""

/** The tools on top, and five columns with the operators beside the digits. */
private const val NUMPAD = """{
  "format": 1, "app": "calculator", "contract": 1,
  "id": "dev.kpui.numpad", "name": "Numpad", "author": "kpui",
  "tokens": {
    "colors": {
      "light": { "window": "#eef0f8", "surface": "#ffffff", "text": "#14162b", "textMuted": "#5a5f7d", "accent": "#4338ca", "onAccent": "#ffffff", "danger": "#c0262d" },
      "dark": { "window": "#0e1020", "surface": "#1c2036", "text": "#e9ebfa", "textMuted": "#a0a6c8", "accent": "#a5b4fc", "onAccent": "#14162b", "danger": "#ff8a8a" }
    },
    "sizes": { "keyCorners": 14 },
    "corners": "round"
  },
  "styles": {
    "digit":    { "radius": "keyCorners" },
    "operator": { "fill": "accent", "text": "onAccent", "radius": "keyCorners" },
    "clear":    { "radius": "keyCorners" },
    "equals":   { "fill": "text", "text": "window", "radius": "keyCorners" },
    "function": { "radius": "keyCorners" }
  },
  "screens": {
    "basic": [{ "root": { "column": [
      { "row": [
        { "slot": "tools.history" }, { "slot": "tools.converter" }, { "slot": "tools.programmer" }, { "slot": "tools.scientific" },
        { "space": 1 }, { "slot": "tools.feedback" }, { "slot": "tools.look" }
      ], "pad": [4, 0, 0, 0] },
      { "column": [{ "slot": "display.primary", "weight": 1 }, { "slot": "display.result" }], "gap": 6, "pad": [0, 10, 14, 10], "weight": 1 },
      { "grid": [
        ["keypad.digit.7", "keypad.digit.8", "keypad.digit.9", "keypad.divide", "tools.backspace"],
        ["keypad.digit.4", "keypad.digit.5", "keypad.digit.6", "keypad.times",  "keypad.clear"],
        ["keypad.digit.1", "keypad.digit.2", "keypad.digit.3", "keypad.minus",  "keypad.brackets"],
        ["keypad.sign",    "keypad.digit.0", "keypad.point",   "keypad.plus",   "keypad.percent"],
        ["keypad.equals",  "keypad.equals",  "keypad.equals",  "keypad.equals", "keypad.equals"]
      ], "gap": 8, "weight": 1.5 }
    ], "pad": [0, 14, 14, 14] } }],

    "scientific": [{ "styles": { "display": { "size": 40 }, "result": { "size": 22 }, "function": { "size": 15 } }, "root": { "column": [
      { "row": [
        { "slot": "tools.history" }, { "slot": "tools.converter" }, { "slot": "tools.programmer" }, { "slot": "tools.scientific" }, { "slot": "display.angle" },
        { "space": 1 }, { "slot": "tools.feedback" }, { "slot": "tools.look" }
      ], "pad": [4, 0, 0, 0] },
      { "column": [{ "slot": "display.primary", "weight": 1 }, { "slot": "display.result" }], "gap": 4, "pad": [0, 10, 8, 10], "weight": 1 },
      { "column": [{ "slot": "science.keys" }], "pad": [0, 0, 8, 0] },
      { "grid": [
        ["keypad.digit.7", "keypad.digit.8", "keypad.digit.9", "keypad.divide", "tools.backspace"],
        ["keypad.digit.4", "keypad.digit.5", "keypad.digit.6", "keypad.times",  "keypad.clear"],
        ["keypad.digit.1", "keypad.digit.2", "keypad.digit.3", "keypad.minus",  "keypad.brackets"],
        ["keypad.sign",    "keypad.digit.0", "keypad.point",   "keypad.plus",   "keypad.percent"],
        ["keypad.equals",  "keypad.equals",  "keypad.equals",  "keypad.equals", "keypad.equals"]
      ], "gap": 8, "weight": 2.2 }
    ], "pad": [0, 14, 14, 14] } }]
  }
}"""

/** The manifests that come with the calculator; the tests check that each is clean. */
internal val calculatorManifests: List<String> = listOf(PAPER, POCKET, TILL_ROLL, NUMPAD)

/** The calculator's skins and the one chosen, kept in [settings]. Those of the user that have pictures are kept in [files]; without it they cannot be added. */
fun calculatorSkins(settings: SettingsStore = SettingsStore.inMemory(), files: SkinFiles? = null): SkinHost =
    SkinHost(CalculatorContract, calculatorManifests, settings, files, ::reasonOf)

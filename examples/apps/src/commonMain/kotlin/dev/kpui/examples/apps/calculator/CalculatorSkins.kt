package dev.kpui.examples.apps.calculator

import dev.kpui.*
import dev.kpui.examples.apps.kpuiThemes
import dev.kpui.examples.apps.skin.*

/** The regions of the calculator's screen, by the names skins use. */
internal object CalculatorRegion {
    const val DISPLAY = "display"
    const val TOOLS = "tools"
    const val KEYPAD = "keypad"
}

private fun key(id: String, role: String, sign: String, label: String) = SlotSpec("keypad.$id", role, sign, label)

/** The basic keys. All are required: a skin that left one out would take away what it does. */
private val keypadSlots = (0..9).map { SlotSpec("keypad.digit.$it", "digit", "$it", "$it") } + listOf(
    key("point", "digit", ".", "Decimal point"),
    key("sign", "digit", "+/−", "Plus or minus"),
    key("clear", "clear", "C", "Clear"),
    key("brackets", "operator", "( )", "Brackets"),
    key("percent", "operator", "%", "Per cent"),
    key("divide", "operator", "÷", "Divided by"),
    key("times", "operator", "×", "Times"),
    key("minus", "operator", "−", "Minus"),
    key("plus", "operator", "+", "Plus"),
    key("equals", "equals", "=", "Equals"),
)

private val keypadGrid = SkinLayout.grid(
    listOf("clear brackets percent divide", "7 8 9 times", "4 5 6 minus", "1 2 3 plus", "sign 0 point equals")
        .map { row -> row.split(' ').map { if (it[0].isDigit()) "keypad.digit.$it" else "keypad.$it" } },
)

private val keySizes = 14f..40f

private val displayRole = RoleSpec("display", { it.window }, { it.text }, 52f, 36f..60f, FontWeight.Light, shrinks = true)

/**
 * What the calculator promises its skins: its keys, what they are called and look like, and how
 * small its screen can get. `docs/SKINS.md` has it for designers.
 */
val CalculatorContract: SkinContract = run {
    val themes = kpuiThemes()
    SkinContract(
        app = "calculator",
        version = 1,
        roles = listOf(
            RoleSpec("digit", { it.surface }, { it.text }, 30f, keySizes),
            RoleSpec("operator", { it.surface }, { it.accent }, 28f, keySizes),
            RoleSpec("clear", { it.surface }, { it.danger }, 28f, keySizes),
            RoleSpec("equals", { it.accent }, { it.onAccent }, 30f, keySizes),
            // Small signs such as the cube root: paler than the digits, yet read at a glance.
            RoleSpec("function", { it.surface }, { it.textMuted.mix(it.text, 0.4f) }, 18f, 12f..24f, FontWeight.Medium),
            displayRole,
            RoleSpec("preview", { it.window }, { it.textMuted }, 28f, 18f..32f, on = displayRole, shrinks = true),
        ),
        slots = keypadSlots,
        icons = listOf("tools.history", "tools.converter", "tools.programmer", "tools.scientific", "tools.backspace"),
        pairs = listOf(
            ContrastPair("text on the window", ColorToken.Text, ColorToken.Window),
            ContrastPair("muted text on the window", ColorToken.TextMuted, ColorToken.Window),
            ContrastPair("text on a surface", ColorToken.Text, ColorToken.Surface),
            ContrastPair("muted text on a surface", ColorToken.TextMuted, ColorToken.Surface),
            ContrastPair("the accent on the window", ColorToken.Accent, ColorToken.Window, LARGE_TEXT),
            ContrastPair("text on the accent", ColorToken.OnAccent, ColorToken.Accent),
            ContrastPair("danger on the window", ColorToken.Danger, ColorToken.Window, LARGE_TEXT),
        ),
        layout = SkinLayout(listOf(CalculatorRegion.DISPLAY, CalculatorRegion.TOOLS, CalculatorRegion.KEYPAD), columns = 4, rows = 5, grid = keypadGrid, share = 1.6f),
        gap = 10f,
        shares = 1.2f..2.2f,
        // With the drop that the apps are designed with (AppLook without a choice).
        light = themes.light.withCorners(CornerStyle.Drop, 10.px),
        dark = themes.dark.withCorners(CornerStyle.Drop, 10.px),
        // 360 × 640 with its bars, less the padding at the sides, the row of tools and the foot.
        room = { share -> (360f - 28f) to ((640f - 72f - 52f) * share / (1f + share) - 14f) },
    )
}

/** Colours, corners and a font: stage 1. */
private const val PAPER = """
{
  "format": 1, "app": "calculator", "contract": 1,
  "id": "dev.kpui.paper", "name": "Paper", "author": "kpui",
  "colors": {
    "light": { "window": "#fbf7ee", "surface": "#f1eadb", "text": "#2a2420", "textMuted": "#6b6054", "accent": "#9a3b26", "onAccent": "#fff8ec", "danger": "#a3222b" },
    "dark": { "window": "#1b1815", "surface": "#2a2521", "text": "#efe6d8", "textMuted": "#b3a797", "accent": "#e79a7e", "onAccent": "#2a120a", "danger": "#ff8f85" }
  },
  "shape": { "corners": "square", "radius": 12, "gap": 6 },
  "type": { "family": "serif" },
  "roles": {
    "digit": { "fill": "window", "size": 34 },
    "equals": { "size": 34 }
  }
}
"""

/** An arrangement of its own, a panel for the display and one set of colours for day and night: stage 2. */
private const val POCKET = """
{
  "format": 1, "app": "calculator", "contract": 1,
  "id": "dev.kpui.pocket", "name": "Pocket", "author": "kpui",
  "colors": {
    "dark": { "window": "#1e1c1b", "surface": "#383431", "text": "#f5f1ea", "textMuted": "#b8b0a6", "accent": "#f2c230", "onAccent": "#1e1c1b", "danger": "#ff8a75" }
  },
  "shape": { "corners": "round", "radius": 28, "gap": 8 },
  "roles": {
    "display": { "fill": "#b9c2a8", "text": "#1d2118", "size": 44, "weight": "normal", "radius": 10 },
    "preview": { "text": "#3f4638", "size": 24 },
    "operator": { "fill": "#6b4a35", "text": "#ffffff" },
    "clear": { "fill": "#8c2f26", "text": "#ffffff" }
  },
  "layout": {
    "share": 2.1,
    "grid": [
      ["keypad.clear",   "keypad.brackets", "keypad.percent", "keypad.sign"],
      ["keypad.digit.7", "keypad.digit.8",  "keypad.digit.9", "keypad.divide"],
      ["keypad.digit.4", "keypad.digit.5",  "keypad.digit.6", "keypad.times"],
      ["keypad.digit.1", "keypad.digit.2",  "keypad.digit.3", "keypad.minus"],
      ["keypad.digit.0", "keypad.digit.0",  "keypad.point",   "keypad.plus"],
      ["keypad.equals",  "keypad.equals",   "keypad.equals",  "keypad.equals"]
    ]
  }
}
"""

/** Five columns with the operators beside the digits, and the tools on top. */
private const val NUMPAD = """
{
  "format": 1, "app": "calculator", "contract": 1,
  "id": "dev.kpui.numpad", "name": "Numpad", "author": "kpui",
  "colors": {
    "light": { "window": "#eef0f8", "surface": "#ffffff", "text": "#14162b", "textMuted": "#5a5f7d", "accent": "#4338ca", "onAccent": "#ffffff", "danger": "#c0262d" },
    "dark": { "window": "#0e1020", "surface": "#1c2036", "text": "#e9ebfa", "textMuted": "#a0a6c8", "accent": "#a5b4fc", "onAccent": "#14162b", "danger": "#ff8a8a" }
  },
  "shape": { "corners": "round", "radius": 14, "gap": 8 },
  "roles": {
    "operator": { "fill": "accent", "text": "onAccent" },
    "equals": { "fill": "text", "text": "window" }
  },
  "layout": {
    "regions": ["tools", "display", "keypad"],
    "share": 1.3,
    "grid": [
      ["keypad.digit.7", "keypad.digit.8", "keypad.digit.9", "keypad.divide", "keypad.clear"],
      ["keypad.digit.4", "keypad.digit.5", "keypad.digit.6", "keypad.times",  "keypad.brackets"],
      ["keypad.digit.1", "keypad.digit.2", "keypad.digit.3", "keypad.minus",  "keypad.percent"],
      ["keypad.sign",    "keypad.digit.0", "keypad.point",   "keypad.plus",   "keypad.equals"]
    ]
  }
}
"""

/** The manifests that come with the calculator; the tests check that each is clean. */
internal val calculatorManifests: List<String> = listOf(PAPER, POCKET, NUMPAD)

private val builtInSkins: List<Skin> by lazy { calculatorManifests.mapNotNull { SkinValidator(CalculatorContract).check(it).skin } }

/** The calculator's skins and the one chosen, kept in [settings]. */
fun calculatorSkins(settings: SettingsStore = SettingsStore.inMemory()): SkinChoice = SkinChoice(CalculatorContract, builtInSkins, settings)

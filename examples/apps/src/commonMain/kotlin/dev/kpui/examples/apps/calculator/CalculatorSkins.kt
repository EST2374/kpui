package dev.kpui.examples.apps.calculator

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.kpuiThemes
import dev.kpui.examples.apps.reasonOf
import dev.kpui.skin.*

/** A key of the basic screen: its place in a skin, and what it presses in the model. */
class CalculatorKey(val slot: ActionSlot, val press: String)

/**
 * What the calculator promises its skins: everything on its basic screen, by names that stay.
 * All of it is required but the history, which has a page of its own besides: a skin that left
 * out a key would take away what it does. `docs/SKINS.md` has it for designers.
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

    val point = action("keypad.point", role = "digit", label = "Decimal point", sign = ".")

    val keys: List<CalculatorKey> = (0..9).map { CalculatorKey(action("keypad.digit.$it", role = "digit", label = "$it", sign = "$it"), "$it") } + listOf(
        CalculatorKey(point, "."),
        CalculatorKey(action("keypad.sign", role = "digit", label = "Plus or minus", sign = "+/−"), "±"),
        CalculatorKey(action("keypad.clear", role = "clear", label = "Clear", sign = "C"), "C"),
        CalculatorKey(action("keypad.brackets", role = "operator", label = "Brackets", sign = "( )"), "()"),
        CalculatorKey(action("keypad.percent", role = "operator", label = "Per cent", sign = "%"), "%"),
        CalculatorKey(action("keypad.divide", role = "operator", label = "Divided by", sign = "÷"), "÷"),
        CalculatorKey(action("keypad.times", role = "operator", label = "Times", sign = "×"), "×"),
        CalculatorKey(action("keypad.minus", role = "operator", label = "Minus", sign = "−"), "−"),
        CalculatorKey(action("keypad.plus", role = "operator", label = "Plus", sign = "+"), "+"),
        CalculatorKey(action("keypad.equals", role = "equals", label = "Equals", sign = "="), "="),
    )

    val basic = screen("basic", slots)

    // The keys of the scientific and the programmer's mode, which the app lays out itself.
    override val ownRoles: List<String> get() = listOf("function")
}

/** The app's own look, as a manifest like any other. */
private const val OWN_LOOK = """{
  "format": 1, "app": "calculator", "contract": 1, "id": "default", "name": "kpui",
  "styles": {
    "display":  { "text": "text", "size": 52, "weight": "light", "align": "end" },
    "result":   { "text": "textMuted", "size": 28, "align": "end" },
    "history":  { "text": "textMuted", "size": 16, "align": "end" },
    "tool":     { "text": "textMuted", "size": 24, "radius": 24, "corners": "round" },
    "digit":    { "fill": "surface", "text": "text", "size": 30, "radius": 20 },
    "operator": { "fill": "surface", "text": "accent", "size": 28, "radius": 20 },
    "clear":    { "fill": "surface", "text": "danger", "size": 28, "radius": 20 },
    "equals":   { "fill": "accent", "text": "onAccent", "size": 30, "radius": 20 },
    "function": { "fill": "surface", "text": "textMuted", "size": 18, "weight": "medium", "radius": 20 }
  },
  "screens": { "basic": [{ "root": { "column": [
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
  ] } }] }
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
    "sizes": { "key": 12 },
    "corners": "square", "font": "serif"
  },
  "styles": {
    "digit":    { "fill": "window", "size": 34, "radius": "key" },
    "operator": { "radius": "key" },
    "clear":    { "radius": "key" },
    "equals":   { "size": 34, "radius": "key" },
    "function": { "radius": "key" }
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
    "sizes": { "key": 28, "gap": 8, "edge": 14 },
    "corners": "round"
  },
  "styles": {
    "glass":    { "fill": "glass", "radius": 10 },
    "display":  { "text": "ink", "size": 44, "weight": "normal", "font": "mono" },
    "result":   { "text": "#3f4638", "size": 24, "font": "mono" },
    "digit":    { "radius": "key" },
    "operator": { "fill": "brown", "text": "text", "radius": "key" },
    "clear":    { "fill": "red", "text": "text", "radius": "key" },
    "equals":   { "radius": "key" },
    "function": { "radius": "key" }
  },
  "screens": { "basic": [{ "root": { "column": [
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
  ], "gap": "gap", "pad": "edge" } }] }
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
    "sizes": { "gap": 8, "edge": 12, "key": 40 },
    "corners": "round"
  },
  "styles": {
    "paper":    { "fill": "paper", "radius": 4 },
    "history":  { "text": "faded", "size": 16, "font": "mono" },
    "display":  { "size": 38, "weight": "normal", "font": "mono" },
    "result":   { "text": "faded", "size": 22, "font": "mono" },
    "tool":     { "text": "text" },
    "digit":    { "size": 28, "radius": "key" },
    "operator": { "fill": "dark", "text": "surface", "radius": "key" },
    "clear":    { "fill": "dark", "text": "#ffb59f", "radius": "key" },
    "equals":   { "fill": "text", "text": "paper", "size": 34, "radius": "key" },
    "function": { "radius": "key" }
  },
  "screens": { "basic": [{ "root": { "column": [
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
  ], "gap": "gap", "pad": "edge" } }] }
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
    "sizes": { "key": 14 },
    "corners": "round"
  },
  "styles": {
    "digit":    { "radius": "key" },
    "operator": { "fill": "accent", "text": "onAccent", "radius": "key" },
    "clear":    { "radius": "key" },
    "equals":   { "fill": "text", "text": "window", "radius": "key" },
    "function": { "radius": "key" }
  },
  "screens": { "basic": [{ "root": { "column": [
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
  ], "pad": [0, 14, 14, 14] } }] }
}"""

/** The manifests that come with the calculator; the tests check that each is clean. */
internal val calculatorManifests: List<String> = listOf(PAPER, POCKET, TILL_ROLL, NUMPAD)

/** The calculator's skins and the one chosen, kept in [settings]. */
fun calculatorSkins(settings: SettingsStore = SettingsStore.inMemory()): SkinHost = SkinHost(CalculatorContract, calculatorManifests, settings, ::reasonOf)

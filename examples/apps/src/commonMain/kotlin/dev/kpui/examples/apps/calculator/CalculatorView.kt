package dev.kpui.examples.apps.calculator

import dev.kpui.*
import dev.kpui.examples.apps.emptyPage
import dev.kpui.examples.apps.moving
import dev.kpui.examples.apps.pageHeight
import dev.kpui.examples.apps.pageWidth
import dev.kpui.examples.apps.whatsNew
import dev.kpui.examples.apps.kpuiThemes
import dev.kpui.examples.apps.FeedbackButton
import dev.kpui.examples.apps.counted
import dev.kpui.examples.apps.AppIcons
import dev.kpui.skin.*

/** The calculator's light and dark theme, starting in [mode]: the default apps' look and green. */
fun calculatorThemes(mode: ThemeMode = ThemeMode.System): Themes = kpuiThemes(mode)

/**
 * How numbers are written where the phone is: the decimal sign (`,` in Austria) and the sign
 * between groups of three digits. The calculator computes with a point; only what it shows
 * changes.
 */
data class NumberSymbols(val decimal: Char, val group: Char) {
    companion object {
        /** The symbols of the system's language and country. */
        fun system(): NumberSymbols = dev.kpui.examples.platform.systemNumberSigns.let { NumberSymbols(it.decimal, it.group) }

        /** A point and commas, as in English. */
        val English = NumberSymbols('.', ',')
    }
}

/** The groups of [CalculatorContract.scienceKeys], by what their slots are called after `keypad.`. */
private enum class ScienceGroup(val label: String, val keys: List<String>) {
    Trig("Trig", listOf("angle", "second", "hyp", "sin", "cos", "tan")),
    Powers("Powers", listOf("square", "power", "root", "cbrt", "inverse", "abs")),
    Log("Log", listOf("ln", "log", "log2", "powe", "pow10", "e")),
    More("More", listOf("pi", "factorial", "ncr", "npr", "mod", "rand")),
}

/** The programmer's mode's button: angle brackets around a slash, as code is drawn. */
internal const val ProgrammerIcon = "M8 7l-5 5 5 5M16 7l5 5-5 5M14 4l-4 16"

/** [digits] in groups of [size] from the right, a thin space between: `1111 0000`. */
internal fun groupedDigits(digits: String, size: Int): String {
    val negative = digits.startsWith("−")
    val body = digits.removePrefix("−")
    val out = StringBuilder()
    for ((i, c) in body.withIndex()) {
        if (i > 0 && (body.length - i) % size == 0) out.append(' ')
        out.append(c)
    }
    return (if (negative) "−" else "") + out
}

/** The scientific keys' button: a root sign over a line, as "f(x)" would be too small. */
internal const val ScientificIcon = "M3 13h3l3 7 5-16h7M14.5 10.5l5 5M19.5 10.5l-5 5"

/** The digits as a keyboard types them. */
private val DIGIT_KEYS = (0..9).map { it.toString() }.toSet()

// The signs a keyboard types, and the calculator's key for each.
private val SIGN_KEYS = mapOf("+" to "+", "-" to "−", "*" to "×", "/" to "÷", "%" to "%", "." to ".", "," to ".",
    "(" to "(", ")" to ")", "^" to "^", "!" to "!")

/**
 * The calculator's screen. What is on it depends on the mode, and where it is and how it looks on
 * the skin: here is only what each slot of [CalculatorContract] shows and does. Lying on its side,
 * the phone shows the scientific keys at all times. A keyboard types the digits.
 */
class CalculatorView(
    val model: CalculatorModel,
    val themes: Themes = calculatorThemes(),
    val symbols: NumberSymbols = NumberSymbols.system(),
    /** How it looks and is arranged; the host keeps the choice in its settings. */
    val skins: SkinHost = calculatorSkins(),
) : View() {
    private val look = SkinThemes(skins, themes)

    // Wishes and bugs, as an issue of the project (Feedback.kt).
    private val feedback = FeedbackButton("Calculator", look = { textColor(CurrentSkin.current?.look("tool")?.text ?: theme.palette.textMuted) })

    // What a delete asks before it happens.
    private var asking: Confirmation? by state(null)

    // Which unit menu of the converter is open; they hang from their pills.
    private var fromMenuOpen by state(false)
    private var toMenuOpen by state(false)

    private val basic = CalculatorContract.basic.bind {
        with(CalculatorContract) {
            display()
            tools()
            scienceButton()
            keys(keys)
            history draws { look -> historyRoll(look) }
        }
    }

    private val scientific = CalculatorContract.scientific.bind { scientific(); scienceButton() }
    private val sideways = CalculatorContract.sideways.bind { scientific() }

    private fun Bindings.scientific() = with(CalculatorContract) {
        display()
        tools()
        keys(keys)
        angle shows { angleNote() }
        keys(functions)
        for (key in listOf(sine, cosine, tangent, square)) {
            key.slot does { press(pressOf(key)) }
            key.slot reads { signOf(key) }
            key.slot isSpokenAs { spokenOf(key) }
        }
        second does { model.inverse = !model.inverse }
        second isOnWhen { model.inverse }
        hyperbolic does { model.hyperbolic = !model.hyperbolic }
        hyperbolic isOnWhen { model.hyperbolic }
        angleUnit does { model.degrees = !model.degrees }
        angleUnit reads { angleSign() }
        angleUnit isSpokenAs { angleWords() }
        scienceKeys draws { scienceGroups() }
    }

    private val past = CalculatorContract.past.bind {
        with(CalculatorContract) {
            display()
            tools()
            scienceButton()
            angle shows { angleNote() }
            historyPage draws { look -> historyPage(look) }
        }
    }

    private val converter = CalculatorContract.converter.bind {
        with(CalculatorContract) {
            tools()
            scienceButton()
            keys(keys)
            // The converter takes digits only: brackets, per cent and the operators would look ready and do nothing.
            for (key in keys) key.slot isEnabledWhen { model.converter.accepts(key.press) }
            categories draws { categoryChips() }
            convertValue draws { look ->
                val typed = model.converter.input
                number(if (typed.isEmpty()) "0" else grouped(typed.replace('-', '−'), symbols), look, isPale = typed.isEmpty())
            }
            convertResult draws { look -> number(model.converter.shownResult?.let(::shown).orEmpty(), look) }
            convertFrom draws { look -> unit(convertFrom, look, model.converter.from, fromMenuOpen, { fromMenuOpen = it }, model.converter::chooseFrom) }
            convertTo draws { look -> unit(convertTo, look, model.converter.to, toMenuOpen, { toMenuOpen = it }, model.converter::chooseTo) }
            convertSwap does { model.converter.swap() }
        }
    }

    private val programmer = CalculatorContract.programmer.bind {
        with(CalculatorContract) {
            tools()
            keys(programmerKeys)
            for (key in programmerKeys) key.slot isEnabledWhen { model.programmer.accepts(key.press) }
            programmerTyped draws { look -> programmerTyped(look) }
            for ((base, slot) in bases) {
                slot draws { look -> base(base, look) }
                slot does { model.programmer.base = base }
            }
        }
    }

    // ---- what several screens have --------------------------------------------------------

    private fun Bindings.display() = with(CalculatorContract) {
        primary draws { look -> justifyEnd(); itemsEnd(); expression(look, if (skins.current.isDefault) theme.palette.accent else look.text, look.size) }
        // A tap beside the expression puts the caret back at its end.
        primary does { model.placeCaret(Int.MAX_VALUE) }
        result shows { model.error ?: model.preview?.let { grouped(it, symbols) }.orEmpty() }
        result isWrongWhen { model.error != null }
        result does { model.placeCaret(Int.MAX_VALUE) }
        lookButton does { skins.open() }
    }

    private fun Bindings.tools() = with(CalculatorContract) {
        historyButton does { openHistory(!model.historyOpen) }
        historyButton isOnWhen { model.historyOpen }
        converterButton does { openConverter(!model.converter.open) }
        converterButton isOnWhen { model.converter.open }
        programmerButton does { openProgrammer(!model.programmer.open) }
        programmerButton isOnWhen { model.programmer.open }
        feedbackButton draws { center(); child(feedback) }
        backspaceButton does { press("⌫") }
    }

    private fun Bindings.scienceButton() = with(CalculatorContract) {
        // Lit only while its keys show: with the history or the converter open it would say that two
        // modes are on, and a tap there goes to the scientific keys.
        fun elsewhere() = model.historyOpen || model.converter.open
        scientificButton does {
            if (elsewhere()) {
                model.historyOpen = false
                model.converter.open = false
                model.scientific = true
            } else {
                model.scientific = !model.scientific
            }
        }
        scientificButton isOnWhen { model.scientific && !elsewhere() }
    }

    private fun Bindings.keys(keys: List<CalculatorKey>) {
        for (key in keys) key.slot does { press(key.press) }
        // With the decimal sign of the place.
        if (CalculatorContract.point in keys) CalculatorContract.point.slot reads { symbols.decimal.toString() }
    }

    /** A key goes to the mode that is open. */
    private fun press(key: String) = when {
        model.converter.open -> model.converter.press(key)
        model.programmer.open -> model.programmer.press(key)
        else -> model.press(key)
    }

    override fun render(): Element = surface(look) {
        col(); bg(theme.palette.window)
        skinSheet(look, CalculatorContract.basic, CalculatorContract.scientific)
        confirmDialog(asking, onClose = { asking = null })
        // By the room between the bars; the keyboard, which the feedback form opens, turns nothing.
        val landscape = pageWidth() > pageHeight() + SystemAppearance.keyboardHeight
        // A keyboard types digits, signs, Enter, Backspace and Escape. Not through onTextInput:
        // on Android that makes the screen a text field and brings up the keyboard over the keys
        // (FEEDBACK.md 48). What a key types is asked first: Shift+8 is no 8, but × on a US
        // keyboard and a bracket on a German one.
        focusable(); autoFocus()
        // A skin dragged here from a file manager, as its designer has it at hand.
        onFileDrop { event -> event.files.firstOrNull()?.let(skins::offer) }
        onKeyDown { event ->
            when (val typed = event.text ?: event.key) {
                in DIGIT_KEYS -> press(typed)
                in SIGN_KEYS -> {
                    val sign = SIGN_KEYS.getValue(typed)
                    // The converter and the programmer's mode take numbers only.
                    if (sign == "." && !model.programmer.open) press(sign)
                    else if (!model.converter.open && !model.programmer.open) model.press(sign)
                    else event.propagate()
                }
                Keys.Enter, "=" -> if (model.programmer.open) model.programmer.press("=") else if (!model.converter.open) model.press("=")
                Keys.Backspace -> press("⌫")
                Keys.Escape -> when {
                    // Before it clears what is typed.
                    skins.isOpen -> skins.back()
                    model.historyOpen -> model.historyOpen = false
                    model.converter.open -> model.converter.open = false
                    model.programmer.open -> model.programmer.open = false
                    else -> model.press("C")
                }
                else -> event.propagate()
            }
        }
        // What the app has to say goes first in every skin. On its side the display has no line to spare.
        if (!landscape && !model.converter.open && !model.programmer.open) {
            whatsNew { mx(12.px); mt(8.px) }
            moving { mx(12.px); mt(8.px) }
        }
        val screen = when {
            model.historyOpen -> past
            model.converter.open -> converter
            model.programmer.open -> programmer
            landscape -> sideways
            model.scientific -> scientific
            else -> basic
        }
        val size = Size(pageWidth(), pageHeight() + SystemAppearance.keyboardHeight)
        skinned(screen, look.worn, if (screen === sideways) null else SizeRule.of(size))
    }

    /** What is typed, in the [look] of the display and [big] as long as there is room for that. */
    private fun ParentElement.expression(look: SlotLook, caretColor: Color, big: Float) {
        val glyphs = shownGlyphs(model.expression, symbols)
        val length = glyphs.size
        // Long expressions shrink before they wrap, as on the phone's own calculator.
        val fontSize = when {
            length <= 10 -> big
            length <= 16 -> big * 0.75f
            length <= 32 -> big * 0.6f
            else -> big * 0.45f
        }
        if (glyphs.isEmpty()) {
            text("0") { size(fontSize.px); weight(look.weight); color(if (skins.current.isDefault) theme.palette.textMuted else look.text) }
        } else {
            expressionGlyphs(glyphs, fontSize, look, caretColor)
        }
    }

    /**
     * The expression one character per element, so a tap finds the character under the finger
     * (FEEDBACK.md 49): its left half puts the caret before it, its right half after it. The
     * caret is a bar between two characters while it is not at the end.
     */
    private fun ParentElement.expressionGlyphs(glyphs: List<Glyph>, fontSize: Float, shown: SlotLook, caretColor: Color) = div {
        id("expression"); row(); wrap(); justifyEnd(); itemsCenter()
        // A screen reader reads it as one text, not character by character.
        role(Role.Text); label(glyphs.joinToString("") { it.char.toString() })
        val caret = model.caret
        val lineHeight = (fontSize * 1.25f).px
        for ((k, glyph) in glyphs.withIndex()) {
            // The bar before the first glyph that belongs at the caret's index.
            if (caret != null && glyph.index == caret && (k == 0 || glyphs[k - 1].index != caret)) {
                div { id("caret"); w(2.px); h(lineHeight); bg(caretColor); flexNone() }
            }
            div {
                id("glyph-$k"); h(lineHeight); row(); itemsCenter(); flexNone(); cursor(Cursor.Text)
                onClick { event ->
                    val b = event.bounds
                    val right = event.position.x > b.x + b.width / 2
                    // A group sign stands before the digit it groups: both halves go before it.
                    model.placeCaret(if (right && !glyph.separator) glyph.index + 1 else glyph.index)
                }
                text(glyph.char.toString()) { size(fontSize.px); weight(shown.weight); color(shown.text) }
            }
        }
    }

    // The history, the converter and the programmer's mode take each other's place; two open
    // makes no sense.
    private fun openHistory(open: Boolean) {
        model.historyOpen = open
        if (open) {
            model.converter.open = false
            model.programmer.open = false
        }
    }

    private fun openConverter(open: Boolean) {
        model.converter.open = open
        if (open) {
            model.historyOpen = false
            model.programmer.open = false
        }
    }

    private fun openProgrammer(open: Boolean) {
        model.programmer.open = open
        if (open) {
            model.historyOpen = false
            model.converter.open = false
        }
    }

    // ---- the parts the app draws itself ---------------------------------------------------

    /** What is typed in the programmer's mode; a long one is smaller and takes several lines. */
    private fun Div.programmerTyped(look: SlotLook) {
        val programmer = model.programmer
        val typed = programmer.written()
        val isPale = typed.isEmpty() && skins.current.isDefault
        justifyEnd()
        text(typed.ifEmpty { "0" }) {
            toSide(look); size((if (typed.length > 18 || programmer.error != null) look.size * 0.7f else look.size).px); weight(look.weight)
            color(if (isPale) theme.palette.textMuted else look.text)
        }
        // The palette's red is measured on the page, not on a box of the skin's.
        programmer.error?.let { text(it) { toSide(look); size(16.px); color(if (skins.current.isDefault) theme.palette.danger else look.text) } }
    }

    /** The value in one [base]; a tap on it types in that one. */
    private fun Div.base(base: NumberBase, look: SlotLook) {
        val chosen = base == model.programmer.base
        val color = if (chosen) look.textOn ?: look.text else look.text
        row(); itemsCenter(); gap(12.px); px(10.px); cursorPointer(); corners(look.radius.px, look.corners)
        role(Role.RadioButton); checked(chosen)
        if (chosen) look.fillOn?.let { bg(it) }
        active { opacity(0.6f) }
        text(base.label) { w(40.px); flexNone(); size((look.size * 13 / 16).px); weight(FontWeight.Medium); color(color) }
        val digits = groupedDigits(base.write(model.programmer.value ?: 0L), if (base == NumberBase.Dec) 3 else 4)
        // All 64 bits are three short lines.
        val size = if (base != NumberBase.Bin) look.size else if (digits.length <= 30) look.size * 13 / 16 else look.size * 11 / 16
        text(digits) { flex1(); minW(0.px); textEnd(); size(size.px); lineHeight(1.15f); color(color) }
    }

    private fun Div.categoryChips() {
        val converter = model.converter
        // In another font they may take a line more than there is room for.
        overflowYScroll()
        div {
            row(); wrap(); gap(6.px)
            for (category in ConverterCategory.entries) chip(category.label, category == converter.category) {
                id("cat-${category.name}"); h(30.px); px(11.px)
                onClick { converter.choose(category) }
            }
        }
    }

    /** One of several choices, in the look a skin has for them. */
    private fun ParentElement.chip(label: String, chosen: Boolean, block: Div.() -> Unit) = div {
        val look = look("chip")
        row(); center(); flexNone(); cursorPointer(); role(Role.RadioButton); label(label); checked(chosen)
        corners(look.radius.px, look.corners); (if (chosen) look.fillOn ?: look.fill else look.fill)?.let { bg(it) }
        active { opacity(0.7f) }
        text(label) { size(look.size.px); weight(look.weight); color(if (chosen) look.textOn ?: look.text else look.text); maxLines(1) }
        block()
    }

    /** A number of the converter, in one line: a long one is smaller. */
    private fun Div.number(text: String, look: SlotLook, isPale: Boolean = false) {
        justifyCenter()
        text(text) {
            toSide(look); weight(look.weight); maxLines(1); ellipsis()
            size((look.size * if (text.length <= 9) 1f else if (text.length <= 13) 0.75f else 0.55f).px)
            color(if (isPale && skins.current.isDefault) theme.palette.textMuted else look.text)
        }
    }

    /** A unit's name; tapping it opens the menu with the category's units. */
    private fun Div.unit(slot: AreaSlot, look: SlotLook, unit: ConvertUnit, open: Boolean, setOpen: (Boolean) -> Unit, pick: (ConvertUnit) -> Unit) {
        row(); center(); cursorPointer(); role(Role.Button); label("${slot.label}: ${unit.name}")
        active { opacity(0.7f) }
        onClick { setOpen(!open) }
        text(unit.name) { weight(look.weight); color(look.text); maxLines(1) }
        menu(open, onClose = { setOpen(false) }, placement = Placement.BelowEnd) {
            section(model.converter.category.label)
            for (candidate in model.converter.category.units) item(candidate.name) { pick(candidate) }
        }
    }

    private fun Text.toSide(look: SlotLook) = when (look.align) {
        SkinAlign.Start -> this
        SkinAlign.Center -> textCenter()
        SkinAlign.End -> textEnd()
    }

    /** The look of [role] in the arrangement that is drawn. */
    private fun look(role: String): SlotLook = (CurrentSkin.current ?: look.worn).look(role)

    /** [value] as this phone writes numbers: grouped, with the decimal sign of the place. */
    private fun shown(value: Double): String {
        if (!value.isFinite()) return "—"
        // Twelve significant digits, as the display rounds, take a Double's conversion noise away.
        val text = Arithmetic.format(dev.kpui.examples.platform.Decimal(value), digits = 12, group = symbols.group.toString())
        return text.replace('.', symbols.decimal).replace('-', '−')
    }

    // ---- the scientific keys --------------------------------------------------------------

    private fun angleNote() = if (model.degrees) "DEG" else ""
    private fun angleSign() = if (model.degrees) "Rad" else "Deg"
    private fun angleWords() = if (model.degrees) "Use radians" else "Use degrees"

    /**
     * "2nd" turns the angle keys into their inverses and `x²` into `x³`; "hyp" makes them
     * hyperbolic; both together give the inverse hyperbolic.
     */
    private fun signOf(key: CalculatorKey): String = when (key) {
        CalculatorContract.square -> if (model.inverse) "x³" else "x²"
        CalculatorContract.sine, CalculatorContract.cosine, CalculatorContract.tangent ->
            key.press + (if (model.hyperbolic) "h" else "") + (if (model.inverse) "⁻¹" else "")
        else -> key.slot.sign
    }

    // Of a key with several functions, its sign is what it types.
    private fun pressOf(key: CalculatorKey): String = signOf(key).takeIf { it != key.slot.sign } ?: key.press

    private fun spokenOf(key: CalculatorKey): String {
        if (key === CalculatorContract.square) return if (model.inverse) "Cubed" else key.slot.label
        val name = (if (model.hyperbolic) "hyperbolic " else "") + key.slot.label.lowercase()
        return (if (model.inverse) "inverse $name" else name).replaceFirstChar { it.uppercase() }
    }

    /** One group of the scientific keys at a time: its chips, and one row, so that the screen keeps the calm of the basic keys. */
    private fun Div.scienceGroups() {
        val group = ScienceGroup.entries.firstOrNull { it.name == model.scienceGroup } ?: ScienceGroup.Trig
        gap(8.px)
        div {
            id("science-groups"); row(); gap(6.px); flexNone()
            for (each in ScienceGroup.entries) chip(each.label, each == group) {
                id("group-${each.name}"); h(32.px); flex1(); minW(0.px)
                onClick { model.scienceGroup = each.name }
            }
        }
        div {
            row(); gap(6.px); flex1(); minH(0.px)
            for (key in group.keys) scienceKey("keypad.$key")
        }
    }

    private fun Div.scienceKey(id: String) = with(CalculatorContract) {
        when (id) {
            second.id -> scienceKey(second, second.sign, second.label, model.inverse) { model.inverse = !model.inverse }
            hyperbolic.id -> scienceKey(hyperbolic, hyperbolic.sign, hyperbolic.label, model.hyperbolic) { model.hyperbolic = !model.hyperbolic }
            angleUnit.id -> scienceKey(angleUnit, angleSign(), angleWords()) { model.degrees = !model.degrees }
            else -> functions.first { it.slot.id == id }.let { key -> scienceKey(key.slot, signOf(key), spokenOf(key)) { press(pressOf(key)) } }
        }
    }

    private fun ParentElement.scienceKey(slot: ActionSlot, sign: String, spoken: String, isOn: Boolean? = null, onTap: () -> Unit) = div {
        val look = look(slot.role)
        id(slot.id); flex1(); minW(0.px); row(); center(); cursorPointer(); role(Role.Button); label(spoken)
        if (isOn != null) checked(isOn)
        corners(look.radius.px, look.corners)
        (if (isOn == true) look.fillOn ?: look.fill else look.fill)?.let { bg(it) }
        active { opacity(0.6f) }
        onClick { onTap() }
        text(sign) { size(look.size.px); weight(look.weight); color(if (isOn == true) look.textOn ?: look.text else look.text); maxLines(1) }
    }

    // ---- the history ----------------------------------------------------------------------

    private fun Div.noHistory(look: SlotLook) = div {
        col(); flex1(); center()
        text("No history yet.") { size(look.size.px); color(look.text) }
    }

    private fun Div.calculation(calculation: Calculation, look: SlotLook, resultColor: Color) {
        col(); itemsEnd(); gap(2.px); py(10.px); cursorPointer()
        active { opacity(0.6f) }
        onClick { model.reuse(calculation) }
        text(grouped(calculation.expression, symbols)) { size(look.size.px); color(look.text); textEnd() }
        text("= " + grouped(calculation.result, symbols)) { size((look.size * 22 / 16).px); color(resultColor); textEnd() }
    }

    /** What was calculated above what is typed, like the paper of a till: the newest next to that. */
    private fun Div.historyRoll(look: SlotLook) {
        val history = model.history
        if (history.isEmpty()) noHistory(look)
        else list(count = history.size, key = { "calc-${it + 1}" }, estimatedHeight = 72.px, block = { flex1(); fillFromBottom(); stickToBottom() }) { index ->
            calculation(history[history.size - 1 - index], look, look.text)
        }
    }

    /** The calculations done, the newest first; a tap reuses a result. */
    private fun Div.historyPage(look: SlotLook) {
        onBack { model.historyOpen = false }
        val history = model.history
        if (history.isEmpty()) {
            emptyPage("No history yet.", "What you calculate is kept here.", AppIcons.Clock)
            return
        }
        val accent = theme.palette.accent
        list(count = history.size, key = { "calc-${history.size - it}" }, estimatedHeight = 72.px, block = { flex1() }) { index ->
            calculation(history[index], look, if (skins.current.isDefault) accent else look.text)
            px(12.px)
        }
        div {
            row(); justifyCenter(); pt(8.px); flexNone()
            button("Clear history") {
                id("clear-history"); minH(44.px); px(20.px)
                onClick { asking = Confirmation("Clear the history?", "Every calculation in it is deleted.", "Clear") { model.clearHistory() } }
            }
        }
    }
}

/**
 * A character as the display shows it: [index] is the character of the expression it stands for,
 * or for a group sign ([separator]) the digit after it.
 */
internal class Glyph(val char: Char, val index: Int, val separator: Boolean)

/**
 * [expression] as [symbols] write numbers: the integer part of each number grouped in threes and
 * the decimal sign of the place, `1234.5` is `1,234.5` in English and `1.234,5` in German.
 */
internal fun grouped(expression: String, symbols: NumberSymbols = NumberSymbols.English): String =
    shownGlyphs(expression, symbols).joinToString("") { it.char.toString() }

/** [grouped]'s characters, each with the index into [expression] it stands for. */
internal fun shownGlyphs(expression: String, symbols: NumberSymbols): List<Glyph> {
    val out = ArrayList<Glyph>(expression.length + 8)
    var i = 0
    while (i < expression.length) {
        val c = expression[i]
        if (!c.isDigit()) {
            out.add(Glyph(if (c == '.') symbols.decimal else c, i, false))
            i++
            continue
        }
        var end = i
        while (end < expression.length && expression[end].isDigit()) end++
        // Digits after a point or an exponent are not grouped.
        val afterPoint = i > 0 && (expression[i - 1] == '.' || expression[i - 1] == 'E' || expression[i - 1] == '-' && i > 1 && expression[i - 2] == 'E')
        val run = expression.substring(i, end)
        for ((k, d) in run.withIndex()) {
            if (!afterPoint && k > 0 && (run.length - k) % 3 == 0) out.add(Glyph(symbols.group, i + k, true))
            out.add(Glyph(d, i + k, false))
        }
        i = end
    }
    return out
}

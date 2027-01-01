package dev.kpui.examples.apps.calculator

import dev.kpui.*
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
        fun system(): NumberSymbols = java.text.DecimalFormatSymbols.getInstance().let { NumberSymbols(it.decimalSeparator, it.groupingSeparator) }

        /** A point and commas, as in English. */
        val English = NumberSymbols('.', ',')
    }
}

/** How a key looks: a digit, an operator, the clear key, or `=`. */
private enum class KeyKind(val role: String) {
    Digit("digit"), Operator("operator"), Clear("clear"), Equals("equals"), Function("function")
}

/** A key of the arrangements the app draws itself: what it shows, what it presses, how it looks, and its id. */
private class Key(val label: String, val kind: KeyKind, val press: String = label, val id: String = label) {
    /** Its name in [CalculatorContract], which has the basic keys only. */
    val slot: String get() = if (label.length == 1 && label[0].isDigit()) "keypad.digit.$label" else "keypad.$id"
}

private fun digit(d: String) = Key(d, KeyKind.Digit)

/** The groups the scientific keys come in upright, by the ids of [CalculatorView]'s keys. */
private enum class ScienceGroup(val label: String, val keys: List<String>) {
    Trig("Trig", listOf("angle", "second", "hyp", "sin", "cos", "tan")),
    Powers("Powers", listOf("square", "power", "root", "cbrt", "inverse", "abs")),
    Log("Log", listOf("ln", "log", "log2", "powe", "pow10", "e")),
    More("More", listOf("pi", "factorial", "ncr", "npr", "mod", "rand")),
}

/** The programmer's keys: the hexadecimal digits on the left, the bitwise operators on top. */
private val programmerRows = listOf(
    listOf(Key("A", KeyKind.Digit, "a", "hex-a"), Key("AND", KeyKind.Function, id = "and"), Key("OR", KeyKind.Function, id = "or"), Key("XOR", KeyKind.Function, id = "xor"), Key("C", KeyKind.Clear, id = "clear")),
    listOf(Key("B", KeyKind.Digit, "b", "hex-b"), Key("NOT", KeyKind.Function, id = "not"), Key("<<", KeyKind.Function, id = "shl"), Key(">>", KeyKind.Function, id = "shr"), Key("÷", KeyKind.Operator, id = "divide")),
    listOf(Key("C", KeyKind.Digit, "c", "hex-c"), digit("7"), digit("8"), digit("9"), Key("×", KeyKind.Operator, id = "times")),
    listOf(Key("D", KeyKind.Digit, "d", "hex-d"), digit("4"), digit("5"), digit("6"), Key("−", KeyKind.Operator, id = "minus")),
    listOf(Key("E", KeyKind.Digit, "e", "hex-e"), digit("1"), digit("2"), digit("3"), Key("+", KeyKind.Operator, id = "plus")),
    listOf(Key("F", KeyKind.Digit, "f", "hex-f"), Key("+/−", KeyKind.Digit, "±", "sign"), digit("0"), Key("mod", KeyKind.Function, id = "mod"), Key("=", KeyKind.Equals, id = "equals")),
)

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

/** The basic keys, row by row, as phone calculators lay them out: where no skin arranges them, beside other keys. */
private val basicRows = listOf(
    listOf(Key("C", KeyKind.Clear, id = "clear"), Key("( )", KeyKind.Operator, "()", "brackets"), Key("%", KeyKind.Operator, id = "percent"), Key("÷", KeyKind.Operator, id = "divide")),
    listOf(digit("7"), digit("8"), digit("9"), Key("×", KeyKind.Operator, id = "times")),
    listOf(digit("4"), digit("5"), digit("6"), Key("−", KeyKind.Operator, id = "minus")),
    listOf(digit("1"), digit("2"), digit("3"), Key("+", KeyKind.Operator, id = "plus")),
    listOf(Key("+/−", KeyKind.Digit, "±", "sign"), digit("0"), Key(".", KeyKind.Digit, id = "point"), Key("=", KeyKind.Equals, id = "equals")),
)

/** A key of the scientific grid: function-coloured, [press] defaulting to its label. */
private fun fn(label: String, press: String = label, id: String = label) = Key(label, KeyKind.Function, press, id)

/**
 * The calculator's screen: what is typed and its value above, the keys below, and the history
 * or the unit converter in their place when one of them is open. Lying on its side, the phone
 * shows the scientific keys too. A keyboard types the digits.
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

    /** The screen that skins arrange: what each of its slots shows and does. Nothing here is about a look. */
    private val basic = CalculatorContract.basic.bind {
        with(CalculatorContract) {
            primary draws { look -> col(); justifyEnd(); itemsEnd(); expression(look, if (skins.current.isDefault) theme.palette.accent else look.text, look.size) }
            // A tap beside the expression puts the caret back at its end.
            primary does { model.placeCaret(Int.MAX_VALUE) }
            result shows { model.error ?: model.preview?.let { grouped(it, symbols) }.orEmpty() }
            result isWrongWhen { model.error != null }
            result does { model.placeCaret(Int.MAX_VALUE) }
            history draws { historyList(inSkin = true) }
            lookButton does { skins.open() }
            historyButton does { openHistory(!model.historyOpen) }
            historyButton isOnWhen { model.historyOpen }
            converterButton does { openConverter(!model.converter.open) }
            converterButton isOnWhen { model.converter.open }
            programmerButton does { openProgrammer(!model.programmer.open) }
            programmerButton isOnWhen { model.programmer.open }
            scientificButton does { model.scientific = !model.scientific }
            scientificButton isOnWhen { model.scientific }
            feedbackButton draws { center(); child(feedback) }
            backspaceButton does { backspace() }
            for (key in keys) key.slot does { model.press(key.press) }
            point reads { symbols.decimal.toString() }
        }
    }

    override fun render(): Element = surface(look) {
        col(); bg(theme.palette.window)
        skinSheet(look, CalculatorContract.basic)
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
                in DIGIT_KEYS -> pressDigit(typed)
                in SIGN_KEYS -> {
                    val sign = SIGN_KEYS.getValue(typed)
                    // The converter and the programmer's mode take numbers only.
                    if (sign == "." && !model.programmer.open) pressDigit(sign)
                    else if (!model.converter.open && !model.programmer.open) model.press(sign)
                    else event.propagate()
                }
                Keys.Enter, "=" -> if (model.programmer.open) model.programmer.press("=") else if (!model.converter.open) model.press("=")
                Keys.Backspace -> backspace()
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
        // The converter and the programmer's bases are taller than the display: where the window
        // is wide they go beside the keys. Above them their upper part was cut off, half of it on
        // a phone held sideways.
        if (landscape && !model.historyOpen && (model.converter.open || model.programmer.open)) {
            row()
            div {
                col(); flex1(); minW(0.px)
                if (model.converter.open) converterPanel() else programmerPanel(landscape)
                toolRow(landscape)
            }
            div {
                id("keys"); row(); flex1(); minW(0.px); pl(4.px); pr(14.px); pt(12.px); pb(14.px)
                if (model.programmer.open) keyGrid(programmerRows, 1f, small = true) else basicGrid(1f, small = true)
            }
            return@surface
        }
        // What the app has to say goes first in every skin.
        if (!landscape && !model.converter.open && !model.programmer.open) {
            // On its side the display has no line to spare.
            whatsNew { mx(12.px); mt(8.px) }
            moving { mx(12.px); mt(8.px) }
        }
        // The other modes, and the phone on its side, have the app's own arrangement in every skin's
        // colours until skins can arrange them too (docs/SKINS.md).
        if (!landscape && !model.converter.open && !model.programmer.open && !model.historyOpen && !model.scientific) {
            skinned(basic, look.worn, size = null)
            return@surface
        }
        when {
            model.converter.open -> converterPanel()
            model.programmer.open -> programmerPanel(landscape)
            else -> display(landscape)
        }
        toolRow(landscape)
        keypad(landscape)
    }

    /** The keys of the mode that is open, or the history in their place. */
    private fun Div.keypad(landscape: Boolean) {
        val weight = when {
            landscape -> 3f
            model.programmer.open -> 2f
            model.scientific && !model.converter.open -> 2.2f
            else -> 1.6f
        }
        div {
            id("keys"); row(); gap(10.px); flexWeight(weight); minH(0.px); px(14.px); pb(14.px)
            if (model.historyOpen) {
                historyList()
            } else {
                if (model.programmer.open) {
                    keyGrid(programmerRows, 1f, small = landscape)
                    return@div
                }
                // The scientific keys name numbers and functions; the converter wants digits.
                val withScience = !model.converter.open && (landscape || model.scientific)
                when {
                    !withScience -> basicGrid(1f)
                    // Lying, beside the digits; upright, above them, smaller.
                    landscape -> {
                        keyGrid(scientificRows(), 1.1f, small = true)
                        basicGrid(1f)
                    }
                    // Upright, one group at a time: its chips, and one row of its keys above the
                    // digits, so that the screen keeps the calm of the basic keys.
                    else -> div {
                        col(); gap(8.px); flex1(); minW(0.px)
                        scienceChips()
                        div { col(); h(48.px); flexNone(); keyGrid(listOf(groupKeys()), 1f, small = true) }
                        div { col(); flex1(); minH(0.px); basicGrid(1f) }
                    }
                }
            }
        }
    }

    /** The basic keys by their slots, with the decimal sign of the place. */
    private val basicKeys: Map<String, Key> = basicRows.flatten()
        .map { if (it.id == "point") Key(symbols.decimal.toString(), KeyKind.Digit, ".", "point") else it }
        .associateBy { it.slot }

    /** The basic keys as the app lays them out. */
    private fun Div.basicGrid(weight: Float, small: Boolean = false) =
        keyGrid(basicRows.map { row -> row.map { basicKeys.getValue(it.slot) } }, weight, small)

    /** What is typed, large and to the right, and its value under it. */
    private fun Div.display(landscape: Boolean) = div {
        val palette = theme.palette
        // A skin may have made these for a box of its own; here they lie on the page.
        val shown = look.worn.look("display").on(palette.window, palette.text)
        val below = look.worn.look("result").on(shown.fill ?: palette.window, if (shown.fill == null) palette.textMuted else shown.text)
        movableId(CalculatorContract.primary.id); relative(); col(); justifyEnd(); itemsEnd(); flex1(); minH(0.px); px(24.px); pb(8.px); gap(6.px)
        // A display with a ground of its own is a panel on the page.
        val panel = shown.fill != null
        if (panel) {
            mx(14.px); mt(if (landscape) 6.px else 12.px); mb(4.px); px(16.px); bg(shown.fill); corners(shown.radius.px, shown.corners)
        }
        // A tap beside the expression puts the caret back at its end.
        onClick { model.placeCaret(Int.MAX_VALUE) }
        expression(shown, if (panel) shown.text else palette.accent, if (landscape) shown.size * 34f / 52f else shown.size)
        val error = model.error
        val preview = model.preview
        when {
            // The palette's red is measured on the page, not on a skin's panel.
            error != null -> text(error) { size(20.px); color(if (panel) shown.text else palette.danger) }
            preview != null -> text(grouped(preview, symbols)) { size((if (landscape) below.size * 20f / 28f else below.size).px); color(below.text) }
            else -> div { h(if (landscape) 24.px else 34.px) }
        }
        // In the free corner, and in no skin's hands: whatever a skin does, the way out of it is here.
        if (!landscape) skinButton(below.text) { absolute(); top(4.px); right(if (panel) 0.px else 14.px) }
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

    private fun ParentElement.skinButton(color: Color, block: Div.() -> Unit = {}) =
        iconButton(CalculatorContract.lookButton, active = false) { skins.open() }.apply { textColor(color); block() }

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

    /** The history and the converter buttons on the left, backspace on the right, above the keys. */
    private fun Div.toolRow(landscape: Boolean) = div {
        val palette = theme.palette
        row(); itemsCenter(); h(52.px); px(14.px); flexNone()
        iconButton(CalculatorContract.historyButton, active = model.historyOpen) { openHistory(!model.historyOpen) }
        iconButton(CalculatorContract.converterButton, active = model.converter.open) { openConverter(!model.converter.open) }
        iconButton(CalculatorContract.programmerButton, active = model.programmer.open) { openProgrammer(!model.programmer.open) }
        // Upright, the scientific keys come on request, as on Samsung's calculator.
        // Lit only while its keys show: with the history or the converter open it would say
        // that two modes are on, and a tap there goes to the scientific keys.
        val elsewhere = model.historyOpen || model.converter.open
        if (!landscape && !model.programmer.open) iconButton(CalculatorContract.scientificButton, active = model.scientific && !elsewhere) {
            if (elsewhere) {
                model.historyOpen = false
                model.converter.open = false
                model.scientific = true
            } else {
                model.scientific = !model.scientific
            }
        }
        if ((landscape || model.scientific) && model.degrees && !model.converter.open && !model.programmer.open) {
            text("DEG") { pl(8.px); size(12.px); weight(FontWeight.Medium); color(palette.textMuted) }
        }
        div { flex1() }
        if (landscape) skinButton(palette.textMuted)
        child(feedback)
        iconButton(CalculatorContract.backspaceButton, active = false) { backspace() }
    }

    private fun pressDigit(key: String) = when {
        model.converter.open -> model.converter.press(key)
        model.programmer.open -> model.programmer.press(key)
        else -> model.press(key)
    }

    private fun backspace() = pressDigit("⌫")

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

    /**
     * The programmer's mode in the display's place: what is typed, in its base, and its value in
     * all four bases, one to a row; a tap on a row types in its base.
     */
    private fun Div.programmerPanel(landscape: Boolean) = div {
        val palette = theme.palette
        val programmer = model.programmer
        id("programmer"); col(); justifyEnd(); flex1(); minH(0.px); px(20.px); pb(8.px); gap(if (landscape) 2.px else 4.px)
        val typed = programmer.written()
        text(typed.ifEmpty { "0" }) {
            textEnd(); size((if (landscape) 26 else if (typed.length > 18) 26 else 36).px); weight(FontWeight.Light)
            if (typed.isEmpty()) color(palette.textMuted)
        }
        val error = programmer.error
        if (error != null) text(error) { textEnd(); size(16.px); color(palette.danger) }
        val value = programmer.value ?: 0L
        for (base in NumberBase.entries) {
            val chosen = base == programmer.base
            div {
                id("base-${base.name}"); row(); itemsCenter(); gap(12.px); px(10.px); py(if (landscape) 2.px else 5.px); cursorPointer()
                corners(12.px)
                if (chosen) bg(palette.accent.withAlpha(0.14f))
                active { bg(palette.surfacePressed) }
                onClick { programmer.base = base }
                text(base.label) {
                    w(40.px); flexNone(); size(13.px); weight(FontWeight.Medium)
                    color(if (chosen) palette.accent else palette.textMuted)
                }
                text(groupedDigits(base.write(value), if (base == NumberBase.Dec) 3 else 4)) {
                    flex1(); minW(0.px); textEnd(); size(if (base == NumberBase.Bin) 13.px else 16.px)
                    color(if (chosen) palette.text else palette.textMuted)
                }
            }
        }
    }

    /**
     * The converter in the display's place: the categories as chips, then the value typed and
     * the one it converts to, each with its unit on a pill that opens the unit menu, and the
     * swap between them. The digit keys under it write what is typed.
     */
    private fun Div.converterPanel() = div {
        val palette = theme.palette
        val converter = model.converter
        // Down by the keys, as the expression sits, where a thumb reaches the chips and pills.
        id("converter"); col(); justifyEnd(); flex1(); minH(0.px); px(20.px); pt(16.px); pb(8.px)
        div {
            id("categories"); row(); wrap(); gap(6.px); pb(8.px)
            for (category in ConverterCategory.entries) {
                val chosen = category == converter.category
                calculatorChip(category.label, chosen) {
                    id("cat-${category.name}"); h(30.px); px(11.px)
                    onClick { converter.choose(category) }
                }
            }
        }
        div {
            id("convert-from"); row(); itemsEnd(); gap(10.px); pb(4.px)
            val typed = converter.input
            if (typed.isEmpty()) {
                text("0") { grow(); minW(0.px); textEnd(); size(36f.px); weight(FontWeight.Light); color(palette.textMuted) }
            } else {
                text(grouped(typed.replace('-', '−'), symbols)) {
                    grow(); minW(0.px); textEnd(); size(36f.px); weight(FontWeight.Light)
                }
            }
            unitPill("from-unit", converter.from, fromMenuOpen, { fromMenuOpen = it }, converter::chooseFrom)
        }
        div {
            row(); justifyEnd(); py(2.px)
            div {
                id("swap"); size(40.px); row(); center(); cursorPointer(); roundedFull(); flexNone()
                label("Swap the units")
                active { bg(palette.surfacePressed) }
                onClick { converter.swap() }
                icon(AppIcons.Convert) { size(22.px); stroke(1.8f); color(palette.accent) }
            }
        }
        div {
            id("convert-to"); row(); itemsEnd(); gap(10.px)
            val answer = converter.shownResult
            text(if (answer == null) "" else shown(answer)) {
                grow(); minW(0.px); textEnd(); size(28f.px); weight(FontWeight.Light); color(palette.textMuted)
            }
            unitPill("to-unit", converter.to, toMenuOpen, { toMenuOpen = it }, converter::chooseTo)
        }
    }

    /** A unit's name on a pill; tapping it opens the menu with the category's units. */
    private fun ParentElement.unitPill(
        key: String,
        unit: ConvertUnit,
        open: Boolean,
        setOpen: (Boolean) -> Unit,
        pick: (ConvertUnit) -> Unit,
    ) = div {
        val palette = theme.palette
        id(key); h(40.px); px(14.px); row(); center(); cursorPointer(); flexNone()
        roundedFull(); bg(palette.surface)
        active { opacity(0.7f) }
        onClick { setOpen(!open) }
        text(unit.name) { size(16.px); weight(FontWeight.Medium) }
        menu(open, onClose = { setOpen(false) }, placement = Placement.BelowEnd) {
            section(model.converter.category.label)
            for (candidate in model.converter.category.units) item(candidate.name) { pick(candidate) }
        }
    }

    /** [value] as this phone writes numbers: grouped, with the decimal sign of the place. */
    private fun shown(value: Double): String {
        if (!value.isFinite()) return "—"
        // Twelve significant digits, as the display rounds, take a Double's conversion noise away.
        val text = Arithmetic.format(java.math.BigDecimal(value), digits = 12, group = symbols.group.toString())
        return text.replace('.', symbols.decimal).replace('-', '−')
    }

    // The components' icon button, 48 pixels with a 24 pixel icon, muted until it is on.
    private fun ParentElement.iconButton(slot: ActionSlot, active: Boolean, onTap: () -> Unit): Div =
        add(dev.kpui.iconButton(look.worn.icon(slot).orEmpty(), slot.label, selected = active) {
            movableId(slot.id); size(48.px); p(12.px); keepFocus()
            if (!active) textColor(theme.palette.textMuted)
            onClick { onTap() }
        })

    /**
     * The scientific keys, six to a row. "2nd" turns the angle keys into their inverses and
     * `x²` into `x³`; "hyp" makes them hyperbolic; both together give the inverse hyperbolic.
     */
    private fun scientificRows(): List<List<Key>> {
        val second = model.inverse
        val hyp = model.hyperbolic
        fun angle(name: String) = (name + (if (hyp) "h" else "") + (if (second) "⁻¹" else "")).let { fn(it, id = name) }
        return listOf(
            listOf(fn("2nd", "", "second"), fn("hyp", "", "hyp"), degreesKey(), fn("π", id = "pi"), fn("e", id = "e"), fn("Rand", "rand", "rand")),
            listOf(angle("sin"), angle("cos"), angle("tan"), fn("ln"), fn("log"), fn("log₂", id = "log2")),
            listOf(
                if (second) fn("x³", id = "square") else fn("x²", id = "square"),
                fn("xʸ", "^", "power"), fn("√", id = "root"), fn("∛", id = "cbrt"), fn("1/x", id = "inverse"), fn("|x|", "abs", "abs"),
            ),
            listOf(fn("x!", "!", "factorial"), fn("nCr", id = "ncr"), fn("nPr", id = "npr"), fn("mod", id = "mod"), fn("eˣ", "e^", "powe"), fn("10ˣ", "10^", "pow10")),
        )
    }

    /** The scientific keys' groups as chips, as the converter shows its categories. */
    private fun Div.scienceChips() = div {
        val palette = theme.palette
        id("science-groups"); row(); gap(6.px); flexNone()
        for (group in ScienceGroup.entries) {
            val chosen = group.name == model.scienceGroup
            calculatorChip(group.label, chosen) {
                id("group-${group.name}"); h(32.px); flex1()
                onClick { model.scienceGroup = group.name }
            }
        }
    }

    // The components' chip in the calculator's look: no border, the label muted until chosen,
    // a press that dims it rather than darkens it.
    private fun ParentElement.calculatorChip(label: String, chosen: Boolean, block: Div.() -> Unit): Div =
        chip(label, selected = chosen) {
            val palette = theme.palette
            border(0.px); textSize(13.px); focusable(false)
            if (!chosen) textColor(palette.textMuted)
            active { opacity(0.7f) }
            block()
        }

    /** The keys of the chosen group, one row: the same keys the grid on its side has, in parts. */
    private fun groupKeys(): List<Key> {
        val rows = scientificRows()
        val all = rows.flatten().associateBy { it.id }
        val group = ScienceGroup.entries.firstOrNull { it.name == model.scienceGroup } ?: ScienceGroup.Trig
        return group.keys.mapNotNull { all[it] }
    }

    /** Rows of keys that share the height; [weight] is the grid's share of the width. */
    private fun Div.keyGrid(rows: List<List<Key>>, weight: Float, small: Boolean = false) = div {
        col(); gap(if (small) 6.px else 10.px); flexWeight(weight); minW(0.px)
        // Every row takes as many columns as the widest, so a short last row keeps the size.
        val columns = rows.maxOf { it.size }
        for (keys in rows) {
            div {
                row(); gap(if (small) 6.px else 10.px); flex1(); minH(0.px)
                for (key in keys) keyButton(key, small)
                repeat(columns - keys.size) { div { flex1() } }
            }
        }
    }

    private fun degreesKey() = Key(if (model.degrees) "Rad" else "Deg", KeyKind.Function, "", "angle")

    private fun ParentElement.keyButton(key: Key, small: Boolean = false) = div {
        val palette = theme.palette
        // A key without a ground of its own was made for the skin's arrangement, and lies on the page here.
        val look = look.worn.look(key.kind.role).let { if (it.fill == null) it.on(palette.window, palette.text) else it }
        val slot = if (basicKeys[key.slot]?.id == key.id) CalculatorContract.slot(key.slot) else null
        // A key of the basic screen is the same one here, and read the same: "÷" as "Divided by".
        if (slot != null) { movableId(slot.id); label(slot.label) } else id("key-${key.id}")
        flex1(); minW(0.px); row(); center(); cursorPointer()
        // "2nd" and "hyp" stay lit while they are on.
        val lit = key.id == "second" && model.inverse || key.id == "hyp" && model.hyperbolic
        corners((if (small) look.radius * 7 / 10 else look.radius).px, look.corners)
        (if (lit) palette.accent.withAlpha(0.22f) else look.fill)?.let { bg(it) }
        active { opacity(0.6f) }
        // The converter takes digits only: brackets, per cent and the operators would look
        // ready in the accent's colour and do nothing.
        val disabled = model.programmer.open && !model.programmer.accepts(key.press) || model.converter.open && !model.converter.accepts(key.press)
        if (disabled) opacity(0.3f)
        onClick {
            when {
                model.programmer.open -> model.programmer.press(key.press)
                key.id == "angle" -> model.degrees = !model.degrees
                key.id == "second" -> model.inverse = !model.inverse
                key.id == "hyp" -> model.hyperbolic = !model.hyperbolic
                // While the converter is open the keys write its input, not the expression.
                model.converter.open -> model.converter.press(key.press)
                else -> model.press(key.press)
            }
        }
        val size = if (small && key.kind == KeyKind.Function) look.size * 5 / 6 else look.size
        // Small signs such as the cube root: paler than the digits, yet read at a glance.
        val own = if (key.kind == KeyKind.Function && skins.current.isDefault) palette.textMuted.mix(palette.text, 0.4f) else look.text
        text(key.label) { size(size.px); color(if (lit) palette.accent else own); weight(look.weight) }
    }

    /** The calculations done, the newest first; a tap reuses a result. A skin may show them all the time ([inSkin]). */
    private fun Div.historyList(inSkin: Boolean = false) = div {
        val palette = theme.palette
        val look = look.worn.look("history").let { if (inSkin) it else it.on(palette.window, palette.textMuted) }
        id("history-list"); col(); flex1(); minW(0.px); minH(0.px)
        if (!inSkin) onBack { model.historyOpen = false }
        val history = model.history
        if (history.isEmpty()) {
            div {
                col(); flex1(); center()
                text("No history yet.") { color(look.text) }
            }
            return@div
        }
        // In a skin it stands above what is typed, like the paper of a till: the newest next to that.
        fun number(index: Int) = if (inSkin) index + 1 else history.size - index
        list(count = history.size, key = { "calc-${number(it)}" }, estimatedHeight = 72.px, block = { flex1(); if (inSkin) { fillFromBottom(); stickToBottom() } }) { index ->
            val calculation = history[history.size - number(index)]
            col(); itemsEnd(); gap(2.px); py(10.px); cursorPointer()
            if (!inSkin) px(12.px)
            active { bg(palette.surfacePressed) }
            onClick { model.reuse(calculation) }
            text(grouped(calculation.expression, symbols)) { size(look.size.px); color(look.text); textEnd() }
            text("= " + grouped(calculation.result, symbols)) { size((look.size * 22 / 16).px); color(if (inSkin) look.text else palette.accent); textEnd() }
        }
        if (inSkin) return@div
        div {
            row(); justifyCenter(); pt(8.px); flexNone()
            div {
                id("clear-history"); row(); itemsCenter(); h(44.px); px(20.px); cursorPointer()
                corners(16.px); bg(palette.surface); active { opacity(0.7f) }
                onClick { asking = Confirmation("Clear the history?", "Every calculation in it is deleted.", "Clear") { model.clearHistory() } }
                text("Clear history") { size(14.px); weight(FontWeight.Medium) }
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

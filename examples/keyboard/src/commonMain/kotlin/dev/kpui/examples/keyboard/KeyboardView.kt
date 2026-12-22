package dev.kpui.examples.keyboard

import dev.kpui.*

/**
 * The keyboard's keys (W10), drawn with kpui in an input method's window (K15). Above the keys
 * is room for a key's preview and a long press's alternates, which the app below sees through:
 * only the keys are [inputMethodArea]. Each key takes its fingers with `onTouch`, so typing
 * with two thumbs works and a letter reaches the field as the finger comes down.
 *
 * A key is a cell that reaches to its neighbours' cells, with the cap drawn inside it: the gaps
 * between the caps are a fifth of the keys' area, and a thumb that lands in one while typing
 * fast must still type the nearer key.
 */
class KeyboardView(
    private val model: KeyboardModel,
    private val themes: Themes = keyboardThemes(),
) : View() {
    // Where the keys held by each finger are, for their previews: from the touch's own event.
    private var keyBounds by state(emptyMap<Int, Rect>())

    // Not a surface: that fills the window with its colour, and the room above the keys must
    // let the app show through.
    override fun render(): Element = themed(themes) {
        val palette = theme.palette
        col(); wFull(); textColor(palette.text)
        div { h(PREVIEW.px) }
        div {
            // The cells bring half a gap on every side, so the caps stand where the padding
            // and the gaps of a row of caps would put them.
            id("keys"); col(); px((EDGE - GAP / 2f).px); pt((GAP / 2f).px)
            pb((GAP / 2f + SystemAppearance.safeArea.bottom).px)
            bg(palette.window)
            inputMethodArea()
            if (model.field.corrects) {
                div { py((GAP / 2f).px); suggestionStrip(palette) }
            } else if (model.field.codeKeys) {
                // In code the suggestions' place holds Esc, Tab, Ctrl, the arrows and brackets.
                div {
                    id("code-keys"); row(); px(1.px)
                    for (key in codeRow) key(key, palette, STRIP - 4f, gapX = 4f, gapY = GAP + 4f)
                }
            }
            for (row in model.rows) div {
                row()
                for (key in row) key(key, palette)
            }
        }
        popups(palette)
    }

    /**
     * A key: its cell, [gapX] wider and [gapY] taller than the cap of [height] drawn in its
     * middle. The cell takes the fingers, so no touch falls between two keys.
     */
    private fun ParentElement.key(
        key: Key, palette: Palette, height: Float = model.rowHeight, gapX: Float = GAP, gapY: Float = GAP,
    ) = div {
        id(key.id)
        h((height + gapY).px); flex1(); grow(key.width); col()
        px((gapX / 2f).px); py((gapY / 2f).px)
        val pressed = model.held.values.any { it.id == key.id }
        val (fill, ink) = when (key.kind) {
            KeyKind.Action -> palette.accent to palette.onAccent
            KeyKind.Char, KeyKind.Space -> (if (pressed) palette.surfacePressed else palette.surface) to palette.text
            KeyKind.Shift -> (if (model.shift != ShiftState.Off) palette.surfacePressed else palette.surfaceHover) to palette.text
            KeyKind.Control -> if (model.control) palette.accent to palette.onAccent else (if (pressed) palette.surfacePressed else palette.surfaceHover) to palette.text
            else -> (if (pressed) palette.surfacePressed else palette.surfaceHover) to palette.text
        }
        div {
            flex1(); col(); center()
            drop(fill, 8f)
            val glyph = glyphOf(key)
            if (glyph != null) {
                // Drawn, not typed: not every font has ⌫ and ⇪.
                icon(glyph.first) { size(22.px); color(ink); if (glyph.second) stroke(1.7f) }
            } else {
                val shown = shownLabel(key)
                text(shown) {
                    textColor(ink)
                    size(if (key.kind == KeyKind.Char && shown.length == 1) 22.px else 15.px)
                }
            }
            if (key.kind == KeyKind.Char && key.alternates.isNotEmpty() && model.layer == Layer.Letters) {
                // The first alternate, small in the corner, as the phone's own keyboard hints them.
                div {
                    absolute(); top(2.px); right(5.px)
                    text(key.alternates.last()) { size(10.px); textColor(palette.textMuted) }
                }
            }
        }
        label(spoken(key)); role(Role.Button)
        onTouch { event ->
            when (event.phase) {
                TouchPhase.Down -> {
                    model.down(event.pointerId, key, event.position.x, event.timeMillis, event.position.y)
                    // The cap's place, for what shows above it.
                    val cell = event.bounds
                    val cap = Rect(cell.x + gapX / 2f, cell.y + gapY / 2f, cell.width - gapX, cell.height - gapY)
                    keyBounds = keyBounds + (event.pointerId to cap)
                }
                TouchPhase.Move -> model.move(event.pointerId, event.position.x, event.position.y)
                TouchPhase.Up -> {
                    // Where the finger lifts counts, as the last move before it.
                    model.move(event.pointerId, event.position.x, event.position.y)
                    model.up(event.pointerId)
                    keyBounds = keyBounds - event.pointerId
                }
                TouchPhase.Cancel -> {
                    model.cancel(event.pointerId)
                    keyBounds = keyBounds - event.pointerId
                }
            }
        }
        // The mouse on the desktop, and screen readers, press a key whole.
        onClick { model.tap(key, 0L) }
    }

    /**
     * The words offered for the one being typed, the best in the middle, as phone keyboards
     * place it. Always there in a text field, so that the keys do not jump as it fills.
     */
    private fun ParentElement.suggestionStrip(palette: Palette) = div {
        id("suggestions"); row(); h(STRIP.px); itemsCenter()
        val shown = model.suggestions
        val corrected = shown.any { it.corrects }
        for (slot in SLOTS) {
            if (slot != SLOTS.first()) div { w(1.px); h(20.px); bg(palette.border) }
            val suggestion = shown.getOrNull(slot)
            div {
                flex1(); hFull(); col(); center()
                if (suggestion != null) {
                    id("suggestion-$slot")
                    val word = if (suggestion.typed && corrected) "\u201C${suggestion.word}\u201D" else suggestion.word
                    text(word) {
                        size(17.px)
                        if (suggestion.corrects) semibold() else textColor(if (suggestion.typed) palette.textMuted else palette.text)
                    }
                    label(suggestion.word); role(Role.Button)
                    onClick { model.pick(suggestion) }
                }
            }
        }
    }

    /** The icon of [key], with whether it is drawn as a line, or `null` for a key with a label. */
    private fun glyphOf(key: Key): Pair<String, Boolean>? = when (key.kind) {
        KeyKind.Backspace -> BACKSPACE to true
        KeyKind.Language -> GLOBE to true
        KeyKind.Shift -> when (model.shift) {
            ShiftState.Off -> SHIFT to true
            ShiftState.Once -> SHIFT to false
            ShiftState.Locked -> CAPS_LOCK to false
        }
        else -> null
    }

    /** What [key] shows: letters in capitals while shift is on, the action the field asks for. */
    private fun shownLabel(key: Key): String = when (key.kind) {
        KeyKind.Char -> if (model.shift != ShiftState.Off && key.text != "ß") key.text.uppercase() else key.text
        KeyKind.Shift -> when (model.shift) {
            ShiftState.Off -> "⇧"
            ShiftState.Once -> "⬆"
            ShiftState.Locked -> "⇪"
        }
        KeyKind.Backspace -> "⌫"
        KeyKind.Space -> if (model.layer == Layer.Letters) model.language.label else ""
        KeyKind.Action -> model.field.action.label
        KeyKind.Layer -> key.label
        KeyKind.Language -> key.label
        KeyKind.Edit, KeyKind.Control -> key.label
    }

    /** What a screen reader says for [key]. */
    private fun spoken(key: Key): String = when (key.kind) {
        KeyKind.Char -> shownLabel(key)
        KeyKind.Shift -> if (model.shift == ShiftState.Locked) "Caps lock" else "Shift"
        KeyKind.Backspace -> "Delete"
        KeyKind.Space -> "Space"
        KeyKind.Action -> if (model.field.action == ActionKey.Enter) "Enter" else model.field.action.label
        KeyKind.Layer -> if (key.layer == Layer.Letters) "Letters" else "Symbols"
        KeyKind.Language -> "Next language"
        KeyKind.Edit -> when (key.edit) {
            EditKey.Tab -> "Tab"
            EditKey.Escape -> "Escape"
            EditKey.Left -> "Left"
            EditKey.Up -> "Up"
            EditKey.Down -> "Down"
            EditKey.Right -> "Right"
            null -> key.label
        }
        KeyKind.Control -> if (model.control) "Control, on" else "Control"
    }

    /** The previews above held letters, and a long press's alternates. */
    private fun ParentElement.popups(palette: Palette) {
        val alternates = model.alternates
        for ((pointer, key) in model.held) {
            val bounds = keyBounds[pointer] ?: continue
            if (alternates != null && alternates.pointer == pointer) {
                val step = alternates.width
                val width = step * alternates.choices.size
                // The alternate a long press chooses first (the one hinted on the key, or the
                // language in use) above the finger; the whole row within the keyboard.
                val centre = bounds.x + bounds.width / 2
                val most = (windowSize().width - width - 4f).coerceAtLeast(4f)
                val left = (centre - (alternates.start + 0.5f) * step).coerceIn(4f, most)
                div {
                    id("alternates")
                    absolute(); left(left.px); top((bounds.y - PREVIEW + 4f).px)
                    h((PREVIEW - 8f).px); w(width.px); row()
                    drop(palette.surface, 12f); border(1.px, palette.border)
                    alternates.choices.forEachIndexed { i, choice ->
                        div {
                            w(step.px); hFull(); col(); center()
                            if (i == alternates.chosen) drop(palette.accent, 10f)
                            text(choice) {
                                size(if (choice.length > 1) 16.px else 22.px)
                                textColor(if (i == alternates.chosen) palette.onAccent else palette.text)
                            }
                        }
                    }
                }
            } else if (key.kind == KeyKind.Char) {
                div {
                    id("preview-$pointer")
                    absolute(); left((bounds.x - 6f).px); top((bounds.y - PREVIEW).px)
                    w((bounds.width + 12f).px); h((PREVIEW + 4f).px)
                    drop(palette.surfacePressed, 12f); col(); center()
                    text(shownLabel(key)) { size(28.px) }
                }
            }
        }
    }

    internal companion object {
        const val PREVIEW = 56f
        const val GAP = 6f
        // From the window's edge to the first cap.
        const val EDGE = 4f
        const val STRIP = 40f
        // Which suggestion each slot shows, left to right: the best in the middle.
        val SLOTS = intArrayOf(1, 0, 2)
        const val BACKSPACE = "M9 5H21V19H9L2 12Z M12 9L18 15 M18 9L12 15"
        const val SHIFT = "M12 3L3 12H8V20H16V12H21Z"
        const val CAPS_LOCK = "M12 2L3 11H8V16H16V11H21Z M8 18.5H16V21H8Z"
        const val GLOBE = "M12 3C7 3 3 7 3 12S7 21 12 21S21 17 21 12S17 3 12 3Z M3 12H21 M12 3C9 6 9 18 12 21 M12 3C15 6 15 18 12 21"
    }
}

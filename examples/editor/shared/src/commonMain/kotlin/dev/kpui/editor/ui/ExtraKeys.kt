package dev.kpui.editor.ui

import dev.kpui.*

/**
 * The row of keys a soft keyboard lacks for code (stage EM1): Escape, Tab, a Ctrl that latches
 * for the next key, the arrows, undo and redo, then the symbols code needs most. It goes under
 * the code, and the window's safe area, which includes the keyboard, puts it right above that.
 * Every key keeps the focus in the code, so the keyboard stays up; the row scrolls sideways
 * when the screen is narrow.
 *
 * With [besidesKeyboard] the keyboard has a row of its own for code, as kpui's has: then only
 * the keys show that are not in it.
 */
fun ParentElement.extraKeys(code: CodeView, besidesKeyboard: Boolean = false): Div = add(dev.kpui.editor.ui.extraKeys(code, besidesKeyboard))

/** Makes the row of [extraKeys] without adding it anywhere. */
fun extraKeys(code: CodeView, besidesKeyboard: Boolean = false): Div {
    val palette = theme.palette
    val latched = code.controlLatched
    val row = Div()
    row.apply {
        id("extra-keys")
        row(); itemsCenter(); shrink0(); h(44.px); px(4.px); gap(2.px)
        overflowXScroll()
        bg(palette.surface); borderT(1.px); borderColor(palette.border)
        fontFamily("monospace"); textSize(15.px)
        if (!besidesKeyboard) {
            key(this, "esc", "Esc") { code.pressKey(Keys.Escape) }
            key(this, "tab", "Tab") { code.pressKey(Keys.Tab) }
        }
        // One that is latched stays, to let go of it.
        if (!besidesKeyboard || latched) key(this, "ctrl", "Ctrl", pressed = latched) { code.controlLatched = !code.controlLatched }
        if (!besidesKeyboard) {
            iconKey(this, "left", ARROW_LEFT) { code.pressKey(Keys.Left) }
            iconKey(this, "up", ARROW_UP) { code.pressKey(Keys.Up) }
            iconKey(this, "down", ARROW_DOWN) { code.pressKey(Keys.Down) }
            iconKey(this, "right", ARROW_RIGHT) { code.pressKey(Keys.Right) }
        }
        iconKey(this, "undo", UNDO) { code.undo() }
        iconKey(this, "redo", REDO) { code.redo() }
        for (symbol in SYMBOLS) if (!besidesKeyboard || symbol !in BRACKETS) key(this, "key-$symbol", symbol) { code.typeText(symbol) }
    }
    return row
}

private fun key(row: Div, id: String, label: String, pressed: Boolean = false, onPress: () -> Unit) {
    val palette = theme.palette
    row.apply {
        div {
            id(id)
            keyLook(palette, pressed)
            text(label) { textColor(if (pressed) palette.onAccent else palette.text) }
            onClick { onPress() }
        }
    }
}

private fun iconKey(row: Div, id: String, path: String, onPress: () -> Unit) {
    val palette = theme.palette
    row.apply {
        div {
            id(id)
            keyLook(palette, false)
            icon(path) { size(18.px); stroke(2f); color(palette.text) }
            onClick { onPress() }
        }
    }
}

private fun Div.keyLook(palette: Palette, pressed: Boolean) {
    row(); center(); shrink0(); minW(40.px); h(36.px); px(8.px); rounded(6.px); cursorPointer()
    // The code keeps the focus, and with it the soft keyboard.
    keepFocus()
    if (pressed) bg(palette.accent) else active { bg(palette.surfacePressed) }
}

private val SYMBOLS = listOf("{", "}", "(", ")", "[", "]", "<", ">", ";", ":", "=", "\"", "'", "/", "\\", "|", "&", "_", "-", "+", "*", "!", "?", ".", ",", "#", "$", "%", "@", "~", "`", "^")

// The symbols that are in the row of kpui's keyboard as well.
private const val BRACKETS = "(){}[]"

private const val ARROW_LEFT = "M15 18l-6-6 6-6"
private const val ARROW_RIGHT = "M9 18l6-6-6-6"
private const val ARROW_UP = "M18 15l-6-6-6 6"
private const val ARROW_DOWN = "M6 9l6 6 6-6"
private const val UNDO = "M9 14L4 9l5-5M4 9h11a5 5 0 0 1 0 10h-3"
private const val REDO = "M15 14l5-5-5-5M20 9H9a5 5 0 0 0 0 10h3"

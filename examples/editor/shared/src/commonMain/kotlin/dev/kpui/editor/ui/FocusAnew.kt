package dev.kpui.editor.ui

import dev.kpui.FocusHandle

/**
 * Gives the element the focus as if it came from somewhere else, also when it has it already:
 * a field that selects all of its text when it is focused does so each time it is asked for.
 */
internal fun FocusHandle.focusAnew() {
    blur()
    focus()
}

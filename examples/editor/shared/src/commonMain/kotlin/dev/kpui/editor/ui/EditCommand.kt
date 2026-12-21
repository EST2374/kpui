package dev.kpui.editor.ui

/** The line and selection commands of [CodeView.edit], each with IntelliJ's key. */
enum class EditCommand {
    /** Ctrl+D: the line, or the selection, once more. */
    Duplicate,

    /** Ctrl+Y: the lines of the carets and selections go. */
    DeleteLines,

    /** Alt+Shift+Up: the lines swap with the one above. */
    MoveLinesUp,

    /** Alt+Shift+Down: the lines swap with the one below. */
    MoveLinesDown,

    /** Ctrl+Shift+J: the line and the next become one. */
    JoinLines,

    /** Ctrl+Shift+U: upper case, or lower case if there is no lower-case letter. */
    ToggleCase,

    /** Ctrl+/: a line comment on every line, or none. */
    LineComment,

    /** Ctrl+Shift+/: a block comment around the selection, or none. */
    BlockComment,

    /** Ctrl+W: the next larger piece of code around the selection. */
    ExtendSelection,

    /** Ctrl+Shift+W: back to what was selected before the last Ctrl+W. */
    ShrinkSelection,
}

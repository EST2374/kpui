package dev.kpui.editor.ui

/** The line, selection and folding commands of [CodeView.edit], each with IntelliJ's key. */
enum class EditCommand(
    /** Whether the command changes no text, so a read-only view runs it too. */
    val readsOnly: Boolean = false,
) {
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

    /** Alt+Insert: what can be generated in the class at the caret, constructors and the like. */
    Generate,

    /** Ctrl+Alt+T: an `if`, a loop, a `try` and the like around the lines of the selection. */
    SurroundWith,

    /** Ctrl+Shift+Delete: an `if`, a loop, a `try` and the like taken away from around the caret. */
    Unwrap,

    /** Ctrl+Alt+V: the expression at the caret, or the selected one, becomes a variable. */
    ExtractVariable,

    /** Ctrl+Alt+M: the selected lines, or an expression, become a method that is called there. */
    ExtractMethod,

    /** Ctrl+Alt+N: the value of the variable at the caret stands where the variable is used. */
    InlineVariable,

    /** Ctrl+Alt+O: the imports sorted, duplicates and (in Kotlin) unused ones taken out. */
    OptimizeImports,

    /** Ctrl+W: the next larger piece of code around the selection. */
    ExtendSelection(readsOnly = true),

    /** Ctrl+Shift+W: back to what was selected before the last Ctrl+W. */
    ShrinkSelection(readsOnly = true),

    /** Long lines of this file go on below, or no more. */
    SoftWrap(readsOnly = true),

    /** Ctrl+Minus: the block at the caret folds; again, the block around it. */
    Fold(readsOnly = true),

    /** Ctrl+Plus: the fold at the caret opens. */
    Unfold(readsOnly = true),

    /** Ctrl+Shift+Minus: every block, comment and run of imports folds. */
    FoldAll(readsOnly = true),

    /** Ctrl+Shift+Plus: every fold opens. */
    UnfoldAll(readsOnly = true),

    /** Ctrl+Alt+L: the file, or the lines of the selection, indented and tidied. */
    Reformat,

    /** Alt+Enter: what the language server offers to do at the caret, fixes first. */
    ShowActions,

    /** Shift+Enter: a new line below the caret's line, the caret on it. */
    StartNewLine,

    /** Ctrl+Alt+Enter: a new line above the caret's line. */
    StartNewLineAbove,

    /** Ctrl+Enter: the line breaks at the caret, which stays where it was. */
    SplitLine,

    /** F2: the caret goes to the next problem in the file, which it shows. */
    NextProblem(readsOnly = true),

    /** Shift+F2: the caret goes to the problem before. */
    PreviousProblem(readsOnly = true),

    /** Alt+F3: the caret goes to the next lines that differ from the last commit. */
    NextChange(readsOnly = true),

    /** Alt+Shift+F3: the caret goes to the changed lines before. */
    PreviousChange(readsOnly = true),

    /** Ctrl+Alt+Z: the changed lines at the caret, or in the selection, become those of the last commit again. */
    RollbackLines,

    /** Ctrl+P: the signatures of the call around the caret, its parameter there in bold. */
    ParameterInfo(readsOnly = true),

    /** F11: marks the caret's line, or takes its mark away. */
    ToggleBookmark(readsOnly = true),

    /** Ctrl+F8: a program that is debugged stops at the caret's line, or no more. */
    ToggleBreakpoint(readsOnly = true),

    /** Ctrl+Shift+F8: asks when a program that is debugged stops at the caret's line. */
    EditBreakpoint(readsOnly = true),
}

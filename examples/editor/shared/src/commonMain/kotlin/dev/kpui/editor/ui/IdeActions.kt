package dev.kpui.editor.ui

import dev.kpui.*

/** Writes the file in front to disk. */
object SaveFile : Action

/**
 * Asks for a folder and opens it as the project of this window, in place of the one that is open.
 * IntelliJ's File | Open has no key of its own; Ctrl+Shift+O is free in the editor.
 */
object OpenFolder : Action {
    override val label: String get() = "Open folder…"
}

/** Asks for a file from anywhere and opens it in a tab. Ctrl+O, which is free in the editor. */
object OpenFile : Action {
    override val label: String get() = "Open file…"
}

/**
 * Asks for a folder on another machine and opens it as the project of this window, reached with
 * the system's `ssh` as Zed's and VS Code's remote projects are. It has no key.
 */
object OpenOverSsh : Action {
    override val label: String get() = "Open over SSH…"
}

/** Closes the project and shows the start screen with the recent projects (IntelliJ's File | Close Project, which has no key). */
object CloseProject : Action {
    override val label: String get() = "Close project"
}

/** Asks for a name and makes a file in the folder selected in the project's tree, or beside the file selected there. */
object NewFile : Action {
    override val label: String get() = "New file…"
}

/**
 * Asks which files a language is for and opens its description in the project's folder
 * `.kpui-editor/languages`, made from an example where there is none: the colours, comments,
 * folding and outline of a language the editor does not know, or of one it knows, to change.
 */
object DescribeLanguage : Action {
    override val label: String get() = "Describe a language…"
}

/** Opens the file with the languages the user describes for every project. */
object UserLanguages : Action {
    override val label: String get() = "Languages for every project…"
}

/** Asks for a name and makes a folder where [NewFile] would make a file. */
object NewFolder : Action {
    override val label: String get() = "New folder…"
}

/** IntelliJ's Rename (Shift+F6) for the file or folder selected in the project's tree. */
object RenameFile : Action {
    override val label: String get() = "Rename file or folder…"
}

/** IntelliJ's Move (F6): asks for another folder for the file or folder selected in the project's tree. */
object MoveFile : Action {
    override val label: String get() = "Move file or folder…"
}

/** Deletes the file or folder selected in the project's tree, after asking (Delete in the tree, as in IntelliJ). */
object DeleteFile : Action {
    override val label: String get() = "Delete file or folder…"
}

/** Puts the path of what is selected in the project's tree on the clipboard (Ctrl+Shift+C, IntelliJ's Copy Path). */
object CopyPath : Action {
    override val label: String get() = "Copy path"
}

/** The keys the IDE's keymap has for [action], as the command palette writes them ("Ctrl+Shift+O"); empty without any. */
internal fun keysOf(action: Action): String = Kpui.keymap.bindingsFor(action).firstOrNull()?.keys?.label().orEmpty()

/** Closes the tab in front, saving it first when it has changes. */
object CloseTab : Action

/** Brings the next tab of the group to the front. */
object NextTab : Action

/** Brings the tab before to the front. */
object PreviousTab : Action

/** Opens the search for a file of the project by name. */
object GoToFile : Action {
    override val label: String get() = "Go to file"
}

/** IntelliJ's Go to Class (Ctrl+N): a class, interface, object or enum of the project by its name. */
object GoToClass : Action {
    override val label: String get() = "Go to class"
}

/** IntelliJ's Go to Symbol (Ctrl+Alt+Shift+N): any declaration of the project by its name. */
object GoToSymbol : Action {
    override val label: String get() = "Go to symbol"
}

/**
 * IntelliJ's Search Everywhere: classes, files, symbols and commands by name in one place. A
 * double Shift opens it where the program sees the keyboard's raw keys ([dev.kpui.editor.model.DoublePress]);
 * a keymap cannot bind a modifier alone.
 */
object SearchEverywhere : Action {
    override val label: String get() = "Search everywhere"
}

/** Lists the declarations of the file in front, to go to one (stage EM3). */
object FileStructure : Action {
    override val label: String get() = "File structure"
}

/** Moves the caret to the partner of the bracket at it, or to the start of its block. */
object GoToBracket : Action {
    override val label: String get() = "Go to matching bracket"
}

/** Shows or hides the project tree. */
object ToggleProjectTool : Action {
    override val label: String get() = "Project tool window"
}

/** Opens the settings. */
object OpenSettings : Action {
    override val label: String get() = "Settings"
}

/** Makes the code larger by one step, in every file. */
object ZoomIn : Action {
    override val label: String get() = "Increase font size"
}

/** Makes the code smaller by one step, in every file. */
object ZoomOut : Action {
    override val label: String get() = "Decrease font size"
}

/** Opens the find bar of the file in front. */
object FindInFile : Action {
    override val label: String get() = "Find in file"
}

/** Opens the find bar with replace. */
object ReplaceInFile : Action {
    override val label: String get() = "Replace in file"
}

/** Moves the tab in front into a second editor group on the right. */
object SplitRight : Action {
    override val label: String get() = "Split right"
}

/** Puts the tabs of both editor groups back into one. */
object Unsplit : Action

/** Lists the project's folders again, for changes the file system did not report. */
object ReloadProject : Action {
    override val label: String get() = "Reload from disk"
}

/** Starts the language server of the file in front again, for one that stopped, is stuck or was installed only now. */
object RestartLanguageServer : Action {
    override val label: String get() = "Restart language server"
}

/** Shows or hides the problems the language servers found, in the tool window under the editors. */
object ToggleProblems : Action {
    override val label: String get() = "Problems tool window"
}

/** Shows the terminal under the editors and goes there, or hides it (IntelliJ's Alt+F12). */
object ToggleTerminal : Action {
    override val label: String get() = "Terminal"
}

/** Starts another shell in a tab of its own (Ctrl+Shift+T in the terminal). */
object NewTerminal : Action {
    override val label: String get() = "New terminal tab"
}

/** Starts a shell in the folder that is selected in the project's tree, or in the file's. */
object OpenInTerminal : Action {
    override val label: String get() = "Open in terminal"
}

/** Starts again what was started last; the first time, what the caret is in (IntelliJ's Shift+F10). */
object RunAgain : Action {
    override val label: String get() = "Run"
}

/** Starts the test or the class of tests the caret is in, else the file's program (IntelliJ's Ctrl+Shift+F10). */
object RunAtCaret : Action {
    override val label: String get() = "Run what is at the caret"
}

/** As [RunAgain], but the program stops at the breakpoints (IntelliJ's Shift+F9). */
object DebugAgain : Action {
    override val label: String get() = "Debug"
}

/** As [RunAtCaret], but the program stops at the breakpoints (IntelliJ's Ctrl+Shift+F9). */
object DebugAtCaret : Action {
    override val label: String get() = "Debug what is at the caret"
}

/** Debugs a program that runs already: one that lets a debugger in at a port, or an app on a phone (IntelliJ's Ctrl+Alt+F5). */
object AttachDebugger : Action {
    override val label: String get() = "Attach to a program…"
}

/** Lets the program that is held go on until the next breakpoint (IntelliJ's F9). */
object ResumeProgram : Action {
    override val label: String get() = "Resume program"
}

/** Holds the program that is debugged where it is. */
object PauseProgram : Action {
    override val label: String get() = "Pause program"
}

/** Runs the line the program is held at, with all that it calls (IntelliJ's F8). */
object StepOver : Action {
    override val label: String get() = "Step over"
}

/** Goes into the function that the line calls (IntelliJ's F7). */
object StepInto : Action {
    override val label: String get() = "Step into"
}

/** Runs the rest of the function, up to where it was called (IntelliJ's Shift+F8). */
object StepOut : Action {
    override val label: String get() = "Step out"
}

/** Lets the program go on up to the caret's line (IntelliJ's Alt+F9). */
object RunToCursor : Action {
    override val label: String get() = "Run to cursor"
}

/** Goes back to the line the program is held at (IntelliJ's Alt+F10). */
object ShowHeldLine : Action {
    override val label: String get() = "Show where the program is"
}

/** Asks what an expression is where the program is held, or changes a variable (IntelliJ's Alt+F8). */
object EvaluateExpression : Action {
    override val label: String get() = "Evaluate expression…"
}

/** Takes the breakpoints out of every file of the project. */
object ClearBreakpoints : Action {
    override val label: String get() = "Remove all breakpoints"
}

/** Shows the command that would run, to add arguments or change it, and runs that (IntelliJ's Alt+Shift+F10). */
object EditRun : Action {
    override val label: String get() = "Edit command and run…"
}

/** Ends the program that runs (IntelliJ's Ctrl+F2). */
object StopRun : Action {
    override val label: String get() = "Stop"
}

/** Shows what changed since the last commit, to commit it (IntelliJ's Ctrl+K). */
object OpenCommit : Action {
    override val label: String get() = "Commit…"
}

/** Pushes the commits that the branch's remote does not have (IntelliJ's Ctrl+Shift+K), in the terminal where there is one. */
object PushCommits : Action {
    override val label: String get() = "Push"
}

/** Lists the branches, to go to another or to make one (Ctrl+Shift+B). */
object OpenBranches : Action {
    override val label: String get() = "Branches…"
}

/** Takes over what others pushed to the branch (IntelliJ's Ctrl+T), in the terminal where there is one. */
object PullCommits : Action {
    override val label: String get() = "Pull"
}

/** Shows the project's commits in the tool window under the editors, or hides them (IntelliJ's Alt+9). */
object ToggleLog : Action {
    override val label: String get() = "Git log"
}

/** Shows the commits that changed the file in front, or the one selected in the project's tree. */
object FileHistory : Action {
    override val label: String get() = "Git history of the file"
}

/** Shows the texts that the file in front had before, with Git or without (IntelliJ's Local History). */
object EarlierTexts : Action {
    override val label: String get() = "Local history of the file"
}

/** Shows what differs between the clipboard and what is selected in the file in front, or all of it. */
object CompareWithClipboard : Action {
    override val label: String get() = "Compare with clipboard"
}

/** Shows what differs between the two files chosen in the project's tree, or the one there and the file in front. */
object CompareFiles : Action {
    override val label: String get() = "Compare files"
}

/** Lists what is marked with `TODO` and `FIXME` in the project's files, or hides that again (IntelliJ's TODO). */
object ShowTodos : Action {
    override val label: String get() = "TODO"
}

/** Lists the files that were deleted from the editor, to bring one back. */
object DeletedFiles : Action {
    override val label: String get() = "Deleted files"
}

/** Shows beside each line of the file in front who wrote it and when, or hides that again. */
object ToggleAuthors : Action {
    override val label: String get() = "Annotate with Git blame"
}

/** Asks the remotes what is new, without changing a file. */
object FetchCommits : Action {
    override val label: String get() = "Fetch"
}

/** Lists where the name at the caret is used, in the tool window under the editors. */
object FindUsages : Action {
    override val label: String get() = "Find usages"
}

/** Goes to what implements the type or the function at the caret (IntelliJ's Ctrl+Alt+B). */
object GoToImplementation : Action {
    override val label: String get() = "Go to implementation"
}

/** Shows who calls the function at the caret, and what it calls, as a tree (IntelliJ's Ctrl+Alt+H). */
object ShowCallHierarchy : Action {
    override val label: String get() = "Call hierarchy"
}

/** Shows what extends or implements the type at the caret, and what that extends, as a tree (IntelliJ's Ctrl+H). */
object ShowTypeHierarchy : Action {
    override val label: String get() = "Type hierarchy"
}

/** Goes to where the type of the name at the caret is declared. */
object GoToType : Action {
    override val label: String get() = "Go to type declaration"
}

/** Renames the name at the caret, wherever the language server finds it. */
object RenameSymbol : Action {
    override val label: String get() = "Rename"
}

/** Asks for a line, or a line and a column, to put the caret on (IntelliJ's Ctrl+G). */
object GoToLine : Action {
    override val label: String get() = "Go to line:column"
}

/** Lists the files opened lately, to switch to one (IntelliJ's Ctrl+E). */
object RecentFilesAction : Action {
    override val name: String get() = "RecentFiles"
    override val label: String get() = "Recent files"
}

/** Lists the marked lines of the project's files, to go to one (IntelliJ's Shift+F11). */
object ShowBookmarks : Action {
    override val label: String get() = "Show bookmarks"
}

/** Goes back to where the caret was before the last jump (IntelliJ's Ctrl+Alt+Left). */
object NavigateBack : Action {
    override val label: String get() = "Back"
}

/** Goes forward again after going back (IntelliJ's Ctrl+Alt+Right). */
object NavigateForward : Action {
    override val label: String get() = "Forward"
}

/** Goes to where the text was changed last (IntelliJ's Ctrl+Shift+Backspace). */
object LastEditLocation : Action {
    override val label: String get() = "Last edit location"
}

/** Looks for a text in every file of the project, in the tool window under the editors (IntelliJ's Ctrl+Shift+F). */
object FindInFilesAction : Action {
    override val name: String get() = "FindInFiles"
    override val label: String get() = "Find in files"
}

/** Replaces a text in every file of the project, from the Find tool window (IntelliJ's Ctrl+Shift+R). */
object ReplaceInFilesAction : Action {
    override val name: String get() = "ReplaceInFiles"
    override val label: String get() = "Replace in files"
}

/** One of the code's line, selection and folding commands ([EditCommand]), for the keymap and the command palette. */
data class EditAction(val command: EditCommand) : Action {
    override val name: String get() = command.name

    override val label: String
        get() = when (command) {
            EditCommand.Duplicate -> "Duplicate line or selection"
            EditCommand.DeleteLines -> "Delete line"
            EditCommand.MoveLinesUp -> "Move line up"
            EditCommand.MoveLinesDown -> "Move line down"
            EditCommand.JoinLines -> "Join lines"
            EditCommand.ToggleCase -> "Toggle case"
            EditCommand.LineComment -> "Comment with line comment"
            EditCommand.BlockComment -> "Comment with block comment"
            EditCommand.Generate -> "Generate…"
            EditCommand.SurroundWith -> "Surround with…"
            EditCommand.Unwrap -> "Unwrap or remove…"
            EditCommand.ExtractVariable -> "Extract variable…"
            EditCommand.ExtractMethod -> "Extract method…"
            EditCommand.InlineVariable -> "Inline variable"
            EditCommand.OptimizeImports -> "Optimize Imports"
            EditCommand.ExtendSelection -> "Extend selection"
            EditCommand.ShrinkSelection -> "Shrink selection"
            EditCommand.SoftWrap -> "Wrap long lines"
            EditCommand.Fold -> "Collapse"
            EditCommand.Unfold -> "Expand"
            EditCommand.FoldAll -> "Collapse all"
            EditCommand.UnfoldAll -> "Expand all"
            EditCommand.Reformat -> "Reformat code"
            EditCommand.ShowActions -> "Show context actions"
            EditCommand.StartNewLine -> "Start new line"
            EditCommand.StartNewLineAbove -> "Start new line before current"
            EditCommand.SplitLine -> "Split line"
            EditCommand.NextProblem -> "Next problem"
            EditCommand.PreviousProblem -> "Previous problem"
            EditCommand.ParameterInfo -> "Parameter info"
            EditCommand.NextChange -> "Next change"
            EditCommand.PreviousChange -> "Previous change"
            EditCommand.RollbackLines -> "Rollback lines"
            EditCommand.ToggleBookmark -> "Toggle bookmark"
            EditCommand.ToggleBreakpoint -> "Toggle breakpoint"
            EditCommand.EditBreakpoint -> "Breakpoint with a condition…"
        }
}

/**
 * The IDE's keys, in the key context `"ide"` that [IdeView] sets, so they apply only inside it.
 * Bound once into [Kpui.keymap]; the command palette lists these actions with their keys.
 */
object IdeKeys {
    /** The context [IdeView]'s root has. */
    const val CONTEXT = "ide"

    /** The context of the project's tree inside it, where some keys mean the file and not the code. */
    const val TREE = "projectTree"

    /**
     * The context of the terminals inside it. A terminal takes every key it knows, so the few
     * of the IDE's that go before it are bound here once more.
     */
    const val TERMINAL = "terminal"

    private var installed = false

    /** Adds the bindings to [Kpui.keymap], once. */
    fun install() {
        if (installed) return
        installed = true
        Kpui.keymap.context(CONTEXT) {
            // The editor handles Ctrl+S, Ctrl+F and Ctrl+R itself when it has focus; these are
            // for the tree and the palette, and give the palette its keys to show.
            bind("primary-s", SaveFile)
            bind("primary-f", FindInFile)
            bind("primary-r", ReplaceInFile)
            // IntelliJ closes a tab with Ctrl+F4; Ctrl+W grows the selection in the code.
            bind("ctrl-f4", CloseTab)
            bind("ctrl-tab", NextTab)
            bind("ctrl-shift-tab", PreviousTab)
            bind("primary-shift-n", GoToFile)
            bind("primary-n", GoToClass)
            bind("primary-alt-shift-n", GoToSymbol)
            // Not IntelliJ's, which has no keys for File | Open: the keys of most other programs.
            bind("primary-shift-o", OpenFolder)
            bind("primary-o", OpenFile)
            bind("primary-shift-a", ToggleCommandPalette)
            bind("alt-1", ToggleProjectTool)
            bind("primary-alt-s", OpenSettings)
            // IntelliJ's keys for the font size; Ctrl+Plus and Ctrl+Minus fold.
            bind("alt-shift-.", ZoomIn)
            bind("alt-shift-,", ZoomOut)
            bind("primary-\\", SplitRight)
            bind("alt-6", ToggleProblems)
            bind("alt-9", ToggleLog)
            bind("alt-f12", ToggleTerminal)
            bind("shift-f10", RunAgain)
            bind("ctrl-shift-f10", RunAtCaret)
            bind("shift-f9", DebugAgain)
            bind("ctrl-shift-f9", DebugAtCaret)
            bind("f9", ResumeProgram)
            bind("f8", StepOver)
            bind("f7", StepInto)
            bind("shift-f8", StepOut)
            bind("alt-f9", RunToCursor)
            bind("alt-f8", EvaluateExpression)
            bind("primary-alt-f5", AttachDebugger)
            bind("alt-f10", ShowHeldLine)
            bind("alt-shift-f10", EditRun)
            bind("ctrl-f2", StopRun)
            bind("primary-k", OpenCommit)
            bind("primary-shift-k", PushCommits)
            // IntelliJ's Ctrl+Shift+` is a dead key on many keyboards, the German ones too.
            bind("primary-shift-b", OpenBranches)
            bind("primary-t", PullCommits)
            bind("alt-f7", FindUsages)
            bind("primary-alt-b", GoToImplementation)
            bind("primary-alt-h", ShowCallHierarchy)
            bind("primary-h", ShowTypeHierarchy)
            bind("shift-f6", RenameSymbol)
            bind("primary-f12", FileStructure)
            bind("primary-shift-m", GoToBracket)
            bind("primary-g", GoToLine)
            bind("primary-e", RecentFilesAction)
            bind("shift-f11", ShowBookmarks)
            bind("ctrl-alt-left", NavigateBack)
            bind("ctrl-alt-right", NavigateForward)
            bind("primary-shift-backspace", LastEditLocation)
            bind("primary-shift-f", FindInFilesAction)
            bind("primary-shift-r", ReplaceInFilesAction)
            // The code takes these keys itself while it has focus; bound here, the palette lists
            // them with their keys and runs them on the file in front.
            bind("primary-d", EditAction(EditCommand.Duplicate))
            bind("primary-y", EditAction(EditCommand.DeleteLines))
            bind("alt-shift-up", EditAction(EditCommand.MoveLinesUp))
            bind("alt-shift-down", EditAction(EditCommand.MoveLinesDown))
            bind("primary-shift-j", EditAction(EditCommand.JoinLines))
            bind("primary-shift-u", EditAction(EditCommand.ToggleCase))
            bind("primary-/", EditAction(EditCommand.LineComment))
            bind("primary-shift-/", EditAction(EditCommand.BlockComment))
            bind("alt-insert", EditAction(EditCommand.Generate))
            bind("primary-alt-t", EditAction(EditCommand.SurroundWith))
            bind("primary-shift-delete", EditAction(EditCommand.Unwrap))
            bind("primary-alt-v", EditAction(EditCommand.ExtractVariable))
            bind("primary-alt-m", EditAction(EditCommand.ExtractMethod))
            bind("primary-alt-n", EditAction(EditCommand.InlineVariable))
            bind("primary-alt-o", EditAction(EditCommand.OptimizeImports))
            bind("primary-w", EditAction(EditCommand.ExtendSelection))
            bind("primary-shift-w", EditAction(EditCommand.ShrinkSelection))
            bind("primary--", EditAction(EditCommand.Fold))
            bind("primary-=", EditAction(EditCommand.Unfold))
            bind("primary-+", EditAction(EditCommand.Unfold))
            bind("primary-shift--", EditAction(EditCommand.FoldAll))
            bind("primary-shift-=", EditAction(EditCommand.UnfoldAll))
            bind("primary-shift-+", EditAction(EditCommand.UnfoldAll))
            bind("primary-alt-l", EditAction(EditCommand.Reformat))
            bind("alt-enter", EditAction(EditCommand.ShowActions))
            bind("shift-enter", EditAction(EditCommand.StartNewLine))
            bind("primary-alt-enter", EditAction(EditCommand.StartNewLineAbove))
            bind("primary-enter", EditAction(EditCommand.SplitLine))
            bind("f2", EditAction(EditCommand.NextProblem))
            bind("shift-f2", EditAction(EditCommand.PreviousProblem))
            bind("primary-p", EditAction(EditCommand.ParameterInfo))
            // IntelliJ goes from change to change with Ctrl+Alt+Shift+Up and Down, which add
            // carets here; these are VS Code's.
            bind("alt-f3", EditAction(EditCommand.NextChange))
            bind("f11", EditAction(EditCommand.ToggleBookmark))
            bind("primary-f8", EditAction(EditCommand.ToggleBreakpoint))
            bind("primary-shift-f8", EditAction(EditCommand.EditBreakpoint))
            bind("alt-shift-f3", EditAction(EditCommand.PreviousChange))
            bind("primary-alt-z", EditAction(EditCommand.RollbackLines))
            bind("primary-shift-c", CopyPath)
        }
        Kpui.keymap.context(TREE) {
            bind("alt-insert", NewFile)
            bind("shift-f6", RenameFile)
            bind("f6", MoveFile)
            bind("delete", DeleteFile)
        }
        Kpui.keymap.context(TERMINAL) {
            bind("alt-f12", ToggleTerminal)
            bind("ctrl-shift-t", NewTerminal)
            bind("shift-f10", RunAgain)
            bind("shift-f9", DebugAgain)
            bind("ctrl-f2", StopRun)
            bind("ctrl-f4", CloseTab)
            bind("ctrl-tab", NextTab)
            bind("ctrl-shift-tab", PreviousTab)
            bind("alt-1", ToggleProjectTool)
            bind("alt-6", ToggleProblems)
            bind("alt-9", ToggleLog)
            bind("primary-shift-a", ToggleCommandPalette)
            bind("primary-shift-n", GoToFile)
            bind("primary-shift-f", FindInFilesAction)
            bind("alt-shift-.", ZoomIn)
            bind("alt-shift-,", ZoomOut)
        }
    }
}

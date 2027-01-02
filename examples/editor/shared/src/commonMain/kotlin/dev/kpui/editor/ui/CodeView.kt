package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.BeforeConflict
import dev.kpui.editor.model.Blocks
import dev.kpui.editor.model.Brackets
import dev.kpui.editor.model.Conflict
import dev.kpui.editor.model.ConflictSide
import dev.kpui.editor.model.Document
import dev.kpui.editor.model.Edit
import dev.kpui.editor.model.Fold
import dev.kpui.editor.model.Excerpts
import dev.kpui.editor.model.Folding
import dev.kpui.editor.model.Highlighter
import dev.kpui.editor.model.MethodCode
import dev.kpui.editor.model.Motion
import dev.kpui.editor.model.ExtendSelection
import dev.kpui.editor.model.PlainTokenizer
import dev.kpui.editor.model.PostfixUse
import dev.kpui.editor.model.Postfixes
import dev.kpui.editor.model.CSharpCode
import dev.kpui.editor.model.CSharpTokenizer
import dev.kpui.editor.model.CsClass
import dev.kpui.editor.model.Generate
import dev.kpui.editor.model.Generated
import dev.kpui.editor.model.GitChange
import dev.kpui.editor.model.GitCommit
import dev.kpui.editor.model.LineAuthors
import dev.kpui.editor.model.LineChange
import dev.kpui.editor.model.debug.Expressions
import dev.kpui.editor.model.lineChanges
import dev.kpui.editor.model.CppCode
import dev.kpui.editor.model.JavaCode
import dev.kpui.editor.model.KnownCode
import dev.kpui.editor.model.KotlinCode
import dev.kpui.editor.model.KotlinTokenizer
import dev.kpui.editor.model.CsMember
import dev.kpui.editor.model.ImportLanguage
import dev.kpui.editor.model.ImportSymbols
import dev.kpui.editor.model.Imports
import dev.kpui.editor.model.ProjectImports
import dev.kpui.editor.model.TextChange
import dev.kpui.editor.model.Reformat
import dev.kpui.editor.model.ExtractMethod
import dev.kpui.editor.model.ExtractVariable
import dev.kpui.editor.model.InlineVariable
import dev.kpui.editor.model.Extraction
import dev.kpui.editor.model.LocalRename
import dev.kpui.editor.model.RenameLocal
import dev.kpui.editor.model.StickyLines
import dev.kpui.editor.model.SurroundWith
import dev.kpui.editor.model.Template
import dev.kpui.editor.model.Tags
import dev.kpui.editor.model.TwinTags
import dev.kpui.editor.model.Templates
import dev.kpui.editor.model.Rope
import dev.kpui.editor.model.RunKind
import dev.kpui.editor.model.RunPlace
import dev.kpui.editor.model.debug.Breakpoints
import dev.kpui.editor.model.RunPlaces
import dev.kpui.editor.model.Search
import dev.kpui.editor.model.SearchQuery
import dev.kpui.editor.model.TestResult
import dev.kpui.editor.model.TestState
import dev.kpui.editor.model.TokenKind
import dev.kpui.editor.model.ThreeSides
import dev.kpui.editor.model.Todos
import dev.kpui.editor.model.Tokenizer
import dev.kpui.editor.model.TypeHeaders
import dev.kpui.editor.model.Tokens
import dev.kpui.editor.model.Unwrap
import dev.kpui.editor.model.Unwrapping
import dev.kpui.editor.model.Words
import dev.kpui.editor.model.mapThrough
import dev.kpui.editor.model.lsp.Call
import dev.kpui.editor.model.lsp.HierarchyItem
import dev.kpui.editor.model.lsp.HierarchySide
import dev.kpui.editor.model.lsp.CompletionItem
import dev.kpui.editor.model.lsp.Diagnostic
import dev.kpui.editor.model.lsp.InlayHints
import dev.kpui.editor.model.lsp.LspDocument
import dev.kpui.editor.model.lsp.LspException
import dev.kpui.editor.model.lsp.LspLocation
import dev.kpui.editor.model.lsp.LspRange
import dev.kpui.editor.model.lsp.ProjectTypes
import dev.kpui.editor.model.lsp.SemanticTokens
import dev.kpui.editor.model.lsp.Severity
import dev.kpui.editor.model.lsp.ServerSnippet
import dev.kpui.editor.model.lsp.SignatureHelp
import dev.kpui.editor.model.lsp.TextEdit
import dev.kpui.editor.model.lsp.CodeAction
import dev.kpui.editor.model.lsp.WorkspaceEdit
import dev.kpui.editor.model.lsp.applyEdits
import dev.kpui.editor.model.lsp.offsetOf
import dev.kpui.editor.model.lsp.offsetsOf
import dev.kpui.editor.model.lsp.positionOf
import dev.kpui.editor.model.lsp.rangesOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The colours of code, per [TokenKind], and of what the editor draws around it; [forTheme] picks the light or the dark set. */
class CodeColors(
    val text: Color,
    val gutter: Color,
    val keyword: Color,
    val type: Color,
    val function: Color,
    val number: Color,
    val string: Color,
    val template: Color,
    val comment: Color,
    val annotation: Color,
    val punctuation: Color,
    /** A property, from a language server's colouring. */
    val property: Color = type,
    /** A parameter, likewise. */
    val parameter: Color = text,
    /** Behind selected text. */
    val selection: Color = Color(0x4022764A),
    /** The caret. */
    val caret: Color = text,
    /** Behind the line a caret is on. */
    val currentLine: Color = Color(0x0A000000),
    /** Behind a bracket and its partner when the caret is next to one. */
    val bracket: Color = Color(0x3322764A),
    /** Behind a match of the find bar. */
    val match: Color = Color(0x40E0A030),
    /** Behind the identifier at the caret and its other appearances in view. */
    val occurrence: Color = Color(0x263B7FC4),
    /** The thin lines that join the levels of indentation. */
    val indentGuide: Color = Color(0x18000000),
    /** Behind the placeholder of folded code. */
    val fold: Color = Color(0x1A000000),
    /** The wavy line under an error, and its line number. */
    val error: Color = rgb(0xD1453B),
    /** The same for a warning. */
    val warning: Color = rgb(0xC98A12),
    /** The same, straight and thin, for a piece of information. */
    val information: Color = rgb(0x3B7FC4),
    /** Beside lines that are new since the last commit. */
    val added: Color = rgb(0x7DBB90),
    /** Beside lines that changed since then. */
    val changed: Color = rgb(0x82AEDD),
    /** Where lines were taken out. */
    val removed: Color = rgb(0x9AA0A6),
    /** The name of a file that changed since the last commit. */
    val changedName: Color = rgb(0x2B65AD),
    /** The name of a new file that Git was told of. */
    val addedName: Color = rgb(0x22764A),
    /** The name of a new file that Git does not know. */
    val untrackedName: Color = rgb(0xA4502A),
    /** The ribbon beside a marked line. */
    val bookmark: Color = rgb(0x3B5A99),
    /** The dot beside a line at which a debugged program stops. */
    val breakpoint: Color = rgb(0xD1453B),
    /** Behind the line at which it is held. */
    val held: Color = Color(0x4C3B7FC4),
    /** What a comment says is still to be done, from its `TODO` on. */
    val todo: Color = rgb(0x2568B0),
) {
    /** The colour of the name of a file that differs from the last commit by [change]. */
    fun of(change: GitChange): Color = when (change) {
        GitChange.Modified -> changedName
        GitChange.Added -> addedName
        GitChange.Untracked -> untrackedName
        GitChange.Conflicted -> error
        GitChange.Deleted -> removed
    }

    /** The colour of a problem of [severity]. */
    fun of(severity: Severity): Color = when (severity) {
        Severity.Error -> error
        Severity.Warning -> warning
        Severity.Information, Severity.Hint -> information
    }

    /** The colour of a token of [kind]. */
    fun of(kind: TokenKind): Color = when (kind) {
        TokenKind.Keyword -> keyword
        TokenKind.Type -> type
        TokenKind.Function -> function
        TokenKind.Number -> number
        TokenKind.String -> string
        TokenKind.Template -> template
        TokenKind.Comment -> comment
        TokenKind.Annotation -> annotation
        TokenKind.Operator, TokenKind.Punctuation -> punctuation
        TokenKind.Property -> property
        TokenKind.Parameter -> parameter
        TokenKind.Whitespace, TokenKind.Identifier -> text
    }

    companion object {
        // Calm and close to the neutral palettes of kpui's apps: green for keywords, as the
        // apps' accent, and muted hues for the rest, so that code does not look like a fairground.
        //
        // Line numbers and comments are read, so they keep 4.5 to 1 against the page (the theme's
        // window), against the line the caret is on and against a surface, where a popup shows
        // code; quieter than that and they are hard to read in daylight.
        val Light = CodeColors(
            text = rgb(0x1F2328), gutter = rgb(0x666C74), keyword = rgb(0x22764A), type = rgb(0x3B5A99),
            function = rgb(0x1D6382), number = rgb(0x0B6FA8), string = rgb(0x8A5A12), template = rgb(0xB0473A),
            comment = rgb(0x60666E), annotation = rgb(0x8A6D1F), punctuation = rgb(0x5A6068),
            property = rgb(0x7A4E9C), parameter = rgb(0x4B5A6A),
            selection = Color(0x3822764A), currentLine = Color(0x08000000), bracket = Color(0x3022764A),
            match = Color(0x45E0A030), occurrence = Color(0x2A3B5A99), indentGuide = Color(0x16000000),
        )
        val Dark = CodeColors(
            text = rgb(0xD8DCE0), gutter = rgb(0x8A9099), keyword = rgb(0x6CC894), type = rgb(0xA3B4E8),
            function = rgb(0x86C3E3), number = rgb(0x7CB9E8), string = rgb(0xD9A866), template = rgb(0xE88A7A),
            comment = rgb(0x969CA5), annotation = rgb(0xD4BE6A), punctuation = rgb(0x9AA0A8),
            property = rgb(0xC6A2E0), parameter = rgb(0xB8C4CF),
            selection = Color(0x506CC894), currentLine = Color(0x0CFFFFFF), bracket = Color(0x406CC894),
            match = Color(0x50D9A866), occurrence = Color(0x40A3B4E8), indentGuide = Color(0x1CFFFFFF),
            fold = Color(0x26FFFFFF), error = rgb(0xF0766C), warning = rgb(0xE0B050), information = rgb(0x7CB0E8),
            added = rgb(0x4E8F64), changed = rgb(0x4B7DB5), removed = rgb(0x7D838C),
            changedName = rgb(0x7CB0E8), addedName = rgb(0x6CC894), untrackedName = rgb(0xE0946E),
            bookmark = rgb(0xA3B4E8), breakpoint = rgb(0xE0655B), held = Color(0x664B7DB5), todo = rgb(0x8AB4F0),
        )

        /** [Dark] for a dark theme, else [Light]. */
        fun forTheme(theme: Theme): CodeColors = if (theme.isDark) Dark else Light
    }
}

// The id of the element that holds a document's rows, distinct from any child's index.
private data class DocumentKey(val key: Any)

/**
 * A declaration the IDE knows without a language server ([CodeView.declared]): [here] with its
 * [offset] when it is in the file asking, its [location] to open it, [where] it is in words
 * ("class in KeyboardModel · src/main/Keys.kt") and what it says about itself ([doc], from
 * [dev.kpui.editor.model.QuickDoc]).
 */
class Declared(val here: Boolean, val offset: Int, val location: LspLocation, val where: String, val doc: String)

/**
 * The code text area of the editor: the text of a [Document] with line numbers and
 * highlighting, edited with the keyboard and the mouse (stage E1; touch follows in EM1). Only
 * the lines in view become elements (a [uniformList] with one monospace line per row), so a
 * file of a hundred thousand lines opens, scrolls and takes keystrokes as fast as one of a
 * hundred. Each line is tokenized when it comes into view, by a [Highlighter] that knows the
 * states of the lines before it and forgets only those after an edit.
 *
 * Every command is an operation of [document]; this view maps keys and clicks to them, draws
 * the carets, selections, an input method's composition, the bracket at the caret and its
 * partner, and the matches of [search], and keeps the primary caret in view. Keys it does not
 * know (Ctrl+F, Ctrl+S) go on to the elements around it.
 *
 * ```
 * val code = CodeView()
 * code.rope = Rope.of(text)
 * code.tokenizer = Tokenizer.forFile("Main.kt")
 * ```
 */
class CodeView : View() {
    /** The text being edited, its selections and its history. */
    val document = Document().apply {
        val twins = TwinTags()
        goesWith = { edit -> if (autoClose) twins.of(rope, currentHighlighter(), edit) else null }
    }

    // Follows document.version after each command, which is what renders the view again.
    private var shownVersion by state(0)

    /** The text shown; setting it starts a new history with the caret at the start. */
    var rope: Rope
        get() {
            track()
            return document.rope
        }
        set(value) {
            document.setText(value)
            refresh()
        }

    /** How lines are split into tokens; [PlainTokenizer] colours nothing. */
    var tokenizer: Tokenizer by state(PlainTokenizer)

    /**
     * What [showExcerpts] shows: places of several files, whose line numbers are those of their
     * files. `null` for the text of one file.
     */
    var excerpts: Excerpts? by state(null)
        private set

    /** Opens the file [path] at an offset of its text: the place of the [excerpts] that was asked for. */
    var onOpenPlace: ((path: String, offset: Int) -> Unit)? = null

    /** Shows the places in [shown] in place of the text, as a new document; `null` shows nothing. */
    fun showExcerpts(shown: Excerpts?) {
        document.fixed = null
        excerpts = shown
        tokenizer = shown?.tokenizer ?: PlainTokenizer
        rope = shown?.text ?: Rope.Empty
        documentKey = shown ?: 0
        document.fixed = shown
        if (shown != null) shown.history = document::textsKept
        if (shown != null) document.setCaret(shown.first)
        refresh()
    }

    /** The font size of the code, in logical pixels. */
    var fontSize: Float by state(13f)

    /** Spaces per tab stop. */
    var tabSize: Int by state(4)

    /** One level of indentation as the file shown has it, a tab or some spaces; `null` for [tabSize] spaces. */
    var indentation: String? by state(null)

    /** Whether the lines that begin the blocks around the code in view stay at the top of it; see [StickyLines]. */
    var stickyLines: Boolean by state(false)

    /** Whether keys and the clipboard leave the text alone; carets still move and text can be copied. */
    var readOnly: Boolean by state(false)

    /** What a screen reader calls the code, as the name of the file shown; the editor sets it. */
    var accessibilityName: String by state("Code")

    /** What the find bar looks for; its matches are marked. */
    var search: SearchQuery? by state(null)

    /**
     * Which document is shown. A new key starts at the top, as a newly opened file should; an
     * edit of the same document keeps the key, and with it where the view is scrolled to.
     */
    var documentKey: Any by state(0)

    private var focused by state(false)

    /** Whether keys go to the code. */
    val isFocused: Boolean get() = focused

    /**
     * Whether keys are to go to the code as soon as it shows, set by who asks [focus] for that
     * before. Where something else comes to show in its place, the keys go there.
     */
    internal var awaitsFocus = false

    /**
     * The file as a language server sees it (stage E3): hover asks it what the code under the
     * pointer is, Ctrl+B and Ctrl+click where it is declared. `null` without a server, also as
     * long as the one for the file is not installed or has stopped: what the editor knows by
     * itself is there then.
     */
    var language: LspDocument? = null
        get() = field?.takeIf { it.isServed }

    /**
     * The texts of the other open files, whose names completion proposes when there is no
     * language server (stage EM3), after the names of this file.
     */
    var otherFiles: () -> List<Rope> = { emptyList() }

    /** The problems to mark in the text: a wavy line under each, and the colour of its line number. */
    var diagnostics: List<Diagnostic> by state(emptyList())

    /**
     * The file's text in the last commit: a strip beside the line numbers marks the lines that
     * differ from it, a click on it shows what stood there and rolls it back, and Alt+F3 goes
     * from one to the next. `null` marks nothing.
     */
    var committed: String? by state(null)

    // The changes since committed, found once per text.
    private var changes: List<LineChange> = emptyList()
    private var changesFor: Pair<Rope, String>? = null

    /** The lines that differ from [committed], from the top. */
    fun lineChanges(): List<LineChange> {
        val before = committed
        val text = document.rope
        if (before == null || max(text.length, before.length) > MAX_COMPARED) return emptyList()
        val known = changesFor
        if (known == null || known.first !== text || known.second !== before) {
            changes = lineChanges(before, text.toString())
            changesFor = text to before
        }
        return changes
    }

    /**
     * Whether Git has the file as one that a merge changed on both sides: the lines of each lie
     * on a colour of their own then, and [resolveConflict] keeps one of them, or both. Elsewhere
     * such marks are only text, as in a test's or a guide's sample.
     */
    var inConflict: Boolean by state(false)

    /** Whether it was a rebase that found the conflicts: Git writes my lines after the others' then. */
    var inRebase: Boolean by state(false)

    // The conflicts, found once per text.
    private var conflicts: List<Conflict> = emptyList()
    private var conflictsFor: Rope? = null
    private var conflictsOfRebase = false

    /** The conflicts that are left in the text, from the top; none unless [inConflict]. */
    fun conflicts(): List<Conflict> {
        track()
        val text = document.rope
        if (!inConflict || text.length > MAX_COMPARED) return emptyList()
        if (conflictsFor !== text || conflictsOfRebase != inRebase) {
            conflicts = Conflict.allIn(text.toString(), inRebase)
            conflictsFor = text
            conflictsOfRebase = inRebase
        }
        return conflicts
    }

    /** The text of the file before the two sides of the merge went apart, with plain line breaks, or `null` where it is not known: see [beforeConflict]. */
    var beforeMerge: Rope? by state(null)

    /** Whether what stood in the place of the conflict at the caret is to be seen over the text. */
    var showsBefore: Boolean by state(false)

    // What stood where the conflicts are, once per text.
    private var before: List<BeforeConflict?> = emptyList()
    private var beforeFor: Pair<List<Conflict>, Rope?>? = null

    /** What stood in the place of [conflict], one of [conflicts], before both sides changed it, or `null` where nobody knows. */
    fun beforeConflict(conflict: Conflict): BeforeConflict? {
        val all = conflicts()
        val base = beforeMerge?.takeIf { it.length <= MAX_COMPARED }
        if (beforeFor?.first !== all || beforeFor?.second !== base) {
            before = Conflict.before(document.rope.toString(), all, base)
            beforeFor = all to base
        }
        return before.getOrNull(all.indexOf(conflict))
    }

    /** The file as each side of the merge has it, mine and theirs, with plain line breaks, or `null` where that is not known: see [threeSides]. */
    var mergeSides: Pair<Rope, Rope>? by state(null)

    /** Whether the sides of the merge are to be seen beside each other in the place of the text. */
    var showsSides: Boolean by state(false)

    // How they lie beside each other, once per text.
    private var laid: ThreeSides? = null
    private var laidFor: Triple<List<Conflict>, Rope, Pair<Rope, Rope>>? = null
    private var laidBase: Rope? = null

    /** The two sides of the merge with the text between them, or `null` where Git does not know them or they are too long. */
    fun threeSides(): ThreeSides? {
        val all = conflicts()
        val text = document.rope
        val sides = mergeSides?.takeIf { maxOf(it.first.length, it.second.length, text.length) <= MAX_COMPARED }
        if (!inConflict || sides == null) return null
        val known = laidFor
        if (known == null || known.first !== all || known.second !== text || known.third !== sides || laidBase !== beforeMerge) {
            laid = ThreeSides.of(text.toString(), all, all.map { beforeConflict(it) }, sides.first, sides.second)
            laidFor = Triple(all, text, sides)
            laidBase = beforeMerge
        }
        return laid
    }

    /** The conflict that the caret is in, or `null`. */
    fun conflictAtCaret(): Conflict? {
        val all = conflicts()
        if (all.isEmpty()) return null
        val line = document.rope.lineOf(document.primary.head)
        return all.firstOrNull { line >= it.fromLine && line < it.toLine }
    }

    /** Puts the caret into the next conflict, or into the one before, going round at the ends. */
    fun goToConflict(forward: Boolean = true) {
        val all = conflicts()
        if (all.isEmpty()) return
        val line = document.rope.lineOf(document.primary.head)
        val target = if (forward) all.firstOrNull { it.fromLine > line } ?: all.first()
        else all.lastOrNull { it.toLine <= line } ?: all.last()
        goTo(target)
    }

    /** Puts the caret into [conflict], one of [conflicts]. */
    internal fun goTo(conflict: Conflict) {
        document.setCaret(document.rope.lineStart(conflict.fromLine))
        refresh(reveal = true)
    }

    /** Leaves of the conflict at the caret what [side] says, as one step to undo, and goes to the next one. */
    fun resolveConflict(side: ConflictSide) {
        val conflict = conflictAtCaret() ?: return
        if (readOnly) return
        document.replaceRanges(listOf(conflict.start until conflict.end), listOf(conflict.keep(side)))
        val rest = conflicts()
        val next = rest.firstOrNull { it.start >= conflict.start } ?: rest.firstOrNull()
        if (next != null) return goTo(next)
        document.setCaret(conflict.start)
        refresh(reveal = true)
    }

    /**
     * Who wrote the lines, in a column before their numbers: the day and the author of the commit
     * that has the line as it is, and more of it under the pointer. `null` shows no column.
     */
    var authors: LineAuthors? by state(null)

    /** Called with a click on the author of a line. */
    var onAuthor: ((GitCommit) -> Unit)? = null

    // The commit of each line, found once per text.
    private var authorsNow: List<GitCommit?> = emptyList()
    private var authorsFor: Pair<Rope, LineAuthors>? = null

    /** The commit that wrote each line, `null` for one that changed since; empty without [authors]. */
    fun lineAuthors(): List<GitCommit?> {
        val all = authors
        val text = document.rope
        if (all == null || max(text.length, all.base.length) > MAX_COMPARED) return emptyList()
        val known = authorsFor
        if (known == null || known.first !== text || known.second !== all) {
            val changes = if (all.base == committed) lineChanges() else lineChanges(all.base, text.toString())
            authorsNow = all.of(changes, text.lineCount)
            authorsFor = text to all
        }
        return authorsNow
    }

    // The card that shows what stood where the lines changed: on the row it hangs from.
    private class ChangeCard(val at: Spot, val change: LineChange)

    private var changeCard: ChangeCard? by state(null)

    /** The language server's colouring, laid over the tokenizer's where it says more. */
    var semanticTokens: SemanticTokens by state(SemanticTokens.Empty)

    /** What the language server adds between the characters for the reader; see [InlayHints]. */
    var inlayHints: InlayHints by state(InlayHints.Empty)

    /**
     * Shows the usages Alt+F7 found, as the IDE does in a tool window. Without a handler the
     * usages in this file are selected, each with a caret of its own.
     */
    var onUsages: ((name: String, usages: List<LspLocation>) -> Unit)? = null

    /** Shows what is around a function or a type, for [showCallHierarchy] and [showTypeHierarchy]; [ask] gives each further step. */
    var onHierarchy: ((item: HierarchyItem, side: HierarchySide, ask: suspend (HierarchyItem, HierarchySide) -> List<Call>) -> Unit)? = null

    /** Shows the implementations Ctrl+Alt+B found, where there is more than one to go to. */
    var onImplementations: ((name: String, found: List<LspLocation>) -> Unit)? = null

    /**
     * Starts what a line has to run ([RunPlaces]): with a handler, an arrow takes the place of
     * the line's number at a `main` function, a test and a class of tests.
     */
    var onRun: ((RunPlace) -> Unit)? by state(null)

    /** As [onRun], but the program stops at the breakpoints; `null` where nobody can debug it. */
    var onDebug: ((RunPlace) -> Unit)? by state(null)

    /** Has the file's lines take breakpoints: a click on a number sets or removes one. */
    var takesBreakpoints: Boolean by state(false)

    /** Called when the file has other breakpoints than before. */
    var onBreakpoints: (() -> Unit)? = null

    /** The breakpoints that a running program has found the code of; the others show hollow. `null` while none runs. */
    var boundBreakpoints: Set<Int>? by state(null)

    /** The line at which a debugged program is held in this file, and what the variables in each line are. */
    class Held(val line: Int, val values: Map<Int, String> = emptyMap())

    /** See [Held]; `null` while no program is held here. */
    var held: Held? by state(null)

    /** What a variable, or `a.b` of one, is in the program that is held, for the card under the pointer. */
    var valueOf: suspend (path: String) -> String? = { null }

    /** Asks when a program stops at a line; `null` where nobody can. */
    var onEditBreakpoint: ((line: Int) -> Unit)? = null

    /** Sets a breakpoint at [line], or at the next that has code, or takes the one there away. */
    fun toggleBreakpoint(line: Int) {
        if (!takesBreakpoints) return
        val doc = document
        val at = if (line in doc.breakpoints) line else Breakpoints.lineFor(fileName, doc.rope, currentHighlighter(), line) ?: return say("No code here to stop at")
        doc.toggleBreakpoint(at)
        refresh()
        onBreakpoints?.invoke()
    }

    /** Asks through [onEditBreakpoint] when a program stops at [line], or at the next that has code. */
    fun editBreakpoint(line: Int) {
        val ask = onEditBreakpoint?.takeIf { takesBreakpoints } ?: return
        val doc = document
        ask(if (line in doc.breakpoints) line else Breakpoints.lineFor(fileName, doc.rope, currentHighlighter(), line) ?: return say("No code here to stop at"))
    }

    /** What the file is called: the language of what [onRun] starts comes from it. */
    var fileName: String by state("")

    // The file as locations name it.
    private val fileUri: String? get() = language?.uri ?: projectTypes?.uriOf(filePath)

    /** How the tests of the file ended the last time they ran, by [testKey]; the arrows beside them say it. */
    var testStates: Map<String, TestState> by state(emptyMap())

    // A class is as good as the worst of its tests, those of the classes in it as well.
    private fun stateOf(place: RunPlace): TestState? {
        val key = testKey(place)
        if (place.kind != RunKind.TestClass) return testStates[key]
        val inside = testStates.filterKeys { it.startsWith("$key.") || it.startsWith("$key$") }.values
        return if (TestState.Failed in inside) TestState.Failed else if (TestState.Passed in inside) TestState.Passed else null
    }

    // What each line drawn so far has to run, as long as the text stays the same.
    private val runPlaces = HashMap<Int, RunPlace?>()
    private var runPlacesFor: Rope? = null

    private fun runPlaceAt(line: Int, lines: Highlighter): RunPlace? {
        val rope = document.rope
        if (runPlacesFor !== rope) {
            runPlaces.clear()
            runPlacesFor = rope
        }
        if (line !in runPlaces) runPlaces[line] = RunPlaces.at(fileName, rope, lines, line)
        return runPlaces[line]
    }

    /** What to run with the caret where it is: the test or the class of tests around it, else the file's program. */
    fun runPlaceAtCaret(): RunPlace? =
        RunPlaces.around(fileName, document.rope, currentHighlighter(), document.rope.lineOf(document.primary.head))

    /** Says [text] in a card at the caret, until typing goes on. */
    fun say(text: String) = note(text, document.primary.head)

    /** Called after each change of the text, typed or not: a file that saves itself waits from here. */
    var onTextChanged: (() -> Unit)? = null

    /**
     * Makes the edits of a rename or a code action, which may reach into other files; returns
     * `null` once all are made, else what there is to say of the others, which goes on from a
     * sentence without its full stop and may be empty. Without a handler only the edits of this
     * file are made.
     */
    var onWorkspaceEdit: (suspend (WorkspaceEdit) -> String?)? = null

    /**
     * Opens a declaration found in another file; returns whether it could. The IDE opens the
     * file in a tab; without a handler, or when it returns false, a note says where it is.
     */
    var onNavigate: ((LspLocation) -> Boolean)? = null

    /**
     * The declarations named [name] that are known without a language server, as the IDE reads
     * them from the project's files ([dev.kpui.editor.model.ProjectSymbols]); the ones of this
     * file first. Where no server runs for the file, Ctrl+B and Ctrl+click go to the first
     * one, and Ctrl+Q and the pointer show what it says about itself. Without it they do
     * nothing there.
     */
    var declared: (suspend (name: String) -> List<Declared>)? = null

    /**
     * What the project's types extend, for the hierarchy of types and going to what implements one
     * where no server knows it; [filePath] says which language is asked about.
     */
    var projectTypes: ProjectTypes? = null

    /**
     * Where the word [name] is written in the project's files: what Alt+F7 lists where no
     * language server runs, which would know which of them mean the same thing.
     */
    var written: (suspend (name: String) -> List<LspLocation>)? = null

    /**
     * The names of the project's other files that call [function][RenameLocal.says] and say its parameter by name,
     * `boil(size = 3)`: what a rename without a language server would leave behind.
     */
    var saying: (suspend (function: String, parameter: String) -> List<String>)? = null

    // Where a popup hangs: at the row of the text it belongs to, [x] from the left of the code
    // area before any scrolling. A place in the document, not on screen: the popup follows
    // the text when it scrolls, moves down with its row when an import arrives above, and has
    // the whole row to stay clear of when it must go to the other side of it.
    private class Spot(val x: Float, var row: Int)

    // The card over the code with the problems and the server's hover text at a place, or a note.
    private class HoverCard(val at: Spot, val diagnostics: List<Diagnostic>, val text: String?, val value: String? = null)

    private var hoverCard: HoverCard? by state(null)

    // The completion list at the caret: everything the server proposed for the name starting
    // at [start], those that match what was typed since ([shown]), the one Enter takes, the
    // first of the rows in view ([top]) and the list's [width], which only grows while it is
    // open for the name, so that it does not jump about as it is filtered.
    private class Completion(
        val at: Spot,
        val start: Int,
        val all: List<CompletionItem>,
        val incomplete: Boolean,
        val shown: List<CompletionItem>,
        val selected: Int,
        val top: Int,
        val width: Float,
    ) {
        // The same list with [index] selected, its rows scrolled only as far as that needs.
        fun select(index: Int): Completion {
            val first = when {
                index < top -> index
                index >= top + MAX_COMPLETION_ROWS -> index - MAX_COMPLETION_ROWS + 1
                else -> top
            }
            return Completion(at, start, all, incomplete, shown, index, first, width)
        }

        // The same list for a name that now starts [delta] characters further on: an import came above it.
        fun movedBy(delta: Int) = Completion(at, start + delta, all, incomplete, shown, selected, top, width)
    }

    private var completion: Completion? by state(null)
    private var completionJob: Job? = null

    // Whether the list was asked for (Ctrl+Space) or moved in with the arrows: then Tab takes
    // its proposal even while a template is filled in.
    private var listChosen = false

    // The start of a name the server's list was incomplete for and matched nothing typed
    // since: it is asked again as the name goes on, as the protocol wants, until it does.
    private var askAgainAt = -1

    // The rename field: the name's range and where it was asked for; without a language server what it stands for in this
    // file is known already ([local]).
    private class Renaming(val at: Spot, val offset: Int, val range: IntRange, val old: String, val local: LocalRename? = null)

    private var renaming: Renaming? by state(null)

    // The code actions Alt+Enter listed: where, which, and the one Enter takes.
    // [local] runs an action of the editor's own (an import), not the server's.
    private class Actions(val at: Spot, val items: List<CodeAction>, val selected: Int, val local: Map<CodeAction, () -> Unit> = emptyMap())

    private var actions: Actions? by state(null)

    /**
     * The classes of the project, for what Generate needs from other files: the constructor
     * of a base class, the entities of a DbContext. The IDE reads them; without it only this
     * file's are known.
     */
    var projectClasses: suspend () -> List<CsClass> = {
        if (importLanguage == ImportLanguage.Java) JavaCode.classes(document.rope) else CSharpCode.classes(document.rope)
    }

    /** The path of the file shown (its name where it has none), which says its language for imports and where a header is from it. */
    var filePath: String = ""

    /**
     * What the project offers for imports: the names its files declare and the namespaces
     * every C# file has. The IDE reads them; without it only this file's names and the
     * standard libraries' are known.
     */
    var projectImports: suspend () -> ProjectImports = { ProjectImports(ImportSymbols.scan(filePath, document.rope)) }

    /**
     * Whether a name typed that only one import brings gets it at once, as IntelliJ's "Add
     * unambiguous imports on the fly" does: classes in Kotlin, Java and C#, C#'s extension methods,
     * and the headers of C and C++.
     */
    var autoImport: Boolean = true

    // What Generate asks: its menu over the code (one row, [checks] null), or in a dialog the
    // members of [owner] to generate with (a box each). [done] gets the row, or the rows ticked,
    // and [preview] the code that these make.
    private class Picker(
        val at: Spot,
        val title: String,
        val rows: List<String>,
        val checks: List<Boolean>?,
        val selected: Int,
        val owner: String = "",
        val preview: ((List<Int>) -> String?)? = null,
        val done: (List<Int>) -> Unit,
    ) {
        val ticked: List<Int> get() = checks?.let { c -> c.indices.filter { c[it] } } ?: listOf(selected)

        // Made once for what is ticked: it reads the whole file again.
        val code: String? by lazy { preview?.invoke(ticked) }

        fun select(index: Int) = with(selected = index)
        fun toggle(index: Int) = with(checks = checks?.mapIndexed { i, c -> if (i == index) !c else c })
        fun all(on: Boolean) = with(checks = checks?.map { on })
        private fun with(checks: List<Boolean>? = this.checks, selected: Int = this.selected) =
            Picker(at, title, rows, checks, selected, owner, preview, done)
    }

    private var picker: Picker? by state(null)

    // Where the menu of the right mouse button is open, and where that button was pressed last.
    private var menuAt: Point? by state(null)
    private var rightPress: Point? = null

    // A live template being filled in: its stops left to visit, where the caret ends, and the
    // length of the text when the caret came to the current stop, so that what is typed in it
    // moves the stops after it. Before the first of them, the caret can stand in several places
    // at once, [linked], in the order of the text: a name that is typed at all of them.
    private class Snippet(val stops: MutableList<IntRange>, var index: Int, var end: Int, var length: Int, var linked: List<IntRange> = emptyList()) {
        /** Where what is being typed in begins. */
        val start: Int get() = if (linked.isEmpty()) stops[index].first else linked[0].first

        /** Follows text of [count] characters that was written before all of it. */
        fun moveBy(count: Int) {
            for (i in stops.indices) stops[i] = (stops[i].first + count)..(stops[i].last + count)
            linked = linked.map { (it.first + count)..(it.last + count) }
            end += count
            length += count
        }
    }

    private var snippet: Snippet? = null
    // Parameter info over the call the caret is in: the server's signatures, and the row it
    // opened on, where it stays while the caret moves along the call.
    private class ParameterInfo(val at: Spot, val row: Int, val help: SignatureHelp)

    private var parameterInfo: ParameterInfo? by state(null)
    private var parameterJob: Job? = null
    private var actionsJob: Job? = null
    private var newName by state("")
    private var hoverJob: Job? = null
    private var hoverRange: IntRange? = null
    private var pointerInCard = false

    /**
     * Called when the code takes the focus, by a click or a key: the IDE makes the editor group
     * it is in the active one. A press inside the code does not reach the elements around it.
     */
    var onFocus: (() -> Unit)? = null

    /**
     * Gives the code the focus from outside: `focus.focus()` after a jump from a tool window,
     * as IntelliJ puts the caret into the editor when a match is opened with Enter.
     */
    val focus = FocusHandle()

    // Reads the version, so that what reads the text renders again when it changes.
    private fun track(): Int = shownVersion

    private var highlighter = Highlighter(Rope.Empty, PlainTokenizer)
    private var highlighterFor: Tokenizer = PlainTokenizer

    // Counts the times the colours were asked for anew, so that the view is rendered for it.
    private var colouredAnew by state(0)

    /** Reads the colours of the whole text anew though the [tokenizer] is the same: what it goes by has changed. */
    fun colourAnew() {
        if (highlighterFor === tokenizer) highlighter = Highlighter(document.rope, tokenizer)
        colouredAnew++
    }
    internal val scroll = ScrollHandle()

    // What the last paint and event saw, for keeping the caret in view and placing the input
    // method's window: the list's place and size, the gutter's width, the primary caret's x.
    private var viewportX = 0f
    private var viewportY = 0f
    private var viewportWidth = 0f
    private var viewportHeight = 0f
    private var gutterWidth = 0f

    // How wide the code was painted, and with which document and font size it was rendered last.
    private var listWidth = 0f
    private var listHeight = 0f
    private var renderedKey: Any? = null
    private var renderedSize = 0f
    private var primaryCaretX = 0f

    // How a drag selects: by characters, words or lines, from the range it started on.
    private var dragUnit = 0
    private var dragStart = 0
    private var dragEnd = 0
    private var dragging = false

    // The row and the column at which a drag with Alt began, or -1 for one that selects text.
    private var columnsRow = -1
    private var columnsFrom = 0
    private var columnsMoved = false

    // The matches of [search] in the text they were found in.
    private var matchesFor: Pair<Rope, SearchQuery>? = null
    private var matches: List<IntRange> = emptyList()

    // Touch editing (EM1). A finger that placed the caret or selected gives it handles, and a
    // long press, a double tap or a tap on the caret the toolbar; a mouse or a key ends that.
    private var touchHandles by state(false)
    private var toolbarOpen by state(false)

    // Whether the last press in the code was a finger's: the extra keys show then.
    private var touchedLast by state(false)

    // The word a long press selected, which the finger then extends by words; where it was.
    private var wordStart = -1
    private var wordEnd = -1
    private var longPressX = 0f
    private var longPressY = 0f
    private var wordDragMoved = false

    // The handle a finger drags, the selection's end that stays, and how far the finger is from
    // the caret it moves, so that the caret does not jump under the finger.
    private var draggedHandle = NO_HANDLE
    private var dragAnchor = 0
    private var grabDX = 0f
    private var grabDY = 0f

    // Where the code area was painted last, in window coordinates, for dragging handles.
    private var areaX = 0f
    private var areaY = 0f

    // The next text typed is the key a latched Ctrl took already (see onKey).
    private var swallowText: String? = null

    // Composing the letter a latched Ctrl takes: what the input method composes is not text.
    private var swallowComposition = false

    /**
     * Whether Ctrl is latched, as the extra keys' Ctrl button latches it: the next key, letter
     * typed or extra key comes with Ctrl, and the latch lets go.
     */
    var controlLatched: Boolean by state(false)

    /**
     * Whether a row of extra keys should show under the code: it has the focus, takes text, and
     * a finger touched it last, so that a soft keyboard is likely up.
     */
    val wantsExtraKeys: Boolean get() = focused && touchedLast && !readOnly

    /** Whether a finger's selection handles show; for tests. */
    val showsTouchHandles: Boolean get() = touchHandles && focused

    /** Whether the toolbar over a finger's selection shows; for tests. */
    val showsTouchToolbar: Boolean get() = toolbarOpen && touchHandles && focused

    /**
     * Presses [key] in the code, a [Keys] name or a letter, with Ctrl when it is latched, as the
     * extra keys do; keys the code does not take go on to the elements around it.
     */
    fun pressKey(key: String) {
        val window = lastWindow ?: return
        val control = controlLatched
        if (control) controlLatched = false
        window.keyDown(key, Modifiers(control = control))
        window.keyUp(key, Modifiers(control = control))
    }

    /** Types [text] at every caret, as the extra keys' symbols do; with Ctrl latched, a letter is a shortcut. */
    fun typeText(text: String) {
        if (readOnly) return
        if (controlLatched && text.length == 1) {
            pressKey(text.lowercase())
            return
        }
        endTouchToolbar()
        document.type(text)
        refresh(reveal = true)
        afterTyping(text)
    }

    /** Takes back the last step, as Ctrl+Z does. */
    fun undo() {
        if (readOnly) return
        closeCompletion()
        document.undo()
        refresh(reveal = true)
    }

    /** Makes the step taken back again, as Ctrl+Shift+Z does. */
    fun redo() {
        if (readOnly) return
        closeCompletion()
        document.redo()
        refresh(reveal = true)
    }

    /**
     * Runs one of IntelliJ's line and selection commands on the document (Ctrl+D, Ctrl+Y,
     * Ctrl+/, Alt+Shift+Up, ...), as its key and the command palette do; nothing happens in a
     * read-only view or for a comment the language does not have.
     */
    fun edit(command: EditCommand) {
        if (readOnly && !command.readsOnly) return
        closeCompletion()
        val doc = document
        if (excerpts != null && command in WHOLE_FILE) return note("This needs the whole file, which ${DECLARATION_KEYS} opens", doc.primary.head)
        when (command) {
            EditCommand.Duplicate -> doc.duplicate()
            EditCommand.DeleteLines -> doc.deleteLines()
            EditCommand.MoveLinesUp -> doc.moveLines(up = true)
            EditCommand.MoveLinesDown -> doc.moveLines(up = false)
            EditCommand.JoinLines -> doc.joinLines()
            EditCommand.ToggleCase -> doc.toggleCase()
            EditCommand.LineComment -> {
                val lang = languageAtCaret()
                val prefix = lang.lineComment
                val (open, close) = lang.blockComment ?: (null to null)
                if (prefix != null) doc.toggleLineComment(prefix)
                else doc.toggleLineComment(open ?: return, close ?: return)
            }
            EditCommand.Generate -> showGenerate()
            EditCommand.SurroundWith -> showSurroundWith()
            EditCommand.Unwrap -> showUnwrap()
            EditCommand.ExtractVariable -> extractVariable()
            EditCommand.ExtractMethod -> extractMethod()
            EditCommand.InlineVariable -> inlineVariable()
            EditCommand.OptimizeImports -> optimizeImports()
            EditCommand.BlockComment -> {
                val (open, close) = languageAtCaret().blockComment ?: return
                doc.toggleBlockComment(open, close)
            }
            EditCommand.ExtendSelection -> extendSelection()
            EditCommand.ShrinkSelection -> shrinkSelection()
            EditCommand.Fold -> foldAtCaret()
            EditCommand.Unfold -> unfoldAtCaret()
            EditCommand.SoftWrap -> softWrap = !softWrap
            EditCommand.FoldAll -> doc.fold(Blocks.all(doc.rope, currentHighlighter()))
            EditCommand.UnfoldAll -> doc.unfoldAll()
            EditCommand.Reformat -> reformat()
            EditCommand.ShowActions -> showActions()
            EditCommand.StartNewLine -> doc.startNewLine(languageAtCaret())
            EditCommand.StartNewLineAbove -> doc.startNewLineAbove()
            EditCommand.SplitLine -> doc.splitLine()
            EditCommand.NextProblem -> goToProblem(forward = true)
            EditCommand.PreviousProblem -> goToProblem(forward = false)
            EditCommand.ParameterInfo -> showParameterInfo()
            EditCommand.NextChange -> goToChange(forward = true)
            EditCommand.PreviousChange -> goToChange(forward = false)
            EditCommand.RollbackLines -> rollbackLines()
            EditCommand.ToggleBookmark -> doc.toggleBookmark(doc.rope.lineOf(doc.primary.head))
            EditCommand.ToggleBreakpoint -> return toggleBreakpoint(doc.rope.lineOf(doc.primary.head))
            EditCommand.EditBreakpoint -> return editBreakpoint(doc.rope.lineOf(doc.primary.head))
        }
        refresh(reveal = true)
    }

    // The highlighter of the text as it is now, for what reads tokens outside render.
    private fun currentHighlighter(): Highlighter {
        val doc = document
        if (highlighterFor !== tokenizer) {
            highlighter = Highlighter(doc.rope, tokenizer)
            highlighterFor = tokenizer
        } else if (highlighter.rope !== doc.rope) {
            highlighter.rope = doc.rope
        }
        return highlighter
    }

    // The language at the caret, which in a page's script is not the file's.
    private fun languageAtCaret(): Tokenizer = currentHighlighter().languageAt(document.rope.lineOf(document.primary.head))

    // Ctrl+Alt+L: the language server's formatting where it has some, else Reformat's
    // indentation; the lines of the selection only, if there is one.
    private fun reformat() {
        val doc = document
        val rope = doc.rope
        val sel = doc.primary
        val whole = sel.isEmpty || doc.selections.size > 1
        val fromLine = if (whole) 0 else rope.lineOf(sel.start)
        // A selection that ends at the start of a line ends with the line before.
        val toLine = when {
            whole -> rope.lineCount - 1
            sel.end > sel.start && sel.end == rope.lineStart(rope.lineOf(sel.end)) -> rope.lineOf(sel.end) - 1
            else -> rope.lineOf(sel.end)
        }
        val lsp = language?.takeIf { it.isReady }
        val caps = lsp?.capabilities
        if (lsp == null || caps == null || !(if (whole) caps.formatting else caps.rangeFormatting)) {
            reformatHere(fromLine, toLine)
            return
        }
        val before = rope
        val step = if (doc.indentUnit == "\t") tabSize else doc.indentUnit.length
        launch {
            val edits = try {
                if (whole) lsp.format(step, doc.indentUnit != "\t")
                else lsp.format(step, doc.indentUnit != "\t", rope.lineStart(fromLine), rope.lineEnd(toLine))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                null
            }
            // Typed on meanwhile: the edits are for a text that is gone.
            if (doc.rope !== before) return@launch
            if (edits == null) reformatHere(fromLine, toLine) else doc.applyEdits(edits)
            refresh()
        }
    }

    private fun reformatHere(fromLine: Int, toLine: Int) {
        val doc = document
        if (!tokenizer.isIndentedByBrackets) {
            // Its indentation means something, or nobody here knows what it should be.
            return note("Reformatting this file needs a language server", doc.primary.head)
        }
        val (ranges, texts) = Reformat.edits(doc.rope, currentHighlighter(), doc.indentUnit, fromLine, toLine)
        if (ranges.isNotEmpty()) doc.replaceRanges(ranges, texts)
    }

    // Ctrl+Minus: the block at the caret folds; again, the one around it.
    private fun foldAtCaret() {
        val doc = document
        doc.fold(Blocks.around(doc.rope, currentHighlighter(), doc.primary.head, doc.folds) ?: return)
    }

    // Ctrl+Plus: the fold at the caret opens, else the one whose block the caret is in.
    private fun unfoldAtCaret() {
        val doc = document
        if (doc.unfoldAt(doc.primary.head)) return
        val region = Blocks.around(doc.rope, currentHighlighter(), doc.primary.head) ?: return
        for (f in doc.folds) if (f.start >= region.start && f.end <= region.end) doc.unfold(f)
    }

    // The gutter's arrow of [line]: folds the block that starts there, or opens the folds of its row.
    private fun toggleFold(line: Int) {
        val doc = document
        val row = doc.rowOf(doc.rope.lineStart(line))
        val segments = doc.foldedSegments(line)
        if (segments != null && doc.lineAtRow(row) == line) {
            doc.unfoldAt(segments[1])
        } else {
            doc.fold(Blocks.at(doc.rope, currentHighlighter(), line) ?: return)
        }
        refresh()
    }

    // What Ctrl+W selected step by step, for Ctrl+Shift+W to go back through, and the version
    // of the document it belongs to: any other change of the selections ends it.
    private val grown = ArrayList<Pair<List<dev.kpui.editor.model.Selection>, Int>>()
    private var grownVersion = -1

    private fun extendSelection() {
        val doc = document
        if (grownVersion != doc.version) grown.clear()
        val lines = if (highlighterFor === tokenizer && highlighter.rope === doc.rope) highlighter else null
        val before = doc.selections
        val after = before.map { sel ->
            val range = ExtendSelection.grow(doc.rope, sel.start, sel.end, lines) ?: return@map sel
            dev.kpui.editor.model.Selection(range.first, range.second)
        }
        if (after == before) return
        grown.add(before to doc.primaryIndex)
        doc.setSelections(after, doc.primaryIndex)
        grownVersion = doc.version
    }

    private fun shrinkSelection() {
        val doc = document
        if (grownVersion != doc.version || grown.isEmpty()) return
        val (back, primary) = grown.removeAt(grown.size - 1)
        doc.setSelections(back, primary)
        grownVersion = doc.version
    }

    init {
        document.onTextChange = { rope, fromLine ->
            highlighter.edited(rope, fromLine)
            changeCard = null
            onTextChanged?.invoke()
        }
    }

    /** The height of a line, from the font size; rows are this tall. */
    val lineHeight: Float get() = ceil(fontSize * LINE_SPACING)

    /** The matches of [search] in the current text, found once per text and query. */
    fun searchMatches(): List<IntRange> {
        val query = search ?: return emptyList()
        val text = document.rope
        val cached = matchesFor
        if (cached == null || cached.first !== text || cached.second != query) {
            matches = Search.findAll(text, query)
            matchesFor = text to query
        }
        return matches
    }

    /**
     * Shows what [document] became after a command run from outside the view (the find bar,
     * a test), and keeps the primary caret in sight.
     */
    fun refresh(reveal: Boolean = false) {
        if (reveal) revealPrimary(null)
        shownVersion = document.version
    }

    override fun render(): Element {
        val doc = document
        track()
        val text = doc.rope
        colouredAnew
        if (highlighterFor !== tokenizer) {
            highlighter = Highlighter(text, tokenizer)
            highlighterFor = tokenizer
        } else if (highlighter.rope !== text) {
            highlighter.rope = text
        }
        doc.tabSize = tabSize
        doc.wrapWidth = wrapColumns
        doc.indentUnit = indentation ?: " ".repeat(tabSize)
        val lines = highlighter
        val colors = CodeColors.forTheme(theme)
        val size = fontSize
        val rowHeight = lineHeight
        val tab = tabSize
        val hasFocus = focused
        val key = documentKey
        // Wide enough for the largest number, plus room on both sides; a digit of a monospace
        // font is about 0.6 em wide.
        val places = excerpts
        val digits = (if (places == null) text.lineCount else places.lastSourceLine() + 1).toString().length
        val numbers = ceil(digits * size * DIGIT_WIDTH) + GUTTER_PADDING + NUMBER_GAP
        val authors = lineAuthors()
        val authorsWidth = if (authors.isEmpty()) 0f else ceil(authorsLength(authors) * size * AUTHOR_SIZE * DIGIT_WIDTH) + GUTTER_PADDING
        val rowWidth = widthOfRows(key, size)
        gutterWidth = authorsWidth + numbers + FOLD_WIDTH
        val tokens = Tokens()
        val pieces = StringBuilder()
        val selections = doc.selections
        val primary = doc.primary
        val composition = doc.compositionRanges
        val bracket = if (hasFocus && primary.isEmpty) Brackets.match(text, primary.head, lines, limit = BRACKET_SCAN) else null
        val found = searchMatches()
        val primaryLine = text.lineOf(primary.head)
        val primaryRow = doc.rowOf(primary.head)
        val primaryAuthor = authors.getOrNull(primaryLine)?.id
        // Whether rows are something else than lines: folded or broken.
        val folded = !doc.rowsAreLines
        val lineOfPrimaryRow = doc.lineAtRow(primaryRow)
        val more = Tokens()
        // The name at a lone caret: IntelliJ marks where else it appears, so a reader sees at
        // a glance where a variable is used.
        val named = if (hasFocus && primary.isEmpty && selections.size == 1) nameAt(text, lines, primary.head, primaryLine) else null
        val indentStep = if (doc.indentUnit == "\t") tab else max(1, doc.indentUnit.length)
        val problems = diagnosticLines()
        val card = hoverCard
        val proposals = completion
        val rename = renaming
        val actionList = actions
        val picking = picker
        val parameters = parameterInfo
        val semantic = semanticTokens
        val hinted = inlayHints
        val overlaid = Tokens()
        val changed = lineChanges()
        val bookmarks = doc.bookmarks
        val stopping = takesBreakpoints
        val breakpoints = if (stopping) doc.breakpoints else emptyList()
        val bound = boundBreakpoints
        val heldAt = held
        val open = conflicts()
        val here = conflictAtCaret()
        val runs = onRun
        val shownChange = changeCard
        findBlocks(text)
        val above = if (blocks.count == 0) emptyList() else stuck

        val box = Div()
        box.apply {
            col(); flex1(); minW(0.px)
            bg(theme.palette.window)
            fontFamily(MONOSPACE); textSize(size.px); textColor(colors.text)
            // The list keeps where it is scrolled to in its element state, which is keyed by the
            // chain of ids: under another document key it is a list that starts at the top.
            // The key is wrapped: a bare number is also what kpui calls the n-th child without
            // an id, so document 1 was the hover card beside it, and a card that closed took
            // the focus with it (FEEDBACK.md 67).
            val document = div { id(DocumentKey(key)); col(); flex1(); minW(0.px) }
            // Long lines scroll sideways; `itemsStart` makes each row as wide as its text, which
            // is what gives the list something to scroll (FEEDBACK.md 3 and 4).
            document.uniformList(count = doc.rowCount, itemHeight = rowHeight.px, block = { codeArea(this) }) { row ->
                // At least as wide as the list, so that the current line's colour spans it.
                row(); itemsCenter(); h(rowHeight.px); minW(full)
                // A row is a line, or with folds a line followed by the ends of its folds.
                val line = if (folded) doc.lineAtRow(row) else row
                val segments = if (folded) doc.rowSegments(row) else null
                // A long line goes on in rows that have no number and nothing else beside them.
                val begins = !folded || doc.beginsLine(row)
                val goesOn = folded && doc.goesOn(row)
                val standsIn = if (folded) doc.rowIndent(row) else 0
                val content = lines.tokens(line, tokens)
                val coloured = if (semantic.count == 0) tokens else overlaid.also { semantic.overlay(line, tokens, it) }
                val lineStart = text.lineStart(line)
                val lineEnd = lineStart + content.length
                val lineProblems = if (problems.isEmpty()) null else problems[line]?.let { lineProblems(it, lineStart, content.length) }
                val rowStart = if (segments == null) lineStart else segments[0]
                val uses = if (named == null) null else usesIn(content, tokens, named)
                val indent = indentColumns(text, line, content, tab)
                val rowEnd = if (segments == null) lineEnd else segments[segments.size - 1]
                val marks = LineMarks.collect(
                    rowStart, rowEnd, content, tab, selections, primary, composition, bracket, found, lineProblems,
                    uses = uses, guides = guideColumns(if (begins) indent else min(indent, standsIn), indentStep),
                    columns = if (segments == null) null else { offset -> doc.rowColumn(row, offset) }, placeholders = placeholderColumns(row, segments),
                    textStart = lineStart, goesOn = goesOn,
                )
                // The caret's line stays in its side's colour: whose it is matters more there.
                val fight = if (open.isEmpty()) null else open.firstOrNull { line >= it.fromLine && line < it.toLine }
                val isLabel = places != null && places.isLabel(line)
                val behind = when {
                    isLabel -> if (places.namesFile(line)) theme.palette.surface else null
                    heldAt != null && line == heldAt.line -> colors.held
                    fight != null -> conflictColor(fight, line, fight === here, colors)
                    // All of a line, in however many rows.
                    hasFocus && (marks.carets.isNotEmpty() || (goesOn || !begins) && selections.any { it.head in lineStart..lineEnd }) -> colors.currentLine
                    else -> null
                }
                if (behind != null) {
                    // A short row ends at the list's width, which is too soon once it is scrolled.
                    val colour = Pinned()
                    colour.absolute(); colour.inset(0.px); colour.bg(behind)
                    add(colour)
                }
                // The gutter lies over the code that scrolls under it, so it comes after it and is opaque.
                val gutter = Pinned()
                gutter.id("gutter")
                gutter.absolute(); gutter.left(0.px); gutter.top(0.px); gutter.bottom(0.px); gutter.w(gutterWidth.px)
                gutter.row(); gutter.itemsCenter()
                gutter.bg(if (behind == null) theme.palette.window else theme.palette.window.mix(behind.withAlpha(1f), behind.alpha / 255f))
                if (authorsWidth > 0f) if (!begins) gutter.div { w(authorsWidth.px); shrink0() } else authorOf(gutter, authors.getOrNull(line), line, primaryAuthor, authorsWidth, colors)
                // The worst problem of the line colours its number, as the gutter's marker.
                val worst = if (lineProblems == null) -1 else worstSeverity(lineProblems)
                val place = if (runs == null || !begins) null else runPlaceAt(line, lines)
                // What a fold hides stops all the same: the dot is at the row that hides it.
                val last = if (folded) doc.lastLineAtRow(row) else line
                val isPrimary = hasFocus && line == lineOfPrimaryRow
                val stop = if (breakpoints.isEmpty() || !begins) -1 else breakpoints.firstOrNull { it in line..last } ?: -1
                if (place != null) runMarker(gutter, place, numbers, colors) else if (stopping && begins) stopMarker(gutter, line, stop, bound, numbers, worst, isPrimary, colors) else gutter.text(if (!begins || isLabel) "" else "${(places?.sourceLine(line) ?: line) + 1}") {
                    w(numbers.px); shrink0(); pr(NUMBER_GAP.px); textEnd()
                    color(
                        when {
                            worst >= 0 -> colors.of(SEVERITIES[worst])
                            isPrimary -> colors.text
                            else -> colors.gutter
                        },
                    )
                    if (worst == Severity.Error.ordinal) semibold()
                }
                // Where the arrow is, there is room for the dot left of it.
                if (place != null && stop >= 0) gutter.add(breakpointDot(bound == null || stop in bound, stop in doc.breakpointConditions, colors).also {
                    it.absolute(); it.left(authorsWidth.px); it.top(0.px); it.bottom(0.px); it.w((RIBBON_WIDTH + 6f).px)
                })
                // What a fold hides is marked at its row, as a change is.
                if (begins && bookmarks.any { it in line..last }) bookmarkRibbon(gutter, authorsWidth, colors)
                // The arrow that folds the block opening on the line, or opens the row's folds.
                val hides = begins && doc.foldedSegments(line) != null
                val foldable = hides || begins && places == null && Blocks.opens(text, lines, line, content, tokens)
                val marker = foldMarker(gutter, line, foldable, hides, colors)
                if (changed.isNotEmpty()) {
                    changeAt(changed, line, last)?.let { changeStrip(marker, it, line, if (foldable) STRIP_HIT_WIDTH else FOLD_WIDTH, colors) }
                }
                val code = div { relative(); row(); itemsCenter(); hFull(); shrink0(); minW(max(1f, rowWidth()).px); ml(gutterWidth.px) }
                val shown = if (segments == null) expandLine(content, tab) else doc.rowText(row)
                val hints = if (hinted.count == 0) null else hintsIn(row)
                if (!marks.isEmpty) code.add(marksCanvas(marks, shown, hints, colors, hasFocus, row == primaryRow))
                if (segments == null) {
                    addPieces(code, content, coloured, colors, tab, pieces, hints = hints)
                } else {
                    var column = standsIn
                    if (column > 0) code.add(Text(" ".repeat(column)).also { it.singleLine(); it.shrink0() })
                    var i = 0
                    while (i < segments.size) {
                        val at = text.lineOf(segments[i])
                        val start = text.lineStart(at)
                        val piece = if (at == line) content else lines.tokens(at, more)
                        column = addPieces(code, piece, if (at == line) coloured else more, colors, tab, pieces, segments[i] - start, segments[i + 1] - start, column, hints)
                        i += 2
                        if (i < segments.size) {
                            code.add(Text(Folding.PLACEHOLDER).also { it.singleLine(); it.shrink0(); it.color(colors.gutter) })
                            column += Folding.PLACEHOLDER.length
                        }
                    }
                }
                if (hints != null) while (hints.next < hints.columns.size) code.add(hintBox(hints, hints.next++, colors))
                if (!goesOn) heldAt?.values?.get(line)?.let { said -> code.add(Text(said).also { it.singleLine(); it.shrink0(); it.ml((size * 2).px); it.color(if (line == heldAt.line) colors.text else colors.gutter); it.italic() }) }
                add(gutter)
            }
            if (above.isNotEmpty()) stickyBox(document, above, authorsWidth, numbers, colors)
            // After the list, which knows where it is scrolled to once it was painted.
            document.add(ScrollWatch(softWrap && wrappedIn > 0f).also { it.absolute(); it.left(0.px); it.top(0.px); it.size(1.px) })
            popover(card != null, onClose = { hideHover() }, placement = Placement.BelowStart, takesFocus = false, gap = 2f) {
                if (card != null) hoverBox(this, card, colors)
            }.at(card?.at)
            // Focus stays in the code, which takes the list's keys itself (see onKey).
            popover(proposals != null, onClose = { closeCompletion() }, placement = Placement.BelowStart, takesFocus = false, gap = 2f) {
                if (proposals != null) completionBox(this, proposals, colors)
            }.at(proposals?.at)
            val menu = picking?.takeIf { it.checks == null }
            popover(menu != null, onClose = { picker = null }, placement = Placement.BelowStart, takesFocus = false, gap = 2f) {
                if (menu != null) pickerBox(this, menu)
            }.at(menu?.at)
            membersDialog(this, picking?.takeIf { it.checks != null }, colors)
            codeMenu(this)
            popover(parameters != null, onClose = { closeParameterInfo() }, placement = Placement.AboveStart, takesFocus = false, gap = 2f) {
                if (parameters != null) parameterBox(this, parameters, colors)
            }.at(parameters?.at)
            popover(actionList != null, onClose = { closeActions() }, placement = Placement.BelowStart, takesFocus = false, gap = 2f) {
                if (actionList != null) actionsBox(this, actionList, colors)
            }.at(actionList?.at)
            popover(shownChange != null, onClose = { changeCard = null }, placement = Placement.BelowStart, takesFocus = false, gap = 2f) {
                if (shownChange != null) changeBox(this, shownChange.change, colors)
            }.at(shownChange?.at)
            popover(rename != null, onClose = { renaming = null }, placement = Placement.BelowStart, takesFocus = true, gap = 2f) {
                if (rename != null) renameBox(this, rename)
            }.at(rename?.at)
            if (touchHandles && hasFocus && composition == null) touchPopovers(this, primary)
        }
        return box
    }

    // How wide the code of a row is at least, asked for each row that is built. The list is as wide as
    // its widest row in view, so while the code is scrolled sideways, short lines further down would
    // scroll it back. The rows keep the width that was there then; at the left edge there is nothing to
    // keep, and it follows the lines in view again.
    private fun widthOfRows(key: Any, size: Float): () -> Float {
        val rangeThen = scroll.maxScrollX
        val scrolledThen = scroll.scrollX > 0f
        // A pinch makes the lines wider and narrower.
        val then = if (scrolledThen && renderedKey == key && renderedSize > 0f) (rangeThen + listWidth - gutterWidth) * size / renderedSize else 0f
        renderedKey = key
        renderedSize = size
        return {
            val range = scroll.maxScrollX
            when {
                scroll.scrollX <= 0f || wrapColumns > 0 -> 0f
                // Not painted since: what was measured belongs to the old file or font size.
                scrolledThen && range == rangeThen -> then
                else -> max(then, range + listWidth - gutterWidth)
            }
        }
    }

    /** Called when the text was scrolled so that another line is the first in view; `null` for its last lines. */
    internal var onScrolled: ((line: Int?) -> Unit)? = null
    private var scrolledTo = 0f

    /** Whether a line longer than the view is wide goes on below, in rows of its own, instead of scrolling sideways. */
    var softWrap: Boolean by state(false)

    // Has the lines broken where the view ends now, once it was painted and its width is known. What was at the
    // top of the view stays there.
    private fun wrapLines(cx: Window, wraps: Boolean) {
        val width = if (!wraps || listWidth <= 0f) 0 else max(LEAST_WRAP, ((listWidth - gutterWidth - CARET_ROOM) / cx.text.layout(" ", codeStyle()).width).toInt())
        if (width == wrappedAt && document.wrapWidth == width) return
        wrappedAt = width
        this@CodeView.launch {
            val doc = document
            if (width != wrappedAt || doc.wrapWidth == width) return@launch
            val row = (scroll.scrollY / lineHeight).toInt().coerceIn(0, doc.rowCount - 1)
            val top = doc.rowStart(row)
            doc.wrapWidth = width
            wrapColumns = width
            val rows = doc.rowOf(top) - row
            for (spot in openSpots()) spot.row = doc.rowOf(doc.primary.head)
            if (row > 0 || width > 0) scroll.scrollTo(if (width > 0) 0f else scroll.scrollX, if (row == 0) scroll.scrollY else max(0f, scroll.scrollY + rows * lineHeight))
        }
    }

    private var wrapColumns: Int by state(0)

    // How wide the view is, as a state: with another width the lines are broken again.
    private var wrappedIn: Float by state(0f)
    private var wrappedAt = 0

    // Nothing to see: scrolling paints the view again without rendering it, and this notices.
    private inner class ScrollWatch(private val wraps: Boolean) : Div() {
        override fun paint(origin: Point, cx: Window) {
            super.paint(origin, cx)
            wrapLines(cx, wraps)
            keepAbove()
            val now = scroll.scrollY
            if (now == scrolledTo) return
            scrolledTo = now
            val tell = onScrolled ?: return
            val doc = document
            val line = if (now > 0f && scroll.isAtBottom) null else doc.lineAtRow((now / lineHeight).toInt().coerceIn(0, doc.rowCount - 1))
            // Not while painting: whoever hears of it scrolls something else.
            this@CodeView.launch { tell(line) }
        }
    }

    // The blocks of [blocksOf], which is the document's text or, for a moment, the one before the last edit.
    // An edit is in view and the lines that stay are above it, so what is known goes on being right.
    private var blocks = StickyLines.None
    private var blocksOf: Rope? = null
    private var blocksBy: Tokenizer? = null
    private var blocksJob: Job? = null

    // The lines that stay at the top now, the block furthest out first.
    private var stuck: List<Int> by state(emptyList())
    private val stuckNow = IntArray(STICKY_LINES)

    // Reads the blocks of [text] anew once nothing was typed for a moment.
    private fun findBlocks(text: Rope) {
        val wanted = stickyLines && text.length <= STICKY_LENGTH
        if (!wanted || blocksBy !== tokenizer || blocksKey != documentKey) {
            blocks = StickyLines.None
            blocksKey = documentKey
            if (!wanted) blocksOf = null
        }
        if (!wanted || blocksOf === text && blocksBy === tokenizer) return
        val isFirst = blocks === StickyLines.None
        val by = tokenizer
        blocksOf = text
        blocksBy = by
        blocksJob?.cancel()
        blocksJob = launch {
            if (!isFirst) delay(STICKY_MILLIS)
            val read = withContext(Dispatchers.Default) { StickyLines.of(text, Highlighter(text, by)) }
            if (blocksOf !== text) return@launch
            blocks = read
            showAbove(linesAbove())
        }
    }

    private var blocksKey: Any? = null

    // How many lines may stay: on a phone with its keyboard open there is little room for the code itself.
    private fun roomAbove(): Int = min(STICKY_LINES, (listHeight / lineHeight / STICKY_SHARE).toInt())

    // Writes the lines that belong at the top into [stuckNow]; returns how many.
    private fun linesAbove(): Int {
        val doc = document
        val rows = doc.rowCount
        val room = roomAbove()
        if (room == 0 || blocks.count == 0 || !stickyLines) return 0
        return min(room, blocks.at(scroll.scrollY / lineHeight, stuckNow) { row -> if (row >= rows) doc.rope.lineCount else doc.lineAtRow(row) })
    }

    // Scrolling paints the code again without rendering it, so what stays above it is looked up while painting.
    private fun keepAbove() {
        val count = linesAbove()
        if (isShownAbove(count)) return
        launch { showAbove(linesAbove()) }
    }

    private fun isShownAbove(count: Int): Boolean {
        val shown = stuck
        if (shown.size != count) return false
        for (i in 0 until count) if (shown[i] != stuckNow[i]) return false
        return true
    }

    private fun showAbove(count: Int) {
        if (!isShownAbove(count)) stuck = List(count) { stuckNow[it] }
    }

    // The lines that stay, over the first rows of the code. They show their beginning also where the code is
    // scrolled sideways, and a click on one goes there. The list's scrollbar stays free.
    private fun stickyBox(box: Div, above: List<Int>, authorsWidth: Float, numbers: Float, colors: CodeColors) {
        val rope = document.rope
        val tokens = Tokens()
        val overlaid = Tokens()
        val pieces = StringBuilder()
        box.div {
            id("sticky-lines")
            absolute(); left(0.px); top(0.px); right(SCROLLBAR_WIDTH.px); col(); overflowHidden()
            bg(theme.palette.window); borderB(1.px); borderColor(theme.palette.border)
            // The code's caret and focus stay as they are, and the wheel scrolls the code behind.
            keepFocus()
            onMouseDown { }
            onScrollWheel { event ->
                val x = scroll.scrollX
                val y = scroll.scrollY
                scroll.scrollTo(x + event.deltaX, y + event.deltaY)
                if (scroll.scrollX == x && scroll.scrollY == y) event.propagate()
            }
            for (line in above) {
                if (line >= rope.lineCount) break
                div {
                    id("sticky-$line")
                    row(); itemsCenter(); h(lineHeight.px); cursorPointer()
                    hover { bg(colors.currentLine) }
                    onClick { goToLine(line, rope.line(line).let { text -> text.length - text.trimStart().length }) }
                    text("${line + 1}") { ml(authorsWidth.px); w(numbers.px); shrink0(); pr(NUMBER_GAP.px); textEnd(); color(colors.gutter) }
                    val code = div { row(); itemsCenter(); hFull(); shrink0(); ml(FOLD_WIDTH.px) }
                    val content = highlighter.tokens(line, tokens)
                    val coloured = if (semanticTokens.count == 0) tokens else overlaid.also { semanticTokens.overlay(line, tokens, it) }
                    addPieces(code, content, coloured, colors, tabSize, pieces)
                }
            }
        }
    }

    // What stays where it is while the code scrolls sideways, as in IntelliJ: the numbers, arrows and strips
    // beside a line, and the colour behind it. It is painted by as much further right as the list is
    // scrolled, which is read here because scrolling paints the rows again without building them.
    private inner class Pinned : Div() {
        override fun paint(origin: Point, cx: Window) = super.paint(Point(origin.x + cx.snap(scroll.scrollX), origin.y), cx)
    }

    // Whether the pointer is on the gutter, which the code scrolls under.
    private fun inGutter(event: MouseEvent): Boolean = event.position.x - event.bounds.x < gutterWidth

    // The handles of a finger's selection, or of its caret, and the toolbar over them. They
    // hang from the caret as it is painted, so they follow the text when it scrolls.
    private fun touchPopovers(box: Div, primary: dev.kpui.editor.model.Selection) {
        val accent = theme.palette.accent
        box.apply {
            if (!primary.isEmpty) {
                handle(this, START_HANDLE, accent)
                handle(this, END_HANDLE, accent)
            } else if (!readOnly) {
                handle(this, CARET_HANDLE, accent)
            }
            if (toolbarOpen && draggedHandle == NO_HANDLE) {
                popover(true, onClose = { toolbarOpen = false }, placement = Placement.AboveCenter, takesFocus = false, gap = 8f) {
                    id("code-toolbar")
                    // With what a name offers it is wider than a phone: the rest goes into a second row.
                    textToolbar(touchActions()) { wrap(); maxW(TOOLBAR_WIDTH.px) }
                }.id("kpui.code-toolbar").anchorIn { bounds ->
                    val sel = document.primary
                    val rect = (if (sel.isEmpty) caretRect(sel.head, bounds) else selectionRect(sel.start, sel.end, bounds))
                    // With no room above, the toolbar goes below the handles, not over them.
                    rect?.let { Rect(it.x, it.y, it.width, it.height + HANDLE_SIZE) }
                }
            }
        }
    }

    private fun handle(box: Div, which: Int, color: Color) {
        val placement = when (which) {
            START_HANDLE -> Placement.BelowEnd
            END_HANDLE -> Placement.BelowStart
            else -> Placement.BelowCenter
        }
        box.popover(true, onClose = {}, placement = placement, takesFocus = false, dismissible = false, gap = 0f) {
            id(HANDLE_IDS[which])
            keepFocus()
            w(HANDLE_SIZE.px); h(HANDLE_SIZE.px); bg(color)
            // A drop whose point touches the caret.
            val r = (HANDLE_SIZE / 2).px
            when (which) {
                START_HANDLE -> rounded(r, 0.px, r, r)
                else -> rounded(0.px, r, r, r)
            }
            onMouseDown { event -> grabHandle(which, event) }
            onMouseMove { event -> if (event.isDragging) dragHandle(event) else event.propagate() }
            onMouseUp { releaseHandle() }
        }.id("kpui.${HANDLE_IDS[which]}").motion(PopoverMotion.None).anchorIn { bounds ->
            // A handle is part of the caret, which does not fade in either, and follows it.
            val sel = document.primary
            caretRect(if (which == START_HANDLE) sel.start else sel.end, bounds)
        }
    }

    // What the toolbar offers now, in Android's order.
    private fun touchActions(): List<TextAction> {
        val window = lastWindow
        val sel = document.primary
        val actions = ArrayList<TextAction>(4)
        if (!sel.isEmpty && !readOnly) {
            actions.add(TextAction("cut", "Cut") {
                window?.clipboardText = document.cut()
                toolbarOpen = false
                refresh(reveal = true)
            })
        }
        if (!sel.isEmpty) {
            actions.add(TextAction("copy", "Copy") {
                window?.clipboardText = document.copy()
                // Copied, the selection has done its work: the caret goes to its end.
                document.setCaret(document.primary.end)
                toolbarOpen = false
                refresh()
            })
        }
        if (!readOnly && !window?.clipboardText.isNullOrEmpty()) {
            actions.add(TextAction("paste", "Paste") {
                window?.clipboardText?.let {
                    document.paste(it)
                    scheduleAutoImport()
                }
                toolbarOpen = false
                refresh(reveal = true)
            })
        }
        if (document.rope.length > 0 && (sel.start > 0 || sel.end < document.rope.length)) {
            actions.add(TextAction("selectAll", "Select all") {
                document.selectAll()
                toolbarOpen = true
                refresh()
            })
        }
        if (!sel.isEmpty) nameActions(sel.start, sel.end, actions)
        return actions
    }

    // What the menu of the right button offers for a name, which a finger cannot open: only
    // where the selection from [start] to [end] is one, not a part of it, a keyword or a text.
    private fun nameActions(start: Int, end: Int, actions: MutableList<TextAction>) {
        val rope = document.rope
        val name = nameAt(rope, currentHighlighter(), start, rope.lineOf(start)) ?: return
        if (end - start != name.length || rope.substring(start, end) != name) return
        if (!readOnly && (language != null || RenameLocal.knows(tokenizer))) {
            actions.add(TextAction("rename", "Rename") {
                toolbarOpen = false
                startRename(start)
            })
        }
        if (language != null || declared != null) {
            actions.add(TextAction("declaration", "Go to declaration") {
                toolbarOpen = false
                goToDeclaration(start)
            })
        }
        if (findsUsages) {
            actions.add(TextAction("usages", "Find usages") {
                toolbarOpen = false
                findUsages(start)
            })
        }
    }

    // The caret at [offset] in window coordinates, a line tall, inside the code area's [bounds];
    // null when it is scrolled out of them.
    private fun caretRect(offset: Int, bounds: Rect): Rect? {
        val window = lastWindow ?: return null
        areaX = bounds.x
        areaY = bounds.y
        val doc = document
        val at = offset.coerceIn(0, doc.rope.length)
        val row = doc.rowOf(at)
        val expanded = doc.rowText(row)
        val column = doc.rowColumn(at).coerceAtMost(expanded.length)
        val x = bounds.x + gutterWidth + xIn(window, row, expanded, column) - scroll.scrollX
        val y = bounds.y + row * lineHeight - scroll.scrollY
        if (y + lineHeight <= bounds.y || y >= bounds.y + bounds.height) return null
        if (x < bounds.x + gutterWidth - 1f || x > bounds.x + bounds.width + 1f) return null
        return Rect(x, y, 0f, lineHeight)
    }

    // The part of the selection from [start] to [end] that shows, for the toolbar to stand over.
    private fun selectionRect(start: Int, end: Int, bounds: Rect): Rect? {
        val first = caretRect(start, bounds)
        val last = caretRect(end, bounds)
        if (first == null && last == null) return null
        if (first == null || last == null) return first ?: last
        if (first.y == last.y) return Rect(first.x, first.y, last.x - first.x, lineHeight)
        // Over several lines: centred on the area, from the first line shown.
        val left = bounds.x + gutterWidth
        return Rect(left, first.y, bounds.x + bounds.width - left, last.y + lineHeight - first.y)
    }

    private fun grabHandle(which: Int, event: MouseEvent) {
        val sel = document.primary
        // The handle was painted, so its caret is in view: no need to clip to the area here.
        val caret = caretRect(if (which == START_HANDLE) sel.start else sel.end, Rect(areaX, areaY, Float.MAX_VALUE, Float.MAX_VALUE)) ?: return
        draggedHandle = which
        // The finger drags the handle, also over code that could scroll.
        event.window.holdPress()
        dragAnchor = when (which) {
            START_HANDLE -> sel.end
            END_HANDLE -> sel.start
            else -> sel.head
        }
        grabDX = caret.x - event.position.x
        grabDY = caret.y + lineHeight / 2f - event.position.y
        toolbarOpen = false
    }

    private fun dragHandle(event: MouseEvent) {
        if (draggedHandle == NO_HANDLE) return
        val offset = offsetAtPoint(event.window, event.position.x + grabDX, event.position.y + grabDY)
        when (draggedHandle) {
            CARET_HANDLE -> if (offset != document.primary.head) document.setCaret(offset)
            // A selection keeps at least one character: its handles turn into the caret's only on a tap.
            else -> if (offset != dragAnchor) {
                val sel = document.primary
                if (sel.anchor != dragAnchor || sel.head != offset) document.select(dragAnchor, offset)
            }
        }
        refresh(reveal = true)
    }

    private fun releaseHandle() {
        if (draggedHandle == NO_HANDLE) return
        val wasCaret = draggedHandle == CARET_HANDLE
        draggedHandle = NO_HANDLE
        // Let go of a selection's handle, the toolbar comes back for it; a moved caret needs none.
        toolbarOpen = !wasCaret && !document.primary.isEmpty
        refresh()
    }

    // The offset nearest to a point in window coordinates, in the area painted last.
    private fun offsetAtPoint(window: Window, x: Float, y: Float): Int {
        val doc = document
        val row = ((y - areaY + scroll.scrollY) / lineHeight).toInt().coerceIn(0, doc.rowCount - 1)
        val inLine = x - areaX + scroll.scrollX - gutterWidth
        val column = columnAt(window, row, max(0f, inLine))
        return doc.offsetAtRowColumn(row, column)
    }

    // Hides the toolbar; typing and keys do, and the handles go with it until the next touch.
    private fun endTouchToolbar() {
        if (toolbarOpen) toolbarOpen = false
        if (touchHandles) touchHandles = false
    }

    // The card: each problem in its colour, then what the server said, as code.
    private fun hoverBox(box: Div, card: HoverCard, colors: CodeColors) {
        val palette = theme.palette
        box.apply {
            id("hover")
            col(); gap(6.px); p(8.px); maxW(640.px); maxH(320.px); overflowYScroll()
            bg(palette.surface); border(1.px); borderColor(palette.border); rounded(6.px); shadowMd()
            textSize(12.px); fontFamily("sans-serif")
            onHover {
                pointerInCard = it
                if (!it) hideHoverSoon()
            }
            if (card.value != null) {
                text(card.value) { fontFamily(MONOSPACE); textColor(palette.text) }
                if (card.diagnostics.isNotEmpty() || card.text != null) div { h(1.px); bg(palette.border) }
            }
            for (problem in card.diagnostics) {
                div {
                    row(); gap(6.px); itemsStart()
                    text(problem.severity.name) { color(colors.of(problem.severity)); semibold(); shrink0() }
                    text(problem.message) { textColor(palette.text) }
                    val source = listOfNotNull(problem.source, problem.code).joinToString(" ")
                    if (source.isNotEmpty()) text(source) { textColor(palette.textMuted); shrink0() }
                }
            }
            val said = card.text
            if (said != null) {
                if (card.diagnostics.isNotEmpty()) div { h(1.px); bg(palette.border) }
                div {
                    col(); fontFamily(MONOSPACE); textColor(palette.text)
                    for (line in said.lines().take(MAX_HOVER_LINES)) text(line.ifEmpty { " " })
                }
            }
        }
    }

    // The list of proposals: a window of rows around the selected one, each with its kind,
    // its label and what the server says about it.
    private fun completionBox(box: Div, list: Completion, colors: CodeColors) {
        val palette = theme.palette
        val first = list.top
        val last = minOf(list.shown.size, first + MAX_COMPLETION_ROWS)
        box.apply {
            id("completion")
            // Never wider than the code itself: on a phone the list would run out of the window.
            col(); p(4.px); w((if (viewportWidth > 0f) min(list.width, viewportWidth - 16f) else list.width).px)
            bg(palette.surface); border(1.px); borderColor(palette.border); rounded(6.px); shadowMd()
            role(Role.List); label("Completion")
            for (i in first until last) {
                val item = list.shown[i]
                div {
                    row(); itemsCenter(); gap(8.px); h(24.px); px(6.px); rounded(4.px); cursorPointer(); keepFocus()
                    role(Role.MenuItem); label(item.label)
                    if (i == list.selected) bg(palette.selection) else hover { bg(palette.surfaceHover) }
                    val (glyph, kind) = kindOf(item.kind)
                    text(glyph) { w(14.px); shrink0(); textCenter(); color(colors.of(kind)); semibold() }
                    text(item.label) { textColor(palette.text); maxLines(1); shrink0() }
                    spacer()
                    item.detail?.let { text(it) { textColor(palette.textMuted); textSize(11.px); ellipsis(); minW(0.px); ml(16.px) } }
                    onClick { accept(item, list) }
                }
            }
            if (list.shown.size > MAX_COMPLETION_ROWS) {
                text("${list.selected + 1} of ${list.shown.size}") { px(6.px); pt(2.px); textSize(11.px); textColor(palette.textMuted); fontFamily("sans-serif") }
            }
        }
    }

    // The field for the new name: Enter renames, Escape leaves it.
    private fun renameBox(box: Div, rename: Renaming) {
        val palette = theme.palette
        val name = newName.trim()
        val problem = if (name.isEmpty()) null else rename.local?.problem(name)
        box.apply {
            id("rename")
            row(); itemsCenter(); gap(8.px); p(6.px)
            bg(palette.surface); border(1.px); borderColor(palette.border); rounded(6.px); shadowMd()
            fontFamily("sans-serif"); textSize(12.px)
            onKeyDown { event ->
                if (event.key == Keys.Escape) renaming = null else event.propagate()
            }
            text("Rename ${rename.old} to") { textColor(palette.textMuted); shrink0() }
            textInput(newName, { newName = it }) {
                // The old name is selected, as in IntelliJ: typing replaces it.
                id("rename-text"); w(220.px); fontFamily(MONOSPACE); selectAllOnFocus()
                onSubmit { finishRename() }
            }
            if (problem != null) text(problem) { textColor(palette.danger); shrink0() }
        }
    }

    /** The problems of [diagnostics] whose range covers [offset], or touches it when empty. */
    fun diagnosticsAt(offset: Int): List<Diagnostic> {
        val rope = document.rope
        return diagnostics.filter {
            val range = rope.offsetsOf(it.range)
            offset in range.first..maxOf(range.first, range.last + 1)
        }
    }

    // The problems per line, as triples of start character, end character (-1: to the line's
    // end) and severity. Built from the protocol's lines once per list of problems, without the
    // text: typing does not place them again, and they stay where the server saw them until it
    // publishes new ones. A problem over many lines marks the first ones.
    private var problemsFor: List<Diagnostic>? = null
    private var problemLines: Map<Int, IntArray> = emptyMap()

    private fun diagnosticLines(): Map<Int, IntArray> {
        val list = diagnostics
        if (problemsFor === list) return problemLines
        val lines = HashMap<Int, IntArray>()
        for (problem in list) {
            if (problem.severity == Severity.Hint) continue
            val start = problem.range.start
            val end = problem.range.end
            val last = minOf(end.line, start.line + MAX_PROBLEM_LINES)
            for (line in start.line..last) {
                val from = if (line == start.line) start.character else 0
                val to = if (line == end.line) end.character else -1
                // Lines after the first that the range only ends on, at their start, show nothing.
                if (line != start.line && to == 0) continue
                lines[line] = (lines[line] ?: IntArray(0)) + intArrayOf(from, to, problem.severity.ordinal)
            }
        }
        problemsFor = list
        problemLines = lines
        return lines
    }

    // A line's problems from [diagnosticLines] in offsets of the text: clamped to the line, and
    // an empty one, or one at the line's end, a character wide.
    private fun lineProblems(triples: IntArray, lineStart: Int, length: Int): IntArray {
        val out = IntArray(triples.size)
        var i = 0
        while (i < triples.size) {
            val from = min(triples[i], length)
            var to = if (triples[i + 1] < 0) length else min(triples[i + 1], length)
            if (to <= from) to = from + 1
            out[i] = lineStart + from
            out[i + 1] = lineStart + to
            out[i + 2] = triples[i + 2]
            i += 3
        }
        return out
    }

    private fun worstSeverity(triples: IntArray): Int {
        var worst = Int.MAX_VALUE
        var i = 2
        while (i < triples.size) {
            worst = min(worst, triples[i])
            i += 3
        }
        return worst
    }

    // -----------------------------------------------------------------------------------------
    // Hover, go to declaration
    // -----------------------------------------------------------------------------------------

    // The pointer moved over the code: after a pause on a word, the card shows what is there.
    private fun onPointerMove(event: MouseEvent) {
        if (event.pointer == PointerKind.Touch || dragging) return
        remember(event)
        val offset = offsetUnderPointer(event)
        val current = hoverRange
        if (offset != null && current != null && offset in current) return
        hideHover()
        if (offset == null) return
        val (from, to) = document.wordAt(offset)
        val range = from until maxOf(to, from + 1)
        hoverRange = range
        val problems = diagnosticsAt(offset)
        val blank = offset >= document.rope.length || document.rope[offset].let { it == ' ' || it == '\t' || it == '\n' }
        if (problems.isEmpty() && (language == null && declared == null || blank)) return
        val at = spotAt(from)
        hoverJob = launch {
            delay(HOVER_MILLIS)
            showHover(offset, at, range)
        }
    }

    private suspend fun showHover(offset: Int, at: Spot, range: IntRange?) {
        val problems = diagnosticsAt(offset)
        val said = try {
            language?.hover(offset)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            null
        }
        // Without a server, what the project's own outline knows of the name.
        val own = if (language == null) ownDocumentation(offset, asked = range == null) else null
        if (range != null && hoverRange != range) return
        val value = pathAt(offset)?.let { path -> valueOf(path)?.let { "$path = $it" } }
        if (problems.isEmpty() && said == null && own == null && value == null) return
        hoverCard = HoverCard(at, problems, said?.text ?: own, value)
    }

    // The name at [offset], or null where there is none (an operator, a number, a blank).
    private fun nameAt(offset: Int): String? {
        val (start, end) = document.wordAt(offset)
        if (end <= start) return null
        val name = document.rope.substring(start, end)
        return name.takeIf { it[0].isLetter() || it[0] == '_' }?.takeIf { it.all(::isNamePart) }
    }

    // The name at [offset] with those that it belongs to, `a.b` on the `b`; null where that is no plain
    // name: what `b` in `a().b` is only another call could tell, and the pointer calls nothing.
    private fun pathAt(offset: Int): String? {
        nameAt(offset) ?: return null
        val rope = document.rope
        val (first, end) = document.wordAt(offset)
        if (end < rope.length && rope[end] == '(') return null
        var start = first
        while (start > 0 && rope[start - 1] == '.') {
            var before = start - 1
            if (before > 0 && rope[before - 1] == '?') before--
            start = before
            while (start > 0 && isNamePart(rope[start - 1])) start--
            if (start == before) return null
        }
        return rope.substring(start, end).takeIf { Expressions.isPath(it) }
    }

    // What the declaration of the name at [offset] says about itself and where it is; [asked]
    // (Ctrl+Q, not the pointer) gets a note when nothing is known.
    private suspend fun ownDocumentation(offset: Int, asked: Boolean): String? {
        val find = declared ?: return null
        val name = nameAt(offset) ?: return null
        if (name in tokenizer.keywords) return null
        val found = try {
            find(name)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            emptyList()
        }
        val first = found.firstOrNull() ?: return if (asked) "Nothing is known about $name: no language server runs for this file" else null
        val more = if (found.size > 1) "\n${found.size - 1} more named $name: Ctrl+B goes through them" else ""
        return first.doc + "\n\n" + first.where + more
    }

    // Ctrl+B without a server: to the declaration the project's outline has for the name, the
    // next one when the caret is on one already.
    private fun goToOwnDeclaration(offset: Int) {
        val find = declared ?: return
        val name = nameAt(offset)
        if (name == null || name in tokenizer.keywords) {
            note("Cannot find a declaration to go to", offset)
            return
        }
        hideHover()
        launch {
            val found = try {
                find(name)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                emptyList()
            }
            val start = document.wordAt(offset).first
            val on = found.indexOfFirst { it.here && it.offset == start }
            val target = if (found.isEmpty()) null else found[(on + 1) % found.size]
            when {
                target == null -> note("No declaration of $name in the project's files. A language server would look further", offset)
                on >= 0 && found.size == 1 -> note("$name is declared here", offset)
                target.here -> showOffset(target.offset)
                onNavigate?.invoke(target.location) != true -> note("Declared in ${target.where}", offset)
            }
        }
    }

    // Alt+F7 without a server: every place the name is written in the project.
    private fun findOwnUsages(offset: Int) {
        val find = written ?: return
        val show = onUsages ?: return
        val name = nameAt(offset)
        if (name == null) {
            note("No name here to look for", offset)
            return
        }
        hideHover()
        closeCompletion()
        launch {
            val found = try {
                sayingSo("Looking for $name…", offset) { find(name) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                emptyList()
            }
            if (found.isEmpty()) note("No usages of $name found", offset) else show(name, found)
        }
    }

    /** Shows the card for the code at the primary caret, as Ctrl+Q does. */
    fun showHoverAtCaret() {
        val head = document.primary.head
        hideHover()
        val at = spotAt(head)
        hoverJob = launch { showHover(head, at, null) }
    }

    /** Runs [work], and says [text] at the caret until it is done, once that takes a while. */
    internal suspend fun <T> sayingSo(text: String, work: suspend () -> T): T = sayingSo(text, document.primary.head, work)

    // Runs [work], and says [text] at [offset] once that takes a while: a large project on a phone's storage does.
    private suspend fun <T> sayingSo(text: String, offset: Int, work: suspend () -> T): T {
        var said: HoverCard? = null
        val saying = launch {
            delay(WAIT_MILLIS)
            note(text, offset)
            said = hoverCard
        }
        try {
            return work()
        } finally {
            saying.cancel()
            if (said != null && hoverCard === said) hideHover()
        }
    }

    /** Shows [text] at the caret, as the answer to something that was asked for there. */
    internal fun note(text: String) = note(text, document.primary.head)

    private fun note(text: String, offset: Int) {
        hideHover()
        hoverCard = HoverCard(spotAt(offset), emptyList(), text)
    }

    // -----------------------------------------------------------------------------------------
    // Completion, rename, usages
    // -----------------------------------------------------------------------------------------

    /** Whether the completion list is open. */
    val completionOpen: Boolean get() = completion != null

    /** The labels of the proposals the completion list shows, best first. */
    fun completionLabels(): List<String> = completion?.shown?.map { it.label } ?: emptyList()

    /** The label of the proposal Enter takes, or null when the list is closed. */
    val completionChoice: String? get() = completion?.let { it.shown[it.selected].label }

    // Where the name being typed at [offset] starts.
    private fun nameStart(offset: Int): Int {
        val rope = document.rope
        val lineStart = rope.lineStart(rope.lineOf(offset))
        var start = offset
        while (start > lineStart && isNamePart(rope[start - 1])) start--
        return start
    }

    private fun isNamePart(c: Char) = c.isLetterOrDigit() || c == '_' || c == '$' || c == '-' && languageAtCaret().hasDashedNames

    /**
     * Asks the server what could be typed at the primary caret and lists it, as Ctrl+Space
     * does; when it has nothing, a note says so if [explicit] (asked for, not opened by `.`).
     */
    fun showCompletion(explicit: Boolean = true) {
        if (readOnly) return
        val caret = document.primary.head
        val start = nameStart(caret)
        val lsp = language
        if (lsp == null) {
            // Without a server, the names of the open files (EM3). Plain text gets them only
            // when asked for: prose would have a list open at every word.
            if (!explicit && !languageAtCaret().completes) return
            hideHover()
            completionJob?.cancel()
            completionJob = null
            present(wordProposals(start, caret), incomplete = false, start, caret, explicit)
            return
        }
        hideHover()
        completionJob?.cancel()
        completionJob = launch {
            val list = try {
                lsp.completion(caret)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                null
            }
            present(list?.items ?: emptyList(), list?.isIncomplete ?: false, start, caret, explicit)
        }
    }

    // Opens the list of [items] for the name starting at [start].
    private fun present(items: List<CompletionItem>, incomplete: Boolean, start: Int, caret: Int, explicit: Boolean) {
        // A list open for the same name keeps its width and the proposal chosen in it: an
        // incomplete one is asked for again at every letter, and answers come late.
        val open = completion?.takeIf { it.start == start }
        if (open == null) listChosen = explicit
        val width = max(open?.width ?: 0f, completionWidth(items))
        var next = filtered(Completion(spotAt(start), start, items, incomplete, emptyList(), 0, 0, width))
        val chosen = open?.shown?.getOrNull(open.selected)?.label
        if (next != null && open != null && open.selected > 0 && chosen != null) {
            val index = next.shown.indexOfFirst { it.label == chosen }
            if (index >= 0) next = next.select(index)
        }
        completion = next
        askAgainAt = if (next == null && incomplete) start else -1
        if (next == null && explicit && items.isEmpty()) note("No suggestions", caret)
    }

    // The names of this file and the other open ones, and the language's keywords, that start
    // with what is typed of the name from [start] to [caret].
    private fun wordProposals(start: Int, caret: Int): List<CompletionItem> {
        val rope = document.rope
        val keywords = languageAtCaret().keywords
        val prefix = rope.substring(start, caret)
        // Behind a dot stands a name; `for` there is what makes a loop of the value.
        val words = Words.complete(prefix, rope, start, otherFiles(), keywords, languageAtCaret().hasDashedNames)
            .filter { start == 0 || rope[start - 1] != '.' || it !in keywords }
        return words.map { word ->
            CompletionItem(word, null, if (word in keywords) KEYWORD_KIND else TEXT_KIND, word, null, word, word)
        } + importProposals(prefix, start, words.toHashSet())
    }

    // The names of the project and the standard library that start with [prefix], each with
    // the import it needs, after the names of the open files; for a list without a server.
    private fun importProposals(prefix: String, start: Int, have: Set<String>): List<CompletionItem> {
        val lang = importLanguage ?: return emptyList()
        if (prefix.isEmpty() || start > 0 && document.rope[start - 1] == '.') return emptyList()
        // Classes in Kotlin, Java and C#, from their capital on, so that `co` still lists the file's
        // names alone; in C and C++ functions too, from three letters on.
        val c = lang == ImportLanguage.C || lang == ImportLanguage.Cpp
        if (if (c) prefix.length < 3 else !prefix[0].isUpperCase()) return emptyList()
        val known = knownImports
        if (known == null) launch { importsOfProject() }
        val project = known ?: ProjectImports.None
        val rope = document.rope
        val out = ArrayList<CompletionItem>()
        // Between the brackets of a C# attribute only attributes stand, and nowhere else.
        val attribute = lang == ImportLanguage.CSharp && Imports.inAttribute(rope, start)
        for (name in project.names(lang, attribute).filter { it.startsWith(prefix, ignoreCase = !c) && it[0].isUpperCase() == prefix[0].isUpperCase() && it !in have }.sorted()) {
            val key = if (attribute) "[$name" else name
            for (target in project.targets(lang, key, filePath).ifEmpty { if (attribute) project.targets(lang, name + "Attribute", filePath) else emptyList() }) {
                val edits = if (Imports.needsImport(rope, lang, key, target, project.implicitNamespaces)) {
                    Imports.add(rope, lang, listOf(target), filePath).map { TextEdit(LspRange(rope.positionOf(it.start), rope.positionOf(it.end)), it.text) }
                } else {
                    emptyList()
                }
                val kind = if (name.first().isUpperCase()) CLASS_KIND else FUNCTION_KIND
                out += CompletionItem(name, target, kind, name, null, "\uFFFF$name", name, edits)
                if (out.size >= MAX_IMPORT_PROPOSALS) return out
            }
        }
        return out
    }

    // -----------------------------------------------------------------------------------------
    // Imports
    // -----------------------------------------------------------------------------------------

    /** The language of the file for imports, or null for one that has none. */
    val importLanguage: ImportLanguage?
        get() {
            val name = filePath.substringAfterLast('/')
            // A header's start is enough to tell C++ from C.
            return ImportLanguage.of(name, if (name.endsWith(".h")) document.rope.substring(0, min(document.rope.length, HEADER_SNIFF)) else null)
        }

    // The project's names as last read, for completion, which cannot wait for them.
    private var knownImports: ProjectImports? = null
    private var autoImportJob: Job? = null
    private var typedFrom = Int.MAX_VALUE
    private var typedTo = -1

    private suspend fun importsOfProject(): ProjectImports {
        val found = try {
            projectImports()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            ProjectImports(ImportSymbols.scan(filePath, document.rope))
        }
        knownImports = found
        return found
    }

    // Remembers the line typed on, and looks for missing imports once typing pauses.
    private fun scheduleAutoImport() {
        if (!autoImport || readOnly || importLanguage == null || document.rope.length > MAX_AUTO_IMPORT_LENGTH) return
        val line = document.rope.lineOf(document.primary.head)
        typedFrom = min(typedFrom, line - 1)
        typedTo = max(typedTo, line + 1)
        autoImportJob?.cancel()
        autoImportJob = launch {
            delay(AUTO_IMPORT_DELAY_MILLIS)
            val known = importsOfProject()
            addUnambiguousImports(known)
        }
    }

    /**
     * Imports, as one step for undo, the names typed lately that only one import brings, but
     * not the one the caret is still on: classes in Kotlin, Java and C#, C#'s extension methods,
     * and the headers of C and C++. Returns what it imported.
     */
    fun addUnambiguousImports(known: ProjectImports = knownImports ?: ProjectImports.None, anyName: Boolean = false): List<String> {
        val lang = importLanguage ?: return emptyList()
        val doc = document
        val rope = doc.rope
        val from = typedFrom
        val to = typedTo
        typedFrom = Int.MAX_VALUE
        typedTo = -1
        if (to < 0 || doc.selections.size > 1 || doc.isComposing) return emptyList()
        val (wordStart, wordEnd) = doc.wordAt(doc.primary.head)
        val chosen = Imports.missing(rope, lang, { known.targets(lang, it, filePath) }, known.implicitNamespaces, known::knowsPackage).filter { m ->
            val line = rope.lineOf(m.offset)
            m.targets.size == 1 && m.certain && line in from..to && (anyName || m.offset !in wordStart..wordEnd) && autoImports(lang, m.name)
        }
        if (chosen.isEmpty()) return emptyList()
        val targets = chosen.map { it.targets.single() }
        applyChanges(Imports.add(rope, lang, targets, filePath))
        return targets
    }

    // Which names are imported without asking: not Kotlin's functions, which a member of the
    // same name may mean (a view's `launch`).
    private fun autoImports(language: ImportLanguage, name: String): Boolean = when (language) {
        ImportLanguage.Kotlin, ImportLanguage.Java -> name.first().isUpperCase()
        ImportLanguage.CSharp -> name.first().isUpperCase() || name.startsWith(".") || name.startsWith("[")
        ImportLanguage.C, ImportLanguage.Cpp -> true
    }

    /** Makes [changes] that the file did not ask for itself, such as the imports after another file moved, as one step for its undo. */
    internal fun change(changes: List<TextChange>) = applyChanges(changes)

    // Makes [changes] to the imports. What the caret is on stays where it is on screen, as in
    // IntelliJ: the view scrolls by the lines that came or went above it. The completion list
    // and a template's stops, which are places in the text, move with it.
    private fun applyChanges(changes: List<TextChange>) {
        if (changes.isEmpty()) return
        val sorted = changes.sortedBy { it.start }
        val doc = document
        val row = doc.rowOf(doc.primary.head)
        val length = doc.rope.length
        val last = sorted.last().end
        doc.replaceRanges(sorted.map { it.start until it.end }, sorted.map { it.text })
        val delta = doc.rope.length - length
        completion?.let { if (last <= it.start) completion = it.movedBy(delta) }
        snippet?.let { s ->
            if (last <= s.start) s.moveBy(delta)
        }
        val rows = doc.rowOf(doc.primary.head) - row
        if (rows != 0 && last <= doc.primary.head) {
            scroll.scrollToY(max(0f, scroll.scrollY + rows * lineHeight))
            // The popups at the caret hang from rows that moved as well.
            for (spot in openSpots()) if (spot.row >= row) spot.row += rows
        }
        refresh()
    }

    /**
     * Shows the text after [edits] that another program made to the file, see
     * [Document.takeOver]: the first line in sight stays where it is, however many lines came
     * or went above it.
     */
    internal fun takeOver(edits: List<Edit>) = besideTheText(edits) { document.takeOver(edits) }

    /** Likewise for [edits] the user made where the text is shown as well, see [Document.editFromElsewhere]. */
    internal fun editFromElsewhere(edits: List<Edit>) = besideTheText(edits) { document.editFromElsewhere(edits) }

    private inline fun besideTheText(edits: List<Edit>, make: () -> Unit) {
        val doc = document
        val row = (scroll.scrollY / lineHeight).toInt().coerceIn(0, doc.rowCount - 1)
        val top = doc.rowStart(row)
        // Their places in the text are not worth following into another program's text.
        completion = null
        snippet = null
        make()
        val rows = doc.rowOf(mapThrough(top, edits)) - row
        if (row > 0 && rows != 0) {
            scroll.scrollToY(max(0f, scroll.scrollY + rows * lineHeight))
            for (spot in openSpots()) spot.row += rows
        }
        refresh()
    }

    // Alt+Enter's imports for the name at [offset]: one for each thing that brings it.
    // As the bar over the text has them, for the keys.
    private fun conflictActions(): List<Pair<CodeAction, () -> Unit>> {
        val conflict = conflictAtCaret() ?: return emptyList()
        val before = if (beforeConflict(conflict) == null) emptyList() else {
            val title = if (showsBefore) "Hide what stood here before" else "Show what stood here before both changed it"
            listOf<Pair<CodeAction, () -> Unit>>(CodeAction(title, "quickfix.conflict", false, null, null, null) to { showsBefore = !showsBefore })
        }
        return listOf("Keep my lines" to ConflictSide.Mine, "Keep their lines" to ConflictSide.Theirs, "Keep both" to ConflictSide.Both).map { (title, side) ->
            CodeAction(title, "quickfix.conflict", false, null, null, null) to { resolveConflict(side) }
        } + before
    }

    private suspend fun importActions(offset: Int): List<Pair<CodeAction, () -> Unit>> {
        val lang = importLanguage ?: return emptyList()
        val (start, end) = document.wordAt(offset)
        if (start == end) return emptyList()
        val word = document.rope.substring(start, end)
        val known = importsOfProject()
        val rope = document.rope
        val found = Imports.missing(rope, lang, { known.targets(lang, it, filePath) }, known.implicitNamespaces, known::knowsPackage)
            .firstOrNull { it.name == word || it.name == ".$word" || it.name == "std::$word" || it.name == "[$word" } ?: return emptyList()
        return found.targets.map { target ->
            CodeAction(Imports.actionTitle(lang, target), "quickfix.import", found.targets.size == 1, null, null, null) to {
                applyChanges(Imports.add(document.rope, lang, listOf(target), filePath))
            }
        }
    }

    /** Sorts the imports and takes out duplicates and unused ones, as Ctrl+Alt+O does; a note says when they are tidy. */
    fun optimizeImports() {
        val lang = importLanguage
        val change = if (lang == null) null else Imports.optimize(document.rope, lang)
        if (change == null) {
            note(if (lang == null) "No imports here" else "Imports are tidy", document.primary.head)
            return
        }
        applyChanges(listOf(change))
    }

    /**
     * Moves the caret past the partner of the bracket at it, or back before it, or to the
     * bracket that opens the block around it, as Ctrl+Shift+M does; false when there is none.
     */
    fun jumpToBracket(): Boolean {
        val doc = document
        val rope = doc.rope
        val lines = if (highlighterFor === tokenizer && highlighter.rope === rope) highlighter else null
        val target = Brackets.jump(rope, doc.primary.head, lines) ?: return false
        closeCompletion()
        doc.setCaret(target)
        refresh(reveal = true)
        return true
    }

    /**
     * Puts the caret at [offset] and scrolls it into view, as a pick in the file structure does;
     * a [jump] tells [onJump] first, so that Back comes here again.
     */
    fun showOffset(offset: Int, jump: Boolean = true) {
        closeCompletion()
        if (jump) onJump?.invoke(document.primary.head)
        document.setCaret(offset.coerceIn(0, document.rope.length))
        refresh(reveal = true)
    }

    /**
     * Puts the caret on [line] at [column] (both from 0; the column in characters, past the
     * line's end at its end), as IntelliJ's Go to Line (Ctrl+G) does, and tells [onJump].
     */
    fun goToLine(line: Int, column: Int = 0) {
        val rope = document.rope
        val target = line.coerceIn(0, rope.lineCount - 1)
        val start = rope.lineStart(target)
        showOffset(start + column.coerceIn(0, rope.lineEnd(target) - start))
    }

    /**
     * Called with the caret's offset before it jumps elsewhere in this file (to a declaration,
     * a line, an entry of the file structure), so that the IDE can come back to it with Back.
     */
    var onJump: ((Int) -> Unit)? = null

    // How wide the list of [items] wants to be: the font is monospace, so the longest label and
    // detail in characters, with the kind's column, the gaps and the padding.
    private fun completionWidth(items: List<CompletionItem>): Float {
        var widest = 0f
        for (item in items) {
            val detail = item.detail?.let { it.length * 11f * DIGIT_WIDTH + 16f } ?: 0f
            widest = max(widest, item.label.length * fontSize * DIGIT_WIDTH + detail)
        }
        return (widest + 14f + 8f + 8f + 12f + 8f).coerceIn(MIN_COMPLETION_WIDTH, MAX_COMPLETION_WIDTH)
    }

    // [list] with the proposals that match what was typed since its start, those starting with
    // it first; null once the caret left the name, or nothing matches.
    private fun filtered(list: Completion): Completion? {
        val rope = document.rope
        val caret = document.primary.head
        if (document.selections.size > 1 || caret < list.start || nameStart(caret) != list.start) return null
        val prefix = rope.substring(list.start, caret)
        val starting = list.all.filter { it.filterText.startsWith(prefix, ignoreCase = true) }
        val containing = if (prefix.isEmpty()) emptyList() else list.all.filter {
            !it.filterText.startsWith(prefix, ignoreCase = true) && it.filterText.contains(prefix, ignoreCase = true)
        }
        // The live templates whose abbreviation starts with what is typed, from its second
        // letter on: after the other proposals, first only when typed in full, so that `t`
        // still lists names and `prop` takes the template, as in IntelliJ.
        val templates = if (prefix.length < 2 || !templatesAt(list.start)) emptyList() else Templates.of(tokenizer).filter { it.abbreviation.startsWith(prefix) }.map {
            CompletionItem(it.abbreviation, it.description, SNIPPET_KIND, it.abbreviation, null, TEMPLATE_SORT, it.abbreviation)
        }
        val (exact, others) = (templates + postfixes(list.start, caret).filter { p -> starting.none { it.filterText == p.label } })
            .partition { it.label == prefix }
        val shown = exact + starting + containing + others
        // Nothing but what is typed already, as a name written before is once it is typed in
        // full: Enter then breaks the line instead of choosing it again, as in IntelliJ.
        if (shown.isEmpty() || shown.all { it.filterText == prefix }) return null
        return Completion(list.at, list.start, list.all, list.incomplete, shown, 0, 0, list.width)
    }

    // What can be made of the value before the dot at [start], as `items.for` a loop.
    private fun postfixes(start: Int, caret: Int): List<CompletionItem> = postfixUses(start, caret).map {
        CompletionItem(it.postfix.name, it.postfix.example, SNIPPET_KIND, it.postfix.name, null, POSTFIX_SORT, it.postfix.name)
    }

    private fun postfixUses(start: Int, caret: Int): List<PostfixUse> {
        val rope = document.rope
        if (start == 0 || caret <= start || rope[start - 1] != '.' || inCommentOrString(start - 1)) return emptyList()
        return Postfixes.at(currentHighlighter(), start - 1, caret)
    }

    // After typing: the list follows the name, a trigger character (`.`) opens it, and so does
    // the first letter of a name, as in IntelliJ: `fu` lists `fun` without Ctrl+Space.
    private fun afterTyping(text: String) {
        scheduleAutoImport()
        val signatureTriggers = language?.capabilities?.signatureTriggers ?: emptySet()
        if (text.length == 1 && text[0] in signatureTriggers || parameterInfo != null) showParameterInfo(explicit = false)
        val open = completion
        val triggers = language?.capabilities?.completionTriggers ?: emptySet()
        val namePart = text.isNotEmpty() && text.all { isNamePart(it) }
        if (!namePart) askAgainAt = -1
        when {
            open != null && namePart -> {
                completion = filtered(open)
                // Incomplete: the server may know more for the longer name, also when nothing
                // of its first answer matches any more.
                if (open.incomplete) showCompletion(explicit = false)
            }
            // The answer for the name so far is on its way, or came back incomplete and empty.
            namePart && (completionJob?.isActive == true || askAgainAt >= 0 && nameStart(document.primary.head) == askAgainAt) ->
                showCompletion(explicit = false)
            text.length == 1 && text[0] in triggers -> {
                closeCompletion()
                showCompletion(explicit = false)
            }
            open == null && startsName(text) -> showCompletion(explicit = false)
            open != null -> closeCompletion()
        }
    }

    // Whether [text], just typed, is the first character of a name in code: not a digit (a
    // number), not inside a comment or a string, and with one caret. Only the first, so that a
    // list closed with Escape stays closed for the rest of the name.
    private fun startsName(text: String): Boolean {
        if (text.length != 1 || !(text[0].isLetter() || text[0] == '_')) return false
        if (document.selections.size > 1) return false
        val caret = document.primary.head
        if (caret == 0 || nameStart(caret) != caret - 1) return false
        return !inCommentOrString(caret - 1)
    }

    // The highlighter's tokens of the line say what [offset] is in; it follows every edit
    // (`onTextChange`), so it knows the character just typed.
    private fun inCommentOrString(offset: Int): Boolean {
        if (highlighterFor !== tokenizer) return false
        val rope = document.rope
        if (highlighter.rope !== rope) return false
        val line = rope.lineOf(offset)
        val column = offset - rope.lineStart(line)
        val tokens = typedTokens
        highlighter.tokens(line, tokens)
        for (i in 0 until tokens.count) {
            if (column >= tokens.start(i) && column < tokens.end(i)) {
                val kind = tokens.kind(i)
                return kind == TokenKind.Comment || kind == TokenKind.String
            }
        }
        return false
    }

    private val typedTokens = Tokens()

    /** Closes the completion list, and stops waiting for one. */
    fun closeCompletion() {
        completionJob?.cancel()
        completionJob = null
        askAgainAt = -1
        if (completion != null) completion = null
    }

    // Takes [item]: its edit (stretched to the caret, over what was typed since it was asked
    // for) or its text in place of the name, and its other edits (an import), as one step.
    private fun accept(item: CompletionItem, list: Completion) {
        // What the keyboard composes becomes text first, and the keyboard forgets it, so that
        // it does not put the word back over the proposal.
        if (document.isComposing) lastWindow?.endComposition()
        closeCompletion()
        if (item.kind == SNIPPET_KIND && item.sortText == TEMPLATE_SORT) {
            Templates.find(tokenizer, item.label)?.let { expand(it, list.start, document.primary.head) }
            return
        }
        if (item.kind == SNIPPET_KIND && item.sortText == POSTFIX_SORT) {
            postfixUses(list.start, document.primary.head).firstOrNull { it.postfix.name == item.label }?.let { expand(it) }
            return
        }
        val rope = document.rope
        val caret = document.primary.head
        val edit = item.edit
        val from = if (edit != null) rope.offsetOf(edit.range.start) else list.start
        val to = maxOf(caret, if (edit != null) rope.offsetOf(edit.range.end) else caret)
        val expansion = item.snippet?.let {
            val line = rope.lineOf(from)
            ServerSnippet.expand(it, rope.line(line).takeWhile { c -> c == ' ' || c == '\t' }, document.indentUnit, Generate.lineBreakOf(rope))
        }
        val text = expansion?.text ?: edit?.newText ?: item.insertText
        // What the other edits add before the name moves where the caret ends.
        var shift = 0
        for (other in item.additionalEdits) {
            val range = rope.offsetsOf(other.range)
            if (range.last < from) shift += other.newText.length - (range.last + 1 - range.first)
        }
        document.applyEdits(listOf(TextEdit(LspRange(rope.positionOf(from), rope.positionOf(to)), text)) + item.additionalEdits)
        snippet?.moveBy(shift)
        val at = from + shift
        if (expansion != null && expansion.stops.isNotEmpty()) {
            visit(expansion.stops.map { (at + it.first)..(at + it.last) }, at + expansion.end)
        } else {
            // A template that is being filled in goes on: this was written into one of its places.
            document.setCaret(at + (expansion?.end ?: text.length))
            if (expansion == null) intoParentheses(item)
        }
        // Between the parentheses of a call: what goes there, as IntelliJ shows it.
        if (item.takesArguments) showParameterInfo(explicit = false)
        refresh(reveal = true)
        if (item.additionalEdits.isEmpty()) askForImport(item, rope, from, text)
        // The server's own step: `kotlin-lsp` edits nothing above (what was typed since the
        // list was asked for is taken out, as the server expects) and inserts the name now.
        val command = item.command ?: return
        // Two are not for the server but for the editor, by the names VS Code has for them.
        if (command.command == "editor.action.triggerSuggest") return showCompletion(explicit = false)
        if (command.command == "editor.action.triggerParameterHints") return showParameterInfo(explicit = false)
        val lsp = language ?: return
        launch {
            val before = document.version
            try {
                lsp.executeCommand(command)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                return@launch
            }
            if (document.version != before) intoParentheses(item)
            refresh(reveal = true)
        }
    }

    // Asks for the import that [item] needs, from a server that tells it only for the chosen
    // proposal, and adds it to the same step for undo. The name is there at once: it stands at
    // [from] in place of what was typed, and before it the text is still that of [rope], which
    // the server's edits are about.
    private fun askForImport(item: CompletionItem, rope: Rope, from: Int, text: String) {
        val lsp = language ?: return
        if (item.json == null || !lsp.capabilities.resolveCompletion) return
        launch {
            val edits = try {
                lsp.resolve(item).additionalEdits
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                return@launch
            }
            if (edits.isEmpty() || language !== lsp) return@launch
            // Undone or typed over meanwhile, or an edit behind the name, whose place moved.
            val now = document.rope
            if (now.length < from + text.length || now.substring(from, from + text.length) != text) return@launch
            if ((rope.sharedEnds(now) ushr 32).toInt() < from) return@launch
            val (ranges, texts) = rangesOf(rope, edits)
            if (ranges.any { it.last >= from }) return@launch
            if (document.isComposing) lastWindow?.endComposition()
            val length = now.length
            document.addToLastStep(ranges, texts)
            snippet?.moveBy(document.rope.length - length)
            refresh()
        }
    }

    // A call that takes arguments ends with the caret between its parentheses, as in IntelliJ.
    private fun intoParentheses(item: CompletionItem) {
        if (!item.takesArguments || document.selections.size > 1) return
        val caret = document.primary.head
        val rope = document.rope
        if (caret >= 2 && rope[caret - 2] == '(' && rope[caret - 1] == ')') document.setCaret(caret - 1)
    }

    /** Takes the selected proposal of the completion list, as Enter does; false when none is open. */
    fun acceptCompletion(): Boolean {
        val list = completion ?: return false
        accept(list.shown[list.selected], list)
        return true
    }

    /**
     * Asks the server whether the name at [offset] can be renamed and opens a field for the new
     * name there, as Shift+F6 does; a note says why when it cannot. Without a server names that
     * only a function knows can be ([RenameLocal]).
     */
    fun startRename(offset: Int = document.primary.head) {
        if (readOnly) return
        val lsp = language ?: return renameLocal(offset)
        hideHover()
        closeCompletion()
        launch {
            val target = try {
                lsp.prepareRename(offset)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (refused: LspException) {
                note(refused.message ?: "Cannot rename this", offset)
                return@launch
            } catch (failure: Exception) {
                null
            }
            if (target == null) {
                note("Cannot rename this", offset)
                return@launch
            }
            val (range, name) = target
            newName = name
            renaming = Renaming(spotAt(range.first), offset, range, document.rope.substring(range.first, range.last + 1))
        }
    }

    private fun renameLocal(offset: Int) {
        // Renaming needs to know which places mean the same thing; a search by name does not.
        if (!RenameLocal.knows(tokenizer)) {
            if (declared != null) note("Rename needs a language server, and none runs for this file", offset)
            return
        }
        hideHover()
        closeCompletion()
        val found = RenameLocal(currentHighlighter()).at(offset)
        val range = found.range
        val why = found.refusal
        if (range == null || why != null) return note(why ?: "Cannot rename this", offset)
        newName = found.name
        renaming = Renaming(spotAt(range.first), offset, range, found.name, found)
    }

    // Puts [name] wherever the name of [rename] means the same, unless other files say it too.
    private fun finishRename(rename: Renaming, local: LocalRename, name: String) {
        // The field says why, and stays for another one.
        if (local.problem(name) != null) return
        renaming = null
        val doc = document
        val rope = doc.rope
        val function = local.function
        launch {
            val others = if (function == null) emptyList() else saying?.invoke(function, local.name).orEmpty()
            if (others.isNotEmpty()) {
                val where = others.first() + if (others.size > 1) " and ${others.size - 1} more" else ""
                note("$where calls $function and says ${local.name}: only a language server can rename that", rename.offset)
                return@launch
            }
            // Something was typed while the project was looked through.
            if (document !== doc || doc.rope !== rope) return@launch note("The file has changed, rename again", doc.primary.head)
            val edits = local.edits(name)
            doc.replaceRanges(edits.map { it.start until it.end }, edits.map { it.text })
            refresh(reveal = true)
        }
    }

    /** Whether the rename field is open. */
    val renameOpen: Boolean get() = renaming != null

    /** Types [name] into the rename field, as a test or a person does. */
    fun typeNewName(name: String) {
        newName = name
    }

    /** Renames to what the field holds, as Enter in it does: the server's edits, in every file it names. */
    fun finishRename() {
        val rename = renaming ?: return
        val name = newName.trim()
        val local = rename.local
        if (local != null && name.isNotEmpty() && name != rename.old) return finishRename(rename, local, name)
        renaming = null
        val lsp = language ?: return
        if (name.isEmpty() || name == rename.old) return
        launch {
            val edit = try {
                lsp.rename(rename.offset, name)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (refused: LspException) {
                note(refused.message ?: "Cannot rename to $name", rename.offset)
                return@launch
            } catch (failure: Exception) {
                null
            }
            if (edit == null || edit.isEmpty) {
                note("Nothing to rename", rename.offset)
                return@launch
            }
            applyWorkspaceEdit(edit, lsp)?.let { note("Could not rename everywhere$it", rename.offset) }
            refresh(reveal = true)
        }
    }

    // Makes [edit] in every file it names, through the IDE, or in this one without it; returns what onWorkspaceEdit does.
    private suspend fun applyWorkspaceEdit(edit: WorkspaceEdit, lsp: LspDocument): String? {
        val apply = onWorkspaceEdit
        if (apply != null) return apply(edit)
        edit.changes[lsp.uri]?.let { document.applyEdits(it) }
        return null
    }

    // -----------------------------------------------------------------------------------------
    // Generate (Alt+Insert) and live templates
    // -----------------------------------------------------------------------------------------

    /** Whether Generate's menu, or its list of members, is open. */
    val pickerOpen: Boolean get() = picker != null

    /** The rows of Generate's menu or list, with a tick before each ticked member (`[x] Name`). */
    fun pickerRows(): List<String> = picker?.let { p -> p.rows.mapIndexed { i, row -> p.checks?.let { (if (it[i]) "[x] " else "[ ] ") + row } ?: row } } ?: emptyList()

    /** Takes the picker's row [index], as a click on it does: a menu runs it, a list ticks it. */
    fun pickRow(index: Int) {
        val p = picker ?: return
        if (p.checks == null) {
            picker = null
            p.done(listOf(index))
        } else {
            picker = p.toggle(index).select(index)
        }
    }

    /** Ends the picker as Enter does: the menu's chosen row, or the list's ticked members. */
    fun confirmPicker() {
        val p = picker ?: return
        picker = null
        p.done(p.ticked)
    }

    /** The code that Generate's dialog would make of what is ticked now, as it shows it; `null` while it is closed. */
    val generatePreview: String? get() = picker?.code

    /**
     * Opens Generate's menu for the class at the caret, as Alt+Insert does in IntelliJ, Rider
     * and CLion; a dialog then asks which fields and properties it is made from. C#: a
     * constructor, the protected one EF Core needs, properties for fields, Equals and
     * GetHashCode, ToString, and in a DbContext its DbSet properties. Kotlin: a secondary
     * constructor, equals and hashCode, toString. Java: the same, getters and setters. C++: a
     * constructor, getters and setters, the equality operators and `operator<<`. Elsewhere a
     * note says so.
     */
    fun showGenerate() {
        if (readOnly) return
        val caret = document.primary.head
        hideHover()
        closeCompletion()
        val language = importLanguage
        if (language == null || !generates()) {
            note("Generate knows classes of Java, C#, Kotlin and C++", caret)
            return
        }
        val cls = classAt(document.rope, caret)
        if (cls == null) {
            note("No class here", caret)
            return
        }
        val unit = document.indentUnit
        val items = ArrayList<Pair<String, () -> Unit>>()
        val all = cls.members.map { !it.isStatic }
        fun offer(title: String, ticked: List<Boolean> = all, make: (CsClass, Rope, Int, List<CsMember>) -> Generated) {
            items += title to { chooseMembers(title, cls, ticked, make = make) }
        }
        when (language) {
            // A static class has no objects: nothing to construct, compare or print.
            ImportLanguage.CSharp -> if (!cls.isStatic) {
                items += "Constructor" to { chooseConstructor(cls) }
                // EF Core makes classes, and a struct cannot have a protected constructor.
                if (cls.constructors.none { it.isEmpty() } && !cls.isStruct) {
                    items += "Constructor for EF Core" to { generate { c, rope, at -> Generate.efConstructor(rope, c, unit, at) } }
                }
                val bare = cls.members.filter { Generate.propertyName(it, cls) != null }
                if (bare.isNotEmpty()) {
                    items += "Properties" to { chooseMembers("Properties", cls, bare.map { true }, bare) { c, rope, at, m -> Generate.properties(rope, c, m, false, unit, at) } }
                    items += "Read-only properties" to { chooseMembers("Read-only properties", cls, bare.map { true }, bare) { c, rope, at, m -> Generate.properties(rope, c, m, true, unit, at) } }
                }
                offer("Equals and GetHashCode") { c, rope, at, m -> Generate.equality(rope, c, m, unit, at) }
                offer("ToString") { c, rope, at, m -> Generate.toStringOf(rope, c, m, unit, at) }
                if (cls.baseClass == "DbContext") items += "DbSet properties" to { chooseEntities(cls) }
            }
            ImportLanguage.Kotlin -> {
                // Nobody constructs an object, and an enum's entries are its constructors' callers.
                if (!cls.hasPrimaryParameters && !cls.isObject && !cls.isEnum) {
                    val settable = cls.members.map { it.mutable && it.type.isNotEmpty() }
                    offer("Secondary constructor", settable) { c, rope, at, m -> Generate.kotlinConstructor(rope, c, m, unit, at) }
                }
                if (!cls.isData) {
                    // An enum's equals and hashCode are final, and an object is equal to itself alone.
                    if (!cls.isEnum && !cls.isObject) offer("equals() and hashCode()") { c, rope, at, m -> Generate.kotlinEquality(rope, c, m, unit, at) }
                    offer("toString()") { c, rope, at, m -> Generate.kotlinToString(rope, c, m, unit, at) }
                }
            }
            ImportLanguage.Java -> {
                // An enum without a `;` after its entries has no place for a member.
                val open = !cls.isEnum || cls.lastFieldEnd >= 0
                val own = cls.members.filter { !it.isStatic }
                if (open && !cls.isData) {
                    items += "Constructor" to { chooseConstructor(cls) }
                    val get = cls.members.filter { Generate.javaGetterName(it) !in cls.methods }
                    val set = cls.members.filter { it.mutable && Generate.javaSetterName(it) !in cls.methods }
                    fun accessors(title: String, of: List<CsMember>, getters: Boolean, setters: Boolean) {
                        if (of.isEmpty()) return
                        items += title to { chooseMembers(title, cls, of.map { !it.isStatic }, of) { c, rope, at, m -> Generate.javaAccessors(rope, c, m, getters, setters, unit, at) } }
                    }
                    accessors("Getter", get, getters = true, setters = false)
                    accessors("Setter", set, getters = false, setters = true)
                    accessors("Getter and Setter", cls.members.filter { it in get || it in set }.takeIf { set.isNotEmpty() && get.isNotEmpty() }.orEmpty(), getters = true, setters = true)
                }
                if (!cls.isEnum && "equals" !in cls.methods) items += "equals() and hashCode()" to { chooseJavaEquality(cls, own) }
                if (open && "toString" !in cls.methods) {
                    items += "toString()" to { chooseMembers("toString()", cls, own.map { true }, own) { c, rope, at, m -> Generate.javaToString(rope, c, m, unit, at) } }
                }
            }
            else -> {
                offer("Constructor", cls.members.map { !it.isStatic && !it.hasInitializer }) { c, rope, at, m -> Generate.cppConstructor(rope, c, m, unit, at) }
                offer("Getter") { c, rope, at, m -> Generate.cppAccessors(rope, c, m, true, false, unit, at) }
                offer("Setter", cls.members.map { it.mutable }) { c, rope, at, m -> Generate.cppAccessors(rope, c, m, false, true, unit, at) }
                offer("Getter and Setter") { c, rope, at, m -> Generate.cppAccessors(rope, c, m, true, true, unit, at) }
                offer("Equality operators") { c, rope, at, m -> Generate.cppEquality(rope, c, m, unit, at) }
                offer("Stream output operator") { c, rope, at, m -> Generate.cppStreamOutput(rope, c, m, unit, at) }
            }
        }
        if (items.isEmpty()) {
            note("Nothing to generate here", caret)
            return
        }
        picker = Picker(spotAt(caret), "Generate", items.map { it.first }, null, 0) { picked -> items[picked.first()].second() }
    }

    // The class at [offset] as the file's language reads it.
    private fun classAt(rope: Rope, offset: Int): CsClass? = when (importLanguage) {
        ImportLanguage.CSharp -> CSharpCode.classAt(rope, offset)
        ImportLanguage.Kotlin -> KotlinCode.classAt(rope, offset)
        ImportLanguage.Java -> JavaCode.classAt(rope, offset)
        ImportLanguage.Cpp -> CppCode.classAt(rope, offset)
        else -> null
    }

    // Asks which of [members] of [cls], [ticked] as given, [title] is made from, and makes it.
    private fun chooseMembers(
        title: String, cls: CsClass, ticked: List<Boolean>, members: List<CsMember> = cls.members,
        make: (CsClass, Rope, Int, List<CsMember>) -> Generated,
    ) {
        if (members.isEmpty()) {
            generate { c, rope, at -> make(c, rope, at, emptyList()) }
            return
        }
        // By name: the class is read again when it is made.
        fun chosen(picked: List<Int>): (CsClass, Rope, Int) -> Generated =
            { c, rope, at -> make(c, rope, at, picked.mapNotNull { i -> c.members.firstOrNull { it.name == members[i].name } }) }
        val rows = members.map { if (it.type.isEmpty()) it.name else "${it.name}: ${it.type}" }
        picker = Picker(spotAt(document.primary.head), title, rows, ticked, 0, cls.name, { made(chosen(it))?.text }) { generate(chosen(it)) }
    }

    // A constructor of C# and Java also hands on the base class's parameters: those of its
    // longest constructor, wherever in the project it is.
    private fun chooseConstructor(cls: CsClass) {
        launch {
            val base = if (cls.baseClass == null) emptyList() else {
                classesOfProject().firstOrNull { it.name == cls.baseClass }?.constructors?.maxByOrNull { it.size } ?: emptyList()
            }
            if (importLanguage == ImportLanguage.Java) {
                // A `final` field with a value has it for good.
                val settable = cls.members.filter { !it.isStatic && (it.mutable || !it.hasInitializer) }
                chooseMembers("Constructor", cls, settable.map { !it.hasInitializer }, settable) { c, rope, at, m ->
                    Generate.javaConstructor(rope, c, m, base, document.indentUnit, at)
                }
                return@launch
            }
            chooseMembers("Constructor", cls, Generate.preselected(cls.members)) { c, rope, at, m -> Generate.constructor(rope, c, m, base, document.indentUnit, at) }
        }
    }

    // equals and hashCode of Java, which ask the superclass as well where one of the project
    // above [cls] has an equals: what that compares belongs to the object too.
    private fun chooseJavaEquality(cls: CsClass, members: List<CsMember>) {
        launch {
            val classes = if (cls.baseClass == null) emptyList() else classesOfProject()
            val above = generateSequence(classes.firstOrNull { it.name == cls.baseClass }) { c -> classes.firstOrNull { it.name == c.baseClass } }.take(8)
            val callSuper = above.any { "equals" in it.methods }
            chooseMembers("equals() and hashCode()", cls, members.map { true }, members) { c, rope, at, m ->
                Generate.javaEquality(rope, c, m, callSuper, document.indentUnit, at)
            }
        }
    }

    // [projectClasses], or none where they cannot be read.
    private suspend fun classesOfProject(): List<CsClass> = try {
        projectClasses()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        emptyList()
    }

    // The DbSet properties of a DbContext: every class of the project but those it has a set
    // of already, the ones with an `Id` ticked.
    private fun chooseEntities(cls: CsClass) {
        launch {
            val classes = classesOfProject()
            val existing = cls.members.map { it.type }.toSet()
            // What a DbSet can be of: a class of its own, not static, not generic, not a struct.
            val entities = classes.filter {
                it.name != cls.name && it.baseClass != "DbContext" && "DbSet<${it.name}>" !in existing &&
                    !it.isStatic && !it.isStruct && !it.isNested && it.typeParameters.isEmpty()
            }.distinctBy { it.name }.sortedBy { it.name }
            if (entities.isEmpty()) {
                note("No classes for a DbSet", document.primary.head)
                return@launch
            }
            fun sets(picked: List<Int>): (CsClass, Rope, Int) -> Generated =
                { c, rope, at -> Generate.dbSets(rope, c, picked.map { entities[it].name }, document.indentUnit, at) }
            picker = Picker(
                spotAt(document.primary.head), "DbSet properties", entities.map { it.name },
                // Ticked: the classes with a key of their own, or one from a base class that
                // gets no set itself (`Entity<TKey>`); a class under a ticked one shares its set.
                entities.map { e ->
                    e.members.any { it.name == "Id" } ||
                        entities.none { it.name == e.baseClass } && generateSequence(e) { c -> classes.firstOrNull { it.name == c.baseClass && it !== c } }
                            .take(8).any { c -> c.members.any { it.name == "Id" } }
                }, 0, cls.name, { made(sets(it))?.text },
            ) { generate(sets(it)) }
        }
    }

    // What [make] generates for the class at the caret, as the text is now.
    private fun made(make: (CsClass, Rope, Int) -> Generated): Generated? {
        val caret = document.primary.head
        return make(classAt(document.rope, caret) ?: return null, document.rope, caret)
    }

    // Puts what [make] generates into the text, as one step.
    private fun generate(make: (CsClass, Rope, Int) -> Generated) {
        val doc = document
        val made = made(make) ?: return
        doc.replaceRanges(listOf(made.start until made.end), listOf(made.text))
        doc.setCaret(made.start + made.caret)
        refresh(reveal = true)
        // What the code uses gets its imports: HashCode in C#, Objects in Java, std::ostream in C++.
        typedFrom = doc.rope.lineOf(made.start)
        typedTo = doc.rope.lineOf(minOf(doc.rope.length, made.start + made.text.length))
        if (autoImport) launch { addUnambiguousImports(importsOfProject(), anyName = true) }
    }

    // Generate's menu over the code.
    private fun pickerBox(box: Div, p: Picker) {
        val palette = theme.palette
        box.apply {
            id("generate")
            col(); p(4.px); minW(240.px)
            bg(palette.surface); border(1.px); borderColor(palette.border); rounded(6.px); shadowMd()
            fontFamily("sans-serif"); textSize(12.px)
            role(Role.List); label(p.title)
            text(p.title) { px(6.px); py(4.px); textColor(palette.textMuted); semibold() }
            for ((i, row) in p.rows.withIndex()) {
                div {
                    id("pick-$i")
                    row(); itemsCenter(); gap(8.px); h((if (windowSizeClass() == SizeClass.Compact) 40f else 24f).px); px(6.px); rounded(4.px); cursorPointer(); keepFocus()
                    role(Role.MenuItem); label(row)
                    if (i == p.selected) bg(palette.selection) else hover { bg(palette.surfaceHover) }
                    text(row) { textColor(palette.text); maxLines(1); shrink0() }
                    onClick { pickRow(i) }
                }
            }
        }
    }

    // The dialog that asks for the members to generate with, a box each, over the code they make.
    private fun membersDialog(box: Div, p: Picker?, colors: CodeColors) {
        box.dialog(p != null, onClose = { picker = null }, title = p?.title, style = {
            val size = windowSize()
            id("generateMembers")
            w(min(DIALOG_WIDTH, size.width - 32f).px); maxW(DIALOG_WIDTH.px); maxH((size.height - 32f).px)
            fontFamily("sans-serif"); textSize(theme.metrics.fontSize)
        }) {
            val checks = p?.checks ?: return@dialog
            val palette = theme.palette
            val phone = windowSizeClass() == SizeClass.Compact
            // Enter makes it wherever the focus is among the rows; on a button it presses that.
            div {
                id("generateRows")
                col(); minH(72.px); maxH(DIALOG_ROWS_HEIGHT.px); shrink(1f); overflowYScroll(); p(4.px)
                border(1.px); borderColor(palette.border); rounded(6.px)
                role(Role.List); label("Fields and properties of ${p.owner}")
                onKeyDown { event ->
                    val m = event.modifiers
                    when {
                        event.key == Keys.Up -> event.window.focusPrevious()
                        event.key == Keys.Down -> event.window.focusNext()
                        event.key == "a" && m.primary && !m.shift && !m.alt -> picker = picker?.let { now -> now.all(now.checks.orEmpty().any { !it }) }
                        event.key == Keys.Enter -> confirmPicker()
                        else -> event.propagate()
                    }
                }
                text(p.owner) { px(6.px); py(4.px); textSize(12.px); medium(); textColor(palette.textMuted) }
                for ((i, row) in p.rows.withIndex()) {
                    div {
                        id("pick-$i")
                        row(); itemsCenter(); gap(8.px); h((if (phone) 44f else 26f).px); shrink0(); px(6.px); rounded(4.px); cursorPointer()
                        role(Role.Checkbox); label(row); checked(checks[i])
                        if (i == p.selected) autoFocus() else focusable()
                        hover { bg(palette.surfaceHover) }
                        focusVisible { bg(palette.selection) }
                        div {
                            row(); center(); size(16.px); shrink0(); rounded(4.px); border(1.px)
                            borderColor(if (checks[i]) palette.accent else palette.borderStrong)
                            if (checks[i]) {
                                bg(palette.accent)
                                icon(Icons.Check) { size(12.px); stroke(3f); color(palette.onAccent) }
                            }
                        }
                        text(row) { fontFamily(MONOSPACE); textSize(13.px); maxLines(1); ellipsis(); minW(0.px) }
                        onClick { pickRow(i) }
                    }
                }
            }
            val made = p.code?.trim('\n', '\r')
            if (made != null) div {
                id("generatePreview")
                col(); minH(0.px); maxH(DIALOG_PREVIEW_HEIGHT.px); shrink(1f); overflowYScroll(); overflowXScroll(); p(8.px)
                bg(palette.window); rounded(6.px); fontFamily(MONOSPACE); textSize(12.px); textColor(colors.text)
                label("The code it makes")
                val rope = Rope.of(made.replace("\r\n", "\n").trimIndent())
                val lines = Highlighter(rope, tokenizer)
                val tokens = Tokens()
                val pieces = StringBuilder()
                for (line in 0 until rope.lineCount) div {
                    row(); shrink0(); h(18.px)
                    addPieces(this, lines.tokens(line, tokens), tokens, colors, tabSize, pieces)
                }
            }
            div {
                row(); itemsCenter(); gap(8.px); wrap()
                val every = checks.all { it }
                button(if (every) "Select none" else "Select all", ButtonVariant.Ghost) { id("pick-all"); onClick { picker = picker?.all(!every) } }
                spacer()
                button("Cancel") { id("pick-cancel"); onClick { picker = null } }
                button("OK", ButtonVariant.Primary) { id("pick-ok"); onClick { confirmPicker() } }
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // The menu of the right mouse button
    // -----------------------------------------------------------------------------------------

    /** Whether the menu that the right mouse button opens in the code is open. */
    val codeMenuOpen: Boolean get() = menuAt != null

    // As in IntelliJ the caret goes to the press, unless that is in the selection, which the menu then means.
    private fun openCodeMenu(event: MouseEvent) {
        remember(event)
        endTouchToolbar()
        hideHover()
        closeCompletion()
        picker = null
        if (document.isComposing) event.window.endComposition()
        // The right button moves no focus, and the menu gives it back to the code.
        focus.focus()
        if (event.position == rightPress) {
            val offset = offsetAt(event)
            if (document.selections.none { !it.isEmpty && offset in it.start..it.end }) document.setCaret(offset)
            menuAt = event.position
        } else {
            // Shift+F10, where the program has no other use for it: at the caret.
            menuAt = caretRect(document.primary.head, event.bounds)?.let { Point(it.x, it.y + it.height) } ?: event.position
        }
        rightPress = null
        refresh()
    }

    private fun codeMenu(box: Div) {
        val at = menuAt
        box.contextMenu(at, onClose = { menuAt = null }, style = {
            id("codeMenu"); minW(260.px); fontFamily("sans-serif"); textSize(theme.metrics.fontSize)
        }) {
            if (at == null) return@contextMenu
            val selected = document.selections.any { !it.isEmpty }
            val named = language != null || declared != null
            fun MenuScope.command(action: Action, label: String = action.label, enabled: Boolean = true, mnemonic: Char? = null, run: () -> Unit) =
                item(label, keysOf(action).ifEmpty { null }, enabled, mnemonic = mnemonic, onSelect = run)
            fun MenuScope.edits(command: EditCommand, label: String = EditAction(command).label, mnemonic: Char? = null) =
                command(EditAction(command), label, mnemonic = mnemonic) { edit(command) }
            if (!readOnly) {
                edits(EditCommand.ShowActions, mnemonic = 'a')
                separator()
                item("Cut", CUT_KEYS, selected, mnemonic = 't') {
                    lastWindow?.clipboardText = document.cut()
                    refresh(reveal = true)
                }
            }
            item("Copy", COPY_KEYS, selected, mnemonic = 'c') { lastWindow?.clipboardText = document.copy() }
            if (!readOnly) item("Paste", PASTE_KEYS, !lastWindow?.clipboardText.isNullOrEmpty(), mnemonic = 'p') {
                lastWindow?.clipboardText?.let { document.paste(it) }
                scheduleAutoImport()
                refresh(reveal = true)
            }
            val compare = onCompareClipboard
            if (compare != null) command(CompareWithClipboard, enabled = !lastWindow?.clipboardText.isNullOrEmpty(), mnemonic = 'o') { lastWindow?.clipboardText?.let(compare) }
            if (named) {
                separator()
                item("Go to declaration", DECLARATION_KEYS, mnemonic = 'd') { goToDeclaration() }
                if (findsImplementations) command(GoToImplementation, mnemonic = 'i') { goToImplementation() }
                if (findsTypes) command(GoToType, mnemonic = 'y') { goToType() }
                if (findsCalls) command(ShowCallHierarchy, mnemonic = 'h') { showCallHierarchy() }
                if (findsTypeHierarchy) command(ShowTypeHierarchy, mnemonic = 'e') { showTypeHierarchy() }
                command(FindUsages, mnemonic = 'u') { findUsages() }
                if (!readOnly && (language != null || RenameLocal.knows(tokenizer))) command(RenameSymbol, "Rename…", mnemonic = 'r') { startRename() }
            }
            if (!readOnly) {
                separator()
                if (generates()) edits(EditCommand.Generate, mnemonic = 'g')
                if (SurroundWith.of(tokenizer).isNotEmpty()) edits(EditCommand.SurroundWith, mnemonic = 's')
                if (unwrappings().isNotEmpty()) edits(EditCommand.Unwrap, mnemonic = 'w')
                if (ExtractVariable.knows(tokenizer)) {
                    edits(EditCommand.ExtractVariable, mnemonic = 'v')
                    if (ExtractMethod.knows(tokenizer)) edits(EditCommand.ExtractMethod, mnemonic = 'm')
                    edits(EditCommand.InlineVariable, mnemonic = 'n')
                }
                edits(EditCommand.Reformat, mnemonic = 'f')
                if (tokenizer.lineComment != null || tokenizer.blockComment != null) edits(EditCommand.LineComment, mnemonic = 'l')
            }
            separator()
            val marked = document.rope.lineOf(document.primary.head) in document.bookmarks
            edits(EditCommand.ToggleBookmark, if (marked) "Remove bookmark" else "Add bookmark", mnemonic = 'b')
            val run = onRun
            val place = if (run == null) null else runPlaceAtCaret()
            if (run != null && place != null) {
                separator()
                command(RunAtCaret, "Run ${place.name}") { run(place) }
                val debug = onDebug
                if (debug != null) command(DebugAtCaret, "Debug ${place.name}") { debug(place) }
            }
        }
    }

    /**
     * Opens the list of what can stand around the lines of the selection, or around the caret's
     * line, as Ctrl+Alt+T does in IntelliJ: an `if`, a loop, a `try`. What is chosen is written
     * around them, the lines go in by one step, and Tab goes from one gap to the next.
     */
    fun showSurroundWith() {
        if (readOnly) return
        hideHover()
        closeCompletion()
        val doc = document
        val around = SurroundWith.of(tokenizer)
        val lines = SurroundWith.lines(doc.rope, doc.primary.start, doc.primary.end, currentHighlighter())
        if (around.isEmpty() || lines == null) {
            note(if (around.isEmpty()) "Surround with does not know this language" else "No code here to surround", doc.primary.head)
            return
        }
        // What will be surrounded can be more than was selected.
        doc.select(doc.rope.lineStart(lines.first), doc.rope.lineEnd(lines.last))
        picker = Picker(spotAt(doc.rope.lineStart(lines.first)), "Surround with", around.map { it.name }, null, 0) { picked ->
            val made = SurroundWith.surround(currentHighlighter(), lines, around[picked.first()], doc.indentUnit)
            doc.replaceRanges(made.edits.map { it.start until it.end }, made.edits.map { it.text })
            visit(made.stops, made.caret)
        }
    }

    // What can be taken away around the caret.
    private fun unwrappings(): List<Unwrapping> =
        if (Unwrap.knows(tokenizer)) Unwrap.at(currentHighlighter(), document.primary.head) else emptyList()

    /**
     * Opens the list of the blocks around the caret that can be taken away, as Ctrl+Shift+Delete
     * does in IntelliJ, the innermost first: "Unwrap" leaves what is in one, "Remove" does not.
     */
    fun showUnwrap() {
        if (readOnly) return
        hideHover()
        closeCompletion()
        val doc = document
        val ways = unwrappings()
        if (ways.isEmpty()) {
            note(if (Unwrap.knows(tokenizer)) "Nothing to unwrap here" else "Unwrap does not know this language", doc.primary.head)
            return
        }
        picker = Picker(spotAt(doc.primary.head), "Unwrap or remove", ways.map { it.name }, null, 0) { picked ->
            val edits = ways[picked.first()].edits
            doc.replaceRanges(edits.map { it.start until it.end }, edits.map { it.text })
        }
    }

    /**
     * Makes a variable of the selected expression, or of one around the caret, as Ctrl+Alt+V does in
     * IntelliJ: a list says which where there are several, and then whether the same expression further
     * down in the block becomes the variable as well. A caret stands in each of its names, so that what is typed
     * names it everywhere.
     */
    fun extractVariable() {
        if (readOnly) return
        hideHover()
        closeCompletion()
        val doc = document
        val caret = doc.primary.head
        if (!ExtractVariable.knows(tokenizer)) return note("Extract variable does not know this language", caret)
        val extract = ExtractVariable(currentHighlighter())
        val found = extract.expressions(doc.primary.start, doc.primary.end)
        when {
            found.isEmpty() -> note(if (doc.primary.isEmpty) "No expression here" else "Select a whole expression", caret)
            found.size == 1 -> extractVariable(extract, found[0])
            else -> picker = Picker(spotAt(caret), "Expression", found.map { shortened(it.text) }, null, 0) { picked -> extractVariable(extract, found[picked.first()]) }
        }
    }

    private fun extractVariable(extract: ExtractVariable, expression: Extraction) {
        val doc = document
        val why = extract.refusal(expression)
        if (why != null) return note(why, doc.primary.head)
        fun make(all: Boolean) {
            val made = extract.extract(expression, all)
            doc.replaceRanges(made.edits.map { it.start until it.end }, made.edits.map { it.text })
            doc.selectRanges(made.names)
            refresh(reveal = true)
        }
        val count = extract.occurrences(expression).size
        if (count == 1) return make(all = false)
        doc.select(expression.from, expression.until)
        picker = Picker(spotAt(expression.from), "Extract variable", listOf("Replace this one only", "Replace all $count"), null, 0) { picked -> make(all = picked.first() == 1) }
    }

    /**
     * Makes a method of the selected lines or the selected expression, or of an expression around the caret, as
     * Ctrl+Alt+M does in IntelliJ: it is given the variables that the code uses, gives back the one that the lines
     * below need, and stands behind the method around it. A caret stands in both of its names; Tab and Enter
     * go on to the types that nobody knows, and then behind the call.
     */
    fun extractMethod() {
        if (readOnly) return
        hideHover()
        closeCompletion()
        val doc = document
        val caret = doc.primary.head
        if (!ExtractMethod.knows(tokenizer)) {
            return note("Extract method does not know this language" + if (language != null) "; ${KeySequence.parse("alt-enter").label()} asks the language server" else "", caret)
        }
        val known = KnownDeclarations(inlayHints, if (declared == null) null else HashMap())
        val extract = ExtractMethod(currentHighlighter(), doc.indentUnit, known)
        val found = extract.candidates(doc.primary.start, doc.primary.end)
        when {
            found.isEmpty() -> note(if (doc.primary.isEmpty) "No expression here" else "Select whole statements or a whole expression", caret)
            found.size == 1 -> extractMethod(extract, known, found[0])
            else -> picker = Picker(spotAt(caret), "Expression", found.map { shortened(it.text) }, null, 0) { picked -> extractMethod(extract, known, found[picked.first()]) }
        }
    }

    private fun extractMethod(extract: ExtractMethod, known: KnownDeclarations, code: MethodCode) {
        val doc = document
        fun make() {
            val why = extract.refusal(code)
            if (why != null) return note(why, doc.primary.head)
            val made = extract.extract(code)
            doc.replaceRanges(made.edits.map { it.start until it.end }, made.edits.map { it.text })
            doc.selectRanges(made.names)
            snippet = Snippet(made.gaps.toMutableList(), 0, made.end, doc.rope.length, made.names.sortedBy { it.first })
            refresh(reveal = true)
        }
        val find = declared
        if (find == null || extract.questions(code).isEmpty()) return make()
        val rope = doc.rope
        launch {
            // What a property is of can lead to the next question.
            repeat(QUESTION_ROUNDS) {
                for (name in extract.questions(code)) known.answers?.set(name, find(name).map { it.doc })
            }
            if (document === doc && doc.rope === rope) make()
        }
    }

    // What the project's files and the language server's hints say about the code that becomes a method.
    private class KnownDeclarations(private val hints: InlayHints, val answers: HashMap<String, List<String>>?) : KnownCode {
        override fun typeOf(offset: Int): String? {
            val at = hints.indexFrom(offset)
            if (at >= hints.count || hints.offset(at) != offset || hints.isLeading(at)) return null
            return hints.label(at).trim().removePrefix(":").trim().takeIf { it.isNotEmpty() && '…' !in it && "..." !in it }
        }

        override fun declarationsOf(name: String): List<String>? = if (answers == null) emptyList() else answers[name]
    }

    /**
     * Puts the value of the local variable at the caret where it is used and takes the variable away, as
     * Ctrl+Alt+N does in IntelliJ; at one of several uses a list asks whether only that one, and where
     * a call would be made several times then, it says so first.
     */
    fun inlineVariable() {
        if (readOnly) return
        hideHover()
        closeCompletion()
        val doc = document
        val caret = doc.primary.head
        if (!ExtractVariable.knows(tokenizer)) return note("Inline variable does not know this language", caret)
        val found = InlineVariable(currentHighlighter()).at(caret)
        val why = found.refusal
        if (why != null) return note(why, caret)
        fun put(all: Boolean) {
            val edits = found.edits(all)
            doc.replaceRanges(edits.map { it.start until it.end }, edits.map { it.text })
            refresh(reveal = true)
        }
        if (found.uses == 1 || !found.isAtUse && !found.repeats) return put(all = true)
        val title = if (found.repeats) "Each place works out ${found.name} again" else "Inline ${found.name}"
        val rows = listOfNotNull("This one only".takeIf { found.isAtUse }, "All ${found.uses}, and remove the variable")
        picker = Picker(spotAt(caret), title, rows, null, 0) { picked -> put(all = picked.first() == rows.lastIndex) }
    }

    // [code] on one line, its middle left out where it is long.
    private fun shortened(code: String): String {
        val line = code.replace(SPACES, " ")
        return if (line.length <= EXPRESSION_LENGTH) line else line.take(EXPRESSION_LENGTH / 2) + "…" + line.takeLast(EXPRESSION_LENGTH / 2)
    }

    // Whether Generate knows the file's language.
    private fun generates(): Boolean = importLanguage.let { it != null && it != ImportLanguage.C }

    /**
     * Writes out the live template whose abbreviation is the word before the caret, or the
     * postfix template of that name behind a value, as Tab does in IntelliJ, and goes to its
     * first stop; false when there is none.
     */
    fun expandTemplate(): Boolean {
        val doc = document
        if (readOnly || doc.selections.size > 1 || !doc.primary.isEmpty) return false
        val caret = doc.primary.head
        val start = nameStart(caret)
        if (start >= caret || caret < doc.rope.length && isNamePart(doc.rope[caret])) return false
        val postfix = postfixUses(start, caret).firstOrNull { it.postfix.name == doc.rope.substring(start, caret) }
        if (postfix != null) {
            expand(postfix)
            return true
        }
        if (!templatesAt(start)) return false
        val template = Templates.find(tokenizer, doc.rope.substring(start, caret)) ?: return false
        expand(template, start, caret)
        return true
    }

    // Whether a template can stand where the word at [start] is: in code, as a word of its
    // own. `// for` in a comment, "for" in a string and `items.for` are not abbreviations.
    private fun templatesAt(start: Int): Boolean {
        val rope = document.rope
        if (start > 0 && rope[start - 1] == '.') return false
        return !inCommentOrString(start)
    }

    // Puts [template] in place of the text from [start] to [end] and starts visiting its stops.
    private fun expand(template: Template, start: Int, end: Int) {
        val doc = document
        val rope = doc.rope
        val line = rope.lineOf(start)
        val indent = rope.line(line).takeWhile { it == ' ' || it == '	' }
        val className = classAt(rope, start)?.name ?: "Name"
        val expansion = Templates.expand(template, indent, doc.indentUnit, Generate.lineBreakOf(rope), className)
        doc.replaceRanges(listOf(start until end), listOf(expansion.text))
        visit(expansion.stops.map { (start + it.first)..(start + it.last) }, start + expansion.end)
    }

    private fun expand(postfix: PostfixUse) {
        val doc = document
        val rope = doc.rope
        val indent = rope.line(rope.lineOf(postfix.from)).takeWhile { it == ' ' || it == '\t' }
        val expansion = postfix.expand(indent, doc.indentUnit, Generate.lineBreakOf(rope))
        doc.replaceRanges(listOf(postfix.from until postfix.until), listOf(expansion.text))
        visit(expansion.stops.map { (postfix.from + it.first)..(postfix.from + it.last) }, postfix.from + expansion.end)
    }

    // Starts at the first of the [stops] of what was just written; without one the caret goes to its [end].
    private fun visit(stops: List<IntRange>, end: Int) {
        if (stops.isEmpty()) {
            snippet = null
            document.setCaret(end)
        } else {
            snippet = Snippet(stops.toMutableList(), 0, end, document.rope.length)
            selectStop(stops[0])
        }
        refresh(reveal = true)
    }

    private fun selectStop(stop: IntRange) = document.select(stop.first, stop.last + 1)

    // Tab in a template: to its next stop, or the one before with Shift; past the last, to
    // where the caret ends. What was typed in the stop the caret is in moves the ones after
    // it. False when no template is being filled in, or the caret has left its stop.
    private fun nextStop(back: Boolean): Boolean {
        val s = snippet ?: return false
        val doc = document
        val delta = doc.rope.length - s.length
        if (s.linked.isNotEmpty()) return leaveLinked(s, delta, back)
        val current = s.stops[s.index]
        val grown = current.first..(current.last + delta)
        val caret = doc.primary.head
        if (doc.selections.size > 1 || caret < grown.first || caret > grown.last + 1) {
            snippet = null
            return false
        }
        s.stops[s.index] = grown
        for (i in s.index + 1 until s.stops.size) s.stops[i] = (s.stops[i].first + delta)..(s.stops[i].last + delta)
        s.end += delta
        s.length = doc.rope.length
        val next = if (back) s.index - 1 else s.index + 1
        when {
            next < 0 -> return true
            next >= s.stops.size -> {
                snippet = null
                doc.setCaret(s.end)
            }
            else -> {
                s.index = next
                selectStop(s.stops[next])
            }
        }
        refresh(reveal = true)
        return true
    }

    // From the places that are typed in at once to the first stop behind them.
    private fun leaveLinked(s: Snippet, delta: Int, back: Boolean): Boolean {
        val doc = document
        val places = s.linked
        val grown = delta / places.size
        val carets = doc.selections.map { it.head }.sorted()
        val isLeft = delta % places.size != 0 || carets.size != places.size ||
            places.indices.any { carets[it] !in places[it].first + it * grown..places[it].last + 1 + (it + 1) * grown }
        if (isLeft) {
            snippet = null
            return false
        }
        if (back) return true
        fun moved(offset: Int) = offset + places.count { it.last < offset } * grown
        visit(s.stops.map { moved(it.first)..moved(it.last) }, moved(s.end))
        return true
    }

    /** Whether a live template is being filled in, so that Tab goes to its next stop. */
    val inTemplate: Boolean get() = snippet != null

    /**
     * Puts the caret on the next problem of the file, or the one before when not [forward],
     * round past the end, and shows what it is, as F2 and Shift+F2 do in IntelliJ. Problems
     * on the same place count once. A note says so when the file has none.
     */
    fun goToProblem(forward: Boolean) {
        val doc = document
        val rope = doc.rope
        val caret = doc.primary.head
        val starts = diagnostics.map { rope.offsetsOf(it.range).first.coerceIn(0, rope.length) }.distinct().sorted()
        if (starts.isEmpty()) {
            note("No problems in this file", caret)
            return
        }
        val target = if (forward) starts.firstOrNull { it > caret } ?: starts.first() else starts.lastOrNull { it < caret } ?: starts.last()
        doc.setCaret(target)
        refresh(reveal = true)
        val here = diagnostics.filter { rope.offsetsOf(it.range).first.coerceIn(0, rope.length) == target }
        hoverCard = HoverCard(spotAt(target), here, null)
    }

    /** Whether parameter info is shown. */
    val parameterInfoOpen: Boolean get() = parameterInfo != null

    /** The signatures parameter info shows, the server's best fit first among them. */
    fun parameterSignatures(): List<String> = parameterInfo?.help?.signatures?.map { it.label } ?: emptyList()

    /** The parameter the caret is at, as parameter info shows it in bold, or null. */
    val activeParameter: String?
        get() {
            val help = parameterInfo?.help ?: return null
            val signature = help.signatures[help.active]
            val range = signature.parameters.getOrNull(signature.activeParameter) ?: return null
            return if (range.isEmpty() || range.last >= signature.label.length) null else signature.label.substring(range.first, range.last + 1)
        }

    /**
     * Asks the server for the signatures of the call around the caret and shows them over the
     * line, as Ctrl+P does in IntelliJ, and as typing `(` or `,` does on its own ([explicit]
     * false, which says nothing when there is no call). Open, it follows the caret: a caret
     * that leaves the call closes it.
     */
    fun showParameterInfo(explicit: Boolean = true) {
        val lsp = language
        val caret = document.primary.head
        if (lsp == null || !lsp.capabilities.signatureHelp) {
            if (explicit) note("No parameter info", caret)
            return
        }
        parameterJob?.cancel()
        val version = document.version
        parameterJob = launch {
            val help = try {
                lsp.signatureHelp(caret)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                null
            }
            // Typed on or moved meanwhile: a newer question is on its way.
            if (document.version != version || document.primary.head != caret) return@launch
            if (help == null) {
                closeParameterInfo()
                if (explicit) note("No parameter info", caret)
                return@launch
            }
            val row = document.rowOf(caret)
            val open = parameterInfo
            parameterInfo = ParameterInfo(if (open != null && open.row == row) open.at else spotAt(caret), row, help)
        }
    }

    private fun closeParameterInfo() {
        parameterJob?.cancel()
        parameterJob = null
        if (parameterInfo != null) parameterInfo = null
    }

    // The signatures over the call, one a row, the one that fits with its parameter in bold.
    private fun parameterBox(box: Div, info: ParameterInfo, colors: CodeColors) {
        val palette = theme.palette
        val help = info.help
        box.apply {
            id("parameter-info")
            col(); gap(2.px); px(8.px); py(4.px); maxW(720.px)
            bg(palette.surface); border(1.px); borderColor(palette.border); rounded(6.px); shadowMd()
            fontFamily(MONOSPACE); textSize(12.px)
            role(Role.Text); label("Parameter info")
            for ((i, signature) in help.signatures.take(MAX_SIGNATURES).withIndex()) {
                val label = signature.label
                val range = signature.parameters.getOrNull(signature.activeParameter)?.takeIf { !it.isEmpty() && it.last < label.length }
                val shade = if (i == help.active) palette.text else palette.textMuted
                div {
                    row(); itemsCenter()
                    if (range == null) {
                        text(label) { textColor(shade); maxLines(1) }
                    } else {
                        if (range.first > 0) text(label.substring(0, range.first)) { textColor(shade); shrink0() }
                        text(label.substring(range.first, range.last + 1)) {
                            shrink0(); semibold()
                            if (i == help.active) color(colors.of(TokenKind.Keyword)) else textColor(shade)
                        }
                        if (range.last + 1 < label.length) text(label.substring(range.last + 1)) { textColor(shade); maxLines(1) }
                    }
                }
            }
            help.signatures[help.active].documentation?.let { doc ->
                div { h(1.px); bg(palette.border); my(2.px) }
                text(doc.lineSequence().first()) { textColor(palette.textMuted); fontFamily("sans-serif"); maxLines(2) }
            }
        }
    }

    /** Whether the list of code actions (Alt+Enter) is open. */
    val actionsOpen: Boolean get() = actions != null

    /** The titles of the code actions the list shows, fixes first. */
    fun actionTitles(): List<String> = actions?.items?.map { it.title } ?: emptyList()

    /**
     * Asks the server what it can do at the caret, or for the selection, and lists it, as
     * IntelliJ's Alt+Enter does: fixes for the problems there first, then refactorings. A note
     * says so when there is nothing.
     */
    fun showActions() {
        val lsp = language
        val sel = document.primary
        hideHover()
        closeCompletion()
        if (readOnly) {
            note("No actions here", sel.head)
            return
        }
        actionsJob?.cancel()
        val before = document.version
        actionsJob = launch {
            // The editor's own first: the imports the name at the caret is missing.
            val local = conflictActions() + importActions(sel.head)
            val found = if (lsp == null) emptyList() else try {
                lsp.codeActions(sel.start, sel.end)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                emptyList()
            }
            // Moved or typed on meanwhile: the answer is for another place.
            if (document.version != before || document.primary != sel) return@launch
            val all = local.map { it.first } + found
            if (all.isEmpty()) note("No actions here", sel.head)
            else actions = Actions(spotAt(sel.head), all.take(MAX_ACTIONS), 0, local.toMap())
        }
    }

    /** Runs the code action at [index] of the list, as Enter or a click on it does. */
    fun chooseAction(index: Int) {
        val list = actions ?: return
        val action = list.items.getOrNull(index) ?: return
        actions = null
        list.local[action]?.let { run ->
            run()
            refresh(reveal = true)
            return
        }
        val lsp = language ?: return
        val at = document.primary.head
        launch {
            try {
                val chosen = if (action.needsResolve) lsp.resolve(action) else action
                val edit = chosen.edit
                if (edit != null && !edit.isEmpty) applyWorkspaceEdit(edit, lsp)?.let { note("Could not change every file$it", at) }
                // A command's edits come back as the server's own `workspace/applyEdit`.
                chosen.command?.let { lsp.executeCommand(it) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (refused: LspException) {
                note(refused.message ?: "Could not ${action.title.lowercase()}", at)
            } catch (failure: Exception) {
                note("Could not ${action.title.lowercase()}", at)
            }
            refresh(reveal = true)
        }
    }

    private fun closeActions() {
        actionsJob?.cancel()
        actionsJob = null
        if (actions != null) actions = null
    }

    // The list of code actions: a row each, with what kind it is.
    private fun actionsBox(box: Div, list: Actions, colors: CodeColors) {
        val palette = theme.palette
        box.apply {
            id("actions")
            col(); p(4.px); minW(260.px)
            bg(palette.surface); border(1.px); borderColor(palette.border); rounded(6.px); shadowMd()
            fontFamily("sans-serif"); textSize(12.px)
            role(Role.List); label("Context actions")
            for ((i, item) in list.items.withIndex()) {
                div {
                    id("action-$i")
                    row(); itemsCenter(); gap(8.px); h(24.px); px(6.px); rounded(4.px); cursorPointer(); keepFocus()
                    role(Role.MenuItem); label(item.title)
                    if (i == list.selected) bg(palette.selection) else hover { bg(palette.surfaceHover) }
                    text(if (item.isFix) "!" else "\u2192") {
                        w(14.px); shrink0(); textCenter(); semibold()
                        color(if (item.isFix) colors.of(Severity.Warning) else colors.gutter)
                    }
                    text(item.title) { textColor(palette.text); maxLines(1); shrink0(); if (item.isPreferred) semibold() }
                    spacer()
                    kindLabel(item.kind)?.let { text(it) { textColor(palette.textMuted); textSize(11.px); shrink0(); ml(16.px) } }
                    onClick { chooseAction(i) }
                }
            }
        }
    }

    private fun kindLabel(kind: String?): String? = when {
        kind == null -> null
        kind == "quickfix" || kind.startsWith("quickfix.") -> "Fix"
        kind.startsWith("refactor") -> "Refactor"
        kind.startsWith("source") -> "File"
        else -> null
    }

    /** Asks the server where the name at [offset] is used, as Alt+F7 does; see [onUsages]. */
    fun findUsages(offset: Int = document.primary.head) {
        val lsp = language ?: return findOwnUsages(offset)
        hideHover()
        closeCompletion()
        val (start, end) = document.wordAt(offset)
        val name = document.rope.substring(start, end)
        launch {
            val found = try {
                sayingSo("Looking for $name…", offset) { lsp.references(offset) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                emptyList()
            }
            val show = onUsages
            when {
                found.isEmpty() -> note("No usages of $name found", offset)
                show != null -> show(name, found)
                else -> {
                    val rope = document.rope
                    document.selectRanges(found.filter { it.uri == lsp.uri }.map { rope.offsetsOf(it.range) }.sortedBy { it.first })
                    refresh(reveal = true)
                }
            }
        }
    }

    /** Hides the hover card, and stops waiting to show one. */
    fun hideHover() {
        hoverJob?.cancel()
        hoverJob = null
        hoverRange = null
        if (hoverCard != null) hoverCard = null
    }

    // Leaving the code for the card keeps the card; leaving both hides it.
    private fun hideHoverSoon() {
        if (hoverCard == null) return
        hoverJob?.cancel()
        hoverJob = launch {
            delay(LEAVE_MILLIS)
            if (!pointerInCard) hideHover()
        }
    }

    private fun openPlace(offset: Int) {
        val (path, at) = excerpts?.sourceAt(offset) ?: return
        hideHover()
        onOpenPlace?.invoke(path, at)
    }

    /**
     * Goes to where the code at [offset] is declared, as Ctrl+B and Ctrl+click do: in this
     * file the caret moves there, another file goes to [onNavigate].
     */
    fun goToDeclaration(offset: Int = document.primary.head) {
        // From here the way leads into the file first.
        if (excerpts != null) return openPlace(offset)
        val lsp = language ?: return goToOwnDeclaration(offset)
        hideHover()
        launch {
            val found = try {
                lsp.definition(offset)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                emptyList()
            }
            val target = found.firstOrNull()
            if (target == null) note("Cannot find a declaration to go to", offset) else goTo(target, offset)
        }
    }

    /**
     * Goes to what implements the type or the function at [offset], as Ctrl+Alt+B does; several
     * go to [onImplementations]. Where no server knows them there are still those of a type, from
     * the project's files.
     */
    fun goToImplementation(offset: Int = document.primary.head) {
        val name = nameAt(offset)
        val ask: suspend (LspDocument?) -> List<LspLocation> = { lsp ->
            lsp?.implementation(offset).orEmpty().ifEmpty {
                if (name == null || lsp?.capabilities?.implementation == true && lsp.findsSubtypes) emptyList() else {
                    val type = ownType(name)
                    type?.let { projectTypes?.around(it, HierarchySide.Subtypes) }.orEmpty().map { it.item.location }
                }
            }
        }
        findPlaces(offset, "No implementations of", ask) { name, found ->
            val show = onImplementations
            if (found.size > 1 && show != null) show(name, found) else goTo(found[0], offset)
        }
    }

    /** Called with the clipboard's text to compare the file with it; without it the menu does not offer that. */
    internal var onCompareClipboard: ((String) -> Unit)? = null

    /** Gives the function at [offset] to [onHierarchy], as Ctrl+Alt+H does. */
    fun showCallHierarchy(offset: Int = document.primary.head) {
        val lsp = language ?: return
        showHierarchy(offset, HierarchySide.Callers, "No function to show the calls of", lsp::around) { lsp.callHierarchy(offset).firstOrNull() }
    }

    /** Gives the type at [offset] to [onHierarchy], as Ctrl+H does. */
    fun showTypeHierarchy(offset: Int = document.primary.head) {
        val lsp = language?.takeIf { it.capabilities.typeHierarchy }
        val own = projectTypes
        if (lsp == null && own == null) return
        val name = nameAt(offset)
        val ask: suspend (HierarchyItem, HierarchySide) -> List<Call> = { item, side ->
            // The server knows only the types that it named itself.
            val said = if (lsp == null || item.json == null) null else lsp.around(item, side)
            if (said == null || said.isEmpty() && side == HierarchySide.Subtypes && lsp?.findsSubtypes == false) own?.around(item, side).orEmpty() else said
        }
        showHierarchy(offset, HierarchySide.Subtypes, "No type to show the hierarchy of", ask) {
            lsp?.typeHierarchy(offset)?.firstOrNull() ?: name?.let { ownType(it) }
        }
    }

    // What can be asked about a name in this file: its server knows it, or the project's files are read for it.
    internal val findsUsages: Boolean get() = language != null || written != null && onUsages != null
    internal val findsImplementations: Boolean get() = language?.capabilities?.implementation == true || hasOwnTypes
    internal val findsTypes: Boolean get() = language?.capabilities?.typeDefinition == true
    internal val findsCalls: Boolean get() = language?.capabilities?.callHierarchy == true && onHierarchy != null
    internal val findsTypeHierarchy: Boolean get() = (language?.capabilities?.typeHierarchy == true || hasOwnTypes) && onHierarchy != null

    // Whether the types of this file's language can be read from the project's files.
    private val hasOwnTypes: Boolean get() = projectTypes != null && TypeHeaders.reads(tokenizer)

    private suspend fun ownType(name: String): HierarchyItem? = projectTypes?.named(name, filePath)

    private fun showHierarchy(
        offset: Int, side: HierarchySide, nothing: String,
        ask: suspend (HierarchyItem, HierarchySide) -> List<Call>, prepare: suspend () -> HierarchyItem?,
    ) {
        hideHover()
        closeCompletion()
        launch {
            val found = try {
                prepare()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                null
            }
            if (found == null) note(nothing, offset) else onHierarchy?.invoke(found, side, ask)
        }
    }

    /** Goes to where the type of what is at [offset] is declared. */
    fun goToType(offset: Int = document.primary.head) {
        if (language == null) return
        findPlaces(offset, "No type found for", { it?.typeDefinition(offset).orEmpty() }) { _, found -> goTo(found[0], offset) }
    }

    // Asks for places and does something with them; what is at [offset] already is none.
    private fun findPlaces(offset: Int, nothing: String, ask: suspend (LspDocument?) -> List<LspLocation>, then: (name: String, found: List<LspLocation>) -> Unit) {
        val lsp = language
        if (lsp == null && !hasOwnTypes) return
        hideHover()
        closeCompletion()
        val (start, end) = document.wordAt(offset)
        val name = document.rope.substring(start, end)
        launch {
            val found = try {
                ask(lsp)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                emptyList()
            }
            val rope = document.rope
            val others = found.distinct().filter { it.uri != fileUri || rope.offsetsOf(it.range).let { place -> offset < place.first || offset > place.last + 1 } }
            if (others.isEmpty()) note("$nothing $name", offset) else then(name, others)
        }
    }

    private fun goTo(target: LspLocation, from: Int) {
        when {
            target.uri == fileUri -> showOffset(document.rope.offsetsOf(target.range).first)
            onNavigate?.invoke(target) != true -> note("Declared in ${target.uri.substringAfterLast('/')}, outside the project", from)
        }
    }

    // The fold whose placeholder is under the pointer, or null.
    private fun placeholderUnder(event: MouseEvent): Fold? {
        val doc = document
        if (doc.folds.isEmpty() || inGutter(event)) return null
        val row = ((event.position.y - event.bounds.y + scroll.scrollY) / lineHeight).toInt()
        if (row !in 0 until doc.rowCount) return null
        val x = event.position.x - event.bounds.x + scroll.scrollX - gutterWidth
        val column = characterIn(event.window, row, x) ?: return null
        return doc.foldAtRowColumn(row, column)
    }

    // The offset of the character under the pointer, or null where there is none (past a line's end).
    private fun offsetUnderPointer(event: MouseEvent): Int? {
        if (inGutter(event)) return null
        val doc = document
        val y = event.position.y - event.bounds.y + scroll.scrollY
        val row = (y / lineHeight).toInt()
        if (row !in 0 until doc.rowCount) return null
        val x = event.position.x - event.bounds.x + scroll.scrollX - gutterWidth
        val column = characterIn(event.window, row, x) ?: return null
        if (doc.foldAtRowColumn(row, column) != null) return null
        return doc.offsetAtRowColumn(row, column)
    }

    // Where the character at [offset] is, in window coordinates: its left edge at the bottom of
    // its line with [below], else at the top.
    // Where a popup for the text at [offset] hangs.
    private fun spotAt(offset: Int): Spot {
        val doc = document
        val row = doc.rowOf(offset)
        val expanded = doc.rowText(row)
        val column = doc.rowColumn(offset).coerceAtMost(expanded.length)
        val x = lastWindow?.let { xIn(it, row, expanded, column) } ?: (column * fontSize * DIGIT_WIDTH)
        return Spot(gutterWidth + x, row)
    }

    // The row of [spot] as it is painted now inside the code area's [bounds], for a popover to
    // hang from; null while it is scrolled out of sight, which hides the popup.
    private fun rectOf(spot: Spot, bounds: Rect): Rect? {
        val y = bounds.y + spot.row * lineHeight - scroll.scrollY
        if (y + lineHeight <= bounds.y || y >= bounds.y + bounds.height) return null
        val x = (bounds.x + spot.x - scroll.scrollX).coerceIn(bounds.x + min(gutterWidth, bounds.width), bounds.x + bounds.width)
        return Rect(x, y, 0f, lineHeight)
    }

    private fun Popover.at(spot: Spot?): Popover = if (spot == null) this else anchorIn { bounds -> rectOf(spot, bounds) }

    // The popups that are open, by where they hang.
    private fun openSpots(): List<Spot> =
        listOfNotNull(hoverCard?.at, completion?.at, renaming?.at, actions?.at, picker?.takeIf { it.checks == null }?.at, parameterInfo?.at, changeCard?.at)

    // The list's own handlers: it takes focus, keys, typed text, the input method and the mouse.
    private fun codeArea(list: Div) {
        list.apply {
            flex1(); overflowXScroll(); itemsStart(); id("code")
            trackScroll(scroll)
            onSizeChange {
                val shrinks = it.height < listHeight
                val showed = shrinks && focused && touchedLast && showsCaret(listHeight)
                listWidth = it.width
                wrappedIn = it.width
                listHeight = it.height
                viewportHeight = it.height
                if (showed) keepCaretOver(it.height)
            }
            trackFocus(focus)
            onFocusChange {
                focused = it
                awaitsFocus = false
                if (it) onFocus?.invoke()
            }
            onKeyDown { event -> onKey(event) }
            // Read-only, it takes no text, so that a phone opens no keyboard for it.
            if (!readOnly) {
                onTextInput { text -> typed(text) }
                onComposition { event -> composed(event) }
                // Android's keyboards read the words before the caret and edit around it.
                imeEditable(imeEditable)
            }
            // For a screen reader the code is a text field of the lines in view (stage E4).
            role(Role.TextField); label(accessibilityName)
            accessibilityText { linesInView(window, height) }
            onAccessibilitySelect { anchor, focus -> selectFromAccessibility(anchor, focus) }
            if (!readOnly) onAccessibilitySetText { text -> replaceFromAccessibility(text) }
            onLongPress { event -> touchSelectWord(event, toolbar = false) }
            onDoubleTap { event -> touchSelectWord(event, toolbar = true) }
            onPinch { event -> pinch(event) }
            caretBounds {
                val row = document.rowOf(document.primary.head)
                Rect(gutterWidth + primaryCaretX - scroll.scrollX, row * lineHeight - scroll.scrollY, 2f, lineHeight)
            }
            onMouseDown { event -> onPress(event) }
            onContextMenu { event -> openCodeMenu(event) }
            onMouseMove { event ->
                if (event.isDragging && event.pointer == PointerKind.Touch && wordStart >= 0) {
                    extendByWords(event)
                } else if (event.isDragging) {
                    onDrag(event)
                } else {
                    onPointerMove(event)
                    event.propagate()
                }
            }
            onHover { inside -> if (!inside) hideHoverSoon() }
            onMouseUp { event ->
                dragging = false
                if (event.pointer == PointerKind.Touch && wordStart >= 0) {
                    // The end of a long press, extended or not: the toolbar shows for what it chose.
                    wordStart = -1
                    toolbarOpen = true
                    return@onMouseUp
                }
                event.propagate()
            }
            onClick { event ->
                // A finger places the caret where it lifts; dragging it scrolls instead.
                if (event.pointer == PointerKind.Touch) touchTap(event) else event.propagate()
            }
        }
    }

    private fun onPress(event: MouseEvent) {
        if (event.pointer == PointerKind.Touch) {
            // A finger acts when it lifts, is held or taps twice: the press may still scroll.
            remember(event)
            wordStart = -1
            if (!touchedLast) touchedLast = true
            return
        }
        if (event.button != MouseButton.Left) {
            if (event.button == MouseButton.Right) rightPress = event.position
            event.propagate()
            return
        }
        remember(event)
        if (touchedLast) touchedLast = false
        endTouchToolbar()
        // A click ends what an input method composes where it was composed, then moves the caret.
        if (document.isComposing) event.window.endComposition()
        hideHover()
        closeCompletion()
        // A click on a fold's placeholder opens it, as in IntelliJ.
        val placeholder = placeholderUnder(event)
        if (placeholder != null && event.clickCount == 1) {
            document.unfold(placeholder)
            refresh()
            return
        }
        val offset = offsetAt(event)
        if (excerpts?.isLabel(document.rope.lineOf(offset)) == true && !event.modifiers.shift && !event.modifiers.alt) return openPlace(offset)
        columnsRow = -1
        columnsMoved = false
        if (event.modifiers.primary && event.clickCount == 1 && (language != null || declared != null || excerpts != null)) {
            // Ctrl+click goes to the declaration, as in IntelliJ.
            document.setCaret(offset)
            refresh()
            goToDeclaration(offset)
            return
        }
        when {
            event.clickCount >= 3 -> {
                document.selectLine(document.rope.lineOf(offset))
                dragUnit = LINE
            }
            event.clickCount == 2 -> {
                document.selectWord(offset)
                dragUnit = WORD
            }
            event.modifiers.alt -> {
                document.addSelection(offset)
                dragUnit = CHARACTER
                // With Shift the drag goes on from the caret that was added, as in IntelliJ.
                if (!event.modifiers.shift) {
                    columnsRow = rowAt(event)
                    columnsFrom = freeColumnAt(event)
                }
            }
            event.modifiers.shift -> {
                document.setCaret(offset, extend = true)
                dragUnit = CHARACTER
            }
            else -> {
                document.setCaret(offset)
                dragUnit = CHARACTER
            }
        }
        if (parameterInfo != null) showParameterInfo(explicit = false)
        dragStart = document.primary.start
        dragEnd = document.primary.end
        if (dragUnit == CHARACTER) {
            dragStart = document.primary.anchor
            dragEnd = dragStart
        }
        dragging = true
        refresh()
    }

    private fun onDrag(event: MouseEvent) {
        if (!dragging) {
            event.propagate()
            return
        }
        remember(event)
        if (columnsRow >= 0) {
            val row = rowAt(event)
            val column = freeColumnAt(event)
            // A hand that trembles in the click adds a caret all the same.
            if (row != columnsRow || column != columnsFrom) columnsMoved = true
            if (columnsMoved) {
                document.selectColumns(columnsRow, columnsFrom, row, column)
                refresh(reveal = true)
            }
            return
        }
        val offset = offsetAt(event)
        val (from, to) = when (dragUnit) {
            WORD -> document.wordAt(offset)
            LINE -> {
                val line = document.rope.lineOf(offset)
                document.rope.lineStart(line) to if (line + 1 < document.rope.lineCount) document.rope.lineStart(line + 1) else document.rope.length
            }
            else -> offset to offset
        }
        // The range the drag started on stays selected; the selection grows towards the pointer.
        if (from < dragStart) document.extendPrimary(dragEnd, from) else document.extendPrimary(dragStart, max(to, dragEnd))
        refresh(reveal = true)
    }

    // -----------------------------------------------------------------------------------------
    // Text from keyboards and input methods
    // -----------------------------------------------------------------------------------------

    private fun typed(text: String) {
        if (picker != null) return
        val swallowed = swallowText
        swallowText = null
        if (swallowed != null && text.lowercase() == swallowed) return
        if (controlLatched && text.length == 1 && text[0].isLetterOrDigit()) {
            pressKey(text.lowercase())
            return
        }
        endTouchToolbar()
        // A note or a problem's card has been read once typing goes on.
        hideHover()
        if (text == "\n" || text == "\r") document.newline(languageAtCaret()) else document.type(text)
        val closed = closeTags(text)
        refresh(reveal = true)
        // Behind a tag that is closed nothing is to be proposed.
        afterTyping(if (closed) "" else text)
    }

    // `<div>` gets its `</div>`, and `</` the name of what it closes; whether anything was added.
    private fun closeTags(text: String): Boolean {
        if (!document.autoClose || text != ">" && text != "/") return false
        val carets = document.selections
        if (carets.size > MOST_TAGS || carets.any { !it.isEmpty }) return false
        val rope = document.rope
        val lines = currentHighlighter()
        val edits = carets.map { if (text == ">") Tags.endOf(rope, lines, it.head) else Tags.nameAt(rope, lines, it.head) }
        document.addAtCarets(edits, behind = text == "/")
        return edits.any { it != null }
    }

    private fun composed(event: CompositionEvent) {
        if (swallowComposition) {
            if (event.isCommit) swallowComposition = false
            return
        }
        // A soft keyboard composes every word, so a letter after a latched Ctrl comes this way:
        // it is the shortcut, and the keyboard is told to forget it.
        if (controlLatched && !document.isComposing && event.text.length == 1 && event.text[0].isLetterOrDigit()) {
            val key = event.text.lowercase()
            swallowComposition = true
            event.window.endComposition()
            swallowComposition = false
            pressKey(key)
            return
        }
        endTouchToolbar()
        when {
            event.isCommit && !document.isComposing -> {
                // Committed without composing, as keyboards send punctuation and Enter: typed,
                // so that brackets close and a line break indents.
                if (event.text.isNotEmpty()) typed(event.text)
                return
            }
            event.isCommit -> document.commitComposition(event.text)
            else -> document.setComposition(event.text, event.cursor)
        }
        refresh(reveal = true)
        if (event.isCommit) afterTyping(event.text) else afterComposing(event.text)
    }

    // While a soft keyboard composes a word, which it does with every word: the list follows
    // the composed text as it follows typed text, and its first letter opens it.
    private fun afterComposing(text: String) {
        val open = completion
        if (open != null) {
            completion = filtered(open)
            return
        }
        if (text.isEmpty() || !(text[0].isLetter() || text[0] == '_') || !text.all { isNamePart(it) }) return
        val ranges = document.compositionRanges ?: return
        if (ranges.size != 2 || nameStart(ranges[1]) != ranges[0] || inCommentOrString(ranges[0])) return
        showCompletion(explicit = false)
    }

    // The text around the primary caret, as an input method reads it: whole blocks of
    // IME_BLOCK characters, so that the part it sees stays the same while the caret moves a
    // little, and a long file is not copied for every key.
    private val imeEditable = object : ImeEditable {
        override val textKind: TextKind get() = TextKind.Code

        override fun imeText(): ImeText {
            val doc = document
            val rope = doc.rope
            val sel = doc.primary
            var low = sel.start
            var high = sel.end
            val ranges = doc.compositionRanges
            val composed = ranges != null && 2 * doc.primaryIndex + 1 < ranges.size
            if (composed) {
                low = min(low, ranges!![2 * doc.primaryIndex])
                high = max(high, ranges[2 * doc.primaryIndex + 1])
            }
            val from = ((low - IME_BLOCK).coerceAtLeast(0) / IME_BLOCK) * IME_BLOCK
            val to = min(rope.length, ((high + IME_BLOCK) / IME_BLOCK + 1) * IME_BLOCK)
            val text = rope.substring(from, to)
            return if (composed) {
                ImeText(text, sel.start - from, sel.end - from, ranges!![2 * doc.primaryIndex] - from, ranges[2 * doc.primaryIndex + 1] - from, from)
            } else {
                ImeText(text, sel.start - from, sel.end - from, offset = from)
            }
        }

        override fun imeSelect(start: Int, end: Int) {
            val sel = document.primary
            // Keyboards set the selection they were told of after their own edits: several
            // carets stay then, which another selection would merge into one.
            if (min(start, end) == sel.start && max(start, end) == sel.end) return
            document.select(start, end)
            refresh(reveal = true)
        }

        override fun imeCompose(start: Int, end: Int): String {
            val text = document.composeRange(start, end)
            refresh()
            return text
        }

        override fun imeDelete(before: Int, after: Int) {
            endTouchToolbar()
            document.deleteAround(before, after)
            completion?.let { completion = filtered(it) }
            refresh(reveal = true)
        }
    }

    // -----------------------------------------------------------------------------------------
    // Touch
    // -----------------------------------------------------------------------------------------

    // A tap places the caret, with its handle; a tap on the caret asks for the toolbar (paste).
    private fun touchTap(event: MouseEvent) {
        remember(event)
        hideHover()
        closeCompletion()
        if (document.isComposing) event.window.endComposition()
        val placeholder = placeholderUnder(event)
        if (placeholder != null) {
            document.unfold(placeholder)
            refresh()
            return
        }
        val offset = offsetAt(event)
        if (excerpts?.isLabel(document.rope.lineOf(offset)) == true) return openPlace(offset)
        val again = touchHandles && document.primary.isEmpty && document.selections.size == 1 && offset == document.primary.head
        document.setCaret(offset)
        touchHandles = true
        toolbarOpen = again && !toolbarOpen
        refresh()
    }

    // A long press or a double tap selects the word under the finger; a long press goes on to
    // extend it by words as the finger moves, and shows the toolbar when it lifts.
    private fun touchSelectWord(event: MouseEvent, toolbar: Boolean) {
        remember(event)
        hideHover()
        closeCompletion()
        if (document.isComposing) event.window.endComposition()
        val offset = offsetAt(event)
        document.selectWord(offset)
        val sel = document.primary
        touchHandles = true
        touchedLast = true
        toolbarOpen = toolbar
        if (!toolbar) {
            // The window holds a long press: the finger's moves extend the word, never scroll.
            wordStart = sel.start
            wordEnd = sel.end
            longPressX = event.position.x
            longPressY = event.position.y
            wordDragMoved = false
        }
        refresh()
    }

    private fun extendByWords(event: MouseEvent) {
        // The lift's own small move must not change what the long press chose.
        if (!wordDragMoved) {
            val slop = event.window.touchSettings.slop
            if (abs(event.position.x - longPressX) <= slop && abs(event.position.y - longPressY) <= slop) return
            wordDragMoved = true
        }
        val (from, to) = document.wordAt(offsetAt(event))
        if (from < wordStart) document.select(wordEnd, from) else document.select(wordStart, max(to, wordEnd))
        refresh(reveal = true)
    }

    // Two fingers change the font size and pan; the line between them stays under them.
    private fun pinch(event: PinchEvent) {
        remember(event)
        if (event.phase != GesturePhase.Move) return
        val oldHeight = lineHeight
        val size = (fontSize * event.scale).coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE)
        val y = event.position.y - event.bounds.y
        val x = event.position.x - event.bounds.x
        val docY = (y + scroll.scrollY) / oldHeight
        val ratio = size / fontSize
        val docX = (x + scroll.scrollX - gutterWidth).coerceAtLeast(0f)
        if (size != fontSize) fontSize = size
        val newHeight = lineHeight
        scroll.scrollTo(
            max(0f, docX * ratio + gutterWidth - x - event.panX),
            max(0f, docY * newHeight - y - event.panY),
        )
    }

    private fun onKey(event: KeyEvent) {
        remember(event)
        // A latched Ctrl takes the next key: a letter typed on a keyboard that sends keys comes
        // as the shortcut, and the text that follows the key is not typed.
        if (controlLatched && !event.modifiers.control && !event.modifiers.meta) {
            controlLatched = false
            if (event.key.length == 1) swallowText = event.key
            event.window.keyDown(event.key, Modifiers(control = true, shift = event.modifiers.shift, alt = event.modifiers.alt))
            return
        }
        // Typing is not touching: the handles and the toolbar go until the next touch.
        endTouchToolbar()
        val m = event.modifiers
        val shift = m.shift
        val word = m.primary
        val doc = document
        val page = max(1, (viewportHeight / lineHeight).toInt() - 1 - stuck.size)
        val editable = !readOnly
        hideHover()
        // Generate's menu takes every key while open; typing does not reach the code. The keys of
        // its dialog come here only until that has the focus.
        val picking = picker
        if (picking != null) {
            val n = picking.rows.size
            when {
                event.key == Keys.Up -> picker = picking.select((picking.selected - 1 + n) % n)
                event.key == Keys.Down -> picker = picking.select((picking.selected + 1) % n)
                event.key == Keys.Space && picking.checks != null -> picker = picking.toggle(picking.selected)
                event.key == "a" && word && picking.checks != null -> picker = picking.all(picking.checks.any { !it })
                event.key == Keys.Enter -> confirmPicker()
                event.key == Keys.Escape -> picker = null
            }
            return
        }
        // The list of code actions, likewise; any other key closes it.
        val listed = actions
        if (listed != null) {
            val n = listed.items.size
            when {
                event.key == Keys.Up && !word && !shift -> actions = Actions(listed.at, listed.items, (listed.selected - 1 + n) % n, listed.local)
                event.key == Keys.Down && !word && !shift -> actions = Actions(listed.at, listed.items, (listed.selected + 1) % n, listed.local)
                event.key == Keys.Enter && !word && !shift && !m.alt -> chooseAction(listed.selected)
                else -> closeActions()
            }
            if (actions != null || event.key == Keys.Escape || event.key == Keys.Enter && !m.alt) return
        }
        // Escape closes parameter info, once the lists over it are closed.
        if (event.key == Keys.Escape && parameterInfo != null && completion == null) {
            closeParameterInfo()
            return
        }
        if (event.key == Keys.Escape && changeCard != null && completion == null) {
            changeCard = null
            return
        }
        // While the completion list is open, it takes the keys that move in it and choose.
        val open = completion
        if (open != null) {
            when {
                event.key == Keys.Up && !word && !shift -> {
                    completion = open.select((open.selected - 1 + open.shown.size) % open.shown.size)
                    listChosen = true
                    return
                }
                event.key == Keys.Down && !word && !shift -> {
                    completion = open.select((open.selected + 1) % open.shown.size)
                    listChosen = true
                    return
                }
                // In a template Tab goes on to the next stop, whatever the list proposes for
                // the name being typed there; it takes a proposal only once one was asked
                // for or picked with the arrows. Enter takes it as everywhere.
                event.key == Keys.Tab && !word && !shift && snippet != null && !listChosen -> closeCompletion()
                // A name typed in several places is a new one, so that Enter ends it as well.
                event.key == Keys.Enter && !word && !shift && snippet?.linked?.isNotEmpty() == true && !listChosen -> closeCompletion()
                (event.key == Keys.Enter || event.key == Keys.Tab) && !word && !shift -> {
                    accept(open.shown[open.selected], open)
                    return
                }
                event.key == Keys.Escape -> {
                    closeCompletion()
                    return
                }
                event.key == Keys.Backspace && !word -> {}
                event.key in CLOSING_KEYS || word || m.alt -> closeCompletion()
            }
        }
        when {
            // Ctrl+Alt+Left and Right are Back and Forward, Ctrl+Shift+Backspace the last edit: the IDE's.
            (event.key == Keys.Left || event.key == Keys.Right) && m.primary && m.alt -> {
                event.propagate()
                return
            }
            event.key == Keys.Backspace && m.primary && shift -> {
                event.propagate()
                return
            }
            event.key == Keys.Left -> doc.move(if (word) Motion.WordLeft else Motion.Left, shift)
            event.key == Keys.Right -> doc.move(if (word) Motion.WordRight else Motion.Right, shift)
            // IntelliJ moves lines with Alt+Shift and statements with Ctrl+Shift; both move lines
            // here. Carets above and below, which IntelliJ adds with Ctrl pressed twice, take all
            // three modifiers.
            (event.key == Keys.Up || event.key == Keys.Down) && m.alt && shift && m.primary ->
                if (event.key == Keys.Up) doc.addCaretAbove() else doc.addCaretBelow()
            (event.key == Keys.Up || event.key == Keys.Down) && shift && (m.alt || m.primary) && editable -> {
                edit(if (event.key == Keys.Up) EditCommand.MoveLinesUp else EditCommand.MoveLinesDown)
                return
            }
            event.key == Keys.Up && !word -> doc.move(Motion.Up, shift)
            event.key == Keys.Down && !word -> doc.move(Motion.Down, shift)
            event.key == Keys.Home -> doc.move(if (word) Motion.DocumentStart else Motion.LineStart, shift)
            event.key == Keys.End -> doc.move(if (word) Motion.DocumentEnd else Motion.LineEnd, shift)
            event.key == Keys.PageUp -> doc.move(Motion.PageUp, shift, page)
            event.key == Keys.PageDown -> doc.move(Motion.PageDown, shift, page)
            event.key == Keys.Escape && doc.selections.size > 1 -> {
                doc.singleSelection()
                if (snippet?.linked?.isNotEmpty() == true) snippet = null
            }
            event.key == Keys.Backspace && editable -> {
                if (word) doc.deleteWordLeft() else doc.backspace()
                completion?.let { completion = filtered(it) }
            }
            // With Shift too it is Unwrap, a command of the window.
            event.key == Keys.Delete && editable && !(word && m.shift) -> if (word) doc.deleteWordRight() else doc.deleteForward()
            event.key == Keys.Enter && editable && (shift && !word && !m.alt || word && !shift) -> {
                edit(
                    when {
                        shift -> EditCommand.StartNewLine
                        m.alt -> EditCommand.StartNewLineAbove
                        else -> EditCommand.SplitLine
                    },
                )
                return
            }
            event.key == "f2" && !word && !m.alt -> {
                edit(if (shift) EditCommand.PreviousProblem else EditCommand.NextProblem)
                return
            }
            event.key == "f3" && m.alt && !word -> {
                edit(if (shift) EditCommand.PreviousChange else EditCommand.NextChange)
                return
            }
            m.primary && m.alt && event.key == "z" && !shift -> {
                edit(EditCommand.RollbackLines)
                return
            }
            event.key == Keys.Enter && m.alt && !word && !shift -> {
                showActions()
                return
            }
            event.key == Keys.Enter && editable && !word && !shift && snippet?.linked?.isNotEmpty() == true && nextStop(back = false) -> return
            event.key == Keys.Enter && editable && !word -> doc.newline(languageAtCaret())
            event.key == Keys.Tab && editable && !word && snippet != null && nextStop(back = shift) -> return
            event.key == Keys.Tab && editable && !word && !shift && expandTemplate() -> return
            event.key == Keys.Escape && snippet != null -> snippet = null
            event.key == Keys.Tab && editable && !word -> if (shift) doc.outdent() else doc.indent()
            m.primary && event.key == "a" && !shift -> doc.selectAll()
            m.primary && event.key == "c" && !shift -> event.window.clipboardText = doc.copy()
            m.primary && event.key == "x" && !shift && editable -> event.window.clipboardText = doc.cut()
            m.primary && event.key == "v" && !shift && !m.alt && editable -> event.window.clipboardText?.let {
                doc.paste(it)
                scheduleAutoImport()
            }
            m.primary && event.key == "z" && !shift && editable -> doc.undo()
            m.primary && event.key == "z" && shift && editable -> doc.redo()
            m.alt && event.key == "j" && !shift -> doc.selectNextOccurrence()
            m.primary && event.key == "d" && !shift && !m.alt -> {
                edit(EditCommand.Duplicate)
                return
            }
            m.primary && event.key == "y" && !shift && !m.alt -> {
                edit(EditCommand.DeleteLines)
                return
            }
            // Ctrl+/ comments lines, Ctrl+Shift+/ puts a block comment around the selection; a
            // German keyboard has the slash on Shift+7, so Ctrl+Shift+7 comments lines there, as
            // IntelliJ's support for national layouts does.
            m.primary && !m.alt && (event.key == "/" || event.key == "7" && shift) -> {
                edit(if (event.key == "/" && shift) EditCommand.BlockComment else EditCommand.LineComment)
                return
            }
            m.primary && shift && event.key == "j" && !m.alt -> {
                edit(EditCommand.JoinLines)
                return
            }
            m.primary && shift && event.key == "u" && !m.alt -> {
                edit(EditCommand.ToggleCase)
                return
            }
            m.primary && event.key == "w" && !m.alt -> {
                edit(if (shift) EditCommand.ShrinkSelection else EditCommand.ExtendSelection)
                return
            }
            m.alt && event.key == "insert" && !shift && !word && editable -> {
                showGenerate()
                return
            }
            m.primary && m.alt && !shift && event.key == "l" -> {
                edit(EditCommand.Reformat)
                return
            }
            // IntelliJ's folding keys: Ctrl+Minus and Ctrl+Plus (or Ctrl+=), with Shift for all.
            m.primary && !m.alt && (event.key == "-" || event.key == "_") -> {
                edit(if (shift) EditCommand.FoldAll else EditCommand.Fold)
                return
            }
            m.primary && !m.alt && (event.key == "+" || event.key == "=") -> {
                edit(if (shift) EditCommand.UnfoldAll else EditCommand.Unfold)
                return
            }
            m.primary && shift && event.key == "m" && !m.alt -> {
                jumpToBracket()
                return
            }
            // F12 alone: Ctrl+F12 is the file structure.
            (m.primary && event.key == "b" && !shift && !m.alt || event.key == "f12" && !m.primary && !m.alt) && (language != null || declared != null || excerpts != null) -> {
                goToDeclaration()
                return
            }
            m.primary && event.key == "q" && !shift -> {
                showHoverAtCaret()
                return
            }
            // Ctrl+Space on a Mac too, as IntelliJ has it; Cmd+Space belongs to the system there.
            m.primary && event.key == "p" && !shift && !m.alt -> {
                showParameterInfo()
                return
            }
            m.control && event.key == Keys.Space && !shift && editable -> {
                showCompletion()
                return
            }
            shift && event.key == "f6" && !m.primary && !m.alt && editable && language != null -> {
                startRename()
                return
            }
            m.alt && event.key == "f7" && !shift && !m.primary && language != null -> {
                findUsages()
                return
            }
            else -> {
                event.propagate()
                return
            }
        }
        // Moved along the call, or out of it: parameter info asks again, and closes outside.
        if (parameterInfo != null) showParameterInfo(explicit = false)
        refresh(reveal = true)
    }

    // Keeps the sizes an event saw, for scrolling the caret into view and for PageDown.
    private fun remember(event: InputEvent) {
        viewportX = event.bounds.x
        viewportY = event.bounds.y
        viewportWidth = event.bounds.width
        viewportHeight = event.bounds.height
        lastWindow = event.window
    }

    private var lastWindow: Window? = null

    /** Scrolls so that the primary caret is in view, with the window of the last event if [using] is null. */
    private fun revealPrimary(using: Window?) {
        val doc = document
        val head = doc.primary.head
        val row = doc.rowOf(head)
        val cx = using ?: lastWindow
        if (cx == null || viewportHeight <= 0f) {
            // Not shown yet (a file opened to show a declaration): a few lines below the top.
            scroll.scrollTo(0f, max(0f, (row - 5) * lineHeight))
            return
        }
        val top = row * lineHeight
        var y = scroll.scrollY
        // Above it stay the lines of the blocks it is in, which must not cover it.
        val covered = if (y > 0f) stuck.size * lineHeight else 0f
        if (top < y + covered) y = max(0f, top - blocks.around(doc.rope.lineOf(head), roomAbove()) * lineHeight) else if (top + lineHeight > y + viewportHeight) y = top + lineHeight - viewportHeight
        val expanded = doc.rowText(row)
        val caret = gutterWidth + xIn(cx, row, expanded, doc.rowColumn(head).coerceAtMost(expanded.length))
        var x = scroll.scrollX
        val margin = fontSize * 2
        if (caret - gutterWidth < x) x = max(0f, caret - gutterWidth - margin)
        else if (caret + 2f > x + viewportWidth) x = caret + 2f + margin - viewportWidth
        if (x != scroll.scrollX || y != scroll.scrollY) scroll.scrollTo(x, y)
    }

    // Whether the caret's row is in view, at least a part of it, in a code area of this [height].
    private fun showsCaret(height: Float): Boolean {
        val top = document.rowOf(document.primary.head) * lineHeight - scroll.scrollY
        return top < height && top + lineHeight > 0f
    }

    // The keyboard comes up only once a finger chose a place, and takes the room of it when that
    // was in the lower half: the row goes up with its handles, or the toolbar over a word would
    // be behind the keyboard with it. One scrolled out of view before stays there.
    private fun keepCaretOver(height: Float) {
        val top = document.rowOf(document.primary.head) * lineHeight
        val bottom = top + lineHeight + if (touchHandles) HANDLE_SIZE else 0f
        if (bottom > scroll.scrollY + height) scroll.scrollToY(min(top, bottom - height))
    }

    // What a screen reader is given of the code, see [Div.accessibilityText]: a file of 100 000
    // lines is too much to hand over on every frame, so it gets the lines in view, as editors
    // made for screen readers do, and they follow the caret as it scrolls them along. The line
    // of the primary caret is always among them, so that it can be read where it is.
    private var shownLines = 0 until 0

    private fun linesInView(window: Window, height: Float): AccessibilityText {
        val rope = document.rope
        val tab = tabSize
        val rowHeight = lineHeight
        val doc = document
        val caretLine = rope.lineOf(doc.primary.head)
        val rows = doc.rowCount
        val firstRow = (scroll.scrollY / rowHeight).toInt().coerceIn(0, rows - 1)
        val lastRow = ((scroll.scrollY + height) / rowHeight).toInt().coerceIn(firstRow, rows - 1)
        // The lines of those rows, folded ones too: a screen reader reads what is folded away.
        var first = doc.lineAtRow(firstRow)
        var last = doc.lastLineAtRow(lastRow)
        if (caretLine < first) first = caretLine
        if (caretLine > last) last = caretLine
        shownLines = first..last
        val text = StringBuilder()
        // A line that goes on in the rows below is one line of text and several of boxes.
        val starts = ArrayList<Int>()
        val boxes = ArrayList<Float>()
        val placed = IntArray(last - first + 1)
        var size = 0
        for (line in first..last) size += rope.lineEnd(line) - rope.lineStart(line) + 1
        // One x for each offset, the text's end included: a line's last is before its line break.
        val xs = FloatArray(size)
        var at = 0
        val style = codeStyle()
        val left = gutterWidth - scroll.scrollX
        for (line in first..last) {
            val content = rope.line(line)
            val lineStart = rope.lineStart(line)
            val top = doc.rowOf(lineStart)
            placed[line - first] = text.length
            // Of a line that is folded away, or has something folded behind it, only where its row is.
            val rowsOfIt = if (doc.lineAtRow(top) == line && doc.foldedSegments(line) == null) doc.rowOf(lineStart + content.length) - top + 1 else 1
            for (row in top until top + rowsOfIt) {
                val from = if (rowsOfIt == 1) 0 else doc.rowStart(row) - lineStart
                val isLast = row == top + rowsOfIt - 1
                val until = if (isLast) content.length else doc.rowStart(row + 1) - lineStart
                starts += text.length + from
                boxes += row * rowHeight - scroll.scrollY
                boxes += rowHeight
                val expanded = if (rowsOfIt == 1) expandLine(content, tab) else doc.rowText(row)
                val layout = window.text.layout(expanded, style)
                // A caret before each character, then one before the line break (or the end).
                val hints = if (doc.folds.isEmpty()) hintsIn(row) else null
                for (i in from until if (isLast) until + 1 else until) {
                    val column = (if (rowsOfIt == 1) columnIn(content, i, tab) else doc.rowColumn(row, lineStart + i)).coerceAtMost(expanded.length)
                    xs[at++] = left + layout.caretX(column) + (hints?.shift(column) ?: 0f)
                }
            }
            text.append(content)
            if (line < last) text.append('\n')
        }
        fun place(offset: Int): Int {
            val line = rope.lineOf(offset).coerceIn(first, last)
            return placed[line - first] + (offset - rope.lineStart(line)).coerceIn(0, rope.line(line).length)
        }
        val primary = document.primary
        return AccessibilityText(text.toString(), place(primary.anchor), place(primary.head), xs, starts.toIntArray(), boxes.toFloatArray())
    }

    // An offset into the lines a screen reader was given, as an offset into the document.
    private fun fromShown(offset: Int): Int {
        val rope = document.rope
        var rest = offset
        for (line in shownLines) {
            val length = rope.line(line).length
            if (rest <= length) return rope.lineStart(line) + rest
            rest -= length + 1
        }
        return if (shownLines.isEmpty()) 0 else rope.lineEnd(shownLines.last)
    }

    private fun selectFromAccessibility(anchor: Int, focus: Int) {
        document.select(fromShown(anchor), fromShown(focus))
        refresh(reveal = true)
    }

    // Dictation or a screen reader's editing replaces the lines it was given.
    private fun replaceFromAccessibility(text: String) {
        if (shownLines.isEmpty()) return
        val rope = document.rope
        val from = rope.lineStart(shownLines.first)
        val to = rope.lineEnd(shownLines.last)
        document.replaceRanges(listOf(from until to), listOf(text))
        refresh(reveal = true)
    }

    // The offset under the pointer: the row from the height, the column from the line's layout.
    private fun offsetAt(event: MouseEvent): Int {
        val doc = document
        val y = event.position.y - event.bounds.y + scroll.scrollY
        val row = (y / lineHeight).toInt().coerceIn(0, doc.rowCount - 1)
        val x = event.position.x - event.bounds.x + scroll.scrollX - gutterWidth
        // A press on a line's number means its start, not the text that is scrolled under the number.
        // A drag that came from the code goes on under it, and the code scrolls back for it.
        if (!dragging && wordStart < 0 && inGutter(event)) return doc.offsetAtRowColumn(row, 0)
        val column = columnAt(event.window, row, max(0f, x))
        return doc.offsetAtRowColumn(row, column)
    }

    private fun rowAt(event: MouseEvent): Int =
        ((event.position.y - event.bounds.y + scroll.scrollY) / lineHeight).toInt().coerceIn(0, document.rowCount - 1)

    // The column under the pointer, also behind the end of its row, where columns are as wide as a space.
    private fun freeColumnAt(event: MouseEvent): Int {
        val row = rowAt(event)
        val x = max(0f, event.position.x - event.bounds.x + scroll.scrollX - gutterWidth)
        val text = document.rowText(row)
        val width = xIn(event.window, row, text, text.length)
        if (x <= width) return columnAt(event.window, row, x)
        return text.length + ((x - width) / event.window.text.layout(" ", codeStyle()).width).roundToInt()
    }

    // The hints between the characters of [row]; null for the many rows without one.
    private fun hintsIn(row: Int): RowHints? {
        val all = inlayHints
        if (all.count == 0) return null
        val doc = document
        val segments = doc.rowSegments(row)
        val goesOn = doc.goesOn(row)
        val line = doc.lineAtRow(row)
        val start = if (segments == null) doc.rope.lineStart(line) else segments[0]
        val end = if (segments == null) doc.rope.lineEnd(line) else segments[segments.size - 1]
        val first = all.indexFrom(start)
        var last = first
        while (last < all.count && (all.offset(last) < end || all.offset(last) == end && !goesOn)) last++
        if (last == first) return null
        // What a fold hides has no hints either.
        val shown = (first until last).filter { index -> segments == null || (0 until segments.size step 2).any { all.offset(index) in segments[it]..segments[it + 1] } }
        if (shown.isEmpty()) return null
        return RowHints(IntArray(shown.size) { doc.rowColumn(row, all.offset(shown[it])) }, shown.map { all.label(it) }, BooleanArray(shown.size) { all.isLeading(shown[it]) }, fontSize)
    }

    // Where the caret before [column] of [row] is, from the row's start; [expanded] is the row's text.
    private fun xIn(window: Window, row: Int, expanded: String, column: Int): Float =
        window.text.layout(expanded, codeStyle()).caretX(column) + (hintsIn(row)?.shift(column) ?: 0f)

    // The column of [row] nearest to [x], from the row's start.
    private fun columnAt(window: Window, row: Int, x: Float): Int {
        val layout = window.text.layout(document.rowText(row), codeStyle())
        return hintsIn(row)?.columnAt(layout, x) ?: layout.offsetAt(x, 0f)
    }

    // The column of the character of [row] that [x] is on, not the gap nearest to it; null past the row's end and on a hint.
    private fun characterIn(window: Window, row: Int, x: Float): Int? {
        val layout = window.text.layout(document.rowText(row), codeStyle())
        val hints = hintsIn(row)
        if (x > layout.width + (hints?.shift(Int.MAX_VALUE) ?: 0f) || hints?.covers(layout, x) == true) return null
        val column = hints?.columnAt(layout, x) ?: layout.offsetAt(x, 0f)
        return if (column > 0 && layout.caretX(column) + (hints?.shift(column) ?: 0f) > x) column - 1 else column
    }

    private fun codeStyle() = TextStyle(fontSize = fontSize, fontFamily = MONOSPACE)

    // Draws what lies under and over the text of one line: matches, selections, the bracket
    // pair, the composition's underline and the carets.
    private fun marksCanvas(marks: LineMarks, expanded: String, hints: RowHints?, colors: CodeColors, hasFocus: Boolean, isPrimaryLine: Boolean): Canvas {
        val canvas = Canvas {
            val space = layout(" ").width
            // Guides alone sit in the leading spaces, which a monospace font makes columns of
            // spaces wide; only the other marks need the line itself shaped.
            val layout = if (marks.onlyGuides) null else layout(expanded)
            fun x(column: Int, isEnd: Boolean = false): Float = (hints?.shift(column, isEnd) ?: 0f) + when {
                layout == null -> column * space
                column <= expanded.length -> layout.caretX(column)
                else -> layout.width + (column - expanded.length) * space
            }
            for (column in marks.guides) quad(Rect(x(column) + 1f, 0f, 1f, height), colors.indentGuide)
            fun span(columns: IntArray, color: Color, top: Float, bottom: Float) {
                var i = 0
                while (i < columns.size) {
                    val left = x(columns[i])
                    quad(Rect(left, top, max(1f, x(columns[i + 1], isEnd = true) - left), bottom - top), color, radius = 2f)
                    i += 2
                }
            }
            span(marks.placeholders, colors.fold, 2f, height - 2f)
            span(marks.uses, colors.occurrence, 1f, height - 1f)
            span(marks.matches, colors.match, 1f, height - 1f)
            span(marks.selections, colors.selection, 0f, height)
            for (column in marks.brackets) span(intArrayOf(column, column + 1), colors.bracket, 2f, height - 2f)
            span(marks.composition, colors.text, height - 4f, height - 3f)
            var p = 0
            while (p < marks.problems.size) {
                val left = x(marks.problems[p])
                val right = max(left + 4f, x(marks.problems[p + 1], isEnd = true))
                val severity = SEVERITIES[marks.problems[p + 2]]
                val color = colors.of(severity)
                val base = height - 2.5f
                if (severity == Severity.Information) {
                    line(Point(left, base), Point(right, base), color, 1f)
                } else {
                    // A wavy line, two pixels a wave.
                    val wave = Path().moveTo(left, base)
                    var wx = left
                    var up = true
                    while (wx < right) {
                        wx = min(wx + 2f, right)
                        wave.lineTo(wx, if (up) base - 2f else base)
                        up = !up
                    }
                    path(wave, stroke = color, strokeWidth = 1f)
                }
                p += 3
            }
            if (marks.caretPrimary >= 0 && isPrimaryLine) primaryCaretX = x(marks.caretPrimary)
            if (hasFocus) for (column in marks.carets) quad(Rect(x(column) - 0.75f, 2f, 1.5f, height - 4f), colors.caret)
        }
        canvas.absolute(); canvas.inset(0.px)
        return canvas
    }

    // Start and end columns of each placeholder of a row with [segments].
    private fun placeholderColumns(row: Int, segments: IntArray?): IntArray {
        if (segments == null || segments.size <= 2) return LineMarks.None
        val out = IntArray(segments.size - 2)
        var i = 0
        while (i + 2 < segments.size) {
            val column = document.rowColumn(row, segments[i + 1])
            out[i] = column
            out[i + 1] = column + Folding.PLACEHOLDER.length
            i += 2
        }
        return out
    }

    // How many characters the column of the authors needs: a day, a gap and the longest name.
    private fun authorsLength(authors: List<GitCommit?>): Int {
        var longest = 0
        // The commits stand for many lines each, but looking at all of them costs next to nothing.
        for (commit in authors) if (commit != null) longest = max(longest, commit.author.length)
        return DAY_LENGTH + 1 + min(longest, MOST_OF_AUTHOR)
    }

    // Who wrote the line; those of the commit that wrote the caret's line stand out.
    private fun authorOf(row: Div, commit: GitCommit?, line: Int, atCaret: String?, width: Float, colors: CodeColors) {
        row.div {
            id("author-$line")
            row(); itemsCenter(); w(width.px); hFull(); shrink0(); pl((GUTTER_PADDING / 2).px); keepFocus()
            // The list would move the caret to the press.
            onMouseDown { }
            if (commit == null) return@div
            cursorPointer()
            hover { bg(colors.currentLine) }
            onClick { onAuthor?.invoke(commit) }
            text("${commit.date} ${commit.author}") {
                maxLines(1); ellipsis(); textSize((fontSize * AUTHOR_SIZE).px)
                color(if (commit.id == atCaret) theme.palette.textMuted else colors.gutter)
            }
            popoverOnHover(HOVER_AUTHOR_MILLIS, Placement.BelowStart) {
                col(); gap(2.px); maxW(420.px); px(10.px); py(8.px); textSize(12.px); fontFamily("sans-serif")
                bg(theme.palette.surface); border(1.px); borderColor(theme.palette.border); rounded(6.px); shadowMd()
                text(commit.subject) { medium() }
                text("${commit.author}, ${commit.date}, ${commit.shortId}") { textColor(theme.palette.textMuted) }
            }.motion(theme.motion.tooltip)
        }
    }

    // The green arrow that starts what is on the line, two of them for all tests of a class.
    private fun runMarker(row: Div, place: RunPlace, width: Float, colors: CodeColors) {
        val state = if (testStates.isEmpty()) null else stateOf(place)
        val failed = theme.palette.danger
        row.div {
            id("run-${place.line}")
            w(width.px); hFull(); shrink0(); cursorPointer(); keepFocus()
            role(Role.Button); label("Run ${place.name}" + if (state == null) "" else ", ${state.name.lowercase()} last time")
            hover { bg(colors.currentLine) }
            // The list would move the caret to the press.
            onMouseDown { }
            onClick { onRun?.invoke(place) }
            val arrow = Canvas {
                val a = 4.5f
                val right = this.width - NUMBER_GAP
                val cy = height / 2f
                val ink = if (state == TestState.Failed) failed else colors.addedName
                fun triangle(x: Float) = path(Path().moveTo(x, cy - a).lineTo(x + a * 1.6f, cy).lineTo(x, cy + a).close(), fill = ink)
                triangle(right - a * 1.6f)
                // A tick or a cross beside the arrow: red and green alone do not tell everyone.
                val x = right - a * 3.6f
                when (state) {
                    TestState.Passed -> path(Path().moveTo(x, cy).lineTo(x + a * 0.55f, cy + a * 0.6f).lineTo(x + a * 1.5f, cy - a * 0.7f), stroke = ink, strokeWidth = 1.6f)
                    TestState.Failed -> path(Path().moveTo(x, cy - a * 0.65f).lineTo(x + a * 1.3f, cy + a * 0.65f).moveTo(x + a * 1.3f, cy - a * 0.65f).lineTo(x, cy + a * 0.65f), stroke = ink, strokeWidth = 1.6f)
                    else -> if (place.kind == RunKind.TestClass) triangle(right - a * 2.9f)
                }
            }
            arrow.absolute(); arrow.inset(0.px)
            add(arrow)
        }
    }

    // The number of a line that can have a breakpoint, or the dot in its place, as in IntelliJ.
    private fun stopMarker(row: Div, line: Int, stop: Int, bound: Set<Int>?, width: Float, worst: Int, isCurrent: Boolean, colors: CodeColors) {
        row.div {
            id("stop-$line")
            relative(); row(); itemsCenter(); justifyEnd(); w(width.px); hFull(); shrink0(); pr(NUMBER_GAP.px); cursorPointer(); keepFocus()
            role(Role.Button); label(if (stop >= 0) "Remove breakpoint at line ${stop + 1}" else "Set breakpoint at line ${line + 1}")
            // The press goes on to the list, so that a drag along the numbers still selects lines.
            onMouseDown { it.propagate() }
            onClick { toggleBreakpoint(if (stop >= 0) stop else line) }
            if (onEditBreakpoint != null) {
                onContextMenu { editBreakpoint(if (stop >= 0) stop else line) }
                onLongPress { editBreakpoint(if (stop >= 0) stop else line) }
            }
            if (stop >= 0) {
                add(breakpointDot(bound == null || stop in bound, stop in document.breakpointConditions, colors).also { it.absolute(); it.inset(0.px) })
            } else {
                hover { bg(colors.currentLine) }
                text("${line + 1}") {
                    color(if (worst >= 0) colors.of(SEVERITIES[worst]) else if (isCurrent) colors.text else colors.gutter)
                    if (worst == Severity.Error.ordinal) semibold()
                }
            }
        }
    }

    // Hollow while the program has not loaded the code of the line, or has none for it; two lines in it stand for a condition.
    private fun breakpointDot(isBound: Boolean, isConditional: Boolean, colors: CodeColors): Canvas {
        val ground = theme.palette.window
        return Canvas {
            val r = min(5.5f, min(width, height) / 2f)
            val x = width - r - (if (width > 2f * r + NUMBER_GAP) NUMBER_GAP else 0f)
            circle(x, height / 2f, r, colors.breakpoint)
            if (!isBound) circle(x, height / 2f, r - 1.75f, ground)
            if (isConditional) for (y in listOf(-1.6f, 1.6f)) {
                path(Path().moveTo(x - 2.5f, height / 2f + y).lineTo(x + 2.5f, height / 2f + y), stroke = if (isBound) ground else colors.breakpoint, strokeWidth = 1.4f)
            }
        }
    }

    // The ribbon left of a marked line's number, where the run arrows leave room.
    private fun bookmarkRibbon(row: Div, x: Float, colors: CodeColors) {
        val ribbon = Canvas {
            path(Path().moveTo(0f, 0f).lineTo(width, 0f).lineTo(width, height).lineTo(width / 2f, height - 3f).lineTo(0f, height).close(), fill = colors.bookmark)
        }
        ribbon.absolute(); ribbon.left((x + 2f).px); ribbon.top(((lineHeight - RIBBON_HEIGHT) / 2f).px)
        ribbon.w(RIBBON_WIDTH.px); ribbon.h(RIBBON_HEIGHT.px)
        row.add(ribbon)
    }

    // The gutter's column of arrows: down where a block can fold, right where a row has folds.
    private fun foldMarker(row: Div, line: Int, foldable: Boolean, folded: Boolean, colors: CodeColors): Div {
        val marker = Div()
        marker.apply {
            relative(); w(FOLD_WIDTH.px); hFull(); shrink0()
            if (foldable) {
                id("fold-$line")
                keepFocus()
                // The list would move the caret to the press; the arrow only folds.
                onMouseDown { }
                onClick { toggleFold(line) }
                val arrow = Canvas {
                    val cx = width / 2f - 1f
                    val cy = height / 2f
                    val a = 3f
                    val path = Path()
                    if (folded) path.moveTo(cx - a / 2, cy - a).lineTo(cx + a / 2, cy).lineTo(cx - a / 2, cy + a)
                    else path.moveTo(cx - a, cy - a / 2).lineTo(cx, cy + a / 2).lineTo(cx + a, cy - a / 2)
                    path(path, stroke = if (folded) colors.text else colors.gutter, strokeWidth = 1.25f)
                }
                arrow.absolute(); arrow.inset(0.px)
                add(arrow)
            }
        }
        row.add(marker)
        return marker
    }

    // The change that shows at the lines first to last, those of one row.
    private fun changeAt(changes: List<LineChange>, first: Int, last: Int): LineChange? {
        // The last one that starts by then reaches furthest: they do not overlap.
        var low = 0
        var high = changes.size
        while (low < high) {
            val middle = (low + high) / 2
            if (changes[middle].fromLine <= last) low = middle + 1 else high = middle
        }
        return changes.getOrNull(low - 1)?.takeIf { it.touches(first, last) }
    }

    // The strip at the gutter's edge beside a changed line; where lines are gone, a wedge at the
    // top of the line that follows them. Easier to hit than to see: [hit] is wider than its colour,
    // for a finger above all.
    private fun changeStrip(marker: Div, change: LineChange, line: Int, hit: Float, colors: CodeColors) {
        marker.div {
            id("change-$line")
            absolute(); top(0.px); right(0.px); bottom(0.px); w(hit.px)
            cursorPointer(); keepFocus()
            val color = if (change.isAdded) colors.added else if (change.isRemoved) colors.removed else colors.changed
            if (change.isRemoved) {
                val wedge = Canvas {
                    val x = width - STRIP_WIDTH - STRIP_GAP
                    path(Path().moveTo(x, 0f).lineTo(x + WEDGE, 0f).lineTo(x, WEDGE).close(), fill = color)
                }
                wedge.absolute(); wedge.inset(0.px)
                add(wedge)
            } else {
                div { absolute(); top(0.px); bottom(0.px); right(STRIP_GAP.px); w(STRIP_WIDTH.px); bg(color) }
            }
            // The list would move the caret to the press.
            onMouseDown { }
            onClick {
                // This may be the first thing done in this view: the card asks how wide it may be.
                lastWindow = it.window
                showChange(change, line)
            }
        }
    }

    // Whose the line is; the marks and what both had before are grey. The one that the bar's
    // buttons mean, which the caret is in, stands out from the others.
    private fun conflictColor(conflict: Conflict, line: Int, isHere: Boolean, colors: CodeColors): Color {
        val alpha = if (isHere) 0.3f else 0.13f
        return when (conflict.sideOf(line)) {
            ConflictSide.Mine -> colors.changed.withAlpha(alpha)
            ConflictSide.Theirs -> colors.added.withAlpha(alpha)
            else -> colors.removed.withAlpha(alpha)
        }
    }

    private fun showChange(change: LineChange, line: Int) {
        hideHover()
        changeCard = ChangeCard(Spot(gutterWidth, document.rowOf(document.rope.lineStart(line))), change)
    }

    /** Whether the card with the committed lines of a change is open. */
    val changeOpen: Boolean get() = changeCard != null

    /**
     * Puts the caret on the next lines that differ from [committed], or on those before, going
     * round at the ends; an open card goes along.
     */
    fun goToChange(forward: Boolean) {
        val doc = document
        val all = lineChanges()
        val line = doc.rope.lineOf(doc.primary.head)
        if (all.isEmpty()) {
            note(if (committed == null) "No committed version of this file to compare with" else "No changes since the last commit", doc.primary.head)
            return
        }
        val target = if (forward) all.firstOrNull { it.fromLine > line } ?: all.first()
        else all.lastOrNull { it.fromLine < line } ?: all.last()
        doc.setCaret(doc.rope.lineStart(target.fromLine))
        refresh(reveal = true)
        if (changeCard != null) {
            changeCard = null
            showChange(target, target.fromLine)
        }
    }

    // Every change that a caret or a selection touches, as one step to undo.
    private fun rollbackLines() {
        val doc = document
        val rope = doc.rope
        val at = doc.selections.map { sel ->
            // A selection that ends at the start of a line ends with the line before.
            val last = rope.lineOf(sel.end)
            rope.lineOf(sel.start) to if (sel.end > sel.start && sel.end == rope.lineStart(last)) last - 1 else last
        }
        rollback(lineChanges().filter { change -> at.any { (first, last) -> change.touches(first, last) } })
    }

    private fun rollback(changes: List<LineChange>) {
        changeCard = null
        if (changes.isEmpty() || readOnly) return
        document.replaceRanges(changes.map { it.start until it.end }, changes.map { it.old })
        refresh(reveal = true)
    }

    // What stood where the lines changed, and what can be done about it.
    private fun changeBox(box: Div, change: LineChange, colors: CodeColors) {
        val palette = theme.palette
        val old = change.old.removeSuffix("\n").removeSuffix("\r").replace("\r\n", "\n")
        box.apply {
            id("change")
            col(); w(min(CHANGE_CARD_WIDTH, (lastWindow?.width ?: CHANGE_CARD_WIDTH) - 16f).px)
            bg(palette.surface); border(1.px); borderColor(palette.border); rounded(6.px); shadowMd()
            fontFamily("sans-serif"); textSize(12.px)
            role(Role.Dialog); label("Change since the last commit")
            div {
                row(); itemsCenter(); gap(4.px); p(4.px); shrink0()
                val count = if (change.isAdded) change.toLine - change.fromLine else old.count { it == '\n' } + 1
                val lines = if (count == 1) "1 line" else "$count lines"
                text(if (change.isAdded) "$lines new" else if (change.isRemoved) "$lines removed" else "Before, $lines") {
                    px(4.px); flex1(); minW(0.px); textColor(palette.textMuted); maxLines(1); ellipsis()
                }
                cardButton(this, "Previous change", icon = UP_ICON) { goToChange(forward = false) }
                cardButton(this, "Next change", icon = DOWN_ICON) { goToChange(forward = true) }
                if (!change.isAdded) cardButton(this, "Copy") { lastWindow?.clipboardText = change.old }
                if (!readOnly) cardButton(this, "Rollback") { rollback(listOf(change)) }
            }
            if (!change.isAdded) div {
                id("changeOld")
                col(); maxH((CHANGE_CARD_LINES * lineHeight).px); overflowYScroll(); overflowXScroll()
                borderT(1.px); borderColor(palette.border); py(4.px); px(8.px)
                fontFamily(MONOSPACE); textSize(fontSize.px); textColor(colors.text)
                for (line in old.split('\n').take(MAX_CHANGE_LINES)) {
                    text(expandLine(line, tabSize).ifEmpty { " " }) { singleLine(); shrink0(); h(lineHeight.px) }
                }
            }
        }
    }

    private fun cardButton(box: Div, name: String, icon: String? = null, press: () -> Unit) {
        val palette = theme.palette
        box.div {
            id(name)
            h(24.px); center(); shrink0(); rounded(4.px); cursorPointer(); keepFocus()
            if (icon == null) px(8.px) else w(24.px)
            role(Role.Button); label(name)
            hover { bg(palette.surfaceHover) }
            active { bg(palette.surfacePressed) }
            if (icon == null) text(name) { textColor(palette.text) }
            else icon(icon) { size(14.px); stroke(2f); color(palette.textMuted) }
            onClick { press() }
        }
    }

    private companion object {
        const val MONOSPACE = "monospace"

        // Generate's dialog, and how much its two lists grow before they scroll.
        const val DIALOG_WIDTH = 560f
        const val DIALOG_ROWS_HEIGHT = 260f
        const val DIALOG_PREVIEW_HEIGHT = 180f

        // Keys that the code handles itself, without an action the keymap could name.
        val CUT_KEYS = KeySequence.parse("primary-x").label()
        val COPY_KEYS = KeySequence.parse("primary-c").label()
        val PASTE_KEYS = KeySequence.parse("primary-v").label()
        /** What reads or changes more than the lines that are shown of a file in [excerpts]. */
        val WHOLE_FILE = setOf(
            EditCommand.Generate, EditCommand.SurroundWith, EditCommand.Unwrap, EditCommand.ExtractVariable, EditCommand.ExtractMethod, EditCommand.InlineVariable,
            EditCommand.OptimizeImports, EditCommand.Fold, EditCommand.FoldAll, EditCommand.Reformat, EditCommand.ShowActions,
            EditCommand.RollbackLines, EditCommand.ToggleBookmark, EditCommand.ToggleBreakpoint, EditCommand.EditBreakpoint,
        )
        val DECLARATION_KEYS = KeySequence.parse("primary-b").label()
        const val QUESTION_ROUNDS = 4
        const val LINE_SPACING = 1.5f
        const val DIGIT_WIDTH = 0.62f
        const val GUTTER_PADDING = 12f
        // Between a line's number and the column of fold arrows, and that column's width.
        const val NUMBER_GAP = 4f
        const val FOLD_WIDTH = 14f

        const val RIBBON_WIDTH = 7f
        const val RIBBON_HEIGHT = 11f

        // The authors of the lines are smaller than the text, and long names cut off.
        const val AUTHOR_SIZE = 0.85f
        const val DAY_LENGTH = 10
        const val MOST_OF_AUTHOR = 16
        const val HOVER_AUTHOR_MILLIS = 400L

        // The strip beside changed lines: its colour, the wedge where lines are gone, and what
        // takes a click.
        const val STRIP_WIDTH = 3f
        const val STRIP_GAP = 3f
        const val WEDGE = 6f
        const val STRIP_HIT_WIDTH = 8f
        const val CHANGE_CARD_WIDTH = 560f
        const val CHANGE_CARD_LINES = 12
        const val MAX_CHANGE_LINES = 400
        const val UP_ICON = "M12 19V5M6 11l6-6 6 6"
        const val DOWN_ICON = "M12 5v14M6 13l6 6 6-6"

        // Comparing takes a desktop 2 ms a keystroke for 200,000 characters: a longer text than
        // this would cost too much of a frame, and shows no marks.
        const val MAX_COMPARED = 500_000
        const val BRACKET_SCAN = 20_000
        const val HOVER_MILLIS = 500L

        // How much of an expression the list of them shows.
        const val EXPRESSION_LENGTH = 60
        val SPACES = Regex("\\s+")

        // How few columns a wrapped row has at least, and the room behind it for the caret, in pixels.
        const val LEAST_WRAP = 10
        const val CARET_ROOM = 8f

        // At most this many lines stay at the top, over no more than this share of the rows.
        const val STICKY_LINES = 5
        const val STICKY_SHARE = 4

        // Blocks are read again this long after the last edit, and not at all in a very long file.
        const val STICKY_MILLIS = 300L
        const val STICKY_LENGTH = 4_000_000

        // The strip along the edge in which the list's scrollbar takes the pointer.
        const val SCROLLBAR_WIDTH = 10f
        const val LEAVE_MILLIS = 300L
        const val MAX_HOVER_LINES = 40
        const val MAX_PROBLEM_LINES = 200
        const val MAX_COMPLETION_ROWS = 10

        // The most signatures parameter info shows: overloads beyond are left out.
        const val MAX_SIGNATURES = 8

        // The most code actions the list shows.
        const val MAX_ACTIONS = 15
        const val MIN_COMPLETION_WIDTH = 280f
        const val MAX_COMPLETION_WIDTH = 600f
        val CLOSING_KEYS = setOf(Keys.Left, Keys.Right, Keys.Home, Keys.End, Keys.PageUp, Keys.PageDown, Keys.Up, Keys.Down, Keys.Enter, Keys.Tab, Keys.Delete)

        // A letter for the protocol's kind of a proposal, and the token kind whose colour it takes.
        fun kindOf(kind: Int): Pair<String, TokenKind> = when (kind) {
            1 -> "t" to TokenKind.Identifier
            2, 3, 4 -> "f" to TokenKind.Function
            5, 10, 20 -> "p" to TokenKind.Property
            6, 21 -> "v" to TokenKind.Identifier
            7, 22 -> "C" to TokenKind.Type
            8 -> "I" to TokenKind.Type
            13 -> "E" to TokenKind.Type
            25 -> "T" to TokenKind.Type
            9 -> "m" to TokenKind.Identifier
            14 -> "k" to TokenKind.Keyword
            15 -> "s" to TokenKind.String
            else -> "·" to TokenKind.Punctuation
        }
        // The protocol's kinds of a completion proposal for a word of the text and a keyword.
        const val TEXT_KIND = 1
        const val KEYWORD_KIND = 14
        const val SNIPPET_KIND = 15
        const val CLASS_KIND = 7
        const val FUNCTION_KIND = 3

        // Imports: how long typing pauses before the missing ones are added, the longest
        // text that is searched for them, and how many proposals of names to import a list shows.
        const val AUTO_IMPORT_DELAY_MILLIS = 400L
        const val MAX_AUTO_IMPORT_LENGTH = 400_000
        const val MAX_IMPORT_PROPOSALS = 40
        const val HEADER_SNIFF = 16_384

        // The sort text that marks a proposal as a live template of the editor's own.
        const val TEMPLATE_SORT = "\u0000template"

        // And one that is written behind a value.
        const val POSTFIX_SORT = "\u0000postfix"
        val SEVERITIES = Severity.entries.toTypedArray()
        const val CHARACTER = 0
        const val WORD = 1
        const val LINE = 2
        const val NO_HANDLE = 0
        const val CARET_HANDLE = 1
        const val START_HANDLE = 2
        const val END_HANDLE = 3
        val HANDLE_IDS = arrayOf("", "caretHandle", "selectionStart", "selectionEnd")
        const val HANDLE_SIZE = 22f

        /** How wide the toolbar over a finger's selection gets: a narrow phone's screen. */
        const val TOOLBAR_WIDTH = 344f

        // How long a search may take before the code says that it goes on.
        const val WAIT_MILLIS = 400L

        /** How many characters a block of the text an input method reads has. */
        const val IME_BLOCK = 1024
        const val MIN_FONT_SIZE = 8f
        const val MAX_FONT_SIZE = 40f
    }
}

/**
 * What one line shows besides its text, in columns of the line with tabs expanded: start and
 * end pairs for [matches], [selections] and [composition], single columns for [carets] and
 * [brackets]. A selection that goes on past the end of the line takes one column more, so that
 * a selected line break shows.
 */
internal class LineMarks(
    val selections: IntArray,
    val carets: IntArray,
    val caretPrimary: Int,
    val composition: IntArray,
    val brackets: IntArray,
    val matches: IntArray,
    /** Start column, end column and severity ordinal of each problem on the line. */
    val problems: IntArray = None,
    /** Start and end columns of each appearance of the name at the caret. */
    val uses: IntArray = None,
    /** The columns of the indentation guides, in the line's leading spaces. */
    val guides: IntArray = None,
    /** Start and end columns of the placeholders of folded code in the row. */
    val placeholders: IntArray = None,
) {
    /** Whether only indentation guides are drawn, which needs no shaped line. */
    val onlyGuides: Boolean
        get() = selections.isEmpty() && carets.isEmpty() && composition.isEmpty() && brackets.isEmpty() && matches.isEmpty() &&
            problems.isEmpty() && uses.isEmpty() && placeholders.isEmpty()

    val isEmpty: Boolean
        get() = onlyGuides && guides.isEmpty()

    companion object {
        internal val None = IntArray(0)

        fun collect(
            lineStart: Int,
            lineEnd: Int,
            content: String,
            tab: Int,
            selections: List<dev.kpui.editor.model.Selection>,
            primary: dev.kpui.editor.model.Selection,
            composition: IntArray?,
            bracket: Pair<Int, Int>?,
            matches: List<IntRange>,
            problems: IntArray? = null,
            uses: IntArray? = null,
            guides: IntArray = None,
            columns: ((Int) -> Int)? = null,
            placeholders: IntArray = None,
            textStart: Int = lineStart,
            goesOn: Boolean = false,
        ): LineMarks {
            // A row with folds counts its columns through them, see Document.rowColumn.
            fun column(offset: Int) = if (columns != null) columns(offset) else columnIn(content, offset - lineStart, tab)
            val endColumn = column(lineEnd)
            // The end of a row whose line goes on is the beginning of the next one.
            val last = if (goesOn) lineEnd - 1 else lineEnd
            val pastEnd = if (goesOn) endColumn else endColumn + 1
            var selected = None
            var carets = None
            var caretPrimary = -1
            for (sel in selections) {
                if (sel.end < lineStart) continue
                if (sel.start > last) break
                if (!sel.isEmpty && sel.end > lineStart) {
                    val from = column(max(sel.start, lineStart))
                    val to = if (sel.end > lineEnd) pastEnd else column(sel.end)
                    selected += intArrayOf(from, to)
                }
                if (sel.head in lineStart..last) {
                    carets += column(sel.head)
                    if (sel == primary) caretPrimary = column(sel.head)
                }
            }
            var composed = None
            if (composition != null) {
                var i = 0
                while (i < composition.size) {
                    val start = composition[i]
                    val end = composition[i + 1]
                    if (end > start && start <= last && end >= lineStart) composed += intArrayOf(column(max(start, lineStart)), column(min(end, lineEnd)))
                    i += 2
                }
            }
            var brackets = None
            if (bracket != null) {
                if (bracket.first in lineStart until lineEnd) brackets += column(bracket.first)
                if (bracket.second in lineStart until lineEnd) brackets += column(bracket.second)
            }
            var found = None
            if (matches.isNotEmpty()) {
                // The first match that ends after the line starts, by binary search: there can be thousands.
                var lo = 0
                var hi = matches.size
                while (lo < hi) {
                    val mid = (lo + hi) ushr 1
                    if (matches[mid].last < lineStart) lo = mid + 1 else hi = mid
                }
                var i = lo
                while (i < matches.size && matches[i].first <= last) {
                    val m = matches[i]
                    found += intArrayOf(column(max(m.first, lineStart)), column(min(m.last + 1, lineEnd)))
                    i++
                }
            }
            var marked = None
            if (problems != null) {
                var i = 0
                while (i < problems.size) {
                    // A problem that ends past the line's last character marks one column after it.
                    if (problems[i] <= last && problems[i + 1] > lineStart) {
                        marked += intArrayOf(column(max(problems[i], lineStart)), if (problems[i + 1] > lineEnd) pastEnd else column(problems[i + 1]), problems[i + 2])
                    }
                    i += 3
                }
            }
            var used = None
            if (uses != null) {
                var i = 0
                while (i < uses.size) {
                    val from = max(textStart + uses[i], lineStart)
                    val to = min(textStart + uses[i + 1], lineEnd)
                    if (from < to) used += intArrayOf(column(from), column(to))
                    i += 2
                }
            }
            return LineMarks(selected, carets, caretPrimary, composed, brackets, found, marked, used, guides, placeholders)
        }
    }
}

private fun isName(kind: TokenKind): Boolean =
    kind == TokenKind.Identifier || kind == TokenKind.Type || kind == TokenKind.Function ||
        kind == TokenKind.Property || kind == TokenKind.Parameter

/**
 * The name at [offset] on [line]: the identifier the caret is in, or the one it stands right
 * after. Null in a string, a comment, a keyword or between words.
 */
internal fun nameAt(text: Rope, highlighter: Highlighter, offset: Int, line: Int): String? {
    val tokens = Tokens()
    val content = highlighter.tokens(line, tokens)
    val at = offset - text.lineStart(line)
    var before = -1
    for (i in 0 until tokens.count) {
        if (!isName(tokens.kind(i))) continue
        if (tokens.start(i) <= at && at < tokens.end(i)) return content.substring(tokens.start(i), tokens.end(i))
        if (tokens.end(i) == at) before = i
    }
    return if (before < 0) null else content.substring(tokens.start(before), tokens.end(before))
}

/**
 * Where [name] appears as a name in [content], a line with its [tokens]: start and end index
 * pairs, or null where it does not. Strings and comments do not count, as in IntelliJ.
 */
internal fun usesIn(content: String, tokens: Tokens, name: String): IntArray? {
    var found: IntArray? = null
    for (i in 0 until tokens.count) {
        val start = tokens.start(i)
        if (tokens.end(i) - start != name.length || !isName(tokens.kind(i))) continue
        if (!content.regionMatches(start, name, 0, name.length)) continue
        found = if (found == null) intArrayOf(start, start + name.length) else found + intArrayOf(start, start + name.length)
    }
    return found
}

// How far up and down a blank line looks for code to take its indentation from.
private const val GUIDE_SCAN = 100

/** With more carets than this no tag is closed, since each looks at the lines around it. */
private const val MOST_TAGS = 50

/**
 * The indentation of [line] in columns. A blank line takes the smaller indentation of the code
 * around it, counting a closing bracket below as one level deeper, so the guides of a block go
 * on through its blank lines and stop above the bracket that ends it.
 */
internal fun indentColumns(text: Rope, line: Int, content: String, tab: Int): Int {
    val own = leadingColumns(content, tab)
    if (own >= 0) return own
    var above = 0
    var l = line - 1
    while (l >= 0 && l >= line - GUIDE_SCAN) {
        val columns = leadingColumns(text, l, tab)
        if (columns >= 0) { above = columns; break }
        l--
    }
    var below = 0
    l = line + 1
    while (l < text.lineCount && l <= line + GUIDE_SCAN) {
        val columns = leadingColumns(text, l, tab)
        if (columns >= 0) {
            val first = text[text.lineStart(l) + firstCodeIndex(text, l)]
            below = if (first == '}' || first == ')' || first == ']') columns + tab else columns
            break
        }
        l++
    }
    return min(above, below)
}

/** The columns at which guides are drawn for a line indented by [indent] columns. */
internal fun guideColumns(indent: Int, step: Int): IntArray {
    if (indent < step) return LineMarks.None
    val guides = IntArray((indent - 1) / step + 1)
    for (i in guides.indices) guides[i] = i * step
    return guides
}

// The columns before the first character that is not a space or tab, or -1 on a blank line.
private fun leadingColumns(content: String, tab: Int): Int {
    var column = 0
    for (c in content) {
        column = when (c) {
            ' ' -> column + 1
            '\t' -> (column / tab + 1) * tab
            else -> return column
        }
    }
    return -1
}

private fun leadingColumns(text: Rope, line: Int, tab: Int): Int {
    var column = 0
    val start = text.lineStart(line)
    val end = text.lineEnd(line)
    for (i in start until end) {
        column = when (text[i]) {
            ' ' -> column + 1
            '\t' -> (column / tab + 1) * tab
            else -> return column
        }
    }
    return -1
}

private fun firstCodeIndex(text: Rope, line: Int): Int {
    val start = text.lineStart(line)
    var i = start
    while (text[i] == ' ' || text[i] == '\t') i++
    return i - start
}

/** The column of the character at [index] of [line], with tabs taken to the next stop. */
internal fun columnIn(line: String, index: Int, tab: Int): Int {
    var column = 0
    for (i in 0 until min(index, line.length)) column = if (line[i] == '\t') (column / tab + 1) * tab else column + 1
    return column
}

/** [line] with its tabs as spaces up to the next stop, as the view shows it. */
internal fun expandLine(line: String, tab: Int): String {
    if (line.indexOf('\t') < 0) return line
    val out = StringBuilder(line.length + 8)
    expand(line, 0, line.length, 0, tab, out)
    return out.toString()
}

/**
 * Adds the tokens of a line as texts, a space after a token in the same text as the token,
 * so a line of code is a handful of elements and not one per space. With [from] and [to],
 * only that part of the line, starting at [startColumn]; returns the column after it.
 */
internal fun addPieces(
    row: Div,
    line: String,
    tokens: Tokens,
    colors: CodeColors,
    tab: Int,
    scratch: StringBuilder,
    from: Int = 0,
    to: Int = line.length,
    startColumn: Int = 0,
    hints: RowHints? = null,
): Int {
    var column = startColumn
    var index = 0
    while (index < tokens.count) {
        val start = max(tokens.start(index), from)
        val end = min(tokens.end(index), to)
        if (start >= end) {
            index++
            continue
        }
        scratch.setLength(0)
        val kind = tokens.kind(index)
        val before = column
        column = expand(line, start, end, column, tab, scratch)
        index++
        // Spaces before the first token are a piece of their own; after a token they join it.
        if (kind != TokenKind.Whitespace && index < tokens.count && tokens.kind(index) == TokenKind.Whitespace) {
            val spaceEnd = min(tokens.end(index), to)
            if (tokens.start(index) < spaceEnd) column = expand(line, tokens.start(index), spaceEnd, column, tab, scratch)
            index++
        }
        // A hint within the piece parts it in two.
        var done = 0
        while (hints != null && hints.next < hints.columns.size && hints.columns[hints.next] < column) {
            val at = hints.columns[hints.next] - before
            if (at > done) row.add(pieceOf(scratch.substring(done, at), kind, colors))
            done = max(done, at)
            row.add(hintBox(hints, hints.next++, colors))
        }
        val rest = if (done == 0) scratch.toString() else scratch.substring(done)
        // From its TODO on a comment stands out.
        val mark = if (kind == TokenKind.Comment) Todos.markIn(rest) else -1
        if (mark > 0) row.add(pieceOf(rest.substring(0, mark), kind, colors))
        val piece = pieceOf(if (mark > 0) rest.substring(mark) else rest, kind, colors)
        if (mark >= 0) piece.color(colors.todo)
        row.add(piece)
    }
    return column
}

private fun pieceOf(text: String, kind: TokenKind, colors: CodeColors): Text {
    val piece = Text(text)
    // Exactly as wide as its characters: rounded up, every piece would push the rest of
    // the line a little to the right of where the caret and the selection are drawn.
    piece.singleLine()
    piece.shrink0()
    if (kind == TokenKind.Comment) piece.italic()
    piece.color(colors.of(kind))
    return piece
}

// Exactly as wide as [RowHints] says, whatever its letters take.
private fun hintBox(hints: RowHints, index: Int, colors: CodeColors): Div {
    val box = Div()
    box.shrink0(); box.w(hints.widths[index].px); box.px(RowHints.MARGIN.px)
    box.div {
        center(); rounded(4.px); bg(colors.fold); flex1(); minW(0.px); overflowHidden()
        text(hints.labels[index]) { singleLine(); textSize(hints.textSize.px); color(colors.text.withAlpha(0.7f)) }
    }
    return box
}

/** Appends [line] from [start] to [end] to [out] with tabs as spaces; returns the column after it. */
private fun expand(line: String, start: Int, end: Int, column: Int, tab: Int, out: StringBuilder): Int {
    var col = column
    for (i in start until end) {
        val c = line[i]
        if (c == '\t') {
            val spaces = tab - col % tab
            repeat(spaces) { out.append(' ') }
            col += spaces
        } else {
            out.append(c)
            col++
        }
    }
    return col
}

/** A test's name in its file: the classes around it, a `$` between them, then the test; for a class of tests the class alone. */
internal fun testKey(place: RunPlace): String =
    (place.classes.joinToString("$") + if (place.kind == RunKind.TestClass) "$" else ".").trimStart('$', '.') + place.name

/** The same of a [result]. */
internal fun testKey(result: TestResult): String = "${result.simpleClass}.${result.method}"

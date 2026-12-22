package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.PathText
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.Rope
import dev.kpui.editor.model.Search
import dev.kpui.editor.model.SearchQuery
import dev.kpui.editor.model.Tokenizer
import dev.kpui.editor.model.lsp.LanguageService
import dev.kpui.editor.model.lsp.LspDocument
import dev.kpui.editor.model.lsp.LspLocation
import dev.kpui.editor.model.lsp.LspRange
import dev.kpui.editor.model.lsp.SemanticTokens
import dev.kpui.editor.model.lsp.Severity
import dev.kpui.editor.model.lsp.offsetsOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The editor of stage E1: one file under a bar with its name, whether it has unsaved changes,
 * and where the caret is; a find bar (Ctrl+F, with replace on Ctrl+R) over the code. [open]
 * reads a file through [fs] and Ctrl+S writes it back; [show] puts text in directly, as tests
 * and benchmarks do. The IDE shell (E2) and the phone shell (EM2) will embed the same [code] view.
 *
 * With [languages] (stage E3), a file read from [fs] is connected to the language server for
 * its kind: its problems are marked, hover shows what the server says, Ctrl+B goes to a
 * declaration ([onNavigate] for one in another file), Ctrl+Space completes, Shift+F6 renames,
 * Alt+F7 finds usages, and the server's colouring is laid over the editor's own.
 */
class EditorView(private val fs: ProjectFs? = null, private val languages: LanguageService? = null) : View() {
    /** The name of the file shown, or `null` before one was opened. */
    var fileName: String? by state(null)
        private set

    /** What went wrong opening or saving the last file, shown instead of it or in the bar. */
    var error: String? by state(null)
        private set

    /** Whether a file is being read. */
    var loading: Boolean by state(false)
        private set

    /**
     * Asks the user for a file, through what the platform has (the system's file picker on
     * Android), and calls [open] with it. With a handler the bar shows an Open button, and an
     * editor without a file offers it in the middle.
     */
    var onOpenFile: (() -> Unit)? by state(null)

    /**
     * Whether the bar over the code shows, with the file's name and where the caret is. The IDE
     * shell (E2) hides it: its tab names the file, and its status bar shows [status].
     */
    var showsBar: Boolean by state(true)

    /** Whether the file has changes that were not saved; reading it renders again when that changes. */
    val isModified: Boolean
        get() {
            code.rope
            return code.document.isModified
        }

    /** What the bar shows on its right: the caret's line and column, the number of lines, or what is going on. */
    fun status(): String {
        val name = fileName
        val problem = error
        val rope = code.rope
        val document = code.document
        val head = document.primary.head
        val lines = rope.lineCount
        val carets = document.selections.size
        return when {
            loading -> "Opening…"
            saving -> "Saving…"
            problem != null && !problem.startsWith("Not saved") -> ""
            name == null -> ""
            else -> {
                val position = "Ln ${rope.lineOf(head) + 1}, Col ${document.columnOf(head) + 1}"
                val count = if (lines == 1) "1 line" else "$lines lines"
                if (carets > 1) "$carets carets · $position · $count" else "$position · $count"
            }
        }
    }

    /** The code view, with the text and how it is coloured. */
    val code = CodeView()

    /** The file as its language server sees it, or `null` without one. */
    var language: LspDocument? = null
        private set

    /** Opens a declaration in another file; see [CodeView.onNavigate]. */
    var onNavigate: ((LspLocation) -> Boolean)?
        get() = code.onNavigate
        set(value) {
            code.onNavigate = value
        }

    /** The path of the file shown, or `null` for text that was only [show]n. */
    val path: String? get() = filePath

    /** How many errors and warnings the language server reports for the file. */
    fun problemCounts(): Pair<Int, Int> {
        val all = code.diagnostics
        return all.count { it.severity == Severity.Error } to all.count { it.severity == Severity.Warning }
    }

    /** Shows [text] as the content of a file named [name]; its extension picks the highlighting. */
    fun show(name: String, text: String) = show(name, Rope.of(text), null)

    private var opened = 0
    private var filePath: String? = null
    private var saving by state(false)

    /** Whether [save] is still writing the file. */
    val isSaving: Boolean get() = saving
    private var revealOnOpen: LspRange? = null
    private var offsetOnOpen = -1
    private var lengthOnOpen = 0
    private var historyOnOpen: String? = null

    private fun show(name: String, rope: Rope, from: String?) {
        code.tokenizer = Tokenizer.forFile(name)
        code.filePath = from ?: name
        code.rope = rope
        code.documentKey = ++opened
        filePath = from
        fileName = name
        code.accessibilityName = name
        error = null
        loading = false
        closeFind()
        connect(from)
        historyOnOpen?.let { code.document.restoreHistory(it) }
        historyOnOpen = null
        revealOnOpen?.let { reveal(it) }
        revealOnOpen = null
        if (offsetOnOpen >= 0) revealOffset(offsetOnOpen, lengthOnOpen)
        offsetOnOpen = -1
    }

    // Connects the text to the language server for its kind, after the text is in place: the
    // server is sent the file as it is now.
    private fun connect(from: String?) {
        language?.detach()
        language = null
        code.language = null
        code.diagnostics = emptyList()
        code.semanticTokens = SemanticTokens.Empty
        val service = languages ?: return
        val lsp = service.attach(from ?: return, code.document) ?: return
        language = lsp
        code.language = lsp
        code.diagnostics = lsp.diagnostics
        lsp.onDiagnostics = { code.diagnostics = it }
        code.semanticTokens = lsp.semanticTokens
        lsp.onSemanticTokens = { code.semanticTokens = it }
    }

    /** Stops telling the language server about this file, as closing its tab does. */
    fun disconnect() {
        language?.detach()
        language = null
        code.language = null
        code.semanticTokens = SemanticTokens.Empty
    }

    /**
     * Puts the caret at the start of [range] and scrolls to it; a file still being read does
     * it once it is shown.
     */
    fun reveal(range: LspRange) {
        if (loading) {
            revealOnOpen = range
            return
        }
        code.document.setCaret(code.document.rope.offsetsOf(range).first)
        code.refresh(reveal = true)
    }

    /**
     * Puts the caret at [offset], with the [length] characters after it selected, and scrolls
     * to it, as Back and Forward and Find in Files do; once it is shown, for a file still being read.
     */
    fun revealOffset(offset: Int, length: Int = 0) {
        if (loading) {
            offsetOnOpen = offset
            lengthOnOpen = length
            return
        }
        code.showOffset(offset, jump = false)
        if (length > 0) {
            code.document.select(offset, offset + length)
            code.refresh(reveal = true)
        }
    }

    /**
     * The file's undo and redo history as text, for [restoreHistory] after the process was
     * gone; `null` while it is being read or when there is nothing to undo or redo.
     */
    fun history(): String? {
        val document = code.document
        if (loading || !(document.canUndo || document.canRedo)) return null
        return document.encodeHistory()
    }

    /**
     * Puts back a history that [history] gave, once the file is shown; it is dropped if the
     * file changed meanwhile.
     */
    fun restoreHistory(encoded: String) {
        if (loading) {
            historyOnOpen = encoded
            return
        }
        code.document.restoreHistory(encoded)
    }

    /** Reads the file at [path] through the [ProjectFs] this view was made with, and shows it. */
    fun open(path: String) {
        val files = checkNotNull(fs) { "This EditorView was made without a ProjectFs" }
        loading = true
        launch {
            var name = path.substringAfterLast('/').substringAfterLast('\\')
            try {
                name = files.displayName(path)
                // Building the rope of a large file takes milliseconds too: off the UI thread.
                val rope = withContext(Dispatchers.Default) { Rope.of(files.read(path)) }
                show(name, rope, path)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                fileName = name
                error = failure.message ?: failure::class.simpleName ?: "Could not read the file"
                loading = false
            }
        }
    }

    /**
     * Follows the file to its new path [to] after it was renamed: the text with its unsaved
     * changes, the caret and the undo history stay, and the name decides anew how it is
     * coloured and which language server it goes to.
     */
    fun moved(to: String) {
        val name = PathText.name(to)
        fileName = name
        if (filePath == null) return
        filePath = to
        code.filePath = to
        code.accessibilityName = name
        code.tokenizer = Tokenizer.forFile(name)
        connect(to)
        code.refresh()
    }

    /**
     * Writes the text back to the file it was opened from, as Ctrl+S does; text that was only
     * [show]n has nowhere to go and stays as it is.
     */
    fun save() {
        val files = fs ?: return
        val target = filePath ?: return
        val document = code.document
        val rope = document.rope
        saving = true
        launch {
            try {
                val text = withContext(Dispatchers.Default) { rope.toString() }
                files.write(target, text)
                // Only what was written counts as saved: typing while it was written stays modified.
                if (document.rope === rope) document.markSaved()
                language?.saved()
                error = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = "Not saved: " + (failure.message ?: failure::class.simpleName)
            } finally {
                saving = false
                code.refresh()
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Find and replace
    // -----------------------------------------------------------------------------------------

    /** Whether the find bar is open. */
    var findOpen: Boolean by state(false)
        private set

    private var replaceOpen by state(false)
    private var findText by state("")
    private var replaceText by state("")
    private var matchCase by state(false)
    private var wholeWord by state(false)
    private var regex by state(false)

    /** Opens the find bar, with the selected text (of one line) to look for, and replace too if [replace]. */
    fun openFind(replace: Boolean = false) {
        val selection = code.document.primary
        if (!selection.isEmpty) {
            val selected = code.document.textOf(selection)
            if ('\n' !in selected) findText = selected
        }
        findOpen = true
        replaceOpen = replace
        updateSearch(jump = false)
    }

    /** Closes the find bar; its matches are no longer marked. */
    fun closeFind() {
        findOpen = false
        code.search = null
    }

    private fun query() = SearchQuery(findText, matchCase, wholeWord, regex)

    // Marks the matches of what the bar asks for and, while it is typed, selects the first one
    // from where the selection starts, as an IDE's incremental find does.
    private fun updateSearch(jump: Boolean = true) {
        val query = query()
        code.search = query
        if (jump && query.pattern != null) {
            val document = code.document
            document.setCaret(document.primary.start)
            Search.findNext(document, query)
        }
        code.refresh(reveal = true)
    }

    /** Selects the next match of the find bar's text, or the one before with [forward] `false`. */
    fun findNext(forward: Boolean = true) {
        Search.findNext(code.document, query(), forward)
        code.refresh(reveal = true)
    }

    private fun replaceNext() {
        Search.replaceNext(code.document, query(), replaceText)
        code.refresh(reveal = true)
    }

    private fun replaceAll() {
        Search.replaceAll(code.document, query(), replaceText)
        code.refresh(reveal = true)
    }

    override fun render(): Element {
        val name = fileName
        val problem = error
        val busy = loading
        val pick = onOpenFile
        val palette = theme.palette
        val modified = isModified
        val withBar = showsBar
        // A surface keeps the bar and the code clear of a phone's status and navigation bars.
        // Without its bar the view is part of the IDE, whose own surface does that already.
        val root = surface()
        root.apply {
            col()
            if (!withBar) p(0.px)
            onKeyDown { event ->
                val m = event.modifiers
                when {
                    m.primary && event.key == "s" && !m.shift -> save()
                    m.primary && event.key == "f" && !m.shift -> openFind()
                    m.primary && event.key == "r" && !m.shift -> openFind(replace = true)
                    event.key == "f3" && findOpen -> findNext(!m.shift)
                    else -> event.propagate()
                }
            }
            // Without its bar the view keeps an empty one, where the find bar hangs.
            val bar = if (!withBar) div { h(0.px); shrink0() } else div {
                row(); itemsCenter(); gap(12.px); px(12.px); h(32.px); shrink0()
                bg(palette.surface); borderB(1.px); borderColor(palette.border)
                text((name ?: "No file") + if (modified) " •" else "") { medium() }
                if (problem?.startsWith("Not saved") == true) {
                    text(problem) { color(palette.danger) }
                }
                spacer()
                // On a phone the bar is narrow: the status gives way on one line, the buttons stay.
                text(status()) { color(palette.textMuted); ellipsis(); minW(0.px) }
                // Where files come from a picker (a phone) there is no menu, and maybe no Ctrl+S.
                if (pick != null && modified && filePath != null && fs != null) button("Save", ButtonVariant.Ghost) { h(28.px); onClick { save() } }
                if (pick != null) button("Open", ButtonVariant.Ghost) { h(28.px); onClick { pick() } }
            }
            bar.popover(findOpen, onClose = { closeFind() }, placement = Placement.BelowEnd, takesFocus = true, dismissible = false, gap = 4f) {
                findBar(this)
            }
            if (problem != null && !problem.startsWith("Not saved")) {
                div { p(16.px); text(problem) { color(palette.danger) } }
            } else if (name == null && !busy && pick != null) {
                div {
                    col(); flex1(); center(); gap(12.px)
                    text("No file open") { color(palette.textMuted) }
                    button("Open a file", ButtonVariant.Primary) { onClick { pick() } }
                }
            } else {
                child(code)
                // On a phone, over the soft keyboard: the keys it lacks for code (EM1).
                if (code.wantsExtraKeys) extraKeys(code)
            }
        }
        return root
    }

    private fun findBar(box: Div) {
        val palette = theme.palette
        val query = query()
        val matches = code.searchMatches()
        val primary = code.document.primary
        val current = matches.indexOfFirst { it.first == primary.start && it.last + 1 == primary.end }
        val count = when {
            findText.isEmpty() -> ""
            query.pattern == null -> "Bad pattern"
            matches.isEmpty() -> "No results"
            current >= 0 -> "${current + 1} of ${matches.size}"
            else -> "${matches.size} results"
        }
        val showReplace = replaceOpen
        box.apply {
            id("find")
            col(); gap(6.px); p(6.px); mr(12.px)
            bg(palette.surface); border(1.px); borderColor(palette.border); rounded(8.px); shadowMd()
            onKeyDown { event ->
                when (event.key) {
                    Keys.Escape -> closeFind()
                    "f3" -> findNext(!event.modifiers.shift)
                    else -> event.propagate()
                }
            }
            div {
                row(); itemsCenter(); gap(4.px)
                textInput(findText, { findText = it; updateSearch() }) {
                    includeComposition(); id("find-text"); w(200.px); placeholder("Find")
                    onSubmit { findNext() }
                }
                toggle(".*", regex) { regex = !regex; updateSearch() }
                toggle("Aa", matchCase) { matchCase = !matchCase; updateSearch() }
                toggle("W", wholeWord) { wholeWord = !wholeWord; updateSearch() }
                text(count) { w(84.px); textCenter(); color(if (query.pattern == null && findText.isNotEmpty()) palette.danger else palette.textMuted) }
                button("↑", ButtonVariant.Ghost) { h(26.px); onClick { findNext(forward = false) } }
                button("↓", ButtonVariant.Ghost) { h(26.px); onClick { findNext() } }
                button("×", ButtonVariant.Ghost) { h(26.px); onClick { closeFind() } }
            }
            if (showReplace) {
                div {
                    row(); itemsCenter(); gap(4.px)
                    textInput(replaceText, { replaceText = it }) {
                        id("replace-text"); w(200.px); placeholder("Replace")
                        onSubmit { replaceNext() }
                    }
                    button("Replace", ButtonVariant.Ghost) { h(26.px); onClick { replaceNext() } }
                    button("All", ButtonVariant.Ghost) { h(26.px); onClick { replaceAll() } }
                }
            }
        }
    }

    private fun Div.toggle(label: String, on: Boolean, flip: () -> Unit) {
        button(label, if (on) ButtonVariant.Primary else ButtonVariant.Ghost) { h(26.px); minW(28.px); onClick { flip() } }
    }
}

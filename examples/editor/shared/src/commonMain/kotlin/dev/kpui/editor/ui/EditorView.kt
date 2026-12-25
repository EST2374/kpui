package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.BeforeConflict
import dev.kpui.editor.model.Bookmark
import dev.kpui.editor.model.ConflictSide
import dev.kpui.editor.model.Edit
import dev.kpui.editor.model.FileMark
import dev.kpui.editor.model.Highlighter
import dev.kpui.editor.model.Indentation
import dev.kpui.editor.model.PathText
import dev.kpui.editor.model.PictureFile
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.Rope
import dev.kpui.editor.model.Search
import dev.kpui.editor.model.SearchQuery
import dev.kpui.editor.model.Tokenizer
import dev.kpui.editor.model.Tokens
import dev.kpui.editor.model.bookmarkAt
import dev.kpui.editor.model.debug.Breakpoint
import dev.kpui.editor.model.lineEdits
import dev.kpui.editor.model.linesOf
import dev.kpui.editor.model.lsp.LanguageService
import dev.kpui.editor.model.lsp.LspDocument
import dev.kpui.editor.model.lsp.LspLocation
import dev.kpui.editor.model.lsp.LspPosition
import dev.kpui.editor.model.lsp.LspRange
import dev.kpui.editor.model.lsp.SemanticTokens
import dev.kpui.editor.model.lsp.Severity
import dev.kpui.editor.model.lsp.offsetsOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** How long after the last change a file saves itself ([EditorView.autoSave]), in milliseconds. */
const val AUTO_SAVE_DELAY = 1000L

// How long to wait before the disk is read once more, where it could not be followed yet.
private const val FOLLOW_AGAIN = 200L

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
            picture != null -> ""
            saving > 0 -> "Saving…"
            problem != null && !problem.startsWith("Not saved") -> ""
            name == null -> ""
            else -> {
                val position = "Ln ${rope.lineOf(head) + 1}, Col ${document.columnOf(head) + 1}"
                val count = if (lines == 1) "1 line" else "$lines lines"
                if (carets > 1) "$carets carets · $position · $count" else "$position · $count"
            }
        }
    }

    /** The code view, with the text and how it is coloured; without text while a [picture] shows. */
    val code = CodeView()

    /** The picture that shows instead of code, for a file that is one. */
    internal var picture: Picture? by state(null)
        private set

    private val pictureView: PictureView by lazy {
        PictureView().also { it.onFocus = { code.onFocus?.invoke() } }
    }

    /** Whether the keyboard is in what shows of the file. */
    val isFocused: Boolean get() = (if (picture == null) code.focus else pictureView.focus).isFocused

    /** Puts the keyboard into what shows of the file. */
    fun focus() = (if (picture == null) code.focus else pictureView.focus).focus()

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

    /** Makes the commit that a merge waits for, once no conflict is left in the text; `null` offers nothing. */
    internal var onSolved: (() -> Unit)? by state(null)

    // Colours the file as it was before a merge.
    private var beforeCode: Highlighter? = null
    private val beforeTokens = Tokens()

    /** The commit or the step of a rebase that [CodeView.beforeMerge] was read for; `null` for none. */
    internal var beforeMergeOf: String? = null

    /** Which commit the project last asked Git about for [CodeView.committed], and by what name; `null` for none. */
    internal var comparedWith: String? = null

    /** Whether the user wants to see who wrote the lines ([CodeView.authors]). */
    internal var annotated: Boolean = false

    /** Asks Git for that. */
    internal var annotating: Job? = null

    private var opened = 0
    private var filePath: String? = null

    // How many saves are still writing: all of them, and those somebody asked for, which the
    // bar mentions. One that comes by itself every few words would only flicker there.
    private var writes = 0
    private var saving by state(0)

    /** Whether the file is still being written. */
    val isSaving: Boolean get() = writes > 0

    /**
     * Whether changes are written back by themselves, [AUTO_SAVE_DELAY] after the last one. A
     * file that changed on disk meanwhile is left alone, see [changedOnDisk].
     */
    var autoSave: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (value) saveSoon() else unschedule()
        }

    /**
     * Whether the file was left unsaved because another program changed it since it was read:
     * [save] writes over that, [reload] takes it. The IDE's status bar offers both.
     */
    var changedOnDisk: Boolean by state(false)
        private set

    private var scheduled: Job? = null

    // What the file held when it was last read or written, `null` before it was read. A save's
    // number keeps an older one that comes late from undoing a newer one. Both belong to
    // whoever holds the lock.
    private val writing = Mutex()
    private var onDisk: FileMark? = null
    private var written = 0
    private var saves = 0

    // Text that was read with characters missing (a file that is not UTF-8) is not written back
    // unasked: every one of them would be lost in the file.
    private var damaged = false
    private var revealOnOpen: LspRange? = null
    private var offsetOnOpen = -1
    private var lengthOnOpen = 0
    private var historyOnOpen: String? = null
    private var bookmarksOnOpen: List<Bookmark>? = null
    private var bookmarkOnOpen: Bookmark? = null
    private var breakpointsOnOpen: List<Breakpoint>? = null

    private fun show(name: String, rope: Rope, from: String?, shown: Picture? = null) {
        val inFile = isFocused
        picture = shown
        // Nothing is typed into a text that nobody sees, or written over the picture.
        code.readOnly = shown != null
        if (shown != null) pictureView.show(shown, name)
        code.tokenizer = Tokenizer.forFile(name)
        code.filePath = from ?: name
        code.rope = rope
        code.documentKey = ++opened
        code.indentation = Indentation.of(rope) ?: code.tokenizer.indentation
        filePath = from
        fileName = name
        code.accessibilityName = name
        error = null
        changedOnDisk = false
        loading = false
        closeFind()
        connect(from)
        historyOnOpen?.let { code.document.restoreHistory(it) }
        historyOnOpen = null
        bookmarksOnOpen?.let { code.document.setBookmarks(it) }
        bookmarksOnOpen = null
        breakpointsOnOpen?.let { code.document.setBreakpoints(it) }
        breakpointsOnOpen = null
        revealOnOpen?.let { reveal(it) }
        revealOnOpen = null
        bookmarkOnOpen?.let { revealBookmark(it) }
        bookmarkOnOpen = null
        if (offsetOnOpen >= 0) revealOffset(offsetOnOpen, lengthOnOpen)
        offsetOnOpen = -1
        if (inFile) focus()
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

    /** The marked lines as they are now; those of [restoreBookmarks] while the file is not read, or cannot be. */
    fun bookmarks(): List<Bookmark> =
        bookmarksOnOpen ?: code.document.let { doc -> doc.bookmarks.map { bookmarkAt(doc.rope, it) } }

    /** Marks the lines of [marks] and no others, once the file is shown, see [Document.setBookmarks]. */
    fun restoreBookmarks(marks: List<Bookmark>) {
        if (loading || bookmarksOnOpen != null) {
            bookmarksOnOpen = marks
            return
        }
        code.document.setBookmarks(marks)
        code.refresh()
    }

    /** The lines a debugged program stops at, as [bookmarks] are the marked ones. */
    fun breakpoints(): List<Breakpoint> =
        breakpointsOnOpen ?: code.document.let { doc -> doc.breakpoints.map { Breakpoint(bookmarkAt(doc.rope, it), doc.breakpointConditions[it].orEmpty()) } }

    /** Has a debugged program stop at the lines of [all] and at no others, once the file is shown. */
    fun restoreBreakpoints(all: List<Breakpoint>) {
        if (loading || breakpointsOnOpen != null) {
            breakpointsOnOpen = all
            return
        }
        code.document.setBreakpoints(all)
        code.refresh()
    }

    /** Puts the caret on the line [mark] means and scrolls to it, once the file is shown: only then is it known where the line is now. */
    fun revealBookmark(mark: Bookmark) {
        if (loading) {
            bookmarkOnOpen = mark
            return
        }
        val rope = code.document.rope
        revealOffset(rope.lineStart(linesOf(listOf(mark), rope).single()))
    }

    /** Reads the file at [path] through the [ProjectFs] this view was made with, and shows it. */
    fun open(path: String) {
        val files = checkNotNull(fs) { "This EditorView was made without a ProjectFs" }
        loading = true
        launch {
            var name = path.substringAfterLast('/').substringAfterLast('\\')
            try {
                name = files.displayName(path)
                if (PictureFile.isPicture(name)) {
                    val shown = withContext(Dispatchers.Default) { Picture.read(files, path) }
                    if (shown != null) {
                        show(name, Rope.of(""), path, shown)
                        return@launch
                    }
                }
                // Building the rope of a large file takes milliseconds too: off the UI thread.
                val rope = withContext(Dispatchers.Default) {
                    val text = files.read(path)
                    writing.withLock { onDisk = FileMark.of(text) }
                    damaged = '\uFFFD' in text
                    Rope.of(text)
                }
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
        if (picture != null) {
            // Another ending may make it text.
            open(to)
            return
        }
        fileName = name
        if (filePath == null) return
        filePath = to
        code.filePath = to
        code.accessibilityName = name
        code.tokenizer = Tokenizer.forFile(name)
        connect(to)
        code.refresh()
        // What was to be saved under the old name is under the new one.
        saveSoon()
    }

    /** Lets nothing be written any more unasked, as for a file that was just deleted. */
    fun giveUp() {
        unschedule()
        following?.cancel()
    }

    /**
     * Writes the text back to the file it was opened from, as Ctrl+S does; text that was only
     * [show]n has nowhere to go and stays as it is.
     */
    fun save() = startSave(asked = true)

    /** Saves as [autoSave] does, but now, where there are changes: when the file is being left. */
    fun saveUnasked() {
        if (code.document.isModified) startSave(asked = false)
    }

    private fun startSave(asked: Boolean) {
        if (fs == null || filePath == null || picture != null) return
        // Counted before the coroutine starts, for who waits for [isSaving] right after this.
        writes++
        if (asked) saving++
        launch {
            try {
                write(asked)
            } finally {
                writes--
                if (asked) saving--
                code.refresh()
            }
        }
    }

    private suspend fun write(asked: Boolean) {
        val files = fs ?: return
        val target = filePath ?: return
        val document = code.document
        val rope = document.rope
        val number = ++saves
        unschedule()
        try {
            withContext(Dispatchers.Default) {
                val text = rope.toString()
                writing.withLock {
                    if (number < written) return@withLock
                    if (!asked) {
                        if (damaged) throw IllegalStateException("the file is not UTF-8, and characters would be lost. Ctrl+S saves it all the same")
                        // Reading it also fails where it was deleted: it does not come back unasked.
                        if (onDisk != FileMark.of(files.read(target))) throw ChangedOnDisk()
                    }
                    files.write(target, text)
                    onDisk = FileMark.of(text)
                    written = number
                }
            }
            // Only what was written counts as saved: typing while it was written stays modified.
            if (document.rope === rope) document.markSaved(composing = !asked)
            if (asked) damaged = false
            language?.saved()
            changedOnDisk = false
            error = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            changedOnDisk = failure is ChangedOnDisk
            error = "Not saved: " + (failure.message ?: failure::class.simpleName)
        }
    }

    private class ChangedOnDisk : Exception("the file changed on disk")

    /** Reads the file again and drops the changes made here; the caret stays on its line. */
    fun reload() {
        val path = filePath ?: return
        unschedule()
        val document = code.document
        val at = LspPosition(document.rope.lineOf(document.primary.head), 0)
        val marks = bookmarks()
        val stops = breakpoints()
        open(path)
        restoreBookmarks(marks)
        restoreBreakpoints(stops)
        reveal(LspRange(at, at))
    }

    private var following: Job? = null

    /**
     * Takes over what another program wrote to the file, as IntelliJ does: the caret, the folds
     * and the place it is scrolled to stay with their text, and undo brings the old text back.
     * Where there are changes here as well both stay as they are, and the user is asked
     * ([changedOnDisk]). A file that is gone stays open.
     */
    fun followDisk() {
        if (fs == null || filePath == null || loading) return
        following?.cancel()
        following = launch {
            if (picture != null) return@launch followPicture()
            // A word that is being composed is finished first; so is typing during the reading.
            while (!follow()) delay(FOLLOW_AGAIN)
        }
    }

    // What another program made of the picture takes its place. A file that is still being
    // written is looked at once more; one that is gone or damaged leaves what was there.
    private suspend fun followPicture() {
        val files = fs ?: return
        val path = filePath ?: return
        repeat(2) {
            val now = try {
                withContext(Dispatchers.Default) { Picture.read(files, path) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                null
            }
            if (filePath != path || loading) return
            if (now != null) {
                if (picture?.isSameAs(now) == false) {
                    picture = now
                    pictureView.show(now, fileName.orEmpty())
                }
                return
            }
            delay(FOLLOW_AGAIN)
        }
    }

    // Holding the lock all the while, so that no save writes over what was just read. False when
    // it has to be tried again.
    private suspend fun follow(): Boolean = writing.withLock {
        val files = fs ?: return@withLock true
        val path = filePath ?: return@withLock true
        val document = code.document
        val rope = document.rope
        val modified = document.isModified
        val found = withContext(Dispatchers.Default) {
            var text = readOrNull(files, path) ?: return@withContext null
            // As after every save of its own, of which the disk's watcher tells too.
            if (FileMark.of(text) == onDisk) return@withContext Found(FileMark.of(text), null, false)
            val here = rope.toString()
            // Many programs empty a file and then fill it: the first part of what was there is
            // more likely half a file than a change.
            if (text.length < here.length && here.startsWith(text)) {
                delay(FOLLOW_AGAIN)
                text = readOrNull(files, path) ?: return@withContext null
            }
            val mark = FileMark.of(text)
            // Typed and taken back, or typed there and here alike, is no change to ask about.
            val asks = modified && text != here && FileMark.of(here) != onDisk
            val edits = if (asks) null else lineEdits(here, text)
            Found(mark, edits, '\uFFFD' in text)
        } ?: return@withLock true
        if (filePath != path || loading) return@withLock true
        if (found.mark == onDisk) {
            // The other program took its change back.
            if (changedOnDisk) {
                changedOnDisk = false
                error = null
                saveSoon()
            }
            return@withLock true
        }
        if (document.rope !== rope || document.isComposing) return@withLock false
        if (found.edits == null) {
            unschedule()
            changedOnDisk = true
            error = "Not saved: " + ChangedOnDisk().message
            return@withLock true
        }
        code.takeOver(found.edits)
        onDisk = found.mark
        // A save that waits for the lock has the old text.
        written = ++saves
        damaged = found.damaged
        changedOnDisk = false
        error = null
        language?.saved()
        true
    }

    private suspend fun readOrNull(files: ProjectFs, path: String): String? = try {
        files.read(path)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        null
    }

    private class Found(val mark: FileMark, val edits: List<Edit>?, val damaged: Boolean)

    // Each change puts the save off again, so that it comes when the typing pauses.
    private fun saveSoon() {
        unschedule()
        if (!autoSave || fs == null || filePath == null || !code.document.isModified) return
        scheduled = launch {
            delay(AUTO_SAVE_DELAY)
            scheduled = null
            saveUnasked()
        }
    }

    private fun unschedule() {
        scheduled?.cancel()
        scheduled = null
    }

    init {
        code.onTextChanged = { saveSoon() }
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
        if (picture != null) return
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
            } else if (picture != null) {
                child(pictureView)
            } else {
                if (code.inConflict) {
                    conflictBar(this)
                    if (code.showsBefore) beforeConflict(this)
                }
                child(code)
                // On a phone, over the soft keyboard: the keys it lacks for code (EM1).
                if (code.wantsExtraKeys) extraKeys(code)
            }
        }
        return root
    }

    // How many places both sides of a merge changed, and what is to stay of the one at the caret.
    private fun conflictBar(box: Div) {
        val palette = theme.palette
        val colors = CodeColors.forTheme(theme)
        val all = code.conflicts()
        val here = code.conflictAtCaret()
        val phone = windowSizeClass() == SizeClass.Compact
        val high = if (phone) 44.px else 24.px
        box.div {
            id("conflicts")
            row(); itemsCenter(); gap(if (phone) 2.px else 6.px); h(if (phone) 48.px else 32.px); pl(12.px); pr(6.px); shrink0()
            bg(palette.surface); borderB(1.px); borderColor(palette.border); textSize(12.px)
            fun act(key: String, name: String, says: String, enabled: Boolean = true, on: Boolean = false, press: () -> Unit) = button(name, ButtonVariant.Ghost) {
                id(key); h(high); shrink0(); enabled(enabled); label(says); tooltip(says); keepFocus()
                if (phone) px(8.px)
                if (on) bg(palette.selection)
                onClick { press() }
            }
            val done = onSolved
            text(
                when {
                    all.isEmpty() -> "No conflict left in this file"
                    here != null -> if (phone) "${all.indexOf(here) + 1} of ${all.size}" else "Conflict ${all.indexOf(here) + 1} of ${all.size}"
                    else -> if (all.size == 1) "1 conflict" else "${all.size} conflicts"
                },
            ) { medium(); maxLines(1); ellipsis(); flex1(); minW(0.px); if (all.isNotEmpty()) textColor(colors.warning) }
            if (all.isEmpty()) {
                if (done != null) act("commitMerge", if (code.inRebase) "Continue rebase…" else "Commit merge…", if (code.inRebase) "Show what the commit has now" else "Show what the merge commits") { done() }
                return@div
            }
            if (all.any { code.beforeConflict(it) != null }) act("beforeConflict", "Before", if (code.showsBefore) "Hide what stood here before" else "Show what stood here before both changed it", on = code.showsBefore) { code.showsBefore = !code.showsBefore }
            act("previousConflict", "↑", "Previous conflict") { code.goToConflict(forward = false) }
            act("nextConflict", "↓", "Next conflict") { code.goToConflict() }
            // The colour of each side's lines in the text.
            fun side(key: String, name: String, says: String, color: Color?, side: ConflictSide) {
                if (color != null) div { size(8.px); shrink0(); rounded(2.px); bg(color) }
                act(key, if (phone) name else "Keep ${name.lowercase()}", says, enabled = here != null) { code.resolveConflict(side) }
            }
            side("keepMine", "Mine", (if (code.inRebase) "Keep the lines of your commit" else "Keep the lines of this branch") + here?.mine?.takeIf { it != "HEAD" && it != "Updated upstream" }?.let { ", $it" }.orEmpty(), colors.changed, ConflictSide.Mine)
            side("keepTheirs", "Theirs", (if (code.inRebase) "Keep the lines of what is below your commit" else "Keep the lines that come in") + here?.theirs?.takeIf { it.isNotEmpty() && it != "HEAD" }?.let { " from $it" }.orEmpty(), colors.added, ConflictSide.Theirs)
            side("keepBoth", "Both", if (code.inRebase) "Keep both, theirs first" else "Keep both, mine first", null, ConflictSide.Both)
        }
    }

    // What stood in the place of the conflict at the caret, before both sides changed it.
    private fun beforeConflict(box: Div) {
        val palette = theme.palette
        val all = code.conflicts()
        if (all.none { code.beforeConflict(it) != null }) return
        val before = code.conflictAtCaret()?.let { code.beforeConflict(it) }
        box.div {
            id("before"); label("Before both changed it")
            col(); shrink0(); py(4.px); bg(palette.surface); borderB(1.px); borderColor(palette.border)
            val said = when {
                code.conflictAtCaret() == null -> "Go to a conflict to see what stood there before"
                before == null -> "Nobody knows what stood here before"
                before.isEmpty -> "Nothing stood here before"
                else -> null
            }
            if (said != null) text(said) { px(12.px); textSize(12.px); textColor(palette.textMuted) }
            else beforeLines(this, before!!)
        }
    }

    private fun beforeLines(box: Div, before: BeforeConflict) {
        val colors = CodeColors.forTheme(theme)
        val size = code.fontSize
        val tab = code.tabSize
        val lineHeight = size * 1.5f
        val count = before.to - before.from
        val lines = beforeCode?.takeIf { it.rope === before.text } ?: Highlighter(before.text, Tokenizer.forFile(fileName.orEmpty())).also { beforeCode = it }
        val scratch = StringBuilder()
        box.uniformList(count, lineHeight.px, block = {
            id("beforeLines"); keepFocus(); overflowXScroll(); h((lineHeight * minOf(count, BEFORE_LINES)).px)
            fontFamily("monospace"); textSize(size.px); textColor(colors.text)
        }) { index ->
            row(); itemsCenter(); h(lineHeight.px); minW(100.percent); px(12.px)
            addPieces(this, lines.tokens(before.from + index, beforeTokens), beforeTokens, colors, tab, scratch)
        }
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

// How many lines of what stood in a conflict's place are to be seen at once.
private const val BEFORE_LINES = 6

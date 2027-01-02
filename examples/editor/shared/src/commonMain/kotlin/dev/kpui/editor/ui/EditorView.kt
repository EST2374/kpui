package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.BeforeConflict
import dev.kpui.editor.model.Bookmark
import dev.kpui.editor.model.ConflictSide
import dev.kpui.editor.model.Document
import dev.kpui.editor.model.Edit
import dev.kpui.editor.model.EditorConfig
import dev.kpui.editor.model.FileAhead
import dev.kpui.editor.model.FileMark
import dev.kpui.editor.model.FileStyle
import dev.kpui.editor.model.Highlighter
import dev.kpui.editor.model.Indentation
import dev.kpui.editor.model.PageSide
import dev.kpui.editor.model.ReadAhead
import dev.kpui.editor.model.TableText
import dev.kpui.editor.model.PathText
import dev.kpui.editor.model.PictureFile
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.Rope
import dev.kpui.editor.model.Search
import dev.kpui.editor.model.SearchQuery
import dev.kpui.editor.model.StateEnd
import dev.kpui.editor.model.TextPage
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
import dev.kpui.editor.model.lsp.InlayHints
import dev.kpui.editor.model.lsp.LspRange
import dev.kpui.editor.model.lsp.SemanticTokens
import dev.kpui.editor.model.lsp.Severity
import dev.kpui.editor.model.lsp.offsetsOf
import dev.kpui.editor.pdf.Pdfs
import dev.kpui.editor.svg.DrawableReader
import dev.kpui.editor.svg.VectorPicture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** How long after the last change a file saves itself ([EditorView.autoSave]), in milliseconds. */
const val AUTO_SAVE_DELAY = 1000L

// How long to wait before the disk is read once more, where it could not be followed yet.
private const val FOLLOW_AGAIN = 200L

// How long after a key the page beside the text follows, and how wide text and page are at least to be shown together.
private const val PAGE_DELAY = 120L
private const val ROOM_FOR_BOTH = 640f

// How many characters of a text are read as a table.
private const val TABLE_MOST = 48_000_000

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

    /** Why the last save wrote nothing, or `null`: another [error] is about reading the file. */
    internal val notSaved: String? get() = error?.takeIf { it.startsWith("Not saved") }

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
            isNoText -> ""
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

    /** The code view, with the text and how it is coloured; without text while [isNoText]. */
    val code = CodeView()

    /** The picture that shows instead of code, for a file that is one. */
    internal var picture: Picture? by state(null)
        private set

    private val pictureView: PictureView by lazy {
        PictureView().also { it.onFocus = { code.onFocus?.invoke() } }
    }

    /** What draws PDF files; `null` where nothing does. Set before the file is opened. */
    var pdfs: Pdfs? = null

    /**
     * Whether the soft keyboard in use has Esc, Tab, Ctrl, the arrows and the brackets itself, as
     * kpui's has over a field of code: the row under the code leaves them out while it is up.
     */
    var keyboardHasCodeKeys: () -> Boolean = { false }

    /** The PDF file whose pages show instead of code. */
    internal var pdf: PdfFile? by state(null)
        private set

    private val pdfView: PdfView by lazy {
        PdfView().also { it.onFocus = { code.onFocus?.invoke() } }
    }

    /** Lets go of the PDF file, which the view must not show any more after this. */
    internal fun letGo() {
        if (pdf != null) pdfView.letGo()
    }

    /** Whether the file is shown as it is, a [picture] or a [pdf], and has no text to be changed or searched. */
    internal val isNoText: Boolean get() = picture != null || pdf != null

    /** The file as a page, for one that can be read as such (Markdown, AsciiDoc); `null` for all others. */
    internal var page: TextPageView? by state(null)
        private set

    /** The picture that the text of an SVG file describes; `null` for all others. */
    internal var drawing: PictureView? by state(null)
        private set

    /** The values of a CSV or TSV file as a table; `null` for all others. */
    internal var grid: TableView? by state(null)
        private set

    // What stands beside the text.
    private val beside: View? get() = page ?: drawing ?: grid

    /** What is to show of a file with a [page] or a [drawing]; where there is no room for both it is the text. */
    var pageSide: PageSide by state(PageSide.Both)

    /** Called when one of the buttons over the file changed [pageSide], for whoever keeps it. */
    internal var onPageSide: ((PageSide) -> Unit)? = null

    /** Opens a file that a link on the page leads to; `null` leaves such links text. */
    internal var onOpenLink: ((path: String, anchor: String?) -> Unit)? by state(null)

    /** What opens an address of the web that the page links to, asked for when the page is shown. */
    internal var browser: () -> ((url: String) -> Unit)? = { null }

    // Whether the text was asked for in this file alone, as searching in it does, and how wide the view is.
    private var textAsked by state(false)
    private var width by state(0f)
    private var reading: Job? = null
    private var anchorOnOpen: String? = null

    /** What shows of the file now. */
    internal val side: PageSide
        get() = when {
            beside == null || textAsked && pageSide == PageSide.Page -> PageSide.Text
            pageSide == PageSide.Both && width in 1f..<ROOM_FOR_BOTH -> PageSide.Text
            else -> pageSide
        }

    private val front: FocusHandle
        get() = if (showsSides) sidesView.focus else if (picture != null) pictureView.focus else if (pdf != null) pdfView.focus else (page?.focus ?: drawing?.focus ?: grid?.focus)?.takeIf { pageSide == PageSide.Page && !textAsked } ?: code.focus

    /** Whether the keyboard is in what shows of the file. */
    val isFocused: Boolean get() = front.isFocused || page?.focus?.isFocused == true || drawing?.focus?.isFocused == true || grid?.focus?.isFocused == true

    /** Puts the keyboard into what shows of the file. */
    fun focus() {
        // The file may be read before a frame shows the code, which then never gets the focus.
        if (loading && front === code.focus) code.awaitsFocus = true
        front.focus()
    }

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

    // The sides of a merge beside each other, in the place of the text. A phone has no room for three.
    private val sidesView = ThreeSidesView(code) { fileName }
    private val showsSides: Boolean get() = code.showsSides && hasRoom && !isNoText && code.threeSides() != null
    private var hasRoom: Boolean = false

    /** Shows the text again where the sides of a merge showed. */
    internal fun leaveSides() {
        val had = sidesView.focus.isFocused
        code.showsSides = false
        sidesView.reset()
        if (had) code.focus.focus()
    }

    private fun toggleSides() {
        if (code.showsSides) return leaveSides()
        code.showsSides = true
        // Which one the buttons mean is to be seen from the start.
        if (code.conflictAtCaret() == null) code.goToConflict()
        sidesView.focus.focus()
    }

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

    /** How wide a tab is where the project's `.editorconfig` does not say it. */
    var tabSize: Int = 4
        set(value) {
            field = value
            follow(style)
        }

    // What the project's `.editorconfig` files say of the file, and how it was indented when it was read.
    private var style = FileStyle()
    private var foundIndentation: String? = null
    private var readingStyle: Job? = null

    /** Called after an `.editorconfig` was saved here, which may be about any file. */
    internal var onStyleSaved: (() -> Unit)? = null

    /** Called with the file's path after it was written, for what the project reads from its files. */
    internal var onSaved: ((path: String) -> Unit)? = null

    /**
     * Finds the file's language anew, after the languages that the user describes have changed:
     * another one may read it now, or the same in another way.
     */
    internal fun languagesChanged() {
        val name = fileName ?: return
        if (isNoText || loading) return
        val found = Tokenizer.forFile(name, code.document.rope.line(0))
        if (found !== code.tokenizer) {
            code.tokenizer = found
            follow(style)
        } else {
            // A text names languages between its fences.
            code.colourAnew()
        }
    }

    /** Reads again what the project's `.editorconfig` files say of this file. */
    internal fun readStyle() {
        val files = fs ?: return
        val path = filePath ?: return
        if (isNoText) return
        readingStyle?.cancel()
        readingStyle = launch {
            val read = withContext(Dispatchers.Default) { EditorConfig.styleOf(files, path) }
            if (filePath == path) follow(read)
        }
    }

    private fun follow(style: FileStyle) {
        this.style = style
        code.tabSize = style.tabSize ?: tabSize
        code.indentation = style.indentation(foundIndentation, code.tokenizer.indentation)
        code.document.firstLineBreak = style.lineBreak
    }

    private var opened = 0
    private var filePath: String? = null

    // How many saves are still writing: all of them, and those somebody asked for, which the
    // bar mentions. One that comes by itself every few words would only flicker there.
    private var writes = 0
    private var saving by state(0)

    /** Whether the file is still being written. */
    val isSaving: Boolean get() = writes > 0

    /** Whether the settings have long lines of this file go on below; [EditCommand.SoftWrap] changes it for the file until they do. */
    internal var wraps: Boolean = false
        set(value) {
            if (value == field) return
            field = value
            code.softWrap = value
        }

    /** Whether the names of parameters and types that a language server adds show in the code. */
    var hints: Boolean = false
        set(value) {
            field = value
            language?.wantsHints = value
        }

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
    // The mark is worked out when it is first asked for, which a large file that is only read never is.
    private var onDisk: Lazy<FileMark>? = null
    private var written = 0
    private var saves = 0

    // Text that was read with characters missing (a file that is not UTF-8) is not written back
    // unasked: every one of them would be lost in the file.
    private var damaged = false
    private var revealOnOpen: LspRange? = null
    private var selectOnOpen = false
    private var offsetOnOpen = -1
    private var lengthOnOpen = 0
    private var historyOnOpen: String? = null
    private var bookmarksOnOpen: List<Bookmark>? = null
    private var bookmarkOnOpen: Bookmark? = null
    private var breakpointsOnOpen: List<Breakpoint>? = null

    private fun show(name: String, rope: Rope, from: String?, shown: Picture? = null, pages: PdfFile? = null, style: FileStyle = FileStyle()) {
        val inFile = isFocused || code.awaitsFocus
        code.awaitsFocus = false
        picture = shown
        if (pages == null && pdf != null) pdfView.letGo()
        pdf = pages
        // Nothing is typed into a text that nobody sees, or written over the picture.
        code.readOnly = isNoText
        if (pages != null) pdfView.show(pages, name)
        if (shown != null) pictureView.show(shown, name)
        code.tokenizer = Tokenizer.forFile(name, rope.line(0))
        code.filePath = from ?: name
        code.rope = rope
        code.documentKey = ++opened
        foundIndentation = Indentation.of(rope)
        follow(style)
        filePath = from
        showPage(name, from, rope)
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
        revealOnOpen?.let { reveal(it, selectOnOpen) }
        revealOnOpen = null
        bookmarkOnOpen?.let { revealBookmark(it) }
        bookmarkOnOpen = null
        if (offsetOnOpen >= 0) revealOffset(offsetOnOpen, lengthOnOpen)
        offsetOnOpen = -1
        if (inFile) focus()
    }

    // Makes the page of the file, or takes away that of the last one.
    private fun showPage(name: String, from: String?, rope: Rope) {
        reading?.cancel()
        textAsked = false
        if (!isNoText && (VectorPicture.canRead(name) || VectorPicture.isDrawable(name, rope))) {
            val view = drawing ?: PictureView().also { made -> made.onFocus = { code.onFocus?.invoke() } }
            drawing = view
            readDrawing(view, name, rope, edited = false)
        } else {
            drawing = null
        }
        val table = if (isNoText || !TableText.canRead(name)) null else grid ?: TableView().also { made ->
            made.onFocus = { code.onFocus?.invoke() }
            made.onCell = { start, end -> selectValue(start, end) }
            made.onEnter = {
                // The text takes the table's place where there is room for one of them only.
                textAsked = true
                code.focus.focus()
            }
        }
        grid = table
        if (table != null) {
            table.name = name
            table.show(null)
            readTable(table, name, rope, edited = false)
        }
        if (isNoText || !TextPage.canRead(name)) {
            page = null
            // The table goes along with the text while its rows are those of the file.
            code.onScrolled = if (table == null) null else { line -> if (line == null) table.showEnd() else table.showOffset(code.document.rope.let { it.lineStart(line.coerceAtMost(it.lineCount - 1)) }) }
            anchorOnOpen = null
            return
        }
        val view = page ?: TextPageView(fs).also { made ->
            made.onFocus = { code.onFocus?.invoke() }
            made.onOpenFile = { path, anchor -> onOpenLink?.invoke(path, anchor) }
            made.onTick = { line -> tick(line) }
        }
        view.name = name
        view.path = from
        view.page = null
        page = view
        code.onScrolled = { line -> if (line == null) view.showEnd() else view.showLine(line) }
        readPage(view, name, rope, edited = false)
    }

    // Reads the text into the page off the UI thread; while typing goes on, not for every key.
    private fun readPage(view: TextPageView, name: String, rope: Rope, edited: Boolean) {
        reading?.cancel()
        reading = launch {
            if (edited) delay(PAGE_DELAY)
            val read = withContext(Dispatchers.Default) { TextPage.read(name, rope.toString()) }
            view.page = read
            // What is being typed stays in view on the page as well.
            if (edited && code.focus.isFocused) view.revealLine(code.document.rope.lineOf(code.document.primary.head).coerceAtMost(rope.lineCount - 1))
            anchorOnOpen?.let { view.showAnchor(it) }
            anchorOnOpen = null
        }
    }

    // The same for a table. Of a very long text only the start is read, up to the end of a line.
    private fun readTable(view: TableView, name: String, rope: Rope, edited: Boolean) {
        reading?.cancel()
        reading = launch {
            if (edited) delay(PAGE_DELAY)
            val whole = rope.length <= TABLE_MOST
            val read = withContext(Dispatchers.Default) {
                TableText.read(name, if (whole) rope.toString() else rope.substring(0, rope.lineStart(rope.lineOf(TABLE_MOST))), cut = !whole)
            }
            view.show(read)
        }
    }

    // A value that was chosen in the table is selected in the text, as long as the table is of this text.
    private fun selectValue(start: Int, end: Int) {
        val document = code.document
        if (end > document.rope.length) return
        document.select(start, end)
        code.refresh(reveal = true)
    }

    // The same for a picture. One that is broken while it is typed stays as it was.
    private fun readDrawing(view: PictureView, name: String, rope: Rope, edited: Boolean) {
        reading?.cancel()
        reading = launch {
            if (edited) delay(PAGE_DELAY)
            val tooLarge = rope.length > VectorPicture.MAX_BYTES
            val read = if (tooLarge) null else withContext(Dispatchers.Default) { picture(name, rope.toString()) }
            if (read != null) view.show(read, name)
            else if (!edited) view.showProblem(if (tooLarge) "The picture is too large to be shown" else "There is no picture in this file yet")
        }
    }

    private suspend fun picture(name: String, text: String): Picture? {
        if (VectorPicture.canRead(name)) return Picture.of(text)
        return Picture.ofDrawable(text, if ("@color/" in text) namedColors() else emptyMap())
    }

    // The colours that the resources around a drawable have names for: `res/values/colors.xml` for `res/drawable-night/a.xml`.
    private suspend fun namedColors(): Map<String, String> {
        val resources = PathText.parent(PathText.parent(filePath ?: return emptyMap()) ?: return emptyMap()) ?: return emptyMap()
        val said = try {
            fs?.read(PathText.child(PathText.child(resources, "values"), "colors.xml"))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (none: Exception) {
            null
        }
        return said?.let { DrawableReader.colors(it) }.orEmpty()
    }

    // Where the text is not to be seen, the page goes to what somebody jumped to.
    private fun followCaret() {
        if (side == PageSide.Page) page?.showLine(code.document.rope.lineOf(code.document.primary.head))
        if (side != PageSide.Text) grid?.chooseAt(code.document.primary.head)
    }

    /** Shows the heading that [anchor] names on the file's page, once it is read. */
    internal fun showAnchor(anchor: String) {
        val view = page
        if (loading || view?.page == null) anchorOnOpen = anchor else view.showAnchor(anchor)
    }

    // The box of a task on the page is the one in the text.
    private fun tick(line: Int) {
        val document = code.document
        val rope = document.rope
        if (code.readOnly || line >= rope.lineCount) return
        val start = rope.lineStart(line)
        val text = rope.substring(start, rope.lineEnd(line))
        val open = text.indexOf('[')
        if (open < 0 || text.getOrNull(open + 2) != ']') return
        val done = text[open + 1] != ' '
        document.replaceRanges(listOf(start + open + 1..start + open + 1), listOf(if (done) " " else "x"))
        code.refresh()
    }

    private fun choose(side: PageSide) {
        textAsked = false
        pageSide = side
        onPageSide?.invoke(side)
        focus()
    }

    // Connects the text to the language server for its kind, after the text is in place: the
    // server is sent the file as it is now.
    private fun connect(from: String?) {
        language?.detach()
        language = null
        code.language = null
        code.diagnostics = emptyList()
        code.semanticTokens = SemanticTokens.Empty
        code.inlayHints = InlayHints.Empty
        val service = languages ?: return
        val lsp = service.attach(from ?: return, code.document) ?: return
        language = lsp
        code.language = lsp
        code.diagnostics = lsp.diagnostics
        lsp.onDiagnostics = { code.diagnostics = it }
        code.semanticTokens = lsp.semanticTokens
        lsp.onSemanticTokens = { code.semanticTokens = it }
        lsp.onInlayHints = { code.inlayHints = it }
        lsp.wantsHints = hints
    }

    /** Stops telling the language server about this file, as closing its tab does. */
    fun disconnect() {
        language?.detach()
        language = null
        code.language = null
        code.semanticTokens = SemanticTokens.Empty
        code.inlayHints = InlayHints.Empty
    }

    /**
     * Puts the caret at the start of [range] and scrolls to it, or selects all of it where it
     * [selects]; a file still being read does it once it is shown.
     */
    fun reveal(range: LspRange, selects: Boolean = false) {
        if (loading) {
            revealOnOpen = range
            selectOnOpen = selects
            return
        }
        val place = code.document.rope.offsetsOf(range)
        if (selects) code.document.select(place.first, place.last + 1) else code.document.setCaret(place.first)
        code.refresh(reveal = true)
        followCaret()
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
        followCaret()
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
        code.readOnly = files.isReadOnly(path)
        // Read before it was asked for, as a program does with the files it starts with: shown
        // now, so that the window's first picture has the text.
        val ahead = files.ahead?.let { takeAhead(it, path) }
        if (ahead != null) {
            damaged = ahead.text.isDamaged
            show(ahead.name, ahead.text.rope, path, style = ahead.style)
            return
        }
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
                if (Pdfs.canRead(name)) {
                    val pages = withContext(Dispatchers.Default) { PdfFile.read(files, path, pdfs) }
                    if (pages != null) {
                        show(name, Rope.of(""), path, pages = pages)
                        return@launch
                    }
                }
                // Building the rope of a large file takes milliseconds too: off the UI thread.
                val (rope, style) = withContext(Dispatchers.Default) {
                    val style = async { EditorConfig.styleOf(files, path) }
                    val text = files.readRope(path)
                    writing.withLock { onDisk = lazy { FileMark.of(text.rope) } }
                    damaged = text.isDamaged
                    text.rope to style.await()
                }
                show(name, rope, path, style = style)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                fileName = name
                error = failure.message ?: failure::class.simpleName ?: "Could not read the file"
                loading = false
            }
        }
    }

    // What was read ahead of the file at [path], noted as what the disk has; nothing while a
    // save is under way, which notes that itself.
    private fun takeAhead(from: ReadAhead, path: String): FileAhead? {
        if (!writing.tryLock()) return null
        try {
            val ahead = from.take(path) ?: return null
            onDisk = lazy { FileMark.of(ahead.text.rope) }
            return ahead
        } finally {
            writing.unlock()
        }
    }

    /**
     * Follows the file to its new path [to] after it was renamed: the text with its unsaved
     * changes, the caret and the undo history stay, and the name decides anew how it is
     * coloured and which language server it goes to.
     */
    fun moved(to: String) {
        val name = PathText.name(to)
        if (isNoText) {
            // Another ending may make it text.
            open(to)
            return
        }
        fileName = name
        if (filePath == null) return
        filePath = to
        code.filePath = to
        code.accessibilityName = name
        code.tokenizer = Tokenizer.forFile(name, code.document.rope.line(0))
        showPage(name, to, code.document.rope)
        connect(to)
        readStyle()
        code.refresh()
        // What was to be saved under the old name is under the new one.
        saveSoon()
    }

    /** Lets nothing be written any more unasked, as for a file that was just deleted. */
    fun giveUp() {
        unschedule()
        following?.cancel()
        letGo()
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
        if (fs == null || filePath == null || isNoText) return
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
        tidy(document, asked)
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
                        if (onDisk?.value != FileMark.of(files.read(target))) throw ChangedOnDisk()
                    }
                    // What another program wrote is asked for only where that is known.
                    if (asked && changedOnDisk) files.history?.keep(target, StateEnd.Replaced, next = text) { files.readIfText(target) }
                    files.write(target, text)
                    onDisk = lazyOf(FileMark.of(text))
                    written = number
                }
            }
            // Only what was written counts as saved: typing while it was written stays modified.
            if (document.rope === rope) document.markSaved(composing = !asked)
            if (asked) damaged = false
            language?.saved()
            changedOnDisk = false
            error = null
            if (fileName == EditorConfig.NAME) onStyleSaved?.invoke()
            onSaved?.invoke(target)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            changedOnDisk = failure is ChangedOnDisk
            error = "Not saved: " + (failure.message ?: failure::class.simpleName)
        }
    }

    /** Where in the text somebody types who has it open in another place ([PlacesEditor]). */
    internal var caretsElsewhere: () -> List<Int> = { emptyList() }

    // What the project wants of every file that is saved. A save that nobody asked for comes while
    // somebody types: the lines with a caret keep the spaces in front of what is typed next.
    private suspend fun tidy(document: Document, asked: Boolean) {
        val style = style
        if (!style.tidies || document.isComposing) return
        val rope = document.rope
        val spared = if (asked) emptySet() else {
            document.selections.mapTo(HashSet()) { rope.lineOf(it.head) }.also { lines -> caretsElsewhere().mapTo(lines) { rope.lineOf(minOf(it, rope.length)) } }
        }
        val edits = withContext(Dispatchers.Default) { style.tidy(rope, spared) }
        if (edits.isEmpty() || document.rope !== rope || document !== code.document) return
        document.tidy(edits)
        code.refresh()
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
            if (picture != null) return@launch follow({ Picture.read(it, filePath.orEmpty()) }) { now ->
                if (picture?.isSameAs(now) == false) {
                    picture = now
                    pictureView.show(now, fileName.orEmpty())
                }
            }
            if (pdf != null) return@launch follow({ PdfFile.read(it, filePath.orEmpty(), pdfs) }) { now ->
                if (pdf?.isSameAs(now) == false) {
                    pdf = now
                    pdfView.show(now, fileName.orEmpty())
                } else {
                    now.document.close()
                }
            }
            // A word that is being composed is finished first; so is typing during the reading.
            while (!follow()) delay(FOLLOW_AGAIN)
        }
    }

    // What another program made of a picture or a PDF takes its place. A file that is still being
    // written is looked at once more; one that is gone or damaged leaves what was there.
    private suspend fun <T : Any> follow(read: suspend (ProjectFs) -> T?, take: (T) -> Unit) {
        val files = fs ?: return
        val path = filePath ?: return
        repeat(2) {
            val now = try {
                withContext(Dispatchers.Default) { read(files) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                null
            }
            if (filePath != path || loading) return
            if (now != null) return take(now)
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
            if (FileMark.of(text) == onDisk?.value) return@withContext Found(FileMark.of(text), null, false)
            val here = rope.toString()
            // Many programs empty a file and then fill it: the first part of what was there is
            // more likely half a file than a change.
            if (text.length < here.length && here.startsWith(text)) {
                delay(FOLLOW_AGAIN)
                text = readOrNull(files, path) ?: return@withContext null
            }
            val mark = FileMark.of(text)
            // Typed and taken back, or typed there and here alike, is no change to ask about.
            val asks = modified && text != here && FileMark.of(here) != onDisk?.value
            val edits = if (asks) null else lineEdits(here, text)
            Found(mark, edits, '\uFFFD' in text)
        } ?: return@withLock true
        if (filePath != path || loading) return@withLock true
        if (found.mark == onDisk?.value) {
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
        files.history?.keep(path, StateEnd.Replaced) { rope.toString() }
        onDisk = lazyOf(found.mark)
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
        code.onTextChanged = {
            saveSoon()
            page?.let { readPage(it, fileName.orEmpty(), code.document.rope, edited = true) }
            drawing?.let { readDrawing(it, fileName.orEmpty(), code.document.rope, edited = true) }
            grid?.let { readTable(it, fileName.orEmpty(), code.document.rope, edited = true) }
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
        // What is found is marked in the text.
        if (beside != null) textAsked = true
        if (pdf != null) return pdfView.openFind()
        if (isNoText) return
        val selection = code.document.primary
        if (!selection.isEmpty) {
            val selected = code.document.textOf(selection)
            if ('\n' !in selected) findText = selected
        }
        // Opening the bar gives its field the focus; asked for again, from the code or from the field, it is given anew.
        if (findOpen) findField.focusAnew()
        findOpen = true
        replaceOpen = replace && !code.readOnly
        updateSearch(jump = false)
    }

    /** Closes the find bar; its matches are no longer marked. */
    fun closeFind() {
        findOpen = false
        code.search = null
    }

    private val findField = FocusHandle()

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
                notSaved?.let { text(it) { color(palette.danger) } }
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
            if (problem != null && notSaved == null) {
                div { p(16.px); text(problem) { color(palette.danger) } }
            } else if (name == null && !busy && pick != null) {
                div {
                    col(); flex1(); center(); gap(12.px)
                    text("No file open") { color(palette.textMuted) }
                    button("Open a file", ButtonVariant.Primary) { onClick { pick() } }
                }
            } else if (picture != null) {
                child(pictureView)
            } else if (pdf != null) {
                pdfView.onOpenUrl = browser()
                child(pdfView)
            } else {
                if (code.inConflict) {
                    conflictBar(this)
                    if (code.showsBefore && !showsSides) beforeConflict(this)
                }
                val asPage = beside
                if (showsSides) child(sidesView) else if (asPage == null) child(code) else sides(this, asPage)
                // On a phone, over the soft keyboard: the keys it lacks for code (EM1).
                // While a keyboard is up that has some of them, without those.
                if (code.wantsExtraKeys) extraKeys(code, besidesKeyboard = SystemAppearance.keyboardHeight > 0f && keyboardHasCodeKeys())
            }
        }
        return root
    }

    // The text, the page or both, under the buttons that choose. The boxes have names, so that
    // the text keeps its place when the page beside it goes.
    private fun sides(box: Div, view: View) {
        val palette = theme.palette
        val phone = windowSizeClass() == SizeClass.Compact
        val now = side
        if (view is TextPageView) {
            view.onOpenUrl = browser()
            view.fontSize = code.fontSize + 2f
        }
        if (view is TableView) view.fontSize = code.fontSize
        box.div {
            id("pageBar")
            // On the left, since the find bar opens over the right.
            row(); itemsCenter(); gap(2.px); h(if (phone) 48.px else 28.px); px(6.px); shrink0()
            bg(palette.surface); borderB(1.px); borderColor(palette.border); textSize(12.px)
            for (each in PageSide.entries) {
                // On a phone there is no room for both.
                if (phone && each == PageSide.Both) continue
                button(if (each != PageSide.Page || view is TextPageView) each.name else if (view is TableView) "Table" else "Picture", ButtonVariant.Ghost) {
                    id("side:${each.name}"); h(if (phone) 44.px else 22.px); px(if (phone) 14.px else 8.px); shrink0(); keepFocus()
                    if (each == now) bg(palette.selection)
                    onClick { choose(each) }
                }
            }
        }
        box.div {
            id("sides")
            row(); flex1(); minH(0.px)
            onSizeChange { width = it.width }
            if (now != PageSide.Page) div { id("textSide"); col(); flex1(); minW(0.px); child(code) }
            if (now == PageSide.Both) div { w(1.px); shrink0(); bg(palette.border) }
            if (now != PageSide.Text) div { id("pageSide"); col(); flex1(); minW(0.px); child(view) }
        }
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
            hasRoom = !phone
            fun sides() {
                if (!phone && code.threeSides() != null) act("threeSides", "Side by side", if (code.showsSides) "Show the text again" else "Show mine, the result and theirs beside each other", on = code.showsSides) { toggleSides() }
            }
            text(
                when {
                    all.isEmpty() -> "No conflict left in this file"
                    here != null -> if (phone) "${all.indexOf(here) + 1} of ${all.size}" else "Conflict ${all.indexOf(here) + 1} of ${all.size}"
                    else -> if (all.size == 1) "1 conflict" else "${all.size} conflicts"
                },
            ) { medium(); maxLines(1); ellipsis(); flex1(); minW(0.px); if (all.isNotEmpty()) textColor(colors.warning) }
            if (all.isEmpty()) {
                if (code.showsSides) sides()
                if (done != null) act("commitMerge", if (code.inRebase) "Continue rebase…" else "Commit…", if (code.inRebase) "Show what the commit has now" else "Show what goes into the commit") { done() }
                return@div
            }
            sides()
            if (!showsSides && all.any { code.beforeConflict(it) != null }) act("beforeConflict", "Before", if (code.showsBefore) "Hide what stood here before" else "Show what stood here before both changed it", on = code.showsBefore) { code.showsBefore = !code.showsBefore }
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
                    includeComposition(); trackFocus(findField); selectAllOnFocus(); id("find-text"); w(200.px); placeholder("Find")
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

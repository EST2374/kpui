package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.Appearance
import dev.kpui.editor.model.Bookmark
import dev.kpui.editor.model.Document
import dev.kpui.editor.model.EditorSettings
import dev.kpui.editor.model.FileBookmark
import dev.kpui.editor.model.CSharpCode
import dev.kpui.editor.model.ImportLine
import dev.kpui.editor.model.Imports
import dev.kpui.editor.model.JavaCode
import dev.kpui.editor.model.CsClass
import dev.kpui.editor.model.Excerpts
import dev.kpui.editor.model.FileIndex
import dev.kpui.editor.model.OutputPlace
import dev.kpui.editor.model.OutputPlaces
import dev.kpui.editor.model.FileNames
import dev.kpui.editor.model.ImportLanguage
import dev.kpui.editor.model.ImportSymbol
import dev.kpui.editor.model.ImportSymbols
import dev.kpui.editor.model.ProjectImports
import dev.kpui.editor.model.FileMatch
import dev.kpui.editor.model.FileSearch
import dev.kpui.editor.model.Git
import dev.kpui.editor.model.GitChange
import dev.kpui.editor.model.GitCommit
import dev.kpui.editor.model.GitExchange
import dev.kpui.editor.model.GitStatus
import dev.kpui.editor.model.LineAuthors
import dev.kpui.editor.model.IdeSession
import dev.kpui.editor.model.NavigationHistory
import dev.kpui.editor.model.OpenFiles
import dev.kpui.editor.model.Outline
import dev.kpui.editor.model.OutlineSymbol
import dev.kpui.editor.model.debug.AndroidApp
import dev.kpui.editor.model.debug.AndroidApps
import dev.kpui.editor.model.debug.Breakpoint
import dev.kpui.editor.model.debug.ExpressionProblem
import dev.kpui.editor.model.debug.Expressions
import dev.kpui.editor.model.parseLineColumn
import dev.kpui.editor.model.PathText
import dev.kpui.editor.model.PictureFile
import dev.kpui.editor.model.Place
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.ProjectHit
import dev.kpui.editor.model.ProjectSearch
import dev.kpui.editor.model.ProjectSearchResult
import dev.kpui.editor.model.ProjectSymbol
import dev.kpui.editor.model.ProjectSymbols
import dev.kpui.editor.model.ProjectTree
import dev.kpui.editor.model.PythonTokenizer
import dev.kpui.editor.model.QuickDoc
import dev.kpui.editor.model.RecentFiles
import dev.kpui.editor.model.Rope
import dev.kpui.editor.model.RunCommands
import dev.kpui.editor.model.RunPlace
import dev.kpui.editor.model.debug.Breakpoints
import dev.kpui.editor.model.debug.ByteLinks
import dev.kpui.editor.model.debug.DebugCommands
import dev.kpui.editor.model.debug.DebugFile
import dev.kpui.editor.model.debug.DebugFrame
import dev.kpui.editor.model.debug.DebugState
import dev.kpui.editor.model.debug.DebugStep
import dev.kpui.editor.model.debug.DebugValue
import dev.kpui.editor.model.debug.InlineValues
import dev.kpui.editor.model.linesOf
import dev.kpui.editor.model.RunPlaces
import dev.kpui.editor.model.RunTarget
import dev.kpui.editor.model.TestResult
import dev.kpui.editor.model.TestState
import dev.kpui.editor.model.Highlighter
import dev.kpui.editor.model.CodeFile
import dev.kpui.editor.model.MovedCode
import dev.kpui.editor.model.PlainTokenizer
import dev.kpui.editor.model.RenameLocal
import dev.kpui.editor.model.Tokenizer
import dev.kpui.editor.model.WebAddresses
import dev.kpui.editor.model.SavingFrames
import dev.kpui.editor.model.Search
import dev.kpui.editor.model.SearchQuery
import dev.kpui.editor.model.Shells
import dev.kpui.editor.model.StateEnd
import dev.kpui.editor.model.SymbolKind
import dev.kpui.editor.model.SymbolMatch
import dev.kpui.editor.model.TextChange
import dev.kpui.editor.model.lineEdits
import dev.kpui.editor.model.readAtOnce
import dev.kpui.editor.model.language.DescribedTokenizer
import dev.kpui.editor.model.language.LanguageDescription
import dev.kpui.editor.model.language.LanguageFile
import dev.kpui.editor.model.language.Languages
import dev.kpui.editor.model.language.OwnLanguages
import dev.kpui.editor.model.lsp.Call
import dev.kpui.editor.model.lsp.HierarchyItem
import dev.kpui.editor.model.lsp.HierarchySide
import dev.kpui.editor.model.lsp.HierarchyTree
import dev.kpui.editor.model.lsp.Diagnostic
import dev.kpui.editor.model.lsp.LanguageServerSpec
import dev.kpui.editor.model.lsp.LanguageService
import dev.kpui.editor.model.lsp.LspDocument
import dev.kpui.editor.model.lsp.LspException
import dev.kpui.editor.model.lsp.LspLocation
import dev.kpui.editor.model.lsp.LspPosition
import dev.kpui.editor.model.lsp.LspRange
import dev.kpui.editor.model.lsp.ProjectTypes
import dev.kpui.editor.model.lsp.ServerState
import dev.kpui.editor.model.lsp.Severity
import dev.kpui.editor.model.lsp.TextEdit
import dev.kpui.editor.model.lsp.WorkspaceEdit
import dev.kpui.editor.model.lsp.applyEdits
import dev.kpui.editor.model.lsp.positionOf
import dev.kpui.editor.model.lsp.rangesOf
import dev.kpui.editor.pdf.Pdfs
import dev.kpui.editor.svg.VectorPicture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.max
import kotlin.time.TimeSource

/** The tabs of Search Everywhere ([IdeView.openSearchEverywhere]), in their order. */
enum class SearchTab(val title: String) {
    All("All"), Classes("Classes"), Files("Files"), Symbols("Symbols"), Actions("Actions")
}

/** A line of Search Everywhere: a file, a declaration or a command. */
sealed class EverywhereHit {
    /** A file of the project by its name; [recent] for one opened lately, listed before anything is typed. */
    class File(val match: FileMatch, val recent: Boolean = false) : EverywhereHit()

    /** A declaration; [classLike] when it is listed as a class and not as a symbol. */
    class Symbol(val match: SymbolMatch, val classLike: Boolean) : EverywhereHit()

    /** A command that can run now, with the [keys] it has and where the query's letters are in its label. */
    class Command(val action: Action, val score: Int, val positions: IntArray, val keys: String?) : EverywhereHit()
}

/**
 * A project opened lately, as a menu lists it: its folder's [path], the folder's [name], and
 * [place], the path as it is shown (with `~` for the home folder).
 */
class RecentProject(val path: String, val name: String, val place: String)

/**
 * The IDE shell of stage E2: a stripe of tool windows on the left, the project's files in a
 * tree, the open files in tabs, each in an [EditorView] of its own (its text, carets and undo
 * history stay while its tab is open), one or two editor groups side by side, and a status
 * bar. Go-to-file finds a file of the project by a fuzzy match of its name, the command palette
 * every command with its key, and the settings set the look, the font size and the tab size.
 * Folders the tree listed are watched: a file added or removed shows without asking. So are
 * those of the open files: what another program writes to one shows in its tab.
 *
 * Commands are [Action]s bound in [IdeKeys]: Ctrl+Shift+N go to file, Ctrl+Shift+A the command
 * palette, Ctrl+W close a tab, Ctrl+Tab the next one, Alt+1 the project tree, Ctrl+\ split
 * right, Ctrl+= and Ctrl+- the font size, Ctrl+Alt+S the settings. A tab with changes is saved
 * when it is closed, as IntelliJ saves without asking.
 *
 * Stage E3: [servers] are the language servers to start for the project's files, each when the
 * first file of its kind opens. Their problems are marked in the code and counted in the status
 * bar, hover shows what they say, and Ctrl+B or Ctrl+click opens a declaration in its file.
 * Under the editors a tool window lists the problems of the whole project (Alt+6) or the usages
 * Alt+F7 found; Shift+F6 renames in every file the server names, open or not.
 *
 * In a Git repository the lines and names that differ from the last commit are marked, and
 * Ctrl+K shows a [CommitTool] in the place of the tree.
 */
class IdeView(private val fs: ProjectFs, val root: String, servers: List<LanguageServerSpec> = emptyList()) : View() {
    /** The project's folders and the rows the tree shows. */
    val tree = ProjectTree(fs, root)

    /** Every file of the project, for go-to-file; listed when that first opens. */
    val index = FileIndex(fs, root)

    // The types of the project by what its files say, for where no language server knows them.
    private val projectTypes = ProjectTypes({ languages.uriOf(it) }) {
        if (indexStale || index.files.isEmpty()) {
            indexStale = false
            index.scan()
            indexed++
        }
        // The texts of the open files as they are now, taken on the UI thread.
        val open = HashMap<String, Rope>()
        for ((path, editor) in editors) if (!editor.loading && editor.path == path) open[path] = editor.code.document.rope
        ProjectTypes.Sources(nearFiles()) { path -> open[path] ?: Rope.of(fs.read(path)) }
    }

    /** The editor groups, left to right, each with its tabs; one or two. */
    val groups: List<OpenFiles> get() = groupList

    /** The group whose tab is in front: where a file opens, what the status bar shows. */
    var activeGroup: Int by state(0)
        private set

    /** The files open in tabs of the active group. */
    val files: OpenFiles get() = groupList[activeGroup.coerceIn(0, groupList.lastIndex)]

    /** How wide the project tree is, in logical pixels; the divider changes it. */
    var sidebarWidth: Float by state(260f)

    /** How wide the left editor group is when the editor is split. */
    var splitWidth: Float by state(480f)

    /** Whether the project tree shows. */
    var projectToolOpen: Boolean by state(true)

    /** The settings every editor follows; change them with [changeSettings]. */
    var settings: EditorSettings by state(EditorSettings())
        private set

    /** Called with the settings after each change of them, by the user or [changeSettings]: whoever keeps them for the next start. */
    var onSettingsChange: ((EditorSettings) -> Unit)? = null

    /** The path selected in the tree, or `null`. */
    var selected: String?
        get() = choice.front
        private set(value) = choice.only(value)

    /** Everything selected in the tree, from the top: [selected], and what Ctrl or Shift chose with it. */
    val selection: List<String> get() = choice.paths

    private val choice = TreeChoice { rows.map { it.entry.path } }
    private val treeScroll = ScrollHandle()

    /**
     * What changed in the project since the last commit: it colours the names in the tree and
     * the tabs, and names the branch in the status bar. `null` outside a Git repository.
     */
    var gitStatus: GitStatus? by state(null)
        private set

    /** What is to be committed, from the first time it is asked for (Ctrl+K). */
    var commits: CommitTool? by state(null)
        private set

    /** Whether it shows, in the place of the project's tree. */
    var commitOpen: Boolean by state(false)
        private set

    /** How wide it is. */
    var commitWidth: Float by state(340f)

    /** What went wrong listing the project, shown in place of the tree. */
    var problem: String? by state(null)
        private set

    /** Whether the go-to-file search is open. */
    var goToFileOpen: Boolean by state(false)
        private set

    /** Whether the search for a declaration of the project is open (Go to Class, Go to Symbol). */
    var goToSymbolOpen: Boolean by state(false)
        private set

    /** Whether that search lists classes only, as Go to Class does. */
    var symbolClassesOnly: Boolean by state(false)
        private set

    /** Whether the project's declarations are being read for that search. */
    var symbolsListing: Boolean by state(false)
        private set

    /** Whether the command palette is open. */
    var paletteOpen: Boolean by state(false)
        private set

    /** Whether Search Everywhere is open. */
    var everywhereOpen: Boolean by state(false)
        private set

    /** Which of its tabs shows. */
    var everywhereTab: SearchTab by state(SearchTab.All)
        private set

    /**
     * Whether the program opens Search Everywhere on a double Shift ([openSearchEverywhere] from
     * a [dev.kpui.editor.model.DoublePress]), so that the menus and hints name those keys.
     */
    var doubleShift: Boolean by state(false)

    /** Whether the declarations of the file in front are listed, to go to one (EM3). */
    var structureOpen: Boolean by state(false)
        private set

    /** Whether the settings dialog is open. */
    var settingsOpen: Boolean by state(false)

    /** Whether the dialog about the language server of the file in front shows: its state, why it stopped, and a button to start it again. */
    var serverOpen: Boolean by state(false)
        private set

    /** Whether the files opened lately are listed, to switch to one (Ctrl+E). */
    var recentOpen: Boolean by state(false)
        private set

    /** Whether the marked lines of the project are listed, to go to one (Shift+F11). */
    var bookmarksOpen: Boolean by state(false)
        private set

    /** Whether Go to Line (Ctrl+G) asks for a line. */
    var goToLineOpen: Boolean by state(false)
        private set

    /** Where Back and Forward go (Ctrl+Alt+Left and Right). */
    val history = NavigationHistory()

    /** The files opened lately, the latest first. */
    val recent = RecentFiles()

    /** Whether the project shows in its drawer, on a phone. */
    var drawerOpen: Boolean by state(false)
        private set

    /** Whether the sheet of open files shows, on a phone. */
    var switcherOpen: Boolean by state(false)
        private set

    /** The tool window under the editors, or `null` when none shows. */
    var bottomTool: BottomTool? by state(null)

    /** Starts the shells of the terminal under the editors; `null` leaves the terminal out. Set before the view shows. */
    var shells: Shells? by state(null)

    /**
     * Whether the settings offer how many pictures a second are drawn while the system saves
     * power ([EditorSettings.savingFrames]). Whoever shows this view in a window that follows
     * the system's power profile sets it; elsewhere the choice would change nothing.
     */
    var offersSavingFrames: Boolean by state(false)

    /** The project's terminals, from the first time one is asked for. */
    var terminals: TerminalTool? by state(null)
        private set

    /** Connects to the programs that are debugged; `null` leaves the debugger out. Set before the view shows, with [shells]. */
    var links: ByteLinks? by state(null)

    /** Draws the project's PDF files; `null` where nothing does. Set before the view shows. */
    var pdfs: Pdfs? = null

    /** Whether the soft keyboard in use has the keys for code itself, see [EditorView.keyboardHasCodeKeys]. */
    var keyboardHasCodeKeys: () -> Boolean = { false }

    /** The debugger's tool window, from the first program that was debugged on. */
    var debug: DebugTool? by state(null)
        private set

    /** How tall the tool window under the editors is; its divider changes it. */
    var bottomHeight: Float by state(220f)

    /** What Find usages found last, or `null`. */
    var usages: Usages? by state(null)

    // On a phone, the list that the file in front was opened from: Back returns to it, where it was scrolled to.
    private class ListBehind(val tool: BottomTool, val path: String, val scroll: Float)

    private var behind: ListBehind? by state(null)

    // Whether a finger opens the place just now. The code does not take the focus then: that would call the keyboard,
    // which covers half of what is to be read.
    private var byFinger = false

    private fun byFinger(event: ClickEvent, open: () -> Unit) {
        byFinger = onPhone && event.pointer == PointerKind.Touch
        try {
            open()
        } finally {
            byFinger = false
        }
    }

    private val placesScroll = ScrollHandle()

    /** What is around a function or a type, for the tool window under the editors, once it was asked for. */
    var hierarchy: HierarchyTree? by state(null)
        private set
    private var askHierarchy: (suspend (HierarchyItem, HierarchySide) -> List<Call>)? = null

    // Counts up when that tree was unfolded or folded, or an answer came.
    private var hierarchyChanged by state(0)
    private var hierarchyAsked by state(0)
        private set

    /** What Find in Files (Ctrl+Shift+F) looks for. */
    var findQuery: SearchQuery by state(SearchQuery(""))
        private set

    /** What Find in Files found for [findQuery], or `null` before it has looked. */
    var findResult: ProjectSearchResult? by state(null)
        private set

    /** Whether the Find tool window shows the matches with the lines around them, to be edited there, in place of their list. */
    var findEdits: Boolean by state(false)
        private set

    /** The matches of [findResult] as one text to edit, while [findEdits] is on; `null` until they are read. */
    internal var findPlaces: PlacesEditor? by state(null)
        private set

    /** Whether Find in Files is still looking. */
    var finding: Boolean by state(false)
        private set

    // Find in Files' field, which takes the focus each time the tool is asked for, also while
    // it shows already.
    private val findField = FocusHandle()

    // Its matches, which Down in the field goes into.
    private val findMatches = FocusHandle()
    private var findJob: Job? = null

    /** Whether the Find tool window replaces too (Ctrl+Shift+R). */
    var replacing: Boolean by state(false)
        private set

    /** What Replace in Files puts in place of each match. */
    var replaceWith: String by state("")

    // What the last Replace All did, shown until the next search.
    private var replaced: String? by state(null)

    private var problemsChanged by state(0)
    private var bottomSelected: Any? by state(null)
    private var foldedChanged by state(0)
    private val folded = HashSet<String>()

    // The model classes do not know about state: a change to them is followed by one of these.
    private var rows by state(emptyList<ProjectTree.Row>())
    private var tabsChanged by state(0)
    private var indexed by state(0)
    private var goToQuery by state("")
    private var symbolQuery by state("")
    private var symbolsListed by state(0)
    private var paletteQuery by state("")
    private var everywhereQuery by state("")
    private var structureQuery by state("")
    private var recentQuery by state("")
    private var bookmarkQuery by state("")
    private var lineQuery by state("")

    private val groupList = arrayListOf(OpenFiles())
    private val tabViews = arrayListOf(Tabs(0), Tabs(1))
    private val editors = HashMap<String, EditorView>()

    // The marked lines of the files that have no editor; an open file's go along with its text.
    private val closedBookmarks = HashMap<String, List<Bookmark>>()

    // As [closedBookmarks], where a debugged program stops.
    private val closedBreakpoints = HashMap<String, List<Breakpoint>>()
    private val status = StatusBar()

    // Whether the list of the project's files is older than a change on the disk. The list is
    // made again ahead of the next search ([listAhead]), so what else was read from the files
    // goes by [filesVersion], which counts the changes.
    private var indexStale = true
        set(value) {
            field = value
            if (value) filesVersion++
        }
    private var filesVersion = 0

    // The declarations of the project's files as they were last read, for Go to Class and Go
    // to Symbol; those of the open files are read from their editors when they are asked for.
    private var projectSymbols: List<ProjectSymbol> = emptyList()
    private var symbolsStale = true
    private var symbolJob: Job? = null
    private val liveSymbols = HashMap<String, Pair<Rope, List<ProjectSymbol>>>()

    // The language servers run in a scope of their own, made when the first one starts: by then
    // the window has installed the UI dispatcher (FEEDBACK.md 15).
    private var serverScope: CoroutineScope? = null
    private var serversChanged by state(0)

    /** The project's language servers. */
    val languages = LanguageService(root, servers, files = fs) {
        CoroutineScope(SupervisorJob() + Kpui.uiDispatcher).also { serverScope = it }
    }

    /**
     * The name the tree's header shows: the root folder's last part, then what the [ProjectFs]
     * calls it (a folder chosen on Android has a URI, whose last part is no name).
     */
    var rootName: String by state(root.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').ifEmpty { root })
        private set

    /**
     * Asks for another project, as the Android editor's folder picker and the desktop's
     * [Workbench] do; `null` hides the drawer's button and leaves [OpenFolder] out of the commands.
     */
    var onOpenFolder: (() -> Unit)? by state(null)

    /** Opens a web address in the browser, from the terminal's output or a dialog; `null` where there is none. */
    var onOpenUrl: ((url: String) -> Unit)? by state(null)

    /** Asks for a file from anywhere, to [open] it in a tab ([OpenFile]); `null` leaves the command out. */
    var onOpenFile: (() -> Unit)? by state(null)

    /** Asks for a project on another machine that `ssh` reaches ([OpenOverSsh]); `null` leaves the command out. */
    var onOpenSsh: (() -> Unit)? by state(null)

    /** The machine the project is on where that is another one, shown beside the project's name; `null` on this one. */
    var machine: String? by state(null)

    /** Closes this project ([CloseProject]); `null` leaves the command out. */
    var onCloseProject: (() -> Unit)? by state(null)

    /** Asks for a project on a computer (EM4), as the Android editor's form does; `null` hides the drawer's button. */
    var onConnect: (() -> Unit)? by state(null)

    /**
     * The projects opened lately without this one, the latest first: what the project's menu
     * and File | Open recent offer. The [Workbench] keeps it; elsewhere it stays empty.
     */
    var recentProjects: List<RecentProject> by state(emptyList())

    /** Opens one of [recentProjects] in place of this project; `null` leaves them out of the menus. */
    var onOpenRecent: ((String) -> Unit)? by state(null)

    /**
     * Takes the files and folders that are dragged out of a file manager and let go anywhere
     * over the IDE, by their paths, none in a browser; `null` takes nothing. The [Workbench] opens them.
     */
    var onDropFiles: ((List<String>) -> Unit)? by state(null)

    /**
     * Asked when the user closes the window: `true` keeps it open for now, and what was given
     * closes it later, once a question about unsaved files is answered. `null` lets every
     * window go at once. The [Workbench] answers.
     */
    var onCloseWindow: ((close: () -> Unit) -> Boolean)? by state(null)

    /**
     * Whether a menu bar runs along the top, as a desktop program has: File, Edit, View,
     * Navigate and Code with every command of the IDE and its keys. The [Workbench] turns it
     * on; a tablet's editor goes without.
     */
    var mainMenu: Boolean by state(false)

    // The menu of the bar that is open, by its title.
    private var openMenu: String? by state(null)

    // Which of the project's two buttons its menu hangs from: the name over the tree, or the
    // stripe's button while the tree is hidden.
    private var projectMenu: String? by state(null)

    init {
        IdeKeys.install()
        // Reported on the watcher's thread; the listing happens on the UI thread.
        tree.onFolderChange = { folder ->
            indexStale = true
            symbolsStale = true
            if (bottomTool == BottomTool.Todos) todos?.follow(folder)
            launch {
                listAhead()
                followGit()
                reloadFolder(folder)
                // Another branch may bring other descriptions, or none.
                if (PathText.name(folder) == OwnLanguages.LANGUAGES) readLanguages()
            }
        }
        languages.onChange = { serversChanged++ }
        languages.onProblems = { problemsChanged++ }
        languages.onApplyEdit = { edit ->
            val left = applyEdit(edit)
            if (left != null) "Could not change every file$left".let { text -> activeEditor?.code?.note(text) ?: note(text) }
            left == null
        }
    }

    private var loadStarted = false

    // Listed when the view is first rendered, on the window's UI dispatcher, not when it is made.
    private fun loadOnce() {
        if (loadStarted) return
        loadStarted = true
        listing(root) { tree.load() }
        followGit()
        readLanguages()
        listAhead()
        launch {
            try {
                rootName = fs.displayName(root).ifEmpty { rootName }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The folder's last part stays the name.
            }
        }
    }

    /**
     * Writes every open file that has changes because somebody asked for it, as [EditorView.save]
     * does: also over what another program wrote, and in UTF-8 where the file was in something else.
     * Where nobody asked, as when the editor goes to the background, it is [saveAllUnasked].
     */
    fun saveAll() {
        for (editor in editors.values) if (editor.isModified) editor.save()
    }

    /**
     * Saves the open files as they save themselves: one that changed on disk meanwhile stays
     * unsaved ([EditorView.changedOnDisk]).
     */
    fun saveAllUnasked() {
        for (editor in editors.values) editor.saveUnasked()
    }

    /**
     * Saves as [saveAllUnasked] does where the editor may not come back to its open files: a phone
     * calls this when it goes to the background, where the system may end it, and before another
     * folder takes the project's place. The text of a file that could not be written goes into the
     * local history, where the project has one, so that it is not lost with the editor.
     */
    fun saveBeforeLeaving() {
        saveAllUnasked()
        val history = fs.history ?: return
        for (editor in editors.values.filter { it.isModified }) launch {
            while (editor.isSaving) delay(FILES_WAIT_MILLIS)
            val path = editor.path
            if (path != null && editor.isModified) history.keep(path, StateEnd.Replaced) { editor.code.document.rope.toString() }
        }
    }

    /**
     * Takes over what other programs wrote to the open files ([EditorView.followDisk]). Where the
     * disk can be watched that happens by itself; a phone calls this when the editor comes back
     * to the front. Language servers whose connection was lost meanwhile are connected again.
     */
    fun followDisk() {
        for (editor in editors.values) editor.followDisk()
        followGit()
        languages.comeBack()
    }

    private var gitAsk: Job? = null
    private val askingGit = Mutex()
    private var gitWatch: AutoCloseable? = null
    private var gitTook = 0L

    /**
     * Asks Git again what changed, a moment later and once for all who ask until then. What is
     * written in the open folders and what Git itself does (a commit, another branch) comes
     * here on its own.
     */
    fun followGit() {
        val git = fs.git ?: return
        if (gitAsk != null) return
        gitAsk = launch {
            // In a large project, where Git reads for long, it is not kept busy by a build.
            delay(max(GIT_DELAY, gitTook * 4))
            askingGit.withLock {
                gitAsk = null
                val started = TimeSource.Monotonic.markNow()
                reachingGit { readGit(git) }
                gitTook = started.elapsedNow().inWholeMilliseconds
            }
        }
    }

    // A computer that cannot be reached for now says nothing about its project: what was known
    // stays until Git is asked again.
    private suspend fun reachingGit(ask: suspend () -> Unit) {
        try {
            ask()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
        }
    }

    private suspend fun readGit(git: Git) {
        val status = if (commitOpen) git.files(root) else git.status(root)
        if (commitOpen) commits?.refresh(status)
        if (status?.folder != gitStatus?.folder) {
            gitWatch?.close()
            // Its index and its HEAD are written by every commit, checkout and "git add".
            gitWatch = status?.let { fs.watch(it.folder) { launch { followGit() } } }
        }
        val before = gitStatus
        gitStatus = status
        // The repository went away.
        if (status == null) {
            commitOpen = false
            if (bottomTool == BottomTool.Log) bottomTool = null
        }
        // A commit, another branch, a push: the list says all of them.
        if (status != null && (status.commit != before?.commit || status.branch != before?.branch || status.ahead != before.ahead || status.behind != before.behind)) log?.refresh()
        for (path in editors.keys.toList()) compare(path, git, status)
    }

    /**
     * Shows what changed since the last commit in the place of the project's tree, with the
     * message to write; does nothing where Git cannot commit (a computer with an older editor).
     */
    fun openCommit() {
        val git = fs.git?.takeIf { it.commits } ?: return
        if (gitStatus == null) return
        val tool = commits ?: CommitTool(fs, git, root).also {
            it.save = { paths -> saved(paths) }
            it.onChanged = {
                followDisk()
                followGit()
            }
            it.onOpen = { path ->
                open(path)
                focusCode()
            }
            it.onClose = { closeCommit() }
            it.inTerminal = if (shells == null) null else { command -> runGit(command) }
            it.saveAll = { saved(editors.keys.toList()) }
            it.onPulled = { otherFiles() }
            commits = it
        }
        tool.follow(settings)
        commitOpen = true
        // On a phone the keyboard would hide the files.
        if (!onPhone) tool.focus()
        saveAllUnasked()
        launch {
            settled(editors.keys.toList())
            askingGit.withLock { reachingGit { readGit(git) } }
        }
    }

    /** Shows the project's tree again; the message and the ticks stay for the next time. */
    fun closeCommit() {
        if (!commitOpen) return
        commitOpen = false
        commits?.closeComparison()
        // The tree colours a new folder as one, which the list of every new file does not name.
        followGit()
        if (!onPhone) focusCode()
    }

    /** Pushes what the branch's remote does not have. */
    fun pushCommits() {
        val git = fs.git?.takeIf { it.commits } ?: return
        if (shells == null) return exchange(GitExchange.Push)
        launch {
            val push = git.files(root)?.push
            if (push?.isForced == true) {
                // Not without a word about what it replaces.
                openCommit()
                commits?.askToReplace()
            } else if (push != null) runGit(push.command) else activeEditor?.code?.say("Nothing to push")
        }
    }

    // In the terminal, where Git can ask for a password; without one the commit's panel says how it went.
    private fun exchange(what: GitExchange) {
        if (shells != null) return if (what == GitExchange.Push) pushCommits() else runGit("git " + what.name.lowercase())
        openCommit()
        commits?.exchange(what)
    }

    // A pull or another branch changed files that this did not write.
    private fun otherFiles() {
        indexStale = true
        symbolsStale = true
        listing(root) { tree.reload() }
        followDisk()
    }

    /** The project's commits, from the first time they are asked for. */
    var log: LogTool? by state(null)
        private set

    /** Shows the commits in the tool window under the editors: those that changed the file at [path], or all. */
    fun openLog(path: String? = null) {
        logTool()?.open(path, settings)
    }

    /** Shows [commit] in the tool window under the editors, and over them what it changed in the file its [GitCommit.path] names. */
    fun openLog(commit: GitCommit) {
        logTool()?.reveal(commit, settings)
    }

    // The log, in front.
    private fun logTool(): LogTool? {
        val git = fs.git?.takeIf { it.commits } ?: return null
        if (gitStatus == null) return null
        val tool = log ?: LogTool(fs, git, root).also {
            it.onOpen = { file ->
                it.show(null)
                open(file)
                focusCode()
            }
            it.onClose = { hideLog() }
            it.onRewrite = { oldest, joined -> editCommits(oldest, joined) }
            it.save = { saved(editors.keys.toList()) }
            it.onChanged = { otherFiles() }
            it.onConflict = { openCommit() }
            log = it
        }
        if (onPhone) closeCommit()
        bottomTool = BottomTool.Log
        return tool
    }

    /** The earlier texts of the project's files, from the first time they are asked for. */
    var past: HistoryTool? by state(null)
        private set

    /** Shows the texts that the file at [path] had before in the tool window under the editors, or for `null` the files that were deleted. */
    fun openHistory(path: String?) {
        val history = fs.history ?: return
        val tool = past ?: HistoryTool(fs, history, root).also {
            it.onText = { file -> editors[file]?.takeIf { editor -> !editor.loading }?.code?.document?.rope?.toString() }
            it.onBringBack = ::bringBack
            it.onClose = { hideHistory() }
            past = it
        }
        if (onPhone) closeCommit()
        log?.show(null)
        drawerOpen = false
        bottomTool = BottomTool.History
        tool.open(path, settings)
    }

    /** Two texts that somebody compares, over the editors, or `null`. */
    var comparison: OwnComparison? by state(null)
        private set

    private fun compare(from: String, old: DiffSide, to: String, new: DiffSide) {
        if (onPhone) leaveGit()
        commits?.closeComparison()
        log?.show(null)
        past?.select(null)
        drawerOpen = false
        val shown = comparison ?: OwnComparison({ settings }) { closeComparison() }.also { comparison = it }
        shown.show(from, old, to, new)
    }

    private fun closeComparison() {
        if (comparison == null) return
        comparison = null
        focusCode()
    }

    /** Shows what differs between [clipboard] and what is selected in the file in front, or all of it (IntelliJ's Compare with Clipboard). */
    fun compareWithClipboard(clipboard: String) {
        val editor = activeEditor?.takeIf { !it.loading && !it.isNoText } ?: return
        val path = files.activePath ?: return
        val doc = editor.code.document
        val text = if (doc.primary.isEmpty) doc.rope.toString() else doc.textOf(doc.primary)
        // How the lines end is nothing that the clipboard tells.
        compare("Clipboard", DiffSide({ clipboard.replace("\r\n", "\n") }, { null }), PathText.name(path), DiffSide({ text.replace("\r\n", "\n") }, { null }))
    }

    /** Shows what differs between the files at [from] and [to], as they are in their editors where they are open. */
    fun compareFiles(from: String, to: String) {
        fun side(path: String): DiffSide {
            val text = editors[path]?.takeIf { !it.loading && !it.isNoText }?.code?.document?.rope
            return DiffSide({ text?.toString() ?: fs.readIfText(path) ?: "\u0000" }, { fs.readBytes(path, PictureFile.MAX_BYTES) })
        }
        // Where the names are the same, the folders tell them apart.
        val same = PathText.name(from) == PathText.name(to)
        fun name(path: String) = if (same) path.removePrefix(root).trimStart('/', '\\') else PathText.name(path)
        compare(name(from), side(from), name(to), side(to))
    }

    // The two files that can be compared: both chosen in the tree, or the one there and the file in front.
    private fun comparable(): Pair<String, String>? {
        val chosen = choice.paths
        val front = files.activePath
        val pair = when {
            chosen.size == 2 -> chosen[0] to chosen[1]
            chosen.size == 1 && front != null && front != chosen[0] -> chosen[0] to front
            else -> return null
        }
        fun isFile(path: String) = path == front || tree.entryAt(path)?.isDirectory == false
        return pair.takeIf { isFile(it.first) && isFile(it.second) }
    }

    /** What is marked with `TODO` in the project's files, from the first time it is asked for. */
    var todos: TodoTool? by state(null)
        private set

    /** Lists what is marked with `TODO` and `FIXME` in the project's files in the tool window under the editors, or hides that again. */
    fun toggleTodos() {
        if (bottomTool == BottomTool.Todos) return hideTodos()
        val tool = todos ?: TodoTool(fs).also {
            it.files = { indexedFiles().filter { file -> fs.isNear(file.path) } }
            it.onOpenTexts = { openTexts() }
            it.onOpen = { path, hit ->
                if (onPhone) bottomTool = null
                openAt(path, hit.offset, hit.length)
                focusCode()
            }
            it.onClose = { hideTodos() }
            todos = it
        }
        if (onPhone) closeCommit()
        log?.show(null)
        past?.select(null)
        drawerOpen = false
        bottomTool = BottomTool.Todos
        tool.open()
    }

    private fun hideTodos() {
        bottomTool = null
        if (!onPhone) focusCode()
    }

    private fun hideHistory() {
        past?.select(null)
        bottomTool = null
        if (!onPhone) focusCode()
    }

    // As a change in the editor where the file is there, which undo takes back.
    private suspend fun bringBack(path: String, text: String): String? = try {
        if (fs.isFolder(path) == null) {
            fs.createFile(path)
            fs.write(path, text)
            filesChanged { tree.reveal(path) }
        }
        open(path)
        settled(listOf(path))
        val editor = editors[path]
        if (editor == null) "The file could not be opened" else {
            val here = editor.code.document.rope.toString()
            if (editor.error == null) editor.code.change(withContext(Dispatchers.Default) { lineEdits(here, text) }.map { TextChange(it.start, it.end, it.text) })
            editor.error
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        failure.message ?: "The file could not be written"
    }

    // On a phone they lie over the editor, and not beside it: a file that opens is to be seen.
    private fun leaveGit() {
        closeCommit()
        if (bottomTool == BottomTool.Log) hideLog()
        if (bottomTool == BottomTool.History) hideHistory()
        if (bottomTool == BottomTool.Todos) hideTodos()
        if (bottomTool == BottomTool.Find || bottomTool.listsPlaces) bottomTool = null
    }

    // Whether a phone shows it as a page of its own (`placesPage`).
    private val BottomTool?.listsPlaces: Boolean
        get() = this == BottomTool.Problems || this == BottomTool.Usages || this == BottomTool.Hierarchy

    // A file that is new to Git has none yet.
    private fun hasHistory(path: String): Boolean {
        val status = gitStatus ?: return false
        return fs.git?.commits == true && PathText.isInside(path, root) && path != root && status.of(path) != GitChange.Untracked
    }

    private fun hideLog() {
        log?.show(null)
        bottomTool = null
        if (!onPhone) focusCode()
    }

    /** The project's branches, from the first time they are asked for. */
    var branches: BranchPicker? by state(null)
        private set

    /** Lists the project's branches, to go to another or to make one; does nothing where Git only reads. */
    fun openBranches() {
        val git = fs.git?.takeIf { it.commits } ?: return
        if (gitStatus == null) return
        val picker = branches ?: BranchPicker(git, root).also {
            it.save = { saved(editors.keys.toList()) }
            it.onChanged = { otherFiles() }
            it.onConflict = { openCommit() }
            it.onLog = { branch -> logTool()?.open(branch, settings) }
            branches = it
        }
        picker.onOpen = onOpenRecent
        paletteOpen = false
        picker.open()
    }

    /** The last commits while they are made anew, from the first time that is asked for. */
    var rewriter: CommitRewriter? by state(null)
        private set

    /**
     * Asks what is to become of the last commits, from [oldest] on: another message, another place,
     * one with the one before, or none. Those with an id of [joined] are to go into the one before already.
     */
    fun editCommits(oldest: GitCommit, joined: Set<String> = emptySet()) {
        val git = fs.git?.takeIf { it.commits } ?: return
        val tool = rewriter ?: CommitRewriter(git, root).also {
            it.save = { saved(editors.keys.toList()) }
            it.onChanged = { otherFiles() }
            it.onConflict = { openCommit() }
            rewriter = it
        }
        tool.open(oldest, joined)
    }

    // In a tab like a program's, but not one of [runs]: Shift+F10 is no key to push with.
    private fun runGit(command: String) {
        val tool = terminalTool() ?: return
        // A pull writes to the files, and must not find what is typed in them missing.
        saveAllUnasked()
        launch {
            settled(editors.keys.toList())
            bottomTool = BottomTool.Terminal
            tool.run(RunTarget(command.split(' ').take(2).joinToString(" "), command, root))
        }
    }

    // Writes the files at paths that have changes; says which one could not be written.
    private suspend fun saved(paths: List<String>): String? {
        val open = paths.mapNotNull { editors[it] }
        for (editor in open) editor.saveUnasked()
        settled(paths)
        val left = open.firstOrNull { it.isModified || it.changedOnDisk } ?: return null
        return "${left.fileName} has changes that are not saved. Look at it first."
    }

    // Gives the editor of path the text it had in the last commit, to mark what changed.
    private suspend fun compare(path: String, git: Git, status: GitStatus?) {
        // What Git compares is text.
        if (PictureFile.isPicture(PathText.name(path)) || Pdfs.canRead(path)) return
        val editor = editors[path] ?: return
        editor.code.inConflict = status?.of(path) == GitChange.Conflicted
        editor.code.inRebase = status?.rebasing != null
        editor.onSolved = if (git.commits) { { openCommit() } } else null
        // What a merge or a step of a rebase began with stays the same until the next one.
        val merge = if (editor.code.inConflict) "${status?.commit} ${status?.rebasing?.step}" else null
        if (merge != editor.beforeMergeOf) {
            val before = if (merge == null) null else git.beforeConflict(path)
            val sides = if (merge == null) null else git.sidesOfConflict(path)?.let { (ours, theirs) -> if (status?.rebasing != null) theirs to ours else ours to theirs }
            if (editors[path] !== editor) return
            editor.beforeMergeOf = merge
            editor.code.beforeMerge = before?.let { Rope.of(it.replace("\r\n", "\n")) }
            editor.code.mergeSides = sides?.let { (mine, theirs) -> Rope.of(mine.replace("\r\n", "\n")) to Rope.of(theirs.replace("\r\n", "\n")) }
            if (sides == null) editor.leaveSides()
        }
        // Read again only for another commit, or another name in it.
        val version = if (status?.commit == null || !PathText.isInside(path, root)) null
        else status.commit + " " + (status.renamedFrom[path] ?: path)
        if (version == editor.comparedWith) return
        val text = if (version == null || status == null) null else git.committed(path, status)
        if (editors[path] !== editor) return
        editor.comparedWith = version
        editor.code.committed = text
        if (editor.annotated) annotate(path, editor, git, status)
    }

    /** Shows beside each line of the file in front which commit wrote it, or hides that; a click there shows the commit. */
    fun toggleAuthors() {
        val path = files.activePath ?: return
        val editor = editors[path] ?: return
        val git = fs.git?.takeIf { it.commits } ?: return
        editor.annotated = !editor.annotated
        annotate(path, editor, git, gitStatus)
    }

    // Asks who wrote the lines of the text that the editor compares with; the old answer stays until then.
    private fun annotate(path: String, editor: EditorView, git: Git, status: GitStatus?) {
        editor.annotating?.cancel()
        val base = editor.code.committed
        if (!editor.annotated || base == null || status == null) {
            if (editor.annotated) editor.code.say("No commit has this file yet")
            editor.annotated = false
            editor.code.authors = null
            return
        }
        editor.annotating = launch {
            var lines: List<GitCommit>? = null
            reachingGit { lines = git.annotate(root, path, status) }
            val found = lines
            if (editors[path] !== editor) return@launch
            editor.code.onAuthor = { openLog(it) }
            editor.code.authors = found?.let { LineAuthors(base, it) }
            if (found == null) {
                editor.annotated = false
                editor.code.say("Git could not say who wrote this file")
            }
        }
    }

    // The folders of the open files, watched for what other programs write: by folder, since
    // most programs put a new file in the old one's place, which a watch on the file would miss.
    private val watched = HashMap<String, AutoCloseable?>()
    private val reported = HashMap<String, Job>()

    // Watches the folders that have an open file, and no other, after a tab came, went or moved.
    private fun watchOpenFiles() {
        val folders = editors.keys.mapNotNullTo(HashSet()) { PathText.parent(it) }
        for (gone in watched.keys - folders) watched.remove(gone)?.close()
        for (folder in folders - watched.keys) {
            // Reported on the watcher's thread.
            watched[folder] = fs.watch(folder) { path -> launch { writtenElsewhere(path) } }
        }
    }

    // A program reports several changes for one save, and a file is read once it is complete.
    // The editor's own saves come by here too and find nothing new.
    private fun writtenElsewhere(path: String) {
        followGit()
        val name = PathText.name(path)
        if (PictureFile.isPicture(name) || VectorPicture.canRead(name)) for (editor in editors.values) editor.page?.forgetPictures()
        if (path !in editors) return
        reported.remove(path)?.cancel()
        reported[path] = launch {
            delay(WATCH_DELAY)
            reported.remove(path)
            editors[path]?.followDisk()
        }
    }

    /** The open files, the one in front and their carets, to [restore] after a restart. */
    fun session(): IdeSession {
        val paths = groupList.flatMap { it.paths }
        val carets = HashMap<String, IdeSession.Caret>()
        for (path in paths) {
            val code = editors[path]?.code ?: continue
            val rope = code.document.rope
            val head = code.document.primary.head
            val line = rope.lineOf(head)
            carets[path] = IdeSession.Caret(line, head - rope.lineStart(line))
        }
        return IdeSession(root, paths, files.activePath, carets, runs, bookmarks().groupBy({ it.path }, { it.mark }), breakpoints())
    }

    /** The undo histories of the open files that have one, by path, to [restore] after a restart. */
    fun histories(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for ((path, editor) in editors) editor.history()?.let { out[path] = it }
        return out
    }

    /**
     * Opens the files of [session] again with their carets, the one that was in front last,
     * and their undo [histories] where the files are still as they were.
     */
    fun restore(session: IdeSession, histories: Map<String, String> = emptyMap()) {
        closedBookmarks.putAll(session.bookmarks)
        if (links != null) closedBreakpoints.putAll(session.breakpoints)
        for (path in session.files) {
            open(path)
            histories[path]?.let { editors[path]?.restoreHistory(it) }
            val caret = session.carets[path] ?: continue
            val at = LspPosition(caret.line, caret.column)
            editors[path]?.reveal(LspRange(at, at))
        }
        session.front?.let { open(it) }
        if (shells != null) runs = session.runs
    }

    // Where path is in the project, as "src/main/App.kt", or null for a file from elsewhere.
    private fun relativeOf(path: String): String? =
        if (PathText.isInside(path, root)) path.substring(root.trimEnd('/', '\\').length + 1) else null

    private fun listing(folder: String, work: suspend () -> Unit) {
        launch {
            try {
                work()
                rows = tree.rows
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                problem = failure.message ?: "Could not list $folder"
            }
        }
    }

    private suspend fun reloadFolder(folder: String) {
        if (!tree.isListed(folder)) return
        try {
            tree.reload(folder)
            rows = tree.rows
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // A folder that went away: its parent's listing shows that.
        }
    }

    override fun release() {
        // They are this project's, and the next one may have none.
        readingLanguages?.cancel()
        if (ownLanguages.isNotEmpty()) Languages.use(emptyList())
        tree.close()
        for (watch in watched.values) watch?.close()
        watched.clear()
        gitWatch?.close()
        gitWatch = null
        terminals?.release()
        for (editor in editors.values) editor.letGo()
        // Asks the servers to stop, then lets go of their scope.
        serverScope?.let { scope ->
            scope.launch {
                try {
                    languages.stop()
                } finally {
                    scope.cancel()
                }
            }
        }
        super.release()
    }

    /** The editor of the tab in front, or `null` when no file is open. */
    val activeEditor: EditorView?
        get() {
            tabsChanged
            return files.activePath?.let { editors[it] }
        }

    // Where the commands that edit go: the places found while the focus is there.
    private val editedCode: CodeView? get() = findPlaces?.code?.takeIf { it.isFocused } ?: activeEditor?.code

    /** The editor of the open file at [path], or `null`. */
    fun editorOf(path: String): EditorView? = editors[path]

    /**
     * Opens the file at [path] in a tab of the active group, or brings its tab to the front
     * where it is open. Going to another file is a jump that Back returns from, unless
     * [record] is false.
     */
    fun open(path: String, record: Boolean = true) {
        // What lies over the editors makes room for the file.
        commits?.closeComparison()
        log?.show(null)
        past?.select(null)
        comparison = null
        if (onPhone) leaveGit()
        behind = null
        val from = currentPlace()
        // The focus goes with the file in front while the code has it, as in IntelliJ: after
        // Back or a jump to another file the next key is typed there, not lost.
        val inCode = activeEditor?.isFocused == true
        if (record && from != null && from.path != path) history.jumped(from, Place(path))
        recent.touch(path)
        val holder = groupList.indexOfFirst { path in it.paths }
        if (holder >= 0) {
            activeGroup = holder
            groupList[holder].open(path)
        } else {
            files.open(path)
        }
        // One that the places found had asked for goes on with its changes.
        editors[path]?.let { if (holder < 0) apply(settings, it, path) }
        editors.getOrPut(path) { makeEditor(path) }
        watchOpenFiles()
        val git = fs.git
        if (git != null) launch { reachingGit { compare(path, git, gitStatus) } }
        selected = path
        tabsChanged++
        if (inCode) editors[path]?.focus()
    }

    // An editor that reads the file at [path], with all that it asks the project.
    private fun makeEditor(path: String): EditorView = EditorView(fs, languages).also { editor ->
        editor.showsBar = false
        editor.pdfs = pdfs
        editor.keyboardHasCodeKeys = { keyboardHasCodeKeys() }
        editor.onNavigate = { navigate(it) }
        editor.onOpenLink = { target, anchor -> openLink(target, anchor) }
        editor.browser = { onOpenUrl }
        editor.onStyleSaved = { for (each in editors.values) each.readStyle() }
        editor.onSaved = { saved -> if (describesLanguages(saved)) readLanguages(tell = true) }
        editor.onPageSide = { side -> changeSettings(settings.copy(pageSide = side)) }
        editor.code.onUsages = { name, found -> showUsages(name, found) }
        editor.code.onImplementations = { name, found -> showUsages(name, found, "implementation") }
        editor.code.onHierarchy = { item, side, ask ->
            // The side that was looked at last, if that was of functions or types too.
            showHierarchy(item, hierarchy?.side?.takeIf { it.isOfTypes == side.isOfTypes } ?: side, ask)
        }
        editor.code.onCompareClipboard = { compareWithClipboard(it) }
        editor.code.onWorkspaceEdit = { applyEdit(it) }
        editor.code.written = { name -> writtenIn(name) }
        editor.code.saying = { function, parameter -> sayingIn(function, parameter, editor.path ?: path) }
        editor.code.projectTypes = projectTypes
        editor.code.otherFiles = { otherTexts(editor) }
        editor.code.projectClasses = { projectClasses(editor.path.orEmpty()) }
        tell(editor, path)
        apply(settings, editor, path)
        editor.open(path)
        closedBookmarks.remove(path)?.let { editor.restoreBookmarks(it) }
        closedBreakpoints.remove(path)?.let { editor.restoreBreakpoints(it) }
        editor.caretsElsewhere = { findPlaces?.caretsIn(editor.path ?: path).orEmpty() }
        editor.code.document.alsoOnEdit = { before, edits -> findPlaces?.changed(editor.path ?: path, before, editor.code.document.rope, edits) }
    }

    // Opens what a link on a page leads to, if it is a file of the project; a folder is shown in the tree.
    private fun openLink(target: String, anchor: String?) {
        if (!PathText.isInside(target, root)) return
        launch {
            when (fs.isFolder(target)) {
                false -> {
                    open(target)
                    if (anchor != null) editors[target]?.showAnchor(anchor)
                }
                true -> tree.reveal(target)
                null -> note("${PathText.name(target)} is not in the project")
            }
        }
    }

    // What an editor asks the project with its own path in hand; again when the file is renamed.
    private fun tell(editor: EditorView, path: String) {
        // Focus in a file makes its group the active one, whichever way it came.
        editor.code.onFocus = { focusedIn(path) }
        editor.code.onJump = { from -> history.jumped(Place(path, from), Place(path)) }
        editor.code.declared = { name -> declarationsOf(name, path) }
        editor.code.fileName = PathText.name(path)
        if (shells != null) editor.code.onRun = { place -> run(path, place) }
        editor.code.testStates = testStates[path].orEmpty()
        val debugs = shells != null && links != null && Breakpoints.areIn(PathText.name(path))
        editor.code.takesBreakpoints = debugs
        editor.code.onDebug = if (debugs) { place -> debug(path, place) } else null
        editor.code.onBreakpoints = { breakpointsChanged() }
        editor.code.onEditBreakpoint = if (debugs) { line -> askForCondition(path, line) } else null
        editor.code.valueOf = { name -> if (heldIn == path) debug?.valueOf(name) else null }
        showBound(path, editor)
        showHeld(path, editor)
        editor.code.projectImports = { projectImports(path) }
    }

    /**
     * Opens the file of [location] and puts the caret at it, as going to a declaration in
     * another file does; false when the location is not a file of this project.
     */
    fun navigate(location: LspLocation): Boolean = navigate(location, selects = false)

    private fun navigate(location: LspLocation, selects: Boolean): Boolean {
        val path = languages.pathOf(location.uri) ?: return false
        val inProject = path.startsWith(root.trimEnd('/', '\\'))
        if (!inProject) return false
        currentPlace()?.let { history.jumped(it, Place(path)) }
        open(path, record = false)
        editors[path]?.reveal(location.range, selects)
        return true
    }

    // The file in front and its caret, or null when no file is open.
    private fun currentPlace(): Place? {
        val path = files.activePath ?: return null
        val editor = editors[path]
        val offset = if (editor == null || editor.loading) -1 else editor.code.document.primary.head
        return Place(path, offset)
    }

    /** Goes back to where the caret was before the last jump, as Ctrl+Alt+Left does; false when there is nowhere. */
    fun goBack(): Boolean = goTo(currentPlace()?.let { history.back(it) })

    /** Goes forward again after [goBack], as Ctrl+Alt+Right does; false when there is nowhere. */
    fun goForward(): Boolean = goTo(currentPlace()?.let { history.forward(it) })

    /** Goes to where the text was changed last, in any open file, as Ctrl+Shift+Backspace does. */
    fun goToLastEdit(): Boolean {
        var best: Pair<String, EditorView>? = null
        for ((path, editor) in editors) {
            val doc = editor.code.document
            if (editor.loading || doc.lastEditOffset < 0) continue
            if (best == null || doc.lastEditTime > best.second.code.document.lastEditTime) best = path to editor
        }
        val (path, editor) = best ?: return false
        val offset = editor.code.document.lastEditOffset
        currentPlace()?.let { history.jumped(it, Place(path, offset)) }
        return goTo(Place(path, offset))
    }

    private fun goTo(place: Place?): Boolean {
        if (place == null) return false
        open(place.path, record = false)
        if (place.offset >= 0) editors[place.path]?.revealOffset(place.offset)
        return true
    }

    /**
     * Makes [edit], a language server's edits of several files (a rename): in the editor of a
     * file that is open, as one step for its undo; in one that is not, on disk. There a file that
     * is not UTF-8 and one outside the project stay as they are, and the others are edited all the
     * same. Returns `null` once every file is edited, else what [CodeView.onWorkspaceEdit] says of
     * the others.
     */
    suspend fun applyEdit(edit: WorkspaceEdit): String? {
        var all = edit.skipped == 0
        val left = LeftAlone()
        for ((uri, edits) in edit.changes) {
            if (edits.isEmpty()) continue
            val path = editedPath(uri)
            if (path == null) {
                all = false
                continue
            }
            val editor = editors[path]?.takeIf { it.path == path && !it.loading && !it.isNoText }
            try {
                if (editor != null) {
                    editor.code.document.applyEdits(edits)
                    editor.code.refresh()
                } else {
                    editOnDisk(path, edits, left)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                left.problem = "${PathText.name(path)}: ${failure.message}"
            }
        }
        tabsChanged++
        val said = left.said()
        return if (all && said.isEmpty()) null else said
    }

    // The files that a language server's edits were not made in.
    private inner class LeftAlone {
        val notUtf8 = ArrayList<String>()
        val outside = ArrayList<String>()

        // What kept the last file that failed from being edited.
        var problem: String? = null

        // To go on from a sentence without its full stop; empty where there is nothing to say.
        fun said(): String = leftAlone("Not UTF-8", notUtf8) + leftAlone("Outside the project", outside) + problem?.let { ". $it" }.orEmpty()
    }

    // The path of the file that a server calls [uri], written as the editors' are.
    private fun editedPath(uri: String): String? = languages.pathOf(uri)?.let { PathText.spelledAs(it, root) }

    // Makes a server's [edits] in the file at [path], which is not open. Returns whether it did: a
    // file that is not the project's or would not come back as it was goes to [left] instead.
    private suspend fun editOnDisk(path: String, edits: List<TextEdit>, left: LeftAlone): Boolean {
        if (!PathText.isInside(path, root) || withContext(fs.readsOn) { fs.leadsOut(root, path) }) {
            left.outside += path
            return false
        }
        val before = fs.readRope(path)
        if (before.isDamaged) {
            left.notUtf8 += relativeOf(path) ?: path
            return false
        }
        fs.write(path, applyEdits(before.rope.toString(), edits))
        return true
    }

    /**
     * Lists [found], the usages of [name], in the tool window under the editors, each with its
     * line of code: from the editor where the file is open, else read from disk. They may be
     * something else than usages, which [what] says.
     */
    fun showUsages(name: String, found: List<LspLocation>, what: String = "usage") {
        launch {
            val lines = HashMap<LspLocation, Usages.Line>()
            for ((uri, here) in found.groupBy { it.uri }) {
                val path = languages.pathOf(uri) ?: continue
                val open = editors[path]?.takeIf { it.path == path && !it.loading }
                val text = open?.code?.document?.rope ?: try {
                    Rope.of(fs.read(path))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    null
                }
                if (text != null) for (location in here) {
                    val line = location.range.start.line
                    if (line < text.lineCount) lines[location] = Usages.lineOf(text.line(line))
                }
            }
            usages = Usages(name, found, lines, what)
            showPlaces(BottomTool.Usages, null)
        }
    }

    /** Shows what is around [item] on that [side] in the tool window under the editors; [ask] gives each step. */
    fun showHierarchy(item: HierarchyItem, side: HierarchySide, ask: suspend (HierarchyItem, HierarchySide) -> List<Call>) {
        askHierarchy = ask
        val tree = HierarchyTree(item, side, ask)
        hierarchy = tree
        showPlaces(BottomTool.Hierarchy, tree.top)
        openHierarchy(tree, tree.top)
    }

    // Shows a tool window that lists places in the code, with [chosen] selected. A phone gives it the whole
    // screen, so what else lies over the file there makes room.
    private fun showPlaces(tool: BottomTool, chosen: Any?) {
        if (onPhone) {
            closeCommit()
            log?.show(null)
            past?.select(null)
            drawerOpen = false
            behind = null
            if (bottomTool == tool) placesScroll.scrollToY(0f)
        }
        bottomSelected = chosen
        bottomTool = tool
    }

    // A place in a list was opened, which put the file at [path] in front: a phone shows either the list or the file.
    private fun leaveList(path: String, open: () -> Unit) {
        val left = bottomTool?.takeIf { onPhone }?.let { ListBehind(it, path, placesScroll.scrollY) }
        if (left != null) bottomTool = null
        open()
        if (left != null) behind = left
        if (!byFinger) focusCode()
    }

    private fun returnToList(list: ListBehind) {
        behind = null
        bottomTool = list.tool
        placesScroll.scrollToY(list.scroll)
    }

    // Goes to a place that a tool window lists; `false` where it is outside the project.
    private fun openPlace(location: LspLocation): Boolean {
        val path = languages.pathOf(location.uri)?.takeIf { it.startsWith(root.trimEnd('/', '\\')) } ?: return false
        leaveList(path) { navigate(location, selects = byFinger) }
        return true
    }

    private fun openHierarchy(tree: HierarchyTree, node: HierarchyTree.Node) {
        launch {
            hierarchyAsked++
            try {
                tree.open(node)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                note("The hierarchy could not be asked for: ${failure.message}")
            } finally {
                hierarchyAsked--
                hierarchyChanged++
            }
        }
    }

    private fun focusedIn(path: String) {
        val holder = groupList.indexOfFirst { path in it.paths }
        if (holder >= 0 && holder != activeGroup) {
            activeGroup = holder
            selected = path
            tabsChanged++
        }
    }

    /**
     * Opens a tab showing [text] as the file at [path], without reading it, as tests and
     * benchmarks do; it has nowhere to be saved.
     */
    fun show(path: String, text: String) {
        val existing = editors[path]
        if (existing == null) {
            val editor = EditorView()
            editor.showsBar = false
            editor.code.onFocus = { focusedIn(path) }
            editor.code.otherFiles = { otherTexts(editor) }
            apply(settings, editor, path)
            editor.show(path.substringAfterLast('/').substringAfterLast('\\'), text)
            editors[path] = editor
        }
        open(path)
    }

    /**
     * Closes the tab at [index] of [group], once its file is saved when it has changes. Closing is
     * not asking to save: a file that cannot be written, is not UTF-8 or changed on disk as well
     * comes to the front instead and says why, since closing it would lose what is in the tab.
     */
    fun close(index: Int, group: Int = activeGroup) {
        val files = groupList.getOrNull(group) ?: return
        val path = files.paths.getOrNull(index) ?: return
        val editor = editors[path]
        if (editor != null && editor.isModified && editor.changedOnDisk) return stays(index, group)
        // Text that was only shown has nowhere to be saved.
        if (editor == null || !editor.isModified || editor.path == null) return drop(index, group)
        launch {
            editor.saveUnasked()
            while (editor.isSaving) delay(FILES_WAIT_MILLIS)
            // Other tabs may have come and gone meanwhile, and this one with them.
            val holder = groupList.indexOfFirst { path in it.paths }
            if (holder < 0 || editors[path] !== editor) return@launch
            val at = groupList[holder].paths.indexOf(path)
            if (editor.isModified) stays(at, holder) else drop(at, holder)
        }
    }

    // Shows a tab that could not be closed. On a phone the list with its cross lies over what it says.
    private fun stays(index: Int, group: Int) {
        activate(index, group)
        switcherOpen = false
    }

    // Takes the tab away with its editor; what was not saved goes with it.
    private fun drop(index: Int, group: Int) {
        val files = groupList.getOrNull(group) ?: return
        val path = files.close(index) ?: return
        dropEditor(path)
        // An empty group beside another one goes away.
        if (files.paths.isEmpty() && groupList.size > 1) {
            groupList.removeAt(group)
            activeGroup = 0
        }
        tabsChanged++
    }

    private fun dropEditor(path: String) {
        val editor = editors.remove(path)
        editor?.bookmarks()?.takeIf { it.isNotEmpty() }?.let { closedBookmarks[path] = it }
        editor?.breakpoints()?.takeIf { it.isNotEmpty() }?.let { closedBreakpoints[path] = it }
        editor?.giveUp()
        editor?.disconnect()
        watchOpenFiles()
        // What was read from its editor is on disk now, where the next listing finds it.
        if (liveSymbols.remove(path) != null) symbolsStale = true
    }

    /** Brings the tab at [index] of [group] to the front; another file is a jump that Back returns from. */
    fun activate(index: Int, group: Int = activeGroup) {
        val from = currentPlace()
        activeGroup = group.coerceIn(0, groupList.lastIndex)
        comparison = null
        behind = null
        files.activate(index)
        files.activePath?.let { path ->
            selected = path
            recent.touch(path)
            if (from != null && from.path != path) history.jumped(from, Place(path))
        }
        tabsChanged++
    }

    /** Moves the tab in front into a second group on the right; nothing when it is the only tab or the editor is split already. */
    fun splitRight() {
        if (groupList.size > 1 || files.paths.size < 2) return
        val path = files.activePath ?: return
        files.close(files.active)
        val right = OpenFiles()
        right.open(path)
        groupList.add(right)
        activeGroup = 1
        tabsChanged++
    }

    /** Puts the right group's tabs back into the left one. */
    fun unsplit() {
        if (groupList.size < 2) return
        val right = groupList.removeAt(1)
        val front = right.activePath
        for (path in right.paths) groupList[0].open(path)
        front?.let { groupList[0].open(it) }
        activeGroup = 0
        tabsChanged++
    }

    /** Unfolds or folds the folder at [path] of the tree. */
    fun toggle(path: String) = listing(path) { tree.toggle(path) }

    /** Selects [path] in the tree. */
    fun select(path: String?) {
        selected = path
    }

    // ---------------------------------------------------------------- languages of the user's own

    /**
     * The languages that files describe ([OwnLanguages]): those in the project's folder
     * `.kpui-editor/languages`, then the user's for every project. They colour their files, fold
     * and list them as the editor's own languages do, and come first where both read a file.
     */
    var ownLanguages: List<LanguageDescription> by state(emptyList())
        private set

    /** What the files of [ownLanguages] say wrongly, each with its file's name; empty when all is well. */
    var languageProblems: List<OwnLanguages.Problem> by state(emptyList())
        private set

    /**
     * Gives the text of the user's languages for every project ([OwnLanguages.STORE]), or `null`
     * without any. Set before the view is shown.
     */
    var userLanguages: () -> String? = { null }

    /**
     * Where the user's languages for every project are as a file that can be opened here, or
     * `null` where they are none: "Languages for every project" is offered only with it. Set
     * before the view is shown.
     */
    var userLanguagesFile: String? = null

    private var foundLanguages = OwnLanguages.Found(emptyList(), emptyList())
    private var readingLanguages: Job? = null

    // Whether saving the file at [path] changes the languages: one of the project's folder, also a new one, or the user's.
    private fun describesLanguages(path: String): Boolean = path == userLanguagesFile || path in foundLanguages.files || OwnLanguages.isOne(root, path)

    /**
     * Reads the languages' files again and has every open file find its language anew. With
     * [tell] a note says how many there are; what is wrong in a file is always said.
     */
    fun readLanguages(tell: Boolean = false) {
        readingLanguages?.cancel()
        readingLanguages = launch {
            val user = userLanguages()
            val found = withContext(Dispatchers.Default) { OwnLanguages.read(fs, root, user) }
            foundLanguages = found
            languageProblems = found.problems
            // Nothing to do for the many projects without any.
            if (found.languages.isNotEmpty() || ownLanguages.isNotEmpty()) {
                Languages.use(found.languages)
                ownLanguages = found.languages
                for (editor in editors.values) editor.languagesChanged()
                // Their declarations are found by Go to Symbol.
                symbolsStale = true
            }
            val wrong = found.told()
            if (wrong != null) note(wrong, stays = true) else if (tell) note(if (found.languages.isEmpty()) "No languages of your own" else count(found.languages.size, "language") + " of your own: " + found.languages.joinToString { it.name })
        }
    }

    /**
     * Asks which files a new language is for, by the end of their names; the one of the file in
     * front is proposed. Its description is then made in the project's `.kpui-editor/languages`
     * and opened, or the one that is there already.
     */
    fun openDescribeLanguage() {
        if (!managesFiles) return
        paletteOpen = false
        val front = activeEditor?.fileName.orEmpty()
        // Not that of a language which the editor reads in a way of its own: one key more, and Kotlin's colours would be an example's.
        val reads = activeEditor?.code?.tokenizer
        val proposed = '.' in front && (reads === PlainTokenizer || reads is DescribedTokenizer)
        ask(FilePrompt.Language, root, if (proposed) front.substringAfterLast('.').lowercase() else "")
    }

    /** Opens the file with the user's languages for every project, made with an example in it where there is none yet. */
    fun openUserLanguages() {
        val file = userLanguagesFile ?: return
        paletteOpen = false
        changeFiles({ note(it, stays = true) }) {
            if (fs.isFolder(file) == null) {
                fs.createFile(file)
                fs.write(file, "[\n" + LanguageFile.sample("Oak", "oak").trimEnd().prependIndent("  ") + "\n]\n")
            }
            open(file)
            editors[file]?.focus()
        }
    }

    // What a new description starts with: the editor's own language of these files where it is described, to be changed, or an example.
    private fun descriptionFor(ending: String): String {
        val known = (Tokenizer.forFile("a.$ending") as? DescribedTokenizer)?.description
        return if (known != null) LanguageFile.write(known) else LanguageFile.sample(ending.replaceFirstChar { it.uppercase() }, ending)
    }

    // ---------------------------------------------------------------- files made, renamed, deleted

    /** What the prompt over the project's tree asks a name for. */
    enum class FilePrompt { NewFile, NewFolder, Rename, Language }

    // The prompt while it shows: at is the folder something is made in, or what gets a new name.
    private class Naming(val kind: FilePrompt, val at: String)

    private var naming: Naming? by state(null)
    private var nameText by state("")
    private var nameProblem: String? by state(null)

    // Whether packages, imports and includes change with a new name.
    private var nameFollows by state(true)

    // Whether the disk is being asked, so that a second Enter does not do it twice.
    private var changingFiles = false

    /** What the prompt for a name asks for, or `null` while it is closed. */
    val filePrompt: FilePrompt? get() = naming?.kind

    /** The files and folders that the question before deleting is about; none without one. */
    var deleting: List<String> by state(emptyList())
        private set
    private var deleteProblem: String? by state(null)
    private var treeMenuAt: Point? by state(null)
    private val treeFocus = FocusHandle()

    private val managesFiles: Boolean get() = fs.managesFiles && !fs.isReadOnly(root)

    // What is selected, where it can be renamed or deleted: something in the project, not a
    // file that was opened from elsewhere, and not the project's own folder.
    private fun changeable(): String? = selected?.takeIf { managesFiles && PathText.isInside(it, root) }

    // Everything selected that can be moved or deleted.
    private fun changeables(): List<String> = if (!fs.managesFiles) emptyList() else choice.whole.filter { PathText.isInside(it, root) }

    // How a question names what it is about.
    private fun called(paths: List<String>): String {
        paths.singleOrNull()?.let { return PathText.name(it) }
        val folders = paths.count { tree.entryAt(it)?.isDirectory == true }
        return if (folders == 0) count(paths.size, "file") else if (folders == paths.size) count(folders, "folder") else "${paths.size} files and folders"
    }

    // The folder that something new goes into: the one selected, or the one of the file selected.
    private fun folderForNew(): String {
        val at = changeable() ?: return root
        return if (tree.entryAt(at)?.isDirectory == true) at else PathText.parent(at) ?: root
    }

    private fun ask(kind: FilePrompt, at: String, text: String) {
        nameText = text
        nameProblem = null
        naming = Naming(kind, at)
    }

    /**
     * Asks for the name of a new file, as Alt+Insert in the tree does; it goes into the
     * folder selected there, or beside the file selected. The name may lead through folders
     * (`ui/Button.kt`), which are made with it.
     */
    fun openNewFile() {
        if (managesFiles) ask(FilePrompt.NewFile, folderForNew(), "")
    }

    /** Asks for the name of a new folder, which goes where [openNewFile] puts a file. */
    fun openNewFolder() {
        if (managesFiles) ask(FilePrompt.NewFolder, folderForNew(), "")
    }

    /** Asks for a new name for what is selected in the tree, as Shift+F6 there does. */
    fun openRenameFile() {
        val at = changeable()?.takeIf { !choice.isSeveral } ?: return
        ask(FilePrompt.Rename, at, PathText.name(at))
    }

    /** The question where something in the tree is to go, from the first time it is asked. */
    var mover: FileMover? by state(null)
        private set

    private fun mover(): FileMover = mover ?: FileMover(index, { rootName }, ::called).also {
        it.list = {
            if (indexStale) {
                index.scan()
                indexStale = false
            }
        }
        it.hasCode = { paths -> paths.any { path -> hasCode(path) || serverKnows(path) } }
        it.move = { paths, folder, make ->
            if (paths.size > 1) refuseTwice(paths, folder, make)
            if (make) fs.createFolder(folder)
            val moved = rename(paths.map { path -> path to PathText.child(folder, PathText.name(path)) }, code = it.follows)
            choice.all(moved)
        }
        mover = it
    }

    // Before the first of several moves: the rest would be left behind by one whose name is taken.
    private suspend fun refuseTwice(paths: List<String>, folder: String, make: Boolean) {
        val names = HashSet<String>()
        paths.map { PathText.name(it) }.firstOrNull { !names.add(it) }?.let { error("Two of them are called $it") }
        if (make) return
        fs.list(folder).firstOrNull { it.name in names }?.let { error("${it.name} is already there") }
    }

    /** Asks for another folder for what is selected in the tree, as F6 there does. */
    fun openMoveFile() {
        val at = changeables().ifEmpty { return }
        paletteOpen = false
        mover().open(at)
    }

    // What the mouse pulls through the tree, and the folder that it would go to.
    private val pull = TreePull(
        tree, ::called,
        carries = { path -> if (path in choice) changeables() else listOf(path) },
        unfold = ::toggle,
        drop = { paths, folder -> mover().ask(paths, folder) },
    )

    /** Asks whether to delete what is selected in the tree, as Delete there does. */
    fun openDeleteFile() {
        deleteProblem = null
        deleting = changeables()
    }

    /** Carries out what the prompt asks a name for; what is wrong with the name, or why the disk refused, stays in it. */
    fun confirmName() {
        val asked = naming ?: return
        // An ending is written with or without its dot.
        val typed = if (asked.kind == FilePrompt.Language) nameText.trim().removePrefix("*").removePrefix(".").lowercase() else nameText
        nameProblem = when {
            asked.kind != FilePrompt.Language -> FileNames.problem(typed, nested = asked.kind != FilePrompt.Rename)
            typed.isEmpty() -> "The end of the files' names, as oak for tree.oak"
            else -> FileNames.problem(typed, nested = false) ?: "An ending has no dot or space in it".takeIf { typed.any { it == '.' || it.isWhitespace() } }
        }
        if (nameProblem != null) return
        changeFiles({ nameProblem = it }) {
            when (asked.kind) {
                FilePrompt.Language -> {
                    // What was written since the files were read counts too.
                    val found = OwnLanguages.read(fs, root)
                    var path = found.fileFor(typed)
                    if (path == null) {
                        path = FileNames.path(root, OwnLanguages.SHOWN + "/" + typed + LanguageFile.ENDING)
                        if (fs.isFolder(path) == null) {
                            fs.createFile(path)
                            fs.write(path, descriptionFor(typed))
                        }
                        filesChanged { tree.reveal(path) }
                    }
                    naming = null
                    drawerOpen = false
                    open(path)
                    editors[path]?.focus()
                    readLanguages()
                }
                FilePrompt.NewFile -> {
                    val path = FileNames.path(asked.at, typed)
                    fs.createFile(path)
                    filesChanged { tree.reveal(path) }
                    naming = null
                    // On a phone the drawer lies over the file.
                    drawerOpen = false
                    open(path)
                    // The next thing is to write in it.
                    editors[path]?.focus()
                }
                FilePrompt.NewFolder -> {
                    val path = FileNames.path(asked.at, typed)
                    fs.createFolder(path)
                    filesChanged { tree.reveal(path) }
                    naming = null
                    selected = path
                }
                FilePrompt.Rename -> {
                    val path = FileNames.path(PathText.parent(asked.at) ?: root, typed)
                    if (path != asked.at) rename(listOf(asked.at to path), code = nameFollows)
                    naming = null
                }
            }
        }
    }

    // The open files at path or below it.
    private fun openBelow(path: String): List<String> = editors.keys.filter { it == path || PathText.isInside(it, path) }

    // A file being written or read would be there again, or not be found, under its old path.
    private suspend fun settled(paths: List<String>) {
        while (paths.any { path -> editors[path]?.let { it.isSaving || it.loading } == true }) delay(FILES_WAIT_MILLIS)
    }

    // Whether other files may name what is at [path]: a file of a language with imports, or a folder with one in it.
    private fun hasCode(path: String): Boolean =
        MovedCode.reads(PathText.name(path)) || index.files.any { PathText.isInside(it.path, path) && MovedCode.reads(it.name) }

    // The files that go along when what is at [path] does, without those that [MovedCode] sees to.
    private fun filesFor(path: String): List<String> =
        index.files.filter { PathText.isInside(it.path, path) }.map { it.path }.ifEmpty { listOf(path) }.filterNot { MovedCode.reads(PathText.name(it)) }

    // Whether a language server says what follows from another path for what is at [path], as TypeScript's and Rust's do.
    private fun serverKnows(path: String): Boolean = languages.tellsRenames(filesFor(path))

    // What a language server wants changed, by path, and the text of the open files that it said it of.
    private class ServerChanges(val edits: Map<String, List<TextEdit>>, val texts: Map<String, Rope>, val problem: String?)

    // Asks the language servers what the code must say after [moves], which are still to come. A
    // server that takes long or fails does not keep the files from moving.
    private suspend fun askServers(moves: List<Pair<String, String>>): ServerChanges? {
        val files = moves.flatMap { filesFor(it.first) }
        if (!languages.tellsRenames(files)) return null
        note("Asking what has to change…", stays = true)
        val texts = HashMap<String, Rope>()
        for ((path, editor) in editors) if (editor.path == path && !editor.loading && !editor.isNoText) texts[path] = editor.code.document.rope
        val edit = try {
            withTimeoutOrNull(SERVER_WAIT_MILLIS) { languages.willRename(moves, files) } ?: return ServerChanges(emptyMap(), texts, "The language server did not answer")
        } catch (failure: LspException) {
            return ServerChanges(emptyMap(), texts, failure.message)
        } finally {
            codeNote = null
        }
        val edits = LinkedHashMap<String, List<TextEdit>>()
        for ((uri, changes) in edit.changes) editedPath(uri)?.takeIf { !MovedCode.reads(PathText.name(it)) }?.let { edits[it] = changes }
        return ServerChanges(edits, texts, if (edit.skipped > 0) "The language server wanted more than the editor can do" else null)
    }

    // Makes [changes] in the files, which are where [moves] put them by now.
    private suspend fun followServers(changes: ServerChanges, moves: List<Pair<String, String>>) {
        var changed = 0
        val left = LeftAlone()
        left.problem = changes.problem
        for ((before, edits) in changes.edits) {
            val path = moves.firstNotNullOfOrNull { (from, to) -> PathText.moved(before, from, to) } ?: before
            val name = PathText.name(path)
            try {
                val editor = editors[path]?.takeIf { it.path == path && !it.loading && !it.isNoText }
                if (editor != null) {
                    val rope = editor.code.document.rope
                    // The places are in the text that the server was asked about.
                    if (rope !== changes.texts[before]) error("it was changed meanwhile")
                    val (ranges, texts) = rangesOf(rope, edits)
                    editor.code.change(ranges.mapIndexed { i, range -> TextChange(range.first, range.last + 1, texts[i]) })
                    changed++
                } else if (editOnDisk(path, edits, left)) {
                    changed++
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                left.problem = "$name: ${failure.message}"
            }
        }
        symbolsStale = true
        tabsChanged++
        val said = left.said()
        note(if (said.isNotEmpty()) "Could not change every import$said" else if (changed == 0) "No import had to change" else "Changed imports in ${count(changed, "file")}")
    }

    private fun isPackaged(path: String): Boolean = path.endsWith(".kt") || path.endsWith(".java")

    // Held while the code follows a move: the next one starts from what the files say after it.
    private val codeFollows = Mutex()

    // What became of the code after a move, for a moment in the status bar.
    private var codeNote: String? by state(null)
    private var forgetsNote: Job? = null

    private fun note(text: String, stays: Boolean = false) {
        forgetsNote?.cancel()
        codeNote = text
        forgetsNote = if (stays) null else launch {
            delay(NOTE_MILLIS)
            codeNote = null
        }
    }

    // Changes the packages, imports and includes that [moves] mean, in the files that are open
    // and in those that are not. The files are there already.
    private suspend fun followCode(moves: List<Pair<String, String>>) = codeFollows.withLock {
        index.scan()
        indexStale = false
        indexed++
        if (moves.none { (_, to) -> hasCode(to) }) return@withLock
        note("Changing packages and imports…", stays = true)
        fun before(path: String): String = moves.firstNotNullOfOrNull { (from, to) -> PathText.moved(path, to, from) } ?: path
        fun open(path: String): EditorView? = editors[path]?.takeIf { it.path == path && !it.loading && !it.isNoText }
        val sources = index.files.filter { MovedCode.reads(it.name) }
        // Here on the window's thread, which the editors belong to; the files are read off it.
        val texts = sources.readAtOnce { file -> textOf(file.path)?.let { CodeFile(before(file.path), it) } }.filterNotNull()
        val moved = withContext(Dispatchers.Default) { MovedCode.of(texts, moves) }
        if (moved.isEmpty) {
            codeNote = null
            return@withLock
        }
        val wanted = withContext(Dispatchers.Default) { texts.filter { moved.changes(it.path, it.rope).isNotEmpty() } }
        var changed = 0
        var refused: String? = null
        for (file in wanted) {
            val path = moves.firstNotNullOfOrNull { (from, to) -> PathText.moved(file.path, from, to) } ?: file.path
            try {
                val editor = open(path)
                if (editor != null) {
                    editor.code.change(moved.changes(file.path, editor.code.document.rope))
                } else {
                    // Read again: it may have changed since, and what is written is the whole file.
                    val before = fs.readRope(path)
                    if (before.isDamaged) error("it is not UTF-8")
                    var rope = before.rope
                    for (change in moved.changes(file.path, rope).reversed()) rope = rope.replace(change.start, change.end, change.text)
                    fs.write(path, rope.toString())
                }
                changed++
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                refused = "${PathText.name(path)}: ${failure.message}"
            }
        }
        symbolsStale = true
        tabsChanged++
        note(if (refused != null) "Could not change every import. $refused" else if (changed == 0) "No import had to change" else "Changed packages and imports in ${count(changed, "file")}")
    }

    // Gives everything in [moves] its new path, one after the other, and with [code] changes what
    // other files say of it. Where one is refused those before it have moved: what they mean is
    // done, the mover asks on about the rest, and the refusal goes on. Returns where they are.
    private suspend fun rename(moves: List<Pair<String, String>>, code: Boolean): List<String> {
        // A move before this one is still being followed.
        codeFollows.withLock { }
        val asked = if (code) askServers(moves) else null
        val done = ArrayList<Pair<String, String>>()
        try {
            for (move in moves) {
                rename(move.first, move.second)
                done += move
            }
        } finally {
            if (done.isNotEmpty()) {
                if (done.size < moves.size) mover?.only(moves.drop(done.size).map { it.first })
                tabsChanged++
                filesChanged { for ((from, to) in done) tree.moved(from, to) }
                followGit()
                // In the same folder a Kotlin or Java file is in the same package.
                val means = done.filter { (from, to) -> PathText.parent(from) != PathText.parent(to) || !isPackaged(from) }
                // Where one did not move, what a server said of all of them is not true.
                val served = asked?.takeIf { done.size == moves.size }
                if (code && (means.isNotEmpty() || served != null)) launch {
                    try {
                        if (served != null) codeFollows.withLock { followServers(served, done) }
                        if (means.isNotEmpty()) followCode(means)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        note("The imports could not be changed: ${failure.message}")
                    }
                }
            }
        }
        return done.map { it.second }
    }

    // The tabs go along with what is renamed, with their unsaved changes and undo history.
    private suspend fun rename(from: String, to: String) {
        val open = openBelow(from)
        settled(open)
        fs.rename(from, to)
        for (path in open) {
            val now = PathText.moved(path, from, to) ?: continue
            val editor = editors.remove(path) ?: continue
            editors[now] = editor
            for (group in groupList) group.rename(path, now)
            liveSymbols.remove(path)
            tell(editor, now)
            editor.moved(now)
        }
        watchOpenFiles()
        history.moved(from, to)
        recent.moved(from, to)
        pathsOf.clear()
        fun <T> follow(closed: HashMap<String, T>) {
            for (path in closed.keys.toList()) PathText.moved(path, from, to)?.let { now -> closed.remove(path)?.let { closed[now] = it } }
        }
        follow(closedBookmarks)
        follow(closedBreakpoints)
        choice.moved(from, to)
    }

    /** Deletes what [deleting] asks about and closes its tabs; the question stays where the disk refuses, and says why. */
    fun confirmDelete() {
        val paths = deleting.ifEmpty { return }
        changeFiles({ deleteProblem = it }) {
            val gone = ArrayList<String>()
            try {
                for (path in paths) {
                    delete(path)
                    gone += path
                }
            } finally {
                if (gone.isNotEmpty()) {
                    val parents = gone.mapTo(LinkedHashSet()) { PathText.parent(it) ?: root }
                    // Where the disk refused one, the question goes on about it and those after it.
                    val left = paths.drop(gone.size)
                    if (left.isEmpty()) selected = files.activePath ?: parents.first().takeIf { PathText.isInside(it, root) } else choice.all(left)
                    deleting = left
                    filesChanged { for (parent in parents) tree.reload(parent) }
                }
            }
        }
    }

    private suspend fun delete(path: String) {
        settled(openBelow(path))
        fs.delete(path)
        for (gone in openBelow(path)) {
            val group = groupList.indexOfFirst { gone in it.paths }
            if (group >= 0) drop(groupList[group].paths.indexOf(gone), group)
        }
        history.forget(path)
        recent.remove(path)
        for (closed in listOf(closedBookmarks, closedBreakpoints)) closed.keys.removeAll { it == path || PathText.isInside(it, path) }
        tree.forget(path)
    }

    private fun changeFiles(refused: (String) -> Unit, work: suspend () -> Unit) {
        if (changingFiles) return
        changingFiles = true
        launch {
            try {
                work()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                refused(failure.message ?: failure::class.simpleName ?: "The disk refused")
            } finally {
                changingFiles = false
            }
        }
    }

    // The tree follows at once, not only when the folder's watcher speaks. Nothing went wrong
    // on the disk when only this listing fails: the tree says so itself.
    private suspend fun filesChanged(follow: suspend () -> Unit) {
        indexStale = true
        symbolsStale = true
        try {
            follow()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            problem = failure.message ?: "Could not list $root"
        }
        // One of the files made, renamed or deleted may have described a language.
        if (foundLanguages.files.isNotEmpty()) readLanguages()
        rows = tree.rows
    }

    /** Applies [settings] to every open editor and those opened later. */
    fun changeSettings(settings: EditorSettings) {
        if (settings == this.settings) return
        this.settings = settings
        for ((path, editor) in editors) apply(settings, editor, path)
        terminals?.fontSize = settings.fontSize
        commits?.follow(settings)
        onSettingsChange?.invoke(settings)
    }

    private fun apply(settings: EditorSettings, editor: EditorView, path: String) {
        editor.code.fontSize = settings.fontSize
        editor.tabSize = settings.tabSize
        editor.autoSave = settings.autoSave
        editor.pageSide = settings.pageSide
        editor.hints = settings.hints
        editor.code.stickyLines = settings.stickyLines
        editor.wraps = settings.wraps(path)
    }

    /** Lists the declarations of the file in front, as Ctrl+F12 does; nothing without a file. */
    fun openStructure() {
        if (activeEditor == null) return
        structureQuery = ""
        structureOpen = true
        goToFileOpen = false
        goToSymbolOpen = false
        paletteOpen = false
    }

    /**
     * Opens Find in Files in the tool window under the editors, or over the whole of a phone's
     * screen, as Ctrl+Shift+F does, looking for the selection in front, or the word at the
     * caret, or what it looked for last.
     */
    fun openFindInFiles() = openFindTool(replace = false)

    /** Opens Find in Files with a field for what replaces each match, as Ctrl+Shift+R does. */
    fun openReplaceInFiles() = openFindTool(replace = true)

    // Looks for [text], or where that is not given for what the caret is on.
    private fun openFindTool(replace: Boolean, text: String? = null) {
        replacing = replace && !fs.isReadOnly(root)
        replaced = null
        val code = activeEditor?.code
        if (text != null) {
            findQuery = findQuery.copy(text = text)
        } else if (code != null && !activeEditor!!.loading) {
            val doc = code.document
            val sel = doc.primary
            val text = if (!sel.isEmpty) doc.textOf(sel) else doc.wordAt(sel.head).let { (a, b) -> doc.rope.substring(a, b) }
            if (text.isNotBlank() && '\n' !in text) findQuery = findQuery.copy(text = text)
        }
        findField.focusAnew()
        showPlaces(BottomTool.Find, null)
        findInFiles(findQuery)
    }

    /**
     * Looks for [query] in every file of the project, open files as they are in their editors:
     * at once, or with [typed] once the typing rests for a moment.
     */
    fun findInFiles(query: SearchQuery, typed: Boolean = false) {
        findQuery = query
        replaced = null
        findJob?.cancel()
        if (query.text.isEmpty()) {
            findResult = null
            leaveFindPlaces()
            finding = false
            findWaits = false
            return
        }
        finding = true
        findWaits = typed
        val open = openTexts()
        findJob = launch {
            // Typing goes on: look once it rests. A search that was asked for starts now.
            if (typed) delay(FIND_DELAY_MILLIS)
            findWaits = false
            val files = indexedFiles().filter { fs.isNear(it.path) }
            val read = ProjectSearch.reading(fs, query)
            val result = withContext(fs.readsOn) {
                ProjectSearch.search(files, query, { path -> open[path]?.toString() ?: read(path) })
            }
            findResult = result
            if (findEdits) showFindPlaces(result)
            finding = false
        }
    }

    // Whether the search that runs still waits for the typing to rest.
    private var findWaits = false

    // Enter in the field: looks now for what was typed, instead of when the typing rests.
    private fun findNow() {
        if (findWaits) findInFiles(findQuery)
    }

    // What a search through the whole project reads.
    private fun nearFiles(): List<FileIndex.File> = index.files.filter { fs.isNear(it.path) }

    // Said where such a search leaves files out, which would look like an answer about all of them.
    private fun leftOut(): String? {
        indexed
        val all = index.files
        val near = all.count { fs.isNear(it.path) }
        return if (near == all.size) null else "Only the ${count(near, "file")} opened so far of ${all.size} can be searched: the others are read from the server when they are opened."
    }

    /** Has the Find tool window show the matches as text to edit, or as a list again. */
    fun toggleFindEdits() {
        findEdits = !findEdits
        if (!findEdits) return leaveFindPlaces()
        val result = findResult ?: return
        launch {
            showFindPlaces(result)
            findPlaces?.code?.focus?.focus()
        }
    }

    // Reads the places of [result] and shows them in the one editor there is for them.
    private suspend fun showFindPlaces(result: ProjectSearchResult) {
        val open = openTexts()
        val places = withContext(Dispatchers.Default) {
            val texts = HashMap<String, Rope>()
            for (file in result.files.take(Excerpts.MOST)) {
                val path = file.file.path
                (open[path] ?: fs.readIfText(path)?.let { Rope.of(it) })?.let { texts[path] = it }
            }
            Excerpts.of(result.files) { texts[it] }
        }
        // Another search, or the list, was asked for meanwhile.
        if (!findEdits || findResult !== result) return
        val editor = findPlaces ?: PlacesEditor(
            editorOf = { path -> editors[path]?.takeIf { it.path == path || it.loading } },
            borrow = { path ->
                makeEditor(path).also {
                    // There is no tab to save it from.
                    it.autoSave = true
                    editors[path] = it
                    watchOpenFiles()
                }
            },
            giveBack = { paths -> for (path in paths) giveBack(path) },
            say = { note(it) },
        ).also {
            it.code.onOpenPlace = { path, offset -> openFound(path, offset, 0) }
            findPlaces = it
        }
        editor.code.fontSize = settings.fontSize
        editor.code.search = result.query
        editor.show(places)
    }

    private fun openFound(path: String, offset: Int, length: Int) = leaveList(path) { openAt(path, offset, length) }

    private fun leaveFindPlaces() {
        findPlaces?.show(null)
        findPlaces = null
    }

    // Closes the editor of a file that has no tab once its changes are written.
    private fun giveBack(path: String) {
        val editor = editors[path] ?: return
        launch {
            while (editor.loading) delay(FILES_WAIT_MILLIS)
            editor.saveUnasked()
            while (editor.isSaving) delay(FILES_WAIT_MILLIS)
            val isUsed = editors[path] !== editor || groupList.any { path in it.paths } || findPlaces?.places?.paths?.contains(path) == true
            if (isUsed) return@launch
            // What could not be written is not lost: its tab says why.
            if (editor.isModified) open(path) else dropEditor(path)
        }
    }

    /**
     * Replaces every match of [findQuery] in the project with [replaceWith]: in an open file
     * in its editor, as one step that undo takes back, and in any other file on disk, as
     * IntelliJ does. A file that is not open and not UTF-8 stays as it is and is named. Looks
     * again afterwards, so the list shows what is left.
     */
    fun replaceAllInFiles() {
        val query = findQuery
        val replacement = replaceWith
        if (query.pattern == null || fs.isReadOnly(root)) return
        findJob?.cancel()
        finding = true
        findJob = launch {
            val files = index.files
            // Every match, not only the ones the list shows.
            val open = HashMap<String, Rope>()
            for ((path, editor) in editors) if (!editor.loading && editor.path == path) open[path] = editor.code.document.rope
            val read = ProjectSearch.reading(fs, query)
            val result = withContext(fs.readsOn) {
                ProjectSearch.search(files, query, { path -> open[path]?.toString() ?: read(path) }, limit = Int.MAX_VALUE)
            }
            var matches = 0
            var changed = 0
            val spared = ArrayList<String>()
            for (file in result.files) {
                val editor = editors[file.file.path]?.takeIf { !it.loading && it.path == file.file.path }
                val count = if (editor != null) {
                    Search.replaceAll(editor.code.document, query, replacement).also { editor.code.refresh() }
                } else {
                    try {
                        val before = fs.readRope(file.file.path)
                        if (before.isDamaged) {
                            // Written back, every character that could not be read would be lost.
                            spared += file.file.relative
                            0
                        } else {
                            val (text, count) = ProjectSearch.replaceIn(before.rope.toString(), query, replacement)
                            if (count > 0) fs.write(file.file.path, text)
                            count
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        problem = "Could not replace in ${file.file.relative}: ${failure.message}"
                        0
                    }
                }
                matches += count
                if (count > 0) changed++
            }
            findInFiles(query)
            replaced = "Replaced ${count(matches, "match")} in ${count(changed, "file")}" + leftAlone("Not UTF-8", spared)
        }
    }

    // What is said of the files that were left alone, and [why]: the first few by name, there may be hundreds.
    private fun leftAlone(why: String, files: List<String>): String {
        if (files.isEmpty()) return ""
        val more = files.size - SPARED_NAMED
        return ". $why and left as ${if (files.size == 1) "it is" else "they are"}: " + files.take(SPARED_NAMED).joinToString() + if (more > 0) " and $more more" else ""
    }

    // The texts of the open files as they are now, for a search on another thread.
    private fun openTexts(): Map<String, Rope> {
        val open = HashMap<String, Rope>()
        for ((path, editor) in editors) if (!editor.loading && editor.path == path) open[path] = editor.code.document.rope
        return open
    }

    // The files of the project, listed again where something changed since the last time.
    private suspend fun indexedFiles(): List<FileIndex.File> {
        // Somebody lists them right now: that list is this one's too.
        listingFiles?.join()
        if (indexStale || index.files.isEmpty()) {
            indexStale = false
            // In a job of its own: who asked may give up (the next letter of a search was typed),
            // and half a list would then pass for the whole one.
            val job = launch {
                try {
                    index.scan()
                } catch (cancelled: CancellationException) {
                    indexStale = true
                    throw cancelled
                } catch (failure: Exception) {
                    problem = failure.message ?: "Could not list $root"
                }
                indexed++
            }
            listingFiles = job
            job.join()
        }
        return index.files
    }

    private var listingFiles: Job? = null
    private var listsAhead: Job? = null

    // Lists the project's files once nothing changes any more, before somebody asks: Find in Files,
    // Go to File and the others then start with the list made. Not where every folder is a
    // request to another machine.
    private fun listAhead() {
        if (!fs.isNear(root)) return
        listsAhead?.cancel()
        listsAhead = launch {
            delay(LIST_AHEAD_MILLIS)
            indexedFiles()
        }
    }

    /** Opens the file at [path] with the [length] characters at [offset] selected, as a jump that Back returns from. */
    fun openAt(path: String, offset: Int, length: Int = 0) {
        currentPlace()?.let { history.jumped(it, Place(path, offset)) }
        open(path, record = false)
        editors[path]?.revealOffset(offset, length)
    }

    // Puts the focus into the code of the file in front, as IntelliJ does when a row of a tool
    // window is opened: the keys after the jump are the editor's. A file that shows with the
    // next frame gets it then.
    internal fun focusCode() {
        activeEditor?.focus()
    }

    /** Lists the files opened lately, as Ctrl+E does. */
    fun openRecent() {
        recentQuery = ""
        recentOpen = true
        goToFileOpen = false
        goToSymbolOpen = false
        paletteOpen = false
    }

    /** The marked lines of the project's files, open or not, file by file. */
    fun bookmarks(): List<FileBookmark> {
        val all = closedBookmarks + editors.mapValues { (_, editor) -> editor.bookmarks() }
        return all.keys.sorted().flatMap { path -> all.getValue(path).map { FileBookmark(path, it) } }
    }

    /** Lists the marked lines, as Shift+F11 does. */
    fun openBookmarks() {
        bookmarkQuery = ""
        bookmarksOpen = true
        goToFileOpen = false
        goToSymbolOpen = false
        paletteOpen = false
    }

    /** Opens the file of [bookmark] and puts the caret on its line; a jump that Back returns from. */
    fun goTo(bookmark: FileBookmark) {
        currentPlace()?.let { history.jumped(it, Place(bookmark.path)) }
        open(bookmark.path, record = false)
        editors[bookmark.path]?.revealBookmark(bookmark.mark)
    }

    /** Takes the mark of [bookmark] away, as Delete does in the list. */
    fun remove(bookmark: FileBookmark) {
        val left = (editors[bookmark.path]?.bookmarks() ?: closedBookmarks[bookmark.path].orEmpty()) - bookmark.mark
        val editor = editors[bookmark.path]
        if (editor != null) editor.restoreBookmarks(left)
        else if (left.isEmpty()) closedBookmarks.remove(bookmark.path)
        else closedBookmarks[bookmark.path] = left
        tabsChanged++
    }

    /** Asks for a line to go to in the file in front, as Ctrl+G does. */
    fun openGoToLine() {
        val code = activeEditor?.code ?: return
        val doc = code.document
        val line = doc.rope.lineOf(doc.primary.head)
        lineQuery = "${line + 1}:${doc.primary.head - doc.rope.lineStart(line) + 1}"
        goToLineOpen = true
        paletteOpen = false
    }

    /** The recent files Ctrl+E lists for what was typed: all but the one in front, the latest first, or the best matches. */
    fun recentMatches(): List<FileMatch> {
        val front = files.activePath
        val prefix = root.trimEnd('/', '\\') + "/"
        val listed = recent.paths.filter { it != front }.map { FileIndex.File(it, it.removePrefix(prefix)) }
        if (recentQuery.isBlank()) return listed.map { FileMatch(it, 0, IntArray(0)) }
        return FileSearch.find(recentQuery, listed)
    }

    /** Opens the go-to-file search, listing the project the first time and after changes. */
    fun openGoToFile() {
        goToQuery = ""
        goToFileOpen = true
        everywhereOpen = false
        goToSymbolOpen = false
        paletteOpen = false
        indexProject()
    }

    // Lists every file of the project, the first time and after changes, for go-to-file and
    // for the folders the phone's switcher shows.
    private fun indexProject() {
        if (indexStale) {
            indexStale = false
            launch {
                try {
                    index.scan()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    problem = failure.message ?: "Could not list $root"
                }
                indexed++
            }
        }
    }

    /**
     * Opens the search for a declaration of the project by its name: every one (IntelliJ's Go to
     * Symbol), or with [classes] only classes, interfaces, objects and enums (Go to Class). The
     * project's files are read for it the first time and after changes.
     */
    fun openGoToSymbol(classes: Boolean = false) {
        // The other of the two asked for while one is open keeps what was typed.
        if (!goToSymbolOpen) symbolQuery = ""
        symbolClassesOnly = classes
        goToSymbolOpen = true
        goToFileOpen = false
        paletteOpen = false
        structureOpen = false
        recentOpen = false
        everywhereOpen = false
        readSymbols()
    }

    // Reads the declarations of the project's files, the first time and after changes.
    private fun readSymbols() {
        if (!symbolsStale || symbolJob?.isActive == true) return
        symbolsStale = false
        symbolsListing = true
        // The texts of the open files as they are now, taken on the UI thread.
        val open = HashMap<String, Rope>()
        for ((path, editor) in editors) if (!editor.loading && editor.path == path) open[path] = editor.code.document.rope
        symbolJob = launch {
            try {
                if (indexStale || index.files.isEmpty()) {
                    indexStale = false
                    index.scan()
                    indexed++
                }
                val files = nearFiles()
                projectSymbols = withContext(fs.readsOn) {
                    ProjectSymbols.scan(files) { path -> open[path] ?: Rope.of(fs.read(path)) }
                }
            } catch (cancelled: CancellationException) {
                symbolsStale = true
                throw cancelled
            } catch (failure: Exception) {
                symbolsStale = true
                problem = failure.message ?: "Could not list $root"
            } finally {
                symbolsListing = false
            }
            symbolsListed++
        }
    }

    /** Types [query] into the search for a declaration, as a test or a person does. */
    fun searchSymbol(query: String) {
        symbolQuery = query
    }

    /** What the search for a declaration finds for what was typed, best first. */
    fun symbolMatches(): List<SymbolMatch> = symbolsFor(symbolQuery, symbolClassesOnly, 30)

    private fun symbolsFor(query: String, classes: Boolean, limit: Int): List<SymbolMatch> {
        symbolsListed
        if (query.isBlank()) return emptyList()
        return ProjectSymbols.find(query, allSymbols(), classes = classes, limit = limit)
    }

    // The declarations of the project as they are now: read from disk, and from the editors
    // for the files that are open.
    private fun allSymbols(): List<ProjectSymbol> {
        // An open file's declarations are the ones of its editor, unsaved changes included.
        val prefix = root.trimEnd('/', '\\') + "/"
        val live = ArrayList<ProjectSymbol>()
        val open = HashSet<String>()
        for ((path, editor) in editors) {
            if (editor.loading || editor.path != path) continue
            open.add(path)
            val rope = editor.code.document.rope
            val kept = liveSymbols[path]
            val symbols = if (kept != null && kept.first === rope) kept.second else {
                val file = FileIndex.File(path, path.removePrefix(prefix))
                (if (ProjectSymbols.reads(file.name)) ProjectSymbols.of(file, rope) else emptyList()).also { liveSymbols[path] = rope to it }
            }
            live.addAll(symbols)
        }
        return if (open.isEmpty()) projectSymbols else projectSymbols.filter { it.file.path !in open } + live
    }

    // The text of [path]: the editor's while the file is open, else the disk's.
    private suspend fun textOf(path: String): Rope? {
        editors[path]?.takeIf { it.path == path && !it.loading }?.let { return it.code.document.rope }
        return try {
            Rope.of(fs.read(path))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            null
        }
    }

    /**
     * The declarations named [name] that the project's own outline knows, for an editor
     * without a language server ([CodeView.declared]): those of the file [from] first, then
     * classes, then the rest in the order of their paths.
     */
    suspend fun declarationsOf(name: String, from: String): List<Declared> {
        readSymbols()
        symbolJob?.join()
        val named = allSymbols().filter { it.name == name }
            .sortedWith(compareBy<ProjectSymbol>({ it.file.path != from }, { !it.isClass }, { it.file.relative }, { it.offset }))
        val out = ArrayList<Declared>()
        for (symbol in named.take(MAX_DECLARATIONS)) {
            val text = textOf(symbol.file.path) ?: continue
            if (symbol.offset > text.length) continue
            val range = LspRange(text.positionOf(symbol.offset), text.positionOf(minOf(text.length, symbol.offset + name.length)))
            val where = listOfNotNull(kindName(symbol.kind), symbol.container?.let { "in $it" }).joinToString(" ") + " · " + symbol.file.relative
            out += Declared(symbol.file.path == from, symbol.offset, LspLocation(languages.uriOf(symbol.file.path), range), where, QuickDoc.of(text, symbol.offset, isPython = Tokenizer.forFile(symbol.file.name) === PythonTokenizer))
        }
        return out
    }

    /** Where the word [name] is written in the project's files and means what is called so, for Find Usages without a language server ([CodeView.written]). */
    suspend fun writtenIn(name: String): List<LspLocation> {
        if (indexStale || index.files.isEmpty()) {
            indexStale = false
            index.scan()
            indexed++
        }
        val files = nearFiles()
        val open = HashMap<String, Rope>()
        for ((path, editor) in editors) if (!editor.loading && editor.path == path) open[path] = editor.code.document.rope
        val result = withContext(fs.readsOn) {
            val read = ProjectSearch.reading(fs, ProjectSearch.nameQuery(name))
            ProjectSearch.named(files, name, { path -> open[path]?.toString() ?: read(path) }, limit = MAX_OWN_USAGES)
        }
        val out = ArrayList<LspLocation>()
        for (file in result.files) {
            val uri = languages.uriOf(file.file.path)
            for (hit in file.hits) {
                out += LspLocation(uri, LspRange(LspPosition(hit.line, hit.column), LspPosition(hit.line, hit.column + name.length)))
            }
        }
        return out
    }

    // The names of the files besides [but] in whose code a call of [function] says its [parameter].
    private suspend fun sayingIn(function: String, parameter: String, but: String): List<String> {
        val language = Tokenizer.forFile(PathText.name(but))
        val found = writtenIn(function).mapTo(LinkedHashSet()) { languages.pathOf(it.uri) }
        val open = HashMap<String, Rope>()
        for ((path, editor) in editors) if (!editor.loading && editor.path == path) open[path] = editor.code.document.rope
        return withContext(Dispatchers.Default) {
            found.filterNotNull().filter { path ->
                if (path == but || Tokenizer.forFile(PathText.name(path)) != language) return@filter false
                val rope = open[path] ?: fs.readIfText(path)?.let { Rope.of(it) } ?: return@filter false
                parameter in rope.toString() && RenameLocal(Highlighter(rope, language)).says(function, parameter)
            }.map { PathText.name(it) }
        }
    }

    /**
     * Opens Search Everywhere on [tab], as a double Shift does: one field for classes, files,
     * symbols and commands. The project's files are listed and read for it as Go to File and
     * Go to Symbol do. Asked for again while it is open, it goes on to the next tab.
     */
    fun openSearchEverywhere(tab: SearchTab? = null) {
        if (everywhereOpen) {
            everywhereTab = tab ?: SearchTab.entries[(everywhereTab.ordinal + 1) % SearchTab.entries.size]
            return
        }
        everywhereQuery = ""
        everywhereTab = tab ?: SearchTab.All
        everywhereOpen = true
        goToFileOpen = false
        goToSymbolOpen = false
        paletteOpen = false
        structureOpen = false
        recentOpen = false
        indexProject()
        readSymbols()
    }

    /** Types [query] into Search Everywhere, as a test or a person does. */
    fun searchEverywhere(query: String) {
        everywhereQuery = query
    }

    /** Shows [tab] of Search Everywhere, as Tab and a click on its title do. */
    fun showSearchTab(tab: SearchTab) {
        everywhereTab = tab
    }

    /**
     * What Search Everywhere lists for what was typed on the tab that shows. All has a few of
     * each kind, classes first; a tab of its own has more. Without a query, All and Files
     * list the files opened lately. [window] is asked which commands can run now.
     */
    fun everywhereHits(window: Window?): List<EverywhereHit> {
        val query = everywhereQuery.trim()
        val tab = everywhereTab
        val out = ArrayList<EverywhereHit>()
        val each = if (tab == SearchTab.All) EVERYWHERE_EACH else EVERYWHERE_ALONE
        if (query.isEmpty()) {
            if (tab == SearchTab.All || tab == SearchTab.Files) {
                val prefix = root.trimEnd('/', '\\') + "/"
                val front = files.activePath
                for (path in recent.paths) {
                    if (path == front || out.size >= each) continue
                    out += EverywhereHit.File(FileMatch(FileIndex.File(path, path.removePrefix(prefix)), 0, IntArray(0)), recent = true)
                }
            }
            return out
        }
        if (tab == SearchTab.All || tab == SearchTab.Classes) {
            for (match in symbolsFor(query, classes = true, limit = each)) out += EverywhereHit.Symbol(match, classLike = true)
        }
        if (tab == SearchTab.All || tab == SearchTab.Files) {
            indexed
            for (match in FileSearch.find(query, index.files, limit = each)) out += EverywhereHit.File(match)
        }
        if (tab == SearchTab.All || tab == SearchTab.Symbols) {
            // On All the classes are listed above already.
            val found = symbolsFor(query, classes = false, limit = if (tab == SearchTab.All) each * 4 else each)
            var taken = 0
            for (match in found) {
                if (tab == SearchTab.All && match.symbol.kind.isClassLike()) continue
                if (taken++ >= each) break
                out += EverywhereHit.Symbol(match, classLike = false)
            }
        }
        if ((tab == SearchTab.All || tab == SearchTab.Actions) && window != null) {
            val from = window.focusBehindPopovers
            val candidates = LinkedHashSet<Action>()
            for (binding in Kpui.keymap.bindings) binding.action?.let { candidates.add(it) }
            candidates.addAll(listOf(Unsplit, ReloadProject, RestartLanguageServer, CloseProject, DescribeLanguage, UserLanguages))
            candidates.remove(SearchEverywhere)
            val letters = query.filterNot { it.isWhitespace() }
            val scored = ArrayList<EverywhereHit.Command>()
            for (action in candidates) {
                if (!window.isActionAvailable(action, from)) continue
                val (score, positions) = FileSearch.matchText(letters, action.label) ?: continue
                scored += EverywhereHit.Command(action, score, positions, window.keyBindingsFor(action, from).firstOrNull()?.label())
            }
            scored.sortByDescending { it.score }
            out.addAll(scored.take(each))
        }
        return out
    }

    private fun SymbolKind.isClassLike(): Boolean =
        this == SymbolKind.Class || this == SymbolKind.Interface || this == SymbolKind.Object || this == SymbolKind.Enum

    /** Types [query] into the go-to-file search, as a test or a person does. */
    fun searchFile(query: String) {
        goToQuery = query
    }

    /** What go-to-file finds for what was typed, best first. */
    fun fileMatches(): List<FileMatch> {
        indexed
        return FileSearch.find(goToQuery, index.files, limit = 30)
    }

    override fun render(): Element {
        loadOnce()
        val look = settings.appearance
        // The look chosen in the settings, or the one around the view (the system's).
        if (look == Appearance.System) return shell()
        val chosen = if (look == Appearance.Dark) Theme.dark() else Theme.light()
        // The shell is made inside: what it reads from the theme while it is made has to be the chosen one.
        return themed(chosen) {
            col(); sizeFull()
            add(shell())
        }
    }

    // Whether the last layout was the phone's.
    private var onPhone = false

    private fun shell(): Div {
        onPhone = windowSizeClass() == SizeClass.Compact
        if (onPhone) return phoneShell()
        val shown = rows
        val chosen = selected
        val listingProblem = problem
        val width = sidebarWidth
        val toolOpen = projectToolOpen
        val committing = commits?.takeIf { commitOpen }
        tabsChanged
        val root = surface()
        root.apply {
            col()
            keyContext(IdeKeys.CONTEXT)
            handleActions(this, phone = false)
            // Anywhere over the IDE: no pane has a use of its own for a dropped file yet.
            val dropped = onDropFiles
            if (dropped != null) onFileDrop { dropped(it.paths) }
            val closing = onCloseWindow
            if (closing != null) onCloseRequest { request ->
                val window = request.window
                if (closing { window.close() }) request.keepOpen()
            }
            val bottom = bottomTool
            if (mainMenu) menus(this)
            div {
                row(); flex1(); minH(0.px)
                toolStripe(this, toolOpen && committing == null)
                if (committing != null) {
                    splitPane(commitWidth, { commitWidth = it }, minSize = 220f, maxSize = 640f, first = {
                        child(committing)
                    }, second = {
                        mainArea(this, bottom)
                    })
                } else if (toolOpen) {
                    splitPane(width, { sidebarWidth = it }, minSize = 160f, maxSize = 640f, first = {
                        projectTool(this, shown, chosen, listingProblem)
                    }, second = {
                        mainArea(this, bottom)
                    })
                } else {
                    div { col(); flex1(); minW(0.px); mainArea(this, bottom) }
                }
            }
            child(status)
            branches?.let { child(it) }
            rewriter?.let { child(it) }
            mover?.let { child(it) }
            child(pull)
            commandPalette(paletteOpen, onClose = { paletteOpen = false }, paletteQuery, { paletteQuery = it },
                commands = listOf(SearchEverywhere, Unsplit, ReloadProject, RestartLanguageServer, CloseProject, DescribeLanguage, UserLanguages))
            searchEverywhere(this)
            goToFile(this)
            goToSymbol(this)
            fileStructure(this)
            recentFiles(this)
            bookmarkList(this)
            goToLine(this)
            namePrompt(this)
            deleteDialog(this)
            if (shells != null) runDialog(this)
            if (links != null) breakpointDialog(this)
            if (links != null) attachDialog(this)
            settingsDialog(this)
            serverDialog(this)
        }
        return root
    }

    // The commands of both layouts. A phone has no splits, and of the tool windows only those that
    // fill its screen (`phoneShell`): it leaves the rest out, and the command palette with it.
    private fun handleActions(root: Div, phone: Boolean) {
        root.apply {
            onAction<SaveFile> { activeEditor?.save() }
            onAction<CloseTab> { close(files.active) }
            onAction<NextTab> { files.cycle(); activate(files.active) }
            onAction<PreviousTab> { files.cycle(forward = false); activate(files.active) }
            onAction<SearchEverywhere> { openSearchEverywhere() }
            onAction<GoToFile> { openGoToFile() }
            onAction<GoToClass> { openGoToSymbol(classes = true) }
            onAction<GoToSymbol> { openGoToSymbol() }
            onAction<FileStructure> { openStructure() }
            onAction<GoToBracket> { editedCode?.jumpToBracket() }
            onAction<EditAction> { editedCode?.edit(it.command) }
            onAction<GoToLine> { openGoToLine() }
            onAction<RecentFilesAction> { openRecent() }
            onAction<ShowBookmarks> { openBookmarks() }
            onAction<NavigateBack> { goBack() }
            onAction<NavigateForward> { goForward() }
            onAction<LastEditLocation> { goToLastEdit() }
            onAction<ToggleCommandPalette> { paletteQuery = ""; paletteOpen = !paletteOpen; goToFileOpen = false; goToSymbolOpen = false; everywhereOpen = false }
            onAction<ToggleProjectTool> { if (phone) drawerOpen = !drawerOpen else toggleProjectTool() }
            onAction<OpenSettings> { settingsOpen = true }
            onAction<ZoomIn> { changeSettings(settings.zoom(1)) }
            onAction<ZoomOut> { changeSettings(settings.zoom(-1)) }
            onAction<ShowTodos> { toggleTodos() }
            onAction<FindInFilesAction> { openFindInFiles() }
            if (!fs.isReadOnly(this@IdeView.root)) onAction<ReplaceInFilesAction> { openReplaceInFiles() }
            if (activeEditor?.isNoText == false) onAction<CompareWithClipboard> { window.clipboardText?.takeIf { it.isNotEmpty() }?.let { compareWithClipboard(it) } }
            onAction<FindInFile> { activeEditor?.openFind() }
            if (!fs.isReadOnly(this@IdeView.root)) onAction<ReplaceInFile> { activeEditor?.openFind(replace = true) }
            onAction<ReloadProject> {
                indexStale = true
                symbolsStale = true
                listing(this@IdeView.root) { tree.reload() }
                followGit()
                readLanguages()
            }
            val served = files.activePath?.takeIf { languages.stateFor(it) != null }
            if (served != null) onAction<RestartLanguageServer> { languages.restart(served) }
            onAction<RenameSymbol> { activeEditor?.code?.startRename() }
            // Where files are only shown and written (a host from before, over the network) these commands are not there, so no menu offers them.
            if (managesFiles) {
                onAction<NewFile> { openNewFile() }
                onAction<DescribeLanguage> { openDescribeLanguage() }
                if (userLanguagesFile != null) onAction<UserLanguages> { openUserLanguages() }
                onAction<NewFolder> { openNewFolder() }
                if (changeables().isNotEmpty()) {
                    onAction<RenameFile> { openRenameFile() }
                    onAction<MoveFile> { openMoveFile() }
                    onAction<DeleteFile> { openDeleteFile() }
                }
            }
            val path = selected
            if (path != null) onAction<CopyPath> { window.clipboardText = choice.paths.joinToString("\n") }
            // Only where the host can ask for a path: the palette lists a command that has a handler.
            onOpenFolder?.let { ask -> onAction<OpenFolder> { ask() } }
            onOpenFile?.let { ask -> onAction<OpenFile> { ask() } }
            onOpenSsh?.let { ask -> onAction<OpenOverSsh> { ask() } }
            onCloseProject?.let { close -> onAction<CloseProject> { close() } }
            if (fs.history != null) {
                files.activePath?.let { file -> onAction<EarlierTexts> { openHistory(file) } }
                onAction<DeletedFiles> { openHistory(null) }
            }
            if (gitStatus != null && fs.git?.commits == true) {
                onAction<OpenCommit> { openCommit() }
                onAction<OpenBranches> { openBranches() }
                onAction<ToggleLog> { if (bottomTool == BottomTool.Log) hideLog() else openLog(log?.file) }
                files.activePath?.takeIf { hasHistory(it) }?.let { file ->
                    onAction<FileHistory> { openLog(file) }
                    // The names would take a third of a phone's lines.
                    if (!phone) onAction<ToggleAuthors> { toggleAuthors() }
                }
                onAction<PushCommits> { exchange(GitExchange.Push) }
                onAction<PullCommits> { exchange(GitExchange.Pull) }
                onAction<FetchCommits> { exchange(GitExchange.Fetch) }
            }
            // The menus of a wide window name them all and grey what cannot be asked; a phone's palette only lists what can.
            val code = activeEditor?.code
            if (!phone || served != null || languages.problems().isNotEmpty()) onAction<ToggleProblems> { toggleProblems() }
            if (!phone || code?.findsUsages == true) onAction<FindUsages> { activeEditor?.code?.findUsages() }
            if (!phone || code?.findsImplementations == true) onAction<GoToImplementation> { activeEditor?.code?.goToImplementation() }
            if (!phone || code?.findsTypes == true) onAction<GoToType> { activeEditor?.code?.goToType() }
            if (!phone || code?.findsCalls == true) onAction<ShowCallHierarchy> { activeEditor?.code?.showCallHierarchy() }
            if (!phone || code?.findsTypeHierarchy == true) onAction<ShowTypeHierarchy> { activeEditor?.code?.showTypeHierarchy() }
            if (!phone) {
                onAction<SplitRight> { splitRight() }
                onAction<Unsplit> { unsplit() }
                if (shells != null) {
                    onAction<ToggleTerminal> { toggleTerminal() }
                    onAction<NewTerminal> { openTerminal() }
                    if (path != null) onAction<OpenInTerminal> { openTerminal(folderOf(path)) }
                    onAction<RunAgain> { runAgain() }
                    onAction<RunAtCaret> { runAtCaret() }
                    onAction<EditRun> { editRun() }
                    if (links != null) handleDebugging(this)
                    // Without it the key is the terminal's, and the menu's entry is grey.
                    if (terminals?.stoppable != null) onAction<StopRun> { terminals?.stop() }
                    else debug?.takeIf { it.isAttached && it.state != null }?.let { tool -> onAction<StopRun> { tool.leave() } }
                }
            }
        }
    }

    /**
     * The layout of a phone (EM2): one file in full screen under a bar; the project in a drawer
     * that the bar's button or a swipe from the left edge opens; the open files in a sheet that
     * the file's name opens; settings in a sheet. What to commit, the log of Git and the lists of
     * places (Find in Files, usages, calls and types, problems) fill the screen while they are
     * open; Back returns from a place to its list. No tool windows else and no splits.
     */
    private fun phoneShell(): Div {
        val shown = rows
        val chosen = selected
        val listingProblem = problem
        tabsChanged
        val path = files.activePath
        val editor = path?.let { editors[it] }
        val root = surface()
        root.apply {
            col(); relative()
            keyContext(IdeKeys.CONTEXT)
            handleActions(this, phone = true)
            val committing = commits?.takeIf { commitOpen }
            val history = log?.takeIf { committing == null && bottomTool == BottomTool.Log }
            val earlier = past?.takeIf { committing == null && bottomTool == BottomTool.History }
            val toDo = todos?.takeIf { committing == null && bottomTool == BottomTool.Todos }
            val places = bottomTool?.takeIf { it.listsPlaces }
            val searching = committing == null && (bottomTool == BottomTool.Find || places != null)
            if (committing != null || history != null || earlier != null || toDo != null || searching) div {
                id("phoneGit")
                col(); flex1(); minW(0.px); minH(0.px)
                if (committing != null) {
                    onBack { if (committing.isComparing) committing.closeComparison() else closeCommit() }
                    child(if (committing.isComparing) committing.comparison else committing)
                } else if (history != null) {
                    onBack { history.back() }
                    child(if (history.shown != null) history.comparison else history)
                } else if (earlier != null) {
                    onBack { earlier.back() }
                    child(if (earlier.selected != null) earlier.comparison else earlier)
                } else if (toDo != null) {
                    onBack { hideTodos() }
                    child(toDo)
                } else {
                    onBack { bottomTool = null }
                    if (places != null) placesPage(this, places) else findPanel(this, phone = true)
                }
            } else phoneBar(this, editor, path)
            val own = comparison?.takeIf { committing == null && history == null && earlier == null && toDo == null && !searching }
            if (own != null) div {
                id("phoneComparison")
                col(); flex1(); minW(0.px); minH(0.px)
                onBack { closeComparison() }
                child(own)
            }
            if (committing == null && history == null && earlier == null && toDo == null && !searching && own == null) div {
                id("phoneEditor")
                col(); flex1(); minW(0.px); minH(0.px)
                val list = behind?.takeIf { it.path == path }
                if (list != null) onBack { returnToList(list) }
                if (editor != null) {
                    editor.notSaved?.takeIf { editor.isModified }?.let { notSaved(this, editor, it) }
                    child(editor)
                } else {
                    val palette = theme.palette
                    div {
                        col(); flex1(); center(); gap(6.px); px(24.px)
                        text("No file open") { color(palette.textMuted) }
                        text("Swipe from the left edge for the project, or search a file by its name") {
                            color(palette.textMuted); textSize(12.px); textCenter()
                        }
                    }
                }
            }
            edgeSwipe { drawerOpen = true }
            drawer(drawerOpen, onClose = { drawerOpen = false }) { projectDrawer(this, shown, chosen, listingProblem) }
            switcher(this)
            branches?.let { child(it) }
            rewriter?.let { child(it) }
            mover?.let { child(it) }
            child(pull)
            commandPalette(paletteOpen, onClose = { paletteOpen = false }, paletteQuery, { paletteQuery = it },
                commands = listOf(SearchEverywhere, ReloadProject, RestartLanguageServer, CloseProject, DescribeLanguage, UserLanguages))
            searchEverywhere(this)
            goToFile(this)
            goToSymbol(this)
            fileStructure(this)
            recentFiles(this)
            bookmarkList(this)
            goToLine(this)
            namePrompt(this)
            deleteDialog(this)
            settingsSheet(this)
            serverDialog(this)
        }
        return root
    }

    // Why the file in front is not saved, and what can be done about it: a phone has no status bar
    // that says so, and maybe no Ctrl+S.
    private fun notSaved(box: Div, editor: EditorView, why: String) {
        val palette = theme.palette
        box.div {
            id("notSaved")
            col(); shrink0(); pt(8.px); px(12.px)
            bg(palette.window); borderB(1.px); borderColor(palette.border)
            text(why) { textColor(palette.danger); textSize(13.px) }
            div {
                row(); justifyEnd(); gap(4.px)
                fun answer(key: String, name: String, take: () -> Unit) =
                    button(name, ButtonVariant.Ghost) { id(key); h(44.px); keepFocus(); onClick { take() } }
                if (editor.changedOnDisk) {
                    answer("keepMine", "Keep mine") { editor.save() }
                    answer("loadFromDisk", "Load from disk") { editor.reload() }
                } else {
                    answer("saveAnyway", "Save") { editor.save() }
                }
            }
        }
    }

    /** The bar over a phone's editor: the project, the file in front (which switches files), search and commands. */
    private fun phoneBar(box: Div, editor: EditorView?, path: String?) {
        val palette = theme.palette
        val name = editor?.fileName ?: path?.substringAfterLast('/')?.substringAfterLast('\\')
        val modified = editor?.isModified == true
        val count = groupList.sumOf { it.paths.size }
        box.div {
            id("phoneBar")
            row(); itemsCenter(); gap(2.px); h(52.px); px(4.px); shrink0()
            bg(palette.window); borderB(1.px); borderColor(palette.border)
            barButton(this, "Project", MENU_ICON) { drawerOpen = true }
            div {
                id("switch")
                row(); itemsCenter(); gap(6.px); flex1(); minW(0.px); h(44.px); px(8.px); rounded(8.px)
                cursorPointer(); keepFocus()
                role(Role.Button); label("Open files")
                active { bg(palette.surfacePressed) }
                text(name ?: rootName) { medium(); textSize(16.px); maxLines(1); ellipsis(); minW(0.px) }
                if (modified) div { id("modified"); w(7.px); h(7.px); shrink0(); roundedFull(); bg(palette.accent) }
                if (count > 1) text("$count") { textColor(palette.textMuted); textSize(12.px) }
                icon(Icons.ChevronDown) { size(16.px); stroke(2f); color(palette.textMuted) }
                onClick {
                    switcherOpen = true
                    indexProject()
                }
            }
            barButton(this, "Go to file", SEARCH_ICON) { openGoToFile() }
            barButton(this, "Commands", COMMANDS_ICON) { paletteQuery = ""; paletteOpen = true; goToFileOpen = false }
        }
    }

    // A button of the phone's bar: large enough for a finger, and it leaves the focus (and with
    // it the keyboard and what the command palette acts on) in the code.
    private fun barButton(box: Div, name: String, path: String, press: () -> Unit) {
        val palette = theme.palette
        box.div {
            id(name)
            w(44.px); h(44.px); center(); shrink0(); rounded(22.px); cursorPointer(); keepFocus()
            role(Role.Button); label(name)
            hover { bg(palette.surfaceHover) }
            active { bg(palette.surfacePressed) }
            icon(path) { size(22.px); stroke(1.75f); color(palette.text) }
            onClick { press() }
        }
    }

    /** The project in the phone's drawer: its name, the tree with rows for a finger, and the settings. */
    private fun projectDrawer(box: Div, shown: List<ProjectTree.Row>, chosen: String?, listingProblem: String?) {
        val palette = theme.palette
        box.apply {
            id("projectDrawer")
            label("Project")
            div {
                col(); gap(2.px); px(8.px); pt(4.px); shrink0()
                text(rootName) { semibold(); textSize(18.px); maxLines(1) }
                // A phone has no status bar that could name the branch.
                val branch = gitStatus?.branch
                if (branch == null || fs.git?.commits != true) {
                    text(branch ?: "Project") { maxLines(1); ellipsis(); textColor(palette.textMuted); textSize(12.px) }
                } else {
                    fun away(open: () -> Unit) {
                        drawerOpen = false
                        open()
                    }
                    div {
                        row(); itemsCenter(); gap(4.px)
                        div {
                            id("drawerBranch")
                            row(); itemsCenter(); gap(4.px); h(44.px); flex1(); minW(0.px); rounded(8.px); cursorPointer()
                            role(Role.Button); label("Branch $branch")
                            active { bg(palette.surfacePressed) }
                            text(branch) { maxLines(1); ellipsis(); minW(0.px); textColor(palette.textMuted) }
                            icon(Icons.ChevronDown) { size(14.px); shrink0(); stroke(2f); color(palette.textMuted) }
                            onClick { away { openBranches() } }
                        }
                        button("Commit", ButtonVariant.Ghost) { id("drawerCommit"); h(44.px); shrink0(); onClick { away { openCommit() } } }
                        button("Log", ButtonVariant.Ghost) { id("drawerLog"); h(44.px); shrink0(); onClick { away { openLog() } } }
                    }
                }
            }
            // Nor one that counts what the language servers found.
            val problems = problemsSummary(problemFiles())
            if (problems.isNotEmpty()) div {
                id("drawerProblems")
                row(); itemsCenter(); h(44.px); px(8.px); shrink0(); rounded(8.px); cursorPointer()
                role(Role.Button); label("Show problems: $problems")
                active { bg(palette.surfacePressed) }
                text(problems) { maxLines(1); ellipsis(); minW(0.px); textColor(palette.textMuted) }
                onClick { showPlaces(BottomTool.Problems, null) }
            }
            if (listingProblem != null) {
                div { p(8.px); text(listingProblem) { color(palette.danger) } }
            } else {
                val treeRows = shown.map { TreeRow(it.entry.path, it.entry.name, it.depth, it.entry.isDirectory, it.expanded) }
                projectTree(this) {
                    tree(
                        treeRows, chosen,
                        onSelect = { chooseRow(it, PHONE_ROW) },
                        onToggle = { toggle(it.key as String) },
                        onOpen = { openChosen() },
                        rowHeight = PHONE_ROW.px,
                        style = { flex1(); minH(0.px); trackFocus(treeFocus); choosesSeveral(this, PHONE_ROW) },
                        row = treeRow(),
                    )
                }
            }
            div {
                row(); gap(4.px); shrink0()
                onOpenFolder?.let { openFolder ->
                    button("Open folder", ButtonVariant.Ghost) {
                        onClick {
                            drawerOpen = false
                            openFolder()
                        }
                    }
                }
                onOpenFile?.let { openFile ->
                    button("Open file", ButtonVariant.Ghost) {
                        onClick {
                            drawerOpen = false
                            openFile()
                        }
                    }
                }
                onConnect?.let { connect ->
                    button("Computer", ButtonVariant.Ghost) {
                        onClick {
                            drawerOpen = false
                            connect()
                        }
                    }
                }
                button("Settings", ButtonVariant.Ghost) {
                    onClick {
                        drawerOpen = false
                        settingsOpen = true
                    }
                }
            }
        }
    }

    /** The open files of a phone, in a sheet: a tap brings one to the front, its cross closes it. */
    private fun switcher(box: Div) {
        val open = switcherOpen
        val front = files.activePath
        val entries = ArrayList<Triple<Int, Int, String>>()
        for ((group, files) in groupList.withIndex()) {
            for ((index, path) in files.paths.withIndex()) entries.add(Triple(group, index, path))
        }
        box.sheet(open, onClose = { switcherOpen = false }) {
            val palette = theme.palette
            id("switcher")
            label("Open files")
            text("Open files") { semibold(); textSize(16.px) }
            if (entries.isEmpty()) text("No file open") { textColor(palette.textMuted) }
            div {
                col(); maxH((windowSize().height * 0.6f).px); overflowYScroll()
                for ((group, index, path) in entries) {
                    val editor = editors[path]
                    val name = editor?.fileName ?: path.substringAfterLast('/').substringAfterLast('\\')
                    val folder = relativeOf(path)?.replace('\\', '/')?.substringBeforeLast('/', "") ?: ""
                    div {
                        id("open:$path")
                        row(); itemsCenter(); gap(8.px); h(52.px); pl(12.px); rounded(8.px); cursorPointer()
                        role(Role.MenuItem); label(name)
                        if (path == front) bg(palette.selection) else active { bg(palette.surfacePressed) }
                        div {
                            col(); flex1(); minW(0.px)
                            text(name) { maxLines(1); ellipsis() }
                            if (folder.isNotEmpty()) text(folder) { textColor(palette.textMuted); textSize(12.px); maxLines(1); ellipsis() }
                        }
                        if (editor?.isModified == true) div { w(7.px); h(7.px); shrink0(); roundedFull(); bg(palette.accent) }
                        div {
                            id("close:$path")
                            w(44.px); h(44.px); center(); shrink0(); rounded(22.px)
                            role(Role.Button); label("Close $name")
                            active { bg(palette.surfacePressed) }
                            icon(Icons.Close) { size(18.px); stroke(2f); color(palette.textMuted) }
                            onClick { close(index, group) }
                        }
                        onClick {
                            activate(index, group)
                            switcherOpen = false
                        }
                    }
                }
            }
            button("Go to file") {
                onClick {
                    switcherOpen = false
                    openGoToFile()
                }
            }
        }
    }

    /** The narrow stripe on the left with a button per tool window, as IntelliJ's new UI has. */
    private fun toolStripe(box: Div, projectOpen: Boolean) {
        val palette = theme.palette
        val settingsShown = settingsOpen
        box.div {
            id("stripe")
            col(); itemsCenter(); gap(4.px); w(36.px); py(6.px); shrink0()
            bg(palette.window); borderR(1.px); borderColor(palette.border)
            stripeButton(this, PROJECT_ICON, "Project (Alt+1)", projectOpen) { toggleProjectTool() }
            if (gitStatus != null && fs.git?.commits == true) {
                stripeButton(this, COMMIT_ICON, "Commit (${keysOf(OpenCommit)})", commitOpen) { if (commitOpen) closeCommit() else openCommit() }
            }
            // The project's name is over the tree; without the tree its menu hangs here.
            if (!projectOpen && opensProjects()) {
                val button = stripeButton(this, OPEN_ICON, "Open (${keysOf(OpenFolder)})", projectMenu == STRIPE_MENU) { projectMenu = STRIPE_MENU }
                projectMenu(button, STRIPE_MENU, Placement.RightStart)
            }
            spacer()
            stripeButton(this, PROBLEMS_ICON, "Problems (Alt+6)", bottomTool == BottomTool.Problems) {
                bottomTool = if (bottomTool == BottomTool.Problems) null else BottomTool.Problems
            }
            if (gitStatus != null && fs.git?.commits == true) {
                stripeButton(this, LOG_ICON, "Git log (${keysOf(ToggleLog)})", bottomTool == BottomTool.Log) {
                    if (bottomTool == BottomTool.Log) hideLog() else openLog()
                }
            }
            if (shells != null) {
                stripeButton(this, TERMINAL_ICON, "Terminal (Alt+F12)", bottomTool == BottomTool.Terminal) {
                    if (bottomTool == BottomTool.Terminal) hideTerminal() else showTerminal()
                }
            }
            if (usages != null) {
                stripeButton(this, USAGES_ICON, if (usages?.what == "usage") "Usages (Alt+F7)" else "Implementations (Ctrl+Alt+B)", bottomTool == BottomTool.Usages) {
                    bottomTool = if (bottomTool == BottomTool.Usages) null else BottomTool.Usages
                }
            }
            hierarchy?.let { tree ->
                stripeButton(this, HIERARCHY_ICON, if (tree.side.isOfTypes) "Types (${keysOf(ShowTypeHierarchy)})" else "Calls (${keysOf(ShowCallHierarchy)})", bottomTool == BottomTool.Hierarchy) {
                    bottomTool = if (bottomTool == BottomTool.Hierarchy) null else BottomTool.Hierarchy
                }
            }
            stripeButton(this, SETTINGS_ICON, "Settings (Ctrl+Alt+S)", settingsShown) { settingsOpen = true }
        }
    }

    // The tree and the commit have one place: the tree's button and key bring it back there.
    private fun toggleProjectTool() {
        if (commitOpen) {
            closeCommit()
            projectToolOpen = true
        } else {
            projectToolOpen = !projectToolOpen
        }
    }

    // A sign instead of a letter: "C" and "L" said nothing to whoever had not read the tooltip,
    // and the name stays what a screen reader and a test know the button by.
    private fun stripeButton(box: Div, path: String, name: String, on: Boolean, press: () -> Unit): Div {
        val palette = theme.palette
        return box.div {
            id(name)
            w(28.px); h(28.px); center(); rounded(6.px); cursorPointer(); keepFocus()
            role(Role.Button); label(name)
            if (on) bg(palette.surfacePressed)
            hover { bg(palette.surfaceHover) }
            icon(path) { size(STRIPE_ICON.px); stroke(1.75f); color(if (on) palette.text else palette.textMuted) }
            tooltip(name, placement = Placement.RightStart)
            onClick { press() }
        }
    }

    // Whether the host can open anything else: a folder, a file or a project opened lately.
    private fun opensProjects(): Boolean =
        onOpenFolder != null || onOpenFile != null || onOpenSsh != null || (onOpenRecent != null && recentProjects.isNotEmpty())

    /**
     * The project's menu under [anchor]: Open folder and Open file with their keys, the
     * projects opened lately, and Close project. Its commands are the IDE's actions, so they
     * are greyed out where the host gave no way to carry them out.
     */
    private fun projectMenu(anchor: Div, key: String, placement: Placement) {
        val recents = recentProjects
        val openRecent = onOpenRecent
        val canClose = onCloseProject != null
        anchor.menu(projectMenu == key, onClose = { if (projectMenu == key) projectMenu = null }, placement = placement, style = {
            id("projectMenu"); minW(260.px); maxW(460.px)
        }) {
            action(OpenFolder, mnemonic = 'o')
            action(OpenFile, mnemonic = 'f')
            if (onOpenSsh != null) action(OpenOverSsh, mnemonic = 's')
            if (openRecent != null && recents.isNotEmpty()) {
                separator()
                section("Recent projects")
                for (project in recents.take(RECENT_IN_MENU)) recentItem(this, project, openRecent)
            }
            if (canClose) {
                separator()
                action(CloseProject, mnemonic = 'c')
            }
        }
    }

    // A project opened lately: its name, and where it is at the right, as a key would be.
    private fun recentItem(menu: MenuScope, project: RecentProject, open: (String) -> Unit) {
        menu.item(project.name, shortcut = project.place) { open(project.path) }.apply { id("recent:${project.path}") }
    }

    /** The menu bar of a desktop: every command of the IDE under File, Edit, View, Navigate and Code, with its keys. */
    private fun menus(box: Div) {
        val palette = theme.palette
        val doubleShiftKeys = if (doubleShift) DOUBLE_SHIFT else null
        val recents = recentProjects
        val openRecent = onOpenRecent
        val canOpen = opensProjects()
        val canClose = onCloseProject != null
        val managesFiles = managesFiles
        val hasGit = gitStatus != null
        val keepsTexts = fs.history != null
        val hasShells = shells != null
        val debugs = hasShells && links != null
        val commitsHere = fs.git?.commits == true
        val annotated = activeEditor?.code?.authors != null
        val started = runs
        val last = started.firstOrNull()
        val stoppable = terminals?.stoppable
        box.menuBar(openMenu, onOpen = { openMenu = it }, style = {
            id("mainMenu")
            bg(palette.window); borderB(1.px); borderColor(palette.border)
        }) {
            menu("File", mnemonic = 'f') {
                if (managesFiles) {
                    action(NewFile, mnemonic = 'n')
                    action(NewFolder)
                    action(DescribeLanguage, mnemonic = 'g')
                    if (userLanguagesFile != null) action(UserLanguages)
                    separator()
                }
                if (canOpen) {
                    action(OpenFolder, mnemonic = 'o')
                    action(OpenFile, mnemonic = 'f')
                    if (onOpenSsh != null) action(OpenOverSsh, mnemonic = 'h')
                    submenu("Open recent", enabled = openRecent != null && recents.isNotEmpty(), mnemonic = 'r') {
                        if (openRecent != null) for (project in recents.take(RECENT_IN_MENU)) recentItem(this, project, openRecent)
                    }
                    if (canClose) action(CloseProject, mnemonic = 'c')
                    separator()
                }
                action(SaveFile, label = "Save", mnemonic = 's')
                action(CloseTab, label = "Close tab", mnemonic = 'l')
                action(ReloadProject, mnemonic = 'd')
                separator()
                if (keepsTexts) {
                    action(EarlierTexts, label = "Local history", mnemonic = 'h')
                    action(DeletedFiles, label = "Deleted files…")
                    separator()
                }
                action(OpenSettings, label = "Settings…", mnemonic = 't')
            }
            menu("Edit", mnemonic = 'e') {
                action(FindInFile, label = "Find…", mnemonic = 'f')
                action(ReplaceInFile, label = "Replace…", mnemonic = 'r')
                action(FindInFilesAction, label = "Find in files…", mnemonic = 'i')
                action(ReplaceInFilesAction, label = "Replace in files…")
                separator()
                action(EditAction(EditCommand.Duplicate), mnemonic = 'd')
                action(EditAction(EditCommand.DeleteLines))
                action(EditAction(EditCommand.MoveLinesUp))
                action(EditAction(EditCommand.MoveLinesDown))
                action(EditAction(EditCommand.JoinLines), mnemonic = 'j')
                action(EditAction(EditCommand.ToggleCase))
                separator()
                action(CompareWithClipboard, mnemonic = 'c')
                separator()
                action(EditAction(EditCommand.ExtendSelection), mnemonic = 'x')
                action(EditAction(EditCommand.ShrinkSelection))
            }
            menu("View", mnemonic = 'v') {
                action(ToggleProjectTool, mnemonic = 'p')
                action(ToggleProblems, mnemonic = 'b')
                action(ShowTodos, mnemonic = 'o')
                if (hasShells) action(ToggleTerminal, mnemonic = 't')
                separator()
                action(SplitRight, mnemonic = 's')
                action(Unsplit, label = "Unsplit", mnemonic = 'u')
                separator()
                action(EditAction(EditCommand.SoftWrap), mnemonic = 'w')
                action(ZoomIn, mnemonic = 'i')
                action(ZoomOut, mnemonic = 'd')
                separator()
                action(ToggleCommandPalette, label = "Find action…", mnemonic = 'a')
            }
            menu("Navigate", mnemonic = 'n') {
                item("Search everywhere…", shortcut = doubleShiftKeys, mnemonic = 'e') { openSearchEverywhere() }
                action(GoToClass, label = "Class…", mnemonic = 'c')
                action(GoToFile, label = "File…", mnemonic = 'f')
                action(GoToSymbol, label = "Symbol…", mnemonic = 's')
                action(GoToLine, label = "Line:column…", mnemonic = 'l')
                separator()
                action(FileStructure, mnemonic = 't')
                action(RecentFilesAction, mnemonic = 'r')
                action(GoToImplementation, mnemonic = 'i')
                action(GoToType, mnemonic = 'y')
                action(ShowCallHierarchy, mnemonic = 'h')
                action(ShowTypeHierarchy, mnemonic = 'a')
                action(FindUsages, mnemonic = 'u')
                separator()
                action(NavigateBack, mnemonic = 'b')
                action(NavigateForward, mnemonic = 'w')
                action(LastEditLocation)
                separator()
                action(EditAction(EditCommand.ToggleBookmark), mnemonic = 'k')
                action(ShowBookmarks, label = "Bookmarks…", mnemonic = 'm')
                separator()
                action(GoToBracket)
                action(EditAction(EditCommand.NextProblem), mnemonic = 'n')
                action(EditAction(EditCommand.PreviousProblem), mnemonic = 'p')
            }
            menu("Code", mnemonic = 'c') {
                action(EditAction(EditCommand.Generate), mnemonic = 'g')
                action(EditAction(EditCommand.SurroundWith), mnemonic = 's')
                action(EditAction(EditCommand.Unwrap), mnemonic = 'u')
                action(EditAction(EditCommand.ShowActions), mnemonic = 'a')
                action(EditAction(EditCommand.ParameterInfo), mnemonic = 'p')
                separator()
                action(RenameSymbol, label = "Rename…", mnemonic = 'r')
                action(EditAction(EditCommand.ExtractVariable), mnemonic = 'v')
                action(EditAction(EditCommand.ExtractMethod), mnemonic = 'm')
                action(EditAction(EditCommand.InlineVariable), mnemonic = 'n')
                action(EditAction(EditCommand.Reformat), mnemonic = 'f')
                action(EditAction(EditCommand.OptimizeImports), mnemonic = 'o')
                separator()
                action(EditAction(EditCommand.LineComment), mnemonic = 'l')
                action(EditAction(EditCommand.BlockComment), mnemonic = 'b')
                separator()
                action(EditAction(EditCommand.Fold), mnemonic = 'c')
                action(EditAction(EditCommand.Unfold), mnemonic = 'e')
                action(EditAction(EditCommand.FoldAll))
                action(EditAction(EditCommand.UnfoldAll))
            }
            if (hasShells) menu("Run", mnemonic = 'r') {
                action(RunAgain, label = if (last == null) "Run" else "Run ${last.name}", mnemonic = 'r')
                action(RunAtCaret, mnemonic = 'c')
                action(EditRun, mnemonic = 'e')
                action(StopRun, mnemonic = 's')
                if (debugs) {
                    separator()
                    action(DebugAgain, label = if (last == null) "Debug" else "Debug ${last.name}", mnemonic = 'd')
                    action(DebugAtCaret, mnemonic = 'b')
                    action(AttachDebugger, mnemonic = 'g')
                    action(ResumeProgram, mnemonic = 'p')
                    action(PauseProgram, mnemonic = 'a')
                    action(StepOver, mnemonic = 'o')
                    action(StepInto, mnemonic = 'i')
                    action(StepOut, mnemonic = 'u')
                    action(RunToCursor, mnemonic = 't')
                    action(ShowHeldLine, mnemonic = 'w')
                    action(EvaluateExpression, mnemonic = 'x')
                    separator()
                    action(EditAction(EditCommand.ToggleBreakpoint), mnemonic = 'k')
                    action(EditAction(EditCommand.EditBreakpoint), mnemonic = 'h')
                    action(ClearBreakpoints, mnemonic = 'm')
                }
                if (started.size > 1) {
                    separator()
                    for (target in started.drop(1)) item(target.name) { run(target) }
                }
            }
            if (hasGit) menu("Git", mnemonic = 'g') {
                if (commitsHere) {
                    action(OpenCommit, mnemonic = 'c')
                    action(PushCommits, mnemonic = 'u')
                    separator()
                    action(ToggleLog, mnemonic = 'o')
                    action(FileHistory, mnemonic = 'h')
                    action(ToggleAuthors, label = if (annotated) "Hide Git blame" else ToggleAuthors.label, mnemonic = 'a')
                    separator()
                    action(OpenBranches, mnemonic = 'b')
                    action(PullCommits, mnemonic = 'l')
                    action(FetchCommits, mnemonic = 'f')
                    separator()
                }
                action(EditAction(EditCommand.NextChange), mnemonic = 'n')
                action(EditAction(EditCommand.PreviousChange), mnemonic = 'p')
                separator()
                action(EditAction(EditCommand.RollbackLines), mnemonic = 'r')
            }
            // At the bar's end, where IntelliJ's toolbar has its run buttons and its magnifier.
            div { flex1() }
            if (hasShells) {
                val what = last?.name ?: "what is at the caret"
                barAction(this, "Run $what", keysOf(RunAgain), RUN_ICON, CodeColors.forTheme(theme).addedName) { runAgain() }
                if (debugs) barAction(this, "Debug $what", keysOf(DebugAgain), DEBUG_ICON, CodeColors.forTheme(theme).addedName) { debugAgain() }
                val attached = debug?.takeIf { stoppable == null && it.isAttached && it.state != null }
                val stops = if (attached != null) "Let the program go" else if (stoppable == null) "Stop" else "Stop ${stoppable.name}"
                barAction(this, stops, keysOf(StopRun), STOP_ICON, if (stoppable == null && attached == null) null else palette.danger) { if (attached != null) attached.leave() else terminals?.stop() }
            }
            div {
                id("searchEverywhere")
                w(28.px); h(26.px); center(); shrink0(); rounded(6.px); cursorPointer(); keepFocus()
                role(Role.Button); label("Search everywhere")
                hover { bg(palette.surfaceHover) }
                active { bg(palette.surfacePressed) }
                icon(SEARCH_ICON) { size(16.px); stroke(1.75f); color(palette.textMuted) }
                tooltip(if (doubleShiftKeys == null) "Search everywhere" else "Search everywhere ($doubleShiftKeys)", placement = Placement.BelowEnd)
                onClick { openSearchEverywhere() }
            }
        }
    }

    private fun projectTool(box: Div, shown: List<ProjectTree.Row>, chosen: String?, listingProblem: String?) {
        val palette = theme.palette
        box.apply {
            bg(palette.window)
            val opens = opensProjects()
            val menuShown = projectMenu == NAME_MENU
            div {
                row(); itemsCenter(); h(32.px); px(6.px); shrink0()
                val name = div {
                    id("projectName")
                    row(); itemsCenter(); gap(4.px); h(26.px); px(6.px); minW(0.px); rounded(6.px)
                    text(rootName) { medium(); maxLines(1); ellipsis(); minW(0.px) }
                    // Whose files these are, where they are another machine's.
                    machine?.let { text(it) { textSize(12.px); textColor(palette.textMuted); maxLines(1); ellipsis(); minW(0.px) } }
                    // The project's name lists what else can be opened, as the project widget of
                    // IntelliJ's new UI does: a folder, a file, the projects opened lately.
                    if (opens) {
                        cursorPointer(); keepFocus()
                        role(Role.Button); label("Open a project or a file")
                        if (menuShown) bg(palette.surfacePressed)
                        hover { bg(if (menuShown) palette.surfacePressed else palette.surfaceHover) }
                        active { bg(palette.surfacePressed) }
                        icon(Icons.ChevronDown) { size(14.px); stroke(2f); color(palette.textMuted) }
                        if (!menuShown) tooltip("Open a folder, a file or a recent project", placement = Placement.BelowStart)
                        onClick { projectMenu = if (menuShown) null else NAME_MENU }
                    }
                }
                if (opens) projectMenu(name, NAME_MENU, Placement.BelowStart)
            }
            if (listingProblem != null) {
                div { p(12.px); text(listingProblem) { color(palette.danger) } }
            } else {
                val treeRows = shown.map { TreeRow(it.entry.path, it.entry.name, it.depth, it.entry.isDirectory, it.expanded) }
                projectTree(this) {
                    tree(
                        treeRows, chosen,
                        onSelect = { chooseRow(it, TREE_ROW) },
                        onToggle = { toggle(it.key as String) },
                        onOpen = { openChosen() },
                        rowHeight = TREE_ROW.px,
                        style = { flex1(); trackFocus(treeFocus); choosesSeveral(this, TREE_ROW) },
                        row = treeRow(),
                    )
                }
            }
        }
    }

    // What the tree's own keys, its arrows and a tap choose.
    private fun chooseRow(row: TreeRow, height: Float) {
        select(row.key as String)
        showChosen(height)
    }

    // The keys that choose more than one row, as in a file manager.
    private fun choosesSeveral(tree: Div, height: Float) {
        // Ours instead of the tree's: these keys go past the edge as well.
        tree.trackScroll(treeScroll)
        fun extend(by: Int) {
            choice.extend(by)
            showChosen(height)
        }
        tree.onKey("shift-down") { extend(1) }
        tree.onKey("shift-up") { extend(-1) }
        tree.onKey("shift-end") { extend(rows.size) }
        tree.onKey("shift-home") { extend(-rows.size) }
        tree.onKey("primary-a") { choice.everything() }
    }

    // Scrolls the tree until the row in front shows, whose rows are [height] high.
    private fun showChosen(height: Float) {
        val top = rows.indexOfFirst { it.entry.path == choice.front } * height
        if (top < 0f) return
        // What the rows are longer than the tree is what can be scrolled.
        val bottom = top + height - (rows.size * height - treeScroll.maxScrollY)
        if (top < treeScroll.scrollY) treeScroll.scrollToY(top) else if (bottom > treeScroll.scrollY) treeScroll.scrollToY(bottom)
    }

    // Enter, and a second press on a file: every file that is chosen, the one in front last.
    private fun openChosen() {
        val front = choice.front ?: return
        val files = choice.paths.filter { it != front && tree.entryAt(it)?.isDirectory == false }
        for (path in files + front) open(path)
        drawerOpen = false
    }

    // Colours the tree's names by what Git says about them, as IntelliJ does, and marks the
    // folder that what the mouse pulls would go to and the rows that are chosen beside the one
    // in front. A press on a row is taken here, since it says whether Ctrl or Shift was held.
    private fun treeRow(): Div.(TreeRow) -> Unit {
        val status = gitStatus
        val colors = CodeColors.forTheme(theme)
        val into = pull.into
        val accent = theme.palette.accent
        val ground = theme.palette.selection
        val chosen = choice.paths.toSet()
        val front = choice.front
        return { row ->
            val path = row.key as String
            status?.of(path)?.let { textColor(colors.of(it)) }
            if (path != front && path in chosen) {
                bg(ground)
                hover { bg(ground) }
                selected(true)
            }
            if (path == into) {
                // Stronger than what is chosen, which may be right beside it.
                bg(accent.withAlpha(0.5f))
                // The mouse is over it, which has a colour of its own.
                hover { bg(accent.withAlpha(0.5f)) }
            }
            onHover { over -> pull.over(path, over) }
            fun act() = if (row.expandable) toggle(path) else openChosen()
            onMouseDown { event ->
                choice.press(path, event)
                val plain = !event.modifiers.shift && !event.modifiers.primary
                if (event.clickCount == 2 && plain && event.button == MouseButton.Left && event.pointer != PointerKind.Touch) act()
                // On to the tree, which takes the focus.
                event.propagate()
            }
            onClick { event ->
                if (event.pointer == PointerKind.Touch) return@onClick act()
                choice.release(path)
                event.propagate()
            }
        }
    }

    // The box around the project's tree, with the menu that a right click, Shift+F10 or a long
    // press opens over it, also on the empty space under the files.
    private fun projectTree(box: Div, tree: Div.() -> Unit) {
        val menuAt = treeMenuAt
        // The right button moves no focus; the menu's keys are the tree's, and it goes on with
        // them once the menu closes.
        val openMenu = { at: Point ->
            treeFocus.focus()
            treeMenuAt = at
        }
        val managesFiles = managesFiles
        box.div {
            id("projectTree")
            col(); flex1(); minH(0.px)
            keyContext(IdeKeys.TREE)
            onContextMenu { openMenu(it.position) }
            if (managesFiles) pull.follow(this, theme.palette.accent.withAlpha(0.12f))
            // The press selected the row that the finger is held on.
            if (managesFiles) onLongPress { openMenu(it.position) }
            tree()
            val hasShells = shells != null
            val past = selected?.takeIf { !choice.isSeveral && hasHistory(it) && this@IdeView.tree.entryAt(it)?.isDirectory == false }
            if (past != null) onAction<FileHistory> { openLog(past) }
            val earlier = selected?.takeIf { fs.history != null && !choice.isSeveral && this@IdeView.tree.entryAt(it)?.isDirectory == false }
            if (earlier != null) onAction<EarlierTexts> { openHistory(earlier) }
            // Always there: two fingers on a touchpad choose the row and open the menu in one frame,
            // whose entries know the handlers of the frame before.
            onAction<CompareFiles> { comparable()?.let { (from, to) -> compareFiles(from, to) } }
            contextMenu(menuAt, onClose = { treeMenuAt = null }, style = { id("treeMenu"); minW(220.px) }) {
                action(NewFile, mnemonic = 'n')
                action(NewFolder, mnemonic = 'f')
                separator()
                // A name is one file's.
                if (!choice.isSeveral) action(RenameFile, label = "Rename…", mnemonic = 'r')
                action(MoveFile, label = "Move…", mnemonic = 'm')
                action(DeleteFile, label = "Delete…", danger = true, mnemonic = 'd')
                separator()
                action(CopyPath, mnemonic = 'c')
                val both = comparable()
                if (both != null) action(CompareFiles, label = if (choice.isSeveral) "Compare files" else "Compare with ${PathText.name(both.second)}", mnemonic = 'o')
                if (past != null) action(FileHistory, label = "Git history", mnemonic = 'h')
                if (earlier != null) action(EarlierTexts, label = "Local history", mnemonic = 'l')
                if (hasShells) action(OpenInTerminal, mnemonic = 't')
            }
        }
    }

    // The editors, with the tool window under them when one shows.
    private fun mainArea(box: Div, bottom: BottomTool?) {
        box.div {
            col(); flex1(); minW(0.px); minH(0.px)
            val compared = commits?.takeIf { commitOpen && it.isComparing }?.comparison
                ?: log?.takeIf { bottom == BottomTool.Log && it.shown != null }?.comparison
                ?: past?.takeIf { bottom == BottomTool.History && it.selected != null }?.comparison
                ?: comparison
            div { col(); flex1(); minW(0.px); minH(0.px); if (compared != null) child(compared) else editorArea(this) }
            if (bottom != null) bottomPanel(this, bottom)
        }
    }

    /** The tool window under the editors: a divider that drags, a header, and its tree. */
    // A button at the menu bar's end; grey and still without an [ink].
    private fun barAction(box: ParentElement, name: String, keys: String, path: String, ink: Color?, press: () -> Unit) {
        val palette = theme.palette
        box.div {
            id(path)
            w(28.px); h(26.px); center(); shrink0(); rounded(6.px)
            role(Role.Button); label(name)
            if (ink == null) {
                opacity(0.35f)
            } else {
                cursorPointer(); keepFocus()
                hover { bg(palette.surfaceHover) }
                active { bg(palette.surfacePressed) }
                tooltip(if (keys.isEmpty()) name else "$name ($keys)", placement = Placement.BelowEnd)
                onClick { press() }
            }
            icon(path) { size(16.px); stroke(1.75f); color(ink ?: palette.textMuted) }
        }
    }

    private fun bottomPanel(box: Div, tool: BottomTool) {
        val palette = theme.palette
        val height = bottomHeight
        val found = usages
        val tree = hierarchy
        val files = if (tool == BottomTool.Problems) problemFiles() else emptyList()
        box.div {
            id("bottom")
            col(); h(height.px); shrink0(); minH(0.px); bg(palette.window)
            div {
                id("bottomDivider")
                h(5.px); shrink0(); col(); justifyCenter(); cursor(Cursor.ResizeVertical)
                role(Role.Slider); label("Resize tool window")
                div { h(1.px); bg(palette.border) }
                hover { bg(palette.surfaceHover) }
                // Measured from the divider's middle in the layout of this height, as splitPane does.
                onMouseMove { event ->
                    if (!event.isDragging) {
                        event.propagate()
                    } else {
                        val middle = event.bounds.y + event.bounds.height / 2f
                        bottomHeight = (height - (event.position.y - middle)).coerceIn(80f, 900f)
                    }
                }
            }
            div {
                row(); itemsCenter(); gap(4.px); h(30.px); px(8.px); shrink0()
                textSize(12.px)
                bottomTab(this, "Problems", tool == BottomTool.Problems) { bottomTool = BottomTool.Problems }
                if (found != null) bottomTab(this, titleOf(found), tool == BottomTool.Usages) { bottomTool = BottomTool.Usages }
                if (tree != null) bottomTab(this, titleOf(tree), tool == BottomTool.Hierarchy) { bottomTool = BottomTool.Hierarchy }
                if (tool == BottomTool.Find || findResult != null) bottomTab(this, "Find", tool == BottomTool.Find) { bottomTool = BottomTool.Find }
                if (todos != null) bottomTab(this, "TODO", tool == BottomTool.Todos) { if (tool != BottomTool.Todos) toggleTodos() }
                if (log != null) bottomTab(this, "Git log", tool == BottomTool.Log) { bottomTool = BottomTool.Log }
                if (past != null) bottomTab(this, "Local history", tool == BottomTool.History) { bottomTool = BottomTool.History }
                if (shells != null) bottomTab(this, "Terminal", tool == BottomTool.Terminal) { showTerminal() }
                if (debug != null) bottomTab(this, "Debug", tool == BottomTool.Debug) { bottomTool = BottomTool.Debug }
                if (tool == BottomTool.Terminal) terminalTabs(this)
                if (tool == BottomTool.Hierarchy && tree != null) hierarchySides(this, tree)
                spacer()
                val summary = when (tool) {
                    BottomTool.Terminal, BottomTool.Log, BottomTool.History, BottomTool.Debug -> ""
                    BottomTool.Todos -> todos?.summary().orEmpty()
                    BottomTool.Problems -> problemsSummary(files)
                    BottomTool.Usages -> found?.let { usagesSummary(it) } ?: ""
                    BottomTool.Hierarchy -> tree?.let { hierarchySummary(it) } ?: ""
                    BottomTool.Find -> findSummary()
                }
                text(summary) { textColor(palette.textMuted) }
                button("×", ButtonVariant.Ghost) { id("closeBottom"); label("Hide tool window"); h(24.px); onClick { 
                    when (tool) {
                        BottomTool.Terminal -> hideTerminal()
                        BottomTool.Log -> hideLog()
                        BottomTool.History -> hideHistory()
                        else -> bottomTool = null
                    }
                } }
            }
            when (tool) {
                BottomTool.Terminal -> terminals?.let { child(it) }
                BottomTool.Log -> log?.let { child(it) }
                BottomTool.History -> past?.let { child(it) }
                BottomTool.Todos -> todos?.let { child(it) }
                BottomTool.Debug -> debug?.let { child(it) }
                BottomTool.Problems -> problemsTree(this, files)
                BottomTool.Usages -> usagesTree(this, found)
                BottomTool.Hierarchy -> tree?.let { hierarchyTree(this, it) }
                BottomTool.Find -> findPanel(this)
            }
        }
    }

    private fun titleOf(found: Usages) = "${found.what.replaceFirstChar { it.uppercase() }}s of ${found.name}"

    private fun titleOf(tree: HierarchyTree) = (if (tree.side.isOfTypes) "Types around " else "Calls of ") + tree.root.name

    private fun usagesSummary(found: Usages) =
        "${count(found.locations.size, found.what)} in ${count(found.locations.map { it.uri }.distinct().size, "file")}"

    private fun problemsSummary(files: List<Pair<String, List<Diagnostic>>>): String {
        val all = files.flatMap { it.second }
        val errors = all.count { it.severity == Severity.Error }
        val warnings = all.count { it.severity == Severity.Warning }
        return if (all.isEmpty()) "" else "${count(errors, "error")}, ${count(warnings, "warning")} in ${count(files.size, "file")}"
    }

    private fun toggleProblems() {
        if (bottomTool == BottomTool.Problems) bottomTool = null else showPlaces(BottomTool.Problems, null)
    }

    /** What a [tool] window under the editors lists, over the whole of a phone: a tap opens a place, or folds what has more below it. */
    private fun placesPage(box: Div, tool: BottomTool) {
        val palette = theme.palette
        val found = usages
        val tree = hierarchy
        val files = if (tool == BottomTool.Problems) problemFiles() else emptyList()
        box.bg(palette.window)
        box.div {
            row(); itemsCenter(); h(56.px); pl(16.px); pr(4.px); gap(4.px); shrink0()
            div {
                col(); flex1(); minW(0.px)
                val title = when (tool) {
                    BottomTool.Usages -> found?.let { titleOf(it) }
                    BottomTool.Hierarchy -> tree?.let { titleOf(it) }
                    else -> null
                } ?: "Problems"
                val summary = when (tool) {
                    BottomTool.Usages -> found?.let { usagesSummary(it) }
                    BottomTool.Hierarchy -> tree?.let { hierarchySummary(it) }
                    else -> problemsSummary(files)
                }.orEmpty()
                text(title) { medium(); textSize(16.px); maxLines(1); ellipsis() }
                // There is no status bar that could say why a place does not open.
                text(codeNote ?: summary) { textColor(palette.textMuted); textSize(12.px); maxLines(1); ellipsis() }
            }
            button("×", ButtonVariant.Ghost) { id("closePlaces"); label("Close"); size(44.px); textSize(20.px); shrink0(); onClick { bottomTool = null } }
        }
        if (tool == BottomTool.Hierarchy && tree != null) box.div {
            row(); gap(4.px); px(8.px); pb(4.px); shrink0()
            hierarchySides(this, tree, phone = true)
        }
        when (tool) {
            BottomTool.Usages -> usagesTree(box, found, phone = true)
            BottomTool.Hierarchy -> tree?.let { hierarchyTree(box, it, phone = true) }
            else -> problemsTree(box, files, phone = true)
        }
    }

    // The tree of a list of places. On a phone its rows are for a finger, one click of a mouse opens a place too, and
    // it stays where it was scrolled to when Back returns to it.
    private fun placesTree(
        box: Div, rows: List<TreeRow>, phone: Boolean, onToggle: (TreeRow) -> Unit, onOpen: (TreeRow) -> Unit,
        style: Div.() -> Unit = {}, content: Div.(TreeRow) -> Unit,
    ) {
        box.tree(
            rows, bottomSelected,
            // A finger that begins to scroll on a row selects it as well, so this must not open anything.
            onSelect = { bottomSelected = it.key },
            onToggle = onToggle,
            onOpen = onOpen,
            rowHeight = placeHeight(phone),
            style = {
                flex1()
                if (phone) trackScroll(placesScroll) else textSize(12.px)
                style()
            },
        ) { row ->
            if (phone) onClick { event ->
                if (!row.expandable) byFinger(event) { onOpen(row) } else if (event.pointer == PointerKind.Touch) onToggle(row) else event.propagate()
            }
            content(row)
        }
    }

    private fun placeHeight(phone: Boolean) = if (phone) 44.px else 24.px

    // The shells beside the tool windows' names, and what starts another one.
    private fun terminalTabs(box: Div) {
        val palette = theme.palette
        val tool = terminals ?: return
        val active = tool.active
        box.div {
            id("terminalTabs")
            row(); itemsCenter(); gap(2.px); minW(0.px); overflowXScroll()
            div { w(1.px); h(14.px); mx(6.px); shrink0(); bg(palette.border) }
            for ((index, tab) in tool.tabs.withIndex()) div {
                id(tab)
                row(); itemsCenter(); gap(4.px); h(24.px); pl(8.px); pr(2.px); shrink0(); rounded(4.px); cursorPointer(); keepFocus()
                role(Role.Tab); label(tab.name); selected(index == active)
                if (index == active) bg(palette.surfacePressed) else hover { bg(palette.surfaceHover) }
                textColor(if (index == active) palette.text else palette.textMuted)
                if (tool.isRunning(tab)) div { id("running"); size(6.px); shrink0(); roundedFull(); bg(CodeColors.forTheme(theme).added) }
                text(tab.name) { maxLines(1) }
                onClick { tool.activate(index) }
                headerButton(this, "×", "Close ${tab.name}") { tool.close(index) }
            }
            headerButton(this, "+", "New terminal tab") { tool.open() }
        }
    }

    private fun headerButton(box: Div, glyph: String, name: String, press: () -> Unit) {
        val palette = theme.palette
        box.div {
            id(name)
            w(20.px); h(20.px); center(); shrink0(); rounded(4.px); cursorPointer(); keepFocus()
            role(Role.Button); label(name)
            textColor(palette.textMuted)
            hover { bg(palette.surfacePressed); textColor(palette.text) }
            text(glyph)
            onClick { press() }
        }
    }

    private fun terminalTool(): TerminalTool? {
        val start = shells ?: return null
        return terminals ?: TerminalTool(start, root, fs).also {
            it.fontSize = settings.fontSize
            it.onEmpty = { hideTerminal() }
            it.filesFor = { path, folder -> filesNamed(path, folder) }
            it.onOpenPlace = { files, place -> openPlace(files, place) }
            it.onOpenUrl = onOpenUrl
            it.onOpenTest = { target, test -> openTest(target, test) }
            it.onRunFailed = { target, failed -> run(target.only(failed)) }
            it.onTestsDone = { target, results -> noteTests(target, results) }
            // A push writes deep in Git's folder, where nobody watches.
            it.onEnded = { followGit() }
            // One that is held at a line would not hear that it is to end.
            it.onStopping = { target -> if (target === debugged) debug?.leave() }
            terminals = it
        }
    }

    // The files that a program started in [folder] may mean with [path]: the one that is there,
    // or those of the project that end so.
    private suspend fun filesNamed(path: String, folder: String): List<String> {
        for (candidate in OutputPlaces.candidates(path, listOf(folder, root).distinct())) {
            if (fs.isFolder(candidate) == false) return listOf(candidate)
        }
        if (indexStale || index.files.isEmpty()) {
            indexStale = false
            index.scan()
            indexed++
        }
        return OutputPlaces.ending(path, index.files).map { it.path }
    }

    // Opens what a program's output names. Of several files with that name the user picks one.
    private fun openPlace(files: List<String>, place: OutputPlace) {
        val path = files.singleOrNull()
        if (path == null) {
            openGoToFile()
            goToQuery = place.path
            return
        }
        currentPlace()?.let { history.jumped(it, Place(path)) }
        open(path, record = false)
        if (place.line > 0) {
            val at = LspPosition(place.line - 1, (place.column - 1).coerceAtLeast(0))
            editors[path]?.reveal(LspRange(at, at))
        }
        focusCode()
    }

    // Goes to where [test] failed in the file it is in, else to the test itself.
    private fun openTest(target: RunTarget, test: TestResult) {
        val file = target.file
        val name = PathText.name(file)
        val failed = test.report().firstNotNullOfOrNull { line -> OutputPlaces.find(line).firstOrNull { it.line > 0 && PathText.name(it.path) == name } }
        if (failed != null) return openPlace(listOf(file), failed)
        launch {
            val text = editors[file]?.code?.document?.rope ?: try {
                Rope.of(fs.read(file))
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                return@launch
            }
            val lines = Highlighter(text, Tokenizer.forFile(name))
            val line = (0 until text.lineCount).firstOrNull { RunPlaces.at(name, text, lines, it)?.let { place -> testKey(place) == testKey(test) } == true }
            openPlace(listOf(file), OutputPlace(0, 0, file, (line ?: -1) + 1))
        }
    }

    // How the tests of each file ended the last time, by their class and name.
    private val testStates = HashMap<String, Map<String, TestState>>()

    private fun noteTests(target: RunTarget, results: List<TestResult>) {
        val latest = HashMap<String, TestState>()
        for (result in results) {
            val key = testKey(result)
            // One that ran with several arguments has failed when one of them did.
            if (latest[key] != TestState.Failed) latest[key] = result.state
        }
        testStates[target.file] = testStates[target.file].orEmpty() + latest
        editors[target.file]?.let { tell(it, target.file) }
    }

    /** Shows the terminal under the editors and gives it the focus; the first time it starts a shell. */
    fun showTerminal() {
        val tool = terminalTool() ?: return
        bottomTool = BottomTool.Terminal
        tool.show()
    }

    /** Starts a shell in [folder] in a new tab of the terminal, and shows it. */
    fun openTerminal(folder: String = root) {
        val tool = terminalTool() ?: return
        bottomTool = BottomTool.Terminal
        tool.open(folder)
    }

    /** What was started last, the latest first. */
    var runs: List<RunTarget> by state(emptyList())
        private set

    /** Starts [target] in the terminal's tool window, after the open files are saved. */
    fun run(target: RunTarget) {
        val tool = terminalTool() ?: return
        runs = (listOf(target) + runs.filterNot { it.isSame(target) }).take(RUNS_KEPT)
        saveAllUnasked()
        launch {
            settled(editors.keys.toList())
            bottomTool = BottomTool.Terminal
            tool.run(target)
        }
    }

    /** Starts [place] of the file at [path], with the command that the user gave it if they changed it. */
    fun run(path: String, place: RunPlace) {
        launch { targetOf(path, place)?.let { run(it) } }
    }

    private suspend fun targetOf(path: String, place: RunPlace): RunTarget? {
        val target = RunCommands(fs).of(path, place)
        if (target == null) editors[path]?.code?.say("${place.name} belongs to no Gradle, Maven or .NET project that could run it")
        return target?.let { new -> runs.firstOrNull { it.isSame(new) && it.command != it.made }?.copy(tests = new.tests, made = new.made) ?: new }
    }

    /** Starts what the caret is in: a test, a class of tests, or the file's program. */
    fun runAtCaret() {
        val editor = activeEditor ?: return
        val path = files.activePath ?: return
        val place = editor.code.runPlaceAtCaret()
        if (place != null) run(path, place) else editor.code.say("Nothing to run here: no main function and no test")
    }

    // The target whose command the dialog shows, and the command as it is typed.
    private var editedRun: RunTarget? by state(null)
    private var editedCommand: String by state("")

    /** Shows the command of what the caret is in, else of what ran last, to be changed and run. */
    fun editRun() {
        val path = files.activePath
        val place = activeEditor?.code?.runPlaceAtCaret()
        launch {
            val target = (if (path != null && place != null) targetOf(path, place) else runs.firstOrNull())
            if (target == null) {
                if (place == null) activeEditor?.code?.say("Nothing to run here: no main function and no test")
                return@launch
            }
            editedCommand = target.command
            editedRun = target
        }
    }

    private fun runEdited() {
        val target = editedRun ?: return
        val command = editedCommand.trim()
        if (command.isEmpty()) return
        editedRun = null
        run(target.copy(command = command))
    }

    private fun runDialog(box: Div) {
        val target = editedRun
        box.dialog(target != null, onClose = { editedRun = null }, title = "Run ${target?.name.orEmpty()}") {
            if (target == null) return@dialog
            val palette = theme.palette
            val folder = if (target.folder == root) "the project's folder" else relativeOf(target.folder) ?: target.folder
            id("editRun"); w(640.px); maxW(90.percent)
            textField(editedCommand, "Command", style = {
                id("runCommand"); includeComposition(); autoFocus(); wFull(); fontFamily("monospace"); onSubmit { runEdited() }
            }) { editedCommand = it }
            text("Runs in $folder. The arrow beside the code starts it like this from now on.") { textColor(palette.textMuted); textSize(12.px) }
            div {
                row(); gap(8.px); justifyEnd(); wrap()
                button("Reset", ButtonVariant.Ghost) { id("runReset"); enabled(editedCommand != target.made); onClick { editedCommand = target.made } }
                button("Cancel") { id("runCancel"); onClick { editedRun = null } }
                button("Run", ButtonVariant.Primary) { id("runEdited"); enabled(editedCommand.isNotBlank()); onClick { runEdited() } }
            }
        }
    }

    /** Starts again what was started last, or what the caret is in. */
    fun runAgain() {
        val last = runs.firstOrNull()
        if (last != null) run(last) else runAtCaret()
    }

    // -----------------------------------------------------------------------------------------
    // The debugger
    // -----------------------------------------------------------------------------------------

    // The program that is debugged, as the terminal runs it.
    private var debugged: RunTarget? = null
    private var debugStart: Job? = null

    // The path of each file that the program names: those with breakpoints, and those it was held in.
    private val pathsOf = HashMap<DebugFile, String>()

    // The file that shows where the program is held, and how.
    private var heldIn: String? = null
    private var heldAt: CodeView.Held? = null

    // Where the program should stop once, for Run to Cursor.
    private var stopOnce: Pair<String, Int>? = null

    /** The lines at which a debugged program stops, by file; those of files without an editor as they were last seen. */
    fun breakpoints(): Map<String, List<Breakpoint>> =
        (closedBreakpoints + editors.mapValues { (_, editor) -> editor.breakpoints() }).filterValues { it.isNotEmpty() }

    /** Starts [target] as [run] does, to be debugged: it stops at the breakpoints. */
    fun debug(target: RunTarget) {
        val tool = terminalTool() ?: return
        val links = links ?: return
        val start = DebugCommands.of(target.command)
        if (start == null) {
            activeEditor?.code?.say("The debugger knows programs and tests on the JVM, and programs in Python, C, C++ and JavaScript")
            return
        }
        val debugger = debugTool(links)
        runs = (listOf(target) + runs.filterNot { it.isSame(target) }).take(RUNS_KEPT)
        saveAllUnasked()
        // Asked again while the program before still ends, only the last one starts.
        debugStart?.cancel()
        debugStart = launch {
            settled(editors.keys.toList())
            // Two programs would wait for the debugger at the same port.
            debugged?.let { before ->
                val tab = tool.tabs.firstOrNull { it.target === before }
                val wasRunning = tab != null && tool.isRunning(tab)
                tab?.let { tool.end(it) }
                if (!isLetGo(links, before, wasRunning)) return@launch
            }
            val started = target.copy(command = start.command)
            debugged = started
            stopOnce = null
            bottomTool = BottomTool.Terminal
            tool.run(started)
            val tab = tool.tabs.firstOrNull { it.target === started }
            debugger.attach(target.name, start.kind, { tab != null && tool.isRunning(tab) }) { linesToStopAt() }
        }
    }

    // Waits until [before], whose terminal is gone, has let go of the port, and says whether it has. It may take
    // longer to end than its shell: what Gradle started is no child of it, and a server puts away what it has.
    // Until then the next one could not listen there, and the debugger would find the old one, which listens
    // again once it was let go of. For some milliseconds in between nobody does, so with [wasRunning] one look
    // is not enough.
    private suspend fun isLetGo(links: ByteLinks, before: RunTarget, wasRunning: Boolean): Boolean {
        suspend fun isFree(): Boolean {
            repeat(if (wasRunning) PORT_LOOKS else 1) { look ->
                if (look > 0) delay(PORT_STEP_MILLIS)
                links.connect(DebugCommands.PORT)?.let { it.close(); return false }
            }
            return true
        }
        if (isFree()) return true
        val code = activeEditor?.code
        suspend fun becomesFree() = withTimeoutOrNull(PORT_WAIT_MILLIS) {
            while (!isFree()) delay(PORT_STEP_MILLIS)
            true
        } == true
        val isLetGo = code?.sayingSo("Waiting until ${before.name} has ended…") { becomesFree() } ?: becomesFree()
        if (!isLetGo) code?.say("Port ${DebugCommands.PORT}, where a program waits for the debugger, is still taken by ${before.name} or another one")
        return isLetGo
    }

    private fun debugTool(links: ByteLinks): DebugTool =
        debug ?: DebugTool(links).also {
            it.onShow = { frame, values -> launch { showFrame(frame, values) } }
            it.onGone = { hold(null, null) }
            it.onHeld = { bottomTool = BottomTool.Debug }
            it.onBound = { for ((path, editor) in editors) showBound(path, editor) }
            it.onStop = { terminals?.stop() }
            it.importsOf = { file -> importsOf(file) }
            it.isOwn = { path -> PathText.isInside(path, root) && FOREIGN.none { folder -> folder in path } }
            debug = it
        }

    private suspend fun importsOf(file: DebugFile): List<ImportLine> {
        val language = ImportLanguage.of(file.name) ?: return emptyList()
        return pathOf(file)?.let { textOf(it) }?.let { Imports.read(it, language) }.orEmpty()
    }

    // The dialog that asks what to attach to, the apps of attached phones, `null` until they are found, and why nothing came of it.
    private var attaching by state(false)
    private var attachPort by state(DebugCommands.PORT.toString())
    private var attachApps: List<AndroidApp>? by state(null)
    private var attachProblem: String? by state(null)
    private var attachBusy by state(false)
    private var attachSearch: Job? = null

    /** Asks which program that runs already is to be debugged. */
    fun attachDebugger() {
        val shells = shells ?: return
        if (links == null) return
        attaching = true
        attachProblem = null
        attachApps = null
        attachSearch?.cancel()
        attachSearch = launch {
            attachApps = try {
                AndroidApps(shells, root).running()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                emptyList()
            }
        }
    }

    private fun attachToPort() {
        val port = attachPort.trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: return
        attachTo("the program at port $port", port, "No program lets a debugger in at port $port")
    }

    private fun attachTo(app: AndroidApp) {
        val apps = AndroidApps(shells ?: return, root)
        if (attachBusy) return
        attachBusy = true
        launch {
            val port = try {
                apps.open(app)
            } catch (failure: Exception) {
                null
            }
            attachBusy = false
            val gone = "${app.name} does not run any more, or another debugger is attached to it"
            // The view's own launch: this coroutine has ended long before the program does.
            if (port == null) attachProblem = gone else attachTo(app.name, port, gone) { this@IdeView.launch { apps.close(app, port) } }
        }
    }

    private fun attachTo(name: String, port: Int, problem: String, onLeft: () -> Unit = {}) {
        if (attachBusy) return
        val links = links ?: return
        attachBusy = true
        attachProblem = null
        // What the terminal runs goes on without a debugger.
        debugged = null
        stopOnce = null
        debugTool(links).attachTo(name, port, { linesToStopAt() }, { isThere ->
            attachBusy = false
            if (isThere) {
                attaching = false
                bottomTool = BottomTool.Debug
            } else {
                attachProblem = problem
            }
        }, onLeft)
    }

    private fun attachDialog(box: Div) {
        box.dialog(attaching, onClose = { attaching = false }, title = "Attach to a program") {
            if (!attaching) return@dialog
            val palette = theme.palette
            val port = attachPort.trim().toIntOrNull()?.takeIf { it in 1..65535 }
            id("attachDialog"); w(600.px); maxW(90.percent)
            text("A program on this computer that was started with") { textColor(palette.textMuted); textSize(12.px) }
            div {
                row(); itemsCenter(); gap(8.px)
                text(DebugCommands.optionFor(port ?: DebugCommands.PORT)) { flex1(); minW(0.px); fontFamily("monospace"); textSize(12.px) }
                button("Copy", ButtonVariant.Ghost) { id("attachCopy"); shrink0(); onClick { it.window.clipboardText = DebugCommands.optionFor(port ?: DebugCommands.PORT) } }
            }
            div {
                row(); itemsCenter(); gap(8.px)
                text("Port")
                textField(attachPort, "${DebugCommands.PORT}", style = { id("attachPort"); autoFocus(); w(100.px); minW(0.px); label("Port"); onSubmit { attachToPort() } }) { attachPort = it }
                button("Attach", ButtonVariant.Primary) { id("attachToPort"); enabled(port != null && !attachBusy); onClick { attachToPort() } }
            }
            attachProblem?.let { text(it) { textColor(palette.danger); textSize(12.px) } }
            div { h(1.px); wFull(); bg(palette.border) }
            val apps = attachApps
            text(
                when {
                    apps == null -> "Looking for apps on a phone…"
                    apps.isEmpty() -> "No app to debug on a phone or an emulator. It has to be a debug build, and USB debugging has to be on."
                    else -> "Or an app that runs on a phone"
                },
            ) { textColor(palette.textMuted); textSize(12.px) }
            if (!apps.isNullOrEmpty()) div {
                id("attachApps"); col(); wFull(); maxH(220.px); overflowYScroll()
                val several = apps.distinctBy { it.device }.size > 1
                for (app in apps) div {
                    id("${app.device} ${app.process}")
                    row(); itemsCenter(); gap(8.px); h(32.px); px(8.px); rounded(6.px); shrink0(); cursorPointer(); focusable()
                    role(Role.Button); label("Attach to ${app.name}")
                    hover { bg(palette.surfaceHover) }
                    active { bg(palette.surfacePressed) }
                    text(app.name) { maxLines(1); ellipsis(); minW(0.px) }
                    if (several) text(app.device) { textColor(palette.textMuted); maxLines(1); textSize(12.px); shrink0() }
                    onClick { attachTo(app) }
                }
            }
        }
    }

    /** Debugs [place] of the file at [path], as [run] starts it. */
    fun debug(path: String, place: RunPlace) {
        launch { targetOf(path, place)?.let { debug(it) } }
    }

    /** Debugs what the caret is in: a test, a class of tests, or the file's program. */
    fun debugAtCaret() {
        val editor = activeEditor ?: return
        val path = files.activePath ?: return
        val place = editor.code.runPlaceAtCaret()
        if (place != null) debug(path, place) else editor.code.say("Nothing to debug here: no main function and no test")
    }

    /** Debugs what was started last, or what the caret is in. */
    fun debugAgain() {
        val last = runs.firstOrNull()
        if (last != null) debug(last) else debugAtCaret()
    }

    /** Lets the held program go on until it comes to the caret's line. */
    fun runToCursor() {
        val path = files.activePath ?: return
        val code = editors[path]?.code ?: return
        val tool = debug?.takeIf { it.isHeld } ?: return
        stopOnce = path to code.document.rope.lineOf(code.document.primary.head)
        launch { tool.resume(linesToStopAt()) }
    }

    // The breakpoint that the dialog asks about, and what is written there.
    private var asked: Pair<String, Int>? by state(null)
    private var askedCondition by state("")

    private fun askForCondition(path: String, line: Int) {
        askedCondition = editors[path]?.code?.document?.breakpointConditions?.get(line).orEmpty()
        asked = path to line
    }

    private fun conditionProblem(): String? = askedCondition.ifBlank { null }?.let {
        try {
            Expressions.parse(it)
            null
        } catch (problem: ExpressionProblem) {
            problem.message
        }
    }

    // The caret goes back to where it was, which the dialog's end does by itself.
    private fun setAsked(change: (Document, Int) -> Unit) {
        val (path, line) = asked ?: return
        asked = null
        val code = editors[path]?.code ?: return
        change(code.document, line)
        code.refresh()
        breakpointsChanged()
    }

    private fun setCondition() {
        if (conditionProblem() == null) setAsked { document, line -> document.setBreakpoint(line, askedCondition) }
    }

    private fun breakpointDialog(box: Div) {
        val at = asked
        box.dialog(at != null, onClose = { asked = null }, title = "Breakpoint at line ${(at?.second ?: 0) + 1}") {
            if (at == null) return@dialog
            val palette = theme.palette
            val problem = conditionProblem()
            val isSet = editors[at.first]?.code?.document?.breakpoints?.contains(at.second) == true
            id("breakpointDialog"); w(520.px); maxW(90.percent)
            textField(askedCondition, "Stops every time", style = {
                id("breakpointCondition"); includeComposition(); autoFocus(); wFull(); fontFamily("monospace"); label("Condition"); onSubmit { setCondition() }
            }) { askedCondition = it }
            text(problem ?: "Stops only where this is true, for example: items.size > 10 && name == \"Tea\"") {
                textColor(if (problem == null) palette.textMuted else palette.danger); textSize(12.px)
            }
            div {
                row(); gap(8.px); justifyEnd(); wrap()
                if (isSet) button("Remove", ButtonVariant.Ghost) { id("breakpointRemove"); onClick { setAsked { document, line -> document.toggleBreakpoint(line) } } }
                button("Cancel") { id("breakpointCancel"); onClick { asked = null } }
                button("Done", ButtonVariant.Primary) { id("breakpointDone"); enabled(problem == null); onClick { setCondition() } }
            }
        }
    }

    /** Asks in the debugger's window what an expression is, first of all what is selected in the code. */
    fun evaluateExpression() {
        val tool = debug?.takeIf { it.isHeld } ?: return
        val document = activeEditor?.code?.document
        val selected = document?.primary?.takeIf { !it.isEmpty }?.let { document.rope.substring(it.start, it.end) }.orEmpty()
        bottomTool = BottomTool.Debug
        tool.evaluateNext(selected.takeIf { '\n' !in it }.orEmpty())
    }

    /** Takes the breakpoints out of all files. */
    fun clearBreakpoints() {
        closedBreakpoints.clear()
        for (editor in editors.values) if (editor.breakpoints().isNotEmpty()) editor.restoreBreakpoints(emptyList())
        breakpointsChanged()
    }

    private fun handleDebugging(box: Div) {
        val tool = debug
        val state = tool?.state
        box.apply {
            onAction<DebugAgain> { debugAgain() }
            onAction<DebugAtCaret> { debugAtCaret() }
            onAction<ClearBreakpoints> { clearBreakpoints() }
            onAction<AttachDebugger> { attachDebugger() }
            if (tool == null) return@apply
            // Without a program that is held the keys are the editor's, and the menu's entries are grey.
            if (state == DebugState.Running) onAction<PauseProgram> { tool.pause() }
            if (state != DebugState.Paused) return@apply
            onAction<ResumeProgram> { tool.resume() }
            onAction<StepOver> { tool.step(DebugStep.Over) }
            onAction<StepInto> { tool.step(DebugStep.Into) }
            onAction<StepOut> { tool.step(DebugStep.Out) }
            onAction<RunToCursor> { runToCursor() }
            onAction<EvaluateExpression> { evaluateExpression() }
            onAction<ShowHeldLine> { showHeldLine() }
        }
    }

    private fun breakpointsChanged() {
        val tool = debug?.takeIf { it.state != null } ?: return
        launch { tool.stopAt(linesToStopAt()) }
    }

    // Where the program is to stop, as it names files: by their name and package.
    private suspend fun linesToStopAt(): Map<DebugFile, Map<Int, String>> {
        val out = HashMap<DebugFile, Map<Int, String>>()
        suspend fun add(path: String, lines: (Rope) -> Map<Int, String>) {
            val rope = textOf(path) ?: return
            val file = Breakpoints.fileOf(path, rope)
            pathsOf[file] = path
            out[file] = out[file].orEmpty() + lines(rope)
        }
        for ((path, all) in breakpoints()) add(path) { rope -> all.associate { linesOf(listOf(it.mark), rope).single() to it.condition } }
        // Where one runs to it stops whatever a breakpoint there asks for.
        stopOnce?.let { (path, line) -> add(path) { mapOf(line to "") } }
        return out
    }

    private fun showBound(path: String, editor: EditorView) {
        val tool = debug
        val all = tool?.bound
        // While the program is only being built nobody can say what it has.
        editor.code.boundBreakpoints = if (all == null || tool.state == DebugState.Connecting) null
        else all.entries.firstOrNull { pathsOf[it.key] == path }?.value ?: emptySet()
    }

    private fun showHeld(path: String, editor: EditorView) {
        editor.code.held = heldAt.takeIf { heldIn == path }
    }

    private fun hold(path: String?, held: CodeView.Held?) {
        heldIn = path
        heldAt = held
        for ((each, editor) in editors) showHeld(each, editor)
    }

    /** Goes back to the line at which the program is held. */
    fun showHeldLine() {
        val path = heldIn ?: return
        val line = heldAt?.line ?: return
        goToHeld(path, line)
    }

    private fun goToHeld(path: String, line: Int) {
        if (files.activePath != path) {
            currentPlace()?.let { history.jumped(it, Place(path)) }
            open(path, record = false)
        }
        val at = LspPosition(line, 0)
        editors[path]?.reveal(LspRange(at, at))
        focusCode()
    }

    // Shows the line of [frame] in its file, if it is one of the project's, with what its variables are behind the lines.
    private suspend fun showFrame(frame: DebugFrame, values: List<DebugValue>) {
        val path = frame.file?.takeIf { frame.line >= 0 }?.let { pathOf(it) }
        // Meanwhile it may have gone on.
        if (debug?.frame !== frame) return
        if (path == null) return hold(null, null)
        if (stopOnce != null) {
            stopOnce = null
            breakpointsChanged()
        }
        if (values.isEmpty()) {
            hold(path, CodeView.Held(frame.line))
            return goToHeld(path, frame.line)
        }
        settled(listOf(path))
        val rope = editors[path]?.code?.document?.rope ?: return
        if (debug?.frame !== frame) return
        val tokenizer = Tokenizer.forFile(PathText.name(path))
        val lines = Highlighter(rope, tokenizer)
        // A JVM knows where the function begins, the others do not say.
        val first = if (frame.firstLine >= 0) frame.firstLine else InlineValues.firstLine(rope, tokenizer, frame.function, frame.line)
        hold(path, CodeView.Held(frame.line, InlineValues.beside(rope, lines, first, frame.line, values.associate { it.name to it.text })))
    }

    // Where the project has [file]: by its name, and of several so called by the package.
    private suspend fun pathOf(file: DebugFile): String? {
        pathsOf[file]?.let { return it }
        file.path?.let { path -> return path.takeIf { PathText.isInside(it, root) && fs.isFolder(it) == false }?.also { pathsOf[file] = it } }
        if (indexStale || index.files.isEmpty()) {
            indexStale = false
            index.scan()
            indexed++
        }
        val folder = file.inPackage.replace('.', '/')
        val named = index.files.filter { it.name == file.name }.sortedByDescending { PathText.parent(it.path).orEmpty().endsWith(folder) }
        for (candidate in named) {
            val rope = textOf(candidate.path) ?: continue
            if (Breakpoints.fileOf(candidate.path, rope) == file) return candidate.path.also { pathsOf[file] = it }
        }
        return null
    }

    // What runs in it goes on. The keys go back to the code.
    private fun hideTerminal() {
        if (bottomTool != BottomTool.Terminal) return
        bottomTool = null
        focusCode()
    }

    // As IntelliJ's key does: from elsewhere it goes to the terminal, from there it hides it.
    private fun toggleTerminal() {
        if (bottomTool == BottomTool.Terminal && terminals?.isFocused == true) return hideTerminal()
        val tool = terminalTool() ?: return
        bottomTool = BottomTool.Terminal
        tool.showShell()
    }

    private fun folderOf(path: String): String =
        if (path == root || tree.entryAt(path)?.isDirectory == true) path else PathText.parent(path) ?: root

    private fun count(n: Int, thing: String) = if (n == 1) "1 $thing" else "$n ${if (thing.endsWith("ch")) thing + "es" else thing + "s"}"

    private fun bottomTab(box: Div, name: String, on: Boolean, press: () -> Unit) {
        val palette = theme.palette
        box.div {
            id("bottomTab:$name")
            row(); itemsCenter(); h(24.px); px(8.px); rounded(4.px); cursorPointer(); keepFocus()
            role(Role.Tab); label(name); selected(on)
            if (on) bg(palette.surfacePressed) else hover { bg(palette.surfaceHover) }
            textColor(if (on) palette.text else palette.textMuted)
            text(name) { medium() }
            onClick { press() }
        }
    }

    // The files with problems, each with its problems in the order of the text.
    private fun problemFiles(): List<Pair<String, List<Diagnostic>>> {
        problemsChanged
        return languages.problems().map { file ->
            file.uri to file.diagnostics.sortedWith(compareBy({ it.range.start.line }, { it.range.start.character }))
        }
    }

    private fun relativeName(uri: String): Pair<String, String> {
        val path = languages.pathOf(uri) ?: return uri.substringAfterLast('/') to ""
        val relative = path.removePrefix(root.trimEnd('/', '\\')).trimStart('/', '\\')
        val name = relative.substringAfterLast('/').substringAfterLast('\\')
        return name to relative.dropLast(name.length).trimEnd('/', '\\')
    }

    private fun problemsTree(box: Div, files: List<Pair<String, List<Diagnostic>>>, phone: Boolean = false) {
        foldedChanged
        val palette = theme.palette
        val colors = CodeColors.forTheme(theme)
        if (files.isEmpty()) {
            box.div { p(12.px); text("No problems found") { textColor(palette.textMuted) } }
            return
        }
        val rows = ArrayList<TreeRow>()
        for ((uri, found) in files) {
            val open = uri !in folded
            rows += TreeRow(FileRow(uri, found.size), "", 0, expandable = true, expanded = open)
            if (open) for (problem in found) rows += TreeRow(ProblemRow(uri, problem), "", 1)
        }
        placesTree(
            box, rows, phone,
            onToggle = { toggleFolded((it.key as FileRow).uri) },
            onOpen = { row -> (row.key as? ProblemRow)?.let { openPlace(LspLocation(it.uri, it.problem.range)) } },
        ) { row ->
            when (val key = row.key) {
                is FileRow -> {
                    val (name, folder) = relativeName(key.uri)
                    text(name) { medium(); shrink0() }
                    if (folder.isNotEmpty()) text(folder) { textColor(palette.textMuted); maxLines(1) }
                    text(count(key.count, "problem")) { textColor(palette.textMuted); shrink0() }
                }
                is ProblemRow -> {
                    val problem = key.problem
                    text("●") { color(colors.of(problem.severity)); shrink0() }
                    text(problem.message.lineSequence().first()) {
                        maxLines(1)
                        if (phone) { ellipsis(); minW(0.px) }
                    }
                    text(if (phone) "${problem.range.start.line + 1}" else "${problem.range.start.line + 1}:${problem.range.start.character + 1}") {
                        textColor(palette.textMuted); shrink0()
                    }
                }
            }
        }
    }

    private fun findSummary(): String = findResult?.takeIf { !finding }?.let { r ->
        "${count(r.count, "match")}${if (r.truncated) " or more" else ""} in ${count(r.files.size, "file")}"
    } ?: if (finding) "Looking…" else ""

    /**
     * Find in Files: what to look for, its options, and the matches by file, each with its line.
     * On a [phone] it is the whole screen, with rows for a finger, and one tap opens a match.
     */
    private fun findPanel(box: Div, phone: Boolean = false) {
        val palette = theme.palette
        val query = findQuery
        val result = findResult
        foldedChanged
        if (phone) box.apply { bg(palette.window) }
        val height = if (phone) 44.px else 26.px
        fun field(row: Div) = row.textField(query.text, "Text to find", style = {
            id("findInFiles"); trackFocus(findField); autoFocus(); selectAllOnFocus(); includeComposition(); fontFamily("monospace")
            if (phone) { flex1(); minW(0.px) } else { w(320.px); minW(80.px) }
            // Down goes into the matches, as in IntelliJ; the field keeps its other keys.
            onKeyDown { event -> if (event.key == Keys.Down) findMatches.focus() else event.propagate() }
            // The matches are there already: this puts the keyboard away, which covers half of them.
            // With a keyboard of keys, Enter looks at once for what was just typed.
            onSubmit { if (phone) findMatches.focus() else findNow() }
        }) { findInFiles(findQuery.copy(text = it), typed = true) }
        if (phone) box.div {
            row(); itemsCenter(); gap(4.px); h(52.px); pl(8.px); pr(4.px); shrink0()
            field(this)
            button("×", ButtonVariant.Ghost) { id("closeFind"); label("Close"); size(44.px); textSize(20.px); shrink0(); onClick { bottomTool = null } }
        }
        box.div {
            row(); itemsCenter(); gap(4.px); px(8.px); pb(4.px); shrink0()
            if (!phone) field(this)
            findToggle(this, ".*", "Regular expression", query.regex, phone) { findInFiles(findQuery.copy(regex = !findQuery.regex)) }
            findToggle(this, "Aa", "Match case", query.matchCase, phone) { findInFiles(findQuery.copy(matchCase = !findQuery.matchCase)) }
            findToggle(this, "W", "Words", query.wholeWord, phone) { findInFiles(findQuery.copy(wholeWord = !findQuery.wholeWord)) }
            val edits = findEdits
            button("Edit in place", if (edits) ButtonVariant.Primary else ButtonVariant.Ghost) {
                id("findEdits"); h(height); shrink0(); keepFocus()
                enabled(result != null && result.files.isNotEmpty())
                onClick { toggleFindEdits() }
            }
            val isWrong = query.text.isNotEmpty() && query.pattern == null
            if (isWrong) text("Not a valid regular expression") { textColor(palette.danger); textSize(12.px) }
            else if (phone) text(findSummary()) { flex1(); minW(0.px); textEnd(); textColor(palette.textMuted); textSize(12.px) }
        }
        val replacement = replaceWith
        val done = replaced
        if (replacing) {
            box.div {
                row(); itemsCenter(); gap(4.px); px(8.px); pb(4.px); shrink0()
                textField(replacement, "Replace with", style = {
                    id("replaceInFiles"); includeComposition(); fontFamily("monospace")
                    if (phone) { flex1(); minW(0.px) } else w(320.px)
                }) { replaceWith = it }
                button("Replace all", ButtonVariant.Ghost) {
                    id("replaceAll"); h(height); shrink0(); keepFocus()
                    enabled(result != null && result.files.isNotEmpty() && !finding)
                    onClick { replaceAllInFiles() }
                }
                if (done != null && !phone) text(done) { textColor(palette.textMuted); textSize(12.px) }
            }
            if (done != null && phone) box.div { px(12.px); pb(4.px); shrink0(); text(done) { textColor(palette.textMuted); textSize(12.px) } }
        }
        val leftOut = if (query.text.isEmpty()) null else leftOut()
        if (leftOut != null) box.div { px(12.px); pb(4.px); shrink0(); text(leftOut) { textColor(palette.textMuted); textSize(12.px) } }
        if (result == null || result.files.isEmpty()) {
            val empty = when {
                query.text.isEmpty() -> "Type what to look for in every file of the project"
                finding || result == null -> "Looking…"
                else -> "Nothing found"
            }
            box.div { px(12.px); py(8.px); text(empty) { textColor(palette.textMuted) } }
            return
        }
        val places = findPlaces
        if (places != null) {
            if (places.places?.isTruncated == true) box.div {
                px(12.px); pb(4.px); shrink0()
                text("There are more places than are shown here. Look for something longer to see them.") { textColor(palette.textMuted); textSize(12.px) }
            }
            box.child(places)
            return
        }
        fun go(key: Any) {
            if (key is FoundRow) openFound(key.path, key.hit.offset, key.hit.length)
        }
        val rows = ArrayList<TreeRow>()
        for (file in result.files) {
            val open = "find:" + file.file.path !in folded
            rows += TreeRow(FoundFileRow(file.file.path, file.file.relative, file.hits.size), "", 0, expandable = true, expanded = open)
            if (open) for (hit in file.hits) rows += TreeRow(FoundRow(file.file.path, hit), "", 1)
        }
        val colors = CodeColors.forTheme(theme)
        placesTree(
            box, rows, phone,
            onToggle = { toggleFolded("find:" + (it.key as FoundFileRow).path) },
            onOpen = { row -> go(row.key) },
            style = { id("findResults"); trackFocus(findMatches) },
        ) { row ->
            when (val key = row.key) {
                is FoundFileRow -> {
                    val name = key.relative.substringAfterLast('/')
                    text(name) { medium(); shrink0() }
                    val folder = key.relative.dropLast(name.length).trimEnd('/')
                    if (folder.isNotEmpty()) text(folder) { textColor(palette.textMuted); maxLines(1) }
                    text(count(key.count, "match")) { textColor(palette.textMuted); shrink0() }
                }
                is FoundRow -> {
                    val hit = key.hit
                    text(if (phone) "${hit.line + 1}" else "${hit.line + 1}:${hit.column + 1}") { textColor(palette.textMuted); w((if (phone) 40 else 56).px); shrink0() }
                    codeLine(this, hit.preview, hit.previewStart, hit.length, phone)
                    // What the match becomes, as IntelliJ's preview shows it.
                    if (replacing) text("→ " + ProjectSearch.replacementOf(hit, query, replacement)) {
                        fontFamily("monospace"); maxLines(1); shrink0(); ml(8.px); textColor(palette.textMuted)
                    }
                }
            }
        }
    }

    // A line of code in a list, with what was found in it marked. A phone's row is narrow: of a long line it shows the part with the match.
    private fun codeLine(row: Div, line: String, from: Int, length: Int, phone: Boolean) {
        val cut = if (phone && from + length > PHONE_LINE) (from - PHONE_LEAD).coerceAtLeast(0) else 0
        val shown = if (cut > 0) "…" + line.substring(cut) else line
        val start = if (cut > 0) from - cut + 1 else from
        val end = (start + length).coerceAtMost(shown.length)
        val match = CodeColors.forTheme(theme).match
        row.text(shown) {
            fontFamily("monospace"); maxLines(1)
            if (phone) { ellipsis(); minW(0.px) }
            if (end > start) highlight(start, end, match)
        }
    }

    private fun findToggle(box: Div, mark: String, name: String, on: Boolean, phone: Boolean, flip: () -> Unit) {
        box.button(mark, if (on) ButtonVariant.Primary else ButtonVariant.Ghost) {
            id("find-$mark"); label(name); h((if (phone) 44 else 26).px); minW((if (phone) 44 else 28).px); shrink0(); keepFocus(); onClick { flip() }
        }
    }

    private fun usagesTree(box: Div, found: Usages?, phone: Boolean = false) {
        foldedChanged
        val palette = theme.palette
        if (found == null) return
        val rows = ArrayList<TreeRow>()
        for ((uri, here) in found.locations.groupBy { it.uri }) {
            val open = uri !in folded
            rows += TreeRow(FileRow(uri, here.size), "", 0, expandable = true, expanded = open)
            if (open) for (location in here.sortedWith(compareBy({ it.range.start.line }, { it.range.start.character }))) {
                rows += TreeRow(UsageRow(location), "", 1)
            }
        }
        placesTree(
            box, rows, phone,
            onToggle = { toggleFolded((it.key as FileRow).uri) },
            onOpen = { row -> (row.key as? UsageRow)?.let { openPlace(it.location) } },
        ) { row ->
            when (val key = row.key) {
                is FileRow -> {
                    val (name, folder) = relativeName(key.uri)
                    text(name) { medium(); shrink0() }
                    if (folder.isNotEmpty()) text(folder) { textColor(palette.textMuted); maxLines(1) }
                    text(count(key.count, found.what)) { textColor(palette.textMuted); shrink0() }
                }
                is UsageRow -> {
                    val start = key.location.range.start
                    text(if (phone) "${start.line + 1}" else "${start.line + 1}:${start.character + 1}") { textColor(palette.textMuted); w((if (phone) 40 else 56).px); shrink0() }
                    found.lines[key.location]?.let { line ->
                        val end = key.location.range.end
                        val from = (start.character - line.indent).coerceIn(0, line.text.length)
                        val length = if (end.line == start.line) end.character - start.character else line.text.length - from
                        codeLine(this, line.text, from, length, phone)
                    }
                }
            }
        }
    }

    // Beside the tool windows' names: which way to go.
    private fun hierarchySides(box: Div, tree: HierarchyTree, phone: Boolean = false) {
        for (side in HierarchySide.entries) if (side.isOfTypes == tree.side.isOfTypes) {
            box.button(side.name, if (tree.side == side) ButtonVariant.Primary else ButtonVariant.Ghost) {
                id("hierarchy-${side.name}"); h(placeHeight(phone)); keepFocus()
                onClick { askHierarchy?.let { if (tree.side != side) showHierarchy(tree.root, side, it) } }
            }
        }
    }

    private fun hierarchySummary(tree: HierarchyTree): String {
        hierarchyChanged
        val found = tree.top.calls
        return when {
            hierarchyAsked > 0 -> "Looking…"
            found == null -> ""
            found.isEmpty() -> when (tree.side) {
                HierarchySide.Callers -> "Nothing calls it"
                HierarchySide.Callees -> "It calls nothing"
                HierarchySide.Subtypes -> "Nothing extends it"
                HierarchySide.Supertypes -> "It extends nothing"
            }
            else -> count(found.size, tree.side.name.lowercase().removeSuffix("s"))
        }
    }

    /** The functions or types around one, each unfolding to those around it. */
    private fun hierarchyTree(box: Div, tree: HierarchyTree, phone: Boolean = false) {
        hierarchyChanged
        val palette = theme.palette
        val rows = tree.rows().map { TreeRow(it, "", it.depth, expandable = it.canOpen, expanded = it.isOpen) }
        // Enter and the arrows unfold; F4 goes there, as in IntelliJ. Heard around the tree, whose
        // own keys a handler on it would take away.
        val around = box.div()
        around.flex1().col().minH(0.px).onKeyDown { event ->
            val chosen = bottomSelected as? HierarchyTree.Node
            if (event.key == "f4" && chosen != null) goToStep(chosen) else event.propagate()
        }
        placesTree(
            around, rows, phone,
            onToggle = { row ->
                val node = row.key as HierarchyTree.Node
                if (node.isOpen) {
                    tree.close(node)
                    hierarchyChanged++
                } else {
                    openHierarchy(tree, node)
                }
            },
            onOpen = { row -> goToStep(row.key as HierarchyTree.Node) },
        ) { row ->
            val node = row.key as HierarchyTree.Node
            val times = node.call?.places?.size ?: 0
            val (name, folder) = relativeName(node.target.uri)
            div {
                row(); itemsCenter(); gap(6.px); flex1(); minW(0.px)
                // A double click goes there, as in IntelliJ; the arrow is what unfolds.
                onMouseDown { event -> if (event.clickCount == 2 && event.pointer != PointerKind.Touch) goToStep(node) else event.propagate() }
                text(node.item.name) { medium(); fontFamily("monospace"); shrink0() }
                // A finger's tap on the row unfolds it, so the place takes one of its own.
                div {
                    shrink0(); cursorPointer(); hover { textColor(palette.accent) }; textColor(palette.textMuted)
                    if (phone) { h(placeHeight(true)); row(); itemsCenter(); px(4.px); textColor(palette.accent) }
                    onClick { event -> byFinger(event) { goToStep(node) } }
                    text("$name:${node.target.range.start.line + 1}")
                }
                if (times > 1) text(count(times, "call")) { textColor(palette.textMuted); shrink0() }
                if (node.isRecursive) text(if (tree.side.isOfTypes) "stands above already" else "calls itself") { textColor(palette.textMuted); shrink0() }
                if (folder.isNotEmpty()) text(folder) { textColor(palette.textMuted); maxLines(1) }
            }
        }
    }

    private fun goToStep(node: HierarchyTree.Node) {
        val target = node.target
        if (!openPlace(target)) note("${target.uri.substringAfterLast('/')} is outside the project")
    }

    private fun toggleFolded(uri: String) {
        if (!folded.remove(uri)) folded.add(uri)
        foldedChanged++
    }

    private fun editorArea(box: Div) {
        if (groupList.size == 1) {
            group(box, 0)
        } else {
            box.splitPane(splitWidth, { splitWidth = it }, minSize = 200f, first = { group(this, 0) }, second = { group(this, 1) })
        }
    }

    /** An editor group: its tabs over the file in front. */
    private fun group(box: Div, index: Int) {
        val palette = theme.palette
        val files = groupList[index]
        val editor = files.activePath?.let { editors[it] }
        box.div {
            id("group$index")
            col(); flex1(); minW(0.px); minH(0.px)
            // A press anywhere in a group makes it the one keys and new files go to.
            onMouseDown { event ->
                if (activeGroup != index) {
                    activeGroup = index
                    files.activePath?.let { selected = it }
                }
                event.propagate()
            }
            child(tabViews[index])
            if (editor != null) {
                child(editor)
            } else {
                emptyGroup(this)
            }
        }
    }

    // An editor group without a file says how to get one, as IntelliJ's empty editor does:
    // each line is a command with its keys, and a click runs it.
    private fun emptyGroup(box: Div) {
        val palette = theme.palette
        val hints = ArrayList<Hint>()
        hints += Hint("Search everywhere", SearchEverywhere) { openSearchEverywhere() }
        hints += Hint("Go to file", GoToFile) { openGoToFile() }
        hints += Hint("Go to class", GoToClass) { openGoToSymbol(classes = true) }
        hints += Hint("Recent files", RecentFilesAction) { openRecent() }
        hints += Hint("Find action", ToggleCommandPalette) {
            paletteQuery = ""
            paletteOpen = true
        }
        onOpenFile?.let { ask -> hints += Hint("Open file", OpenFile, ask) }
        onOpenFolder?.let { ask -> hints += Hint("Open folder", OpenFolder, ask) }
        box.div {
            col(); flex1(); center(); gap(10.px); minH(0.px)
            text("No file open") { color(palette.textMuted) }
            div {
                col(); gap(2.px)
                for (hint in hints) {
                    div {
                        id("hint:${hint.action.name}")
                        row(); itemsCenter(); gap(16.px); h(24.px); px(8.px); rounded(6.px)
                        cursorPointer(); keepFocus()
                        role(Role.Button); label(hint.label)
                        hover { bg(palette.surfaceHover) }
                        active { bg(palette.surfacePressed) }
                        text(hint.label) { color(palette.textMuted); textSize(12.px); grow() }
                        val keys = if (hint.action == SearchEverywhere) (if (doubleShift) DOUBLE_SHIFT else "") else keysOf(hint.action)
                        text(keys) { color(palette.accent); textSize(12.px) }
                        onClick { hint.run() }
                    }
                }
            }
        }
    }

    private class Hint(val label: String, val action: Action, val run: () -> Unit)

    /**
     * Search Everywhere, at the top like go-to-file: one field over the tabs All, Classes,
     * Files, Symbols and Actions. Tab and Shift+Tab change the tab, the arrows move through
     * the lines, Enter takes the first one.
     */
    private fun searchEverywhere(box: Div) {
        val open = everywhereOpen
        val query = everywhereQuery
        val tab = everywhereTab
        val listing = symbolsListing
        val listed = index.files.isNotEmpty()
        box.popover(open, onClose = { everywhereOpen = false }, Placement.Top) {
            val palette = theme.palette
            val window = Kpui.currentWindow()
            val hits = everywhereHits(window)
            val pick = { hit: EverywhereHit ->
                everywhereOpen = false
                when (hit) {
                    is EverywhereHit.File -> open(hit.match.file.path)
                    is EverywhereHit.Symbol -> openAt(hit.match.symbol.file.path, hit.match.symbol.offset)
                    // To what had the focus before the search took it, as the command palette sends it.
                    is EverywhereHit.Command -> window?.dispatch(hit.action, window.focusBehindPopovers)
                }
                Unit
            }
            id("everywhere")
            val size = windowSize()
            val phone = windowSizeClass() == SizeClass.Compact
            col(); gap(4.px); p(6.px); w(minOf(680f, size.width - 16f).coerceAtLeast(0f).px)
            if (phone) h((size.height - SystemAppearance.safeArea.vertical - 16f).coerceAtLeast(0f).px)
            bg(palette.surface); border(1.px); borderColor(palette.border); rounded(8.px); shadowMd()
            role(Role.Dialog); label("Search everywhere")
            onKeyDown { event ->
                when (event.key) {
                    Keys.Down -> event.window.focusNext()
                    Keys.Up -> event.window.focusPrevious()
                    Keys.Tab -> {
                        val tabs = SearchTab.entries
                        val step = if (event.modifiers.shift) tabs.size - 1 else 1
                        everywhereTab = tabs[(everywhereTab.ordinal + step) % tabs.size]
                    }
                    else -> event.propagate()
                }
            }
            div {
                id("everywhereTabs")
                row(); itemsCenter(); gap(2.px); px(2.px); shrink0()
                role(Role.TabList)
                for (one in SearchTab.entries) {
                    val shown = one == tab
                    div {
                        id("tab:${one.name}")
                        row(); itemsCenter(); h(if (phone) 40.px else 26.px); px(10.px); rounded(6.px)
                        cursorPointer(); keepFocus()
                        role(Role.Tab); label(one.title); selected(shown)
                        if (shown) bg(palette.surfacePressed)
                        hover { bg(if (shown) palette.surfacePressed else palette.surfaceHover) }
                        textColor(if (shown) palette.text else palette.textMuted)
                        text(one.title) { textSize(12.px); if (shown) medium() }
                        onClick { everywhereTab = one }
                    }
                }
            }
            val placeholder = when (tab) {
                SearchTab.All -> "Classes, files, symbols and actions"
                SearchTab.Classes -> "Class name"
                SearchTab.Files -> "File name"
                SearchTab.Symbols -> "Symbol name"
                SearchTab.Actions -> "Action"
            }
            textField(query, placeholder, style = {
                includeComposition(); id("everywhereQuery"); onSubmit { everywhereHits(window).firstOrNull()?.let(pick) }
            }) { everywhereQuery = it }
            div {
                id("everywhereList")
                col(); overflowYScroll()
                if (phone) { flex1(); minH(0.px) } else maxH(440.px)
                if (hits.isEmpty()) {
                    val note = when {
                        query.isBlank() && tab == SearchTab.Actions -> "Type what to do: split finds Split right"
                        query.isBlank() && tab == SearchTab.Classes -> "Type the name of a class: KM finds KeyboardModel"
                        query.isBlank() && tab == SearchTab.Symbols -> "Type a name: Outer.inner looks inside a class"
                        query.isBlank() -> "Type a name. Tab goes on to classes, files, symbols and actions alone"
                        !listed -> "Listing the project…"
                        listing -> "Reading the project…"
                        tab == SearchTab.Files || tab == SearchTab.Actions -> "Nothing found"
                        else -> leftOut() ?: "Nothing found"
                    }
                    text(note) { px(10.px); py(8.px); textColor(palette.textMuted) }
                }
                var group: String? = null
                for ((i, hit) in hits.withIndex()) {
                    // On All, each kind under its title.
                    val title = when (hit) {
                        is EverywhereHit.File -> if (hit.recent) "Recent files" else "Files"
                        is EverywhereHit.Symbol -> if (hit.classLike) "Classes" else "Symbols"
                        is EverywhereHit.Command -> "Actions"
                    }
                    if (title != group && (tab == SearchTab.All || hit is EverywhereHit.File && hit.recent)) {
                        text(title) { px(10.px); pt(if (group == null) 2.px else 8.px); pb(2.px); textSize(11.px); semibold(); textColor(palette.textMuted) }
                    }
                    group = title
                    div {
                        row(); itemsCenter(); gap(8.px); h(if (phone) 44.px else 30.px); px(10.px); rounded(4.px)
                        cursorPointer(); focusable(); role(Role.MenuItem)
                        if (i == 0) bg(palette.surfaceHover)
                        hover { bg(palette.surfaceHover) }
                        focusVisible { bg(palette.surfaceHover) }
                        when (hit) {
                            is EverywhereHit.File -> {
                                id("file:${hit.match.file.path}")
                                label(hit.match.file.relative)
                                fileCells(this, hit.match, palette)
                            }
                            is EverywhereHit.Symbol -> {
                                val symbol = hit.match.symbol
                                id("symbol:${symbol.file.relative}:${symbol.offset}")
                                label(symbolLabel(symbol))
                                symbolCells(this, hit.match, palette)
                            }
                            is EverywhereHit.Command -> {
                                id("action:${hit.action.name}")
                                label(hit.action.label)
                                div { row(); shrink0(); marked(this, hit.action.label, hit.positions, 0, palette) }
                                div { flex1() }
                                if (hit.keys != null) text(hit.keys) { textColor(palette.textMuted); textSize(12.px) }
                            }
                        }
                        onClick { pick(hit) }
                    }
                }
            }
        }.motion(theme.motion.dialog)
    }

    // A file in a list of matches: its name with the letters found, then its folder.
    private fun fileCells(row: Div, match: FileMatch, palette: Palette) {
        val nameStart = match.file.relative.length - match.file.name.length
        row.div { row(); shrink0(); marked(this, match.file.name, match.positions, nameStart, palette) }
        val folder = match.file.relative.dropLast(match.file.name.length).trimEnd('/')
        if (folder.isNotEmpty()) row.text(folder) { textColor(palette.textMuted); textSize(12.px); maxLines(1); ellipsis(); minW(0.px) }
    }

    // A declaration in a list of matches: a letter for its kind, its name, the class it is in, its file.
    private fun symbolCells(row: Div, match: SymbolMatch, palette: Palette) {
        val symbol = match.symbol
        row.text(kindLetter(symbol.kind)) {
            w(16.px); shrink0(); textSize(12.px); semibold(); textColor(palette.textMuted)
        }
        row.div { row(); shrink0(); marked(this, symbol.name, match.positions, 0, palette) }
        if (symbol.container != null) row.text("in ${symbol.container}") { shrink0(); textColor(palette.textMuted); textSize(12.px) }
        row.div { flex1() }
        row.text(symbol.file.relative) { textColor(palette.textMuted); textSize(12.px); maxLines(1); ellipsis(); minW(0.px) }
    }

    private fun symbolLabel(symbol: ProjectSymbol): String =
        listOfNotNull(symbol.name, kindName(symbol.kind), symbol.container?.let { "in $it" }, symbol.file.relative).joinToString(", ")

    /** The search for a file by name, at the top like the command palette. */
    private fun goToFile(box: Div) {
        val open = goToFileOpen
        val query = goToQuery
        val listed = index.files.isNotEmpty()
        box.popover(open, onClose = { goToFileOpen = false }, Placement.Top) {
            val palette = theme.palette
            val matches = fileMatches()
            val pick = { match: FileMatch ->
                goToFileOpen = false
                open(match.file.path)
            }
            id("goToFile")
            // On a phone it fills the window above the keyboard, as the command palette does.
            val size = windowSize()
            val phone = windowSizeClass() == SizeClass.Compact
            col(); gap(4.px); p(6.px); w(minOf(560f, size.width - 16f).coerceAtLeast(0f).px)
            if (phone) h((size.height - SystemAppearance.safeArea.vertical - 16f).coerceAtLeast(0f).px)
            bg(palette.surface); border(1.px); borderColor(palette.border); rounded(8.px); shadowMd()
            role(Role.Dialog); label("Go to file")
            onKeyDown { event ->
                when (event.key) {
                    Keys.Down -> event.window.focusNext()
                    Keys.Up -> event.window.focusPrevious()
                    else -> event.propagate()
                }
            }
            textField(query, "File name", style = { includeComposition(); id("goToQuery"); onSubmit { matches.firstOrNull()?.let(pick) } }) { goToQuery = it }
            div {
                col(); overflowYScroll()
                if (phone) { flex1(); minH(0.px) } else maxH(400.px)
                if (matches.isEmpty()) {
                    text(if (!listed) "Listing the project…" else "No matching file") { px(10.px); py(8.px); textColor(palette.textMuted) }
                }
                for ((i, match) in matches.withIndex()) {
                    div {
                        id(match.file.path)
                        row(); itemsCenter(); gap(12.px); h(if (phone) 44.px else 30.px); px(10.px); rounded(4.px)
                        cursorPointer(); focusable(); role(Role.MenuItem); label(match.file.relative)
                        if (i == 0) bg(palette.surfaceHover)
                        hover { bg(palette.surfaceHover) }
                        focusVisible { bg(palette.surfaceHover) }
                        fileCells(this, match, palette)
                        onClick { pick(match) }
                    }
                }
            }
            // A phone's bar has one magnifier, and no key for the search inside the files.
            if (phone) div {
                val words = if (query.isBlank()) "Find in files" else "Find “${query.trim()}” in files"
                id("goToText")
                row(); itemsCenter(); gap(10.px); h(44.px); px(10.px); shrink0(); rounded(4.px); cursorPointer(); focusable()
                role(Role.MenuItem); label(words)
                hover { bg(palette.surfaceHover) }
                active { bg(palette.surfacePressed) }
                focusVisible { bg(palette.surfaceHover) }
                icon(SEARCH_ICON) { size(18.px); shrink0(); stroke(1.75f); color(palette.accent) }
                text(words) { maxLines(1); ellipsis(); minW(0.px); textColor(palette.accent) }
                onClick {
                    goToFileOpen = false
                    openFindTool(replace = false, text = query.trim().ifEmpty { null })
                }
            }
        }.motion(theme.motion.dialog)
    }

    /**
     * The search for a declaration of the project by its name, at the top like go-to-file:
     * each with a letter for its kind, the class it is in, and its file.
     */
    private fun goToSymbol(box: Div) {
        val open = goToSymbolOpen
        val query = symbolQuery
        val classes = symbolClassesOnly
        val listing = symbolsListing
        box.popover(open, onClose = { goToSymbolOpen = false }, Placement.Top) {
            val palette = theme.palette
            val matches = symbolMatches()
            val pick = { match: SymbolMatch ->
                goToSymbolOpen = false
                openAt(match.symbol.file.path, match.symbol.offset)
            }
            id("goToSymbol")
            val size = windowSize()
            val phone = windowSizeClass() == SizeClass.Compact
            col(); gap(4.px); p(6.px); w(minOf(640f, size.width - 16f).coerceAtLeast(0f).px)
            if (phone) h((size.height - SystemAppearance.safeArea.vertical - 16f).coerceAtLeast(0f).px)
            bg(palette.surface); border(1.px); borderColor(palette.border); rounded(8.px); shadowMd()
            role(Role.Dialog); label(if (classes) "Go to class" else "Go to symbol")
            onKeyDown { event ->
                when (event.key) {
                    Keys.Down -> event.window.focusNext()
                    Keys.Up -> event.window.focusPrevious()
                    else -> event.propagate()
                }
            }
            textField(query, if (classes) "Class name" else "Symbol name", style = {
                includeComposition(); id("symbolQuery"); onSubmit { symbolMatches().firstOrNull()?.let(pick) }
            }) { symbolQuery = it }
            div {
                col(); overflowYScroll()
                if (phone) { flex1(); minH(0.px) } else maxH(400.px)
                if (matches.isEmpty()) {
                    val note = when {
                        listing -> "Reading the project…"
                        query.isBlank() -> if (classes) "Type the name of a class: KM finds KeyboardModel" else "Type a name: Outer.inner looks inside a class"
                        else -> leftOut() ?: if (classes) "No matching class" else "No matching declaration"
                    }
                    text(note) { px(10.px); py(8.px); textColor(palette.textMuted) }
                }
                for ((i, match) in matches.withIndex()) {
                    val symbol = match.symbol
                    div {
                        id("symbol:${symbol.file.relative}:${symbol.offset}")
                        row(); itemsCenter(); gap(8.px); h(if (phone) 44.px else 30.px); px(10.px); rounded(4.px)
                        cursorPointer(); focusable(); role(Role.MenuItem)
                        label(symbolLabel(symbol))
                        if (i == 0) bg(palette.surfaceHover)
                        hover { bg(palette.surfaceHover) }
                        focusVisible { bg(palette.surfaceHover) }
                        symbolCells(this, match, palette)
                        onClick { pick(match) }
                    }
                }
            }
        }.motion(theme.motion.dialog)
    }

    private fun kindLetter(kind: SymbolKind): String = when (kind) {
        SymbolKind.Namespace -> "N"
        SymbolKind.Class -> "C"
        SymbolKind.Interface -> "I"
        SymbolKind.Object -> "O"
        SymbolKind.Enum -> "E"
        SymbolKind.Function -> "f"
        SymbolKind.Property -> "p"
    }

    private fun kindName(kind: SymbolKind): String = when (kind) {
        SymbolKind.Namespace -> "namespace"
        SymbolKind.Class -> "class"
        SymbolKind.Interface -> "interface"
        SymbolKind.Object -> "object"
        SymbolKind.Enum -> "enum"
        SymbolKind.Function -> "function"
        SymbolKind.Property -> "property"
    }

    // The classes of the project in the language of [forPath], Java or C#, for Generate: open
    // files as they are in their editors, the others as on disk.
    private suspend fun projectClasses(forPath: String): List<CsClass> {
        val java = forPath.endsWith(".java")
        val open = HashMap<String, Rope>()
        for ((path, editor) in editors) if (!editor.loading && editor.path == path) open[path] = editor.code.document.rope
        if (indexStale || index.files.isEmpty()) {
            indexStale = false
            index.scan()
        }
        val sources = nearFiles().filter { it.path.endsWith(if (java) ".java" else ".cs") }.take(MAX_GENERATE_FILES)
        val out = ArrayList<CsClass>()
        val read = withContext(Dispatchers.Default) {
            sources.readAtOnce { file ->
                val rope = open[file.path] ?: Rope.of(fs.read(file.path))
                if (java) JavaCode.classes(rope) else CSharpCode.classes(rope)
            }
        }
        for (classes in read) out += classes.orEmpty()
        return out
    }

    // What each file of the project offers for imports, as last read from disk; open files
    // are read from their editors each time. Forgotten when the folder changes.
    private class Scanned(val symbols: List<ImportSymbol>, val implicit: Set<String>)

    private val scannedFiles = HashMap<String, Scanned>()
    private var scannedAt = 0

    // The names the project's files declare for imports, and the namespaces the C# file at
    // [forPath] has without a using: the implicit ones of its own project file and the global
    // usings beside it, not those of another project in the same folder.
    private suspend fun projectImports(forPath: String): ProjectImports {
        val open = HashMap<String, Rope>()
        for ((path, editor) in editors) if (!editor.loading && editor.path == path) open[path] = editor.code.document.rope
        if (scannedAt != filesVersion) {
            scannedAt = filesVersion
            scannedFiles.clear()
        }
        indexedFiles()
        val symbols = ArrayList<ImportSymbol>()
        val implicit = HashSet<String>()
        val sources = nearFiles().filter { ImportLanguage.of(it.name) != null || it.name.endsWith(".csproj") }.take(MAX_IMPORT_FILES)
        // The folder of the project file nearest above a path; "" where there is none.
        val projects = sources.filter { it.name.endsWith(".csproj") }.map { it.path.substringBeforeLast('/') + "/" }
        fun projectOf(path: String) = projects.filter { path.startsWith(it) }.maxByOrNull { it.length } ?: ""
        val own = projectOf(forPath)
        val missing = sources.filter { it.path in open || it.path !in scannedFiles }
        val read = withContext(fs.readsOn) { missing.readAtOnce { scan(it.path, open[it.path] ?: Rope.of(fs.read(it.path))) } }
        val now = HashMap<String, Scanned>()
        for ((i, file) in missing.withIndex()) {
            val scanned = read[i] ?: continue
            now[file.path] = scanned
            if (file.path !in open) scannedFiles[file.path] = scanned
        }
        for (file in sources) {
            val scanned = now[file.path] ?: scannedFiles[file.path]?.takeIf { file.path !in open } ?: continue
            symbols += scanned.symbols
            if (scanned.implicit.isNotEmpty() && projectOf(file.path) == own) implicit += scanned.implicit
        }
        return ProjectImports(symbols, implicit)
    }

    private fun scan(path: String, rope: Rope): Scanned = when {
        path.endsWith(".csproj") -> Scanned(emptyList(), ImportSymbols.implicitUsings(rope.toString()))
        path.endsWith(".cs") -> Scanned(ImportSymbols.scan(path, rope), ImportSymbols.globalUsings(rope))
        else -> Scanned(ImportSymbols.scan(path, rope), emptySet())
    }

    // The texts of the open files but [editor]'s, whose names its completion proposes.
    private fun otherTexts(editor: EditorView): List<Rope> =
        editors.values.mapNotNull { if (it === editor || it.loading) null else it.code.document.rope }

    // The declarations of the file in front that match [query]: all of them in the order of
    // the file, or those whose name contains it, those starting with it first.
    private fun structureMatches(query: String): List<OutlineSymbol> {
        val code = activeEditor?.code ?: return emptyList()
        val all = Outline.of(code.document.rope, code.tokenizer)
        val q = query.trim()
        if (q.isEmpty()) return all
        val starting = all.filter { it.name.startsWith(q, ignoreCase = true) }
        return starting + all.filter { !it.name.startsWith(q, ignoreCase = true) && it.name.contains(q, ignoreCase = true) }
    }

    /**
     * The declarations of the file in front in a popup, as IntelliJ's file structure shows
     * them: indented by the classes they are in, narrowed by typing; a pick puts the caret on
     * the name. Full screen above the keyboard on a phone, like go-to-file.
     */
    private fun fileStructure(box: Div) {
        val open = structureOpen
        val query = structureQuery
        box.popover(open, onClose = { structureOpen = false }, Placement.Top) {
            val palette = theme.palette
            val editor = activeEditor
            val matches = if (open) structureMatches(query) else emptyList()
            val pick = { symbol: OutlineSymbol ->
                structureOpen = false
                editor?.code?.showOffset(symbol.offset)
            }
            id("fileStructure")
            val size = windowSize()
            val phone = windowSizeClass() == SizeClass.Compact
            col(); gap(4.px); p(6.px); w(minOf(560f, size.width - 16f).coerceAtLeast(0f).px)
            if (phone) h((size.height - SystemAppearance.safeArea.vertical - 16f).coerceAtLeast(0f).px)
            bg(palette.surface); border(1.px); borderColor(palette.border); rounded(8.px); shadowMd()
            role(Role.Dialog); label("File structure")
            onKeyDown { event ->
                when (event.key) {
                    Keys.Down -> event.window.focusNext()
                    Keys.Up -> event.window.focusPrevious()
                    else -> event.propagate()
                }
            }
            textField(query, "Declaration", style = {
                id("structureQuery"); onSubmit { matches.firstOrNull()?.let(pick) }
            }) { structureQuery = it }
            div {
                col(); overflowYScroll()
                if (phone) { flex1(); minH(0.px) } else maxH(400.px)
                if (matches.isEmpty()) {
                    val empty = if (query.isBlank()) "No declarations in this file" else "No matching declaration"
                    text(empty) { px(10.px); py(8.px); textColor(palette.textMuted) }
                }
                val indent = query.isBlank()
                for ((i, symbol) in matches.withIndex()) {
                    div {
                        id("symbol-${symbol.offset}")
                        row(); itemsCenter(); gap(10.px); h(if (phone) 44.px else 28.px); rounded(4.px)
                        pl((10f + if (indent) symbol.depth * 16f else 0f).px); pr(10.px)
                        cursorPointer(); focusable(); role(Role.MenuItem); label(symbol.name)
                        if (i == 0) bg(palette.surfaceHover)
                        hover { bg(palette.surfaceHover) }
                        focusVisible { bg(palette.surfaceHover) }
                        val type = symbol.kind != SymbolKind.Function && symbol.kind != SymbolKind.Property
                        text(SYMBOL_MARKS.getValue(symbol.kind)) {
                            w(14.px); shrink0(); textCenter(); textSize(12.px); medium()
                            textColor(if (type) palette.accent else palette.textMuted)
                        }
                        text(symbol.name) { maxLines(1) }
                        val owner = symbol.owner
                        if (owner != null) text("in $owner") { shrink0(); textColor(palette.textMuted); textSize(12.px) }
                        onClick { pick(symbol) }
                    }
                }
            }
        }.motion(theme.motion.dialog)
    }

    /** The files opened lately, as IntelliJ's Recent Files (Ctrl+E) lists them: the one before first, so Enter goes back to it. */
    private fun recentFiles(box: Div) {
        val open = recentOpen
        val query = recentQuery
        box.popover(open, onClose = { recentOpen = false }, Placement.Top) {
            val palette = theme.palette
            tabsChanged
            val matches = if (open) recentMatches() else emptyList()
            val pick = { match: FileMatch ->
                recentOpen = false
                open(match.file.path)
            }
            id("recentFiles")
            val size = windowSize()
            val phone = windowSizeClass() == SizeClass.Compact
            col(); gap(4.px); p(6.px); w(minOf(480f, size.width - 16f).coerceAtLeast(0f).px)
            if (phone) h((size.height - SystemAppearance.safeArea.vertical - 16f).coerceAtLeast(0f).px)
            bg(palette.surface); border(1.px); borderColor(palette.border); rounded(8.px); shadowMd()
            role(Role.Dialog); label("Recent files")
            onKeyDown { event ->
                when (event.key) {
                    Keys.Down -> event.window.focusNext()
                    Keys.Up -> event.window.focusPrevious()
                    else -> event.propagate()
                }
            }
            text("Recent files") { px(6.px); pt(2.px); textSize(12.px); medium(); textColor(palette.textMuted) }
            textField(query, "File name", style = { id("recentQuery"); onSubmit { matches.firstOrNull()?.let(pick) } }) { recentQuery = it }
            div {
                col(); overflowYScroll()
                if (phone) { flex1(); minH(0.px) } else maxH(400.px)
                if (matches.isEmpty()) {
                    text(if (query.isBlank()) "No other file opened yet" else "No matching file") { px(10.px); py(8.px); textColor(palette.textMuted) }
                }
                for ((i, match) in matches.withIndex()) {
                    div {
                        id("recent:" + match.file.path)
                        row(); itemsCenter(); gap(12.px); h(if (phone) 44.px else 30.px); px(10.px); rounded(4.px)
                        cursorPointer(); focusable(); role(Role.MenuItem); label(match.file.relative)
                        if (i == 0) bg(palette.surfaceHover)
                        hover { bg(palette.surfaceHover) }
                        focusVisible { bg(palette.surfaceHover) }
                        val nameStart = match.file.relative.length - match.file.name.length
                        div { row(); shrink0(); marked(this, match.file.name, match.positions, nameStart, palette) }
                        if (editors[match.file.path]?.isModified == true) div { w(6.px); h(6.px); shrink0(); roundedFull(); bg(palette.accent) }
                        val folder = match.file.relative.dropLast(match.file.name.length).trimEnd('/')
                        if (folder.isNotEmpty()) text(folder) { textColor(palette.textMuted); textSize(12.px); maxLines(1) }
                        onClick { pick(match) }
                    }
                }
            }
        }.motion(theme.motion.dialog)
    }

    /** The marked lines of all files, as IntelliJ's Shift+F11 lists them: what each says, and where it is. */
    private fun bookmarkList(box: Div) {
        val open = bookmarksOpen
        val query = bookmarkQuery
        box.popover(open, onClose = { bookmarksOpen = false }, Placement.Top) {
            val palette = theme.palette
            tabsChanged
            val prefix = root.trimEnd('/', '\\') + "/"
            val all = if (open) bookmarks() else emptyList()
            val shown = all.filter { it.mark.text.contains(query, ignoreCase = true) || it.path.removePrefix(prefix).contains(query, ignoreCase = true) }
            val pick = { bookmark: FileBookmark ->
                bookmarksOpen = false
                goTo(bookmark)
            }
            id("bookmarks")
            val size = windowSize()
            val phone = windowSizeClass() == SizeClass.Compact
            col(); gap(4.px); p(6.px); w(minOf(620f, size.width - 16f).coerceAtLeast(0f).px)
            if (phone) h((size.height - SystemAppearance.safeArea.vertical - 16f).coerceAtLeast(0f).px)
            bg(palette.surface); border(1.px); borderColor(palette.border); rounded(8.px); shadowMd()
            role(Role.Dialog); label("Bookmarks")
            onKeyDown { event ->
                when (event.key) {
                    Keys.Down -> event.window.focusNext()
                    Keys.Up -> event.window.focusPrevious()
                    else -> event.propagate()
                }
            }
            text("Bookmarks") { px(6.px); pt(2.px); textSize(12.px); medium(); textColor(palette.textMuted) }
            textField(query, "Text or file name", style = { id("bookmarkQuery"); onSubmit { shown.firstOrNull()?.let(pick) } }) { bookmarkQuery = it }
            div {
                col(); overflowYScroll()
                if (phone) { flex1(); minH(0.px) } else maxH(400.px)
                if (shown.isEmpty()) {
                    // How to make one, for who opens the empty list first.
                    val key = keysOf(EditAction(EditCommand.ToggleBookmark))
                    text(if (all.isNotEmpty()) "No matching bookmark" else if (phone || key.isEmpty()) "No line is marked yet. The menu of the code adds a bookmark" else "No line is marked yet. $key marks the line of the caret") {
                        px(10.px); py(8.px); textColor(palette.textMuted)
                    }
                }
                for ((i, bookmark) in shown.withIndex()) {
                    val place = "${bookmark.path.removePrefix(prefix)}:${bookmark.mark.line + 1}"
                    div {
                        id("bookmark:$place")
                        row(); itemsCenter(); gap(12.px); h(if (phone) 52.px else 30.px); pl(10.px); pr(4.px); rounded(4.px)
                        cursorPointer(); focusable(); role(Role.MenuItem); label("${bookmark.mark.text}, $place")
                        if (i == 0) bg(palette.surfaceHover)
                        hover { bg(palette.surfaceHover) }
                        focusVisible { bg(palette.surfaceHover) }
                        onKeyDown { event ->
                            if (event.key != Keys.Delete) {
                                event.propagate()
                            } else {
                                // The row goes, and the keys go on in the one that takes its place.
                                if (i < shown.lastIndex) event.window.focusNext() else event.window.focusPrevious()
                                remove(bookmark)
                            }
                        }
                        div {
                            if (phone) { col(); gap(2.px) } else { row(); itemsCenter(); gap(12.px) }
                            flex1(); minW(0.px)
                            text(bookmark.mark.text.ifEmpty { "Empty line" }) {
                                if (!phone) flex1()
                                minW(0.px); maxLines(1); fontFamily("monospace"); textSize(12.px)
                                if (bookmark.mark.text.isEmpty()) textColor(palette.textMuted)
                            }
                            text(place.substringAfterLast('/')) { if (!phone) shrink0(); maxLines(1); textColor(palette.textMuted); textSize(12.px) }
                        }
                        iconButton(Icons.Close, "Remove bookmark") {
                            size(if (phone) 44.px else 24.px); p(if (phone) 13.px else 5.px); textColor(palette.textMuted)
                            // Down goes from row to row; Delete is this button's key.
                            focusable(false)
                            onClick { remove(bookmark) }
                        }
                        onClick { pick(bookmark) }
                    }
                }
            }
        }.motion(theme.motion.dialog)
    }

    /** IntelliJ's Go to Line:Column (Ctrl+G): a line, or a line and a column, both counted from 1. */
    private fun goToLine(box: Div) {
        val open = goToLineOpen
        val query = lineQuery
        box.popover(open, onClose = { goToLineOpen = false }, Placement.Top) {
            val palette = theme.palette
            val code = activeEditor?.code
            val lines = code?.document?.rope?.lineCount ?: 0
            val target = parseLineColumn(query)
            // What is typed now, which may be newer than this frame.
            val go = {
                val now = parseLineColumn(lineQuery)
                if (now != null && code != null) {
                    goToLineOpen = false
                    code.goToLine(now.first - 1, now.second - 1)
                }
            }
            id("goToLine")
            col(); gap(6.px); p(10.px); w(minOf(320f, windowSize().width - 16f).coerceAtLeast(0f).px)
            bg(palette.surface); border(1.px); borderColor(palette.border); rounded(8.px); shadowMd()
            role(Role.Dialog); label("Go to line")
            text("Go to Line:Column") { textSize(12.px); medium(); textColor(palette.textMuted) }
            textField(query, "Line:Column", style = { id("lineQuery"); fontFamily("monospace"); selectAllOnFocus(); onSubmit { go() } }) { lineQuery = it }
            val hint = if (target == null && query.isNotBlank()) "A line number, or line:column" else "$lines lines"
            text(hint) { textSize(11.px); textColor(palette.textMuted) }
        }.motion(theme.motion.dialog)
    }

    /** The prompt for the name of something new in the project, or for a new name: what it is for, the field, what is wrong with it. */
    private fun namePrompt(box: Div) {
        val asked = naming
        val typed = nameText
        val wrong = nameProblem
        box.popover(asked != null, onClose = { naming = null }, Placement.Top) {
            if (asked == null) return@popover
            val palette = theme.palette
            val title = when (asked.kind) {
                FilePrompt.NewFile -> "New file"
                FilePrompt.NewFolder -> "New folder"
                FilePrompt.Rename -> "Rename ${PathText.name(asked.at)}"
                FilePrompt.Language -> "Describe a language for files that end in"
            }
            id("namePrompt")
            col(); gap(6.px); p(10.px); w(minOf(420f, windowSize().width - 16f).coerceAtLeast(0f).px)
            bg(palette.surface); border(1.px); borderColor(palette.border); rounded(8.px); shadowMd()
            role(Role.Dialog); label(title)
            text(title) { textSize(12.px); medium(); textColor(palette.textMuted) }
            textField(typed, when (asked.kind) {
                FilePrompt.NewFolder -> "Name"
                FilePrompt.Language -> "oak"
                else -> "Name.kt"
            }, style = {
                id("nameField"); label(if (asked.kind == FilePrompt.Language) "Ending" else "Name"); selectAllOnFocus()
                onSubmit { confirmName() }
            }) {
                nameText = it
                nameProblem = null
            }
            // Where it goes, since the tree's selection is easily another than one thinks.
            val folder = if (asked.kind == FilePrompt.Rename) PathText.parent(asked.at) ?: root else asked.at
            val inside = if (PathText.isInside(folder, root)) rootName + folder.substring(root.trimEnd('/', '\\').length) else rootName
            // A Kotlin or Java file's own name means nothing to its package; a folder's and a header's do.
            if (asked.kind == FilePrompt.Rename && (hasCode(asked.at) && !isPackaged(asked.at) || serverKnows(asked.at))) {
                checkbox(nameFollows, "Change packages and imports to match", style = { id("nameFollows"); keepFocus(); py(2.px) }) { nameFollows = it }
            }
            // Where its description goes, and that colours, folding and outline come from it.
            val place = if (asked.kind == FilePrompt.Language) "Its colours, comments and outline are described in $inside/${OwnLanguages.SHOWN}" else "In $inside"
            text(wrong ?: place) { textSize(11.px); textColor(if (wrong != null) palette.danger else palette.textMuted) }
        }.motion(theme.motion.dialog)
    }

    /** The question before a file or a folder is deleted. */
    private fun deleteDialog(box: Div) {
        val paths = deleting
        val refused = deleteProblem
        box.dialog(paths.isNotEmpty(), onClose = { deleting = emptyList() }, title = "Delete ${called(paths)}?") {
            if (paths.isEmpty()) return@dialog
            val palette = theme.palette
            id("deleteFile")
            val isFolder = paths.any { tree.entryAt(it)?.isDirectory == true }
            val isOne = paths.size == 1
            val what = when {
                isOne -> if (isFolder) "The folder and everything in it" else "The file"
                else -> if (isFolder) "They and everything in the folders" else "The files"
            }
            // Their names, as many as one reads.
            if (!isOne) text(paths.take(NAMED).joinToString { PathText.name(it) } + if (paths.size > NAMED) " and ${paths.size - NAMED} more" else "")
            text(if (fs.deletesToTrash) "$what will go to the trash." else "$what will be deleted for good. This cannot be undone.")
            val unsaved = paths.any { path -> openBelow(path).any { editors[it]?.isModified == true } }
            if (unsaved) text(if (!isOne) "Some have changes that were not saved." else if (isFolder) "Files in it have changes that were not saved." else "It has changes that were not saved.") { textColor(palette.textMuted) }
            if (refused != null) text(refused) { textColor(palette.danger) }
            div {
                row(); gap(8.px); justifyEnd(); wrap()
                // The focus starts here, as in every question about a loss: Enter alone loses nothing.
                button("Cancel") { id("deleteCancel"); autoFocus(); onClick { deleting = emptyList() } }
                button("Delete", ButtonVariant.Danger) { id("deleteConfirm"); onClick { confirmDelete() } }
            }
        }
    }

    /** The settings in a dialog, on a desktop. */
    private fun settingsDialog(box: Div) {
        box.dialog(settingsOpen, onClose = { settingsOpen = false }, title = "Settings") {
            id("settings")
            col(); gap(14.px); minW(320.px)
            settingsContent(this)
            div {
                row(); justifyEnd()
                button("Done", ButtonVariant.Primary) { onClick { settingsOpen = false } }
            }
        }
    }

    /** What there is to say about the language server of the file in front, and a button that starts it again. */
    private fun serverDialog(box: Div) {
        val path = files.activePath
        serversChanged
        val server = if (serverOpen && path != null) languages.stateFor(path) else null
        val said = when (server) {
            is ServerState.Failed -> server.reason
            is ServerState.Running -> "${server.name} is running"
            else -> "Starting…"
        }
        box.dialog(server != null, onClose = { serverOpen = false }, title = "Language server") {
            id("server")
            col(); gap(12.px); minW(280.px); maxW(560.px)
            val palette = theme.palette
            text(said) { medium() }
            val details = (server as? ServerState.Failed)?.details
            if (details != null) div {
                id("serverDetails")
                bg(palette.window); border(1.px); borderColor(palette.border); rounded(6.px); p(8.px)
                maxH(240.px); overflowYScroll()
                selectableText(details) { textSize(12.px); wFull() }
            }
            if (server is ServerState.Failed) {
                text("Until it runs the editor finds names by itself, in this project only.") { textColor(palette.textMuted); textSize(12.px) }
            }
            div {
                row(); gap(8.px); justifyEnd()
                val page = details?.let { WebAddresses.find(it).lastOrNull()?.url }
                val browse = onOpenUrl
                if (page != null && browse != null) button("Open the page", ButtonVariant.Ghost) { id("serverPage"); tooltip(page); onClick { browse(page) } }
                button("Close") { onClick { serverOpen = false } }
                button(if (server is ServerState.Failed) "Start again" else "Restart", ButtonVariant.Primary) {
                    id("restartServer")
                    onClick {
                        if (path != null) languages.restart(path)
                        serverOpen = false
                    }
                }
            }
        }
    }

    /** The settings in a sheet, on a phone: dragged down or a tap above it closes them. */
    private fun settingsSheet(box: Div) {
        box.sheet(settingsOpen, onClose = { settingsOpen = false }) {
            id("settings")
            label("Settings")
            gap(14.px)
            text("Settings") { semibold(); textSize(16.px) }
            settingsContent(this)
        }
    }

    /** The settings: the look, the code's font size and the tab size, for every file. */
    private fun settingsContent(box: Div) {
        val now = settings
        box.apply {
            text("Appearance") { medium() }
            div {
                row(); gap(16.px)
                for (look in Appearance.entries) {
                    radio(now.appearance == look, look.name) { changeSettings(now.copy(appearance = look)) }
                }
            }
            stepper(this, "Font size", "${now.fontSize.toInt()} px", { changeSettings(now.zoom(-1)) }, { changeSettings(now.zoom(1)) })
            stepper(this, "Tab size", "${now.tabSize} spaces",
                { if (now.tabSize > 1) changeSettings(now.copy(tabSize = now.tabSize - 1)) },
                { if (now.tabSize < 16) changeSettings(now.copy(tabSize = now.tabSize + 1)) })
            checkbox(now.autoSave, "Save files automatically") { changeSettings(now.copy(autoSave = it)) }
            checkbox(now.hints, "Show names of parameters and types in the code") { changeSettings(now.copy(hints = it)) }
            checkbox(now.wrapText, "Wrap long lines in Markdown and text files") { changeSettings(now.copy(wrapText = it)) }
            checkbox(now.wrapCode, "Wrap long lines in all other files") { changeSettings(now.copy(wrapCode = it)) }
            checkbox(now.stickyLines, "Keep the lines of the class and function in view at the top") { changeSettings(now.copy(stickyLines = it)) }
            if (offersSavingFrames) savingFrames(this, now)
        }
    }

    // How many pictures a second while the system saves power.
    private fun savingFrames(box: Div, now: EditorSettings) {
        val muted = theme.palette.textMuted
        box.apply {
            text("Pictures a second while the system saves power") { medium() }
            div {
                row(); gap(16.px)
                for (frames in SavingFrames.entries) {
                    val name = if (frames.rate == 0) "No limit" else "At most ${frames.rate}"
                    radio(now.savingFrames == frames, name) { changeSettings(now.copy(savingFrames = frames)) }
                }
            }
            // What a limit costs and what it does not, which its name cannot say.
            text("Scrolling and animations are drawn less often then. Keys and clicks show at once as always.") {
                textColor(muted); textSize(12.px)
            }
        }
    }

    private fun stepper(box: Div, name: String, value: String, less: () -> Unit, more: () -> Unit) {
        box.div {
            row(); itemsCenter(); gap(8.px)
            // One line: a name that may wrap is measured narrow, and the dialog was 220 px too high for it (FEEDBACK 71).
            text(name) { flex1(); maxLines(1) }
            button("−", ButtonVariant.Ghost) { id("$name less"); label("Less $name"); onClick { less() } }
            text(value) { minW(72.px); textCenter() }
            button("+", ButtonVariant.Ghost) { id("$name more"); label("More $name"); onClick { more() } }
        }
    }

    /** The tabs of one editor group, a view of its own: typing changes only their dots. */
    private inner class Tabs(private val group: Int) : View() {
        override fun render(): Element {
            tabsChanged
            val files = groupList.getOrNull(group) ?: return div()
            val paths = files.paths
            val active = files.active
            val front = activeGroup == group
            val dim = theme.palette.borderStrong
            val status = gitStatus
            val colors = CodeColors.forTheme(theme)
            return tabBar {
                id("tabs$group")
                for ((index, path) in paths.withIndex()) {
                    val editor = editors[path]
                    val name = editor?.fileName ?: path.substringAfterLast('/').substringAfterLast('\\')
                    tab(name, selected = index == active, modified = editor?.isModified == true, onClose = { close(index, group) }, style = {
                        // The tab in front of a group that is not active is underlined less.
                        if (index == active && !front) borderColor(dim)
                        status?.of(path)?.let { textColor(colors.of(it)) }
                    }) {
                        activate(index, group)
                    }.id("tab:$path")
                }
            }
        }
    }

    /** The bar at the bottom: the file in front, relative to the project, and where its caret is. */
    private inner class StatusBar : View() {
        // One of the two answers to a file that was changed here and on disk.
        private fun choice(box: Div, key: String, name: String, take: () -> Unit) {
            val accent = theme.palette.accent
            box.div {
                id(key); shrink0(); cursorPointer(); keepFocus()
                role(Role.Button); label(name)
                text(name) { color(accent) }
                onClick { take() }
            }
        }

        // A short fact that stays on one line whole: in a narrow window the path and the messages
        // give way instead.
        private fun fact(box: Div, value: String, color: Color? = null) {
            box.text(value) { shrink0(); maxLines(1); if (color != null) color(color) }
        }

        override fun render(): Element {
            val palette = theme.palette
            val editor = activeEditor
            val path = files.activePath
            // A file from outside the project shows where it is, from the top.
            val relative = path?.let { if (PathText.isInside(it, root)) it.removePrefix(root).trimStart('/', '\\') else it }
            val failure = editor?.error
            serversChanged
            val server = path?.let { languages.stateFor(it) }
            return div {
                id("status")
                row(); itemsCenter(); gap(12.px); px(12.px); h(26.px); shrink0()
                bg(palette.window); borderT(1.px); borderColor(palette.border)
                textSize(12.px); textColor(palette.textMuted)
                text(relative ?: rootName) { ellipsis() }
                if (failure != null) text(failure) { color(palette.danger); ellipsis() }
                codeNote?.let { text(it) { ellipsis(); minW(0.px) } }
                if (editor != null && editor.changedOnDisk) {
                    choice(this, "keepMine", "Keep mine") { editor.save() }
                    choice(this, "loadFromDisk", "Load from disk") { editor.reload() }
                }
                spacer()
                gitStatus?.let { status ->
                    div {
                        id("branch")
                        row(); itemsCenter(); gap(4.px); minW(0.px); maxW(200.px)
                        label("Git branch ${status.branch}")
                        if (fs.git?.commits == true) {
                            role(Role.Button); cursorPointer(); keepFocus()
                            hover { textColor(palette.text) }
                            tooltip("Branches (${keysOf(OpenBranches)})", placement = Placement.AboveEnd)
                            onClick { openBranches() }
                        }
                        icon(BRANCH_ICON) { size(13.px); shrink0(); stroke(2f); color(palette.textMuted) }
                        text(status.branch) { maxLines(1); ellipsis(); minW(0.px) }
                        status.rebasing?.let { text("rebasing ${it.step} of ${it.count}") { shrink0(); color(CodeColors.forTheme(theme).warning) } }
                    }
                }
                if (editor != null) {
                    val (errors, warnings) = editor.problemCounts()
                    // A click on the counts opens the project's problems, as IntelliJ's widget does.
                    if (errors > 0 || warnings > 0) div {
                        id("problemCounts")
                        row(); gap(8.px); shrink0(); cursorPointer(); keepFocus()
                        role(Role.Button); label("Show problems")
                        if (errors > 0) fact(this, if (errors == 1) "1 error" else "$errors errors", CodeColors.forTheme(theme).error)
                        if (warnings > 0) fact(this, if (warnings == 1) "1 warning" else "$warnings warnings", CodeColors.forTheme(theme).warning)
                        onClick { bottomTool = BottomTool.Problems }
                    }
                    // A click says more, and starts it again.
                    if (server != null) div {
                        id("languageServer")
                        val said = when (server) {
                            is ServerState.Starting -> "Starting language server…"
                            is ServerState.Running -> server.name
                            is ServerState.Failed -> server.reason
                        }
                        val stopped = server is ServerState.Failed && !server.isMissing
                        minW(0.px); cursorPointer(); keepFocus()
                        role(Role.Button); label(said)
                        hover { textColor(palette.text) }
                        text(said) { maxLines(1); ellipsis(); if (stopped) color(palette.danger) }
                        onClick { serverOpen = true }
                    }
                    // A picture says over itself how large it is, and a PDF how many pages it has.
                    if (!editor.isNoText) {
                        fact(this, editor.status())
                        fact(this, editor.code.indentation.let { if (it == "\t") "Tabs" else "${it?.length ?: editor.code.tabSize} spaces" })
                        fact(this, "UTF-8")
                        if (editor.code.readOnly) fact(this, "Read only")
                    }
                }
            }
        }
    }
}

/** [text] with the characters at [positions] (counted from [offset] in the path) marked, in runs. */
internal fun marked(box: Div, text: String, positions: IntArray, offset: Int, palette: Palette) {
    val hit = BooleanArray(text.length)
    for (p in positions) if (p - offset in text.indices) hit[p - offset] = true
    var start = 0
    while (start < text.length) {
        var end = start
        while (end < text.length && hit[end] == hit[start]) end++
        val piece = text.substring(start, end)
        if (hit[start]) box.text(piece) { textColor(palette.accent); semibold() } else box.text(piece)
        start = end
    }
}

// The phone bar's icons, 24×24 outlines like the components' [Icons].
// The two places the project's menu hangs from.
private const val NAME_MENU = "name"
private const val STRIPE_MENU = "stripe"

// As many declarations of one name as Ctrl+B goes through, and as many places as Alt+F7
// lists, where no language server narrows them down.
private const val MAX_DECLARATIONS = 20
private const val MAX_OWN_USAGES = 500

// How the menus and hints write the keys of Search Everywhere.
private const val DOUBLE_SHIFT = "Double Shift"

// How many lines of a kind Search Everywhere lists on All, and on the kind's own tab.
private const val EVERYWHERE_EACH = 6
private const val EVERYWHERE_ALONE = 30

// As many projects as a menu lists; the start screen has all of them.
private const val RECENT_IN_MENU = 12
private const val RUNS_KEPT = 8

private const val MENU_ICON = "M4 6h16M4 12h16M4 18h16"
private const val RUN_ICON = "M8 5v14l11-7z"
// Folders in a project with what others wrote, which one does not want to step through.
private val FOREIGN = listOf("/node_modules/", "/site-packages/", "/.venv/", "/venv/")

private const val DEBUG_ICON = "M8.5 9a3.5 3.5 0 0 1 7 0M7 9h10v5a5 5 0 0 1-10 0zM12 12v7M4 7l3 3M20 7l-3 3M3 14h4M21 14h-4M5 20l3-3M19 20l-3-3"
private const val STOP_ICON = "M7 7h10v10H7z"
private const val SEARCH_ICON = "M11 4a7 7 0 1 1 0 14a7 7 0 1 1 0-14M20 20l-4.2-4.2"
private const val BRANCH_ICON = "M6 4v12M6 16a2 2 0 1 0 0 4a2 2 0 1 0 0-4M18 4a2 2 0 1 0 0 4a2 2 0 1 0 0-4M18 8c0 5-6 4-12 7"
private const val COMMANDS_ICON = "M5 17l5-5-5-5M12 18h7"

// The tool stripe's signs: outlines on a grid of 24 like the bar's above, drawn a little smaller
// than the phone's, since a mouse aims at them.
private const val STRIPE_ICON = 20f
private const val PROJECT_ICON = "M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"
private const val COMMIT_ICON = "M12 3v5M12 16v5M12 8a4 4 0 1 0 0 8a4 4 0 1 0 0-8"
private const val OPEN_ICON = "M4 19V6a1 1 0 0 1 1-1h4l2 2h7a1 1 0 0 1 1 1v3M4 19l2.5-8h15L19 19z"
private const val PROBLEMS_ICON = "M12 4.5L2.8 19.5h18.4zM12 10.5v4M12 17v.1"
private const val LOG_ICON = "M6 4a2 2 0 1 0 0 4a2 2 0 1 0 0-4M6 16a2 2 0 1 0 0 4a2 2 0 1 0 0-4M6 8v8M11 6h9M11 12h6M11 18h9"
private const val TERMINAL_ICON = "M4 5h16a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1zM7 10l3 2.5l-3 2.5M12.5 15H17"
private const val USAGES_ICON = "M12 6a6 6 0 1 1 0 12a6 6 0 1 1 0-12M12 2.5v5M12 16.5v5M2.5 12h5M16.5 12h5"
private const val HIERARCHY_ICON = "M9 3.5h6v4.5H9zM3.5 16h6v4.5h-6zM14.5 16h6v4.5h-6zM12 8v4M6.5 16v-4h11v4"
private const val SETTINGS_ICON =
    "M10.3 3.5h3.4l.5 2.4l1.9 1.1l2.3-.8l1.7 2.9l-1.8 1.6v2.2l1.8 1.6l-1.7 2.9l-2.3-.8l-1.9 1.1l-.5 2.4h-3.4l-.5-2.4l-1.9-1.1l-2.3.8l-1.7-2.9l1.8-1.6v-2.2L3.9 9.1l1.7-2.9l2.3.8l1.9-1.1zM12 9.3a2.7 2.7 0 1 1 0 5.4a2.7 2.7 0 1 1 0-5.4"

/** A tool window under the editors of the [IdeView]. */
enum class BottomTool { Problems, Usages, Hierarchy, Find, Todos, Log, History, Terminal, Debug }

// How often a rename or a delete looks whether a file is still being read or written.
private const val FILES_WAIT_MILLIS = 10L

/** How many files that Replace in Files left alone are named. */
private const val SPARED_NAMED = 3

// How long files wait for what a language server says of their new names. TypeScript's reads the whole project for it.
private const val SERVER_WAIT_MILLIS = 10_000L

// How long the next program waits for one that was debugged to let go of its port, how often it is looked, and
// how many looks in a row have to find it free.
private const val PORT_WAIT_MILLIS = 20_000L
private const val PORT_LOOKS = 3
private const val PORT_STEP_MILLIS = 100L

// How long the status bar says what became of the imports.
private const val NOTE_MILLIS = 8000L

// How high a row of the project's tree is, and one for a finger.
private const val TREE_ROW = 26f
private const val PHONE_ROW = 40f

/** How many characters of a line a phone's row of Find in Files shows for sure. */
private const val PHONE_LINE = 32

/** How many of them stand before the match where the line is longer. */
private const val PHONE_LEAD = 12

// How many files the question before deleting names.
private const val NAMED = 5

// How long a file another program writes must rest before it is read.
private const val WATCH_DELAY = 150L

// How long Git is asked later than the first change, since they come in crowds.
private const val GIT_DELAY = 200L

// How long Find in Files waits for typing to rest before it looks.
private const val FIND_DELAY_MILLIS = 75L

// How long the project's files stay as they are before they are listed for the next search.
private const val LIST_AHEAD_MILLIS = 400L

// The most C# or Java files Generate reads for base classes and entities.
private const val MAX_GENERATE_FILES = 2000

// The most files read for the names a project offers to import.
private const val MAX_IMPORT_FILES = 4000

/** What Find usages found: the [name] looked for, its [locations], the line of code at each, where it could be read, and [what] they are. */
class Usages(val name: String, val locations: List<LspLocation>, val lines: Map<LspLocation, Line> = emptyMap(), val what: String = "usage") {
    /** The [text] of a line without the spaces around it, of which [indent] stood before it. */
    class Line(val text: String, val indent: Int)

    internal companion object {
        fun lineOf(line: String) = Line(line.trim(), line.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0))
    }
}

// The keys of the rows of the tool windows' trees.
private data class FileRow(val uri: String, val count: Int)

private data class ProblemRow(val uri: String, val problem: Diagnostic)

private data class UsageRow(val location: LspLocation)

private data class FoundFileRow(val path: String, val relative: String, val count: Int)

private data class FoundRow(val path: String, val hit: ProjectHit)

// The marks of the file structure's rows, as IntelliJ marks them with icons.
private val SYMBOL_MARKS = mapOf(
    SymbolKind.Namespace to "N", SymbolKind.Class to "C", SymbolKind.Interface to "I", SymbolKind.Object to "O",
    SymbolKind.Enum to "E", SymbolKind.Function to "f", SymbolKind.Property to "p",
)

package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.Appearance
import dev.kpui.editor.model.EditorSettings
import dev.kpui.editor.model.FileIndex
import dev.kpui.editor.model.FileMatch
import dev.kpui.editor.model.FileSearch
import dev.kpui.editor.model.OpenFiles
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.ProjectTree
import dev.kpui.editor.model.Rope
import dev.kpui.editor.model.lsp.Diagnostic
import dev.kpui.editor.model.lsp.LanguageServerSpec
import dev.kpui.editor.model.lsp.LanguageService
import dev.kpui.editor.model.lsp.LspLocation
import dev.kpui.editor.model.lsp.ServerState
import dev.kpui.editor.model.lsp.Severity
import dev.kpui.editor.model.lsp.WorkspaceEdit
import dev.kpui.editor.model.lsp.applyEdits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * The IDE shell of stage E2: a stripe of tool windows on the left, the project's files in a
 * tree, the open files in tabs, each in an [EditorView] of its own (its text, carets and undo
 * history stay while its tab is open), one or two editor groups side by side, and a status
 * bar. Go-to-file finds a file of the project by a fuzzy match of its name, the command palette
 * every command with its key, and the settings set the look, the font size and the tab size.
 * Folders the tree listed are watched: a file added or removed shows without asking.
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
 */
class IdeView(private val fs: ProjectFs, val root: String, servers: List<LanguageServerSpec> = emptyList()) : View() {
    /** The project's folders and the rows the tree shows. */
    val tree = ProjectTree(fs, root)

    /** Every file of the project, for go-to-file; listed when that first opens. */
    val index = FileIndex(fs, root)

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

    /** The path selected in the tree, or `null`. */
    var selected: String? by state(null)
        private set

    /** What went wrong listing the project, shown in place of the tree. */
    var problem: String? by state(null)
        private set

    /** Whether the go-to-file search is open. */
    var goToFileOpen: Boolean by state(false)
        private set

    /** Whether the command palette is open. */
    var paletteOpen: Boolean by state(false)
        private set

    /** Whether the settings dialog is open. */
    var settingsOpen: Boolean by state(false)
        private set

    /** The tool window under the editors, or `null` when none shows. */
    var bottomTool: BottomTool? by state(null)

    /** How tall the tool window under the editors is; its divider changes it. */
    var bottomHeight: Float by state(220f)

    /** What Find usages found last, or `null`. */
    var usages: Usages? by state(null)
        private set

    private var problemsChanged by state(0)
    private var bottomSelected: Any? by state(null)
    private var foldedChanged by state(0)
    private val folded = HashSet<String>()

    // The model classes do not know about state: a change to them is followed by one of these.
    private var rows by state(emptyList<ProjectTree.Row>())
    private var tabsChanged by state(0)
    private var indexed by state(0)
    private var goToQuery by state("")
    private var paletteQuery by state("")

    private val groupList = arrayListOf(OpenFiles())
    private val tabViews = arrayListOf(Tabs(0), Tabs(1))
    private val editors = HashMap<String, EditorView>()
    private val status = StatusBar()
    private var indexStale = true

    // The language servers run in a scope of their own, made when the first one starts: by then
    // the window has installed the UI dispatcher (FEEDBACK.md 15).
    private var serverScope: CoroutineScope? = null
    private var serversChanged by state(0)

    /** The project's language servers. */
    val languages = LanguageService(root, servers) {
        CoroutineScope(SupervisorJob() + Kpui.uiDispatcher).also { serverScope = it }
    }

    /** The name the tree's header shows: the root folder's last part. */
    val rootName: String = root.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').ifEmpty { root }

    init {
        IdeKeys.install()
        // Reported on the watcher's thread; the listing happens on the UI thread.
        tree.onFolderChange = { folder ->
            indexStale = true
            launch { reloadFolder(folder) }
        }
        languages.onChange = { serversChanged++ }
        languages.onProblems = { problemsChanged++ }
        languages.onApplyEdit = { applyEdit(it) }
    }

    private var loadStarted = false

    // Listed when the view is first rendered, on the window's UI dispatcher, not when it is made.
    private fun loadOnce() {
        if (loadStarted) return
        loadStarted = true
        listing(root) { tree.load() }
    }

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
        tree.close()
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

    /** The editor of the open file at [path], or `null`. */
    fun editorOf(path: String): EditorView? = editors[path]

    /** Opens the file at [path] in a tab of the active group, or brings its tab to the front where it is open. */
    fun open(path: String) {
        val holder = groupList.indexOfFirst { path in it.paths }
        if (holder >= 0) {
            activeGroup = holder
            groupList[holder].open(path)
        } else {
            files.open(path)
        }
        editors.getOrPut(path) {
            EditorView(fs, languages).also { editor ->
                editor.showsBar = false
                // Focus in a file makes its group the active one, whichever way it came.
                editor.code.onFocus = { focusedIn(path) }
                editor.onNavigate = { navigate(it) }
                editor.code.onUsages = { name, found -> showUsages(name, found) }
                editor.code.onRename = { applyEdit(it) }
                apply(settings, editor)
                editor.open(path)
            }
        }
        selected = path
        tabsChanged++
    }

    /**
     * Opens the file of [location] and puts the caret at it, as going to a declaration in
     * another file does; false when the location is not a file of this project.
     */
    fun navigate(location: LspLocation): Boolean {
        val path = languages.pathOf(location.uri) ?: return false
        val inProject = path.startsWith(root.trimEnd('/', '\\'))
        if (!inProject) return false
        open(path)
        editors[path]?.reveal(location.range)
        return true
    }

    /**
     * Makes [edit], a language server's edits of several files (a rename): in the editor of a
     * file that is open, as one step for its undo; in one that is not, on disk. Returns whether
     * every file could be edited.
     */
    suspend fun applyEdit(edit: WorkspaceEdit): Boolean {
        var all = edit.skipped == 0
        for ((uri, edits) in edit.changes) {
            if (edits.isEmpty()) continue
            val path = languages.pathOf(uri)
            if (path == null) {
                all = false
                continue
            }
            val editor = editors[path]
            try {
                if (editor != null && editor.path == path && !editor.loading) {
                    editor.code.document.applyEdits(edits)
                    editor.code.refresh()
                } else {
                    fs.write(path, applyEdits(fs.read(path), edits))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                all = false
            }
        }
        tabsChanged++
        return all
    }

    /**
     * Lists [found], the usages of [name], in the tool window under the editors, each with its
     * line of code: from the editor where the file is open, else read from disk.
     */
    fun showUsages(name: String, found: List<LspLocation>) {
        launch {
            val lines = HashMap<LspLocation, String>()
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
                    if (line < text.lineCount) lines[location] = text.line(line).trim()
                }
            }
            usages = Usages(name, found, lines)
            bottomSelected = null
            bottomTool = BottomTool.Usages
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
            apply(settings, editor)
            editor.show(path.substringAfterLast('/').substringAfterLast('\\'), text)
            editors[path] = editor
        }
        open(path)
    }

    /** Closes the tab at [index] of [group], saving its file first when it has changes. */
    fun close(index: Int, group: Int = activeGroup) {
        val files = groupList.getOrNull(group) ?: return
        val path = files.paths.getOrNull(index) ?: return
        val editor = editors[path]
        if (editor != null && editor.isModified) editor.save()
        files.close(index)
        editors.remove(path)
        editor?.disconnect()
        // An empty group beside another one goes away.
        if (files.paths.isEmpty() && groupList.size > 1) {
            groupList.removeAt(group)
            activeGroup = 0
        }
        tabsChanged++
    }

    /** Brings the tab at [index] of [group] to the front. */
    fun activate(index: Int, group: Int = activeGroup) {
        activeGroup = group.coerceIn(0, groupList.lastIndex)
        files.activate(index)
        files.activePath?.let { selected = it }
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

    /** Applies [settings] to every open editor and those opened later. */
    fun changeSettings(settings: EditorSettings) {
        this.settings = settings
        for (editor in editors.values) apply(settings, editor)
    }

    private fun apply(settings: EditorSettings, editor: EditorView) {
        editor.code.fontSize = settings.fontSize
        editor.code.tabSize = settings.tabSize
    }

    /** Opens the go-to-file search, listing the project the first time and after changes. */
    fun openGoToFile() {
        goToQuery = ""
        goToFileOpen = true
        paletteOpen = false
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
        val box = themed(chosen)
        box.apply { col(); sizeFull() }
        box.add(shell())
        return box
    }

    private fun shell(): Div {
        val shown = rows
        val chosen = selected
        val listingProblem = problem
        val width = sidebarWidth
        val toolOpen = projectToolOpen
        tabsChanged
        val root = surface()
        root.apply {
            col()
            keyContext(IdeKeys.CONTEXT)
            onAction<SaveFile> { activeEditor?.save() }
            onAction<CloseTab> { close(files.active) }
            onAction<NextTab> { files.cycle(); activate(files.active) }
            onAction<PreviousTab> { files.cycle(forward = false); activate(files.active) }
            onAction<GoToFile> { openGoToFile() }
            onAction<ToggleCommandPalette> { paletteQuery = ""; paletteOpen = !paletteOpen; goToFileOpen = false }
            onAction<ToggleProjectTool> { projectToolOpen = !projectToolOpen }
            onAction<OpenSettings> { settingsOpen = true }
            onAction<ZoomIn> { changeSettings(settings.zoom(1)) }
            onAction<ZoomOut> { changeSettings(settings.zoom(-1)) }
            onAction<FindInFile> { activeEditor?.openFind() }
            onAction<ReplaceInFile> { activeEditor?.openFind(replace = true) }
            onAction<SplitRight> { splitRight() }
            onAction<Unsplit> { unsplit() }
            onAction<ReloadProject> {
                indexStale = true
                listing(this@IdeView.root) { tree.reload() }
            }
            onAction<ToggleProblems> { bottomTool = if (bottomTool == BottomTool.Problems) null else BottomTool.Problems }
            onAction<FindUsages> { activeEditor?.code?.findUsages() }
            onAction<RenameSymbol> { activeEditor?.code?.startRename() }
            val bottom = bottomTool
            div {
                row(); flex1(); minH(0.px)
                toolStripe(this, toolOpen)
                if (toolOpen) {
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
            commandPalette(paletteOpen, onClose = { paletteOpen = false }, paletteQuery, { paletteQuery = it },
                commands = listOf(Unsplit, ReloadProject))
            goToFile(this)
            settingsDialog(this)
        }
        return root
    }

    /** The narrow stripe on the left with a button per tool window, as IntelliJ's new UI has. */
    private fun toolStripe(box: Div, projectOpen: Boolean) {
        val palette = theme.palette
        val settingsShown = settingsOpen
        box.div {
            id("stripe")
            col(); itemsCenter(); gap(4.px); w(36.px); py(6.px); shrink0()
            bg(palette.window); borderR(1.px); borderColor(palette.border)
            stripeButton(this, "P", "Project (Alt+1)", projectOpen) { projectToolOpen = !projectToolOpen }
            spacer()
            stripeButton(this, "!", "Problems (Alt+6)", bottomTool == BottomTool.Problems) {
                bottomTool = if (bottomTool == BottomTool.Problems) null else BottomTool.Problems
            }
            if (usages != null) {
                stripeButton(this, "U", "Usages (Alt+F7)", bottomTool == BottomTool.Usages) {
                    bottomTool = if (bottomTool == BottomTool.Usages) null else BottomTool.Usages
                }
            }
            stripeButton(this, "S", "Settings (Ctrl+Alt+S)", settingsShown) { settingsOpen = true }
        }
    }

    private fun stripeButton(box: Div, glyph: String, name: String, on: Boolean, press: () -> Unit) {
        val palette = theme.palette
        box.div {
            id(name)
            w(28.px); h(28.px); center(); rounded(6.px); cursorPointer(); keepFocus()
            role(Role.Button); label(name)
            if (on) bg(palette.surfacePressed)
            hover { bg(palette.surfaceHover) }
            textColor(if (on) palette.text else palette.textMuted)
            text(glyph) { medium() }
            tooltip(name, placement = Placement.RightStart)
            onClick { press() }
        }
    }

    private fun projectTool(box: Div, shown: List<ProjectTree.Row>, chosen: String?, listingProblem: String?) {
        val palette = theme.palette
        box.apply {
            bg(palette.window)
            div {
                row(); itemsCenter(); h(32.px); px(12.px); shrink0()
                text(rootName) { medium(); maxLines(1) }
            }
            if (listingProblem != null) {
                div { p(12.px); text(listingProblem) { color(palette.danger) } }
            } else {
                val treeRows = shown.map { TreeRow(it.entry.path, it.entry.name, it.depth, it.entry.isDirectory, it.expanded) }
                tree(
                    treeRows, chosen,
                    onSelect = { select(it.key as String) },
                    onToggle = { toggle(it.key as String) },
                    onOpen = { open(it.key as String) },
                    style = { flex1() },
                )
            }
        }
    }

    // The editors, with the tool window under them when one shows.
    private fun mainArea(box: Div, bottom: BottomTool?) {
        box.div {
            col(); flex1(); minW(0.px); minH(0.px)
            div { col(); flex1(); minW(0.px); minH(0.px); editorArea(this) }
            if (bottom != null) bottomPanel(this, bottom)
        }
    }

    /** The tool window under the editors: a divider that drags, a header, and its tree. */
    private fun bottomPanel(box: Div, tool: BottomTool) {
        val palette = theme.palette
        val height = bottomHeight
        val found = usages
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
                if (found != null) bottomTab(this, "Usages of ${found.name}", tool == BottomTool.Usages) { bottomTool = BottomTool.Usages }
                spacer()
                val summary = when (tool) {
                    BottomTool.Problems -> {
                        val all = files.flatMap { it.second }
                        val errors = all.count { it.severity == Severity.Error }
                        val warnings = all.count { it.severity == Severity.Warning }
                        if (all.isEmpty()) "" else "${count(errors, "error")}, ${count(warnings, "warning")} in ${count(files.size, "file")}"
                    }
                    BottomTool.Usages -> found?.let { u ->
                        "${count(u.locations.size, "usage")} in ${count(u.locations.map { it.uri }.distinct().size, "file")}"
                    } ?: ""
                }
                text(summary) { textColor(palette.textMuted) }
                button("×", ButtonVariant.Ghost) { id("closeBottom"); label("Hide tool window"); h(24.px); onClick { bottomTool = null } }
            }
            when (tool) {
                BottomTool.Problems -> problemsTree(this, files)
                BottomTool.Usages -> usagesTree(this, found)
            }
        }
    }

    private fun count(n: Int, thing: String) = if (n == 1) "1 $thing" else "$n ${thing}s"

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

    private fun problemsTree(box: Div, files: List<Pair<String, List<Diagnostic>>>) {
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
        box.tree(
            rows, bottomSelected,
            onSelect = { bottomSelected = it.key },
            onToggle = { toggleFolded((it.key as FileRow).uri) },
            onOpen = { row -> (row.key as? ProblemRow)?.let { navigate(LspLocation(it.uri, it.problem.range)) } },
            rowHeight = 24.px,
            style = { flex1(); textSize(12.px) },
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
                    text(problem.message.lineSequence().first()) { maxLines(1) }
                    text("${problem.range.start.line + 1}:${problem.range.start.character + 1}") { textColor(palette.textMuted); shrink0() }
                }
            }
        }
    }

    private fun usagesTree(box: Div, found: Usages?) {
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
        box.tree(
            rows, bottomSelected,
            onSelect = { bottomSelected = it.key },
            onToggle = { toggleFolded((it.key as FileRow).uri) },
            onOpen = { row -> (row.key as? UsageRow)?.let { navigate(it.location) } },
            rowHeight = 24.px,
            style = { flex1(); textSize(12.px) },
        ) { row ->
            when (val key = row.key) {
                is FileRow -> {
                    val (name, folder) = relativeName(key.uri)
                    text(name) { medium(); shrink0() }
                    if (folder.isNotEmpty()) text(folder) { textColor(palette.textMuted); maxLines(1) }
                    text(count(key.count, "usage")) { textColor(palette.textMuted); shrink0() }
                }
                is UsageRow -> {
                    val start = key.location.range.start
                    text("${start.line + 1}:${start.character + 1}") { textColor(palette.textMuted); w(56.px); shrink0() }
                    found.lines[key.location]?.let { text(it) { fontFamily("monospace"); maxLines(1) } }
                }
            }
        }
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
                div {
                    col(); flex1(); center(); gap(6.px)
                    text("No file open") { color(palette.textMuted) }
                    text("Ctrl+Shift+N finds a file, a double click in the project opens one") { color(palette.textMuted); textSize(12.px) }
                }
            }
        }
    }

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
            col(); gap(4.px); p(6.px); w(minOf(560f, windowSize().width - 16f).coerceAtLeast(0f).px)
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
                col(); maxH(400.px); overflowYScroll()
                if (matches.isEmpty()) {
                    text(if (!listed) "Listing the project…" else "No matching file") { px(10.px); py(8.px); textColor(palette.textMuted) }
                }
                for ((i, match) in matches.withIndex()) {
                    div {
                        id(match.file.path)
                        row(); itemsCenter(); gap(12.px); h(30.px); px(10.px); rounded(4.px)
                        cursorPointer(); focusable(); role(Role.MenuItem); label(match.file.relative)
                        if (i == 0) bg(palette.surfaceHover)
                        hover { bg(palette.surfaceHover) }
                        focusVisible { bg(palette.surfaceHover) }
                        val nameStart = match.file.relative.length - match.file.name.length
                        div { row(); shrink0(); marked(this, match.file.name, match.positions, nameStart, palette) }
                        val folder = match.file.relative.dropLast(match.file.name.length).trimEnd('/')
                        if (folder.isNotEmpty()) text(folder) { textColor(palette.textMuted); textSize(12.px); maxLines(1) }
                        onClick { pick(match) }
                    }
                }
            }
        }
    }

    /** [text] with the characters at [positions] (counted from [offset] in the path) marked, in runs. */
    private fun marked(box: Div, text: String, positions: IntArray, offset: Int, palette: Palette) {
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

    /** The settings: the look, the code's font size and the tab size, for every file. */
    private fun settingsDialog(box: Div) {
        val now = settings
        box.dialog(settingsOpen, onClose = { settingsOpen = false }, title = "Settings") {
            val palette = theme.palette
            id("settings")
            col(); gap(14.px); minW(320.px)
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
            text("For every open file; not kept after the editor closes yet.") { textColor(palette.textMuted); textSize(12.px) }
            div {
                row(); justifyEnd()
                button("Done", ButtonVariant.Primary) { onClick { settingsOpen = false } }
            }
        }
    }

    private fun stepper(box: Div, name: String, value: String, less: () -> Unit, more: () -> Unit) {
        box.div {
            row(); itemsCenter(); gap(8.px)
            text(name) { flex1() }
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
            return tabBar {
                id("tabs$group")
                for ((index, path) in paths.withIndex()) {
                    val editor = editors[path]
                    val name = editor?.fileName ?: path.substringAfterLast('/').substringAfterLast('\\')
                    tab(name, selected = index == active, modified = editor?.isModified == true, onClose = { close(index, group) }, style = {
                        // The tab in front of a group that is not active is underlined less.
                        if (index == active && !front) borderColor(dim)
                    }) {
                        activate(index, group)
                    }.id("tab:$path")
                }
            }
        }
    }

    /** The bar at the bottom: the file in front, relative to the project, and where its caret is. */
    private inner class StatusBar : View() {
        override fun render(): Element {
            val palette = theme.palette
            val editor = activeEditor
            val path = files.activePath
            val relative = path?.removePrefix(root)?.trimStart('/', '\\')
            val failure = editor?.error
            val size = settings
            serversChanged
            val server = path?.let { languages.stateFor(it) }
            return div {
                id("status")
                row(); itemsCenter(); gap(12.px); px(12.px); h(26.px); shrink0()
                bg(palette.window); borderT(1.px); borderColor(palette.border)
                textSize(12.px); textColor(palette.textMuted)
                text(relative ?: rootName) { maxLines(1) }
                if (failure != null) text(failure) { color(palette.danger); maxLines(1) }
                spacer()
                if (editor != null) {
                    val (errors, warnings) = editor.problemCounts()
                    // A click on the counts opens the project's problems, as IntelliJ's widget does.
                    if (errors > 0 || warnings > 0) div {
                        id("problemCounts")
                        row(); gap(8.px); cursorPointer(); keepFocus()
                        role(Role.Button); label("Show problems")
                        if (errors > 0) text(if (errors == 1) "1 error" else "$errors errors") { color(CodeColors.forTheme(theme).error) }
                        if (warnings > 0) text(if (warnings == 1) "1 warning" else "$warnings warnings") { color(CodeColors.forTheme(theme).warning) }
                        onClick { bottomTool = BottomTool.Problems }
                    }
                    when (server) {
                        is ServerState.Starting -> text("Starting language server…")
                        is ServerState.Running -> text(server.name)
                        is ServerState.Failed -> text(server.reason) { maxLines(1) }
                        null -> {}
                    }
                    text(editor.status()) { maxLines(1) }
                    text("${size.tabSize} spaces")
                    text("UTF-8")
                }
            }
        }
    }
}

/** A tool window under the editors of the [IdeView]. */
enum class BottomTool { Problems, Usages }

/** What Find usages found: the [name] looked for, its [locations], and the line of code at each, where it could be read. */
class Usages(val name: String, val locations: List<LspLocation>, val lines: Map<LspLocation, String> = emptyMap())

// The keys of the rows of the tool windows' trees.
private data class FileRow(val uri: String, val count: Int)

private data class ProblemRow(val uri: String, val problem: Diagnostic)

private data class UsageRow(val location: LspLocation)

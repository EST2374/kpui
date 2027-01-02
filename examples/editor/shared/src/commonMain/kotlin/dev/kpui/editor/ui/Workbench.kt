package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.Appearance
import dev.kpui.editor.model.EditorSettings
import dev.kpui.editor.model.language.OwnLanguages
import dev.kpui.editor.model.EditorStore
import dev.kpui.editor.model.IdeSession
import dev.kpui.editor.model.PathPicker
import dev.kpui.editor.model.PathText
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.RecentProjects
import dev.kpui.editor.model.Shells
import dev.kpui.editor.model.debug.ByteLinks
import dev.kpui.editor.pdf.Pdfs
import dev.kpui.editor.model.StartPlan
import dev.kpui.editor.model.lsp.LanguageServerSpec
import dev.kpui.editor.model.projectRoot
import dev.kpui.editor.model.remote.SshAddress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The desktop editor's window: the [IdeView] of the project that is open, or a start screen
 * with the recent projects while none is, and what leads from one to the other. Open Folder
 * (Ctrl+Shift+O) and Open File (Ctrl+O) ask for a path in a prompt of the editor's own
 * ([PathPicker]), which works the same in the JVM's window and in the native program, where
 * there is no AWT to ask.
 *
 * Opening a folder replaces the project of the window: a new [IdeView] with its own tree, tabs,
 * search and language servers, after the one before was asked about its unsaved files (save,
 * discard, or stay) and let go. A file opens in a tab of the project that is open, wherever the
 * file is, as IntelliJ opens one; without a project its own is opened ([projectRoot]).
 *
 * Inside a project the same is in reach of the mouse: the workbench turns on the IDE's menu
 * bar ([IdeView.mainMenu]) and tells it the projects opened lately that are still there
 * ([IdeView.recentProjects]), which File | Open recent and the menu of the project's name list.
 * What is dragged out of a file manager and let go over the window opens as well
 * ([openDropped]), and a window that is closed with unsaved files asks about them first
 * ([closing]).
 *
 * With a [store] the settings and the projects opened are remembered across starts, and each
 * project's open files with their carets, which come back when it is opened again. [home] is the user's
 * folder, written `~` in paths; [exists] says whether a path is there, for finding a file's
 * project. Paths are the system's own, as [PathText] reads them.
 *
 * A project on another machine opens from its address ([askForSsh], [openSsh]) where the program
 * can reach one ([openElsewhere]); it is remembered by that address, and opened again from it.
 */
class Workbench(
    private val fs: ProjectFs,
    private val servers: List<LanguageServerSpec> = emptyList(),
    private val home: String = "/",
    private val store: EditorStore? = null,
    private val exists: (String) -> Boolean = { false },
) : View() {
    /**
     * Whether the program calls [searchEverywhere] on a double Shift, which it has to notice
     * itself; the IDE's menus then name those keys. Set before a project opens.
     */
    var doubleShift: Boolean = false

    /** Starts the shells of the projects' terminals; `null` where there are none. Set before a project opens. */
    var shells: Shells? = null

    /** Connects the projects' debuggers to the programs they start; `null` where there are none. Set before a project opens. */
    var links: ByteLinks? = null

    /** Draws the projects' PDF files; `null` where nothing does. Set before a project opens. */
    var pdfs: Pdfs? = null

    /** Opens a web address in the browser; `null` where there is none. Set before a project opens. */
    var onOpenUrl: ((url: String) -> Unit)? = null

    /**
     * Asks for the folder to open in the system's own dialog and opens it ([openFolder]), in
     * place of the prompt: a web page sees no other folders than those the user gave it. Set
     * before a project opens.
     */
    var askForFolder: (() -> Unit)? = null

    /**
     * Whether files open that are in no project, by the prompt or dropped on the window; `false`
     * leaves the commands for it out. Set before a project opens.
     */
    var opensFiles: Boolean = true

    /**
     * Opens what was let go over the window where the system tells no paths of it, as a browser
     * does not: finds paths for it and hands them to [openDropped]. Set before a project opens.
     */
    var takeDropped: (() -> Unit)? = null

    private val opensDropped get() = opensFiles || takeDropped != null

    /**
     * Connects to the project at an address that [SshAddress] reads and says what is there, or
     * throws with the reason, which is shown; `null` leaves Open over SSH out. Set before a
     * project opens.
     */
    var openElsewhere: (suspend (address: SshAddress) -> ElsewhereProject)? = null

    /** What the program adds to the start screen, between its buttons and the recent projects. */
    var startExtra: (Div.() -> Unit)? by state(null)

    /**
     * Whether the system is saving power right now, as [systemSavesPower] was told last. While
     * it is, the window draws at most as many pictures a second as the settings say
     * ([EditorSettings.savingFrames]): a text that scrolls costs less battery then, and a key
     * or a click still shows at once.
     */
    var savingPower: Boolean by state(false)
        private set

    // Whether anyone ever said: the settings offer the choice only where it can change something.
    private var knowsPower = false

    /**
     * The system started or stopped saving power. The program that follows the system's power
     * profile says so, from any thread; where none does, the editor never draws fewer pictures
     * and its settings do not offer to.
     */
    fun systemSavesPower(saving: Boolean) {
        // Not the view's own `launch`, which is for its thread.
        CoroutineScope(Kpui.uiDispatcher).launch {
            savingPower = saving
            knowsPower = true
            ide?.offersSavingFrames = true
        }
    }

    /** Opens Search Everywhere in the project that is open, as a double Shift does. */
    fun searchEverywhere() {
        if (picker == null && asking == null) ide?.openSearchEverywhere()
    }

    /** The project that is open, or `null` while the start screen shows. */
    var ide: IdeView? by state(null)
        private set

    /** The projects opened lately, the latest first. */
    val recent: RecentProjects = RecentProjects.decode(store?.read(EditorStore.RECENT).orEmpty())

    /** The settings, of every project opened here: those of the last start, where the [store] has them. */
    var settings: EditorSettings by state(EditorSettings.decode(store?.read(EditorStore.SETTINGS).orEmpty()))
        private set

    /** What could not be opened or saved, shown until it is dismissed; `null` for nothing. */
    var notice: String? by state(null)

    /** Called with the project's folder when another one is opened, and with `null` when it is closed: the window's title follows. */
    var onProjectChange: ((root: String?) -> Unit)? = null

    /** The prompt that asks for a path, while it is open. */
    val picker: PathPicker? get() = pickerModel.takeIf { pickerOpen }

    /** The files with unsaved changes that leaving the project asks about, while it asks. */
    val unsaved: List<String> get() = asking?.files.orEmpty()

    private var pickerModel: PathPicker? by state(null)
    private var pickerOpen by state(false)

    // The model does not know about state: a change to it is followed by this.
    private var pickerChanged by state(0)

    // Counts the times the prompt's text was set from here rather than typed, so that its
    // field is a new element with the caret at the end (FEEDBACK.md 61).
    private var fieldKey by state(0)
    private val pickerScroll = ScrollHandle()
    private var pickerListHeight = 0f

    private class Leaving(val files: List<String>, val go: () -> Unit)

    private var asking: Leaving? by state(null)

    // The project on another machine that is open, and one that waits for the answer about unsaved files.
    private var elsewhere: ElsewhereProject? = null
    private var arriving: ElsewhereProject? = null

    // The dialog that asks for a machine: what is typed, whether it is being reached, and why it could not be.
    private var sshOpen by state(false)
    private var sshText by state("")
    private var sshBusy by state(false)
    private var sshFailure: String? by state(null)

    /** Whether Open over SSH asks for an address just now. */
    val asksForSsh: Boolean get() = sshOpen

    /** Why the address that was given last could not be opened, while the question shows it; `null` for nothing. */
    val sshProblem: String? get() = sshFailure

    // What the project that is open is remembered by: its folder, or its address on another machine.
    private val currentKey: String? get() = elsewhere?.address ?: ide?.root
    private var recentChanged by state(0)

    // The recent projects that are not there any more, looked up while the start screen shows.
    private var gone: Set<String> by state(emptySet())

    // What waits for the first frame: by then the window has installed the UI dispatcher
    // that this view's coroutines run on (FEEDBACK.md 15).
    private var rendered = false
    private val waiting = ArrayList<suspend () -> Unit>()

    init {
        IdeKeys.install()
    }

    companion object {
        /**
         * The files that [start] shows for [plan]: those the project had open when it was
         * left, as [store] remembers them, and the plan's own. A program that begins to read
         * them before its window is made ([ReadAhead]) has their text in the window's first
         * picture.
         */
        fun filesAtStart(plan: StartPlan, store: EditorStore?): List<String> {
            val root = plan.root ?: return emptyList()
            val session = store?.read(EditorStore.sessionOf(root))?.let(IdeSession::decode)?.takeIf { it.root == root }
            // The one in front and the plan's first: where not all are begun, those count.
            return (listOfNotNull(session?.front) + plan.files + session?.files.orEmpty()).distinct()
        }
    }

    private fun later(work: suspend () -> Unit) {
        if (rendered) launch { work() } else waiting += work
    }

    private fun display(path: String): String = if (path.startsWith(SshAddress.SCHEME)) path.removePrefix(SshAddress.SCHEME) else PathText.abbreviate(path, home)

    // What a project is called in a list: its folder's name, or the machine's where it is the user's own folder there.
    private fun nameOf(path: String): String {
        val address = if (path.startsWith(SshAddress.SCHEME)) SshAddress.parse(path) else null
        if (address != null) return address.path?.trimEnd('/')?.substringAfterLast('/')?.ifEmpty { null } ?: address.host
        return PathText.name(path).ifEmpty { path }
    }

    /**
     * Opens what the program was started with: the plan's folder as the project with its files
     * in tabs, or the start screen where it names none.
     */
    fun start(plan: StartPlan) {
        notice = plan.notice
        val root = plan.root
        if (root != null) show(root, plan.files) else checkRecent()
    }

    /**
     * Opens the folder at [path] as the project of this window, after asking about unsaved
     * files of the one that is open. A folder that is gone or cannot be listed is said in
     * [notice], and the project stays.
     */
    fun openFolder(path: String) {
        val folder = PathText.normalize(path)
        later {
            when (fs.isFolder(folder)) {
                null -> notice = "${display(folder)} is not there any more"
                false -> openFile(folder)
                true -> {
                    if (folder == ide?.root && elsewhere == null) return@later
                    try {
                        // A folder that may not be read stays closed, rather than a project without a tree.
                        fs.list(folder)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        notice = failure.message ?: "Cannot open ${display(folder)}"
                        return@later
                    }
                    leaving { show(folder) }
                }
            }
        }
    }

    /**
     * Opens the file at [path] in a tab: of the project that is open, whether the file is
     * inside it or not; without a project, of the file's own, which is opened for it.
     */
    fun openFile(path: String) {
        val file = PathText.normalize(path)
        later {
            when (fs.isFolder(file)) {
                null -> notice = "${display(file)} is not there any more"
                true -> openFolder(file)
                false -> {
                    val current = ide
                    when {
                        current == null -> show(projectRoot(PathText.parent(file) ?: file, exists), listOf(file))
                        // A project on another machine has no tab for a file of this one: it gets its own.
                        elsewhere != null -> leaving { show(projectRoot(PathText.parent(file) ?: file, exists), listOf(file)) }
                        else -> {
                            current.open(file)
                            current.focusCode()
                        }
                    }
                }
            }
        }
    }

    /**
     * Opens what was dragged out of a file manager and let go over the window, as IntelliJ
     * does: a folder as the project (the first one, where there are several, and the files
     * beside it are left), files in tabs, of the project that is open or of their own.
     */
    fun openDropped(paths: List<String>) {
        if (paths.isEmpty()) {
            takeDropped?.invoke()
            return
        }
        val all = paths.map { PathText.normalize(it) }
        later {
            val folder = all.firstOrNull { fs.isFolder(it) == true }
            if (folder != null) return@later openFolder(folder)
            val files = all.filter { fs.isFolder(it) == false }
            val current = ide.takeIf { elsewhere == null }
            when {
                files.isEmpty() -> all.firstOrNull()?.let { notice = "${display(it)} is not there any more" }
                current != null -> {
                    for (file in files) current.open(file)
                    current.focusCode()
                }
                // One project for all of them: the first file's.
                else -> leaving { show(projectRoot(PathText.parent(files[0]) ?: files[0], exists), files) }
            }
        }
    }

    /** Opens [path], a folder as the project or a file in a tab: what a recent project's row and a path handed over do. */
    fun openPath(path: String) {
        if (!path.startsWith(SshAddress.SCHEME)) return openFolder(path)
        askForSsh()
        openSsh(path)
    }

    /** Asks for the address of a folder on another machine, as Open over SSH does. */
    fun askForSsh() {
        if (openElsewhere == null) return
        sshText = ""
        sshFailure = null
        sshOpen = true
    }

    /** Closes that question; a connection that is being made is let go when it stands. */
    fun closeSsh() {
        sshOpen = false
        sshBusy = false
    }

    /**
     * Opens the folder at [address] (`user@machine:/folder`, or `ssh://…`) as the project of
     * this window, after asking about unsaved files of the one that is open. Why it could not be
     * reached shows in the question, which stays open for another try.
     */
    fun openSsh(address: String) {
        val open = openElsewhere ?: return
        val parsed = SshAddress.parse(address)
        sshText = address
        if (parsed == null) {
            sshFailure = if (address.isBlank()) "Type where the folder is: user@machine:/folder" else "That is no address. It reads like this: user@machine:/folder"
            return
        }
        if (sshBusy) return
        sshFailure = null
        sshBusy = true
        later {
            val project = try {
                open(parsed)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (sshBusy) sshFailure = failure.message ?: "Could not reach ${parsed.host}"
                sshBusy = false
                return@later
            }
            // Closed meanwhile: nobody waits for it any more.
            if (!sshBusy || !sshOpen) return@later project.close()
            sshBusy = false
            sshOpen = false
            arriving = project
            leaving {
                arriving = null
                show(project.root, listOfNotNull(project.file), project)
            }
        }
    }

    /** Asks for a folder to open as the project, as Ctrl+Shift+O does. */
    fun pickFolder() {
        val ask = askForFolder
        if (ask != null) ask() else pick(PathPicker.Mode.Folder)
    }

    /** Asks for a file to open in a tab, as Ctrl+O does. */
    fun pickFile() = pick(PathPicker.Mode.File)

    private fun pick(mode: PathPicker.Mode) {
        val current = ide
        // A file is looked for beside the one in front; a project among its neighbours.
        val start = when {
            mode == PathPicker.Mode.File -> current?.files?.activePath?.let { PathText.parent(it) } ?: current?.root ?: home
            current != null -> PathText.parent(current.root) ?: current.root
            else -> home
        }
        val model = PathPicker(fs, mode, home, start)
        pickerModel = model
        pickerOpen = true
        fieldKey++
        pickerScroll.scrollToTop()
        // The places leave out the recent projects that are gone.
        checkRecent()
        later {
            model.open()
            if (mode == PathPicker.Mode.Folder && current != null) model.mark(current.root)
            fieldKey++
            pickerChanged++
            revealMarked(model)
        }
    }

    /** Closes the prompt without opening anything, as Escape does. */
    fun closePicker() {
        pickerOpen = false
    }

    /** Closes the project and shows the start screen, after asking about unsaved files. */
    fun closeProject() {
        if (ide == null) return
        leaving {
            keep()
            ide?.release()
            ide = null
            elsewhere?.close()
            elsewhere = null
            onProjectChange?.invoke(null)
            checkRecent()
        }
    }

    /**
     * Writes down which files the project has open, for the next time it is opened. The
     * programs call it when the window closes; changing the project does it too.
     */
    fun keep() {
        val current = ide ?: return
        store?.write(EditorStore.sessionOf(currentKey ?: current.root), current.session().encode())
    }

    /** Takes [path] off the recent projects. */
    fun forget(path: String) {
        recent.remove(path)
        store?.write(EditorStore.RECENT, recent.encode())
        recentChanged++
        offerRecent()
    }

    /**
     * The window is about to close: with unsaved files it stays open until they are written,
     * and asks about those that do not save themselves or could not be; [close] closes it
     * then. Returns whether it waits; `false` lets the window go at once.
     */
    fun closing(close: () -> Unit): Boolean {
        if (modified().isEmpty()) return false
        leaving {
            keep()
            close()
        }
        return true
    }

    /** Saves the unsaved files and goes on to what was asked for; the project stays where one cannot be written. */
    fun saveAndLeave() {
        val leaving = asking ?: return
        val current = ide ?: return
        asking = null
        current.saveAll()
        later {
            written(current, leaving.files)
            val left = modified()
            if (left.isEmpty()) {
                leaving.go()
            } else {
                val why = left.firstNotNullOfOrNull { current.editorOf(it)?.error }
                notice = "${left.joinToString { PathText.name(it) }}: ${why ?: "Not saved"}. The project stays open."
            }
        }
    }

    /** Goes on to what was asked for without saving: the changes are lost. */
    fun discardAndLeave() {
        val leaving = asking ?: return
        asking = null
        leaving.go()
    }

    /** Stays in the project, as Cancel does. */
    fun stay() {
        arriving?.close()
        arriving = null
        asking = null
    }

    private fun modified(): List<String> {
        val current = ide ?: return emptyList()
        return current.groups.flatMap { it.paths }.filter { current.editorOf(it)?.isModified == true }
    }

    private fun leaving(go: () -> Unit) {
        val files = modified()
        val current = ide
        when {
            files.isEmpty() || current == null -> go()
            // Nothing to ask where files save themselves, unless one of them cannot be written
            // or changed on disk as well.
            current.settings.autoSave -> {
                current.saveAllUnasked()
                later {
                    written(current, files)
                    val left = modified()
                    if (left.isEmpty()) go() else asking = Leaving(left, go)
                }
            }
            else -> asking = Leaving(files, go)
        }
    }

    // Each file is written by its own editor: the project is left once all of them are.
    private suspend fun written(current: IdeView, files: List<String>) {
        var waited = 0
        while (files.any { current.editorOf(it)?.isSaving == true } && waited++ < SAVE_WAIT_STEPS) delay(SAVE_WAIT_MILLIS)
    }

    private fun show(root: String, files: List<String> = emptyList(), remote: ElsewhereProject? = null) {
        keep()
        val before = ide
        before?.release()
        elsewhere?.close()
        elsewhere = remote
        val fs = remote?.fs ?: fs
        val key = remote?.address ?: root
        val view = IdeView(fs, root, remote?.servers ?: servers)
        view.onOpenFolder = ::pickFolder
        if (opensFiles) view.onOpenFile = ::pickFile
        if (openElsewhere != null) view.onOpenSsh = ::askForSsh
        view.onCloseProject = ::closeProject
        view.onOpenRecent = ::openPath
        if (opensDropped) view.onDropFiles = ::openDropped
        view.onCloseWindow = ::closing
        view.mainMenu = true
        view.doubleShift = doubleShift
        view.onOpenUrl = onOpenUrl
        view.userLanguages = { store?.read(OwnLanguages.STORE) }
        if (remote == null) {
            view.shells = shells
            view.links = links
            view.pdfs = pdfs
            if (opensFiles) view.userLanguagesFile = store?.pathOf(OwnLanguages.STORE)
        } else {
            // What runs, runs where the files are; a debugger and a PDF reader of this machine would look for them here.
            view.shells = remote.shells
            view.machine = remote.machine
        }
        // The settings are the editor's, not the project's.
        view.offersSavingFrames = knowsPower
        view.changeSettings(settings)
        view.onSettingsChange = { changed ->
            settings = changed
            store?.write(EditorStore.SETTINGS, changed.encode())
        }
        ide = view
        recent.touch(key)
        store?.write(EditorStore.RECENT, recent.encode())
        recentChanged++
        offerRecent()
        // One of them may have been deleted or moved since the program started.
        checkRecent()
        onProjectChange?.invoke(root)
        val session = store?.read(EditorStore.sessionOf(key))?.let(IdeSession::decode)?.takeIf { it.root == root }
        // The program read them all before its window was made ([filesAtStart]): they are
        // there, and shown now, so that the window's first picture has the text.
        val wanted = session?.files.orEmpty() + files
        val ahead = fs.ahead
        if (ahead != null && wanted.isNotEmpty() && wanted.all(ahead::isRead)) {
            if (session != null) view.restore(session)
            for (file in files) view.open(file)
            view.focusCode()
            return
        }
        later {
            if (session != null) {
                // Files that were deleted meanwhile would come back as tabs that say so.
                val there = session.files.filter { fs.isFolder(it) == false }
                if (ide !== view) return@later
                view.restore(session.copy(files = there, front = session.front?.takeIf { it in there }))
            }
            for (file in files) view.open(file)
            // The first key is written where the caret shows, without a click before it.
            view.focusCode()
        }
    }

    // Looks which of the recent projects are still there, so that the start screen can say so.
    private fun checkRecent() {
        later {
            val missing = HashSet<String>()
            // Whether a folder on another machine is still there, only connecting to it would tell.
            for (path in recent.paths.toList()) if (!path.startsWith(SshAddress.SCHEME) && fs.isFolder(path) != true) missing += path
            gone = missing
            offerRecent()
        }
    }

    // Tells the project which others its menus can open: those that are still there.
    private fun offerRecent() {
        val current = ide ?: return
        val missing = gone
        val key = currentKey
        val offered = recent.paths.filter { it != key && it !in missing && (openElsewhere != null || !it.startsWith(SshAddress.SCHEME)) }
        val before = current.recentProjects
        // Unchanged, the IDE is not rendered again for it.
        if (before.map { it.path } == offered) return
        current.recentProjects = offered.map { RecentProject(it, nameOf(it), display(it)) }
    }

    private fun picking(work: suspend (PathPicker) -> PathPicker.Choice?) {
        val model = pickerModel ?: return
        later {
            val before = model.text
            val choice = work(model)
            if (model.text != before) fieldKey++
            pickerChanged++
            revealMarked(model)
            when (choice) {
                is PathPicker.Choice.OpenFolder -> {
                    pickerOpen = false
                    openFolder(choice.path)
                }
                is PathPicker.Choice.OpenFile -> {
                    pickerOpen = false
                    openFile(choice.path)
                }
                else -> {}
            }
        }
    }

    // Scrolls the list so that the marked row shows, or to its top where none is marked.
    private fun revealMarked(model: PathPicker) {
        val at = model.selected
        if (at < 0) return pickerScroll.scrollToTop()
        val top = at * PICKER_ROW
        val viewport = pickerListHeight
        when {
            top < pickerScroll.scrollY -> pickerScroll.scrollToY(top)
            viewport > 0f && top + PICKER_ROW > pickerScroll.scrollY + viewport -> pickerScroll.scrollToY(top + PICKER_ROW - viewport)
        }
    }

    override fun render(): Element {
        if (!rendered) {
            rendered = true
            val work = waiting.toList()
            waiting.clear()
            for (one in work) launch { one() }
        }
        val current = ide
        // Here and not where the setting changes: the window is known only while it draws.
        Kpui.currentWindow()?.maxFrameRate = if (savingPower) settings.savingFrames.rate.toFloat() else 0f
        // The start screen and the dialogs follow the look chosen in the settings, as the IDE does.
        val box = when (settings.appearance) {
            Appearance.System -> Div()
            Appearance.Dark -> themed(Theme.dark())
            Appearance.Light -> themed(Theme.light())
        }
        box.apply {
            // Nothing here takes keys or presses: without focus a key goes to the outermost
            // element that does, which has to be the IDE's own root (FEEDBACK.md 62).
            col(); sizeFull()
            if (current != null) child(current) else startScreen(this)
            pickerDialog(this)
            sshDialog(this)
            unsavedDialog(this)
            noticeDialog(this)
        }
        return box
    }

    /** The screen without a project: the two ways to open one, and the projects opened lately. */
    private fun startScreen(box: Div) {
        recentChanged
        val missing = gone
        val size = windowSize()
        val width = minOf(560f, size.width - 32f).coerceAtLeast(0f)
        val top = (size.height * 0.12f).coerceIn(16f, 96f)
        // A project on another machine only where this program can reach one.
        val paths = recent.paths.filter { openElsewhere != null || !it.startsWith(SshAddress.SCHEME) }
        box.add(surface {
            val palette = theme.palette
            id("startScreen")
            col(); flex1(); itemsCenter(); minH(0.px)
            // The keys of Open Folder and Open File are the IDE's, bound in its context.
            keyContext(IdeKeys.CONTEXT)
            onAction<OpenFolder> { pickFolder() }
            if (openElsewhere != null) onAction<OpenOverSsh> { askForSsh() }
            if (opensFiles) {
                onAction<OpenFile> { pickFile() }
            }
            if (opensDropped) onFileDrop { openDropped(it.paths) }
            onKeyDown { event ->
                when (event.key) {
                    Keys.Down -> event.window.focusNext()
                    Keys.Up -> event.window.focusPrevious()
                    else -> event.propagate()
                }
            }
            div {
                col(); gap(14.px); w(width.px); pt(top.px); pb(16.px); flex1(); minH(0.px)
                div {
                    col(); gap(4.px); shrink0()
                    // The buttons below say what there is to do.
                    text("kpui Editor") { semibold(); textSize(24.px) }
                }
                div {
                    row(); gap(8.px); wrap(); shrink0()
                    button("Open Folder…", ButtonVariant.Primary) { id("openFolder"); autoFocus(); onClick { pickFolder() } }
                    if (opensFiles) button("Open File…") { id("openFile"); onClick { pickFile() } }
                    if (openElsewhere != null) button("Open over SSH…") { id("openSsh"); onClick { askForSsh() } }
                }
                if (opensFiles) {
                    text("${keysOf(OpenFolder)} opens a folder, ${keysOf(OpenFile)} a file, and so does dragging one here.") {
                        textColor(palette.textMuted); textSize(12.px); shrink0()
                    }
                } else if (opensDropped) {
                    text("A folder or a file dragged here opens too.") {
                        textColor(palette.textMuted); textSize(12.px); shrink0()
                    }
                }
                startExtra?.invoke(this)
                text("Recent projects") { medium(); textSize(12.px); textColor(palette.textMuted); pt(8.px); shrink0() }
                if (paths.isEmpty()) {
                    text("No project was opened yet.") { textColor(palette.textMuted); shrink0() }
                } else {
                    div {
                        id("recentProjects")
                        col(); gap(2.px); flex1(); minH(0.px); overflowYScroll()
                        for (path in paths) recentRow(this, path, path in missing)
                    }
                }
            }
        })
    }

    private fun recentRow(box: Div, path: String, missing: Boolean) {
        val palette = theme.palette
        val name = nameOf(path)
        box.div {
            id("recent:$path")
            row(); itemsCenter(); gap(10.px); h(48.px); pl(10.px); pr(4.px); rounded(8.px); shrink0()
            cursorPointer(); focusable(); role(Role.Button); label(if (missing) "$name, not found" else name)
            hover { bg(palette.surfaceHover) }
            active { bg(palette.surfacePressed) }
            focusVisible { bg(palette.surfaceHover) }
            icon(FOLDER_ICON) { size(20.px); stroke(1.75f); color(palette.textMuted) }
            div {
                col(); flex1(); minW(0.px)
                text(name) { medium(); maxLines(1); ellipsis(); if (missing) textColor(palette.textMuted) }
                text(display(path)) { textColor(palette.textMuted); textSize(12.px); maxLines(1); ellipsis() }
            }
            if (missing) text("not found") { textColor(palette.danger); textSize(12.px); shrink0() }
            div {
                id("forget:$path")
                w(36.px); h(36.px); center(); shrink0(); rounded(18.px)
                role(Role.Button); label("Remove $name from the recent projects")
                hover { bg(palette.surfacePressed) }
                icon(Icons.Close) { size(16.px); stroke(2f); color(palette.textMuted) }
                onClick { forget(path) }
            }
            onClick { openPath(path) }
        }
    }

    private class Place(val label: String, val path: String, val recent: Boolean = false)

    // Where the prompt goes with one click: the home folder, the project, the top, and the projects opened lately.
    private fun places(): List<Place> {
        val out = ArrayList<Place>()
        out += Place("Home", home)
        val root = ide?.root
        if (root != null) out += Place(PathText.name(root).ifEmpty { root }, root)
        out += Place("Computer", "/")
        // The prompt walks this machine's folders.
        for (path in recent.paths) if (path != root && path !in gone && !path.startsWith(SshAddress.SCHEME)) out += Place(PathText.name(path).ifEmpty { path }, path, recent = true)
        return out
    }

    /**
     * The prompt of Open Folder and Open File: the path in a field, the folder's entries under
     * it, places beside them. The focus stays in the field; the keys walk the list from there.
     */
    private fun pickerDialog(box: Div) {
        val model = pickerModel
        val open = pickerOpen && model != null
        val size = windowSize()
        val width = minOf(700f, size.width - 16f).coerceAtLeast(0f)
        val wide = width >= 560f
        val listHeight = (size.height - 300f).coerceIn(120f, 380f)
        val key = fieldKey
        box.dialog(open, onClose = { pickerOpen = false }, style = { w(width.px); maxW(width.px); minW(0.px); p(12.px); gap(8.px) }) {
            if (model == null) return@dialog
            pickerChanged
            recentChanged
            pickerListHeight = listHeight
            val palette = theme.palette
            val folders = model.mode == PathPicker.Mode.Folder
            val title = if (folders) "Open Folder" else "Open File"
            id("pathPicker")
            label(title)
            onKeyDown { event ->
                val m = event.modifiers
                when {
                    event.key == Keys.Up && m.alt -> picking { it.up(); null }
                    event.key == Keys.Down -> moveMark(model, 1)
                    event.key == Keys.Up -> moveMark(model, -1)
                    event.key == Keys.PageDown -> moveMark(model, PICKER_PAGE)
                    event.key == Keys.PageUp -> moveMark(model, -PICKER_PAGE)
                    event.key == Keys.Tab && !m.shift && !m.primary && !m.alt -> picking { it.complete(); null }
                    event.key == "h" && m.primary && !m.shift && !m.alt -> toggleHidden(model)
                    else -> event.propagate()
                }
            }
            div {
                row(); itemsCenter(); gap(8.px); shrink0()
                text(title) { semibold(); textSize(16.px) }
                spacer()
                checkbox(model.showHidden, "Hidden", style = { id("pickerHidden"); keepFocus() }) { toggleHidden(model) }
                button("Up", ButtonVariant.Ghost) {
                    id("pickerUp"); h(28.px); keepFocus(); label("Go up a folder")
                    onClick { picking { it.up(); null } }
                }
            }
            textField(model.text, "Path", style = {
                id("pickerPath-$key"); autoFocus(); includeComposition(); label("Path")
                onSubmit { picking { it.confirm() } }
            }) { typed ->
                model.type(typed)
                // Going up put another text in the field than was typed.
                if (model.text != typed) fieldKey++
                pickerChanged++
                // The folder's entries follow; the field stays the one being typed in.
                later {
                    model.settle()
                    pickerChanged++
                    revealMarked(model)
                }
            }
            val all = places()
            if (!wide) {
                div {
                    id("pickerPlaces")
                    row(); gap(6.px); shrink0(); overflowXScroll(); scrollbars(false)
                    for (place in all) chip(place.label) { id("place:${place.path}"); keepFocus(); shrink0(); onClick { picking { it.goTo(place.path); null } } }
                }
            }
            div {
                row(); gap(8.px); h(listHeight.px); shrink0(); minH(0.px)
                if (wide) {
                    div {
                        id("pickerPlaces")
                        col(); w(170.px); shrink0(); overflowYScroll(); pr(4.px)
                        var recentTitled = false
                        for (place in all) {
                            if (place.recent && !recentTitled) {
                                recentTitled = true
                                text("Recent projects") { textSize(11.px); medium(); textColor(palette.textMuted); px(8.px); pt(10.px); pb(2.px) }
                            }
                            div {
                                id("place:${place.path}")
                                row(); itemsCenter(); h(PICKER_ROW.px); px(8.px); rounded(4.px); shrink0()
                                cursorPointer(); keepFocus(); role(Role.Button); label(place.label)
                                if (place.path == model.folder) bg(palette.surfacePressed) else hover { bg(palette.surfaceHover) }
                                text(place.label) { maxLines(1); ellipsis() }
                                tooltip(display(place.path), placement = Placement.RightStart)
                                onClick { picking { it.goTo(place.path); null } }
                            }
                        }
                    }
                    div { w(1.px); bg(palette.border) }
                }
                pickerList(this, model)
            }
            val target = model.target()
            val hint = when (target) {
                is PathPicker.Choice.OpenFolder -> "Enter opens ${display(target.path)}" + if (model.selected >= 0) " · Tab or a double click goes into it" else ""
                is PathPicker.Choice.OpenFile -> "Enter or a double click opens ${PathText.name(target.path)}"
                is PathPicker.Choice.GoInto -> "Enter or a double click goes into ${PathText.name(target.path)}"
                null -> if (folders) "Type a path, or choose a folder" else "Type a path, or choose a file"
            }
            div {
                if (wide) { row(); itemsCenter() } else col()
                gap(8.px); shrink0()
                div {
                    col(); minW(0.px)
                    if (wide) flex1()
                    text(hint) { maxLines(1); ellipsis() }
                    text("Alt+Up goes up · Ctrl+H shows hidden entries") { textColor(palette.textMuted); textSize(11.px); maxLines(1); ellipsis() }
                }
                div {
                    row(); gap(8.px); justifyEnd(); shrink0()
                    button("Cancel") { id("pickerCancel"); keepFocus(); onClick { pickerOpen = false } }
                    val opens = target is PathPicker.Choice.OpenFolder || target is PathPicker.Choice.OpenFile
                    button("Open", ButtonVariant.Primary, enabled = opens) {
                        id("pickerOpen"); keepFocus()
                        onClick { picking { it.confirm() } }
                    }
                }
            }
        }
    }

    private fun moveMark(model: PathPicker, delta: Int) {
        model.move(delta)
        pickerChanged++
        revealMarked(model)
    }

    private fun toggleHidden(model: PathPicker) {
        model.showHidden(!model.showHidden)
        pickerChanged++
        revealMarked(model)
    }

    // The entries of the prompt's folder, or what is in their place: the reason it could not
    // be listed, or that nothing matches. Only the rows in view are built, however many there are.
    private fun pickerList(box: Div, model: PathPicker) {
        val palette = theme.palette
        val matches = model.matches
        val marked = model.selected
        val failure = model.problem
        if (matches.isEmpty() || failure != null) {
            val folders = model.mode == PathPicker.Mode.Folder
            val empty = when {
                failure != null -> failure
                model.loading -> "Listing ${model.display(model.folder)}…"
                model.filter.isNotEmpty() -> "Nothing in ${model.display(model.folder)} has \"${model.filter}\" in its name"
                folders -> "No folders in ${model.display(model.folder)}"
                else -> "${model.display(model.folder)} is empty"
            }
            box.div {
                id("pickerEmpty")
                col(); flex1(); minW(0.px); p(8.px)
                text(empty) { textColor(if (failure != null) palette.danger else palette.textMuted) }
            }
            return
        }
        box.uniformList(matches.size, PICKER_ROW.px, block = {
            id("pickerList")
            flex1(); minW(0.px); trackScroll(pickerScroll); role(Role.List); label("Entries")
        }) { index ->
            val entry = matches[index]
            id("pick:${entry.name}")
            row(); itemsCenter(); gap(8.px); h(PICKER_ROW.px); px(8.px); rounded(4.px); minW(100.percent)
            cursorPointer(); keepFocus(); role(Role.MenuItem); label(entry.name); selected(index == marked)
            if (index == marked) bg(palette.selection) else hover { bg(palette.surfaceHover) }
            icon(if (entry.isDirectory) FOLDER_ICON else FILE_ICON) {
                size(16.px); stroke(1.75f); color(if (entry.isDirectory) palette.accent else palette.textMuted)
            }
            text(entry.name) { maxLines(1); ellipsis() }
            // As in a file dialog: a click marks the row, for Enter and the Open button; the
            // second click of a double click goes into the folder or opens the file. A finger
            // has no double click and goes in with one tap, as the project's tree does.
            onClick { event ->
                if (event.pointer == PointerKind.Touch || event.clickCount >= 2) {
                    picking { it.click(index) }
                } else {
                    model.select(index)
                    pickerChanged++
                }
            }
        }
    }

    /** Asks where the folder on another machine is, and says why it could not be reached. */
    private fun sshDialog(box: Div) {
        val size = windowSize()
        val width = minOf(520f, size.width - 16f).coerceAtLeast(0f)
        val busy = sshBusy
        val failure = sshFailure
        val before = recent.paths.filter { it.startsWith(SshAddress.SCHEME) }.take(SSH_BEFORE)
        box.dialog(sshOpen, onClose = { closeSsh() }, title = "Open over SSH", style = { w(width.px); maxW(width.px); minW(0.px) }) {
            val palette = theme.palette
            id("sshDialog")
            text("A folder on another machine, as ssh reaches it. Its files stay there; Git, the language servers and the terminal run there too.") {
                textColor(palette.textMuted); textSize(12.px)
            }
            textField(sshText, "user@machine:/folder", style = {
                id("sshAddress"); autoFocus(); label("Address")
                onSubmit { openSsh(sshText) }
            }) { typed ->
                sshText = typed
                sshFailure = null
            }
            if (before.isNotEmpty()) {
                div {
                    id("sshBefore")
                    row(); gap(6.px); wrap()
                    for (address in before) chip(display(address)) { id("ssh:$address"); keepFocus(); onClick { openSsh(address) } }
                }
            }
            when {
                failure != null -> for (line in failure.lines()) text(line) { textColor(palette.danger) }
                busy -> text("Connecting to ${SshAddress.parse(sshText)?.host ?: "it"}…") { textColor(palette.textMuted) }
                else -> text("ssh signs in as it does in a terminal, with your keys and ~/.ssh/config. The editor types no password.") {
                    textColor(palette.textMuted); textSize(12.px)
                }
            }
            div {
                row(); gap(8.px); justifyEnd()
                button("Cancel") { id("sshCancel"); onClick { closeSsh() } }
                button("Open", ButtonVariant.Primary) { id("sshOpen"); onClick { openSsh(sshText) } }
            }
        }
    }

    /** Asks what to do with unsaved files before the project is left. */
    private fun unsavedDialog(box: Div) {
        val leaving = asking
        box.dialog(leaving != null, onClose = { asking = null }, title = "Save changes?") {
            if (leaving == null) return@dialog
            val palette = theme.palette
            id("unsaved")
            val names = leaving.files.map { PathText.name(it) }
            val what = if (names.size == 1) "${names[0]} has changes that were not saved." else "${names.size} files have changes that were not saved:"
            text(what)
            if (names.size > 1) text(names.take(8).joinToString(", ") + if (names.size > 8) ", …" else "") { textColor(palette.textMuted) }
            div {
                row(); gap(8.px); justifyEnd(); wrap()
                button("Cancel") { id("unsavedCancel"); onClick { stay() } }
                button("Discard", ButtonVariant.Danger) { id("unsavedDiscard"); onClick { discardAndLeave() } }
                button("Save all", ButtonVariant.Primary) { id("unsavedSave"); autoFocus(); onClick { saveAndLeave() } }
            }
        }
    }

    private fun noticeDialog(box: Div) {
        val message = notice
        box.dialog(message != null, onClose = { notice = null }) {
            if (message == null) return@dialog
            id("notice")
            for (line in message.lines()) text(line)
            div {
                row(); justifyEnd()
                button("OK", ButtonVariant.Primary) { id("noticeOk"); autoFocus(); onClick { notice = null } }
            }
        }
    }

    override fun release() {
        ide?.release()
        elsewhere?.close()
        arriving?.close()
        super.release()
    }
}

// Outlines on a 24-unit grid, like the components' [Icons].
private const val FOLDER_ICON = "M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"
private const val FILE_ICON = "M7 3h7l4 4v13a1 1 0 0 1-1 1H7a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1zM14 3v4h4"

// How many addresses opened before the question about a machine offers.
private const val SSH_BEFORE = 4

private const val PICKER_ROW = 30f
private const val PICKER_PAGE = 10

// How long leaving a project waits for its files to be written: a minute, in steps.
private const val SAVE_WAIT_MILLIS = 10L
private const val SAVE_WAIT_STEPS = 6000

/**
 * A project on another machine, as a program hands it to the [Workbench]: its files ([fs]), its
 * folder there ([root]) and a [file] to open in it, the language [servers] and [shells] of that
 * machine (`null` leaves the terminal out), the [machine]'s name to show, and the [address] it is
 * remembered and opened again by. [close] ends the connection when the project is left.
 */
class ElsewhereProject(
    val fs: ProjectFs, val root: String, val address: String, val machine: String,
    val servers: List<LanguageServerSpec> = emptyList(), val shells: Shells? = null, val file: String? = null, val close: () -> Unit = {},
)

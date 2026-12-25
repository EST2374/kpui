package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.OutputPlace
import dev.kpui.editor.model.OutputPlaces
import dev.kpui.editor.model.WebAddresses
import dev.kpui.editor.model.PathText
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.RunTarget
import dev.kpui.editor.model.Shell
import dev.kpui.editor.model.Shells
import dev.kpui.editor.model.TestOutput
import dev.kpui.editor.model.TestReports
import dev.kpui.editor.model.TestResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The terminals of a project, one a tab, that the [IdeView] shows under the editors
 * (Alt+F12): each runs the user's shell, from [shells], in the project's folder [root] or in
 * the one it was opened for, or a program that was started from the code ([run]). They go on
 * while the tool window is hidden, and end with the project. All keys are the shell's, except
 * those bound for [IdeKeys.TERMINAL].
 *
 * A file that the output names is underlined under the pointer, and a click opens it
 * ([filesFor], [onOpenPlace]). Beside the output of tests stands how each ended, which is read
 * from the files of the build tool in [fs], and before those are there from the output.
 */
class TerminalTool(private val shells: Shells, private val root: String, private val fs: ProjectFs? = null) : View() {
    /** A tab: its [name] and the [terminal] in it, of a shell or of the program that [target] is. */
    class Tab internal constructor(val name: String, val folder: String, val terminal: Terminal, val target: RunTarget? = null) {
        /** How the tests ended, where [target] runs some. */
        var tests: TestPane? = null
            internal set

        internal val focus = FocusHandle()
        internal var shell: Shell? = null
        internal var job: Job? = null
        internal var stopped = false
    }

    // The programs that have not ended.
    private var running: Set<Tab> by state(emptySet())

    /** The tabs, in the order they were opened. */
    var tabs: List<Tab> by state(emptyList())
        private set

    /** Which of them shows. */
    var active: Int by state(0)
        private set

    /** The size of the text, in logical pixels. */
    var fontSize: Float by state(13f)

    /** Called when the last tab was closed, or its shell ended. */
    var onEmpty: () -> Unit = {}

    /**
     * The files a path in the output of a shell started in a folder may mean: usually one, none
     * where there is no such file, several where only a name was printed that many have.
     */
    var filesFor: suspend (path: String, folder: String) -> List<String> = { _, _ -> emptyList() }

    /** Called with a click on a file that the output names: the files it may be, and the place in it. */
    var onOpenPlace: (files: List<String>, place: OutputPlace) -> Unit = { _, _ -> }

    /** Opens a web address in the browser; `null` where there is none, and addresses are no links. */
    var onOpenUrl: ((url: String) -> Unit)? = null

    /** Called with the tests of [RunTarget] when they are done. */
    var onTestsDone: (target: RunTarget, results: List<TestResult>) -> Unit = { _, _ -> }

    /** Called when the program that a [RunTarget] is has ended. */
    var onEnded: (target: RunTarget) -> Unit = {}

    /** Called before the program that a [RunTarget] is gets its end asked for. */
    var onStopping: (target: RunTarget) -> Unit = {}

    /** Called to go to the code of one of the tests of a [RunTarget]. */
    var onOpenTest: (target: RunTarget, test: TestResult) -> Unit = { _, _ -> }

    /** Called to run the tests of a [RunTarget] that failed once more. */
    var onRunFailed: (target: RunTarget, failed: List<TestResult>) -> Unit = { target, failed -> run(target.only(failed)) }

    private var testsWidth: Float by state(320f)

    // What was found for the paths of the line under the pointer; only of that one, so that a
    // file made later is seen the next time.
    private var lookedAt = ""
    private var found: Map<String, List<String>> by state(emptyMap())

    // The web addresses in [line], and the files it names once it is known that they are there.
    private fun linksIn(line: String, folder: String): List<TerminalLink> {
        val addresses = WebAddresses.find(line)
        val browse = onOpenUrl
        val web = if (browse == null) emptyList() else addresses.map { TerminalLink(it.start, it.end) { browse(it.url) } }
        // The end of an address can look like a file's path.
        val places = OutputPlaces.find(line).filter { place -> addresses.none { place.start < it.end && it.start < place.end } }
        val key = "$folder\n$line"
        if (lookedAt != key) {
            lookedAt = key
            if (places.isEmpty()) return web
            launch {
                val files = HashMap<String, List<String>>()
                for (place in places) if (place.path !in files) files[place.path] = filesFor(place.path, folder)
                // Rendering again has the grid ask again.
                if (lookedAt == key) found = files
            }
            return web
        }
        return web + places.mapNotNull { place ->
            val files = found[place.path]
            if (files.isNullOrEmpty()) null else TerminalLink(place.start, place.end) { onOpenPlace(files, place) }
        }
    }

    /** Whether the keys go to a terminal. */
    val isFocused: Boolean get() = tabs.any { it.focus.isFocused }

    /** Shows the terminal that was in front, with the focus; the first time it starts one. */
    fun show() {
        val tab = tabs.getOrNull(active)
        if (tab == null) open() else tab.focus.focus()
    }

    /** As [show], but goes from a program that has ended to a shell, to type the next command there. */
    fun showShell() {
        val tab = tabs.getOrNull(active)
        if (tab?.target == null || tab in running) return show()
        val shell = tabs.indexOfLast { it.target == null }
        if (shell >= 0) activate(shell) else open()
    }

    /** Starts a shell in [folder] in a new tab, which takes the focus. */
    fun open(folder: String = root) {
        val name = if (folder == root) shells.name else PathText.name(folder)
        val same = tabs.count { it.name == name || it.name.startsWith("$name (") }
        val tab = Tab(if (same == 0) name else "$name (${same + 1})", folder, Terminal())
        tabs = tabs + tab
        active = tabs.lastIndex
        tab.focus.focus()
        tab.job = launch { run(tab, folder) }
    }

    /**
     * Starts [target] in a tab of its own, which stays when it has ended, to be read. Started
     * again it takes the tab it had; one that is still running is ended first. The focus stays
     * where it is.
     */
    fun run(target: RunTarget) {
        val before = tabs.indexOfFirst { it.target?.name == target.name && it.target.folder == target.folder }
        val old = tabs.getOrNull(before)
        val tab = Tab(target.name, target.folder, Terminal(), target)
        if (target.tests != null && fs != null) tab.tests = TestPane { filesFor(it, target.folder) }.also { pane ->
            pane.onOpenTest = { onOpenTest(target, it) }
            pane.onRunFailed = { onRunFailed(target, it) }
            pane.onOpenPlace = { files, place -> onOpenPlace(files, place) }
        }
        val hadFocus = old?.focus?.isFocused == true
        tabs = if (old == null) tabs + tab else tabs.toMutableList().also { it[before] = tab }
        active = tabs.indexOf(tab)
        if (hadFocus) tab.focus.focus()
        running = running + tab
        old?.let { hangUp(it) }
        tab.job = launch {
            try {
                // It may hold what the new one needs, a server its port.
                old?.job?.join()
                if (!tab.stopped && tab in tabs) run(tab, target.folder)
            } finally {
                running = running - tab
            }
            onEnded(target)
        }
    }

    /** Whether the program in [tab] has not ended. */
    fun isRunning(tab: Tab): Boolean = tab in running

    /** The program that [stop] ends: the one in front, else the one started last. */
    val stoppable: Tab? get() = tabs.getOrNull(active)?.takeIf { it in running } ?: tabs.lastOrNull { it in running }

    /** Ends the program in [tab], whose output stays. */
    fun stop(tab: Tab? = stoppable) {
        if (tab == null || tab !in running) return
        tab.stopped = true
        hangUp(tab)
    }

    /** As [stop], and waits until it has ended. */
    internal suspend fun end(tab: Tab) {
        stop(tab)
        tab.job?.join()
    }

    private fun hangUp(tab: Tab) {
        tab.target?.let { onStopping(it) }
        tab.shell?.hangUp()
    }

    private suspend fun run(tab: Tab, folder: String) {
        val pane = tab.tests
        val task = tab.target?.tests
        if (pane == null || task == null || fs == null) {
            runShell(tab, folder)
            return
        }
        val reports = TestReports(fs, task)
        reports.remember()
        val output = TestOutput(task.tool)
        var seen = 0
        var reading: Job? = null
        var read = emptyList<TestResult>()
        fun show() = pane.progress(output.soFar.let { if (read.isEmpty()) it else it.copy(results = read) })
        val code = runShell(tab, folder) { bytes ->
            if (!output.take(bytes)) return@runShell
            show()
            // A class that has ended has its file, or gets it in a moment.
            if (output.reported > seen && reading?.isActive != true) reading = launch {
                do {
                    seen = output.reported
                    delay(FILE_WRITTEN)
                    read = reports.read(success = false)
                    show()
                } while (output.reported > seen)
            }
        }
        reading?.cancelAndJoin()
        if (tab !in tabs) return
        pane.finish(if (code == null) emptyList() else reports.read(success = code == 0))
        val results = pane.results.orEmpty()
        if (results.isNotEmpty()) onTestsDone(tab.target, results)
    }

    // Until it ends, with which code; `null` if it could not be started.
    private suspend fun runShell(tab: Tab, folder: String, printed: (ByteArray) -> Unit = {}): Int? {
        val terminal = tab.terminal
        // The first frame makes the terminal as large as its box: a shell that starts at
        // another size draws its prompt twice. A box of just this size says nothing.
        val sized = CompletableDeferred<Unit>()
        terminal.onResize = { _, _ -> sized.complete(Unit) }
        withTimeoutOrNull(FIRST_FRAME) { sized.await() }
        val started = TimeSource.Monotonic.markNow()
        val shell = try {
            // Not to be dropped half way: whoever has a shell must hang up on it.
            withContext(NonCancellable) { shells.start(folder, terminal.columns, terminal.rows, tab.target?.command) }
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            note(terminal, failure.message ?: "Could not start ${shells.name}")
            return null
        }
        tab.shell = shell
        terminal.onSend = shell::send
        terminal.onResize = shell::resize
        shell.resize(terminal.columns, terminal.rows)
        // Closed or stopped while it started.
        if (tab !in tabs || tab.stopped) shell.hangUp()
        val code = shell.run { bytes -> withContext(Kpui.uiDispatcher) { terminal.write(bytes); printed(bytes) } }
        tab.shell = null
        terminal.onSend = {}
        if (tab.target != null) {
            // The colours it left on are not those of what follows, and nobody types here any more.
            terminal.write("\u001b[0m\u001b[?25l\r\n")
            if (tab.stopped) terminal.write("Stopped\r\n")
            else terminal.write("${if (code == 0) "" else "\u001b[31m"}Process finished with exit code $code\u001b[0m\r\n")
            return code
        }
        // A shell that could not even start has said why.
        if (code != 0 && started.elapsedNow() < TOO_SOON) note(terminal, "Ended with code $code") else remove(tab)
        return code
    }

    private fun note(terminal: Terminal, text: String) = terminal.write("\r\n\u001b[31m$text\u001b[0m\r\n")

    /** Closes the tab at [index] and ends what runs in it. */
    fun close(index: Int = active) {
        val tab = tabs.getOrNull(index) ?: return
        hangUp(tab)
        remove(tab)
    }

    private fun remove(tab: Tab) {
        val index = tabs.indexOf(tab)
        if (index < 0) return
        val hadFocus = tab.focus.isFocused
        tabs = tabs - tab
        if (index < active || active > tabs.lastIndex) active = (active - 1).coerceAtLeast(0)
        if (tabs.isEmpty()) onEmpty() else if (hadFocus) tabs[active].focus.focus()
    }

    /** Brings the tab at [index] to the front, with the focus. */
    fun activate(index: Int) {
        val tab = tabs.getOrNull(index) ?: return
        active = index
        tab.focus.focus()
    }

    /** Brings the next tab to the front, or the one before, going round at the ends. */
    fun cycle(forward: Boolean = true) {
        if (tabs.isNotEmpty()) activate((active + if (forward) 1 else tabs.lastIndex).mod(tabs.size))
    }

    override fun release() {
        val open = tabs
        tabs = emptyList()
        for (tab in open) hangUp(tab)
        super.release()
    }

    override fun render(): Element {
        val tab = tabs.getOrNull(active)
        val size = fontSize
        found
        val palette = if (theme.isDark) TerminalPalette.Dark else TerminalPalette.Light
        return div {
            col(); flex1(); minW(0.px); minH(0.px); bg(palette.background)
            onAction<NewTerminal> { open() }
            onAction<CloseTab> { close() }
            onAction<NextTab> { cycle() }
            onAction<PreviousTab> { cycle(forward = false) }
            val tests = tab?.tests
            if (tab == null) return@div
            if (tests == null) return@div output(this, tab, size, palette)
            splitPane(testsWidth, { testsWidth = it }, minSize = 160f, maxSize = 640f, first = { child(tests) }, second = {
                col(); flex1(); minW(0.px); minH(0.px)
                val failed = tests.chosen
                if (failed == null) output(this, tab, size, palette) else tests.failure(this, failed, size)
            })
        }
    }

    private fun output(box: Div, tab: Tab, size: Float, palette: TerminalPalette) {
        box.terminalGrid(tab.terminal) {
            id(tab.terminal)
            flex1(); minW(0.px); minH(0.px); px(8.px); py(4.px)
            textSize(size.px)
            palette(palette)
            links { line -> linksIn(line, tab.folder) }
            label("Terminal ${tab.name}")
            trackFocus(tab.focus)
            keyContext(IdeKeys.TERMINAL)
        }
    }

    private companion object {
        const val FIRST_FRAME = 300L
        const val FILE_WRITTEN = 100L
        val TOO_SOON: Duration = 1.seconds
    }
}

package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.debug.ByteLinks
import dev.kpui.editor.model.debug.DebugCommands
import dev.kpui.editor.model.debug.DebugFile
import dev.kpui.editor.model.debug.DebugFrame
import dev.kpui.editor.model.debug.DebugState
import dev.kpui.editor.model.debug.DebugStep
import dev.kpui.editor.model.debug.DebugThread
import dev.kpui.editor.model.debug.DebugValue
import dev.kpui.editor.model.debug.JvmDebugger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/**
 * The debugger's tool window: the calls of the program that is held at a breakpoint on the left,
 * the variables of the call that is selected on the right, and over them the buttons to go on.
 * It connects to the program that the terminal runs ([attach]); the [IdeView] says where to stop
 * and shows the line.
 */
class DebugTool internal constructor(private val links: ByteLinks) : View() {
    /** What the program does, `null` while none is debugged. */
    var state: DebugState? by state(null)
        private set

    /** What the program is called. */
    var name: String by state("")
        private set

    /** The calls, the innermost first; empty while the program runs. */
    var frames: List<DebugFrame> by state(emptyList())
        private set

    /** The call whose variables show. */
    var frame: DebugFrame? by state(null)
        private set

    /** The variables of [frame]. */
    var variables: List<DebugValue> by state(emptyList())
        private set

    /** The lines of each file whose code the program has, `null` while there is no program. */
    var bound: Map<DebugFile, Set<Int>>? by state(null)
        private set

    private var threads: List<DebugThread> by state(emptyList())
    private var thread: DebugThread? by state(null)
    private var threadsOpen by state(false)
    private var framesWidth by state(320f)
    private var selected: Any? by state(null)
    private var librariesOpen by state(false)
    private var librariesSelected: Any? by state(null)
    private var insideRead by state(0)

    // A variable in the tree: where it is, by the names on the way to it, and what is in it once that was asked for.
    private class Node(val path: String, val depth: Int, val value: DebugValue) {
        var inside: List<Node>? = null
    }

    private var nodes: List<Node> = emptyList()

    // What was unfolded stays so from step to step.
    private val open = HashSet<String>()

    // What the variables were when the program was held last, to mark those that are others now.
    private var before: Map<String, String> = emptyMap()
    private var beforeIn = ""

    /** Called when the program was held, or another call was selected: the place to show and the variables there. */
    var onShow: (frame: DebugFrame, values: List<DebugValue>) -> Unit = { _, _ -> }

    /** Called when the program goes on or ends: no line is held any more. */
    var onGone: () -> Unit = {}

    /** Called when the program was held and nobody looks here yet. */
    var onHeld: () -> Unit = {}

    /** Called when [bound] is another. */
    var onBound: () -> Unit = {}

    /** Called to end the program. */
    var onStop: () -> Unit = {}

    private var debugger: JvmDebugger? = null
    private var job: Job? = null
    private var looking: Job? = null
    private var wasHeld = false

    /**
     * Waits until the program called [name], which was just started and [isAlive], listens for a
     * debugger, and debugs it with [lines] to stop at. A build that starts one JVM after the other
     * is followed from each to the next.
     */
    fun attach(name: String, isAlive: () -> Boolean, lines: suspend () -> Map<DebugFile, Set<Int>>) {
        leave()
        this.name = name
        state = DebugState.Connecting
        bound = emptyMap()
        onBound()
        job = launch {
            try {
                while (isAlive()) {
                    val link = links.connect(DebugCommands.PORT)
                    if (link == null) {
                        delay(RETRY_MILLIS)
                        continue
                    }
                    val now = JvmDebugger(link)
                    debugger = now
                    now.onChange = { changed(now) }
                    try {
                        now.run(lines())
                    } catch (cancelled: CancellationException) {
                        now.leave()
                        throw cancelled
                    } catch (failure: Exception) {
                        // Whoever listens there speaks something else, or went away in the middle of it.
                        now.leave()
                    }
                    debugger = null
                    gone()
                    state = DebugState.Connecting
                    delay(RETRY_MILLIS)
                }
            } finally {
                debugger = null
                gone()
                state = null
                bound = null
                onBound()
            }
        }
    }

    /** Lets go of the program, which runs on by itself: before it is ended, since one that is held would not hear of it. */
    fun leave() {
        debugger?.leave()
        debugger = null
        job?.cancel()
        job = null
    }

    /** Stops at [lines] of each file from now on, and at no others. */
    fun stopAt(lines: Map<DebugFile, Set<Int>>) {
        val now = debugger ?: return
        launch { now.stopAt(lines) }
    }

    /** Lets the program go on. */
    fun resume() = go { it.resume() }

    /** Lets the program go on once it knows that it stops at [lines] of each file from now on. */
    fun resume(lines: Map<DebugFile, Set<Int>>) = go {
        it.stopAt(lines)
        it.resume()
    }

    /** Goes on by one line. */
    fun step(how: DebugStep) = go { it.step(how) }

    /** Holds the program where it is. */
    fun pause() = go { it.pause() }

    private fun go(command: suspend (JvmDebugger) -> Unit) {
        val now = debugger ?: return
        launch {
            try {
                command(now)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // The program ended while it was asked.
            }
        }
    }

    private fun gone() {
        looking?.cancel()
        frames = emptyList()
        frame = null
        threads = emptyList()
        thread = null
        threadsOpen = false
        remember()
        nodes = emptyList()
        variables = emptyList()
        wasHeld = false
        onGone()
    }

    private fun remember() {
        val shown = frame ?: return
        val now = HashMap<String, String>()
        fun add(all: List<Node>) {
            for (node in all) {
                now[node.path] = node.value.text
                node.inside?.let { add(it) }
            }
        }
        add(nodes)
        before = now
        beforeIn = shown.inClass + "." + shown.function
    }

    private fun changed(now: JvmDebugger) {
        if (debugger !== now) return
        if (bound != now.bound) {
            bound = now.bound
            onBound()
        }
        if (now.state != DebugState.Paused) {
            // Between two steps the window keeps what it shows: the next stop is there at once.
            if (state == DebugState.Paused || state == null) {
                state = now.state
                looking?.cancel()
                looking = launch {
                    delay(STEP_MILLIS)
                    if (now.state != DebugState.Paused) gone()
                }
            } else {
                state = now.state
            }
            return
        }
        val calls = now.frames
        if (state == DebugState.Paused && frames === calls) return
        looking?.cancel()
        remember()
        state = DebugState.Paused
        threads = now.threads
        thread = now.thread
        frames = calls
        if (!wasHeld) onHeld()
        wasHeld = true
        // A program that was held by the button stands somewhere in Java: its own code is what one looks for.
        (calls.firstOrNull { it.isOwn && it.file != null } ?: calls.firstOrNull())?.let { select(it) }
    }

    /** Shows the variables of [call], and its line in the editor. */
    fun select(call: DebugFrame) {
        val now = debugger ?: return
        looking?.cancel()
        frame = call
        librariesSelected = null
        // At once: the variables can take a moment.
        onShow(call, emptyList())
        looking = launch {
            val values = now.variables(call)
            if (frame !== call) return@launch
            nodes = values.map { Node(it.name, 0, it) }
            variables = values
            onShow(call, values)
            for (node in nodes) unfoldAgain(now, node)
        }
    }

    private suspend fun unfoldAgain(now: JvmDebugger, node: Node) {
        if (node.path !in open || !node.value.hasInside) return
        read(now, node)
        for (child in node.inside.orEmpty()) unfoldAgain(now, child)
    }

    private suspend fun read(now: JvmDebugger, node: Node) {
        node.inside = childrenOf(node, now.inside(node.value))
        insideRead++
    }

    // Two fields of one name, in a class and the one below it, are two rows.
    private fun childrenOf(node: Node, values: List<DebugValue>): List<Node> {
        val seen = HashSet<String>()
        return values.mapIndexed { i, value -> Node("${node.path}\n${if (seen.add(value.name)) value.name else "${value.name}\t$i"}", node.depth + 1, value) }
    }

    private fun toggle(node: Node) {
        val now = debugger ?: return
        if (!open.remove(node.path)) {
            open.add(node.path)
            if (node.inside == null) launch { read(now, node) }
        }
        insideRead++
    }

    /** What the variable or the field of `this` called [name] is where the program is held, or `null`. */
    suspend fun valueOf(name: String): String? {
        val now = debugger ?: return null
        val shown = nodes
        shown.firstOrNull { it.value.name == name }?.let { return it.value.text }
        val self = shown.firstOrNull { it.value.name == "this" && it.value.hasInside } ?: return null
        if (self.inside == null) read(now, self)
        return self.inside?.firstOrNull { it.value.name == name }?.value?.text
    }

    /** Whether the program is held, and can go on. */
    val isHeld: Boolean get() = state == DebugState.Paused

    override fun render(): Element {
        val palette = theme.palette
        val now = state
        val calls = frames
        val shown = frame
        return div {
            id("debugTool")
            col(); flex1(); minW(0.px); minH(0.px); textSize(12.px)
            div {
                row(); itemsCenter(); gap(2.px); h(30.px); px(8.px); shrink0()
                val held = now == DebugState.Paused
                if (now == DebugState.Running) command(this, "Pause program", PauseProgram, PAUSE_ICON, true) { pause() }
                else command(this, "Resume program", ResumeProgram, RESUME_ICON, held) { resume() }
                command(this, "Stop", StopRun, STOP, now != null) { onStop() }
                div { w(1.px); h(14.px); mx(6.px); shrink0(); bg(palette.border) }
                command(this, "Step over", StepOver, OVER_ICON, held) { step(DebugStep.Over) }
                command(this, "Step into", StepInto, INTO_ICON, held) { step(DebugStep.Into) }
                command(this, "Step out", StepOut, OUT_ICON, held) { step(DebugStep.Out) }
                div { w(1.px); h(14.px); mx(6.px); shrink0(); bg(palette.border) }
                threadChoice(this)
                if (thread == null) text(
                    when (now) {
                        null -> "No program is debugged"
                        DebugState.Connecting -> "Waiting for $name to start…"
                        else -> "$name runs"
                    },
                ) { textColor(palette.textMuted); maxLines(1); ellipsis(); minW(0.px) }
            }
            if (calls.isEmpty()) return@div
            splitPane(framesWidth, { framesWidth = it }, minSize = 160f, maxSize = 700f, first = {
                col(); flex1(); minW(0.px); minH(0.px)
                val rows = callRows(calls)
                tree(
                    rows, librariesSelected?.takeIf { key -> rows.any { it.key == key } } ?: shown?.index,
                    onSelect = { row ->
                        librariesSelected = row.key.takeIf { row.expandable }
                        if (!row.expandable) calls.getOrNull(row.key as Int)?.let { if (it !== frame) select(it) }
                    },
                    onToggle = { librariesOpen = !librariesOpen },
                    onOpen = { row -> if (!row.expandable) calls.getOrNull(row.key as Int)?.let { select(it) } },
                    rowHeight = 22.px,
                    style = { id("debugFrames"); flex1(); label("Calls") },
                ) { row ->
                    // The tree writes what the folded ones are called.
                    if (row.expandable) return@tree
                    val call = calls[row.key as Int]
                    text(call.function) { maxLines(1); shrink0(); if (!call.isOwn) textColor(palette.textMuted) }
                    val where = call.file?.let { if (call.line < 0) it.name else "${it.name}:${call.line + 1}" }
                    text(if (where == null) call.inClass else "$where, ${call.inClass}") { maxLines(1); textColor(palette.textMuted) }
                }
            }, second = { variablesTree(this) })
        }
    }

    // The calls between one's own that libraries make, a test runner's fifty above all, are one row until it is unfolded.
    private fun callRows(calls: List<DebugFrame>): List<TreeRow> {
        if (calls.none { it.isOwn }) return calls.map { TreeRow(it.index, "", 0) }
        val rows = ArrayList<TreeRow>()
        var at = 0
        while (at < calls.size) {
            var end = at
            while (end < calls.size && !calls[end].isOwn) end++
            if (end - at < FOLDED_CALLS) {
                rows += TreeRow(calls[at].index, "", 0)
                at++
                continue
            }
            rows += TreeRow("libraries $at", "${end - at} calls in libraries", 0, true, librariesOpen)
            if (librariesOpen) for (i in at until end) rows += TreeRow(calls[i].index, "", 1)
            at = end
        }
        return rows
    }

    private fun variablesTree(box: Div) {
        val palette = theme.palette
        val colors = CodeColors.forTheme(theme)
        insideRead
        variables
        val byPath = LinkedHashMap<String, Node>()
        val rows = ArrayList<TreeRow>()
        fun add(all: List<Node>) {
            for (node in all) {
                val unfolded = node.path in open && node.value.hasInside
                byPath[node.path] = node
                rows += TreeRow(node.path, "", node.depth, node.value.hasInside, unfolded)
                if (unfolded) node.inside?.let { add(it) }
            }
        }
        add(nodes)
        val compare = frame?.let { it.inClass + "." + it.function } == beforeIn
        box.apply {
            col(); flex1(); minW(0.px); minH(0.px)
            tree(
                rows, selected,
                onSelect = { selected = it.key },
                onToggle = { row -> byPath[row.key]?.let { toggle(it) } },
                rowHeight = 22.px,
                style = { id("debugVariables"); flex1(); label("Variables") },
            ) { row ->
                val value = byPath.getValue(row.key as String).value
                fontFamily("monospace")
                if (value.name == "…") {
                    text(value.text) { textColor(palette.textMuted) }
                    return@tree
                }
                text(value.name) { color(colors.property); maxLines(1); shrink0() }
                text("=") { textColor(palette.textMuted); shrink0() }
                val other = compare && before[row.key as String]?.let { it != value.text } == true
                text(value.text) { maxLines(1); if (other) { color(colors.changedName); medium() } }
                if (value.type.isNotEmpty() && !value.text.startsWith(value.type)) text(value.type) { textColor(palette.textMuted); maxLines(1); shrink0(); textSize(11.px) }
            }
        }
    }

    // Whose calls show, and a menu of the others.
    private fun threadChoice(box: Div) {
        val palette = theme.palette
        val current = thread ?: return
        val all = threads
        val isOpen = threadsOpen
        box.div {
            div {
                id("debugThread")
                row(); itemsCenter(); gap(4.px); h(24.px); px(8.px); rounded(4.px); cursorPointer(); keepFocus()
                role(Role.Button); label("Thread ${current.name}")
                if (isOpen) bg(palette.surfacePressed) else hover { bg(palette.surfaceHover) }
                text(current.name) { maxLines(1) }
                icon(Icons.ChevronDown) { size(12.px); stroke(2f); color(palette.textMuted) }
                onClick { threadsOpen = !isOpen }
            }
            menu(isOpen, onClose = { threadsOpen = false }, style = { id("debugThreads"); maxH(360.px); overflowYScroll() }) {
                for (each in all) item(each.name) { go { it.look(each) } }.also { if (each.id == current.id) it.medium() }
            }
        }
    }

    private fun command(box: Div, name: String, action: Action, path: String, isEnabled: Boolean, press: () -> Unit) {
        val palette = theme.palette
        val keys = keysOf(action)
        box.div {
            id(name)
            w(26.px); h(24.px); center(); shrink0(); rounded(4.px)
            role(Role.Button); label(name)
            if (!isEnabled) {
                opacity(0.35f)
            } else {
                cursorPointer(); keepFocus()
                hover { bg(palette.surfaceHover) }
                active { bg(palette.surfacePressed) }
                tooltip(if (keys.isEmpty()) name else "$name ($keys)")
                onClick { press() }
            }
            icon(path) { size(16.px); stroke(1.75f); color(if (path == STOP && isEnabled) palette.danger else palette.textMuted) }
        }
    }

    private companion object {
        const val RETRY_MILLIS = 150L

        // So many calls of libraries in a row are shown as one.
        const val FOLDED_CALLS = 3

        // Longer than most steps take, and too short to look at old variables.
        const val STEP_MILLIS = 250L

        const val RESUME_ICON = "M5 5v14M9 5v14l11-7z"
        const val PAUSE_ICON = "M9 6v12M15 6v12"
        const val STOP = "M7 7h10v10H7z"
        const val OVER_ICON = "M4 13a8 7 0 0 1 15-3M20 5v6h-6M12 17a1.5 1.5 0 1 0 0 3a1.5 1.5 0 1 0 0-3"
        const val INTO_ICON = "M12 3v10M7.5 9l4.5 4.5L16.5 9M12 17a1.5 1.5 0 1 0 0 3a1.5 1.5 0 1 0 0-3"
        const val OUT_ICON = "M12 14V4M7.5 8.5L12 4l4.5 4.5M12 17a1.5 1.5 0 1 0 0 3a1.5 1.5 0 1 0 0-3"
    }
}

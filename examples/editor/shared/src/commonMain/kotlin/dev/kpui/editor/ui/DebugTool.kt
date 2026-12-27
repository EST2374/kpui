package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.ImportLine
import dev.kpui.editor.model.debug.ByteLinks
import dev.kpui.editor.model.debug.DebugCommands
import dev.kpui.editor.model.debug.DebugFile
import dev.kpui.editor.model.debug.DebugFrame
import dev.kpui.editor.model.debug.DebugKind
import dev.kpui.editor.model.debug.DebugState
import dev.kpui.editor.model.debug.DebugStep
import dev.kpui.editor.model.debug.DebugThread
import dev.kpui.editor.model.debug.DebugValue
import dev.kpui.editor.model.debug.Debugger
import dev.kpui.editor.model.debug.ExpressionProblem
import dev.kpui.editor.model.debug.JvmDebugger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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

    /** Whether the program stops at exceptions that something catches, too; at one that nothing catches it always does. */
    var stopsAtExceptions: Boolean by state(false)
        private set

    // The exception it stopped at, or why a condition could not be checked.
    private var note: String? by state(null)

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

    /** What was asked in the field over the variables: its value, or the [problem] with it. One that [isKept] is asked again at each stop. */
    private class Asked(val text: String, val isKept: Boolean, val node: Node?, val problem: String?)

    private var asked: List<Asked> by state(emptyList())
    private var question by state("")
    private var lastQuestion = ""
    private var isAsking by state(false)
    private val field = FocusHandle()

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

    /** What a file imports, for the names in an expression. */
    var importsOf: suspend (file: DebugFile) -> List<ImportLine> = { emptyList() }

    /** Whether the program ran already when it was attached to: it is let go of then, and not ended. */
    var isAttached: Boolean by state(false)
        private set

    private var debugger: Debugger? = null
    private var job: Job? = null
    private var starts = 0
    private var looking: Job? = null
    private var wasHeld = false

    /** Whether a path is the project's own code, and not a library's. */
    var isOwn: (path: String) -> Boolean = { true }

    /**
     * Waits until the program called [name], which was just started and [isAlive], listens for a
     * debugger of its [kind], and debugs it with [lines] to stop at, each with its condition or an empty one. A build that starts one JVM after the other
     * is followed from each to the next.
     */
    fun attach(name: String, kind: DebugKind, isAlive: () -> Boolean, lines: suspend () -> Map<DebugFile, Map<Int, String>>) {
        // One that ended before anything listened may still be waited for, and would take this one.
        leave()
        start(name, false) {
            while (isAlive()) {
                val now = kind.connect(links, DebugCommands.PORT, isOwn)
                if (now != null) {
                    coroutineScope {
                        val work = launch { debug(now, lines) }
                        while (work.isActive && isAlive()) delay(RETRY_MILLIS)
                        // It hears of the end by itself; gdb would go on looking for a program that did not compile.
                        repeat(END_TRIES) { if (work.isActive) delay(RETRY_MILLIS) }
                        work.cancel()
                    }
                    state = DebugState.Connecting
                }
                delay(RETRY_MILLIS)
            }
        }
    }

    /**
     * Debugs a program that runs already and lets a debugger in at [port], with [lines] as in
     * [attach]. [onTold] hears whether there is one; [onLeft] comes once it has ended or was let go of.
     */
    fun attachTo(name: String, port: Int, lines: suspend () -> Map<DebugFile, Map<Int, String>>, onTold: (isThere: Boolean) -> Unit, onLeft: () -> Unit = {}) {
        leave()
        var isTold = false
        start(name, true) {
            try {
                links.connect(port)?.let { link ->
                    debug(JvmDebugger(link), lines) {
                        isTold = true
                        onTold(true)
                    }
                }
            } finally {
                if (!isTold) onTold(false)
                onLeft()
            }
        }
    }

    // Until the program ends. [onReady] comes when it answers as a JVM does.
    private suspend fun debug(now: Debugger, lines: suspend () -> Map<DebugFile, Map<Int, String>>, onReady: () -> Unit = {}) {
        debugger = now
        var isReady = false
        if (now is JvmDebugger) now.importsOf = { importsOf(it) }
        now.onChange = {
            if (!isReady && now.state == DebugState.Running) {
                isReady = true
                onReady()
            }
            changed(now)
        }
        try {
            now.stopAtExceptions(stopsAtExceptions)
            now.run(linesFor(now, lines()))
        } catch (cancelled: CancellationException) {
            now.leave()
            throw cancelled
        } catch (failure: Exception) {
            // Whoever listens there speaks something else, or went away in the middle of it.
            now.leave()
        } finally {
            if (debugger === now) {
                debugger = null
                gone()
            }
        }
    }

    private fun start(name: String, isAttached: Boolean, work: suspend () -> Unit) {
        this.name = name
        this.isAttached = isAttached
        // Of the program before, which was let go of just now.
        gone()
        state = DebugState.Connecting
        bound = emptyMap()
        onBound()
        val mine = ++starts
        job = launch {
            try {
                work()
            } finally {
                // One that was let go of for the next one ends only after that has begun.
                if (mine == starts) {
                    debugger = null
                    gone()
                    state = null
                    bound = null
                    onBound()
                }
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
    fun stopAt(lines: Map<DebugFile, Map<Int, String>>) {
        val now = debugger ?: return
        launch { now.stopAt(linesFor(now, lines)) }
    }

    private fun linesFor(now: Debugger, lines: Map<DebugFile, Map<Int, String>>): Map<DebugFile, Set<Int>> {
        now.conditions = lines.mapValues { (_, conditions) -> conditions.filterValues { it.isNotEmpty() } }
        return lines.mapValues { it.value.keys }
    }

    /** Has the program stop where an exception is thrown in its code though something catches it, as a test's runner does, or no more. */
    fun toggleExceptions() {
        stopsAtExceptions = !stopsAtExceptions
        val all = stopsAtExceptions
        go { it.stopAtExceptions(all) }
    }

    /** Lets the program go on. */
    fun resume() = go { it.resume() }

    /** Lets the program go on once it knows that it stops at [lines] of each file from now on. */
    fun resume(lines: Map<DebugFile, Map<Int, String>>) = go {
        it.stopAt(linesFor(it, lines))
        it.resume()
    }

    /** Goes on by one line. */
    fun step(how: DebugStep) = go { it.step(how) }

    /** Holds the program where it is. */
    fun pause() = go { it.pause() }

    private fun go(command: suspend (Debugger) -> Unit) {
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
        note = null
        remember()
        nodes = emptyList()
        // What is kept waits for the next stop, without a value that would be an old one.
        asked = asked.filter { it.isKept }.map { Asked(it.text, true, null, null) }
        isAsking = false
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
        add(asked.mapNotNull { it.node })
        before = now
        beforeIn = shown.inClass + "." + shown.function
    }

    private fun changed(now: Debugger) {
        if (debugger !== now) return
        // It did not get there, and is about to try again.
        if (state == DebugState.Connecting && now.state == DebugState.Ended) return
        // A program that ran already has its lines before it counts as running.
        val isThere = state == DebugState.Connecting && now.state != DebugState.Connecting
        if (isThere) state = DebugState.Running
        if (isThere || bound != now.bound) {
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
        note = now.note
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
            var again = asked.filter { it.isKept }
            asked = again
            for (each in again) {
                val result = ask(now, call, each.text, true)
                if (frame !== call) return@launch
                again = asked.map { if (it.isKept && it.text == each.text) result else it }
                asked = again
            }
        }
    }

    private suspend fun ask(now: Debugger, call: DebugFrame, text: String, isKept: Boolean): Asked = try {
        val node = Node(ASKED + text, 0, now.evaluate(text, call))
        unfoldAgain(now, node)
        Asked(text, isKept, node, null)
    } catch (problem: ExpressionProblem) {
        Asked(text, isKept, null, problem.message)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Asked(text, isKept, null, "The program did not answer")
    }

    /** Works out [text] where the program is held; its value shows over the variables. An assignment changes the program. */
    fun evaluate(text: String) {
        val now = debugger ?: return
        val call = frame ?: return
        val wanted = text.trim()
        if (wanted.isEmpty() || isAsking) return
        lastQuestion = wanted
        isAsking = true
        launch {
            val result = try {
                ask(now, call, wanted, asked.any { it.isKept && it.text == wanted })
            } finally {
                isAsking = false
            }
            if (frame !== call) return@launch
            asked = if (asked.any { it.text == wanted }) asked.map { if (it.text == wanted) result else it } else listOf(result) + asked
            if (result.problem != null) return@launch
            if (question.trim() == wanted) question = ""
            // It may have changed what shows. The next question need not wait for that.
            val values = now.variables(call)
            if (frame !== call || values.isEmpty()) return@launch
            nodes = values.map { Node(it.name, 0, it) }
            variables = values
            onShow(call, values)
            for (node in nodes) unfoldAgain(now, node)
        }
    }

    /** Puts [text] into the field that asks for an expression, and the caret there. */
    fun evaluateNext(text: String) {
        if (text.isNotBlank()) question = text.trim()
        field.focus()
    }

    // Kept: asked again at each stop. What changes something would do so again and again.
    private fun keep(what: Asked) {
        asked = asked.map { if (it === what) Asked(it.text, !it.isKept, it.node, it.problem) else it }
    }

    private fun canKeep(text: String): Boolean = debugger?.isChange(text) == false

    private suspend fun unfoldAgain(now: Debugger, node: Node) {
        if (node.path !in open || !node.value.hasInside) return
        read(now, node)
        for (child in node.inside.orEmpty()) unfoldAgain(now, child)
    }

    private suspend fun read(now: Debugger, node: Node) {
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

    /** What the variable or the field of `this` called [path] is where the program is held, or `a.b` of one; `null` where it has none. */
    suspend fun valueOf(path: String): String? {
        val now = debugger ?: return null
        val name = path.substringBefore('.').substringBefore('?')
        if (name != path) {
            val call = frame?.takeIf { isHeld } ?: return null
            // What begins with something else is a package or a class.
            if (name != "this" && valueOf(name) == null) return null
            return ask(now, call, path, false).node?.value?.text
        }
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
                command(this, if (isAttached && now != null) "Let the program go" else "Stop", StopRun, STOP, now != null) { if (isAttached) leave() else onStop() }
                div { w(1.px); h(14.px); mx(6.px); shrink0(); bg(palette.border) }
                command(this, "Step over", StepOver, OVER_ICON, held) { step(DebugStep.Over) }
                command(this, "Step into", StepInto, INTO_ICON, held) { step(DebugStep.Into) }
                command(this, "Step out", StepOut, OUT_ICON, held) { step(DebugStep.Out) }
                div { w(1.px); h(14.px); mx(6.px); shrink0(); bg(palette.border) }
                command(this, if (stopsAtExceptions) "Stop only at exceptions that nothing catches" else "Stop at every exception", null, EXCEPTION_ICON, true, stopsAtExceptions) { toggleExceptions() }
                div { w(1.px); h(14.px); mx(6.px); shrink0(); bg(palette.border) }
                threadChoice(this)
                if (thread == null) text(
                    when (now) {
                        null -> "No program is debugged"
                        DebugState.Connecting -> if (isAttached) "Looking for $name…" else "Waiting for $name to start…"
                        else -> "$name runs"
                    },
                ) { textColor(palette.textMuted); maxLines(1); ellipsis(); minW(0.px) }
                note?.let { said -> div { id("debugNote"); minW(0.px); ml(6.px); tooltip(said); text(said) { textColor(palette.danger); maxLines(1); ellipsis() } } }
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
                    text(listOfNotNull(where, call.inClass.ifEmpty { null }).joinToString(", ")) { maxLines(1); textColor(palette.textMuted) }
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
        val questions = HashMap<String, Asked>()
        for (each in asked) {
            val path = ASKED + each.text
            questions[path] = each
            if (each.node != null) add(listOf(each.node)) else rows += TreeRow(path, "", 0)
        }
        add(nodes)
        val compare = frame?.let { it.inClass + "." + it.function } == beforeIn
        box.apply {
            col(); flex1(); minW(0.px); minH(0.px)
            div {
                row(); itemsCenter(); gap(8.px); h(30.px); px(10.px); shrink0(); borderB(1.px); borderColor(palette.border)
                textInput(question, { question = it }) {
                    id("debugQuestion"); trackFocus(field); flex1(); minW(0.px); fontFamily("monospace"); label("Expression")
                    placeholder("Evaluate, or change with =")
                    onSubmit { evaluate(question) }
                    onKeyDown { event ->
                        // What was asked last, to change something about it.
                        if (event.key == Keys.Up && question.isEmpty() && lastQuestion.isNotEmpty()) question = lastQuestion else event.propagate()
                    }
                }
                if (isAsking) text("…") { textColor(palette.textMuted); shrink0() }
            }
            tree(
                rows, selected,
                onSelect = { selected = it.key },
                onToggle = { row -> byPath[row.key]?.let { toggle(it) } },
                rowHeight = 22.px,
                style = { id("debugVariables"); flex1(); label("Variables") },
            ) { row ->
                fontFamily("monospace")
                val question = questions[row.key]
                if (question != null) return@tree askedRow(this, question, compare, colors)
                val value = byPath.getValue(row.key as String).value
                if (value.name == "…") {
                    text(value.text) { textColor(palette.textMuted) }
                    return@tree
                }
                text(value.name) { color(colors.property); maxLines(1); shrink0() }
                text("=") { textColor(palette.textMuted); shrink0() }
                val other = compare && before[row.key as String]?.let { it != value.text } == true
                text(value.text) { maxLines(1); ellipsis(); if (other) { color(colors.changedName); medium() } }
                if (value.type.isNotEmpty() && !value.text.startsWith(value.type)) text(value.type) { textColor(palette.textMuted); maxLines(1); shrink0(); textSize(11.px) }
            }
        }
    }

    private fun askedRow(row: Div, question: Asked, compare: Boolean, colors: CodeColors) {
        val palette = theme.palette
        val value = question.node?.value
        row.apply {
            // A short one stays whole beside a long value.
            text(question.text) { medium(); maxLines(1); ellipsis(); if (question.text.length <= WHOLE_QUESTION) shrink0(); if (value == null && question.problem == null) textColor(palette.textMuted) }
            if (value != null) {
                text("=") { textColor(palette.textMuted); shrink0() }
                val other = compare && before[question.node.path]?.let { it != value.text } == true
                text(value.text) { maxLines(1); ellipsis(); if (other) color(colors.changedName) }
            }
            question.problem?.let { said -> div { minW(0.px); tooltip(said); text(said) { textColor(palette.danger); maxLines(1); ellipsis() } } }
            spacer()
            if (question.isKept || canKeep(question.text)) small(this, if (question.isKept) "Ask no more at each stop" else "Ask again at each stop", KEEP_ICON, question.isKept) { keep(question) }
            small(this, "Remove ${question.text}", Icons.Close, false) { asked = asked - question }
        }
    }

    private fun small(row: Div, name: String, path: String, isOn: Boolean, press: () -> Unit) {
        val palette = theme.palette
        row.iconButton(path, name, selected = isOn) {
            id(name); size(20.px); p(3.px); if (!isOn) textColor(palette.textMuted); keepFocus(); focusable(false)
            tooltip(name)
            onClick { press() }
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

    private fun command(box: Div, name: String, action: Action?, path: String, isEnabled: Boolean, isOn: Boolean = false, press: () -> Unit) {
        val palette = theme.palette
        val keys = action?.let { keysOf(it) }.orEmpty()
        box.div {
            id(name)
            w(26.px); h(24.px); center(); shrink0(); rounded(4.px)
            role(Role.Button); label(name)
            if (!isEnabled) {
                opacity(0.35f)
            } else {
                cursorPointer(); keepFocus()
                if (isOn) bg(palette.surfacePressed)
                hover { bg(palette.surfaceHover) }
                active { bg(palette.surfacePressed) }
                tooltip(if (keys.isEmpty()) name else "$name ($keys)")
                onClick { press() }
            }
            icon(path) { size(16.px); stroke(1.75f); color(if (path == STOP && isEnabled) palette.danger else if (isOn) palette.accent else palette.textMuted) }
        }
    }

    private companion object {
        const val RETRY_MILLIS = 150L

        // So often is a debugger given time to end after its program.
        const val END_TRIES = 14

        // So many calls of libraries in a row are shown as one.
        const val FOLDED_CALLS = 3

        // Longer than most steps take, and too short to look at old variables.
        const val STEP_MILLIS = 250L

        // So many characters of a question are always there.
        const val WHOLE_QUESTION = 24

        // Before the path of what was asked, so that a variable of that name stays another row.
        const val ASKED = "=\n"

        // A lightning, and a pin.
        const val EXCEPTION_ICON = "M13 3L5 14h6l-1 7l8-11h-6z"
        const val KEEP_ICON = "M12 16v5M8 4h8M9 4v6l-3 4v2h12v-2l-3-4V4"

        const val RESUME_ICON = "M5 5v14M9 5v14l11-7z"
        const val PAUSE_ICON = "M9 6v12M15 6v12"
        const val STOP = "M7 7h10v10H7z"
        const val OVER_ICON = "M4 13a8 7 0 0 1 15-3M20 5v6h-6M12 17a1.5 1.5 0 1 0 0 3a1.5 1.5 0 1 0 0-3"
        const val INTO_ICON = "M12 3v10M7.5 9l4.5 4.5L16.5 9M12 17a1.5 1.5 0 1 0 0 3a1.5 1.5 0 1 0 0-3"
        const val OUT_ICON = "M12 14V4M7.5 8.5L12 4l4.5 4.5M12 17a1.5 1.5 0 1 0 0 3a1.5 1.5 0 1 0 0-3"
    }
}

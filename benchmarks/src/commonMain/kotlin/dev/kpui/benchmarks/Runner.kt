@file:OptIn(InternalKpuiApi::class)

package dev.kpui.benchmarks

import dev.kpui.FrameStats
import dev.kpui.Keys
import dev.kpui.MotionPreference
import dev.kpui.SystemAppearance
import dev.kpui.InternalKpuiApi
import dev.kpui.View
import dev.kpui.Window
import dev.kpui.Kpui
import dev.kpui.VirtualClock
import dev.kpui.editor.model.FsEntry
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.sortedForListing
import dev.kpui.editor.model.lsp.Diagnostic
import dev.kpui.editor.model.lsp.LspPosition
import dev.kpui.editor.model.lsp.LspRange
import dev.kpui.editor.model.lsp.SemanticTokens
import dev.kpui.editor.model.lsp.Severity
import dev.kpui.editor.ui.IdeView
import dev.kpui.editor.ui.NextTab
import dev.kpui.editor.ui.SampleCode
import dev.kpui.editor.ui.EditorView as CodeEditor

/**
 * What the harness needs from a platform. The desktop implementation wraps `HeadlessWindow`;
 * the native one (M9) draws with `kpui-native`, without touching the scenarios.
 */
interface BenchmarkHost {
    /** Opens an off-screen window of the given size in logical pixels that shows [root]. */
    fun open(width: Int, height: Int, root: () -> View): BenchmarkWindow

    /** A monotonic clock. */
    fun nanoTime(): Long

    /** Bytes the calling thread has allocated so far, or `-1` where the platform cannot tell. */
    fun allocatedBytes(): Long

    /**
     * Collects garbage now, as far as the runtime allows it. Called between samples that each
     * build a whole window, so that one does not pay for cleaning up after the previous one.
     */
    fun collectGarbage()

    /**
     * Collections of the garbage collector that ended so far, and how long they stopped the
     * program in all, in nanoseconds; `null` where the platform cannot tell. Read around each
     * frame, outside the time and allocation measured, as reading may allocate.
     */
    fun collections(): Collections? = null
}

/** Running totals of a garbage collector, as [BenchmarkHost.collections] reports them. */
class Collections(val count: Long, val pauseNanos: Long)

/** An off-screen window as the harness drives it. */
interface BenchmarkWindow {
    val window: Window

    /** Whether something asked for a frame since the last one was drawn. */
    val frameRequested: Boolean

    /** Draws one frame and replays its scene with the platform renderer. */
    fun renderFrame()

    /**
     * How long the last frame waited for the GPU to finish drawing it, in nanoseconds; 0 for a
     * renderer that draws on the CPU. A window would present instead of waiting.
     */
    val waitNanos: Long get() = 0L

    fun dispose()
}

/**
 * How much work the scenarios do. The defaults are what `./gradlew :benchmarks:run` uses and
 * what the roadmap describes; tests pass small numbers to stay fast.
 */
class BenchmarkConfig(
    val listRows: Int = 10_000,
    /** Posts in the feed of the `feed` scenario, which have heights of their own. */
    val feedRows: Int = 100_000,
    val editorLines: Int = 5_000,
    val editorVisibleLines: Int = 200,
    val editorColumns: Int = 120,
    /** Lines of the file the real editor opens in `editorScroll` (roadmap E0). */
    val editorFileLines: Int = 100_000,
    /** The project of the `ideSwitch` scenario: folders, files in each, lines of an open file. */
    val ideFolders: Int = 40,
    val ideFilesPerFolder: Int = 50,
    val ideFileLines: Int = 2_000,
    /** Fresh windows opened and thrown away before first frames are measured. */
    val firstFrameWarmup: Int = 2,
    val firstFrameSamples: Int = 7,
    /** Frames drawn before measuring, to let the runtime compile the hot paths. */
    val warmupFrames: Int = 30,
    val measuredFrames: Int = 60,
    /** How often the idle scenario gives the window the chance to draw. */
    val idleTicks: Int = 1_000,
)

/**
 * One measured frame. Times are nanoseconds; [allocatedBytes] is `-1` when unknown.
 * [replayNanos] is the work of the renderer on the calling thread, [waitNanos] the time it then
 * waited for the GPU.
 */
class FrameSample(
    val frameNanos: Long,
    val renderNanos: Long,
    val layoutNanos: Long,
    val paintNanos: Long,
    val replayNanos: Long,
    val waitNanos: Long,
    val allocatedBytes: Long,
    val drawOps: Int,
    val viewsRendered: Int,
    /** Collections that ended during the frame, `-1` when unknown. */
    val collections: Long = -1L,
    /** How long those collections stopped the program, `-1` when unknown. */
    val collectionPauseNanos: Long = -1L,
    /**
     * How long handling the input that caused the frame took (dispatching a scroll event, or the
     * state assignment a handler would make), `-1` for a frame no input caused.
     * Input-to-pixel latency is this plus [frameNanos].
     */
    val inputNanos: Long = -1L,
)

/** The frames of one measurement within a scenario, e.g. `bigList` / `steady`. */
class Measurement(val name: String, val description: String, val samples: List<FrameSample>)

class ScenarioResult(val name: String, val measurements: List<Measurement>)

/** Runs the scenarios of milestone M0 in `docs/ROADMAP.md` on a [BenchmarkHost]. */
class BenchmarkRunner(private val host: BenchmarkHost, private val config: BenchmarkConfig = BenchmarkConfig()) {
    /** Names of all scenarios. */
    val scenarios: List<String> = listOf("bigList", "smallChange", "textHeavy", "editorScroll", "editorType", "editorTypePhone", "editorProblems", "editorSemantic", "ideSwitch", "feed", "scene3d", "idle")

    /** Runs one scenario from [scenarios] and returns its measurements. */
    fun run(scenario: String): ScenarioResult = when (scenario) {
        "bigList" -> bigList()
        "smallChange" -> smallChange()
        "textHeavy" -> textHeavy()
        "editorScroll" -> editorScroll()
        "editorType" -> editorType()
        "editorTypePhone" -> editorTypePhone()
        "editorProblems" -> editorProblems()
        "editorSemantic" -> editorSemantic()
        "ideSwitch" -> ideSwitch()
        "feed" -> feed()
        "scene3d" -> scene3d()
        "idle" -> idle()
        else -> throw IllegalArgumentException("Unknown scenario '$scenario'; choose from $scenarios")
    }

    /** Name of the view a scenario draws. Several scenarios share one. */
    fun viewOf(scenario: String): String = when (scenario) {
        "bigList", "smallChange", "idle" -> "list"
        "textHeavy" -> "editor"
        "editorScroll", "editorType", "editorProblems", "editorSemantic" -> "codeEditor"
        "editorTypePhone" -> "phoneEditor"
        "ideSwitch" -> "ide"
        "feed" -> "feed"
        "scene3d" -> "scene3d"
        else -> throw IllegalArgumentException("Unknown scenario '$scenario'; choose from $scenarios")
    }

    /**
     * Opens the window a scenario draws into, without drawing anything yet. Public so that a
     * host can also take a picture of what a scenario looks like.
     */
    fun open(scenario: String): BenchmarkWindow = when (viewOf(scenario)) {
        "list" -> openList(BigListView(config.listRows))
        "feed" -> instrument(host.open(LIST_WIDTH, LIST_HEIGHT) { FeedView(config.feedRows) })
        "codeEditor" -> openCodeEditor().let { (target, editor) -> editor.show(EDITOR_FILE, editorFile); target }
        "phoneEditor" -> openPhoneEditor().first
        "ide" -> openIde().target
        "scene3d" -> openScene3d(Scene3DView())
        else -> instrument(
            host.open(EDITOR_WIDTH, config.editorVisibleLines * LINE_HEIGHT) {
                EditorView(config.editorLines, config.editorColumns)
            },
        )
    }

    /** The editor's file, made once: building a 100 000-line string is not what is measured. */
    private val editorFile: String by lazy { SampleCode.lines(config.editorFileLines) }

    /**
     * The editor's coroutines (the imports it adds a moment after typing) run on a clock of the
     * scenario's own that nothing moves: the native hosts have no UI dispatcher, and what is
     * measured is the typing, the same on every platform.
     */
    private fun editorClock() {
        Kpui.uiDispatcher = VirtualClock()
    }

    private fun openCodeEditor(): Pair<BenchmarkWindow, CodeEditor> {
        editorClock()
        val editor = CodeEditor()
        return instrument(host.open(CODE_WIDTH, CODE_HEIGHT) { editor }) to editor
    }

    // The same editor at a phone's size, focused by a finger, so that the extra keys show, and
    // with the caret in the middle of the file.
    private fun openPhoneEditor(): Pair<BenchmarkWindow, CodeEditor> {
        editorClock()
        val editor = CodeEditor()
        val target = instrument(host.open(PHONE_WIDTH, PHONE_HEIGHT) { editor })
        editor.show(EDITOR_FILE, editorFile)
        settle(target)
        val window = target.window
        window.touchDown(0, PHONE_WIDTH / 2f, PHONE_HEIGHT / 3f, 0L)
        window.touchUp(0, PHONE_WIDTH / 2f, PHONE_HEIGHT / 3f, 50L)
        settle(target)
        val document = editor.code.document
        document.setCaret(document.rope.lineStart(document.rope.lineCount / 2))
        editor.code.refresh(reveal = true)
        window.keyDown(Keys.End)
        settle(target)
        check(editor.code.wantsExtraKeys) { "A finger's touch should have brought the extra keys" }
        return target to editor
    }

    private fun openScene3d(view: Scene3DView): BenchmarkWindow =
        instrument(host.open(LIST_WIDTH, LIST_HEIGHT) { view })

    private fun openList(view: BigListView): BenchmarkWindow =
        instrument(host.open(LIST_WIDTH, LIST_HEIGHT) { view })

    // -----------------------------------------------------------------------------------------
    // Scenarios
    // -----------------------------------------------------------------------------------------

    // Each list scenario measures the plain list, then the same rows virtualised (names ending
    // in "Lazy"), which is how Compose's twin of the list would be written (benchmarks/compose).
    private fun bigList(): ScenarioResult = ScenarioResult(
        "bigList",
        firstAndSteady(virtualised = false, suffix = "", what = "a window with") +
            firstAndSteady(virtualised = true, suffix = "Lazy", what = "a window with a uniformList of"),
    )

    private fun firstAndSteady(virtualised: Boolean, suffix: String, what: String): List<Measurement> {
        // A first frame has nothing cached: every text is shaped and every view rendered. Each
        // sample needs a window of its own, and so does each warm-up round.
        repeat(config.firstFrameWarmup) { firstFrame(virtualised) }
        val first = List(config.firstFrameSamples) { firstFrame(virtualised) }

        val target = openList(BigListView(config.listRows, virtualised))
        val window = target.window
        settle(target)
        // With the pointer resting on the list, each scrolled frame also moves the hover style
        // from one row to the next, as it does for a user turning the wheel.
        window.mouseMove(POINTER_X, POINTER_Y)
        settle(target)
        val steady = measure(target, scrolling(window, POINTER_X, POINTER_Y, ROW_HEIGHT.toFloat()))
        target.dispose()
        return listOf(
            Measurement("firstFrame$suffix", "first frame of $what ${config.listRows} rows", first),
            Measurement("steady$suffix", "scrolling by one row per frame under a resting pointer", steady),
        )
    }

    private fun firstFrame(virtualised: Boolean): FrameSample {
        host.collectGarbage()
        val target = openList(BigListView(config.listRows, virtualised))
        val sample = measureFrame(target)
        target.dispose()
        return sample
    }

    private fun smallChange(): ScenarioResult = ScenarioResult(
        "smallChange",
        listOf(
            Measurement("frame", "one state assignment in one row view, then one frame", changingOneRow(virtualised = false)),
            Measurement("frameLazy", "the same in a uniformList", changingOneRow(virtualised = true)),
        ),
    )

    private fun changingOneRow(virtualised: Boolean): List<FrameSample> {
        val list = BigListView(config.listRows, virtualised)
        val rows = list.rows
        val target = openList(list)
        settle(target)
        // Stay within the rows that are on screen, so the change is one a user would see.
        val visible = minOf(rows.size, (LIST_HEIGHT - LIST_HEADER_HEIGHT) / ROW_HEIGHT)
        var turn = 0
        val samples = measure(target) { rows[turn++ % visible].revision++ }
        target.dispose()
        return samples
    }

    private fun textHeavy(): ScenarioResult {
        val target = open("textHeavy")
        val window = target.window
        settle(target)
        val x = EDITOR_WIDTH / 2f
        val y = config.editorVisibleLines * LINE_HEIGHT / 2f
        val samples = measure(target, scrolling(window, x, y, LINE_HEIGHT.toFloat()))
        target.dispose()
        return ScenarioResult(
            "textHeavy",
            listOf(
                Measurement(
                    "scroll",
                    "${config.editorVisibleLines} lines of ${config.editorColumns} columns, scrolling by one line per frame",
                    samples,
                ),
            ),
        )
    }

    // The editor of track E (roadmap E0) on a file of editorFileLines lines: what opening it
    // costs, then scrolling by a line per frame and jumping by a page per frame, which builds
    // and tokenizes a screenful of lines never seen before in every frame.
    private fun editorScroll(): ScenarioResult {
        repeat(config.firstFrameWarmup) { openEditorFile() }
        val open = List(config.firstFrameSamples) { openEditorFile() }
        val (target, editor) = openCodeEditor()
        editor.show(EDITOR_FILE, editorFile)
        val window = target.window
        settle(target)
        val x = CODE_WIDTH / 2f
        val y = CODE_HEIGHT / 2f
        val line = editor.code.lineHeight
        val scroll = measure(target, scrolling(window, x, y, line))
        val jump = measure(target, scrolling(window, x, y, CODE_HEIGHT.toFloat()))
        target.dispose()
        return ScenarioResult(
            "editorScroll",
            listOf(
                Measurement("open", "showing a file of ${config.editorFileLines} lines in a new window (input: building its rope)", open),
                Measurement("scroll", "scrolling it by one line per frame", scroll),
                Measurement("jump", "jumping by a page per frame, to lines not tokenized before", jump),
            ),
        )
    }

    // The editor of track E (roadmap E1) editing the middle of the same file: typing a character
    // per frame, a line break now and then, and moving the caret a line per frame. Each is a
    // command of the document, an edit of the rope and the highlighter forgetting what follows,
    // and the code view rendering the lines in view again.
    private fun editorType(): ScenarioResult {
        val (target, editor) = openCodeEditor()
        editor.show(EDITOR_FILE, editorFile)
        val window = target.window
        settle(target)
        // A click gives the code focus; then the caret goes to the middle of the file.
        window.mouseDown(CODE_WIDTH / 2f, CODE_HEIGHT / 2f)
        window.mouseUp(CODE_WIDTH / 2f, CODE_HEIGHT / 2f)
        settle(target)
        val document = editor.code.document
        document.setCaret(document.rope.lineStart(document.rope.lineCount / 2))
        window.keyDown(Keys.End)
        settle(target)
        var typed = 0
        val type = measure(target) {
            if (++typed % TYPE_LINE == 0) window.keyDown(Keys.Enter) else window.textInput("a")
        }
        var down = 0
        val move = measure(target) { window.keyDown(if (down++ % 40 < 20) Keys.Down else Keys.Up) }
        target.dispose()
        return ScenarioResult(
            "editorType",
            listOf(
                Measurement("type", "typing a character per frame in the middle of a file of ${config.editorFileLines} lines, a line break every $TYPE_LINE", type),
                Measurement("caret", "moving the caret a line per frame there", move),
            ),
        )
    }

    // The editor on a phone (roadmap EM1): typing in the middle of the same file as a soft
    // keyboard types, composing each word a letter per frame and committing it with a space,
    // and deleting with the keyboard's backspace (deleteSurroundingText). After each call the
    // input connection reads the text around the caret and where the caret is, as Android's
    // does to tell the keyboard; that is part of the input's time.
    private fun editorTypePhone(): ScenarioResult {
        val (target, editor) = openPhoneEditor()
        val window = target.window
        var word = ""
        var ime = 0
        val type = measure(target) {
            if (word.length < PHONE_WORD) {
                word += ('a' + word.length)
                window.setComposition(word)
            } else {
                window.commitComposition("$word ")
                word = ""
            }
            ime += window.imeText?.text?.length ?: 0
            window.imeCursorRect
        }
        if (word.isNotEmpty()) window.commitComposition(word)
        val delete = measure(target) {
            window.deleteSurroundingText(1, 0)
            ime += window.imeText?.text?.length ?: 0
            window.imeCursorRect
        }
        check(ime > 0) { "The code should tell the input method what it holds" }
        check(editor.code.wantsExtraKeys) { "The extra keys should still show" }
        target.dispose()
        return ScenarioResult(
            "editorTypePhone",
            listOf(
                Measurement("type", "a soft keyboard composing a letter per frame in the middle of a file of ${config.editorFileLines} lines, ${PHONE_WIDTH} × $PHONE_HEIGHT, a word committed every ${PHONE_WORD + 1} frames", type),
                Measurement("delete", "its backspace deleting a character per frame there", delete),
            ),
        )
    }

    // The editor of track E (roadmap E3) with a language server's problems marked: one every
    // PROBLEM_EVERY lines of the same file, errors and warnings in turn. Scrolling draws their
    // wavy lines; typing changes the text, so the problems are placed on lines again.
    private fun editorProblems(): ScenarioResult {
        val (target, editor) = openCodeEditor()
        editor.show(EDITOR_FILE, editorFile)
        val lines = editor.code.document.rope.lineCount
        editor.code.diagnostics = (0 until lines step PROBLEM_EVERY).map { line ->
            Diagnostic(
                LspRange(LspPosition(line, 4), LspPosition(line, 12)),
                if (line / PROBLEM_EVERY % 2 == 0) Severity.Error else Severity.Warning,
                "Problem on line ${line + 1}",
            )
        }
        val window = target.window
        settle(target)
        val x = CODE_WIDTH / 2f
        val y = CODE_HEIGHT / 2f
        val scroll = measure(target, scrolling(window, x, y, editor.code.lineHeight))
        window.mouseDown(x, y)
        window.mouseUp(x, y)
        settle(target)
        var typed = 0
        val type = measure(target) {
            if (++typed % TYPE_LINE == 0) window.keyDown(Keys.Enter) else window.textInput("a")
        }
        val count = editor.code.diagnostics.size
        target.dispose()
        return ScenarioResult(
            "editorProblems",
            listOf(
                Measurement("scroll", "scrolling a file of ${config.editorFileLines} lines with $count problems marked, a line per frame", scroll),
                Measurement("type", "typing a character per frame there, which places the problems again", type),
            ),
        )
    }

    // The editor of track E (roadmap E3, part 2) with a language server's colouring laid over
    // the tokenizer's: two tokens on every line of the same file, a property and a parameter.
    // Scrolling lays them over each line in view; typing moves them along with every edit, as
    // LspDocument does until the server answers again.
    private fun editorSemantic(): ScenarioResult {
        val (target, editor) = openCodeEditor()
        editor.show(EDITOR_FILE, editorFile)
        val code = editor.code
        val lines = code.document.rope.lineCount
        val data = ArrayList<Int>(lines * 10)
        for (line in 0 until lines) {
            // Line and start relative to the token before; length, type (1 property, 2 parameter), modifiers.
            data += listOf(if (line == 0) 0 else 1, 4, 6, 1, 0)
            data += listOf(0, 10, 4, 2, 0)
        }
        code.semanticTokens = SemanticTokens.decode(data, listOf("class", "property", "parameter"))
        code.document.onEdit = { before, edits -> if (edits != null) code.semanticTokens = code.semanticTokens.shifted(before, edits) }
        val window = target.window
        settle(target)
        val x = CODE_WIDTH / 2f
        val y = CODE_HEIGHT / 2f
        val scroll = measure(target, scrolling(window, x, y, code.lineHeight))
        window.mouseDown(x, y)
        window.mouseUp(x, y)
        settle(target)
        var typed = 0
        val type = measure(target) {
            if (++typed % TYPE_LINE == 0) window.keyDown(Keys.Enter) else window.textInput("a")
        }
        val count = code.semanticTokens.count
        target.dispose()
        return ScenarioResult(
            "editorSemantic",
            listOf(
                Measurement("scroll", "scrolling a file of ${config.editorFileLines} lines with $count tokens of a server's colouring, a line per frame", scroll),
                Measurement("type", "typing a character per frame there, which moves the colouring along", type),
            ),
        )
    }

    // The IDE shell of track E (roadmap E2) on a project of ideFolders × ideFilesPerFolder files,
    // eight of them open: going to the next tab per frame, which puts another editor in front,
    // and typing into go-to-file, which matches every path of the project per keystroke.
    private fun ideSwitch(): ScenarioResult {
        // Every frame here is drawn at one time, at which a popup on its way in would never
        // arrive. Go-to-file is measured as it rests, so it shows at once.
        val motion = SystemAppearance.motion
        SystemAppearance.motion = MotionPreference.None
        try {
            return ideSwitchAtRest()
        } finally {
            SystemAppearance.motion = motion
        }
    }

    private fun ideSwitchAtRest(): ScenarioResult {
        val (target, ide, clock) = openIde()
        val window = target.window
        var tabs = 0
        val switch = measure(target) {
            window.dispatch(NextTab)
            tabs++
        }
        ide.openGoToFile()
        clock.runCurrent()
        settle(target)
        val queries = listOf("f", "fi", "fil", "file", "file1", "file12", "f/f", "Fo1F")
        var typed = 0
        val search = measure(target) { ide.searchFile(queries[typed++ % queries.size]) }
        target.dispose()
        check(tabs > 0 && ide.index.files.size == config.ideFolders * config.ideFilesPerFolder) { "The project was not listed" }
        return ScenarioResult(
            "ideSwitch",
            listOf(
                Measurement("tabs", "bringing the next of 8 open files to the front per frame", switch),
                Measurement("goToFile", "a new query for go-to-file per frame, over ${config.ideFolders * config.ideFilesPerFolder} paths", search),
            ),
        )
    }

    private data class IdeTarget(val target: BenchmarkWindow, val ide: IdeView, val clock: VirtualClock)

    /**
     * The IDE over a project in memory. Its coroutines (listing folders) run on a clock of the
     * scenario's own: the native hosts have no UI dispatcher, and the JVM's would run them
     * on another thread than the frames.
     */
    private fun openIde(): IdeTarget {
        val clock = VirtualClock()
        Kpui.uiDispatcher = clock
        val ide = IdeView(GeneratedProject(config.ideFolders, config.ideFilesPerFolder), PROJECT_ROOT)
        val target = instrument(host.open(CODE_WIDTH, CODE_HEIGHT) { ide })
        target.renderFrame()
        clock.runCurrent()
        for (i in 0 until 8) ide.show("$PROJECT_ROOT/Folder$i/File$i.kt", ideFile)
        settle(target)
        return IdeTarget(target, ide, clock)
    }

    /** The files the IDE shows, of a few thousand lines each. */
    private val ideFile: String by lazy { SampleCode.lines(config.ideFileLines) }

    /** A project of [folders] folders of [files] files each, listed from memory. */
    private class GeneratedProject(private val folders: Int, private val files: Int) : ProjectFs {
        override suspend fun list(path: String): List<FsEntry> =
            if (path == PROJECT_ROOT) {
                List(folders) { FsEntry("Folder$it", "$PROJECT_ROOT/Folder$it", true) }.sortedForListing()
            } else {
                List(files) { FsEntry("File$it.kt", "$path/File$it.kt", false) }.sortedForListing()
            }

        override suspend fun read(path: String): String = ""
        override suspend fun write(path: String, text: String) {}
    }

    private fun openEditorFile(): FrameSample {
        host.collectGarbage()
        val (target, editor) = openCodeEditor()
        val started = host.nanoTime()
        editor.show(EDITOR_FILE, editorFile)
        val sample = measureFrame(target, host.nanoTime() - started)
        target.dispose()
        return sample
    }

    private fun feed(): ScenarioResult {
        val target = open("feed")
        val window = target.window
        settle(target)
        window.mouseMove(POINTER_X, POINTER_Y)
        settle(target)
        val scroll = measure(target, scrolling(window, POINTER_X, POINTER_Y, FEED_STEP.toFloat()))
        // Far enough that every frame shows posts never seen before, which are built and
        // measured then: what a fling or a dragged scrollbar costs.
        val jump = measure(target, scrolling(window, POINTER_X, POINTER_Y, FEED_JUMP.toFloat()))
        target.dispose()
        return ScenarioResult(
            "feed",
            listOf(
                Measurement("scroll", "${config.feedRows} posts of mixed heights, scrolling by $FEED_STEP px per frame under a resting pointer", scroll),
                Measurement("jump", "the same, jumping by $FEED_JUMP px per frame to posts not seen before", jump),
            ),
        )
    }

    // 3D in a canvas (K16): the ring of spheres turning by a degree per frame. The view
    // renders again in every frame, as an app's would whose state moves its scene.
    private fun scene3d(): ScenarioResult {
        val view = Scene3DView()
        val target = openScene3d(view)
        settle(target)
        val samples = measure(target) { view.angle += 1f }
        view.shadows = true
        settle(target)
        val shadowed = measure(target) { view.angle += 1f }
        target.dispose()
        return ScenarioResult(
            "scene3d",
            listOf(
                Measurement("turn", "${Scene3DView.triangles} lit triangles on a floor, turned by a degree per frame", samples),
                Measurement("shadows", "the same, each sphere casting its shadow with a soft rim on the floor", shadowed),
            ),
        )
    }

    private fun idle(): ScenarioResult {
        val target = open("idle")
        settle(target)
        // A host draws only when asked to. Nothing changes here, so nothing may ask.
        val samples = ArrayList<FrameSample>()
        repeat(config.idleTicks) {
            if (target.frameRequested) samples.add(measureFrame(target))
        }
        target.dispose()
        return ScenarioResult(
            "idle",
            listOf(Measurement("ticks", "${config.idleTicks} chances to draw with nothing changing", samples)),
        )
    }

    // -----------------------------------------------------------------------------------------
    // Measuring
    // -----------------------------------------------------------------------------------------

    // Numbers of the frame drawn last, copied out of the window's reused FrameStats.
    private var renderNanos = 0L
    private var layoutNanos = 0L
    private var paintNanos = 0L
    private var drawNanos = 0L
    private var drawOps = 0
    private var viewsRendered = 0

    private val record: (FrameStats) -> Unit = { stats ->
        renderNanos = stats.renderNanos
        layoutNanos = stats.layoutNanos
        paintNanos = stats.paintNanos
        drawNanos = stats.totalNanos
        drawOps = stats.drawOps
        viewsRendered = stats.viewsRendered
    }

    /** Turns frame statistics on from the first frame, so warm-up runs the code that is measured. */
    private fun instrument(target: BenchmarkWindow): BenchmarkWindow {
        target.window.onFrameStats = record
        return target
    }

    /** Draws until the window stops asking for frames, as a host's frame loop would. */
    private fun settle(target: BenchmarkWindow) {
        var frames = 0
        while (target.frameRequested && frames++ < MAX_SETTLE_FRAMES) target.renderFrame()
        check(!target.frameRequested) { "The window still asks for frames after $MAX_SETTLE_FRAMES of them" }
    }

    /** A step that scrolls what is under the point by [amount], turning around at either end. */
    private fun scrolling(window: Window, x: Float, y: Float, amount: Float): () -> Unit {
        var direction = 1f
        return {
            if (!window.scroll(x, y, 0f, direction * amount)) {
                direction = -direction
                window.scroll(x, y, 0f, direction * amount)
            }
        }
    }

    /** Runs [step] and draws the frame it caused, first unmeasured for warm-up, then measured. */
    private fun measure(target: BenchmarkWindow, step: () -> Unit): List<FrameSample> {
        repeat(config.warmupFrames) {
            step()
            target.renderFrame()
        }
        return List(config.measuredFrames) {
            val started = host.nanoTime()
            step()
            val inputNanos = host.nanoTime() - started
            check(target.frameRequested) { "The scenario's step did not make the window ask for a frame" }
            measureFrame(target, inputNanos)
        }
    }

    private fun measureFrame(target: BenchmarkWindow, inputNanos: Long = -1L): FrameSample {
        val collectedBefore = host.collections()
        val allocatedBefore = host.allocatedBytes()
        val started = host.nanoTime()
        target.renderFrame()
        val frameNanos = host.nanoTime() - started
        val allocatedAfter = host.allocatedBytes()
        val collectedAfter = host.collections()
        val waitNanos = target.waitNanos
        return FrameSample(
            frameNanos = frameNanos,
            renderNanos = renderNanos,
            layoutNanos = layoutNanos,
            paintNanos = paintNanos,
            // Whatever the frame took beyond Window.draw is the host replaying the scene, and
            // waiting for the GPU if it draws with one.
            replayNanos = frameNanos - drawNanos - waitNanos,
            waitNanos = waitNanos,
            allocatedBytes = if (allocatedBefore < 0L) -1L else allocatedAfter - allocatedBefore,
            drawOps = drawOps,
            viewsRendered = viewsRendered,
            collections = if (collectedBefore == null || collectedAfter == null) -1L else collectedAfter.count - collectedBefore.count,
            collectionPauseNanos = if (collectedBefore == null || collectedAfter == null) {
                -1L
            } else {
                collectedAfter.pauseNanos - collectedBefore.pauseNanos
            },
            inputNanos = inputNanos,
        )
    }

    private companion object {
        const val LIST_WIDTH = 800
        const val LIST_HEIGHT = 600
        const val EDITOR_WIDTH = 1040
        const val POINTER_X = 400f
        const val POINTER_Y = 300f
        const val MAX_SETTLE_FRAMES = 60
        const val FEED_STEP = 40
        const val FEED_JUMP = 20_000
        const val CODE_WIDTH = 1000
        const val CODE_HEIGHT = 800
        const val EDITOR_FILE = "Large.kt"
        const val TYPE_LINE = 30

        /** A phone's size in logical pixels, that of a Galaxy S24 Ultra in portrait. */
        const val PHONE_WIDTH = 412
        const val PHONE_HEIGHT = 892

        /** How many letters a word of [editorTypePhone] has. */
        const val PHONE_WORD = 5
        const val PROBLEM_EVERY = 50
        const val PROJECT_ROOT = "/project"
    }
}

package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.OutputPlace
import dev.kpui.editor.model.OutputPlaces
import dev.kpui.editor.model.TestResult
import dev.kpui.editor.model.TestState
import dev.kpui.editor.model.TestsSoFar
import kotlin.math.roundToInt

/**
 * How the tests of a run ended, beside what the run printed, as IntelliJ's Run window has it:
 * a tree of classes and tests with the count above, which grows while they run ([soFar]). A
 * failed test that is [chosen] shows why it failed in the place of the output ([failure]);
 * Enter or a double click goes to its code.
 */
class TestPane internal constructor(private val filesFor: suspend (path: String) -> List<String>) : View() {
    /** What became of the tests; `null` while they run. */
    var results: List<TestResult>? by state(null)
        private set

    /** What is known of the tests, also while they run. */
    var soFar: TestsSoFar by state(TestsSoFar())
        private set

    /** The failed or skipped test that is looked at, or `null` while the output is. */
    val chosen: TestResult? get() = (selected as? TestResult)?.takeIf { it.state != TestState.Passed && it.report().isNotEmpty() }

    /** Called to go to the code of a test. */
    var onOpenTest: (TestResult) -> Unit = {}

    /** Called to run the failed tests once more. */
    var onRunFailed: (List<TestResult>) -> Unit = {}

    /** Called with a click on a line of a stack trace: the files it may mean, and the place in them. */
    var onOpenPlace: (files: List<String>, place: OutputPlace) -> Unit = { _, _ -> }

    private var selected: Any by state(ALL)

    // The classes that were opened or closed by hand; the others go by how they ended.
    private var opened: Map<String, Boolean> by state(emptyMap())

    // Whether [selected] is what the user went to, and not only where it started.
    private var picked = false

    // The files that the lines of the chosen failure name, once it is known which are there.
    private var linked: Map<String, List<String>> by state(emptyMap())
    private var linkedFor: TestResult? = null

    /** Shows what is known before the end. What is selected stays so: the output, until a test is chosen. */
    internal fun progress(now: TestsSoFar) {
        soFar = now
        sameIn(now.results)?.let(::choose)
    }

    /**
     * Shows [read], and chooses the first failure if nothing was chosen before. A run that was
     * stopped may have written nothing; then what it said until then stays.
     */
    internal fun finish(read: List<TestResult>) {
        if (read.isNotEmpty()) soFar = TestsSoFar(read, read.size, read.count { it.state == TestState.Failed }, read.count { it.state == TestState.Skipped })
        val found = soFar.results
        results = found
        val same = if (!picked) null else if (selected is TestResult) sameIn(found) else selected
        choose(same ?: found.firstOrNull { it.state == TestState.Failed } ?: ALL)
    }

    // The selected test as [found] has it: more is known of it every time.
    private fun sameIn(found: List<TestResult>): TestResult? {
        val test = selected as? TestResult ?: return null
        return test.takeIf { it in found } ?: found.firstOrNull { it.name == test.name && it.simpleClass == test.simpleClass }
    }

    private fun choose(key: Any) {
        selected = key
        val test = chosen
        if (test == null || test == linkedFor) return
        linkedFor = test
        linked = emptyMap()
        launch {
            val files = HashMap<String, List<String>>()
            for (line in test.report()) for (place in OutputPlaces.find(line)) if (place.path !in files) files[place.path] = filesFor(place.path)
            if (linkedFor == test) linked = files
        }
    }

    override fun render(): Element {
        val palette = theme.palette
        val running = results == null
        val now = soFar
        return div {
            col(); sizeFull(); minW(0.px); minH(0.px); bg(palette.window); textSize(12.px)
            div {
                row(); itemsCenter(); gap(6.px); h(28.px); shrink0(); px(8.px)
                if (running) text(if (now.done == 0) "Running tests…" else "Running…") { textColor(palette.textMuted); shrink0() }
                when {
                    running && now.done == 0 -> {}
                    // The output beside it says why: a build that failed, a name that no test has.
                    now.done == 0 -> text("No test ran") { textColor(palette.textMuted) }
                    else -> {
                        val parts = listOf(now.failed to "failed", now.done - now.failed - now.skipped to "passed", now.skipped to "skipped")
                        text(parts.filter { it.first > 0 }.joinToString(", ") { "${it.first} ${it.second}" }) {
                            medium(); maxLines(1)
                            if (now.failed > 0) textColor(palette.danger)
                        }
                        if (!running) text(time(now.results.sumOf { it.seconds })) { textColor(palette.textMuted); shrink0() }
                    }
                }
                spacer()
                val failed = now.results.filter { it.state == TestState.Failed }
                if (!running && failed.isNotEmpty()) button("Rerun failed", ButtonVariant.Ghost) {
                    id("runFailed"); h(22.px); shrink0(); keepFocus()
                    onClick { onRunFailed(failed) }
                }
            }
            if (now.results.isNotEmpty()) list(this, now.results)
        }
    }

    private fun list(box: Div, found: List<TestResult>) {
        val palette = theme.palette
        val byHand = opened
        val rows = ArrayList<TreeRow>()
        rows += TreeRow(ALL, "", 0)
        val classes = found.groupBy { it.className }
        for ((name, tests) in classes) {
            // Of several classes only those where something is wrong are open.
            val open = byHand[name] ?: (classes.size < 2 || tests.any { it.state == TestState.Failed })
            // While they run, .NET's MSTest and NUnit do not say the class.
            if (name.isNotEmpty()) rows += TreeRow(ClassRow(name, stateOf(tests), tests.sumOf { it.seconds }), "", 0, expandable = true, expanded = open)
            if (open || name.isEmpty()) for (test in tests) rows += TreeRow(test, "", if (name.isEmpty()) 0 else 1)
        }
        box.tree(
            rows, selected,
            onSelect = { picked = true; choose(it.key) },
            onToggle = { row -> (row.key as? ClassRow)?.name?.let { opened = byHand + (it to !row.expanded) } },
            onOpen = { row -> (row.key as? TestResult)?.let(onOpenTest) },
            rowHeight = 24.px,
            style = { flex1(); label("Test results") },
        ) { row ->
            when (val key = row.key) {
                is ClassRow -> {
                    mark(this, key.state)
                    text(key.name.substringAfterLast('.').replace('$', '.')) { medium(); shrink0() }
                    text(time(key.seconds)) { textColor(palette.textMuted); shrink0() }
                    text(key.name.substringBeforeLast('.', "")) { textColor(palette.textMuted); maxLines(1) }
                }
                is TestResult -> {
                    mark(this, key.state)
                    text(key.name) { maxLines(1) }
                    text(time(key.seconds)) { textColor(palette.textMuted); shrink0() }
                }
                else -> text("Output") { medium() }
            }
        }
    }

    private fun mark(row: Div, state: TestState) {
        val palette = theme.palette
        row.div {
            shrink0(); label(state.name)
            icon(PATHS.getValue(state)) {
                size(14.px); stroke(2.5f)
                color(when (state) {
                    TestState.Passed -> CodeColors.forTheme(theme).addedName
                    TestState.Failed -> palette.danger
                    TestState.Skipped -> palette.textMuted
                })
            }
        }
    }

    /** Why the [chosen] test failed: its message, then the calls, of which those in the project's files can be clicked. */
    internal fun failure(box: Div, test: TestResult, fontSize: Float) {
        val palette = theme.palette
        val files = linked
        val lines = test.report()
        // The message is for reading and copying, in one piece; from the first call on it is a list.
        val calls = lines.indexOfFirst { CALL.containsMatchIn(it) }.let { if (it < 0) lines.size else it }
        box.div {
            id("failure"); col(); flex1(); minW(0.px); minH(0.px); overflowYScroll(); px(12.px); py(6.px)
            bg(if (theme.isDark) TerminalPalette.Dark.background else TerminalPalette.Light.background)
            fontFamily("monospace"); textSize(fontSize.px)
            selectableText(lines.subList(0, calls).joinToString("\n")) {
                id("message"); shrink0()
                textColor(if (test.state == TestState.Failed) palette.danger else palette.textMuted)
            }
            for ((index, line) in lines.subList(calls, minOf(lines.size, calls + MOST_CALLS)).withIndex()) {
                val place = OutputPlaces.find(line).firstOrNull { !files[it.path].isNullOrEmpty() }
                div {
                    id("call-$index"); shrink0()
                    text(line)
                    if (place == null) {
                        textColor(palette.textMuted)
                    } else {
                        textColor(palette.accent); cursorPointer(); role(Role.Button)
                        hover { underline() }
                        onClick { onOpenPlace(files.getValue(place.path), place) }
                    }
                }
            }
        }
    }

    // The same class with more of its tests is still the row that is selected.
    private class ClassRow(val name: String, val state: TestState, val seconds: Double) {
        override fun equals(other: Any?): Boolean = other is ClassRow && other.name == name
        override fun hashCode(): Int = name.hashCode()
    }

    private companion object {
        const val ALL = "all"
        const val MOST_CALLS = 200
        val CALL = Regex("""^\s*(?:at |[\w$.]+\.\w+\([\w. ]+:\d+\))""")
        val PATHS = mapOf(
            TestState.Passed to "M5 12.5l4.5 4.5L19 7.5",
            TestState.Failed to "M6 6l12 12M18 6L6 18",
            TestState.Skipped to "M6 12h12",
        )

        fun stateOf(tests: List<TestResult>): TestState = when {
            tests.any { it.state == TestState.Failed } -> TestState.Failed
            tests.all { it.state == TestState.Skipped } -> TestState.Skipped
            else -> TestState.Passed
        }

        fun time(seconds: Double): String = when {
            seconds < 0.0005 -> ""
            seconds < 1 -> "${(seconds * 1000).roundToInt()} ms"
            seconds < 60 -> (seconds * 10).roundToInt().let { "${it / 10}.${it % 10} s" }
            else -> "${seconds.roundToInt() / 60} min ${seconds.roundToInt() % 60} s"
        }
    }
}

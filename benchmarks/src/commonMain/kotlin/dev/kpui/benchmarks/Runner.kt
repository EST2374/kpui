@file:OptIn(InternalKpuiApi::class)

package dev.kpui.benchmarks

import dev.kpui.FrameStats
import dev.kpui.InternalKpuiApi
import dev.kpui.View
import dev.kpui.Window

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
    val scenarios: List<String> = listOf("bigList", "smallChange", "textHeavy", "feed", "idle")

    /** Runs one scenario from [scenarios] and returns its measurements. */
    fun run(scenario: String): ScenarioResult = when (scenario) {
        "bigList" -> bigList()
        "smallChange" -> smallChange()
        "textHeavy" -> textHeavy()
        "feed" -> feed()
        "idle" -> idle()
        else -> throw IllegalArgumentException("Unknown scenario '$scenario'; choose from $scenarios")
    }

    /** Name of the view a scenario draws. Several scenarios share one. */
    fun viewOf(scenario: String): String = when (scenario) {
        "bigList", "smallChange", "idle" -> "list"
        "textHeavy" -> "editor"
        "feed" -> "feed"
        else -> throw IllegalArgumentException("Unknown scenario '$scenario'; choose from $scenarios")
    }

    /**
     * Opens the window a scenario draws into, without drawing anything yet. Public so that a
     * host can also take a picture of what a scenario looks like.
     */
    fun open(scenario: String): BenchmarkWindow = when (viewOf(scenario)) {
        "list" -> openList(BigListView(config.listRows))
        "feed" -> instrument(host.open(LIST_WIDTH, LIST_HEIGHT) { FeedView(config.feedRows) })
        else -> instrument(
            host.open(EDITOR_WIDTH, config.editorVisibleLines * LINE_HEIGHT) {
                EditorView(config.editorLines, config.editorColumns)
            },
        )
    }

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
    }
}

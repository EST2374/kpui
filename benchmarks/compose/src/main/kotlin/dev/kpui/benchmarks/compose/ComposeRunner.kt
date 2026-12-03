package dev.kpui.benchmarks.compose

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import dev.kpui.benchmarks.BenchmarkConfig
import dev.kpui.benchmarks.FrameSample
import dev.kpui.benchmarks.LINE_HEIGHT
import dev.kpui.benchmarks.LIST_HEADER_HEIGHT
import dev.kpui.benchmarks.Measurement
import dev.kpui.benchmarks.ROW_HEIGHT
import dev.kpui.benchmarks.ScenarioResult
import java.lang.management.ManagementFactory
import org.jetbrains.skia.Image

/**
 * Runs the scenarios of `BenchmarkRunner` in :benchmarks with the Compose twins of its views
 * (`Views.kt` here), so the numbers sit in the same table as kpui's.
 *
 * A scene is an [ImageComposeScene]: Compose's own off-screen window, which composes, measures,
 * lays out and draws into a Skia raster surface on the calling thread, as kpui's
 * `HeadlessWindow` does. Compose does not report its phases, so a sample has the whole frame
 * only; render, layout, paint and draw ops are `-1` (`n/a` in the table).
 */
class ComposeRunner(private val config: BenchmarkConfig = BenchmarkConfig()) {
    /** Names of all scenarios, as in kpui's runner. */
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

    /** Name of the view a scenario draws, as `BenchmarkRunner.viewOf` names it. */
    fun viewOf(scenario: String): String = when (scenario) {
        "bigList", "smallChange", "idle" -> "list"
        "textHeavy" -> "editor"
        "feed" -> "feed"
        else -> throw IllegalArgumentException("Unknown scenario '$scenario'; choose from $scenarios")
    }

    /** A scene with the view of [scenario], settled, for a picture of it. Close it after use. */
    fun open(scenario: String): Scene {
        val scene = when (viewOf(scenario)) {
            "list" -> openList(List(config.listRows) { RowModel(it) }, ScrollState(0))
            "feed" -> openFeed(LazyListState())
            else -> openEditor(LazyListState())
        }
        scene.settle()
        return scene
    }

    // -----------------------------------------------------------------------------------------
    // Scenarios
    // -----------------------------------------------------------------------------------------

    // The plain column, then the same rows in a LazyColumn; kpui's runner measures its list
    // both ways too, the second in a uniformList.
    private fun bigList(): ScenarioResult = ScenarioResult(
        "bigList",
        firstAndSteady(lazy = false, suffix = "", what = "a column of") +
            firstAndSteady(lazy = true, suffix = "Lazy", what = "a LazyColumn of"),
    )

    private fun firstAndSteady(lazy: Boolean, suffix: String, what: String): List<Measurement> {
        fun scrollState(): ScrollableState = if (lazy) LazyListState() else ScrollState(0)
        repeat(config.firstFrameWarmup) { firstFrame(scrollState()) }
        val first = List(config.firstFrameSamples) { firstFrame(scrollState()) }

        val scroll = scrollState()
        val scene = openList(List(config.listRows) { RowModel(it) }, scroll)
        scene.settle()
        // The pointer rests on the list, so each scrolled frame moves the hover background along.
        scene.move(POINTER_X, POINTER_Y)
        scene.settle()
        val steady = measure(scene, scrolling(ROW_HEIGHT.toFloat()) { scroll.dispatchRawDelta(it) })
        scene.close()
        return listOf(
            Measurement("firstFrame$suffix", "first frame of a new scene with $what ${config.listRows} rows", first),
            Measurement("steady$suffix", "scrolling $what rows by one row per frame under a resting pointer", steady),
        )
    }

    private fun firstFrame(scroll: ScrollableState): FrameSample {
        System.gc()
        val rows = List(config.listRows) { RowModel(it) }
        // Opening the scene is not part of the frame, as opening kpui's window is not. Compose
        // builds its tree when it gets its content and kpui renders its views in the first
        // frame, so both of those count.
        val scene = Scene(LIST_WIDTH, LIST_HEIGHT)
        val sample = measureFrame(input = -1L) {
            scene.setContent { BigList(rows, scroll) }
            scene.frame()
        }
        scene.close()
        return sample
    }

    private fun smallChange(): ScenarioResult = ScenarioResult(
        "smallChange",
        listOf(
            Measurement("frame", "one state assignment in one row, then one frame", changingOneRow(ScrollState(0))),
            Measurement("frameLazy", "the same in a LazyColumn", changingOneRow(LazyListState())),
        ),
    )

    private fun changingOneRow(scroll: ScrollableState): List<FrameSample> {
        val rows = List(config.listRows) { RowModel(it) }
        val scene = openList(rows, scroll)
        scene.settle()
        val visible = minOf(rows.size, (LIST_HEIGHT - LIST_HEADER_HEIGHT) / ROW_HEIGHT)
        var turn = 0
        val samples = measure(scene) { rows[turn++ % visible].revision++ }
        scene.close()
        return samples
    }

    private fun textHeavy(): ScenarioResult {
        val state = LazyListState()
        val scene = openEditor(state)
        scene.settle()
        val samples = measure(scene, scrolling(LINE_HEIGHT.toFloat()) { state.dispatchRawDelta(it) })
        scene.close()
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
        val state = LazyListState()
        val scene = openFeed(state)
        scene.settle()
        scene.move(POINTER_X, POINTER_Y)
        scene.settle()
        val scroll = measure(scene, scrolling(FEED_STEP.toFloat()) { state.dispatchRawDelta(it) })
        val jump = measure(scene, scrolling(FEED_JUMP.toFloat()) { state.dispatchRawDelta(it) })
        scene.close()
        return ScenarioResult(
            "feed",
            listOf(
                Measurement("scroll", "${config.feedRows} posts of mixed heights in a LazyColumn, scrolling by $FEED_STEP px per frame under a resting pointer", scroll),
                Measurement("jump", "the same, jumping by $FEED_JUMP px per frame to posts not seen before", jump),
            ),
        )
    }

    private fun idle(): ScenarioResult {
        val scene = openList(List(config.listRows) { RowModel(it) }, ScrollState(0))
        scene.settle()
        val samples = ArrayList<FrameSample>()
        repeat(config.idleTicks) {
            if (scene.frameRequested) samples.add(measureFrame(input = -1L) { scene.frame() })
        }
        scene.close()
        return ScenarioResult(
            "idle",
            listOf(Measurement("ticks", "${config.idleTicks} chances to draw with nothing changing", samples)),
        )
    }

    // -----------------------------------------------------------------------------------------
    // Scenes
    // -----------------------------------------------------------------------------------------

    private fun openList(rows: List<RowModel>, scroll: ScrollableState): Scene =
        Scene(LIST_WIDTH, LIST_HEIGHT).apply { setContent { BigList(rows, scroll) } }

    private fun openFeed(state: LazyListState): Scene =
        Scene(LIST_WIDTH, LIST_HEIGHT).apply { setContent { Feed(config.feedRows, state) } }

    private fun openEditor(state: LazyListState): Scene =
        Scene(EDITOR_WIDTH, config.editorVisibleLines * LINE_HEIGHT).apply {
            setContent { Editor(config.editorLines, config.editorColumns, state) }
        }

    /** An empty [ImageComposeScene] at a density of 1, driven with a clock of 60 frames a second. */
    class Scene(width: Int, height: Int) {
        private val scene = ImageComposeScene(width, height, Density(1f))
        private var time = 0L

        /** Shows [content]; Compose composes it here. */
        fun setContent(content: @Composable () -> Unit) = scene.setContent(content)

        /** Whether something changed that the next frame would show. */
        val frameRequested: Boolean get() = scene.hasInvalidations()

        /** Composes, lays out and draws one frame. */
        fun frame() {
            time += FRAME_NANOS
            // Closing the snapshot at once keeps the next frame from copying the surface away
            // from it: kpui's headless window keeps no picture either.
            scene.render(time).close()
        }

        /** The frame as a picture. */
        fun picture(): Image {
            time += FRAME_NANOS
            return scene.render(time)
        }

        /** Moves the pointer to ([x], [y]). */
        fun move(x: Float, y: Float) {
            scene.sendPointerEvent(PointerEventType.Move, Offset(x, y))
        }

        /** Draws until nothing asks for another frame, as a window's frame loop would. */
        fun settle() {
            var frames = 0
            while (frameRequested && frames++ < MAX_SETTLE_FRAMES) frame()
            check(!frameRequested) { "The scene still asks for frames after $MAX_SETTLE_FRAMES of them" }
        }

        fun close() = scene.close()
    }

    // -----------------------------------------------------------------------------------------
    // Measuring
    // -----------------------------------------------------------------------------------------

    private val threads = ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
    private val thread = Thread.currentThread()
    private val pausing = ManagementFactory.getGarbageCollectorMXBeans().filter { "Concurrent" !in it.name }

    private fun allocated(): Long = threads?.getThreadAllocatedBytes(thread.threadId()) ?: -1L

    private fun collections(): Long = pausing.sumOf { it.collectionCount.coerceAtLeast(0L) }

    private fun pauseNanos(): Long = pausing.sumOf { it.collectionTime.coerceAtLeast(0L) } * 1_000_000L

    /**
     * A step that scrolls by [amount] through [scrollBy] (which returns what it consumed),
     * turning around at either end. It scrolls the state directly instead of sending a wheel
     * event: Compose animates wheel scrolling on the desktop over several frames, and one frame
     * per step is what is measured. This leaves out the hit test kpui's `Window.scroll` does.
     */
    private fun scrolling(amount: Float, scrollBy: (Float) -> Float): () -> Unit {
        var direction = 1f
        return {
            if (scrollBy(direction * amount) == 0f) {
                direction = -direction
                scrollBy(direction * amount)
            }
        }
    }

    /**
     * Runs [step] and draws the frame it caused, first unmeasured for warm-up, then measured.
     * Compose learns of a state written outside a composition when the global snapshot sends
     * its apply notifications, which a window's dispatcher does right after the event handler;
     * that is part of handling the input here.
     */
    private fun measure(scene: Scene, step: () -> Unit): List<FrameSample> {
        repeat(config.warmupFrames) {
            step()
            Snapshot.sendApplyNotifications()
            scene.frame()
        }
        return List(config.measuredFrames) {
            val started = System.nanoTime()
            step()
            Snapshot.sendApplyNotifications()
            val input = System.nanoTime() - started
            check(scene.frameRequested) { "The scenario's step did not make the scene ask for a frame" }
            measureFrame(input) { scene.frame() }
        }
    }

    private inline fun measureFrame(input: Long, frame: () -> Unit): FrameSample {
        val collectionsBefore = collections()
        val pausedBefore = pauseNanos()
        val recomposedBefore = Recompositions.count
        val allocatedBefore = allocated()
        val started = System.nanoTime()
        frame()
        val frameNanos = System.nanoTime() - started
        val allocatedAfter = allocated()
        return FrameSample(
            frameNanos = frameNanos,
            renderNanos = -1L,
            layoutNanos = -1L,
            paintNanos = -1L,
            replayNanos = -1L,
            waitNanos = 0L,
            allocatedBytes = if (allocatedBefore < 0L) -1L else allocatedAfter - allocatedBefore,
            drawOps = -1,
            viewsRendered = (Recompositions.count - recomposedBefore).toInt(),
            collections = collections() - collectionsBefore,
            collectionPauseNanos = pauseNanos() - pausedBefore,
            inputNanos = input,
        )
    }

    private companion object {
        // The same window sizes and pointer as kpui's runner.
        const val LIST_WIDTH = 800
        const val LIST_HEIGHT = 600
        const val EDITOR_WIDTH = 1040
        const val POINTER_X = 400f
        const val POINTER_Y = 300f
        const val MAX_SETTLE_FRAMES = 60
        const val FEED_STEP = 40
        const val FEED_JUMP = 20_000
        const val FRAME_NANOS = 16_666_667L
    }
}

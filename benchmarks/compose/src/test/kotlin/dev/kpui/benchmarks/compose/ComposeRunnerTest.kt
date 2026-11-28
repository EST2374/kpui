package dev.kpui.benchmarks.compose

import dev.kpui.benchmarks.BenchmarkConfig
import dev.kpui.benchmarks.Measurement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Keeps the Compose twin measuring what kpui's runner measures: each step causes exactly one
 * frame, a small change recomposes one row, and an unchanged scene draws nothing. Not part of
 * `verify`; run it with `./gradlew :benchmarks:compose:test` after changing the twin.
 */
class ComposeRunnerTest {
    private val small = BenchmarkConfig(
        listRows = 200,
        editorLines = 300,
        editorVisibleLines = 20,
        firstFrameWarmup = 1,
        firstFrameSamples = 2,
        warmupFrames = 2,
        measuredFrames = 4,
        idleTicks = 20,
    )
    private val runner = ComposeRunner(small)

    private fun measurement(scenario: String, name: String): Measurement =
        runner.run(scenario).measurements.single { it.name == name }

    @Test
    fun bigListComposesEveryRowOnlyWithoutLaziness() {
        val result = runner.run("bigList")
        assertEquals(listOf("firstFrame", "steady", "firstFrameLazy", "steadyLazy"), result.measurements.map { it.name })
        val first = result.measurements.first { it.name == "firstFrame" }
        for (sample in first.samples) assertEquals(small.listRows, sample.viewsRendered)
        val lazy = result.measurements.first { it.name == "firstFrameLazy" }
        for (sample in lazy.samples) assertTrue(sample.viewsRendered < small.listRows / 2, "only the visible rows")
        for (name in listOf("steady", "steadyLazy")) {
            for (sample in result.measurements.first { it.name == name }.samples) {
                assertTrue(sample.inputNanos > 0, "$name: scrolling is the input of the frame's latency")
                assertTrue(sample.allocatedBytes > 0)
            }
        }
    }

    @Test
    fun smallChangeRecomposesOneRow() {
        for (name in listOf("frame", "frameLazy")) {
            val frames = measurement("smallChange", name)
            assertEquals(small.measuredFrames, frames.samples.size)
            for (sample in frames.samples) assertEquals(1, sample.viewsRendered, name)
        }
    }

    @Test
    fun textHeavyScrollsTheEditor() {
        assertEquals(small.measuredFrames, measurement("textHeavy", "scroll").samples.size)
    }

    @Test
    fun idleDrawsNoFrame() {
        assertEquals(0, measurement("idle", "ticks").samples.size)
    }
}

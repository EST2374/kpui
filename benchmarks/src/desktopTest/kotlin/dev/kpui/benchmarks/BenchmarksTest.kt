package dev.kpui.benchmarks

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Keeps the scenarios working as the framework changes. The numbers are not checked here (they
 * depend on the machine); the structure of the results and the idle guarantee are.
 */
class BenchmarksTest {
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
    private val runner = BenchmarkRunner(DesktopBenchmarkHost(), small)

    private fun measurement(scenario: String, name: String): Measurement =
        runner.run(scenario).measurements.single { it.name == name }

    private fun assertPlausible(sample: FrameSample) {
        assertTrue(sample.drawOps > 0)
        assertTrue(sample.renderNanos >= 0 && sample.layoutNanos >= 0 && sample.paintNanos >= 0)
        assertTrue(sample.replayNanos >= 0, "replay is what the frame took beyond Window.draw")
        assertTrue(sample.renderNanos + sample.layoutNanos + sample.paintNanos <= sample.frameNanos)
        assertTrue(sample.allocatedBytes > 0, "HotSpot reports per-thread allocation")
    }

    @Test
    fun bigListMeasuresFirstAndSteadyFrames() {
        val first = measurement("bigList", "firstFrame")
        assertEquals(small.firstFrameSamples, first.samples.size)
        val steady = measurement("bigList", "steady")
        assertEquals(small.measuredFrames, steady.samples.size)
        for (sample in first.samples) {
            assertPlausible(sample)
            // A new window has nothing cached: the root and every row render.
            assertEquals(small.listRows + 1, sample.viewsRendered)
        }
        for (sample in steady.samples) {
            assertPlausible(sample)
            // Scrolling renders the list again, and the two rows the pointer left and reached.
            assertTrue(sample.viewsRendered in 1..3, "rendered ${sample.viewsRendered} views")
        }
    }

    @Test
    fun smallChangeDrawsOneFramePerAssignment() {
        val frames = measurement("smallChange", "frame")
        assertEquals(small.measuredFrames, frames.samples.size)
        for (sample in frames.samples) {
            assertPlausible(sample)
            assertEquals(2, sample.viewsRendered, "the row that changed and the list around it")
        }
    }

    @Test
    fun textHeavyScrollsAnEditor() {
        val frames = measurement("textHeavy", "scroll")
        assertEquals(small.measuredFrames, frames.samples.size)
        for (sample in frames.samples) {
            assertPlausible(sample)
            assertEquals(1, sample.viewsRendered)
            // Every visible line paints its number and at least one token.
            assertTrue(sample.drawOps >= 2 * small.editorVisibleLines)
        }
    }

    @Test
    fun idleDrawsNoFrame() {
        assertEquals(0, measurement("idle", "ticks").samples.size)
    }

    @Test
    fun codeLinesAreDeterministicAndExactlyAsWideAsAsked() {
        for (line in 0 until 200) {
            val tokens = codeLine(line, 120)
            assertEquals(120, tokens.sumOf { it.text.length })
            assertTrue(tokens.none { it.text.isEmpty() })
            assertEquals(tokens.map { it.text }, codeLine(line, 120).map { it.text })
        }
    }

    @Test
    fun summaryUsesNearestRank() {
        val summary = summarize((1L..100L).shuffled())
        assertEquals(50L, summary.median)
        assertEquals(95L, summary.p95)
        assertEquals(7L, summarize(listOf(7L)).p95)
        assertEquals(0L, summarize(emptyList()).median)
    }

    @Test
    fun reportsNameEveryMeasurement() {
        val results = listOf(runner.run("idle"), runner.run("textHeavy"))
        val json = results[0].toJson(mapOf("os" to "a \"quoted\" name"))
        assertTrue("\"scenario\": \"idle\"" in json)
        assertTrue("\"os\": \"a \\\"quoted\\\" name\"" in json)
        assertTrue("\"frames\": 0" in json)
        assertEquals(json.count { it == '{' }, json.count { it == '}' })
        assertTrue("\"frameNanos\": {\"median\": " in results[1].toJson(emptyMap()))

        val table = results.toTable().lines().filter { it.isNotBlank() }
        assertEquals(4, table.size, "header, separator and one row per measurement")
        assertTrue(table[2].startsWith("| idle / ticks"))
        assertTrue(table[3].startsWith("| textHeavy / scroll"))
        assertEquals(1, table.map { it.length }.distinct().size, "columns line up")
    }
}

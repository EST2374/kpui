package dev.kpui.benchmarks

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Keeps the scenarios working on Kotlin/Native (roadmap M9), with small numbers. As on the JVM,
 * the numbers are not checked, only what the frames did and that the collector is reported.
 */
class NativeBenchmarksTest {
    private val small = BenchmarkConfig(
        listRows = 200,
        feedRows = 2_000,
        editorLines = 300,
        editorVisibleLines = 20,
        editorFileLines = 2_000,
        firstFrameWarmup = 1,
        firstFrameSamples = 2,
        warmupFrames = 2,
        measuredFrames = 4,
        idleTicks = 20,
    )

    private fun check(host: NativeBenchmarkHost, gpu: Boolean) {
        val runner = BenchmarkRunner(host, small)
        val first = runner.run("bigList").measurements.single { it.name == "firstFrame" }
        for (sample in first.samples) assertEquals(small.listRows + 1, sample.viewsRendered)
        for (scenario in listOf("bigList", "smallChange", "textHeavy", "editorScroll", "editorType", "editorTypePhone", "editorProblems", "editorSemantic", "ideSwitch", "feed", "scene3d")) {
            for (measurement in runner.run(scenario).measurements) {
                assertTrue(measurement.samples.isNotEmpty(), "$scenario / ${measurement.name}")
                for (sample in measurement.samples) {
                    assertTrue(sample.drawOps > 0)
                    assertTrue(sample.renderNanos + sample.layoutNanos + sample.paintNanos <= sample.frameNanos)
                    assertTrue(sample.replayNanos > 0, "the scene is replayed")
                    assertEquals(gpu, sample.waitNanos > 0, "only the GPU is waited for")
                    assertEquals(-1L, sample.allocatedBytes, "the native runtime counts no bytes")
                    assertTrue(sample.collections >= 0 && sample.collectionPauseNanos >= 0, "collections are counted")
                }
            }
        }
        assertEquals(0, runner.run("idle").measurements.single().samples.size)
        val table = listOf(runner.run("smallChange")).toTable()
        assertTrue("n/a" in table && " / " in table, table)
    }

    @Test
    fun theScenariosRunWithTheCpuReference() = check(NativeCpuBenchmarkHost(), gpu = false)

    @Test
    fun theScenariosRunOnTheGpu() {
        val host = NativeGpuBenchmarkHost.open() ?: return println("WGPU no adapter: skipped")
        try {
            check(host, gpu = true)
        } finally {
            host.close()
        }
    }

    @Test
    fun collectionsAreCountedWithTheirPauses() {
        val host = NativeCpuBenchmarkHost()
        val before = host.collections()
        host.collectGarbage()
        val after = host.collections()
        assertTrue(after.count > before.count, "a forced collection is seen")
        assertTrue(after.pauseNanos > before.pauseNanos, "and it paused the program")
    }
}

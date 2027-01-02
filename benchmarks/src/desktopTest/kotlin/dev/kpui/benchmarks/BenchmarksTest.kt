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
    private val runner = BenchmarkRunner(DesktopBenchmarkHost(), small)

    private fun measurement(scenario: String, name: String): Measurement =
        runner.run(scenario).measurements.single { it.name == name }

    private fun assertPlausible(sample: FrameSample) {
        assertTrue(sample.drawOps > 0)
        assertTrue(sample.renderNanos >= 0 && sample.layoutNanos >= 0 && sample.paintNanos >= 0)
        assertTrue(sample.replayNanos >= 0, "replay is what the frame took beyond Window.draw")
        assertEquals(0L, sample.waitNanos, "Skia draws on the CPU: nothing to wait for")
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
            assertEquals(-1L, sample.inputNanos, "no input causes a first frame")
            // A new window has nothing cached: the root and every row render.
            assertEquals(small.listRows + 1, sample.viewsRendered)
        }
        for (sample in steady.samples) {
            assertPlausible(sample)
            assertTrue(sample.inputNanos > 0, "the scroll event is the input of the frame's latency")
            // Scrolling and the hover style that moves along change nothing `render` can see.
            assertEquals(0, sample.viewsRendered)
        }
    }

    @Test
    fun aVirtualisedListBuildsOnlyTheRowsInView() {
        for (sample in measurement("bigList", "firstFrameLazy").samples) {
            assertPlausible(sample)
            assertTrue(sample.viewsRendered < small.listRows / 2, "${sample.viewsRendered} views rendered")
        }
        for (sample in measurement("bigList", "steadyLazy").samples) {
            assertPlausible(sample)
            assertTrue(sample.inputNanos > 0)
        }
        for (sample in measurement("smallChange", "frameLazy").samples) {
            assertPlausible(sample)
            assertEquals(1, sample.viewsRendered, "the row that changed, not the list around it")
        }
    }

    @Test
    fun smallChangeDrawsOneFramePerAssignment() {
        val frames = measurement("smallChange", "frame")
        assertEquals(small.measuredFrames, frames.samples.size)
        for (sample in frames.samples) {
            assertPlausible(sample)
            assertEquals(1, sample.viewsRendered, "the row that changed, not the list around it")
        }
    }

    @Test
    fun textHeavyScrollsAnEditor() {
        val frames = measurement("textHeavy", "scroll")
        assertEquals(small.measuredFrames, frames.samples.size)
        for (sample in frames.samples) {
            assertPlausible(sample)
            // The lines that stay in view are kept; the one that scrolls in is built, not rendered.
            assertEquals(0, sample.viewsRendered)
            // Every visible line paints its number and at least one token.
            assertTrue(sample.drawOps >= 2 * small.editorVisibleLines)
        }
    }

    @Test
    fun editorScrollOpensScrollsAndJumpsThroughAFile() {
        val result = runner.run("editorScroll")
        assertEquals(listOf("open", "scroll", "jump"), result.measurements.map { it.name })
        val (open, scroll, jump) = result.measurements
        assertEquals(small.firstFrameSamples, open.samples.size)
        for (sample in open.samples) {
            assertPlausible(sample)
            assertTrue(sample.inputNanos > 0, "building the rope is the input of the first frame")
        }
        for (sample in scroll.samples + jump.samples) {
            assertPlausible(sample)
            // Scrolling builds rows from the rope; the editor's views do not render again.
            assertEquals(0, sample.viewsRendered)
        }
    }

    @Test
    fun editorTypeEditsTheMiddleOfAFile() {
        val result = runner.run("editorType")
        assertEquals(listOf("type", "caret"), result.measurements.map { it.name })
        for (measurement in result.measurements) {
            assertEquals(small.measuredFrames, measurement.samples.size)
            for (sample in measurement.samples) {
                assertPlausible(sample)
                // The code view renders again, the editor's bar with the caret's place too.
                assertTrue(sample.viewsRendered in 1..2, "rendered ${sample.viewsRendered} views")
            }
        }
    }

    @Test
    fun editorProblemsScrollsAndTypesWithProblemsMarked() {
        val result = runner.run("editorProblems")
        assertEquals(listOf("scroll", "type"), result.measurements.map { it.name })
        for (measurement in result.measurements) {
            assertEquals(small.measuredFrames, measurement.samples.size)
            for (sample in measurement.samples) assertPlausible(sample)
        }
    }

    @Test
    fun editorTypePhoneTypesAndDeletesAsASoftKeyboardDoes() {
        val result = runner.run("editorTypePhone")
        assertEquals(listOf("type", "delete"), result.measurements.map { it.name })
        for (measurement in result.measurements) {
            assertEquals(small.measuredFrames, measurement.samples.size)
            for (sample in measurement.samples) {
                assertPlausible(sample)
                assertTrue(sample.inputNanos >= 0L, "each frame comes from the keyboard's call")
            }
        }
    }

    @Test
    fun editorSemanticScrollsAndTypesWithAServersColouring() {
        val result = runner.run("editorSemantic")
        assertEquals(listOf("scroll", "type"), result.measurements.map { it.name })
        for (measurement in result.measurements) {
            assertEquals(small.measuredFrames, measurement.samples.size)
            for (sample in measurement.samples) assertPlausible(sample)
        }
    }

    @Test
    fun ideSwitchGoesThroughTabsAndSearchesFiles() {
        val result = runner.run("ideSwitch")
        assertEquals(listOf("tabs", "goToFile"), result.measurements.map { it.name })
        for (measurement in result.measurements) {
            assertEquals(small.measuredFrames, measurement.samples.size)
            for (sample in measurement.samples) {
                assertPlausible(sample)
                assertTrue(sample.viewsRendered >= 1, "a new tab or new matches render something")
            }
        }
    }

    @Test
    fun feedScrollsAndJumpsThroughRowsOfMixedHeights() {
        val result = runner.run("feed")
        assertEquals(listOf("scroll", "jump"), result.measurements.map { it.name })
        for (measurement in result.measurements) {
            assertEquals(small.measuredFrames, measurement.samples.size)
            for (sample in measurement.samples) {
                assertPlausible(sample)
                assertTrue(sample.inputNanos > 0)
                // New rows are built and measured while the list is laid out; no view renders.
                assertEquals(0, sample.viewsRendered)
            }
        }
        val heights = (0 until 200).map { feedPost(it).body.length }.toSet()
        assertTrue(heights.size > 20, "bodies of many lengths, not $heights")
        assertEquals(feedPost(7).body, feedPost(7).body)
    }

    @Test
    fun aSceneIn3dTurnsWithoutGrowing() {
        val result = runner.run("scene3d")
        assertEquals(listOf("turn", "shadows"), result.measurements.map { it.name })
        assertTrue(Scene3DView.triangles in 4500..5500, "${Scene3DView.triangles} triangles")
        for (measurement in result.measurements) {
            for (sample in measurement.samples) {
                assertPlausible(sample)
                assertEquals(1, sample.viewsRendered)
            }
            // The canvas keeps its arrays: a frame allocates its elements, not thousands of
            // triangles, with shadows or without.
            val bytes = measurement.samples.map { it.allocatedBytes }.sorted()
            assertTrue(bytes[bytes.size / 2] < 16_000, "${measurement.name}: ${Scene3DView.triangles} triangles allocated $bytes bytes")
        }
    }

    @Test
    fun steadyFramesAllocateLittle() {
        // Bytes do not depend on how fast the machine is, only on what the frame does. The
        // limits are several times what the frames need here, and a fraction of what they
        // took while every scrolled frame rendered its view again (roadmap M2).
        val list = measurement("bigList", "steady").samples.map { it.allocatedBytes }.sorted()
        assertTrue(list[list.size / 2] < 16_000, "scrolling ${small.listRows} cached rows allocated $list bytes")
        // The editor as the benchmark runs it, 200 lines of twenty texts of which one is new in
        // a frame, and warm: only then does the frame show what every painted box costs. It took
        // 39 kB while each box made a Rect and a Point and each measured text two lambdas and
        // boxed numbers, and 23 kB without them.
        val whole = BenchmarkRunner(
            DesktopBenchmarkHost(),
            BenchmarkConfig(editorLines = 1_000, warmupFrames = 30, measuredFrames = 20),
        )
        val editor = whole.run("textHeavy").measurements.single { it.name == "scroll" }
            .samples.map { it.allocatedBytes }.sorted()
        assertTrue(editor[editor.size / 2] < 30_000, "scrolling in one new line of text allocated $editor bytes")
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

    @Test
    fun theScenariosRunOnTheGpuToo() {
        val host = GpuBenchmarkHost.open() ?: return println("WGPU no adapter: skipped")
        try {
            val gpu = BenchmarkRunner(host, small)
            for (scenario in listOf("bigList", "smallChange", "textHeavy", "editorScroll", "editorType", "feed", "scene3d")) {
                for (measurement in gpu.run(scenario).measurements) {
                    assertTrue(measurement.samples.isNotEmpty(), "$scenario / ${measurement.name}")
                    for (sample in measurement.samples) {
                        assertTrue(sample.drawOps > 0)
                        assertTrue(sample.replayNanos > 0, "the replay batches, uploads and submits")
                        assertTrue(sample.waitNanos > 0, "the frame waits for the GPU")
                    }
                }
            }
            assertEquals(0, gpu.run("idle").measurements.single().samples.size)
            // The picture of a view, as the GPU drew it: the editor's white page with text on it.
            val file = kotlin.io.path.createTempFile("editor", ".png").toFile()
            val window = gpu.open("textHeavy") as GpuBenchmarkHost.GpuBenchmarkWindow
            window.screenshot(file)
            window.dispose()
            val picture = javax.imageio.ImageIO.read(file)
            val colours = HashSet<Int>()
            for (y in 0 until picture.height step 3) for (x in 0 until picture.width step 3) colours.add(picture.getRGB(x, y))
            assertTrue(colours.size > 20, "${colours.size} colours: the text was not drawn")
            file.delete()
        } finally {
            host.close()
        }
    }
}

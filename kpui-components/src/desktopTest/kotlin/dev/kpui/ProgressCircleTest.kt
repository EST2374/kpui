package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The progress circle: a ring filled to a fraction, or an arc that turns while nobody knows how long. */
class ProgressCircleTest {
    private class Loading : View() {
        var loading by state(true)
        var renders = 0

        override fun render(): Element {
            renders++
            return surface {
                col(); p(16.px)
                if (loading) progressCircle(style = { id("spinner") }) else text("Done")
            }
        }
    }

    private var host: HeadlessWindow? = null

    @AfterTest
    fun dispose() {
        host?.dispose()
    }

    @Test
    fun aTurningCircleMovesFromFrameToFrameWithoutRenderingItsViewAgain() {
        val view = Loading()
        val window = HeadlessWindow(200, 200, clock = VirtualClock()) { view }
        host = window
        val first = window.renderPng()
        window.advance(350)
        val later = window.renderPng()
        assertFalse(first.contentEquals(later), "a quarter turn later it looks different")
        assertTrue(window.frameRequested, "it asks for the next frame")
        assertEquals(1, view.renders, "only painted again, not rendered")
        view.loading = false
        window.renderFrame()
        window.renderFrame()
        assertFalse(window.frameRequested, "gone, it asks for nothing")
    }

    @Test
    fun aScreenReaderHearsAProgressBar() {
        val window = HeadlessWindow(200, 200) {
            object : View() {
                override fun render(): Element = surface {
                    col(); p(16.px); gap(8.px)
                    progressCircle(0.4f)
                    progressCircle()
                    progressCircle(Float.NaN)
                }
            }
        }
        host = window
        window.renderFrame()
        val bars = window.window.semantics().nodes.filter { it.role == Role.ProgressBar }
        assertEquals(listOf("40 %", null, "0 %"), bars.map { it.value })
    }
}

package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * K15 of APPS-ROADMAP.md: a soft keyboard drawn with kpui. Its keys take their fingers with
 * `onTouch` and write to the app's field through an `InputConnection`, here a fake one.
 */
class InputMethodViewTest {
    /** What an `InputConnection` would have been told, in order. */
    private class FakeConnection {
        val committed = ArrayList<String>()
        fun commitText(text: String) { committed += text }
    }

    private class Keyboard(private val content: () -> Element) : View() {
        override fun render(): Element = content()
    }

    private val host = FakeHost()
    private val connection = FakeConnection()
    private val log = ArrayList<String>()

    /** A keyboard 360 wide: 40 points of room for a key's preview, then two rows of five keys of 72 × 50. */
    private fun keyboard(onPinch: Boolean = false, height: Float = 140f, more: Div.() -> Unit = {}): Window {
        val window = Window(host, Keyboard {
            div {
                col(); w(360.px)
                if (onPinch) onPinch { log += "pinch ${it.phase}" }
                div { h(40.px) }
                div {
                    col(); inputMethodArea()
                    for (row in listOf("qwert", "asdfg")) {
                        div {
                            row()
                            for (key in row) div {
                                w(72.px); h(50.px)
                                onTouch { event ->
                                    log += "$key ${event.phase} ${event.pointerId}"
                                    if (event.phase == TouchPhase.Down) connection.commitText(key.toString())
                                }
                            }
                        }
                    }
                }
                more()
            }
        })
        window.testNanos = 0L
        window.draw(360f, height)
        return window
    }

    private fun keyX(index: Int) = index * 72f + 36f
    private val top = 40f + 25f
    private val bottom = 90f + 25f

    @Test
    fun aKeyWritesWithinTheTouchThatPressedItBeforeAnyFrame() {
        val window = keyboard()
        val frames = host.frames
        window.touchDown(0, keyX(0), top, 0)
        assertEquals(listOf("q"), connection.committed, "written as the finger came down")
        assertEquals(frames, host.frames, "without waiting for a frame")
        window.touchUp(0, keyX(0), top, 40)
        assertEquals(listOf("q Down 0", "q Up 0"), log)
    }

    @Test
    fun theNextKeyGoesDownBeforeTheLastIsUpAndNoPinchComesOfIt() {
        val window = keyboard(onPinch = true)
        window.touchDown(0, keyX(1), top, 0)
        window.touchDown(1, keyX(2), bottom, 30)
        window.touchMove(0, keyX(1) + 3f, top, 40)
        window.touchUp(0, keyX(1) + 3f, top, 50)
        window.touchDown(0, keyX(4), top, 60)
        window.touchUp(1, keyX(2), bottom, 70)
        window.touchUp(0, keyX(4), top, 90)
        assertEquals(listOf("w", "d", "t"), connection.committed)
        assertEquals(
            listOf("w Down 0", "d Down 1", "w Move 0", "w Up 0", "t Down 0", "d Up 1", "t Up 0"),
            log,
        )
    }

    @Test
    fun aFingerStaysWithItsKeyWhereverItMoves() {
        val window = keyboard()
        window.touchDown(3, keyX(0), top, 0)
        // Onto the next key, and above the keyboard, where its preview is.
        window.touchMove(3, keyX(1), top, 20)
        window.touchMove(3, keyX(1), 10f, 30)
        window.touchUp(3, keyX(1), 10f, 40)
        assertEquals(listOf("q Down 3", "q Move 3", "q Move 3", "q Up 3"), log)
    }

    @Test
    fun theSystemTakingTheTouchCancelsEveryFinger() {
        val window = keyboard()
        window.touchDown(0, keyX(0), top, 0)
        window.touchDown(1, keyX(1), bottom, 10)
        window.touchCancel()
        assertEquals(listOf("q Down 0", "s Down 1", "q Cancel 0", "s Cancel 1"), log)
        // The fingers are no one's any more: a new touch starts afresh.
        window.touchDown(0, keyX(2), top, 100)
        assertEquals("e Down 0", log.last())
    }

    @Test
    fun aFingerTheElementPassesOnIsTheWindowsGestures() {
        var clicks = 0
        val window = Window(host, Keyboard {
            div {
                size(200.px)
                onClick { clicks++ }
                div { size(100.px); onTouch { event -> log += "${event.phase}"; event.propagate() } }
            }
        })
        window.testNanos = 0L
        window.draw(200f, 200f)
        window.touchDown(0, 50f, 50f, 0)
        window.touchUp(0, 50f, 50f, 30)
        assertEquals(listOf("Down"), log, "offered, passed on, then no more of it")
        assertEquals(1, clicks, "and the tap is a click")
    }

    @Test
    fun aFingerOnAKeyAndOneOutsideAreEachWhatTheyAre() {
        var clicks = 0
        val window = keyboard(height = 180f) { div { h(40.px); w(360.px); onClick { clicks++ } } }
        window.touchDown(0, keyX(0), top, 0)
        // Below the keys: an ordinary button, which the window's gestures serve.
        window.touchDown(1, 20f, 160f, 10)
        window.touchUp(1, 20f, 160f, 30)
        window.touchUp(0, keyX(0), top, 40)
        assertEquals(1, clicks)
        assertEquals(listOf("q Down 0", "q Up 0"), log)
    }

    @Test
    fun theKeysAreThePartThatCoversTheAppAndTheContentDecidesTheHeight() {
        val window = keyboard()
        assertEquals(Rect(0f, 40f, 360f, 100f), window.inputMethodArea())
        // Drawn at 140 here; the keyboard's content is 40 + 2 × 50 tall wherever it is drawn.
        assertEquals(140f, window.contentHeight(360f))
        window.draw(360f, 600f)
        assertEquals(140f, window.contentHeight(360f))
        assertEquals(Rect(0f, 40f, 360f, 100f), window.inputMethodArea())
    }

    @Test
    fun withoutAMarkedPartThereIsNoArea() {
        val window = Window(host, Keyboard { div { size(100.px) } })
        assertTrue(window.contentHeight(100f).isNaN(), "nothing laid out before the first frame")
        window.draw(100f, 300f)
        assertNull(window.inputMethodArea())
        assertEquals(100f, window.contentHeight(100f))
    }
}

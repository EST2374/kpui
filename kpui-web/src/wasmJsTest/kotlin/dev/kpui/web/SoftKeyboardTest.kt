package dev.kpui.web

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SoftKeyboardTest {
    @Test
    fun aKeyboardTakesHeightAndGivesItBack() {
        val keyboard = SoftKeyboard()
        assertFalse(keyboard.resized(360.0, 700.0))
        assertFalse(keyboard.isOpen)
        assertFalse(keyboard.resized(360.0, 420.0))
        assertTrue(keyboard.isOpen)
        // Its row of suggestions comes and goes.
        assertFalse(keyboard.resized(360.0, 460.0))
        assertTrue(keyboard.isOpen)
        assertTrue(keyboard.resized(360.0, 700.0), "closed")
        assertFalse(keyboard.isOpen)
        assertFalse(keyboard.resized(360.0, 420.0))
        assertTrue(keyboard.isOpen, "and open again")
    }

    @Test
    fun theBrowsersOwnBarsAreNoKeyboard() {
        val keyboard = SoftKeyboard()
        keyboard.resized(360.0, 700.0)
        assertFalse(keyboard.resized(360.0, 644.0))
        assertFalse(keyboard.isOpen)
        assertFalse(keyboard.resized(360.0, 700.0))
    }

    @Test
    fun aTurnedPhoneIsNoKeyboardThatClosed() {
        val keyboard = SoftKeyboard()
        keyboard.resized(700.0, 330.0)
        assertFalse(keyboard.resized(360.0, 700.0))
        assertFalse(keyboard.isOpen)
        // Turned while it is open, it closes at its new width.
        keyboard.resized(360.0, 420.0)
        assertFalse(keyboard.resized(700.0, 160.0))
        assertTrue(keyboard.isOpen)
        assertTrue(keyboard.resized(700.0, 330.0))
        assertFalse(keyboard.isOpen)
    }
}

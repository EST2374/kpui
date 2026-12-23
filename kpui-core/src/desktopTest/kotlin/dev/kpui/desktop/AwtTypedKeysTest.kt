package dev.kpui.desktop

import java.awt.Canvas
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import kotlin.test.Test
import kotlin.test.assertEquals

/** What AWT's key presses type: the character they carry, unless it is a shortcut's or no character at all. */
class AwtTypedKeysTest {
    private val source = Canvas()

    private fun typed(code: Int, char: Char, modifiers: Int = 0): String? =
        typedBy(KeyEvent(source, KeyEvent.KEY_PRESSED, 0, modifiers, code, char))

    @Test
    fun aKeyTypesWhatItsLayoutMakesOfItWithShift() {
        assertEquals("8", typed(KeyEvent.VK_8, '8'))
        assertEquals("(", typed(KeyEvent.VK_8, '(', InputEvent.SHIFT_DOWN_MASK))
        assertEquals("*", typed(KeyEvent.VK_PLUS, '*', InputEvent.SHIFT_DOWN_MASK))
        assertEquals("@", typed(KeyEvent.VK_Q, '@', InputEvent.CTRL_DOWN_MASK or InputEvent.ALT_DOWN_MASK))
    }

    @Test
    fun shortcutsAndNamedKeysTypeNothing() {
        assertEquals(null, typed(KeyEvent.VK_C, 'c', InputEvent.CTRL_DOWN_MASK))
        assertEquals(null, typed(KeyEvent.VK_C, 'c', InputEvent.META_DOWN_MASK))
        assertEquals(null, typed(KeyEvent.VK_ENTER, '\n'))
        assertEquals(null, typed(KeyEvent.VK_DELETE, '\u007f'))
        assertEquals(null, typed(KeyEvent.VK_LEFT, KeyEvent.CHAR_UNDEFINED))
    }
}

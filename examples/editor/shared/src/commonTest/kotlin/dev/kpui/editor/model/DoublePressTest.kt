package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DoublePressTest {
    @Test
    fun twoQuickTapsAreADoublePress() {
        val taps = DoublePress()
        assertFalse(taps.down(1000))
        taps.up(1080)
        assertTrue(taps.down(1200))
        // The second tap's release starts nothing: a third tap is a first one again.
        taps.up(1260)
        assertFalse(taps.down(1400))
    }

    @Test
    fun aSlowSecondTapAHeldKeyAndTypingBetweenAreNot() {
        val taps = DoublePress()
        assertFalse(taps.down(0))
        taps.up(80)
        assertFalse(taps.down(700), "too long after the first")
        taps.up(760)
        assertTrue(taps.down(900), "that slow one counts as a first tap")
        taps.up(950)

        // Held, as for a capital letter or a selection.
        taps.other()
        assertFalse(taps.down(2000))
        assertFalse(taps.down(2300), "the key repeats while it is held")
        taps.up(2900)
        assertFalse(taps.down(3000))
        taps.up(3050)

        // A letter between the two taps.
        taps.other()
        assertFalse(taps.down(5000))
        taps.up(5050)
        taps.other()
        assertFalse(taps.down(5100))
    }

    @Test
    fun aKeyPressedWhileItIsDownEndsTheTap() {
        val taps = DoublePress()
        assertFalse(taps.down(0))
        taps.other()
        taps.up(60)
        assertFalse(taps.down(120), "Shift+A, then Shift")
    }
}

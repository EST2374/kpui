package dev.kpui.desktop

import kotlin.test.Test
import kotlin.test.assertEquals

/** AWT's buttons past the third, as JDK 25 was seen to number X11's buttons 6 to 9: 4 to 7. */
class WheelButtonsTest {
    @Test
    fun x11sWheelButtonsScrollSidewaysAndAreNotTheBackButton() {
        assertEquals(listOf(0, 0, 0, -1, 1, 0, 0), (1..7).map { sidewaysNotches(it, x11 = true) })
        assertEquals(6, backButton(x11 = true))
        assertEquals(listOf(0, 0, 0, 0, 0, 0, 0), (1..7).map { sidewaysNotches(it, x11 = false) })
        assertEquals(4, backButton(x11 = false))
    }
}

package dev.kpui.native

import dev.kpui.ExperimentalKpuiApi
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalKpuiApi::class)
class SessionLockTest {
    private fun screen(name: String, output: UInt) = DesktopScreen(name, "", 1920, 1080).also { it.output = output }

    @Test
    fun aScreenThatWentAndCameBackIsAnotherOne() {
        val covered = mapOf("eDP-1" to 40u, "HDMI-A-1" to 41u)
        assertEquals(emptyList(), goneScreens(covered, listOf(screen("HDMI-A-1", 41u), screen("eDP-1", 40u), screen("DP-2", 50u))))
        assertEquals(listOf("HDMI-A-1"), goneScreens(covered, listOf(screen("eDP-1", 40u))))
        assertEquals(listOf("HDMI-A-1"), goneScreens(covered, listOf(screen("eDP-1", 40u), screen("HDMI-A-1", 57u))), "both in one turn: the name alone says that nothing changed")
    }
}

package dev.kpui.examples.platform

import kotlin.test.Test
import kotlin.test.assertTrue

class MemoryTest {
    @Test
    fun whatIsLeftOfMemoryIsRoomOrNotKnown() {
        val left = memoryLeft()
        assertTrue(left == null || left > 0, "$left")
    }
}

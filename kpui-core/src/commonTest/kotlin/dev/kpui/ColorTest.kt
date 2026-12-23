package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals

class ColorTest {
    @Test
    fun aColourTimesANumberIsDimmerOrBrighterAndKeepsItsAlpha() {
        assertEquals(rgb(0x204060), rgb(0x4080C0) * 0.5f)
        assertEquals(rgb(0x80FFFF), rgb(0x4080C0) * 2f, "a full channel stays full")
        assertEquals(rgb(0x4080C0).withAlpha(0.5f) * 0f, Color.Black.withAlpha(0.5f))
        assertEquals(Color.Black, rgb(0x4080C0) * -1f)
    }
}

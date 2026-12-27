package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SvgPathDataTest {
    // It went on with `z`, which takes nothing away, until the memory was full.
    @Test
    fun aNumberAfterCloseIsAMistake() {
        for (data in listOf("M0 0H5z5", "M0 0H5Z 5 5", "M0 0H5z-1", "M0 0H5z e")) assertFailsWith<IllegalArgumentException>(data) { Path.svg(data) }
        assertEquals(6, Path.svg("M0 0H5z M1 1H5z").verbCount)
        assertEquals(4, Path.svg("M0 0H5z , l5 5").verbCount)
    }
}

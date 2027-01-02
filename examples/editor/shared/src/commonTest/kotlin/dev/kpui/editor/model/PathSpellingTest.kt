package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class PathSpellingTest {
    @Test
    fun aPathFromAnotherProgramIsSpelledAsTheProjectsAre() {
        assertEquals("/work/shop/src/A.kt", PathText.spelledAs("/work/shop/src/A.kt", "/work/shop"))
        assertEquals("/work/shop/A.kt", PathText.spelledAs("/work/shop/src/../A.kt", "/work/shop"))
        assertEquals("C:/shop/A.kt", PathText.spelledAs("c:/shop/A.kt", "C:/shop"))
        assertEquals("d:/shop/A.kt", PathText.spelledAs("d:/shop/A.kt", "C:/shop"))
        // Two dots lead out of the project, and two dots in a name lead nowhere.
        assertFalse(PathText.isInside(PathText.spelledAs("/work/shop/../other/A.kt", "/work/shop"), "/work/shop"))
        assertEquals("/work/shop/a..b", PathText.spelledAs("/work/shop/a..b", "/work/shop"))
    }
}

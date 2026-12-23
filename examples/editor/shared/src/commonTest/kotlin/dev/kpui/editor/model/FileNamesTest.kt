package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class FileNamesTest {
    @Test
    fun aNameMayLeadThroughFoldersWhereThatIsAsked() {
        assertNull(FileNames.problem("Main.kt", nested = true))
        assertNull(FileNames.problem("  ui/widgets/Button.kt ", nested = true))
        assertNull(FileNames.problem("Über uns", nested = false))
        assertEquals("/p/src/ui/widgets/Button.kt", FileNames.path("/p/src", " ui/widgets/Button.kt "))
        assertEquals("/p/src/docs", FileNames.path("/p/src/", "docs/"))
        assertEquals("/p/src/Main.kt", FileNames.path("/p/src", "Main.kt"))
    }

    @Test
    fun whatCannotBeANameIsSaid() {
        assertEquals("Type a name", FileNames.problem("   ", nested = true))
        assertEquals("A name cannot hold a slash", FileNames.problem("a/b", nested = false))
        assertNotNull(FileNames.problem("/etc/passwd", nested = true))
        assertNotNull(FileNames.problem("../outside.kt", nested = true))
        assertNotNull(FileNames.problem("a//b", nested = true))
        assertNotNull(FileNames.problem("./x", nested = true))
    }
}

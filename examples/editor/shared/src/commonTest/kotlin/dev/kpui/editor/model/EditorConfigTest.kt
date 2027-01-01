package dev.kpui.editor.model

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EditorConfigTest {
    private fun assertMatches(pattern: String, vararg paths: String) {
        for (path in paths) assertTrue(PathPattern.of(pattern).matches(path), "$pattern on $path")
    }

    private fun assertNot(pattern: String, vararg paths: String) {
        for (path in paths) assertFalse(PathPattern.of(pattern).matches(path), "$pattern not on $path")
    }

    @Test
    fun aPatternIsAboutNamesOrAboutPaths() {
        assertMatches("*", "a.kt", "src/a", "src/main/.b")
        assertMatches("*.kt", "a.kt", "src/main/a.kt")
        assertNot("*.kt", "a.kts", "a.kt/b")
        assertMatches("Makefile", "Makefile", "sub/Makefile")
        assertNot("Makefile", "aMakefile")
        assertMatches("/*.kt", "a.kt")
        assertNot("/*.kt", "src/a.kt")
        assertMatches("src/*.kt", "src/a.kt")
        assertNot("src/*.kt", "src/main/a.kt", "x/src/a.kt")
        assertMatches("src/**.kt", "src/a.kt", "src/main/a.kt")
        assertMatches("src/**/a.kt", "src/x/y/a.kt")
    }

    @Test
    fun setsChoicesAndNumbers() {
        assertMatches("?.txt", "a.txt")
        assertNot("a?b", "a/b", "ab")
        assertMatches("[a-c]x", "ax", "cx")
        assertNot("[a-c]x", "dx")
        assertMatches("[!a]x", "bx")
        assertNot("[!a]x", "ax")
        assertMatches("a[", "a[")
        assertMatches("*.{js,ts}", "a.js", "b/a.ts")
        assertNot("*.{js,ts}", "a.jss", "a.{js,ts}")
        assertMatches("{a,b{1,2}}.x", "a.x", "b1.x", "b2.x")
        assertNot("{a,b{1,2}}.x", "b.x")
        assertMatches("{a,}.x", "a.x", ".x")
        assertMatches("{one}.x", "{one}.x")
        assertMatches("a{", "a{")
        assertMatches("f{1..12}", "f1", "f12")
        assertNot("f{1..12}", "f13", "f0", "f01", "f")
        assertMatches("""\*.x""", "*.x")
        assertNot("""\*.x""", "a.x")
    }

    @Test
    fun noPatternTakesLong() {
        val path = "a".repeat(300)
        assertNot("*a".repeat(200) + "b", path)
        assertNot("{a,aa}".repeat(150) + "b", path)
        assertNot("[\u0001-\uFFFF]".repeat(200), "a")
        assertNot("*".repeat(5_000), path)
        assertNot("f{99999999999999999..999999999999999999999999}", "f1")
    }

    @Test
    fun theNearerFileComesFirstAndARootEndsTheSearch() = runTest {
        val disk = TestDisk(
            "/.editorconfig" to "[*]\nindent_size = 7\ntrim_trailing_whitespace = true\n",
            "/work/.editorconfig" to "\uFEFF; the project's\nroot = true\n\n[*]\nindent_style = space\nindent_size = 4 # four\nend_of_line = lf\ninsert_final_newline = true\n[*.{yml,yaml}]\nIndent_Size = 2\n[Makefile]\nindent_style = TAB\n",
            "/work/app/.editorconfig" to "[*.kt]\nindent_size = 3\nend_of_line = unset\n[no end\nnonsense\n",
        )
        val kotlin = EditorConfig.styleOf(disk, "/work/app/src/A.kt")
        assertEquals(FileStyle(usesTabs = false, indentSize = 3, tabSize = 3, endsWithLineBreak = true), kotlin)
        assertEquals(2, EditorConfig.styleOf(disk, "/work/app/a.yml").indentSize)
        assertEquals("\n", EditorConfig.styleOf(disk, "/work/a.txt").lineBreak)
        assertEquals("\t", EditorConfig.styleOf(disk, "/work/app/Makefile").indentation(null, null))
        assertEquals(FileStyle(indentSize = 7, tabSize = 7, trimsLines = true), EditorConfig.styleOf(disk, "/other/a.kt"))
        assertEquals(FileStyle(), EditorConfig.styleOf(disk, "content://docs/a.kt"))
    }

    @Test
    fun theIndentationIsWhatIsSaidThenWhatIsFoundThenWhatIsUsual() {
        assertEquals("  ", FileStyle(usesTabs = false, indentSize = 2).indentation("\t", null))
        assertEquals("  ", FileStyle(indentSize = 2).indentation("    ", null))
        assertEquals("\t", FileStyle(indentSize = 2).indentation("\t", null))
        assertEquals("\t", FileStyle(usesTabs = true).indentation("  ", "  "))
        assertEquals("   ", FileStyle(usesTabs = false).indentation("   ", "  "))
        assertNull(FileStyle(usesTabs = false).indentation("\t", null))
        assertEquals("  ", FileStyle().indentation(null, "  "))
    }

    private fun tidied(text: String, style: FileStyle, spared: Set<Int> = emptySet()): String {
        val document = Document(text)
        val edits = style.tidy(document.rope, spared)
        if (edits.isNotEmpty()) document.tidy(edits)
        return document.rope.toString()
    }

    @Test
    fun savingTakesSpacesFromTheEndsOfLines() {
        val both = FileStyle(trimsLines = true, endsWithLineBreak = true)
        assertEquals("a\n\n  b\n", tidied("a \n \t\n  b\t ", both))
        assertEquals("a \n\n", tidied("a \n  \n", both, spared = setOf(0)))
        assertEquals("a\r\nb\r\n", tidied("a  \r\nb", both))
        assertEquals("a\r\n", tidied("a", both.copy(lineBreak = "\r\n")))
        assertEquals("", tidied("", both))
        assertEquals("", tidied("  ", both))
        // A line that is begun gets no other one behind it.
        assertEquals("a\n    ", tidied("a\n    ", both, spared = setOf(1)))
        assertEquals("a ", tidied("a ", FileStyle()))
    }

    @Test
    fun whatSavingChangesIsNoStepOfItsOwn() {
        val document = Document("one \ntwo")
        document.setCaret(8)
        document.type("!")
        document.tidy(FileStyle(trimsLines = true, endsWithLineBreak = true).tidy(document.rope))
        assertEquals("one\ntwo!\n", document.rope.toString())
        assertEquals(8, document.primary.head, "the caret stays in front of the new line")
        document.undo()
        assertEquals("one \ntwo", document.rope.toString())
        document.redo()
        assertEquals("one\ntwo!\n", document.rope.toString())
    }

    @Test
    fun theFirstLineOfANewFileEndsAsTheProjectWants() {
        val document = Document("")
        document.firstLineBreak = "\r\n"
        document.type("a")
        document.newline()
        document.type("b")
        assertEquals("a\r\nb", document.rope.toString())
        val other = Document("a\n")
        other.firstLineBreak = "\r\n"
        other.setCaret(1)
        other.newline()
        assertEquals("a\n\n", other.rope.toString(), "a file keeps the ends it has")
    }
}

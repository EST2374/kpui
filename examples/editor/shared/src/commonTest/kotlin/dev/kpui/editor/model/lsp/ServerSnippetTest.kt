package dev.kpui.editor.model.lsp

import kotlin.test.Test
import kotlin.test.assertEquals

class ServerSnippetTest {
    // The text with its places in brackets and `^` where the caret ends.
    private fun shown(snippet: String, indent: String = "", lineBreak: String = "\n"): String {
        val made = ServerSnippet.expand(snippet, indent, "  ", lineBreak)
        val marks = made.stops.flatMap { listOf(it.first to "[", it.last + 1 to "]") } + (made.end to "^")
        val out = StringBuilder(made.text)
        for ((at, mark) in marks.withIndex().sortedWith(compareBy({ -it.value.first }, { -it.index })).map { it.value }) out.insert(at, mark)
        return out.toString()
    }

    @Test
    fun placesAreVisitedByTheirNumberAndTheCaretEndsAtZero() {
        assertEquals("color: ^;", shown("color: \$0;"))
        assertEquals("class=\"[]\"^", shown("class=\"\$1\"\$0"))
        assertEquals("text^", shown("text"))
        val two = ServerSnippet.expand("\${2:b} \${1:first}")
        assertEquals("b first", two.text)
        assertEquals(listOf(2..6, 0..0), two.stops)
    }

    @Test
    fun namesChoicesAndPlacesInPlacesAreWrittenOut() {
        assertEquals("[red]^", shown("\${1|red,green,blue|}"))
        assertEquals("[a,b]^", shown("\${1|a\\,b,c|}"))
        assertEquals("[from [x] on]^", shown("\${1:from \${2:x} on}"))
        assertEquals("url([])^", shown("url(\${1})"))
        // The end has something in it: it is chosen last.
        assertEquals("a [value]^", shown("a \${0:value}"))
        assertEquals("[name] = name^", shown("\${1:name} = \$1"))
    }

    @Test
    fun whatIsNoPlaceStaysAsItIsWritten() {
        assertEquals("cost \$5 }^", shown("cost \\$5 \\}"))
        assertEquals("a } b$^", shown("a } b$"))
        assertEquals("$(date) \${^", shown("$(date) \${"))
        assertEquals("[never closed]^", shown("\${1:never closed"))
        // A variable the editor does not know leaves what stands for it, or nothing.
        assertEquals("page here^", shown("page\${TM_FILENAME/(.*)/$1/} \${TM_SELECTED_TEXT:here}\$TM_LINE"))
    }

    @Test
    fun linesFollowTheIndentationAndTheLineBreaksOfTheFile() {
        assertEquals("a {\r\n      []\r\n    }^", shown("a {\n\t\$1\n}", indent = "    ", lineBreak = "\r\n"))
        assertEquals("a\n b^", shown("a\r\nb", indent = " "))
    }
}

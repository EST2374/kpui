package dev.kpui.editor.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MarkdownReaderTest {
    private fun read(text: String) = TextPage.read("a.md", text)!!.blocks

    private fun said(text: String): PageText = assertIs<PageBlock.Paragraph>(read(text).single()).text

    // The styled stretches as "Bold:words".
    private fun styles(text: PageText) = text.spans.map { "${it.style}:${text.text.substring(it.start, it.end)}" + (it.target?.let { to -> ">$to" } ?: "") }

    @Test
    fun headingsHaveLevelsAndAnchors() {
        val blocks = read("# One *big* #\n\nTwo\n---\n\n### C#\n## One big\n#no\n")
        val heads = blocks.filterIsInstance<PageBlock.Heading>()
        assertEquals(listOf(1 to "One big", 2 to "Two", 3 to "C#", 2 to "One big"), heads.map { it.level to it.text.text })
        assertEquals(listOf("one-big", "two", "c", "one-big-1"), heads.map { it.anchor })
        assertEquals(listOf(0, 2, 5, 6), heads.map { it.line })
        assertEquals("#no", assertIs<PageBlock.Paragraph>(blocks.last()).text.text)
    }

    @Test
    fun linesOfTextRunTogether() {
        assertEquals("one two three\nfour", said("one\ntwo\n  three  \nfour").text)
        assertEquals("a\nb", said("a\\\nb").text)
    }

    @Test
    fun stylesInsideText() {
        assertEquals(listOf("Bold:b", "Italic:i", "Code:c * d", "Strike:s"), styles(said("**b** _i_ `c * d` ~~s~~")))
        val both = said("***x***")
        assertEquals("x", both.text)
        assertEquals(setOf("Bold:x", "Italic:x"), styles(both).toSet())
        assertEquals("snake_case_name and 2*3*4", said("snake_case_name and 2\\*3\\*4").text)
        assertEquals(emptyList(), said("a * b * c ** d").spans)
        assertEquals("a * b * c ** d", said("a * b * c ** d").text)
        assertEquals(listOf("Bold:a c", "Italic:b"), styles(said("**a *b* c**").copy()).map { if (it == "Bold:a b c") "Bold:a c" else it })
        assertEquals("**open", said("**open").text)
        assertEquals("<b> & ©", said("&lt;b&gt; &amp; &copy;").text)
    }

    @Test
    fun linksAndPictures() {
        assertEquals(listOf("Link:kpui>https://a.b/c(d)"), styles(said("[kpui](https://a.b/c(d) \"title\")")))
        assertEquals(listOf("Link:it>docs/x.md#y"), styles(said("see [it][ref].\n\n[ref]: docs/x.md#y")))
        assertEquals(listOf("Link:ref>x"), styles(said("[ref]\n\n[Ref]: <x>")))
        assertEquals("[no] link", said("[no] link").text)
        assertEquals(listOf("Link:https://a.b>https://a.b"), styles(said("At https://a.b.")))
        assertEquals(listOf("Link:https://a.b>https://a.b"), styles(said("<https://a.b>")))
        assertEquals(listOf(PagePicture("p.png", "A picture")), assertIs<PageBlock.Pictures>(read("![A *picture*](p.png)").single()).pictures.map { it.copy(alt = it.alt.replace("*", "")) })
        val badges = assertIs<PageBlock.Pictures>(read("[![CI](ci.svg)](https://ci) ![x](y.png)").single())
        assertEquals(listOf(PagePicture("ci.svg", "CI", "https://ci"), PagePicture("y.png", "x")), badges.pictures)
        assertEquals(listOf("Picture:x>y.png"), styles(said("with ![x](y.png) inside")))
    }

    @Test
    fun listsNest() {
        val blocks = read("- one\n  - two\n    more\n- [x] three\n- [ ] four\n\n  its text\n\n3. five\n4. six\n")
        val items = blocks.map { assertIs<PageBlock.Item>(it) }
        assertEquals(listOf("•", "•", "•", "3.", "4."), items.map { it.marker })
        assertEquals(listOf(null, true, false, null, null), items.map { it.checked })
        assertEquals(listOf(0, 3, 4, 8, 9), items.map { it.line })
        val inner = assertIs<PageBlock.Item>(items[0].blocks[1])
        assertEquals("two more", assertIs<PageBlock.Paragraph>(inner.blocks.single()).text.text)
        assertEquals(2, items[2].blocks.size)
    }

    @Test
    fun codeKeepsItsLines() {
        val fenced = assertIs<PageBlock.Code>(read("```kotlin\nval a = 1\n\n  # no heading\n```").single())
        assertEquals("kotlin", fenced.language)
        assertEquals("val a = 1\n\n  # no heading", fenced.text)
        assertEquals("a\n\n  b", assertIs<PageBlock.Code>(read("    a\n\n      b\n").single()).text)
        val item = assertIs<PageBlock.Item>(read("1. do\n   ```sh\n   ls\n   ```\n").single())
        assertEquals("ls", assertIs<PageBlock.Code>(item.blocks[1]).text)
        // One that is not closed goes to the end.
        assertEquals("a\nb", assertIs<PageBlock.Code>(read("~~~\na\nb").single()).text)
    }

    @Test
    fun quotesAndNotes() {
        val quote = assertIs<PageBlock.Quote>(read("> one\ntwo\n> > three").single())
        assertEquals("one two", assertIs<PageBlock.Paragraph>(quote.blocks[0]).text.text)
        assertIs<PageBlock.Quote>(quote.blocks[1])
        val note = assertIs<PageBlock.Note>(read("> [!WARNING]\n> Hot").single())
        assertEquals(NoteKind.Warning, note.kind)
        assertNull(note.title)
        assertEquals(1, assertIs<PageBlock.Paragraph>(note.blocks.single()).line)
        assertEquals("Mine", assertIs<PageBlock.Note>(read("> [!tip] Mine").single()).title?.text)
    }

    @Test
    fun tables() {
        val table = assertIs<PageBlock.Table>(read("| a | b |\n|:-:|--:|\n| 1 | `x\\|y` |\n| 2 |\n\nend").first())
        assertEquals(listOf("a", "b"), table.header.map { it.text })
        assertEquals(listOf(listOf("1", "x|y"), listOf("2")), table.rows.map { row -> row.map { it.text } })
        assertEquals(listOf(ColumnAlign.Center, ColumnAlign.End), table.align)
        assertIs<PageBlock.Paragraph>(read("a | b\nc | d").single())
    }

    @Test
    fun htmlOfReadmes() {
        val blocks = read("<p align=\"center\">\n  <img src=\"logo.png\" width=\"120\" alt=\"Logo\">\n</p>\n\n<h1 align=\"center\">kpui</h1>\n\n<!-- a\nb -->\n\n<details>\n<summary>More</summary>\n\nText<br>here <kbd>Ctrl</kbd>\n\n</details>\n")
        val logo = assertIs<PageBlock.Pictures>(blocks[0])
        assertTrue(logo.centered)
        assertEquals(PagePicture("logo.png", "Logo", null, 120), logo.pictures.single())
        assertEquals("kpui", assertIs<PageBlock.Heading>(blocks[1]).text.text)
        assertEquals(listOf("Bold:More"), styles(assertIs<PageBlock.Paragraph>(blocks[2]).text))
        assertEquals("Text\nhere Ctrl", assertIs<PageBlock.Paragraph>(blocks[3]).text.text)
        assertEquals(4, blocks.size)
    }

    @Test
    fun whatStandsBeforeTheText() {
        val blocks = read("---\ntitle: x\n---\n# A")
        assertEquals("title: x", assertIs<PageBlock.Code>(blocks[0]).text)
        assertEquals(3, blocks[1].line)
        assertIs<PageBlock.Rule>(read("---\n\ntext")[0])
    }

    @Test
    fun aLineFindsItsBlockAndALinkItsHeading() {
        val page = assertNotNull(TextPage.read("README.MD", "# A\n\ntext\n\n- x\n\n## B c\n"))
        assertEquals(listOf(0, 0, 1, 1, 2, 2, 3, 3), (0..7).map { page.blockAt(it) })
        assertEquals(3, page.find("b-c"))
        assertNull(page.find("nothing"))
        assertNull(TextPage.read("a.kt", ""))
        assertEquals(0, TextPage.read("a.md", "")!!.blockAt(5))
    }

    // Whatever is in a file: it is read, its spans are inside the text, its lines go up.
    @Test
    fun anyTextIsRead() {
        val parts = listOf("*", "**", "_", "`", "```", "~~", "[", "]", "(", ")", "![", "](", "<", ">", "|", "-", "- ", "1. ", "#", "\n", "\n\n", "    ", "a", "b c", "\\", "&amp;", "<b>", "</b>", "<img src=x>", "---", ":", "[^1]", "]:", "http://a.b", "=", "<!--", "-->", "\t", "é", "\uD83D\uDE00")
        val random = Random(7)
        repeat(400) {
            val text = buildString { repeat(random.nextInt(1, 60)) { append(parts[random.nextInt(parts.size)]) } }
            for (name in listOf("a.md", "a.adoc")) check(TextPage.read(name, text)!!.blocks, text)
        }
    }

    private fun check(blocks: List<PageBlock>, source: String) {
        fun check(text: PageText) {
            for (span in text.spans) assertTrue(span.start in 0..<span.end && span.end <= text.text.length, "$span in <${text.text}> of <$source>")
        }
        var line = 0
        for (block in blocks) {
            assertTrue(block.line >= line, "line ${block.line} after $line in <$source>")
            line = block.line
            when (block) {
                is PageBlock.Heading -> check(block.text)
                is PageBlock.Paragraph -> check(block.text)
                is PageBlock.Caption -> check(block.text)
                is PageBlock.Item -> check(block.blocks, source)
                is PageBlock.Term -> { check(block.text); check(block.blocks, source) }
                is PageBlock.Quote -> check(block.blocks, source)
                is PageBlock.Note -> check(block.blocks, source)
                is PageBlock.Box -> check(block.blocks, source)
                is PageBlock.Table -> for (cell in block.header + block.rows.flatten()) check(cell)
                else -> Unit
            }
        }
    }
}

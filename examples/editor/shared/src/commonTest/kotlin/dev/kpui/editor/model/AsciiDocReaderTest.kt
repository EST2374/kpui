package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AsciiDocReaderTest {
    private fun read(text: String) = TextPage.read("a.adoc", text)!!.blocks

    private fun said(text: String): PageText = assertIs<PageBlock.Paragraph>(read(text).single()).text

    private fun styles(text: PageText) = text.spans.map { "${it.style}:${text.text.substring(it.start, it.end)}" + (it.target?.let { to -> ">$to" } ?: "") }

    @Test
    fun theTitleAndItsAttributes() {
        val blocks = read("= The {what}\nMe <me@x.y>\nv1.0\n:what: Guide\n:url: https://a.b\n\nSee {url}[here] and {unknown}.\n\n== First part\n\n[[own]]\n=== Second\n")
        val title = assertIs<PageBlock.Heading>(blocks[0])
        assertEquals("The Guide" to 1, title.text.text to title.level)
        val text = assertIs<PageBlock.Paragraph>(blocks[2]).text
        assertEquals("See here and {unknown}.", text.text)
        assertEquals(listOf("Link:here>https://a.b"), styles(text))
        assertEquals("_first_part", assertIs<PageBlock.Heading>(blocks[3]).anchor)
        assertEquals("own" to 11, assertIs<PageBlock.Heading>(blocks[4]).let { it.anchor to it.line })
    }

    @Test
    fun stylesInsideText() {
        val text = said("*b* _i_ `c` #m# **x**y a*b*c 2 * 3 * 4")
        assertEquals("b i c m xy a*b*c 2 * 3 * 4", text.text)
        assertEquals(listOf("Bold:b", "Italic:i", "Code:c", "Highlight:m", "Bold:x"), styles(text))
        assertEquals("x² H₂O “so” it’s — a→b", said("x^2^ H~2~O \"`so`\" it's -- a->b").text)
        assertEquals("a_b {no} *plain*", said("a_b \\{no} +*plain*+").text)
        assertEquals("one\ntwo three", said("one +\ntwo\nthree").text)
    }

    @Test
    fun linksAndMacros() {
        assertEquals(listOf("Link:kpui>https://a.b", "Link:x.adoc>x.adoc", "Link:the part>#_part", "Link:part>#_part"), styles(said("https://a.b[kpui] link:x.adoc[] <<_part,the part>> <<_part>>")))
        assertEquals("Press Ctrl+S in File › Save", said("Press kbd:[Ctrl+S] in menu:File[Save]").text)
        assertEquals("word (said so) end", said("word footnote:[said so] end").text.replace("  ", " "))
        val picture = assertIs<PageBlock.Pictures>(read(":imagesdir: img\n\nimage::a.png[A thing,200]").single())
        assertEquals(PagePicture("img/a.png", "A thing", null, 200), picture.pictures.single())
        assertEquals(listOf("Link:part.adoc>part.adoc"), styles(said("include::part.adoc[]")))
    }

    @Test
    fun lists() {
        val blocks = read("* one\n** two\n* three\n+\n----\ncode\n----\n* [x] done\n\n//-\n. first\n. second\n\n//-\nCPU:: The brain\nRAM::\n  Forgets\n")
        assertEquals(listOf("•", "•", "•", "1.", "2."), blocks.filterIsInstance<PageBlock.Item>().map { it.marker })
        assertEquals("two", assertIs<PageBlock.Paragraph>(assertIs<PageBlock.Item>(assertIs<PageBlock.Item>(blocks[0]).blocks[1]).blocks.single()).text.text)
        assertEquals("code", assertIs<PageBlock.Code>(assertIs<PageBlock.Item>(blocks[1]).blocks[1]).text)
        assertEquals(true, assertIs<PageBlock.Item>(blocks[2]).checked)
        val terms = blocks.filterIsInstance<PageBlock.Term>()
        assertEquals(listOf("CPU", "RAM"), terms.map { it.text.text })
        assertEquals("Forgets", assertIs<PageBlock.Paragraph>(terms[1].blocks.single()).text.text)
    }

    @Test
    fun delimitedBlocks() {
        val blocks = read(".Name\n[source,kotlin]\n----\nval a = 1 // <1>\n----\n<1> One\n\nNOTE: Mind it\n\n[WARNING]\n.Hot\n====\nBurns\n\n* you\n====\n\n[quote,Someone,A book]\n____\nWords\n____\n\n****\nBeside\n****\n\n....\n= as it is\n....\n\n////\nhidden\n////\n'''\n")
        assertEquals("Name", assertIs<PageBlock.Caption>(blocks[0]).text.text)
        assertEquals("kotlin", assertIs<PageBlock.Code>(blocks[1]).language)
        assertEquals("1", assertIs<PageBlock.Item>(blocks[2]).marker)
        assertEquals("Mind it", assertIs<PageBlock.Paragraph>(assertIs<PageBlock.Note>(blocks[3]).blocks.single()).text.text)
        val warning = assertIs<PageBlock.Note>(blocks[4])
        assertEquals(NoteKind.Warning to "Hot", warning.kind to warning.title?.text)
        assertEquals(2, warning.blocks.size)
        assertEquals("Someone, A book", assertIs<PageBlock.Quote>(blocks[5]).by.text)
        assertIs<PageBlock.Box>(blocks[6])
        assertEquals("= as it is", assertIs<PageBlock.Code>(blocks[7]).text)
        assertIs<PageBlock.Rule>(blocks[8])
        assertEquals(9, blocks.size)
    }

    @Test
    fun tables() {
        val table = assertIs<PageBlock.Table>(read("[cols=\"1,^2\"]\n|===\n|Key |Does\n\n|a\n|b\nmore\n2+|both\n|===").single())
        // The first line alone, with an empty one behind it, is the header.
        assertEquals(listOf("Key", "Does"), table.header.map { it.text })
        val named = assertIs<PageBlock.Table>(read("[%header,cols=\"1,^2\"]\n|===\n|Key |Does\n|a |b\n|===").single())
        assertEquals(listOf("Key", "Does"), named.header.map { it.text })
        assertEquals(listOf(ColumnAlign.Start, ColumnAlign.Center), named.align)
        val plain = assertIs<PageBlock.Table>(read("|===\n|Key |Does\n\n|a |b\n\n|c\n|d\n|===").single())
        assertEquals(listOf("Key", "Does"), plain.header.map { it.text })
        assertEquals(listOf(listOf("a", "b"), listOf("c", "d")), plain.rows.map { row -> row.map { it.text } })
        assertEquals(listOf("both", ""), table.rows.last().map { it.text })
    }

    @Test
    fun conditions() {
        val blocks = read(":a:\nifdef::a[]\nyes\nendif::[]\nifndef::a[]\nno\n\nifdef::a[]\nno\nendif::[]\nendif::[]\nifdef::b[no]\n")
        assertEquals("yes", assertIs<PageBlock.Paragraph>(blocks.single()).text.text)
        assertTrue(read("ifdef::a[]\n").isEmpty())
        assertNull(read("ifdef::x[]\nhidden").firstOrNull())
    }
}

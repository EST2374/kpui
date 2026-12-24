package dev.kpui.examples.apps

import dev.kpui.examples.apps.notes.markdown.MdBlock
import dev.kpui.examples.apps.notes.markdown.Markdown
import dev.kpui.examples.apps.notes.markdown.NoteText
import dev.kpui.examples.apps.notes.markdown.Slides
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

/**
 * Notes that nobody writes by hand, but that arrive: pasted from a page, shared from another app,
 * synced from a folder. A line of thousands of one mark ended the app (the patterns that told
 * the lines went one call deeper with every mark) or held it up for seconds.
 */
class NotesLongLinesTest {
    private val pieces = listOf("- ", "-", "* ", "_ ", "> ", ">", "# ", "| - ", "|-", "-|", ":-:|", " ", "[", "`", "~", "~~a", "**", "- [ ] ", "> - [ ] ")

    @Test
    fun aLineOfOneMarkThirtyThousandTimesIsReadAtOnce() {
        var id = 0
        val took = measureTime {
            for (piece in pieces) {
                val line = piece.repeat(30_000 / piece.length)
                for (text in listOf(line, "a\n$line\nb", "| a | b |\n$line\n| c | d |", "- [ ] x\n$line", "$line x")) {
                    Markdown.parse(text)
                    Markdown.toggleItem(text, 0)
                    Markdown.toggleItem(text, 1)
                    Markdown.tableOf(text)
                    Markdown.plain(text)
                    NoteText.preview(text, 5)
                    NoteText.blocks(text) { id++ }
                    NoteText.listEnter(text, text.length, text.length)
                    Slides.of("Title", text)
                }
            }
        }
        // A phone takes a tenth of a second for all of it; before, one of these lines alone took nine.
        assertTrue(took < 20.seconds, "took $took")
    }

    @Test
    fun rulesAreToldAsBefore() {
        for (line in listOf("---", "***", "___", "- - -", " * * *", "   _\t_ _  ", "-----", "- -\t-")) {
            assertIs<MdBlock.Rule>(Markdown.parse(line).single(), "'$line'")
        }
        for (line in listOf("--", "- -", "-*-", "--- a", "    ---", "a---", "")) {
            assertFalse(Markdown.parse(line).any { it is MdBlock.Rule }, "'$line'")
        }
        // In a list, Enter after three dashes is no new entry; a tab between them makes them one.
        assertEquals(null, NoteText.listEnter("- - -", 5, 5))
        assertEquals("\n- ", NoteText.listEnter("- -\t-", 5, 5)?.replacement)
    }

    @Test
    fun theLineUnderATablesHeaderIsToldAsBefore() {
        for (divider in listOf("|---|---|", "---|---", "| :-- | --: |", " |:-:|-| ", "-|-", "- | -\t", "|-|-|")) {
            assertIs<MdBlock.Table>(Markdown.parse("| a | b |\n$divider\n| c | d |").single(), "'$divider'")
        }
        for (divider in listOf("|---||---|", "| : - |", "|--- x|", "| --:: |", "||", "| |", ":|:")) {
            assertFalse(Markdown.parse("| a | b |\n$divider\n| c | d |").any { it is MdBlock.Table }, "'$divider'")
        }
    }

    @Test
    fun anItemIsTickedBehindAnyMarksOfQuotes() {
        assertEquals("- [x] a", Markdown.toggleItem("- [ ] a", 0))
        assertEquals("> > * [ ] a", Markdown.toggleItem("> > * [X] a", 0))
        assertEquals(">>\t+  [x]", Markdown.toggleItem(">>\t+  [ ]", 0))
        for (line in listOf("-[ ] a", "- [  ] a", "- [y] a", "a - [ ] b", "- [ ", "> [ ] a")) {
            assertEquals(line, Markdown.toggleItem(line, 0), "'$line'")
        }
    }

    @Test
    fun aPreviewLeavesOutTheMarksAsBefore() {
        fun shown(text: String) = NoteText.preview(text, 9).map { it.text }
        assertEquals(listOf("Title", "quoted", "deep", "seven ####### hashes"), shown("## Title\n> quoted\n> - # deep\nseven ####### hashes"))
        assertEquals(listOf("####### x", "#x", "-x"), shown("####### x\n#x\n-x"))
        assertEquals(listOf("a  ·  b", "c"), shown("|a | b|\n|---|:-:|\n- - -\n*_-\n```kotlin\n~~~\n : -| \nc"))
        assertEquals(listOf(":  ·  :", "_*", "x"), shown(": | :\n- -\n_*\n- x"))
    }

    @Test
    fun quotesInEachOtherAreQuotesAsFarAsAnyoneNestsThem() {
        var block = Markdown.parse("> ".repeat(12) + "inside").single()
        repeat(11) { block = assertIs<MdBlock.Quote>(block).blocks.single() }
        val text = assertIs<MdBlock.Quote>(block).blocks.single()
        assertIs<MdBlock.Paragraph>(text)
        // Bold in italics in a link in a highlight still reads as that.
        val span = Markdown.inline("==[***a***](https://kpui.dev)==").single()
        assertTrue(span.highlight && span.bold && span.italic && span.link == "https://kpui.dev" && span.text == "a", "$span")
    }

    @Test
    fun ticksCloseWhatTheLongestRunAfterThemCan() {
        fun read(text: String) = Markdown.inline(text).joinToString("|") { (if (it.code) "code:" else "") + it.text }
        assertEquals("code:a", read("``a``"))
        assertEquals("`|code:a", read("``a`"))
        assertEquals("``|code:a|b``", read("````a``b``"))
        assertEquals("```a b", read("```a b"))
        assertEquals("code:a ` b", read("``a ` b``"))
    }

    @Test
    fun aLinkInBracketsThatDoNotCloseIsFound() {
        val spans = Markdown.inline("[".repeat(50) + "[kpui](https://kpui.dev) ] [x]")
        assertEquals("https://kpui.dev", spans.single { it.link != null }.link)
        assertEquals("[".repeat(50) + "kpui ] [x]", spans.joinToString("") { it.text })
    }
}

package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals

class TagsTest {
    // [before] is the text with `|` at the caret, where its last character was just typed; the
    // result is the text with what is added, the caret where it is then.
    private fun typed(name: String, before: String): String {
        val at = before.indexOf('|')
        val rope = Rope.of(before.removeRange(at, at + 1))
        val lines = Highlighter(rope, Tokenizer.forFile(name))
        val text = rope.toString()
        val edit = (if (text[at - 1] == '>') Tags.endOf(rope, lines, at) else Tags.nameAt(rope, lines, at)) ?: return before
        val added = if (text[at - 1] == '>') "|" + edit.text else edit.text + "|"
        return text.substring(0, at) + added + text.substring(edit.end)
    }

    @Test
    fun aTagGetsItsEnd() {
        assertEquals("<div>|</div>", typed("a.html", "<div>|"))
        assertEquals("<div class=\"a>b\">|</div>", typed("a.html", "<div class=\"a>b\">|"))
        assertEquals("<a\n  href=\"x\"\n>|</a>", typed("a.html", "<a\n  href=\"x\"\n>|"))
        assertEquals("<my-app:x.y>|</my-app:x.y>", typed("a.xml", "<my-app:x.y>|"))
        assertEquals("<ul>\n  <li>|</li>\n</ul>", typed("a.html", "<ul>\n  <li>|\n</ul>"))
        assertEquals("<br>|</br>", typed("a.xml", "<br>|"))
        assertEquals("return <Box a={() => 1}>|</Box>", typed("a.tsx", "return <Box a={() => 1}>|"))
        assertEquals("return (\n  <Box\n    a={() => 1}\n    b=\"c\"\n  >|</Box>\n)", typed("a.jsx", "return (\n  <Box\n    a={() => 1}\n    b=\"c\"\n  >|\n)"))
        assertEquals("return <>|</>", typed("a.tsx", "return <>|"))
    }

    @Test
    fun nothingIsAddedWhereNothingIsMissing() {
        for (text in listOf("<br>|", "<IMG src=a>|", "</div>|", "<br/>|", "a > b >|", "<!-- <b>|", "<!DOCTYPE html>|", "<p title=\"<b>|\"")) {
            assertEquals(text, typed("a.html", text))
        }
        assertEquals("<?xml version=\"1.0\"?>|", typed("a.xml", "<?xml version=\"1.0\"?>|"))
        assertEquals("<div>|</div>", typed("a.html", "<div>|</div>"), "it has one already")
        assertEquals("<DIV>|a</div>", typed("a.html", "<DIV>|a</div>"))
        assertEquals("<div>\n<div>|</div>\n</div>", typed("a.html", "<div>\n<div>|\n</div>".replace("|\n", "|</div>\n")))
        for (text in listOf("if (a > b >|", "const a: List<T>|", "const f = <T,>|(x: T) => x", "const f = <T extends X>|(x: T) => x", "x = \"<b>|\"", "() =>|")) {
            assertEquals(text, typed("a.tsx", text))
        }
        assertEquals("List<String>|", typed("A.kt", "List<String>|"))
        assertEquals("a = <T>|", typed("a.ts", "a = <T>|"))
    }

    @Test
    fun aNewElementInAnotherOfItsNameGetsItsOwnEnd() {
        assertEquals("<div>\n<div>|</div>\n</div>", typed("a.html", "<div>\n<div>|\n</div>"))
        assertEquals("<div>|</div><div></div>", typed("a.html", "<div>|<div></div>"))
    }

    @Test
    fun aClosingTagGetsTheNameOfWhatIsOpen() {
        assertEquals("<div><b>x</b></div>|", typed("a.html", "<div><b>x</b></|"))
        assertEquals("<div><b>x</b>|", typed("a.html", "<div><b>x</|"))
        assertEquals("<div><br></div>|", typed("a.html", "<div><br></|"))
        assertEquals("<ul><li>a<li>b</ul>\n</|", typed("a.html", "<ul><li>a<li>b</ul>\n</|"), "in none")
        assertEquals("<div>\n</div|>", typed("a.html", "<div>\n</|>"))
        assertEquals("<div></|div>", typed("a.html", "<div></|div>"), "a name is there")
        assertEquals("<li>a</li>|</ul>", typed("a.html", "<li>a</|</li></ul>"), "its end was there")
        assertEquals("<p>a</p>|\n<p>b</p>", typed("a.html", "<p>a</|\n<p>b</p>"))
        assertEquals("<a>1 / 2 /|", typed("a.html", "<a>1 / 2 /|"))
        assertEquals("<p title=\"</|", typed("a.html", "<p title=\"</|"))
        assertEquals("return <Box><Row a={<i/>}/></Box>|", typed("a.tsx", "return <Box><Row a={<i/>}/></|"))
        assertEquals("return <>a</>|", typed("a.tsx", "return <>a</|"))
        assertEquals("<script>\nlet a = 1\n</script>|", typed("a.html", "<script>\nlet a = 1\n</|"))
    }

    // [before] has `[` and `]` around what is replaced by [text]; the result with the other tag's name changed too.
    private fun renamed(name: String, before: String, text: String): String {
        val start = before.indexOf('[')
        val end = before.indexOf(']') - 1
        val document = Document(Rope.of(before.replace("[", "").replace("]", "")))
        document.goesWith = { Tags.twinOf(document.rope, Highlighter(document.rope, Tokenizer.forFile(name)), it) }
        document.select(start, end)
        if (text.isEmpty()) document.backspace() else document.type(text)
        assertEquals(document.primary.head, document.primary.anchor)
        val out = document.rope.toString()
        return out.substring(0, document.primary.head) + "|" + out.substring(document.primary.head)
    }

    @Test
    fun bothNamesOfAnElementChange() {
        assertEquals("<divs|><div></div></divs>", renamed("a.html", "<div[]><div></div></div>", "s"))
        assertEquals("<div><p|></p></div>", renamed("a.html", "<div><[div]></div></div>", "p"))
        assertEquals("<section class=\"a\">\n  <br>\n  x\n</section|>", renamed("a.html", "<div class=\"a\">\n  <br>\n  x\n</[div]>", "section"))
        assertEquals("<a:|c><b/></a:c>", renamed("a.xml", "<a:[b]c><b/></a:bc>", ""))
        assertEquals("return <Bo|><Box/>{a.map(i => <Box key={i}></Box>)}</Bo>", renamed("a.tsx", "return <Bo[x]><Box/>{a.map(i => <Box key={i}></Box>)}</Box>", ""))
        // All of the name goes, and another comes.
        assertEquals("<|>x</>", renamed("a.html", "<[b]>x</b>", ""))
        assertEquals("return <i|>x</i>", renamed("a.tsx", "return <[]>x</>", "i"))
    }

    @Test
    fun anotherNameInPlaceOfOneThatIsGone() {
        for (name in listOf("a.html", "a.xml", "a.jsx")) {
            val document = Document(Rope.of("<b><p class=\"a\">x</p></b>"))
            val twins = TwinTags()
            document.goesWith = { twins.of(document.rope, Highlighter(document.rope, Tokenizer.forFile(name)), it) }
            document.setCaret(5)
            document.backspace()
            assertEquals("<b>< class=\"a\">x</></b>", document.rope.toString(), name)
            document.type("q")
            document.type("1")
            assertEquals("<b><q1 class=\"a\">x</q1></b>", document.rope.toString(), name)
            // From the other end.
            document.setCaret(document.rope.toString().indexOf("</q1") + 4)
            document.backspace()
            document.backspace()
            document.type("li")
            assertEquals("<b><li class=\"a\">x</li></b>", document.rope.toString(), name)
            assertEquals(document.rope.toString().indexOf("</li") + 4, document.primary.head)
            // What is typed elsewhere meanwhile, or is no name, changes that place alone.
            document.deleteWordLeft()
            document.type(" ")
            assertEquals("<b>< class=\"a\">x</ ></b>", document.rope.toString(), name)
        }
    }

    @Test
    fun whatIsNoNameChangesOneTagOnly() {
        assertEquals("<div |></div>", renamed("a.html", "<div[]></div>", " "))
        assertEquals("<|></div>", renamed("a.html", "<[div class=\"a\"]></div>", ""))
        assertEquals("<div a|></div>", renamed("a.html", "<div []></div>", "a"))
        assertEquals("<div>a|</div>", renamed("a.html", "<div>[]</div>", "a"))
        // The other is missing, or called otherwise.
        assertEquals("<divs|><p></p>", renamed("a.html", "<div[]><p></p>", "s"))
        assertEquals("<DIVs|></div>", renamed("a.html", "<DIV[]></div>", "s"))
        assertEquals("<brs|></p>", renamed("a.html", "<br[]></p>", "s"))
        // Nothing else has tags, nor a comment.
        assertEquals("<!-- <bs|></b> -->", renamed("a.html", "<!-- <b[]></b> -->", "s"))
        assertEquals("List<As|>", renamed("a.kt", "List<A[]>", "s"))
    }
}

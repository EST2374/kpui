package dev.kpui.editor.model

import dev.kpui.editor.model.language.DiffTokenizer
import dev.kpui.editor.model.language.Languages
import dev.kpui.editor.model.language.MakeTokenizer
import dev.kpui.editor.model.language.PhpTokenizer
import dev.kpui.editor.model.language.TexTokenizer
import dev.kpui.editor.svg.VectorPicture
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Lines as long as those of a minified file; on the JVM alone, since a browser's tests may not take that long. */
class LongLinesTest {
    // A minified file is one line: what costs a line its square would stand still here.
    @Test
    fun longLinesCostTheirLength() {
        val all = listOf(
            ScriptTokenizer.JavaScript, ScriptTokenizer.TypeScript, ScriptTokenizer.TypeScriptTags, StyleTokenizer.Css, StyleTokenizer.Scss, MarkupTokenizer.Html, MarkupTokenizer.Xml, PythonTokenizer,
            ShellTokenizer.Posix, ShellTokenizer.Fish, SqlTokenizer, JsonTokenizer, YamlTokenizer, ConfigTokenizer.Toml, ConfigTokenizer.Properties,
            ConfigTokenizer.Lines, DockerTokenizer, MarkdownTokenizer, AsciiDocTokenizer,
            PhpTokenizer, MakeTokenizer, DiffTokenizer, TexTokenizer,
        ) + Languages.all.map { Languages.of(it) }
        val pieces = listOf("a", " ", "(", "{", "}", "[", "<", "</", "&", "\"", "'", "`", "/", "/=a ", "\${", "f\"{", "f\"{\" ", "f\"{x:", "# ", ": ", "a:", "](", "``a", "<a ", "<script>", "- ", "x=", "\\", "*", "'a {", ";a:", "\"#{", "$(", "<<A", "%w[", "s/", "(*", "{-", "\\begin{")
        for (tokenizer in all) for (piece in pieces) {
            val line = piece.repeat(60_000 / piece.length)
            var tokens = Tokens()
            val took = millis(1_000) {
                tokens = Tokens()
                tokenizer.tokenize(line, 0, tokens)
            }
            assertTrue(took < 1_000, "$tokenizer took $took ms for \"$piece\"")
            var at = 0
            for (i in 0 until tokens.count) {
                assertEquals(at, tokens.start(i), "a gap for \"$piece\"")
                at = tokens.end(i)
            }
            assertEquals(line.length, at)
        }
    }

    // What a page is made of, on one line and on a line each: a text of any shape takes the time of its length.
    @Test
    fun longPagesCostTheirLength() {
        val pieces = listOf(
            "a", "*", "**a ", "*a ", "_a", "`", "``a ", "~~a", "[", "[a](b) ", "[a](", "![", "](", "<", "<b>", "<a ", "<!--", "&", "&a", "> ", ">", "- ", "- a", "  - a", "1. a", "* a", "** a",
            "#", "# a", "|", "|a", "|===", "```", "----", "====", "--", "a::", "a:: ", "::", "+", "+a ", "\"`", "^", "^a", "~", "<<", "<<a,", "[[", "[.a]#", "(((", "{a}", "{", "http://a", "link:a[", "footnote:[a ", "[^", "[^a]: b",
            ":a: {a}{a}", "NOTE: ", "a\\", "\\", "ifdef::a[]", "endif::[]", ".a", "[a]", "<1> ", "a | b", "--- | ---",
        )
        val slow = ArrayList<String>()
        for (name in listOf("a.md", "a.adoc")) for (piece in pieces) for (between in listOf("", "\n", "\n\n")) {
            val text = (piece + between).repeat(60_000 / (piece.length + between.length))
            // What grows with the square of the length takes many seconds here; a full CI runner took over 700 ms for a good one.
            val took = millis(2_000) { TextPage.read(name, text) }
            if (took >= 2_000) slow.add("$name took $took ms for \"$piece\" + \"${between.replace("\n", "\\n")}\"")
        }
        assertEquals(emptyList(), slow)
    }

    // A picture is read again with every pause in the typing, and a short one can ask for millions of shapes.
    @Test
    fun picturesCostWhatTheirFileDoes() {
        fun svg(inside: String) = "<svg viewBox=\"0 0 100 100\">$inside</svg>"
        val pieces = listOf(
            "<", "<a", "<a ", "<g>", "<g a", "<g a=", "<g a=\"\"", "a ", "=", "&", "&a;", "<!--", "<![CDATA[", "</g>", "<path d=\"M0 0H9V9z\"/>", "<text>a ", "<text>a</text>", "<use href=\"#a\"/>",
            "<style>", "<style>/*", "<style>.a{", "<style>.a{fill:red}</style>", "<rect class=\"a b\" width=\"1\" height=\"1\"/>",
        )
        val values = listOf("d" to "M0 0", "d" to "z", "d" to "z ", "d" to "-", "d" to "9", "d" to "M0 0C9 9 9 9 9 9", "d" to "a", "transform" to "a", "transform" to "a(", "transform" to "scale(1)", "transform" to "1", "style" to "a", "style" to ":", "style" to "a:b;", "stroke-dasharray" to "1 ", "class" to "a ", "fill" to "url(", "fill" to "var(", "fill" to "rgb(")
        val files = pieces.map { it to svg(it.repeat(60_000 / it.length)) } +
            values.map { (name, piece) -> "$name=$piece" to svg("<path d=\"M0 0H9\" stroke=\"red\" $name=\"${piece.repeat(60_000 / piece.length)}\"/>") } +
            listOf(
                "use in use" to svg((1..30).joinToString("") { "<g id=\"g$it\">" + "<use href=\"#g${it - 1}\"/>".repeat(10) + "</g>" } + "<g id=\"g0\"><rect width=\"9\" height=\"9\"/></g>"),
                "itself" to svg("<g id=\"a\"><use href=\"#a\"/><use href=\"#a\"/></g>"),
                "names in names" to svg("<style>${"g ".repeat(7)}.a{fill:red}</style>" + "<g>".repeat(150) + "<g/>".repeat(5_000)),
                "a clip of clips" to svg((1..12).joinToString("") { "<clipPath id=\"c$it\">" + "<g>" + "<use href=\"#h${it - 1}\"/>".repeat(9) + "</g></clipPath><g id=\"h$it\">" + "<use href=\"#h${it - 1}\"/>".repeat(9) + "</g>" } + "<g id=\"h0\"><path d=\"M0 0H9\"/></g><rect width=\"9\" height=\"9\" clip-path=\"url(#c12)\"/>"),
                "a line used often" to svg("<path id=\"p\" stroke=\"red\" d=\"M0 0${"L9 9L1 2".repeat(5_000)}\"/>" + "<use href=\"#p\"/>".repeat(3_000)),
                "holes" to svg("<path fill-rule=\"evenodd\" d=\"${"M0 0H90V90H0z".repeat(4_000)}\"/>"),
                "dashes" to svg("<path stroke=\"red\" stroke-dasharray=\".001\" d=\"M0 0${"H90H0".repeat(5_000)}\"/>"),
                "far away" to svg("<path stroke=\"red\" d=\"M0 0${"C1e30 9 9 1e30 9 9".repeat(2_000)}\"/>"),
            )
        val slow = ArrayList<String>()
        for ((name, file) in files) {
            val took = millis(1_500) { VectorPicture.read(file) }
            if (took >= 1_500) slow.add("$took ms for $name")
        }
        assertEquals(emptyList(), slow)
    }

    // The thread's own time, which a busy machine does not add to. What took [limit] is tried twice more: the
    // JVM may have been at its compiling or cleaning up, but what is slow by itself is slow each time.
    private inline fun millis(limit: Long, work: () -> Unit): Long {
        val threads = ManagementFactory.getThreadMXBean()
        var least = Long.MAX_VALUE
        repeat(3) {
            if (least < limit) return least
            val start = threads.currentThreadCpuTime
            work()
            least = minOf(least, (threads.currentThreadCpuTime - start) / 1_000_000)
        }
        return least
    }
}

package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.TimeSource

/** Lines as long as those of a minified file; on the JVM alone, since a browser's tests may not take that long. */
class LongLinesTest {
    // A minified file is one line: what costs a line its square would stand still here.
    @Test
    fun longLinesCostTheirLength() {
        val all = listOf(
            ScriptTokenizer.JavaScript, ScriptTokenizer.TypeScript, ScriptTokenizer.TypeScriptTags, StyleTokenizer.Css, StyleTokenizer.Scss, MarkupTokenizer.Html, MarkupTokenizer.Xml, PythonTokenizer,
            ShellTokenizer.Posix, ShellTokenizer.Fish, SqlTokenizer, JsonTokenizer, YamlTokenizer, ConfigTokenizer.Toml, ConfigTokenizer.Properties,
            ConfigTokenizer.Lines, DockerTokenizer, MarkdownTokenizer,
        )
        val pieces = listOf("a", " ", "(", "{", "}", "[", "<", "</", "&", "\"", "'", "`", "/", "/=a ", "\${", "f\"{", "# ", ": ", "a:", "](", "``a", "<a ", "<script>", "- ", "x=", "\\", "*", "'a {", ";a:")
        for (tokenizer in all) for (piece in pieces) {
            val line = piece.repeat(60_000 / piece.length)
            val start = TimeSource.Monotonic.markNow()
            val tokens = Tokens()
            tokenizer.tokenize(line, 0, tokens)
            val took = start.elapsedNow()
            assertTrue(took.inWholeMilliseconds < 1_000, "${tokenizer::class.simpleName} took $took for \"$piece\"")
            var at = 0
            for (i in 0 until tokens.count) {
                assertEquals(at, tokens.start(i), "a gap for \"$piece\"")
                at = tokens.end(i)
            }
            assertEquals(line.length, at)
        }
    }
}

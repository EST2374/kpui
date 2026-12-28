package dev.kpui.editor.model

import dev.kpui.editor.model.language.LanguageFile
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** `examples/editor/LANGUAGES.md` says what the editor reads: its examples are read here, and no key is missing from it. */
class LanguageGuideTest {
    private val guide = File("../LANGUAGES.md").readText()

    private val examples: List<String> = Regex("```json\n(.*?)```", RegexOption.DOT_MATCHES_ALL).findAll(guide).map { it.groupValues[1] }.toList()

    @Test
    fun itsExamplesAreRead() {
        assertEquals(3, examples.size)
        for (example in examples) {
            val read = LanguageFile.read(example, "Lua.json")
            assertEquals(emptyList(), read.problems, example)
            assertEquals(1, read.languages.size)
        }
        // The first is what "Describe a language…" starts a file with.
        assertEquals(LanguageFile.sample("Oak", "oak"), examples[0])
    }

    @Test
    fun everyKeyIsExplained() {
        for (key in LanguageFile.keys) assertTrue("| `$key` |" in guide, "$key has no line in a table")
        val explained = Regex("""^\| `(\w+)`""", RegexOption.MULTILINE).findAll(guide).map { it.groupValues[1] }.toList()
        // And nothing is explained that is no key; `holes` is one of a string.
        assertEquals(emptyList(), explained.filter { it !in LanguageFile.keys && it != "holes" })
    }
}

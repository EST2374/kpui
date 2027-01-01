package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

/**
 * Lines at the top of a file that nobody writes, but that a file can have. With the desktop's
 * tests: what is told here is how long the JVM takes, and a browser ends a test of this size
 * after its two seconds whatever the code does.
 */
class HeaderLinesTimeTest {
    @Test
    fun aLineOfBlanksBehindImportIsReadAtOnce() {
        for (blank in listOf(" ", "\t", " \t")) for ((language, word) in listOf(
            ImportLanguage.Kotlin to "import", ImportLanguage.Kotlin to "package", ImportLanguage.Java to "import", ImportLanguage.Java to "import static",
            ImportLanguage.CSharp to "using", ImportLanguage.CSharp to "global using static", ImportLanguage.CSharp to "using A =",
        )) for (end in listOf("(", "a(", "a . b (", "")) {
            val rope = Rope.of("$word ${blank.repeat(30_000 / blank.length)}$end\nclass A {}\n")
            val took = measureTime {
                assertEquals(emptyList(), Imports.read(rope, language), "$word $end")
                Imports.missing(rope, language, { emptyList() })
                ImportSymbols.scan("/p/A." + when (language) { ImportLanguage.Kotlin -> "kt"; ImportLanguage.Java -> "java"; else -> "cs" }, rope)
            }
            assertTrue(took < 5.seconds, "$word and $end took $took")
        }
    }

    @Test
    fun aNameOfThousandsOfPartsIsReadAtOnce() {
        for (piece in listOf("a . ", "a.", "a ", ". ", "as ", "* ", "static ")) {
            val rope = Rope.of("import ${piece.repeat(30_000 / piece.length)}(\nimport a.B;\nclass A {}\n")
            val took = measureTime { for (language in listOf(ImportLanguage.Kotlin, ImportLanguage.Java, ImportLanguage.CSharp)) Imports.read(rope, language) }
            assertTrue(took < 5.seconds, "$piece took $took")
        }
    }
}

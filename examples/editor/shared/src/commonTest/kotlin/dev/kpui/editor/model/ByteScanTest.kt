package dev.kpui.editor.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Telling from a file's bytes that a query has no match, against what the search finds in its text. */
class ByteScanTest {
    private fun mayBeIn(query: SearchQuery, text: String): Boolean {
        val bytes = text.encodeToByteArray()
        // Longer than the text, as a file's bytes are in the array they were read into.
        return ByteScan.of(query)!!.mayBeIn(bytes.copyOf(bytes.size + 3), bytes.size)
    }

    @Test
    fun saysNoOnlyWhereTheTextHasNoMatch() {
        val random = Random(11)
        // Few characters, so that much matches: letters in both cases, the four beyond ASCII that
        // are an i, an s or a k without their case, others of two, three and four bytes.
        val letters = "aAiIkKsStT İıſ\u212Aäß→\uD83D\uDE00.\n"
        var matched = 0
        var refused = 0
        repeat(20_000) {
            val text = word(random, letters, random.nextInt(40))
            val wanted = word(random, letters, 1 + random.nextInt(5))
            for (matchCase in listOf(true, false)) for (wholeWord in listOf(true, false)) {
                val query = SearchQuery(wanted, matchCase, wholeWord)
                val scan = ByteScan.of(query) ?: continue
                val bytes = text.encodeToByteArray()
                val may = scan.mayBeIn(bytes, bytes.size)
                if (query.findAll(text, 1).isNotEmpty()) {
                    matched++
                    assertTrue(may, "'$wanted' is in '$text', case $matchCase, word $wholeWord")
                } else if (!may) {
                    refused++
                }
            }
        }
        // Both happened often: the test says something, and the scan keeps files from being read.
        assertTrue(matched > 2000, "$matched matches")
        assertTrue(refused > 20_000, "$refused texts refused")
    }

    private fun word(random: Random, letters: String, length: Int): String {
        val out = StringBuilder()
        repeat(length) {
            val at = random.nextInt(letters.length)
            // Both halves of the character outside the first 65,536, or neither.
            if (letters[at].isLowSurrogate()) out.append(letters, at - 1, at + 1)
            else if (letters[at].isHighSurrogate()) out.append(letters, at, at + 2)
            else out.append(letters[at])
        }
        return out.toString()
    }

    @Test
    fun findsTheBytesOfTheQuery() {
        assertTrue(mayBeIn(SearchQuery("needle", matchCase = true), "a needle in the hay"))
        assertFalse(mayBeIn(SearchQuery("needle", matchCase = true), "a Needle in the hay"))
        assertTrue(mayBeIn(SearchQuery("needle"), "a NEEDLE in the hay"))
        assertFalse(mayBeIn(SearchQuery("needle"), "a needl in the hay, e"))
        assertTrue(mayBeIn(SearchQuery("e"), "E"))
        assertFalse(mayBeIn(SearchQuery("e"), ""))
        assertFalse(mayBeIn(SearchQuery("longer than the text"), "short"))
        // At the very start and the very end.
        assertTrue(mayBeIn(SearchQuery("ab", matchCase = true), "abc"))
        assertTrue(mayBeIn(SearchQuery("bc", matchCase = true), "abc"))
        // Letters beyond ASCII are their bytes where the case counts.
        assertTrue(mayBeIn(SearchQuery("Größe → 3", matchCase = true), "val x = \"Größe → 3\""))
        assertFalse(mayBeIn(SearchQuery("Größe", matchCase = true), "Grösse, Grosse, größe"))
    }

    @Test
    fun lettersThatAreAnotherOneWithoutTheirCaseLeaveItToTheText() {
        // TextScanTest.lettersWithTheSameLowerCaseOneAreTheSame has these as matches.
        assertTrue(mayBeIn(SearchQuery("istanbul"), "İstanbul"))
        assertTrue(mayBeIn(SearchQuery("ISTANBUL"), "ıstanbul"))
        assertTrue(mayBeIn(SearchQuery("class"), "a claſs of its own"))
        assertTrue(mayBeIn(SearchQuery("kelvin"), "300 \u212Aelvin"))
        assertTrue(mayBeIn(SearchQuery("s"), "ſ"))
        // A query without an i, an s or a k cannot match them, and they keep no file.
        assertFalse(mayBeIn(SearchQuery("tantal"), "İstanbul ſ \u212A ı"))
        // Nor do they where the case counts.
        assertFalse(mayBeIn(SearchQuery("class", matchCase = true), "a claſs of its own"))
    }

    @Test
    fun theseFourLettersAreAllThatBecomeOneOfAscii() {
        // What the scan knows by heart; TextScan makes two letters the same in this way.
        val others = (128..0xFFFF).map { it.toChar() }.filter { it.uppercaseChar().lowercaseChar().code < 128 }
        assertEquals(listOf('İ', 'ı', 'ſ', '\u212A'), others)
        assertEquals("iisk", others.map { it.uppercaseChar().lowercaseChar() }.joinToString(""))
    }

    @Test
    fun whatBytesCannotTellHasNoScan() {
        assertNull(ByteScan.of(SearchQuery("")))
        assertNull(ByteScan.of(SearchQuery("a.c", regex = true)))
        assertNull(ByteScan.of(SearchQuery("größe")), "ö has another case, which bytes do not show")
        assertNotNull(ByteScan.of(SearchQuery("größe", matchCase = true)))
        assertNull(ByteScan.of(SearchQuery("a\uFFFDb", matchCase = true)), "what a damaged file has in its text")
        assertNull(ByteScan.of(SearchQuery("a\uD83Db", matchCase = true)), "half a character")
        assertNotNull(ByteScan.of(SearchQuery("a\uD83D\uDE00b", matchCase = true)))
    }

    @Test
    fun aSearchThroughFilesFindsTheSameWithIt() = kotlinx.coroutines.test.runTest {
        val texts = mapOf(
            "/p/a.kt" to "fun main() {\n    println(\"İstanbul\")\n}\n",
            "/p/b.kt" to "val city = \"istanbul\"\n",
            "/p/c.kt" to "// nothing of the kind\n",
        )
        val files = texts.keys.map { FileIndex.File(it, it.removePrefix("/p/")) }
        val asked = ArrayList<String>()
        val fs = object : ProjectFs {
            override suspend fun list(path: String): List<FsEntry> = emptyList()
            override suspend fun read(path: String): String = texts.getValue(path)
            override suspend fun write(path: String, text: String) = Unit
            override suspend fun readIfHas(path: String, wanted: ByteScan): String? {
                val bytes = texts.getValue(path).encodeToByteArray()
                return if (wanted.mayBeIn(bytes, bytes.size)) texts.getValue(path).also { asked.add(path) } else null
            }
        }
        val query = SearchQuery("ISTANBUL")
        val found = ProjectSearch.search(files, query, ProjectSearch.reading(fs, query))
        assertEquals(listOf("a.kt", "b.kt"), found.files.map { it.file.relative })
        assertEquals(listOf("/p/a.kt", "/p/b.kt"), asked.sorted(), "the third file was never made a text")
        // A regular expression reads every text.
        val pattern = SearchQuery("ist\\w+", regex = true)
        assertEquals(2, ProjectSearch.search(files, pattern, ProjectSearch.reading(fs, pattern)).count)
    }
}

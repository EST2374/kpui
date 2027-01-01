package dev.kpui.editor.model

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Find in Files on the model: matches by file and line, open texts first, binary files left out, a limit. */
class ProjectSearchTest {
    private val texts = mapOf(
        "/p/src/App.kt" to "fun main() {\n    val total = count(3)\n    println(total)\n}\n",
        "/p/src/Count.kt" to "fun count(n: Int) = n * 2\n",
        "/p/README.md" to "# Count things\n",
        "/p/logo.png" to "PNG\u0000\u0000total",
    )
    private val files = texts.keys.map { FileIndex.File(it, it.removePrefix("/p/")) }

    private suspend fun search(query: SearchQuery, open: Map<String, String> = emptyMap(), limit: Int = 2000) =
        ProjectSearch.search(files, query, { path -> open[path] ?: texts.getValue(path) }, limit)

    @Test
    fun matchesComeByFileWithTheirLines() = runTest {
        val result = search(SearchQuery("count"))
        assertEquals(listOf("README.md", "src/App.kt", "src/Count.kt"), result.files.map { it.file.relative })
        val hit = result.files[1].hits.single()
        assertEquals(1, hit.line)
        assertEquals(16, hit.column)
        assertEquals("val total = count(3)", hit.preview, "without the indentation")
        assertEquals("count", hit.preview.substring(hit.previewStart, hit.previewStart + hit.length))
        assertEquals(3, result.count)
    }

    @Test
    fun theOptionsOfTheFindBarApply() = runTest {
        assertEquals(1, search(SearchQuery("Count", matchCase = true)).count)
        assertEquals(3, search(SearchQuery("coun")).count)
        assertEquals(0, search(SearchQuery("coun", wholeWord = true)).count)
        assertEquals(listOf("src/App.kt"), search(SearchQuery("tot\\w+\\)", regex = true)).files.map { it.file.relative })
        assertEquals(0, search(SearchQuery("(", regex = true)).count, "an invalid pattern finds nothing")
    }

    @Test
    fun anOpenFileIsSearchedAsItIsInItsEditor() = runTest {
        val result = search(SearchQuery("count"), open = mapOf("/p/src/Count.kt" to "fun tally(n: Int) = n\n"))
        assertEquals(listOf("README.md", "src/App.kt"), result.files.map { it.file.relative })
    }

    @Test
    fun binaryFilesAreLeftOutAndTheLimitHolds() = runTest {
        assertTrue(search(SearchQuery("total")).files.none { it.file.relative == "logo.png" })
        val limited = search(SearchQuery("n"), limit = 4)
        assertEquals(4, limited.count)
        assertTrue(limited.truncated)
    }

    // The parts of the lines of [text] in which [name] is found as a name, with the word marked.
    private suspend fun named(file: String, text: String, name: String = "put"): List<String> =
        ProjectSearch.named(listOf(FileIndex.File("/p/$file", file)), name, { text }).files.flatMap { it.hits }.map { hit ->
            val line = text.lines()[hit.line]
            line.substring(0, hit.column) + "<" + line.substring(hit.column, hit.column + hit.length) + ">" + line.substring(hit.column + hit.length)
        }

    @Test
    fun aWordOfACommentsSentenceIsNoName() = runTest {
        assertEquals(listOf("fun <put>(a: Int) = a", "val b = <put>(1)"), named("A.kt", "/** What can be put into a basket. */\nfun put(a: Int) = a\n// put it there\nval b = put(1)\n/*\n put\n*/\n"))
        assertEquals(listOf("val a = \"\${<put>(1)}\" // put"), named("A.kt", "val a = \"\${put(1)}\" // put\n"))
        assertEquals(listOf("<put>(1)"), named("a.py", "# put it there\nput(1)\n"))
        assertEquals(listOf("int <put>;"), named("A.java", "/** put */\nint put;\n"))
        // What a comment refers to is one, in each language's way.
        for (line in listOf("[<put>]", "see [Basket.<put>] for it", "[it][<put>]", "[<put>.size]", "@param <put> how many", "@param[<put>] how many", "@property <put> how many", "@see Basket.<put>")) {
            assertEquals(listOf("/** $line */"), named("A.kt", "/** ${line.replace("<put>", "put")} */\n"))
        }
        for (line in listOf("{@link <put>}", "{@link Basket#<put>(int) it}", "@param <put> how many", "@throws <put> when full")) {
            assertEquals(listOf(" * $line"), named("A.java", "/**\n * ${line.replace("<put>", "put")}\n */\n"))
        }
        for (line in listOf("@param {number} <put> how many", "@param {<put>} a it", "@param {number} [<put>] how many", "{@link <put>}")) {
            assertEquals(listOf("/** $line */"), named("a.ts", "/** ${line.replace("<put>", "put")} */\n"))
        }
        assertEquals(listOf("/// <see cref=\"Basket.<put>\"/>", "/// <param name=\"<put>\">what to put</param>"), named("A.cs", "/// <see cref=\"Basket.put\"/>\n/// <param name=\"put\">what to put</param>\n"))
        assertEquals(listOf("/// As [`<put>`] does."), named("a.rs", "/// As [`put`] does.\n"))
        assertEquals(listOf("/// \\param <put> how many"), named("a.cpp", "/// \\param put how many\n"))
        assertEquals(emptyList(), named("A.kt", "/** @param size what to put, [put it] there */\n// a[put]\n"))
        // A text is nothing but sentences, and there a name may be meant.
        assertEquals(listOf("Call <put> to put.", "Call put to <put>."), named("README.md", "Call put to put.\n"))
    }

    @Test
    fun theLimitCountsNamesAndNotSentences() = runTest {
        val text = "// put\n".repeat(20) + "put()\n".repeat(3)
        val found = ProjectSearch.named(listOf(FileIndex.File("/p/A.kt", "A.kt")), "put", { text }, limit = 2)
        assertEquals(2, found.count)
        assertTrue(found.truncated)
        assertFalse(ProjectSearch.named(listOf(FileIndex.File("/p/A.kt", "A.kt")), "put", { text }, limit = 3).truncated)
    }

    @Test
    fun aHugeLineIsReadOnce() = runTest {
        // Packed JavaScript: with every word looked for from the line's start this took minutes.
        val packed = "/* a b */" + "a(b);".repeat(60_000)
        val files = listOf(FileIndex.File("/p/a.min.js", "a.min.js"))
        assertEquals(60_000, ProjectSearch.named(files, "b", { packed }, limit = 100_000).count)
        assertEquals(500, ProjectSearch.named(files, "b", { packed }, limit = 500).count)
    }

    @Test
    fun manyFilesAtATimeGiveTheSameAsOneByOne() = runTest {
        val many = (0 until 60).associate { "/p/${it.toString().padStart(2, '0')}.txt" to "one\r\n  two one\n".repeat(it % 3) }
        val files = many.keys.shuffled(Random(3)).map { FileIndex.File(it, it.removePrefix("/p/")) }
        // The first files take longest, so that later ones are done before them.
        suspend fun search(limit: Int) = ProjectSearch.search(files, SearchQuery("one"), { path ->
            delay(100L - path.substring(3, 5).toInt())
            if (path == "/p/04.txt") error("not readable")
            many.getValue(path)
        }, limit)
        val all = search(1000)
        assertEquals((0 until 60).filter { it % 3 > 0 && it != 4 }.map { it.toString().padStart(2, '0') + ".txt" }, all.files.map { it.file.relative })
        assertEquals(listOf(0 to "one", 1 to "two one", 2 to "one", 3 to "two one"), all.files[1].hits.map { it.line to it.preview })
        assertEquals(listOf(0, 6, 0, 6), all.files[1].hits.map { it.column })
        assertFalse(all.truncated)
        assertFalse(search(all.count).truncated, "as many as there are")
        for (limit in 1 until 12) {
            val some = search(limit)
            assertTrue(some.truncated)
            assertEquals(all.files.flatMap { it.hits }.take(limit).map { it.offset }, some.files.flatMap { it.hits }.map { it.offset })
        }
        assertEquals(all.count, search(Int.MAX_VALUE).count)
    }

    @Test
    fun aLongLineShowsAroundTheMatch() {
        val line = "x".repeat(500) + "needle" + "y".repeat(500)
        val hit = ProjectSearch.hitAt(line, 0, 0, 500, 6)
        assertTrue(hit.preview.length <= ProjectSearch.PREVIEW + 6, "${hit.preview.length}")
        assertEquals("needle", hit.preview.substring(hit.previewStart, hit.previewStart + 6))
    }

    @Test
    fun replaceInReplacesEveryMatchWithGroups() {
        val (text, count) = ProjectSearch.replaceIn("val a = 1\nval b = 2\n", SearchQuery("val (\\w)", regex = true), "var $1")
        assertEquals("var a = 1\nvar b = 2\n", text)
        assertEquals(2, count)
        assertEquals("x" to 0, ProjectSearch.replaceIn("x", SearchQuery("y"), "z"))
        val query = SearchQuery("old\\((\\d)\\)", regex = true)
        val hit = ProjectSearch.hitAt("let value = old(1)", 0, 0, 12, 6)
        assertEquals("new(1)", ProjectSearch.replacementOf(hit, query, "new($1)"))
    }
}

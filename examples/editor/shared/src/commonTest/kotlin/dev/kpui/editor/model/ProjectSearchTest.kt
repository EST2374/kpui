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

package dev.kpui.editor.model

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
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
        ProjectSearch.search(files, query, { path -> Rope.of(open[path] ?: texts.getValue(path)) }, limit)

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
    fun aLongLineShowsAroundTheMatch() {
        val line = "x".repeat(500) + "needle" + "y".repeat(500)
        val hit = ProjectSearch.hitAt(Rope.of(line), 500, 6)
        assertTrue(hit.preview.length <= ProjectSearch.PREVIEW + 6, "${hit.preview.length}")
        assertEquals("needle", hit.preview.substring(hit.previewStart, hit.previewStart + 6))
    }

    @Test
    fun replaceInReplacesEveryMatchWithGroups() {
        val (text, count) = ProjectSearch.replaceIn("val a = 1\nval b = 2\n", SearchQuery("val (\\w)", regex = true), "var $1")
        assertEquals("var a = 1\nvar b = 2\n", text)
        assertEquals(2, count)
        assertEquals("x" to 0, ProjectSearch.replaceIn("x", SearchQuery("y"), "z"))
        val rope = Rope.of("let value = old(1)")
        val query = SearchQuery("old\\((\\d)\\)", regex = true)
        val hit = ProjectSearch.hitAt(rope, 12, 6)
        assertEquals("new(1)", ProjectSearch.replacementOf(hit, query, "new($1)"))
    }
}

package dev.kpui.editor.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** One match of a search in the project: where it is, and its line to show. */
class ProjectHit(
    /** The line, from 0. */
    val line: Int,
    /** The column of the match in its line, from 0, in characters. */
    val column: Int,
    /** The offset of the match in the file's text. */
    val offset: Int,
    /** How many characters it covers. */
    val length: Int,
    /** The line as shown: without its indentation, and cut around the match when it is long. */
    val preview: String,
    /** Where the match starts in [preview]. */
    val previewStart: Int,
)

/** The matches in one file, in the order of the text. */
class ProjectFileHits(val file: FileIndex.File, val hits: List<ProjectHit>)

/** What [ProjectSearch.search] found: the files with matches, and whether it stopped at its limit. */
class ProjectSearchResult(val query: SearchQuery, val files: List<ProjectFileHits>, val truncated: Boolean) {
    /** How many matches were found in all. */
    val count: Int get() = files.sumOf { it.hits.size }
}

/**
 * IntelliJ's Find in Files (Ctrl+Shift+F): the matches of a [SearchQuery] in every file of a
 * project, file by file. The texts come from [read], which gives an open file's text as it is
 * in its editor, changes included, and reads the others; a file that cannot be read, or looks
 * binary (a NUL among its first characters), is left out.
 */
object ProjectSearch {
    /** The longest a [ProjectHit.preview] gets, in characters. */
    const val PREVIEW = 160

    /** Searches [files] for [query], at most [limit] matches; checks for cancellation between files. */
    suspend fun search(
        files: List<FileIndex.File>,
        query: SearchQuery,
        read: suspend (String) -> Rope?,
        limit: Int = 2000,
    ): ProjectSearchResult {
        if (query.pattern == null) return ProjectSearchResult(query, emptyList(), truncated = false)
        val found = ArrayList<ProjectFileHits>()
        var total = 0
        var truncated = false
        for (file in files.sortedBy { it.relative.lowercase() }) {
            currentCoroutineContext().ensureActive()
            val rope = try {
                read(file.path)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                null
            } ?: continue
            if (looksBinary(rope)) continue
            val ranges = Search.findAll(rope, query, limit = limit - total + 1)
            if (ranges.isEmpty()) continue
            val hits = ArrayList<ProjectHit>(ranges.size)
            for (range in ranges) {
                if (total == limit) {
                    truncated = true
                    break
                }
                hits.add(hitAt(rope, range.first, range.last + 1 - range.first))
                total++
            }
            if (hits.isNotEmpty()) found.add(ProjectFileHits(file, hits))
            if (truncated) break
        }
        return ProjectSearchResult(query, found, truncated)
    }

    /**
     * [text] with every match of [query] replaced by [replacement] (with `$1` and the like for a
     * regular expression's groups), as Replace in Files does to a file that is not open, and how
     * many matches there were.
     */
    fun replaceIn(text: String, query: SearchQuery, replacement: String): Pair<String, Int> {
        val pattern = query.pattern ?: return text to 0
        val matches = Search.findAll(Rope.of(text), query, limit = Int.MAX_VALUE)
        if (matches.isEmpty()) return text to 0
        val out = StringBuilder(text.length)
        var from = 0
        for (range in matches) {
            out.append(text, from, range.first)
            val found = text.substring(range.first, range.last + 1)
            out.append(pattern.matchEntire(found)?.let { query.replacementFor(it, replacement) } ?: replacement)
            from = range.last + 1
        }
        out.append(text, from, text.length)
        return out.toString() to matches.size
    }

    /** What [hit] becomes when [query] is replaced by [replacement], for the list to show beside it. */
    fun replacementOf(hit: ProjectHit, query: SearchQuery, replacement: String): String {
        val pattern = query.pattern ?: return replacement
        val end = (hit.previewStart + hit.length).coerceAtMost(hit.preview.length)
        val found = hit.preview.substring(hit.previewStart.coerceAtMost(end), end)
        return pattern.matchEntire(found)?.let { query.replacementFor(it, replacement) } ?: replacement
    }

    /** The match at [offset] of [length] characters in [rope], with its line to show. */
    fun hitAt(rope: Rope, offset: Int, length: Int): ProjectHit {
        val line = rope.lineOf(offset)
        val start = rope.lineStart(line)
        val text = rope.line(line)
        val column = offset - start
        var from = 0
        while (from < column && (text[from] == ' ' || text[from] == '\t')) from++
        // A long line shows a little before the match and as much after it as fits.
        if (column - from > PREVIEW / 3) from = column - PREVIEW / 3
        val until = minOf(text.length, from + maxOf(PREVIEW, column - from + length))
        return ProjectHit(line, column, offset, length, text.substring(from, until), column - from)
    }

    private fun looksBinary(rope: Rope): Boolean {
        val end = minOf(rope.length, 4096)
        for (i in 0 until end) if (rope[i] == '\u0000') return true
        return false
    }
}

package dev.kpui.editor.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
 * in its editor, changes included, and reads the others ([ProjectFs.readIfText]); a file that
 * cannot be read, or looks binary, is left out.
 */
object ProjectSearch {
    /** The longest a [ProjectHit.preview] gets, in characters. */
    const val PREVIEW = 160

    // How many files are read and searched at a time: a disk answers several at once, and so does
    // a computer that a phone asks.
    private const val AT_ONCE = 8

    /**
     * Searches [files] for [query], at most [limit] matches: several files at a time, so [read] is
     * called from several threads where the caller's dispatcher has them. The matches come in the
     * order of the files' paths all the same.
     */
    suspend fun search(
        files: List<FileIndex.File>,
        query: SearchQuery,
        read: suspend (String) -> String?,
        limit: Int = 2000,
    ): ProjectSearchResult {
        if (query.pattern == null) return ProjectSearchResult(query, emptyList(), truncated = false)
        val sorted = files.map { it.relative.lowercase() to it }.sortedBy { it.first }.map { it.second }
        // One more than are wanted says that there are more.
        val most = if (limit == Int.MAX_VALUE) limit else limit + 1
        val searched = arrayOfNulls<List<ProjectHit>>(sorted.size)
        val lock = Mutex()
        var next = 0
        // The files before this one are all searched, and that many matches are in them: once these
        // are enough, no later file counts.
        var done = 0
        var before = 0L
        coroutineScope {
            repeat(minOf(AT_ONCE, sorted.size)) {
                launch {
                    while (true) {
                        val at = lock.withLock { if (before >= most || next == sorted.size) -1 else next++ }
                        if (at < 0) break
                        val hits = hitsIn(sorted[at], query, read, most)
                        lock.withLock {
                            searched[at] = hits
                            while (done < sorted.size) {
                                before += searched[done]?.size ?: break
                                done++
                            }
                        }
                    }
                }
            }
        }
        val found = ArrayList<ProjectFileHits>()
        var total = 0
        for (at in 0 until done) {
            val hits = searched[at].orEmpty()
            if (hits.isEmpty()) continue
            if (total == limit) return ProjectSearchResult(query, found, truncated = true)
            found.add(ProjectFileHits(sorted[at], hits.take(limit - total)))
            if (hits.size > limit - total) return ProjectSearchResult(query, found, truncated = true)
            total += hits.size
        }
        return ProjectSearchResult(query, found, truncated = false)
    }

    private suspend fun hitsIn(file: FileIndex.File, query: SearchQuery, read: suspend (String) -> String?, limit: Int): List<ProjectHit> {
        currentCoroutineContext().ensureActive()
        val text = try {
            read(file.path)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            null
        } ?: return emptyList()
        if (looksBinary(text)) return emptyList()
        val ranges = query.findAll(text, limit)
        if (ranges.isEmpty()) return emptyList()
        val hits = ArrayList<ProjectHit>(ranges.size)
        var line = 0
        var start = 0
        for (range in ranges) {
            while (true) {
                val end = text.indexOf('\n', start)
                if (end < 0 || end >= range.first) break
                start = end + 1
                line++
            }
            hits.add(hitAt(text, line, start, range.first, range.last + 1 - range.first))
        }
        return hits
    }

    /**
     * [text] with every match of [query] replaced by [replacement] (with `$1` and the like for a
     * regular expression's groups), as Replace in Files does to a file that is not open, and how
     * many matches there were.
     */
    fun replaceIn(text: String, query: SearchQuery, replacement: String): Pair<String, Int> {
        val pattern = query.pattern ?: return text to 0
        val matches = query.findAll(text, limit = Int.MAX_VALUE)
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

    /** The match at [offset] of [length] characters in [text], on the line [line] that starts at [start], with that line to show. */
    fun hitAt(text: String, line: Int, start: Int, offset: Int, length: Int): ProjectHit {
        var from = start
        while (from < offset && (text[from] == ' ' || text[from] == '\t')) from++
        // A long line shows a little before the match and as much after it as fits.
        if (offset - from > PREVIEW / 3) from = offset - PREVIEW / 3
        val most = minOf(text.length, from + maxOf(PREVIEW, offset - from + length))
        var until = from
        while (until < most && text[until] != '\n') until++
        if (until > from && until < text.length && text[until] == '\n' && text[until - 1] == '\r') until--
        return ProjectHit(line, offset - start, offset, length, text.substring(from, until), offset - from)
    }
}

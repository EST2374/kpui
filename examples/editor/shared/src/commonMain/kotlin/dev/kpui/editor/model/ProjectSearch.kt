package dev.kpui.editor.model

import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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

    /**
     * What reads the files of [fs] for a search for [query]: only those that may have a match
     * where that can be told from a file's bytes ([ByteScan]), every text otherwise. [search]
     * gets the same matches either way, and the files without one cost it a fraction.
     */
    fun reading(fs: ProjectFs, query: SearchQuery): suspend (String) -> String? {
        val wanted = ByteScan.of(query) ?: return { fs.readIfText(it) }
        return { fs.readIfHas(it, wanted) }
    }

    /** What [named] looks for to find the word [name]. */
    fun nameQuery(name: String): SearchQuery = SearchQuery(name, matchCase = true, wholeWord = true)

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
        val (found, truncated) = find(files, read, limit) { _, text, most -> hitsIn(text, query, most) }
        return ProjectSearchResult(query, found, truncated)
    }

    /**
     * Where [files] say [name], a word of the code, for Find Usages without a language server:
     * as [search] finds it, but not in the sentences of a comment, where "put" is no call of
     * `put`. What a comment refers to counts: `[put]`, `@param put`, `{@link Basket#put}`.
     */
    suspend fun named(files: List<FileIndex.File>, name: String, read: suspend (String) -> String?, limit: Int = 2000): ProjectSearchResult {
        val query = nameQuery(name)
        val (found, truncated) = find(files, read, limit) { file, text, most ->
            if (name in text) hitsIn(text, query, most, namesIn(text, PathText.name(file.path))) else emptyList()
        }
        return ProjectSearchResult(query, found, truncated)
    }

    // Whether a word, asked for from the top on by its line and where it is in it, is a name; `null` where every one may be.
    private fun namesIn(text: String, fileName: String): ((line: Int, start: Int, end: Int) -> Boolean)? {
        val rope = Rope.of(text)
        val tokenizer = Tokenizer.forFile(fileName, rope.line(0))
        if (tokenizer === PlainTokenizer) return null
        val highlighter = Highlighter(rope, tokenizer)
        val tokens = Tokens()
        var tokensOf = -1
        var content = ""
        // Goes along with the words: a page of packed JavaScript has a hundred thousand of them in one line.
        var token = 0
        return { line, start, end ->
            if (line != tokensOf) {
                content = highlighter.tokens(line, tokens)
                tokensOf = line
                token = 0
            }
            while (token < tokens.count && tokens.end(token) <= start) token++
            token == tokens.count || tokens.kind(token) != TokenKind.Comment || refersTo(content, start, end)
        }
    }

    // Whether the word from [start] to [end] in the comment on this [line] is a reference of the documentation, not a word of a sentence.
    private fun refersTo(line: String, start: Int, end: Int): Boolean {
        var from = start
        while (from > 0 && isOfPath(line[from - 1])) from--
        var until = end
        while (until < line.length && (isOfPath(line[until]) || line[until] == '(' || line[until] == ')')) until++
        // `[put]`, `[Basket.put]`, and Rust's `[`put`]`; but not the index of a line of code that was commented out.
        val inBrackets = from > 0 && line[from - 1] == '[' && until < line.length && line[until] == ']'
        if (inBrackets && (from < 2 || !Scan.isWord(line[from - 2]))) return true
        return DOC_TAG.containsMatchIn(line.substring(max(0, from - MOST_BEFORE), from))
    }

    // How much of a line before a name is read for the tag it may belong to.
    private const val MOST_BEFORE = 200

    private fun isOfPath(c: Char): Boolean = Scan.isWord(c) || c == '.' || c == '#' || c == ':' || c == '`'

    // What stands right before a name that a tag of the documentation is about: `@param `, `@param[`,
    // JavaScript's `@param {Item} ` and in those braces, Java's `{@link `, C#'s `cref="`.
    private val DOC_TAG = Regex(
        "[@\\\\](?:param|tparam|typeParam|template|property|prop|see|link|linkplain|linkcode|throws|exception|sample|ref|extends|implements|augments|memberof|callback|typedef)" +
            "(?:\\[|\\s+(?:\\{[^}]*\\}\\s*)?[<\\[]?)$" +
            "|@\\w+\\s+\\{[^}]*$|(?:cref|name)=\"[^\"]*$",
    )

    /**
     * What [hitsIn] finds in the texts of [files], at most [limit] in all, and whether there is
     * more; read several at a time and in the order of their paths, as [search] does.
     */
    internal suspend fun find(
        files: List<FileIndex.File>,
        read: suspend (String) -> String?,
        limit: Int,
        hitsIn: (file: FileIndex.File, text: String, limit: Int) -> List<ProjectHit>,
    ): Pair<List<ProjectFileHits>, Boolean> {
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
            // Awaited, so that a read that was cancelled by itself cancels the whole.
            List(minOf(FILES_AT_ONCE, sorted.size)) {
                async {
                    val made = ArrayList<List<ProjectHit>>(FILES_AT_A_TIME)
                    while (true) {
                        // Several files each time: taking them one by one costs more than reading a
                        // small one. The first ones alone, which are all a search with many matches reads.
                        val from = lock.withLock {
                            if (before >= most || next == sorted.size) -1 else next.also { next = minOf(sorted.size, it + if (it < ALONE) 1 else FILES_AT_A_TIME) }
                        }
                        if (from < 0) break
                        val until = minOf(sorted.size, from + if (from < ALONE) 1 else FILES_AT_A_TIME)
                        made.clear()
                        for (at in from until until) made.add(textOf(sorted[at], read)?.let { hitsIn(sorted[at], it, most) }.orEmpty())
                        lock.withLock {
                            for (i in made.indices) searched[from + i] = made[i]
                            while (done < sorted.size) {
                                before += searched[done]?.size ?: break
                                done++
                            }
                        }
                    }
                }
            }.awaitAll()
        }
        val found = ArrayList<ProjectFileHits>()
        var total = 0
        for (at in 0 until done) {
            val hits = searched[at].orEmpty()
            if (hits.isEmpty()) continue
            if (total == limit) return found to true
            found.add(ProjectFileHits(sorted[at], hits.take(limit - total)))
            if (hits.size > limit - total) return found to true
            total += hits.size
        }
        return found to false
    }

    // How many files a reader takes each time, after the first [ALONE] of a search.
    private const val FILES_AT_A_TIME = 8
    private const val ALONE = 4 * FILES_AT_ONCE

    private suspend fun textOf(file: FileIndex.File, read: suspend (String) -> String?): String? {
        currentCoroutineContext().ensureActive()
        val text = try {
            read(file.path)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            null
        }
        return text?.takeIf { !looksBinary(it) }
    }

    // At most [limit] matches; with [counts] only those it takes, which it is asked by their line and where they are in it.
    private fun hitsIn(text: String, query: SearchQuery, limit: Int, counts: ((line: Int, start: Int, end: Int) -> Boolean)? = null): List<ProjectHit> {
        val ranges = query.findAll(text, if (counts == null) limit else Int.MAX_VALUE)
        if (ranges.isEmpty()) return emptyList()
        val hits = ArrayList<ProjectHit>(min(limit, ranges.size))
        var line = 0
        var start = 0
        // Looked for once a line, not once a match: packed code has a hundred thousand of them in one line.
        var end = text.indexOf('\n')
        for (range in ranges) {
            while (end in 0 until range.first) {
                start = end + 1
                line++
                end = text.indexOf('\n', start)
            }
            if (counts != null && !counts(line, range.first - start, range.last + 1 - start)) continue
            hits.add(hitAt(text, line, start, range.first, range.last + 1 - range.first))
            if (hits.size == limit) break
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

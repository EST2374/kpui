package dev.kpui.examples.apps.logs

import dev.kpui.*
import java.io.InputStream
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/** How serious a line of a log is, from the least to the most. */
enum class LogLevel(val label: String, val letter: Char) {
    Trace("TRACE", 'V'),
    Debug("DEBUG", 'D'),
    Info("INFO", 'I'),
    Warn("WARN", 'W'),
    Error("ERROR", 'E');

    companion object {
        /** The level a word of a log names (`WARNING`, `SEVERE`, logcat's `W`), or null. */
        fun of(word: String): LogLevel? = when (word.uppercase()) {
            "TRACE", "VERBOSE", "FINEST", "FINER", "V" -> Trace
            "DEBUG", "FINE", "D" -> Debug
            "INFO", "INFORMATION", "NOTICE", "CONFIG", "I" -> Info
            "WARN", "WARNING", "W" -> Warn
            "ERROR", "ERR", "SEVERE", "FATAL", "CRITICAL", "E", "F", "A" -> Error
            else -> null
        }
    }
}

/**
 * One line of a log, taken apart. [continued] marks a line without a head of its own (a stack
 * trace's `at ...`): it takes the time, level and source of the line it continues.
 */
class LogLine(
    /** The line's number in the log, from 1. */
    val number: Int,
    val time: String,
    val level: LogLevel,
    val source: String,
    val message: String,
    /** The line as it was written. */
    val raw: String,
    val continued: Boolean = false,
)

/**
 * Takes lines of the common log formats apart: a date and time first (`2026-12-18 21:26:01.123`,
 * ISO's `T` and zones), then a level, a source and the message, as Logback, Log4j, Python's
 * logging and journald's short form write them; and Android's `logcat -v threadtime`. Anything
 * else is a message; one that looks like a stack trace continues the line before it.
 */
object LogParser {
    private val logcat = Regex("""^(\d\d-\d\d \d\d:\d\d:\d\d\.\d{3})\s+\d+\s+\d+\s+([VDIWEFA])\s+(.*?)\s*: (.*)$""")
    private val stamped = Regex("""^\[?(\d{4}-\d\d-\d\d[T ]\d\d:\d\d:\d\d(?:[.,]\d+)?(?:Z|[+-]\d\d:?\d\d)?)\]?\s+(.*)$""")
    private val clock = Regex("""^\[?(\d\d:\d\d:\d\d(?:[.,]\d+)?)\]?\s+(.*)$""")

    fun parse(text: String, number: Int, previous: LogLine?): LogLine {
        // Tabs (a stack trace's indent) as the spaces a terminal shows; a font has no glyph for them.
        val raw = if ('\t' in text) text.replace("\t", "    ") else text
        logcat.matchEntire(raw)?.let { m ->
            val (time, letter, tag, message) = m.destructured
            return LogLine(number, time, LogLevel.of(letter) ?: LogLevel.Info, tag, message, raw)
        }
        val head = stamped.matchEntire(raw) ?: clock.matchEntire(raw)
        if (head != null) {
            val (time, rest) = head.destructured
            return withLevel(raw, number, time, rest)
        }
        if (previous != null && continues(raw)) {
            return LogLine(number, previous.time, previous.level, previous.source, raw.trimEnd(), raw, continued = true)
        }
        // A line without a time: a level in front, or a word that gives it away.
        val first = raw.trimStart().substringBefore(' ').trim('[', ']', ':')
        LogLevel.of(first)?.takeIf { first.length > 1 }?.let { level ->
            return LogLine(number, "", level, "", raw.trimStart().substringAfter(' ', "").trim(), raw)
        }
        val guessed = when {
            "exception" in raw.lowercase() || raw.contains("ERROR") -> LogLevel.Error
            raw.contains("WARN") -> LogLevel.Warn
            else -> LogLevel.Info
        }
        return LogLine(number, "", guessed, "", raw, raw)
    }

    // What follows a time: a level within the first words (perhaps in brackets, after a thread),
    // then the source up to " - " or ": ", then the message.
    private fun withLevel(raw: String, number: Int, time: String, rest: String): LogLine {
        val words = rest.split(' ').filter { it.isNotEmpty() }
        var at = -1
        var level = LogLevel.Info
        for (i in 0 until minOf(3, words.size)) {
            val found = LogLevel.of(words[i].trim('[', ']', ':'))
            if (found != null && words[i].trim('[', ']', ':').length > 1) {
                at = i
                level = found
                break
            }
        }
        if (at < 0) return LogLine(number, time, LogLevel.Info, "", rest, raw)
        // A thread in brackets after the level ("INFO [main] db.Pool - ...") is not the source.
        var from = at + 1
        while (from < words.size - 1 && words[from].startsWith('[') && words[from].endsWith(']')) from++
        val after = words.drop(from).joinToString(" ")
        val dash = after.indexOf(" - ")
        val colon = after.indexOf(": ")
        val split = when {
            dash >= 0 && (colon < 0 || dash < colon) -> dash to 3
            colon >= 0 -> colon to 2
            else -> -1 to 0
        }
        if (split.first < 0) return LogLine(number, time, level, "", after, raw)
        val source = after.substring(0, split.first).trim().trim('[', ']')
        val message = after.substring(split.first + split.second)
        // A "source" with spaces in it is part of the message.
        if (source.count { it == ' ' } > 1) return LogLine(number, time, level, "", after, raw)
        return LogLine(number, time, level, source, message, raw)
    }

    private fun continues(raw: String): Boolean {
        if (raw.isEmpty()) return false
        if (raw[0] == ' ') return true
        return raw.startsWith("Caused by:") || raw.startsWith("Suppressed:") || raw.startsWith("... ")
    }
}

/**
 * The lines of a log that its filter lets through, as their indices into the log, in order. It
 * is read by row, as a list's rows are built; a log of a million lines has a million rows.
 */
class ShownLines internal constructor(private val items: IntArray, val size: Int) : Iterable<Int> {
    /** The index into the log of the line at [row]. */
    operator fun get(row: Int): Int {
        if (row !in 0 until size) throw IndexOutOfBoundsException("Row $row of $size")
        return items[row]
    }

    /** The index into the log of the line at [row], or null where the list has no such row. */
    fun getOrNull(row: Int): Int? = if (row in 0 until size) items[row] else null

    fun isEmpty(): Boolean = size == 0

    override fun iterator(): Iterator<Int> = object : Iterator<Int> {
        private var next = 0
        override fun hasNext(): Boolean = next < size
        override fun next(): Int = get(next++)
    }
}

/**
 * A log being looked at: its lines, taken apart once, and which of them the filter lets through.
 * Lines arrive with [append] (a file followed as it grows, or a running logcat) or from a file
 * read once with [open]; the filter is [query] and [minLevel].
 *
 * A log may have a million lines, so nothing here works through all of them in one go on the UI
 * thread: a change of the filter is worked off in slices of a few milliseconds between frames
 * ([filtering]), and lines that arrive are added to what is shown without copying it.
 */
class LogModel(
    /** What the log is, for the title: a file's name, "logcat", ... */
    title: String = "log",
    /** Where a file is read; the tests pass `Dispatchers.Unconfined`, which reads at once. */
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Whether memory has room for more of a file; the tests say no to see what happens then. */
    private val room: () -> Boolean = ::hasRoom,
) : Entity() {
    private val lines = ArrayList<LogLine>()
    private var partial = ""

    // The rows of `shown`. Lines that arrive are written behind its end, so that a view of the
    // rows made earlier stays right; a change of the filter starts a new one.
    private var rows = IntArray(0)
    private var rowCount = 0

    // The pass of a changed filter through the log, while it is under way.
    private var pass: Job? = null

    // How long a slice of a filter's pass may take. The tests set it to nothing, so that a log
    // of some ten thousand lines is already worked off in slices.
    internal var sliceTime = SLICE

    // Counts the files opened, so that what is left of reading an earlier one knows it is over.
    private var opened = 0
    private var reader: Job? = null

    /** What the log is, for the title: a file's name, "logcat", ... */
    var title by state(title)
        private set

    /** How many lines of each level there are, by [LogLevel.ordinal]. */
    var counts by state(IntArray(LogLevel.entries.size))
        private set

    /** The indices into the log of the lines the filter lets through, in order. */
    var shown by state(ShownLines(rows, 0))
        private set

    /**
     * Whether a changed filter is still on its way through the log. [shown] holds the lines of
     * the filter before until it is through: a list that fills up bit by bit would jump.
     */
    var filtering by state(false)
        private set

    /** The words the lines must contain, ignoring case; several words must all be there. */
    var query by state("")
        private set

    /** The least serious level shown. */
    var minLevel by state(LogLevel.Trace)
        private set

    /** Whether the list stays at the newest line as lines arrive. */
    var follow by state(true)

    /** The line looked at in the details below the list, by its index in the log, or -1. */
    var selected by state(-1)

    /** Whether the log is a file opened with [open], and no longer what its host feeds it. */
    var fromFile by state(false)
        private set

    /** Whether a file is still being read. */
    var reading by state(false)
        private set

    /** What the user should know about the file opened: that it could not be read, or not all of it; or null. */
    var notice by state<String?>(null)
        private set

    /**
     * Called when a file is opened in place of the log the host feeds, so that the host stops
     * feeding: a followed file is let go, logcat is stopped.
     */
    var onOpen: (() -> Unit)? = null

    /** How many lines the log has. */
    val total: Int get() = lines.size

    /** The line at [index] in the log. */
    fun line(index: Int): LogLine = lines[index]

    /** The line shown at [row] of the list. */
    fun shownLine(row: Int): LogLine = lines[shown[row]]

    fun filter(value: String) {
        if (value == query) return
        query = value
        refilter()
    }

    fun showFrom(value: LogLevel) {
        if (value == minLevel) return
        minLevel = value
        refilter()
    }

    /**
     * Adds text to the log. A line is taken when its line break arrives, so a file read in pieces
     * can be handed over piece by piece; [flush] takes a last line without one.
     */
    fun append(text: String) {
        if (text.isEmpty()) return
        val joined = partial + text
        val end = joined.lastIndexOf('\n')
        if (end < 0) {
            partial = joined
            return
        }
        partial = joined.substring(end + 1)
        addLines(joined.substring(0, end).split('\n').map { it.removeSuffix("\r") })
    }

    /** Takes the text after the last line break as a line of its own. */
    fun flush() {
        if (partial.isEmpty()) return
        val last = partial
        partial = ""
        addLines(listOf(last))
    }

    /** Adds whole lines. */
    fun addLines(raw: List<String>) {
        if (raw.isEmpty()) return
        val from = lines.size
        val counts = counts.copyOf()
        for (text in raw) {
            val line = LogParser.parse(text, lines.size + 1, lines.lastOrNull())
            lines.add(line)
            if (!line.continued) counts[line.level.ordinal]++
        }
        this.counts = counts
        // A filter on its way through the log comes to the new lines by itself.
        if (filtering) return
        // Only the new lines need the filter, and they go behind the rows that are there: a log
        // that grows by a few hundred lines a frame must not copy a million rows each time.
        val words = words()
        val before = rowCount
        if (rows.size < rowCount + lines.size - from) rows = rows.copyOf(maxOf(rows.size * 2, rowCount + lines.size - from, 1024))
        for (i in from until lines.size) if (passes(lines[i], words, minLevel)) rows[rowCount++] = i
        if (rowCount != before) shown = ShownLines(rows, rowCount)
    }

    /** Forgets every line, as a log that was cleared or rotated. */
    fun clear() {
        pass?.cancel()
        pass = null
        filtering = false
        lines.clear()
        partial = ""
        counts = IntArray(LogLevel.entries.size)
        rows = IntArray(0)
        rowCount = 0
        shown = ShownLines(rows, 0)
        selected = -1
    }

    /** Selects the line at [row] of the list, or nothing when it already was. */
    fun select(row: Int) {
        val index = shown.getOrNull(row) ?: return
        selected = if (selected == index) -1 else index
        // Looking at a line stops the list from running away under it.
        if (selected >= 0) follow = false
    }

    /**
     * Shows the file called [name] in place of what the log held, read from [input] piece by
     * piece away from the UI thread; the lines appear as they are read. Reading stops where
     * memory runs out, and [notice] says so: the lines are kept in memory, taken apart.
     */
    fun open(name: String, input: () -> InputStream) {
        reader?.cancel()
        val mine = ++opened
        onOpen?.invoke()
        clear()
        title = name
        fromFile = true
        notice = null
        reading = true
        reader = launch {
            try {
                val stream = withContext(io) { input() }
                try {
                    take(stream)
                } finally {
                    withContext(NonCancellable + io) { runCatching { stream.close() } }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                notice = "$name could not be read: ${e.message ?: e}"
            } finally {
                // Unless another file was opened meanwhile, whose reading this is not.
                if (opened == mine) reading = false
            }
        }
    }

    private suspend fun take(stream: InputStream) {
        val buffer = ByteArray(PIECE)
        var kept = 0
        while (true) {
            val n = withContext(io) { stream.read(buffer, kept, buffer.size - kept) }
            if (n < 0) break
            val have = kept + n
            // Text is cut at a line break, where no character of several bytes is cut in two.
            var end = have
            while (end > 0 && buffer[end - 1] != NEWLINE) end--
            if (end == 0) {
                if (have < buffer.size) {
                    kept = have
                    continue
                }
                // A line longer than a piece is taken as it comes.
                end = have
            }
            append(String(buffer, 0, end, Charsets.UTF_8))
            buffer.copyInto(buffer, 0, end, have)
            kept = have - end
            if (!room()) {
                notice = "Only the first $total lines fit in memory"
                return
            }
        }
        if (kept > 0) append(String(buffer, 0, kept, Charsets.UTF_8))
        flush()
    }

    /** Asks for a file with [window]'s picker and opens it. */
    fun pick(window: Window) {
        launch {
            val file = window.pickFiles().firstOrNull() ?: return@launch
            // The picker hands over a file whole; a stream would do (FEEDBACK 133).
            val bytes = try {
                file.read()
            } catch (e: Exception) {
                notice = "${file.name} could not be read: ${e.message ?: e}"
                return@launch
            }
            open(file.name) { bytes.inputStream() }
        }
    }

    // A changed filter goes through every line. The first slice runs at once, so that a log of
    // some thousand lines is filtered in the frame of the key press; what is left of a long log
    // follows in slices, between which frames are drawn and input is taken.
    private fun refilter() {
        pass?.cancel()
        pass = null
        val words = words()
        val level = minLevel
        val found = Rows()
        var at = slice(found, 0, words, level, least = AT_ONCE)
        if (at >= lines.size) {
            show(found)
            return
        }
        filtering = true
        pass = launch {
            // Lines that arrive meanwhile lengthen the log, and the pass goes on to its new end.
            while (at < lines.size) {
                yield()
                at = slice(found, at, words, level, least = 0)
            }
            pass = null
            show(found)
        }
    }

    private fun show(found: Rows) {
        rows = found.items
        rowCount = found.size
        shown = ShownLines(rows, rowCount)
        filtering = false
    }

    // Filters lines from [from] on for a few milliseconds, but [least] lines in any case, and
    // gives where it stopped.
    private fun slice(into: Rows, from: Int, words: List<Word>, level: LogLevel, least: Int): Int {
        val started = TimeSource.Monotonic.markNow()
        var i = from
        val end = lines.size
        while (i < end) {
            val stop = minOf(end, i + CHECK)
            while (i < stop) {
                if (passes(lines[i], words, level)) into.add(i)
                i++
            }
            if (i - from >= least && started.elapsedNow() >= sliceTime) break
        }
        return i
    }

    private fun words(): List<Word> = query.trim().split(' ').filter { it.isNotEmpty() }.map { Word(it) }

    private fun passes(line: LogLine, words: List<Word>, level: LogLevel): Boolean {
        if (line.level < level) return false
        for (word in words) if (!word.isIn(line.raw)) return false
        return true
    }

    private class Rows {
        var items = IntArray(1024)
        var size = 0

        fun add(value: Int) {
            if (size == items.size) items = items.copyOf(size * 2)
            items[size++] = value
        }
    }

    /**
     * A word of the filter, looked for without regard to case. `contains(ignoreCase = true)`
     * compares at every place of a line; this looks for the word's first letter, small or
     * capital, with the platform's fast search and compares only there, which is what lets a
     * million lines through in tens of milliseconds.
     */
    private class Word(private val text: String) {
        private val small = text[0].lowercaseChar()
        private val capital = text[0].uppercaseChar()

        // Letters beyond ASCII may match more than their two forms (the dotless i, the long s).
        private val plain = text[0].code < 128

        fun isIn(line: String): Boolean {
            if (!plain) return line.contains(text, ignoreCase = true)
            val last = line.length - text.length
            var a = line.indexOf(small)
            var b = if (capital != small) line.indexOf(capital) else -1
            while (a >= 0 || b >= 0) {
                val at = if (b < 0 || (a >= 0 && a < b)) a else b
                if (at > last) return false
                if (line.regionMatches(at, text, 0, text.length, ignoreCase = true)) return true
                if (at == a) a = line.indexOf(small, at + 1) else b = line.indexOf(capital, at + 1)
            }
            return false
        }
    }

    private companion object {
        /** How much of a file is read and taken apart at a time. */
        const val PIECE = 256 * 1024
        const val NEWLINE = '\n'.code.toByte()

        /** The lines a changed filter goes through at once, however long that takes. */
        const val AT_ONCE = 20_000

        /** How long a slice of a filter's pass may take, and after how many lines it looks at the clock. */
        val SLICE = 4.milliseconds
        const val CHECK = 2048

        /** The memory that must stay free while a file is read, for the frames and everything else. */
        const val RESERVE = 48L * 1024 * 1024

        fun hasRoom(): Boolean {
            val runtime = Runtime.getRuntime()
            return runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory()) > RESERVE
        }
    }
}

/** A made-up service log of a few thousand lines, with warnings and a stack trace, for the samples and tests. */
object SampleLogs {
    fun text(lines: Int = 2000): String {
        val sb = StringBuilder()
        val sources = listOf("http.Server", "db.Pool", "auth.Tokens", "jobs.Mailer", "cache.Store")
        var second = 0
        for (i in 0 until lines) {
            second += 1 + (i * 7) % 3
            val time = "2026-12-18 %02d:%02d:%02d.%03d".fmt(9 + second / 3600, second / 60 % 60, second % 60, (i * 37) % 1000)
            val source = sources[(i * 5 + i / 7) % sources.size]
            when {
                i % 97 == 50 -> {
                    sb.append("$time ERROR [worker-3] $source - Request /api/notes/${i % 40} failed\n")
                    sb.append("java.lang.IllegalStateException: connection closed\n")
                    sb.append("\tat db.Pool.take(Pool.kt:88)\n")
                    sb.append("\tat http.Server.handle(Server.kt:142)\n")
                }
                i % 23 == 7 -> sb.append("$time WARN  [worker-1] $source - Slow query: ${120 + i % 300} ms\n")
                i % 5 == 0 -> sb.append("$time DEBUG [main] $source - Cache hit ratio ${60 + i % 40} %\n")
                else -> sb.append("$time INFO  [worker-${i % 4}] $source - GET /api/notes/${i % 40} 200 ${3 + i % 60} ms\n")
            }
        }
        return sb.toString()
    }

    private fun String.fmt(vararg values: Int): String {
        var i = 0
        return Regex("%0(\\d)d").replace(this) { m -> values[i++].toString().padStart(m.groupValues[1].toInt(), '0') }
    }
}

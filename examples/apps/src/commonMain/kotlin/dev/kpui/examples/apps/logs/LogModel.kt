package dev.kpui.examples.apps.logs

import dev.kpui.*
import dev.kpui.examples.apps.Said
import dev.kpui.examples.apps.reasonOf
import java.io.IOException
import java.io.InputStream
import java.nio.channels.SeekableByteChannel
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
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
    // The head of a logcat line, up to its level. The tag and the message after it are taken
    // apart by hand ([logcatLine]): as one pattern, `\s+(.*?)\s*: (.*)`, a line with this head, a
    // long run of blanks and no ": " was tried in every way there is, which for 4,000 blanks took
    // half a minute on the UI thread and for a line of 250,000 did not end.
    private val logcatHead = Regex("""^(\d\d-\d\d \d\d:\d\d:\d\d\.\d{3})\s+\d+\s+\d+\s+([VDIWEFA])(?=\s)""")
    private val stamped = Regex("""^\[?(\d{4}-\d\d-\d\d[T ]\d\d:\d\d:\d\d(?:[.,]\d+)?(?:Z|[+-]\d\d:?\d\d)?)\]?\s+(.*)$""")
    private val clock = Regex("""^\[?(\d\d:\d\d:\d\d(?:[.,]\d+)?)\]?\s+(.*)$""")

    fun parse(text: String, number: Int, previous: LogLine?): LogLine {
        // Tabs (a stack trace's indent) as the spaces a terminal shows; a font has no glyph for them.
        val raw = if ('\t' in text) text.replace("\t", "    ") else text
        logcatLine(raw, number)?.let { return it }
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

    // A line of `logcat -v threadtime`, or null: after the head come blanks, the tag, perhaps
    // blanks, ": " and the message, the tag ending at the first ": " there is. In one pass, and
    // to the letter what the pattern it was gave, which let neither the tag nor the message hold
    // a line break of any kind.
    private fun logcatLine(raw: String, number: Int): LogLine? {
        val head = logcatHead.find(raw) ?: return null
        var from = head.range.last + 1
        while (from < raw.length && isBlank(raw[from])) from++
        val lastBreak = raw.indexOfLast(::isBreak)
        var colon = raw.indexOf(": ", from)
        var checked = from
        while (colon >= 0) {
            var end = colon
            while (end > from && isBlank(raw[end - 1])) end--
            while (checked < end) if (isBreak(raw[checked++])) return null
            if (lastBreak < colon + 2) {
                val (time, letter) = head.destructured
                return LogLine(number, time, LogLevel.of(letter) ?: LogLevel.Info, raw.substring(from, end), raw.substring(colon + 2), raw)
            }
            colon = raw.indexOf(": ", colon + 1)
        }
        return null
    }

    // What `\s` and what a line break is to a pattern.
    private fun isBlank(c: Char): Boolean = c == ' ' || c in '\t'..'\r'

    private fun isBreak(c: Char): Boolean = c == '\n' || c == '\r' || c == '\u0085' || c == '\u2028' || c == '\u2029'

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

/** What [LogModel.openFile] reads: a file that can seek, read where it lies, or a stream, kept in memory as it comes. */
sealed class LogFile {
    /** A file read where it lies: lines are read from it when they are shown or filtered. */
    class Seekable(val channel: SeekableByteChannel) : LogFile()

    /** A stream (a pipe, a provider that hands over no file), whose bytes are kept in memory. */
    class Stream(val input: InputStream) : LogFile()
}

/**
 * A log being looked at: where each of its lines ends and its level, and which of them the
 * filter lets through. Lines arrive with [append] (a running logcat) or from a file opened with
 * [openFile], read once or followed as it grows.
 *
 * The text stays where it is: in the file, read where it lies, or as its bytes in memory for what
 * arrived otherwise. A line is read and taken apart when it is shown ([line]), and a filter reads
 * the lines in blocks; what is kept per line is nine bytes, so a log of a million lines fits a
 * phone's heap (the lines taken apart took 280 MB).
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
    // The log's text as UTF-8, in a file or in memory.
    private var bytes: LogBytes = MemoryBytes()

    // Where each line ends in `bytes`, its line break included, and where the first one starts:
    // a log that was cleared while its file is followed starts further on.
    private var ends = LongArray(INITIAL)
    private var origin = 0L

    // Each line's level by ordinal, with CONTINUED where it continues the line before.
    private var flags = ByteArray(INITIAL)
    private var count = 0

    // Where the line whose break has not arrived yet starts.
    private var lineStart = 0L

    // The line taken apart last while reading, which a stack trace's next line continues.
    private var previous: LogLine? = null
    private val tally = IntArray(LogLevel.entries.size)

    // Lines read and taken apart lately, by index: the rows in view are asked for every frame.
    private val cacheIndex = IntArray(CACHE) { -1 }
    private val cacheLine = arrayOfNulls<LogLine>(CACHE)
    private var lineBuffer = ByteArray(1024)

    // The bytes of some whole lines read lately in one go, from `windowStart` to `windowEnd` of
    // `windowOf`: a list that jumped asks for the rows in view one after another, and reading
    // each from the file was a call into the system per row.
    private var window = ByteArray(0)
    private var windowOf: LogBytes? = null
    private var windowStart = 0L
    private var windowEnd = 0L
    private var blockBuffer = ByteArray(0)

    // How many words of the filter each line of a block holds.
    private var holds = IntArray(0)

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

    /** Whether the log is a file opened with [openFile], and no longer what its host feeds it. */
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
     * feeding: logcat is stopped.
     */
    var onOpen: (() -> Unit)? = null

    /** How many lines the log has. */
    val total: Int get() = count

    /**
     * The line at [index] in the log, read and taken apart now unless it was lately. A line that
     * can no longer be read (the file changed under the viewer) says so in its text.
     */
    fun line(index: Int): LogLine {
        if (index !in 0 until count) throw IndexOutOfBoundsException("Line $index of $count")
        val slot = index and (CACHE - 1)
        if (cacheIndex[slot] == index) return cacheLine[slot]!!
        val text = textOf(index)
        val made = if (flags[index].toInt() and CONTINUED != 0) {
            // It takes the time, level and source of the head of its stack trace.
            var head = index - 1
            while (head > 0 && flags[head].toInt() and CONTINUED != 0) head--
            LogParser.parse(text, index + 1, line(head))
        } else {
            LogParser.parse(text, index + 1, null)
        }
        remember(index, made)
        return made
    }

    /** The line shown at [row] of the list. */
    fun shownLine(row: Int): LogLine = line(shown[row])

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
     * can be handed over piece by piece; [flush] takes a last line without one. Only a log in
     * memory takes text: a file opened is what it says.
     */
    fun append(text: String) {
        if (text.isEmpty()) return
        val memory = bytes as? MemoryBytes ?: return
        val encoded = text.encodeToByteArray()
        val base = memory.size
        memory.add(encoded)
        val before = rowCount
        ingest(encoded, 0, encoded.size, base)
        publish(before)
    }

    /** Takes the text after the last line break as a line of its own. */
    fun flush() {
        val end = bytes.size
        if (lineStart >= end) return
        val before = rowCount
        val words = if (filtering) null else words()
        addLine(null, 0, 0, end, words, minLevel)
        publish(before)
    }

    /** Adds whole lines. */
    fun addLines(raw: List<String>) {
        if (raw.isEmpty()) return
        val text = StringBuilder()
        for (line in raw) text.append(line).append('\n')
        append(text.toString())
    }

    /** That the log was just cleared, and the way back. */
    val said = Said()

    /**
     * Forgets every line, as a log that was cleared or rotated; what is still written goes on from
     * where it is. For a few seconds [said] offers to put them back, before those that came since.
     */
    fun clear() {
        val before = Lines(bytes, origin, ends, flags, count)
        // One still being read goes on into the same bytes.
        if (bytes is MemoryBytes && !reading) {
            bytes = MemoryBytes()
            lineStart = 0
        }
        forget(lineStart)
        if (before.count > 0) said.tell("Log cleared") { putBack(before) }
    }

    /** The lines of a log that was cleared: where each ends in [bytes], and its level. */
    private class Lines(val bytes: LogBytes, val origin: Long, val ends: LongArray, val flags: ByteArray, val count: Int)

    // Puts the lines that were cleared before those that came since: their ends are where they were,
    // the newer ones' too in a file, and in memory after the bytes that were there.
    private fun putBack(before: Lines) {
        val since = Lines(bytes, origin, ends, flags, count)
        val newest = previous
        var moved = 0L
        if (since.bytes !== before.bytes) {
            moved = before.bytes.size
            val memory = before.bytes as MemoryBytes
            val piece = ByteArray(PIECE)
            var at = 0L
            while (at < since.bytes.size) {
                val n = since.bytes.readSome(at, piece, piece.size)
                memory.add(piece, 0, n)
                at += n
            }
            bytes = memory
        }
        lineStart += moved
        forget(before.origin)
        count = before.count + since.count
        ends = before.ends.copyOf(maxOf(INITIAL, count))
        flags = before.flags.copyOf(maxOf(INITIAL, count))
        for (i in 0 until since.count) {
            ends[before.count + i] = since.ends[i] + moved
            flags[before.count + i] = since.flags[i]
        }
        for (i in 0 until count) if (flags[i].toInt() and CONTINUED == 0) tally[flags[i].toInt() and LEVEL]++
        previous = newest
        counts = tally.copyOf()
        refilter()
    }

    override fun release() {
        said.release()
        super.release()
    }

    /** Selects the line at [row] of the list, or nothing when it already was. */
    fun select(row: Int) {
        val index = shown.getOrNull(row) ?: return
        selected = if (selected == index) -1 else index
        // Looking at a line stops the list from running away under it.
        if (selected >= 0) follow = false
    }

    /** Shows the stream [input] gives in place of what the log held, as [openFile] does; its bytes are kept in memory. */
    fun open(name: String, input: () -> InputStream) = openFile(name) { LogFile.Stream(input()) }

    /**
     * Shows the file called [name] in place of what the log held. [file] is asked for it away from
     * the UI thread; a [LogFile.Seekable] is read where it lies, in pieces whose lines are taken
     * apart once for their levels and appear as they are read. With [follow] the file is watched
     * as it grows, as `tail -f` does, and read again from its start when it becomes shorter
     * (rotated, or cleared). Reading stops where memory runs out, and [notice] says so.
     */
    fun openFile(name: String, follow: Boolean = false, file: () -> LogFile) {
        begin(name, null) { mine ->
            // Not cancelled half way: what it opened would stay open.
            val source = withContext(NonCancellable + io) { file() }
            when (source) {
                is LogFile.Seekable -> {
                    val store = ChannelBytes(source.channel)
                    // Closed by whatever replaces it, so that the lines stay readable while shown.
                    if (opened == mine) bytes = store else store.close()
                    take(store, follow)
                }
                is LogFile.Stream -> try {
                    take(source.input, bytes as MemoryBytes)
                } finally {
                    withContext(NonCancellable + io) { runCatching { source.input.close() } }
                }
            }
        }
    }

    /** Asks for a file with [window]'s picker and opens it. */
    fun pick(window: Window) {
        launch { window.pickFiles().firstOrNull()?.let { show(it) } }
    }

    /** Opens [file], one that was picked or dropped onto the window. */
    fun openPicked(file: PickedFile) {
        launch { show(file) }
    }

    private suspend fun show(file: PickedFile) {
        // The picker hands over a file whole; it is read where it is (FEEDBACK 133).
        val content = try {
            file.read()
        } catch (e: Exception) {
            notice = "${file.name} could not be read. ${reasonOf(e)}"
            return
        }
        val store = ArrayBytes(content)
        begin(file.name, store) { take(store, follow = false) }
    }

    // Puts a file in place of the log and reads it with [read], away from what was there.
    private fun begin(name: String, store: LogBytes?, read: suspend (Int) -> Unit) {
        reader?.cancel()
        // The lines cleared from the log before have no place in this one.
        said.dismiss()
        val mine = ++opened
        onOpen?.invoke()
        runCatching { bytes.close() }
        bytes = store ?: MemoryBytes()
        lineStart = 0
        forget(0)
        title = name
        fromFile = true
        notice = null
        reading = true
        reader = launch {
            try {
                read(mine)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                notice = "$name could not be read. ${reasonOf(e)}"
            } finally {
                // Unless another file was opened meanwhile, whose reading this is not.
                if (opened == mine) reading = false
            }
        }
    }

    // A file that lies somewhere: read a piece at a time away from the UI thread, whose lines are
    // taken apart on it; followed, it is looked at again every half second.
    private suspend fun take(store: LogBytes, follow: Boolean) {
        val buffer = ByteArray(PIECE)
        var at = 0L
        while (true) {
            val size = withContext(io) { store.size }
            if (size < at) {
                // Rotated or cleared: its lines are no longer the ones held, nor those that could be put back.
                said.dismiss()
                lineStart = 0
                forget(0)
                at = 0
            }
            while (at < size) {
                val n = withContext(io) { store.readSome(at, buffer, minOf(PIECE.toLong(), size - at).toInt()) }
                if (n <= 0) break
                val before = rowCount
                ingest(buffer, 0, n, at)
                at += n
                publish(before)
                if (!room()) {
                    notice = "Only the first $total lines fit in memory"
                    return
                }
            }
            if (!follow) break
            delay(FOLLOW_MILLIS)
        }
        flush()
    }

    // A stream: its pieces kept in [memory] as they come.
    private suspend fun take(stream: InputStream, memory: MemoryBytes) {
        val buffer = ByteArray(PIECE)
        while (true) {
            val n = withContext(io) { stream.read(buffer, 0, buffer.size) }
            if (n < 0) break
            if (n == 0) continue
            val base = memory.size
            memory.add(buffer, 0, n)
            val before = rowCount
            ingest(buffer, 0, n, base)
            publish(before)
            if (!room()) {
                notice = "Only the first $total lines fit in memory"
                return
            }
        }
        flush()
    }

    // Takes the lines whose breaks are in piece[from, to), whose first byte lies at [base] of the
    // log's bytes. A line is cut only at its break, so no character of several bytes is cut in two.
    private fun ingest(piece: ByteArray, from: Int, to: Int, base: Long) {
        val words = if (filtering) null else words()
        val level = minLevel
        var i = from
        while (i < to) {
            var at = i
            while (at < to && piece[at] != NEWLINE) at++
            if (at == to) break
            addLine(piece, from, base, base + (at + 1 - from), words, level)
            i = at + 1
        }
        // A line longer than a piece is taken as it comes.
        val end = base + (to - from)
        if (end - lineStart >= PIECE) addLine(piece, from, base, end, words, level)
    }

    // Takes the line from [lineStart] to [end]: from [piece] where it lies there, else read back.
    // [words] lets it through the filter at once; null while a pass is under way, which comes to it.
    private fun addLine(piece: ByteArray?, from: Int, base: Long, end: Long, words: List<Word>?, level: LogLevel) {
        val start = lineStart
        val text = if (piece != null && start >= base) {
            decode(piece, from + (start - base).toInt(), from + (end - base).toInt())
        } else {
            read(start, end)
        }
        val line = LogParser.parse(text, count + 1, previous)
        previous = line
        if (count == ends.size) {
            ends = ends.copyOf(count * 2)
            flags = flags.copyOf(count * 2)
        }
        ends[count] = end
        flags[count] = (line.level.ordinal or (if (line.continued) CONTINUED else 0)).toByte()
        if (!line.continued) tally[line.level.ordinal]++
        if (words != null && passes(line, words, level)) {
            if (rows.size == rowCount) rows = rows.copyOf(maxOf(rows.size * 2, INITIAL))
            rows[rowCount++] = count
        }
        // The newest lines are the ones in view while the log is followed.
        remember(count, line)
        count++
        lineStart = end
    }

    private fun publish(rowsBefore: Int) {
        counts = tally.copyOf()
        if (rowCount != rowsBefore) shown = ShownLines(rows, rowCount)
    }

    // Forgets every line; the next one starts at [from] of the log's bytes.
    private fun forget(from: Long) {
        pass?.cancel()
        pass = null
        filtering = false
        origin = from
        ends = LongArray(INITIAL)
        flags = ByteArray(INITIAL)
        count = 0
        previous = null
        tally.fill(0)
        counts = IntArray(LogLevel.entries.size)
        rows = IntArray(0)
        rowCount = 0
        shown = ShownLines(rows, 0)
        selected = -1
        cacheIndex.fill(-1)
        cacheLine.fill(null)
        windowOf = null
    }

    private fun remember(index: Int, line: LogLine) {
        val slot = index and (CACHE - 1)
        cacheIndex[slot] = index
        cacheLine[slot] = line
    }

    private fun startOf(index: Int): Long = if (index == 0) origin else ends[index - 1]

    // A line's text from the window when it lies there; else the window moves to it, taking a
    // few lines before it (a list scrolled upwards asks for them next) and as many after it as
    // fit in WINDOW.
    private fun textOf(index: Int): String {
        val start = startOf(index)
        val end = ends[index]
        if (windowOf !== bytes || start < windowStart || end > windowEnd) {
            if (end - start > WINDOW) return read(start, end)
            val from = startOf(maxOf(0, index - BEFORE))
            var last = index
            var low = index + 1
            var high = count - 1
            // The last line that still ends within WINDOW of `from`.
            while (low <= high) {
                val middle = (low + high) ushr 1
                if (ends[middle] - from <= WINDOW) {
                    last = middle
                    low = middle + 1
                } else {
                    high = middle - 1
                }
            }
            if (!fill(from, ends[last])) return read(start, end)
        }
        return decode(window, (start - windowStart).toInt(), (end - windowStart).toInt())
    }

    // Reads the bytes from [start] to [end] into the window; false where they could not be read.
    private fun fill(start: Long, end: Long): Boolean {
        val length = (end - start).toInt()
        if (window.size < length) window = ByteArray(maxOf(length, WINDOW.toInt()))
        windowOf = null
        try {
            bytes.read(start, window, length)
        } catch (e: IOException) {
            return false
        }
        windowOf = bytes
        windowStart = start
        windowEnd = end
        return true
    }

    private fun read(start: Long, end: Long): String {
        val length = (end - start).toInt()
        if (lineBuffer.size < length) lineBuffer = ByteArray(maxOf(length, lineBuffer.size * 2))
        try {
            bytes.read(start, lineBuffer, length)
        } catch (e: IOException) {
            return "(this line could not be read: ${e.message ?: e})"
        }
        return decode(lineBuffer, 0, length)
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
        if (at >= count) {
            show(found)
            return
        }
        filtering = true
        pass = launch {
            // Lines that arrive meanwhile lengthen the log, and the pass goes on to its new end.
            while (at < count) {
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
    // gives where it stopped. A level alone needs no text; words are looked for in the bytes.
    private fun slice(into: Rows, from: Int, words: List<Word>, level: LogLevel, least: Int): Int {
        val started = TimeSource.Monotonic.markNow()
        var i = from
        val end = count
        val lowest = level.ordinal
        while (i < end) {
            val stop = minOf(end, i + CHECK)
            if (words.isEmpty()) {
                while (i < stop) {
                    if (flags[i].toInt() and LEVEL >= lowest) into.add(i)
                    i++
                }
            } else {
                while (i < stop) i = block(into, i, stop, words, lowest)
            }
            if (i - from >= least && started.elapsedNow() >= sliceTime) break
        }
        return i
    }

    // Reads lines from [from] towards [stop] as one block of at most BLOCK bytes (but one line in
    // any case), lets through those of the level with every word, and gives where it stopped.
    // Each word is looked for through the whole block, a line at a time from its first find on.
    private fun block(into: Rows, from: Int, stop: Int, words: List<Word>, lowest: Int): Int {
        val start = startOf(from)
        var last = stop
        while (last > from + 1 && ends[last - 1] - start > BLOCK) last = from + (last - from) / 2
        val length = (ends[last - 1] - start).toInt()
        if (blockBuffer.size < length) blockBuffer = ByteArray(maxOf(length, BLOCK))
        try {
            bytes.read(start, blockBuffer, length)
        } catch (_: IOException) {
            // Lines that cannot be read are not shown.
            return last
        }
        // A byte a character: positions in it are those in the bytes, and the platform's fast
        // search for a character does the looking.
        val latin = String(blockBuffer, 0, length, Charsets.ISO_8859_1)
        if (holds.size < last - from) holds = IntArray(maxOf(last - from, CHECK))
        holds.fill(0, 0, last - from)
        for (word in words) word.mark(latin, blockBuffer, ends, start, from, last, holds)
        for (i in from until last) {
            if (holds[i - from] == words.size && flags[i].toInt() and LEVEL >= lowest) into.add(i)
        }
        return last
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
     * A word of the filter, looked for without regard to case. A word in ASCII, as most are in
     * logs, is compared by ASCII's capitals and small letters, in the bytes of a block of lines
     * read as one character a byte: the platform's fast search finds its first letter, small or
     * capital, and only there is the rest compared. The bytes of other letters (128 and up) match
     * nothing in it. A word with other letters is compared as text, line by line, where a letter
     * may match more than its two forms.
     */
    private class Word(private val text: String) {
        private val ascii = text.all { it.code < 128 }
        private val folded = CharArray(text.length) { fold(text[it]) }
        private val small = folded[0]
        private val capital = text[0].uppercaseChar()

        fun isIn(line: String): Boolean =
            if (ascii) find(line, 0) >= 0 else line.contains(text, ignoreCase = true)

        /**
         * Counts in [found] (by line, from [from]) the lines from [from] to [last] that hold the
         * word; [latin] is their bytes as characters, from [start] of the log, which [ends] divides.
         */
        fun mark(latin: String, bytes: ByteArray, ends: LongArray, start: Long, from: Int, last: Int, found: IntArray) {
            if (!ascii) {
                var at = 0
                for (i in from until last) {
                    val end = (ends[i] - start).toInt()
                    if (decode(bytes, at, end).contains(text, ignoreCase = true)) found[i - from]++
                    at = end
                }
                return
            }
            var line = from
            var position = 0
            while (true) {
                val hit = find(latin, position)
                if (hit < 0) return
                while (ends[line] - start <= hit) line++
                val end = (ends[line] - start).toInt()
                if (hit + folded.size <= end) {
                    // Once is enough: on with the next line.
                    found[line - from]++
                    if (++line >= last) return
                    position = end
                } else {
                    // Across the cut of a line longer than a piece.
                    position = hit + 1
                }
            }
        }

        // Where the word stands in [line] from [from] on, or -1.
        private fun find(line: String, from: Int): Int {
            val n = folded.size
            val lastStart = line.length - n
            var a = line.indexOf(small, from)
            var b = if (capital != small) line.indexOf(capital, from) else -1
            while (a >= 0 || b >= 0) {
                val at = if (b < 0 || (a >= 0 && a < b)) a else b
                if (at > lastStart) return -1
                var k = 1
                while (k < n && fold(line[at + k]) == folded[k]) k++
                if (k == n) return at
                if (at == a) a = line.indexOf(small, at + 1) else b = line.indexOf(capital, at + 1)
            }
            return -1
        }

        private companion object {
            // ASCII's capitals to small letters; everything else stays.
            fun fold(c: Char): Char = if (c in 'A'..'Z') c + 32 else c
        }
    }

    private companion object {
        /** How much of a file is read and taken apart at a time, and the longest line. */
        const val PIECE = 256 * 1024
        const val NEWLINE = '\n'.code.toByte()

        const val INITIAL = 1024
        const val CONTINUED = 0x10
        const val LEVEL = 0x0F

        /** The lines read and taken apart that are kept, a power of two. */
        const val CACHE = 512

        /** How much of the log is read at a time for the lines shown, and how many lines before the one asked for. */
        const val WINDOW = 16L * 1024
        const val BEFORE = 8

        /** How much of the log a filter reads at a time. */
        const val BLOCK = 512 * 1024

        /** How often a followed file is looked at. */
        const val FOLLOW_MILLIS = 500L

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

// A line's text from its bytes, without its line break.
private fun decode(bytes: ByteArray, from: Int, to: Int): String {
    var end = to
    if (end > from && bytes[end - 1] == '\n'.code.toByte()) end--
    if (end > from && bytes[end - 1] == '\r'.code.toByte()) end--
    return String(bytes, from, end - from, Charsets.UTF_8)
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

package dev.kpui.examples.apps.logs

import dev.kpui.*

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
 * A log being looked at: its lines, taken apart once, and which of them the filter lets through.
 * Lines arrive with [append] (a file read at once, or followed as it grows, or a running
 * logcat), the filter is [query] and [minLevel].
 */
class LogModel(
    /** What the log is, for the title: a file's name, "logcat", ... */
    val title: String = "log",
) : Entity() {
    private val lines = ArrayList<LogLine>()
    private var partial = ""

    /** How many lines of each level there are, by [LogLevel.ordinal]. */
    var counts by state(IntArray(LogLevel.entries.size))
        private set

    /** The indices into the log of the lines the filter lets through, in order. */
    var shown by state(IntArray(0))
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
        // Only the new lines need the filter.
        val added = filtered(from, lines.size)
        if (added.isNotEmpty()) shown = shown + added
    }

    /** Forgets every line, as a log that was cleared or rotated. */
    fun clear() {
        lines.clear()
        partial = ""
        counts = IntArray(LogLevel.entries.size)
        shown = IntArray(0)
        selected = -1
    }

    /** Selects the line at [row] of the list, or nothing when it already was. */
    fun select(row: Int) {
        val index = shown.getOrNull(row) ?: return
        selected = if (selected == index) -1 else index
        // Looking at a line stops the list from running away under it.
        if (selected >= 0) follow = false
    }

    private fun refilter() {
        shown = filtered(0, lines.size)
    }

    private fun filtered(from: Int, to: Int): IntArray {
        val words = query.trim().split(' ').filter { it.isNotEmpty() }
        val out = IntArray(to - from)
        var n = 0
        for (i in from until to) {
            val line = lines[i]
            if (line.level < minLevel) continue
            if (words.isNotEmpty() && words.any { !line.raw.contains(it, ignoreCase = true) }) continue
            out[n++] = i
        }
        return out.copyOf(n)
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

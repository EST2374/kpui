package dev.kpui.editor.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock

/** Where a [LocalHistory] keeps its texts, each by a name of letters, digits and dashes. */
interface HistoryStore {
    /** A text that is kept: its [name], how large it is and when it was written last, in milliseconds since 1970. */
    class Entry(val name: String, val bytes: Long, val modified: Long)

    /** The text kept under [name], or `null` without one. */
    suspend fun read(name: String): String?

    /** Keeps [text] under [name], in the place of what was there. */
    suspend fun write(name: String, text: String)

    /** Forgets the text under [name], if there is one. */
    suspend fun delete(name: String)

    /** All that is kept. */
    suspend fun entries(): List<Entry>
}

/** What ended a state of a file. */
enum class StateEnd {
    /** The editor wrote another text. */
    Changed,

    /** Another program did, or Git. */
    Replaced,

    /** The file was deleted. */
    Deleted,
}

/**
 * The texts that a file had, the last one first; the one it has now is not among them. Only the
 * first is kept whole, each other one as what differs from the one after it, since most changes
 * are small.
 */
class FileHistory private constructor(val path: String, private val states: List<State>) {
    /** A file at [path] that has none yet. */
    constructor(path: String) : this(path, emptyList())

    // The text is what the next one has before [head] and in its last [tail] characters, with [middle] in between.
    private class State(val until: Long, val end: StateEnd, val head: Int, val tail: Int, val middle: String)

    /** How many there are. */
    val size: Int get() = states.size

    /** When the state at [index] ended, in milliseconds since 1970. */
    fun until(index: Int): Long = states[index].until

    /** What ended the state at [index]. */
    fun end(index: Int): StateEnd = states[index].end

    /** The text of the state at [index]. */
    fun text(index: Int): String {
        var text = ""
        for (at in 0..index) text = states[at].on(text)
        return text
    }

    private fun State.on(next: String): String = buildString(head + middle.length + tail) {
        append(next, 0, head)
        append(middle)
        append(next, next.length - tail, next.length)
    }

    /**
     * The history with [text], which the file had until now. Older states are thinned out: of the
     * last day one in ten minutes stays, of the last week one an hour, after that one a day, and
     * after thirty days none. What ended otherwise than by a change here stays all that time.
     */
    fun plus(text: String, until: Long, end: StateEnd): FileHistory {
        val kept = kept(until)
        val out = ArrayList<State>(kept.size + 1)
        out += State(until, end, 0, 0, text)
        var next = text
        var before = ""
        var room = MOST_CHARS
        for ((at, state) in states.withIndex()) {
            before = state.on(before)
            // Saved once more, or deleted as it was saved last.
            if (at !in kept || at == 0 && before == text) continue
            var head = 0
            val most = minOf(before.length, next.length)
            while (head < most && before[head] == next[head]) head++
            var tail = 0
            while (tail < most - head && before[before.length - 1 - tail] == next[next.length - 1 - tail]) tail++
            val middle = before.substring(head, before.length - tail)
            room -= middle.length
            if (room < 0 || out.size == MOST_STATES) break
            out += State(state.until, state.end, head, tail, middle)
            next = before
        }
        return FileHistory(path, out)
    }

    // Which of them stay. From the oldest on, so that the next time the same ones do.
    private fun kept(now: Long): Set<Int> {
        val out = HashSet<Int>()
        var last = Long.MIN_VALUE
        for (at in states.indices.reversed()) {
            val state = states[at]
            val age = now - state.until
            if (age > LONGEST) continue
            val gap = if (age < HOUR) 0L else if (age < DAY) 10 * MINUTE else if (age < 7 * DAY) HOUR else DAY
            if (state.end == StateEnd.Changed && last != Long.MIN_VALUE && state.until - last < gap) continue
            if (state.end == StateEnd.Changed) last = state.until
            out += at
        }
        return out
    }

    /** The same history of a file that is at [path] now. */
    fun movedTo(path: String): FileHistory = FileHistory(path, states)

    /** The history as text, which [decode] reads. */
    fun encode(): String = buildString {
        append(MARK).append('\n').append(path).append('\n')
        for (state in states) {
            append(state.until).append(' ').append(state.end.name).append(' ').append(state.head).append(' ').append(state.tail).append(' ').append(state.middle.length).append('\n')
            append(state.middle).append('\n')
        }
    }

    companion object {
        private const val MARK = "kpui history 1"
        private const val MOST_STATES = 200
        private const val MOST_CHARS = 4 * 1024 * 1024
        internal const val MINUTE = 60_000L
        internal const val HOUR = 60 * MINUTE
        internal const val DAY = 24 * HOUR

        /** How long a state is kept, in milliseconds. */
        const val LONGEST: Long = 30 * DAY

        /** Reads what [encode] wrote, as far as it goes: a program that was ended may have left half of it. `null` for something else. */
        fun decode(encoded: String): FileHistory? {
            fun lineEnd(from: Int): Int? = encoded.indexOf('\n', from).takeIf { it >= 0 }
            val first = lineEnd(0) ?: return null
            if (encoded.substring(0, first) != MARK) return null
            val second = lineEnd(first + 1) ?: return null
            val states = ArrayList<State>()
            var length = 0
            var at = second + 1
            while (at < encoded.length) {
                val end = lineEnd(at) ?: break
                val fields = encoded.substring(at, end).split(' ')
                if (fields.size != 5) break
                val until = fields[0].toLongOrNull() ?: break
                val how = StateEnd.entries.firstOrNull { it.name == fields[1] } ?: break
                val (head, tail, size) = fields.drop(2).map { it.toIntOrNull()?.takeIf { number -> number >= 0 } ?: -1 }
                if (minOf(head, tail, size) < 0 || head.toLong() + tail > length || end + 1L + size > encoded.length) break
                states += State(until, how, head, tail, encoded.substring(end + 1, end + 1 + size))
                length = head + tail + size
                at = end + size + 2
            }
            return FileHistory(encoded.substring(first + 1, second), states)
        }
    }
}

/** A file that was deleted: the [path] it had, and when, in milliseconds since 1970. */
data class DeletedFile(val path: String, val at: Long)

/**
 * The texts that files had before the editor, or another program while it was open, wrote others,
 * for thirty days and whether the project is in Git or not: a file saves itself while somebody
 * types, so what was there before is nowhere else. [now] is the time in milliseconds since 1970.
 *
 * Nothing here fails: a file is saved also where its history cannot be.
 */
class LocalHistory(private val store: HistoryStore, private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() }) {
    private val lock = Mutex()

    // When a state of a file was kept last.
    private val last = HashMap<String, Long>()
    private var isTidy = false

    /** The time by which [FileHistory.until] is measured. */
    fun time(): Long = now()

    /**
     * Keeps the [text] that the file at [path] has, before [end] comes over it, unless [next],
     * the text it gets, is the same. While somebody types, which saves the file every few
     * seconds, one in a minute is kept, and [text] is asked for no more often.
     */
    suspend fun keep(path: String, end: StateEnd, next: String? = null, text: suspend () -> String?) {
        quietly { kept(path, end, next, text) }
    }

    private suspend fun kept(path: String, end: StateEnd, next: String?, text: suspend () -> String?) {
        val time = now()
        val before = last[path]
        if (end == StateEnd.Changed && before != null && time - before in 0 until FileHistory.MINUTE) return
        if ('\n' in path) return
        val had = text() ?: return
        if (had.isEmpty() || had.length > LARGEST || had == next) return
        val name = nameOf(path)
        store.write(name, (stored(path) ?: FileHistory(path)).plus(had, time, end).encode())
        last[path] = time
        if (end == StateEnd.Deleted) {
            val others = deletions().filter { it.path != path && time - it.at < FileHistory.LONGEST }
            store.write(DELETED, (listOf(DeletedFile(path, time)) + others).take(MOST_DELETED).joinToString("") { "${it.at} ${it.path}\n" })
        }
        if (!isTidy) {
            isTidy = true
            tidy(time)
        }
    }

    /** What is known of the file at [path]. */
    suspend fun of(path: String): FileHistory = quietly { stored(path) } ?: FileHistory(path)

    /** The files below [root] that were deleted from the editor, the last one first; some may be there again. */
    suspend fun deletedBelow(root: String): List<DeletedFile> = quietly { deletions().filter { PathText.isInside(it.path, root) } }.orEmpty()

    /** The files at the first of each pair are at the second now, and their histories with them. */
    suspend fun moved(paths: List<Pair<String, String>>) {
        quietly {
            val names = store.entries().mapTo(HashSet()) { it.name }
            for ((from, to) in paths) {
                if (nameOf(from) !in names) continue
                val history = stored(from) ?: continue
                // One that another file had at the new place is worth less than that of the file itself.
                store.write(nameOf(to), history.movedTo(to).encode())
                store.delete(nameOf(from))
                last.remove(from)?.let { last[to] = it }
            }
        }
    }

    private suspend fun stored(path: String): FileHistory? =
        // Two paths can have one name, by a very small chance.
        store.read(nameOf(path))?.let { FileHistory.decode(it) }?.takeIf { it.path == path }

    private suspend fun deletions(): List<DeletedFile> = store.read(DELETED).orEmpty().lineSequence().mapNotNull { line ->
        val at = line.substringBefore(' ').toLongOrNull()
        if (at == null) null else DeletedFile(line.substringAfter(' '), at)
    }.toList()

    // Those of files that nobody has touched for long, and the oldest where all take too much room.
    private suspend fun tidy(time: Long) {
        var room = MOST_BYTES
        for (entry in store.entries().sortedByDescending { it.modified }) {
            room -= entry.bytes
            if (entry.name != DELETED && (room < 0 || time - entry.modified > FileHistory.LONGEST)) store.delete(entry.name)
        }
    }

    private suspend fun <T> quietly(work: suspend () -> T): T? = lock.withLock {
        try {
            work()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            null
        }
    }

    private companion object {
        const val DELETED = "deleted"
        const val MOST_DELETED = 500
        const val LARGEST = 1024 * 1024
        const val MOST_BYTES = 200L * 1024 * 1024

        // A path is no file name.
        fun nameOf(path: String): String = FileMark.of(path).hash.toULong().toString(16).padStart(16, '0')
    }
}

/** The files of [fs], each with what it had before it is written, moved or deleted from here kept in [history]. */
class RecordedFs(private val fs: ProjectFs, override val history: LocalHistory) : ProjectFs by fs {
    override suspend fun write(path: String, text: String) {
        history.keep(path, StateEnd.Changed, next = text) { fs.readIfText(path) }
        fs.write(path, text)
    }

    override suspend fun rename(from: String, to: String) {
        val files = filesOf(from, MOST_MOVED)
        fs.rename(from, to)
        history.moved(files.map { it to to + it.substring(from.length) })
    }

    override suspend fun delete(path: String) {
        for (file in filesOf(path, MOST_KEPT)) history.keep(file, StateEnd.Deleted) { fs.readIfText(file) }
        fs.delete(path)
    }

    // The file at [path], or those in that folder, near ones first and no more than [most]: a folder
    // can hold all that a build made. What is behind a link stays there.
    private suspend fun filesOf(path: String, most: Int): List<String> = try {
        if (fs.isFolder(path) != true) listOf(path) else {
            val out = ArrayList<String>()
            val folders = ArrayDeque(listOf(path))
            while (folders.isNotEmpty() && out.size < most) for (entry in fs.list(folders.removeFirst())) {
                if (entry.isLink) continue
                if (entry.isDirectory) folders += entry.path else if (out.size < most) out += entry.path
            }
            out
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        emptyList()
    }

    private companion object {
        const val MOST_KEPT = 300
        const val MOST_MOVED = 5000
    }
}

/** How long ago something was that is [millis] milliseconds old, as Git says it. */
fun ago(millis: Long): String {
    fun count(number: Long, unit: String) = if (number == 1L) "1 $unit ago" else "$number ${unit}s ago"
    return when {
        millis < FileHistory.MINUTE -> "just now"
        millis < FileHistory.HOUR -> count(millis / FileHistory.MINUTE, "minute")
        millis < FileHistory.DAY -> count(millis / FileHistory.HOUR, "hour")
        else -> count(millis / FileHistory.DAY, "day")
    }
}

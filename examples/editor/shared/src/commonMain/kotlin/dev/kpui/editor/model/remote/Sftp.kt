package dev.kpui.editor.model.remote

import dev.kpui.editor.model.debug.ByteLink
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.concurrent.Volatile

/**
 * The files of another machine over SFTP, the protocol every SSH server speaks beside its
 * shell (version 3, `draft-ietf-secsh-filexfer-02`, which OpenSSH has). [link] carries its
 * bytes: the input and output of `ssh -s host sftp`, so that the system's own `ssh` logs in,
 * with the user's keys and settings, and nothing is installed on the other side.
 *
 * Requests are numbered and answered in any order, so several can be on their way: a file is
 * read and written in pieces of [PIECE] bytes, [AHEAD] of them at a time, since each answer
 * takes the way there and back. Call [start] first. What the server refuses is a
 * [RemoteException] with its reason.
 */
class Sftp(private val link: ByteLink, private val scope: CoroutineScope) {
    /**
     * What a server says about a file: its [size] in bytes, its [mode] (the kind and the
     * permissions as Unix has them) and when it was last [modified], in seconds since 1970; each
     * `null` where it did not say.
     */
    class Attributes(val size: Long?, val mode: Int?, val modified: Long?) {
        /** Whether it is a folder. */
        val isFolder: Boolean get() = mode != null && mode and KIND == FOLDER

        /** Whether it is a link to something else. */
        val isLink: Boolean get() = mode != null && mode and KIND == LINK
    }

    /** One of a folder's entries, as [list] gives them: its [name] and what the server says about it, a link not followed. */
    class Entry(val name: String, val attributes: Attributes)

    private val sending = Mutex()

    // Guards what waits for an answer, and is never held while something is sent: the answers
    // have to be taken while a long request is still on its way, or neither side would go on.
    private val book = Mutex()
    private val waiting = HashMap<Int, CompletableDeferred<SftpReader>>()
    private var nextId = 1

    @Volatile
    private var reading: Job? = null

    @Volatile
    private var ended: String? = null

    /** Whether the connection stands: not before [start], and not after it ended or was closed. */
    val isOpen: Boolean get() = reading != null && ended == null

    // Whether the server renames over a file that is there, in one step.
    @Volatile
    private var replaces = false

    /**
     * Says hello and waits for the server's answer. Where none comes it throws with what [said]
     * gives as the reason: what `ssh` complained about, where the caller knows.
     */
    suspend fun start(said: suspend () -> String? = { null }) {
        val buffer = SftpIncoming()
        val hello = try {
            link.send(SftpWriter(INIT).int(VERSION).packet())
            buffer.next(link, first = true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: RemoteException) {
            throw failure
        } catch (gone: Exception) {
            null
        } ?: throw RemoteException(said() ?: "The server sent nothing: is SFTP turned on there?")
        if (hello.byte() != VERSION_ANSWER) throw RemoteException("The server does not speak SFTP")
        val version = hello.int()
        if (version < VERSION) throw RemoteException("The server speaks SFTP $version, older than $VERSION")
        while (hello.left > 0) {
            val name = hello.text()
            hello.bytes()
            if (name == POSIX_RENAME) replaces = true
        }
        reading = scope.launch {
            var why = LOST
            try {
                while (true) {
                    val answer = buffer.next(link) ?: break
                    val kind = answer.byte()
                    val id = answer.int()
                    answer.kind = kind
                    book.withLock { waiting.remove(id) }?.complete(answer)
                }
            } catch (failure: RemoteException) {
                why = failure.message ?: why
            } catch (gone: CancellationException) {
                throw gone
            } catch (gone: Exception) {
                // The link itself broke.
            } finally {
                withContext(NonCancellable) {
                    said()?.let { why = it }
                    val left = book.withLock {
                        if (ended == null || ended == LOST) ended = why
                        waiting.values.toList().also { waiting.clear() }
                    }
                    for (one in left) one.completeExceptionally(RemoteException(why))
                }
            }
        }
    }

    /** Ends the connection; what still waits for an answer fails. */
    fun close() {
        link.close()
        reading?.cancel()
    }

    // Sends a request, whose number is put behind its kind, and gives the answer.
    private suspend fun ask(kind: Int, fill: SftpWriter.() -> Unit): SftpReader = asked(kind, fill).await()

    private suspend fun asked(kind: Int, fill: SftpWriter.() -> Unit): CompletableDeferred<SftpReader> {
        val answer = CompletableDeferred<SftpReader>()
        val id = book.withLock {
            ended?.let { throw RemoteException(it) }
            nextId++.also { waiting[it] = answer }
        }
        val packet = SftpWriter(kind).int(id).apply(fill).packet()
        try {
            sending.withLock { link.send(packet) }
        } catch (cancelled: CancellationException) {
            book.withLock { waiting.remove(id) }
            throw cancelled
        } catch (gone: Exception) {
            // What cannot be sent any more is a connection that ended, before the reading noticed.
            val why = book.withLock {
                waiting.remove(id)
                ended ?: LOST.also { ended = it }
            }
            throw RemoteException(why)
        }
        return answer
    }

    // An answer that only says how it went: nothing where it went well, else why not.
    private fun done(answer: SftpReader, doing: String, path: String, endIsFine: Boolean = false) {
        if (answer.kind != STATUS) throw RemoteException("$doing $path: the server answered something else")
        val code = answer.int()
        if (code == OK || endIsFine && code == END) return
        throw refused(code, answer, doing, path)
    }

    private fun refused(code: Int, answer: SftpReader, doing: String, path: String): RemoteException {
        val said = if (answer.left > 0) answer.text() else ""
        val why = when (code) {
            NO_SUCH_FILE -> "there is nothing of that name"
            DENIED -> "it is not allowed"
            else -> said.ifBlank { "the server refused" }.replaceFirstChar { it.lowercase() }
        }
        return RemoteException("$doing $path: $why", refused = code == DENIED)
    }

    /** [path] as the server has it: absolute, without `.` and `..`; `.` gives the folder it starts in. */
    suspend fun realPath(path: String): String {
        val answer = ask(REAL_PATH) { text(path) }
        if (answer.kind != NAME) done(answer, "Cannot find", path)
        if (answer.int() < 1) throw RemoteException("Cannot find $path")
        return answer.text()
    }

    /** What is at [path], links followed, or with [link] the link itself; `null` where there is nothing. */
    suspend fun attributes(path: String, link: Boolean = false): Attributes? {
        val answer = ask(if (link) LINK_STATUS else FILE_STATUS) { text(path) }
        if (answer.kind == ATTRIBUTES) return answer.attributes()
        if (answer.kind == STATUS && answer.int().let { it == NO_SUCH_FILE || it == NO_SUCH_PATH }) return null
        answer.at = 5
        done(answer, "Cannot look at", path)
        return null
    }

    /** The entries of the folder at [path], without `.` and `..`, in the server's order. */
    suspend fun list(path: String): List<Entry> {
        val handle = handle(ask(OPEN_FOLDER) { text(path) }, "Cannot list", path)
        val entries = ArrayList<Entry>()
        try {
            while (true) {
                val answer = ask(READ_FOLDER) { bytes(handle) }
                if (answer.kind != NAME) {
                    done(answer, "Cannot list", path, endIsFine = true)
                    break
                }
                repeat(answer.int()) {
                    val name = answer.text()
                    // How `ls -l` would show it, which nobody needs here.
                    answer.bytes()
                    val attributes = answer.attributes()
                    if (name != "." && name != "..") entries += Entry(name, attributes)
                }
            }
        } finally {
            closeQuietly(handle)
        }
        return entries
    }

    private fun handle(answer: SftpReader, doing: String, path: String): ByteArray {
        if (answer.kind != HANDLE) {
            done(answer, doing, path)
            throw RemoteException("$doing $path")
        }
        return answer.bytes()
    }

    // Gives a handle back, also when the work on it was called off. Nobody waits for the answer: the next request can go at once.
    private suspend fun closeQuietly(handle: ByteArray) {
        withContext(NonCancellable) {
            try {
                asked(CLOSE) { bytes(handle) }
            } catch (gone: Exception) {
                // The connection ended, and the handle with it.
            }
        }
    }

    /**
     * The bytes of the file at [path]. One of more than [atMost] bytes fails, before it is read
     * where the server says how large it is ([tooLarge] is the reason to give), and [stop] ends
     * the reading early: it sees the first piece and says whether the rest can be left, and
     * `null` is returned where it can.
     */
    suspend fun read(path: String, atMost: Long = Long.MAX_VALUE, tooLarge: () -> String = { "it is too large" }, stop: (first: ByteArray) -> Boolean = { false }): ByteArray? {
        val handle = handle(ask(OPEN) { text(path).int(READS).int(0) }, "Cannot read", path)
        try {
            // Asked together: how large it is, and its first piece, which is all there is of most files.
            val saying = asked(HANDLE_STATUS) { bytes(handle) }
            val start = asked(READ) { bytes(handle).long(0).int(PIECE) }
            val said = saying.await()
            // What the system makes up as it is read (`/proc`) says that it is empty.
            val size = if (said.kind == ATTRIBUTES) said.attributes().size?.takeIf { it > 0 } else null
            if (size != null && size > atMost) throw RemoteException("Cannot read $path: ${tooLarge()}")
            val pieces = ArrayList<ByteArray>()
            var total = 0L
            var ended = false

            // Keeps the piece that was asked for at [from]; a server may send less than was asked for, and the rest is asked for again.
            suspend fun keep(from: Long, answer: SftpReader) {
                var next = answer
                var got = 0
                while (true) {
                    if (next.kind != DATA) {
                        done(next, "Cannot read", path, endIsFine = true)
                        ended = true
                        return
                    }
                    val piece = next.bytes()
                    pieces += piece
                    got += piece.size
                    total += piece.size
                    if (total > atMost) throw RemoteException("Cannot read $path: ${tooLarge()}")
                    if (piece.isEmpty()) ended = true
                    if (ended || got >= PIECE || size != null && from + got >= size) return
                    val at = from + got
                    val left = PIECE - got
                    next = ask(READ) { bytes(handle).long(at).int(left) }
                }
            }

            keep(0, start.await())
            if (stop(pieces.firstOrNull() ?: ByteArray(0))) return null
            var at = PIECE.toLong()
            while (!ended && (size == null || at < size)) {
                // As many pieces at a time as are known to be there, or one where nothing is known.
                val asked = ArrayList<Pair<Long, CompletableDeferred<SftpReader>>>()
                while (asked.size < (if (size == null) 1 else AHEAD) && (asked.isEmpty() || at < size!!)) {
                    val from = at
                    asked += from to asked(READ) { bytes(handle).long(from).int(PIECE) }
                    at += PIECE
                }
                for ((from, waited) in asked) {
                    val answer = waited.await()
                    if (!ended) keep(from, answer)
                }
            }
            val all = ByteArray(total.toInt())
            var filled = 0
            for (piece in pieces) {
                piece.copyInto(all, filled)
                filled += piece.size
            }
            return all
        } finally {
            closeQuietly(handle)
        }
    }

    /** Puts [bytes] in the place of the file at [path], which is made where there is none; with [new] it fails where there is one. */
    suspend fun write(path: String, bytes: ByteArray, new: Boolean = false) {
        val doing = if (new) "Cannot make" else "Cannot write"
        val how = WRITES or CREATES or if (new) ONLY_NEW else EMPTIES
        val handle = handle(ask(OPEN) { text(path).int(how).int(0) }, doing, path)
        var closed = false
        try {
            var at = 0
            while (at < bytes.size) {
                val asked = ArrayList<CompletableDeferred<SftpReader>>()
                while (asked.size < AHEAD && at < bytes.size) {
                    val from = at
                    val count = minOf(PIECE, bytes.size - from)
                    asked += asked(WRITE) { bytes(handle).long(from.toLong()).int(count).raw(bytes, from, count) }
                    at += count
                }
                for (waited in asked) done(waited.await(), doing, path)
            }
            // Only the closing says that all of it is there: a full disk can show as late as that.
            closed = true
            done(ask(CLOSE) { bytes(handle) }, doing, path)
        } finally {
            if (!closed) closeQuietly(handle)
        }
    }

    /** Makes the folder at [path]; the one above it has to be there. */
    suspend fun makeFolder(path: String) = done(ask(MAKE_FOLDER) { text(path).int(0) }, "Cannot make", path)

    /** Removes the file or the link at [path]. */
    suspend fun remove(path: String) = done(ask(REMOVE) { text(path) }, "Cannot delete", path)

    /** Removes the folder at [path], which has to be empty. */
    suspend fun removeFolder(path: String) = done(ask(REMOVE_FOLDER) { text(path) }, "Cannot delete", path)

    /** Gives what is at [from] the name [to]; with [replace] a file that is there goes, in one step where the server can. */
    suspend fun rename(from: String, to: String, replace: Boolean = false) {
        if (replace && replaces) return done(ask(EXTENDED) { text(POSIX_RENAME).text(from).text(to) }, "Cannot rename", from)
        if (replace && attributes(to, link = true) != null) remove(to)
        done(ask(RENAME) { text(from).text(to) }, "Cannot rename", from)
    }

    companion object {
        /** How many bytes of a file one request reads or writes; every server takes this many. */
        const val PIECE = 32_768

        // How many such requests are on their way at a time.
        internal const val AHEAD = 16

        // No packet is longer: a piece, and room for what goes with it.
        internal const val LONGEST = 256 * 1024

        internal const val VERSION = 3
        internal const val LOST = "The connection to the server ended"
        internal const val NO_SFTP = "The server sent something that is no SFTP"
        internal const val NO_SFTP_AT_START = "$NO_SFTP: does the shell there print something whenever it starts?"
        internal const val POSIX_RENAME = "posix-rename@openssh.com"

        // The kinds of packets.
        internal const val INIT = 1
        internal const val VERSION_ANSWER = 2
        internal const val OPEN = 3
        internal const val CLOSE = 4
        internal const val READ = 5
        internal const val WRITE = 6
        internal const val LINK_STATUS = 7
        internal const val HANDLE_STATUS = 8
        internal const val OPEN_FOLDER = 11
        internal const val READ_FOLDER = 12
        internal const val REMOVE = 13
        internal const val MAKE_FOLDER = 14
        internal const val REMOVE_FOLDER = 15
        internal const val REAL_PATH = 16
        internal const val FILE_STATUS = 17
        internal const val RENAME = 18
        internal const val EXTENDED = 200
        internal const val STATUS = 101
        internal const val HANDLE = 102
        internal const val DATA = 103
        internal const val NAME = 104
        internal const val ATTRIBUTES = 105

        // How a request went.
        internal const val OK = 0
        internal const val END = 1
        internal const val NO_SUCH_FILE = 2
        internal const val DENIED = 3
        internal const val NO_SUCH_PATH = 10

        // How a file is opened.
        internal const val READS = 0x01
        internal const val WRITES = 0x02
        internal const val CREATES = 0x08
        internal const val EMPTIES = 0x10
        internal const val ONLY_NEW = 0x20

        // What a server says about a file, and the kinds of files in its mode.
        internal const val HAS_SIZE = 0x1
        internal const val HAS_OWNER = 0x2
        internal const val HAS_MODE = 0x4
        internal const val HAS_TIMES = 0x8
        internal const val HAS_MORE = 0x80000000.toInt()
        internal const val KIND = 0xF000
        internal const val FOLDER = 0x4000
        internal const val LINK = 0xA000
    }
}

// Collects what comes over the link and hands out whole packets: four bytes of length, then as many.
internal class SftpIncoming {
    private var held = ByteArray(0)

    suspend fun next(link: ByteLink, first: Boolean = false): SftpReader? {
        while (true) {
            if (held.size >= 4) {
                val length = SftpReader(held).int()
                // A shell that prints a greeting whenever it starts does so here as well, before the server's first word.
                if (length < 1 || length > Sftp.LONGEST) throw RemoteException(if (first) Sftp.NO_SFTP_AT_START else Sftp.NO_SFTP)
                if (held.size >= 4 + length) {
                    val packet = held.copyOfRange(4, 4 + length)
                    held = held.copyOfRange(4 + length, held.size)
                    return SftpReader(packet)
                }
            }
            val more = link.receive() ?: return null
            held += more
        }
    }
}

// What a packet holds, read from its start: numbers with the high byte first, texts and bytes behind their length.
internal class SftpReader(private val data: ByteArray) {
    var at = 0
    var kind = 0
    val left: Int get() = data.size - at

    fun byte(): Int = need(1).let { data[at++].toInt() and 0xFF }

    fun int(): Int {
        need(4)
        val value = (data[at].toInt() and 0xFF shl 24) or (data[at + 1].toInt() and 0xFF shl 16) or (data[at + 2].toInt() and 0xFF shl 8) or (data[at + 3].toInt() and 0xFF)
        at += 4
        return value
    }

    fun long(): Long = (int().toLong() shl 32) or (int().toLong() and 0xFFFFFFFFL)

    fun bytes(): ByteArray {
        val length = int()
        if (length < 0) throw RemoteException(Sftp.NO_SFTP)
        need(length)
        return data.copyOfRange(at, at + length).also { at += length }
    }

    fun text(): String = bytes().decodeToString()

    fun attributes(): Sftp.Attributes {
        val flags = int()
        val size = if (flags and Sftp.HAS_SIZE != 0) long() else null
        if (flags and Sftp.HAS_OWNER != 0) at += 8
        val mode = if (flags and Sftp.HAS_MODE != 0) int() else null
        var modified: Long? = null
        if (flags and Sftp.HAS_TIMES != 0) {
            at += 4
            modified = int().toLong() and 0xFFFFFFFFL
        }
        if (flags and Sftp.HAS_MORE != 0) repeat(int()) {
            bytes()
            bytes()
        }
        need(0)
        return Sftp.Attributes(size, mode, modified)
    }

    private fun need(count: Int) {
        if (count < 0 || at + count > data.size || at > data.size) throw RemoteException(Sftp.NO_SFTP)
    }
}

// A packet being written: its kind, then what the request says.
internal class SftpWriter(kind: Int) {
    private var data = ByteArray(64)
    private var size = 4

    init {
        data[size++] = kind.toByte()
    }

    private fun room(count: Int) {
        if (size + count > data.size) data = data.copyOf(maxOf(data.size * 2, size + count))
    }

    fun int(value: Int): SftpWriter {
        room(4)
        data[size++] = (value ushr 24).toByte()
        data[size++] = (value ushr 16).toByte()
        data[size++] = (value ushr 8).toByte()
        data[size++] = value.toByte()
        return this
    }

    fun long(value: Long): SftpWriter = int((value ushr 32).toInt()).int(value.toInt())

    fun raw(bytes: ByteArray, from: Int = 0, count: Int = bytes.size): SftpWriter {
        room(count)
        bytes.copyInto(data, size, from, from + count)
        size += count
        return this
    }

    fun bytes(bytes: ByteArray): SftpWriter = int(bytes.size).raw(bytes)

    fun text(text: String): SftpWriter = bytes(text.encodeToByteArray())

    // The whole of it with its length in front.
    fun packet(): ByteArray {
        val length = size - 4
        data[0] = (length ushr 24).toByte()
        data[1] = (length ushr 16).toByte()
        data[2] = (length ushr 8).toByte()
        data[3] = length.toByte()
        return data.copyOf(size)
    }
}

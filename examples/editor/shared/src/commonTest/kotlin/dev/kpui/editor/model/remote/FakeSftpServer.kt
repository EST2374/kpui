package dev.kpui.editor.model.remote

import dev.kpui.editor.model.debug.ByteLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * An SFTP server that keeps its files in memory, for tests on every platform: it answers what
 * [Sftp] asks, as OpenSSH's does, and can be made to behave like the awkward ones.
 */
internal class FakeSftpServer(private val scope: CoroutineScope) {
    /** The files by their path, and the folders. */
    val files = HashMap<String, ByteArray>()
    val folders = HashSet<String>(listOf("/", "/home", "/home/me"))

    /** Links by their path, with where each leads. */
    val links = HashMap<String, String>()

    /** What may not be changed. */
    val locked = HashSet<String>()

    /** No answer to a read carries more bytes than this. */
    var mostAtOnce = Int.MAX_VALUE

    /** Whether answers to requests that arrived together go back in the opposite order. */
    var backwards = false

    /** Whether it knows the renaming that replaces a file. */
    var replaces = true

    /** What a shell prints before the server's first word. */
    var greeting: String? = null

    /** Whether it says how large a file is. */
    var saysSizes = true

    /** How many connections were opened, and the kinds of all requests. */
    var connections = 0
    val asked = ArrayList<Int>()

    private val open = ArrayList<Channel<ByteArray>>()
    private var clock = 1_000L
    private val written = HashMap<String, Long>()

    /** Puts a text file there, with the folders above it. */
    fun put(path: String, text: String) = put(path, text.encodeToByteArray())

    fun put(path: String, bytes: ByteArray) {
        var folder = SshFs.parent(path)
        while (folder != null && folders.add(folder)) folder = SshFs.parent(folder)
        files[path] = bytes
        written[path] = ++clock
    }

    fun text(path: String): String? = files[path]?.decodeToString()

    /** Ends every connection, as a network that went away does. */
    fun drop() {
        for (channel in open) channel.close()
        open.clear()
    }

    /** A new connection to it. */
    fun connect(): ByteLink {
        connections++
        val toServer = Channel<ByteArray>(Channel.UNLIMITED)
        val toClient = Channel<ByteArray>(Channel.UNLIMITED)
        open += toClient
        scope.launch {
            greeting?.let { toClient.trySend(it.encodeToByteArray()) }
            val handles = HashMap<String, String>()
            val listed = HashSet<String>()
            var nextHandle = 0
            for (first in toServer) {
                // What arrived together is answered together.
                val together = arrayListOf(first)
                while (true) together += toServer.tryReceive().getOrNull() ?: break
                val answers = together.map { answer(SftpReader(it.copyOfRange(4, it.size)), handles, listed) { "h${nextHandle++}" } }
                for (answer in if (backwards) answers.reversed() else answers) {
                    // In pieces that end anywhere, as a network delivers them.
                    var at = 0
                    while (at < answer.size) {
                        val count = minOf(1_000, answer.size - at)
                        if (toClient.trySend(answer.copyOfRange(at, at + count)).isFailure) return@launch
                        at += count
                    }
                }
            }
            toClient.close()
        }
        return object : ByteLink {
            override suspend fun send(bytes: ByteArray) {
                if (toClient.isClosedForSend) throw IllegalStateException("closed")
                toServer.send(bytes)
            }

            override suspend fun receive(): ByteArray? = toClient.receiveCatching().getOrNull()

            override fun close() {
                toServer.close()
                toClient.close()
            }

            override fun close(last: ByteArray) = close()
        }
    }

    private fun resolved(path: String): String {
        var at = path
        repeat(8) {
            // A link can be any part of the way.
            val link = links.keys.firstOrNull { at == it || at.startsWith("$it/") } ?: return at
            at = links.getValue(link) + at.removePrefix(link)
        }
        return at
    }

    private fun status(id: Int, code: Int, said: String = ""): ByteArray = SftpWriter(Sftp.STATUS).int(id).int(code).text(said).text("").packet()

    private fun SftpWriter.attributes(path: String): SftpWriter {
        val bytes = files[path]
        val mode = when {
            path in links -> Sftp.LINK or 0x1FF
            path in folders -> Sftp.FOLDER or 0x1ED
            else -> 0x8000 or 0x1A4
        }
        // Everything a server can say, also what the editor does not look at.
        int(0xF).long(if (saysSizes) (bytes?.size ?: 4096).toLong() else 0).int(1000).int(1000).int(mode).int(7).int((written[path] ?: 0).toInt())
        return this
    }

    private fun answer(request: SftpReader, handles: HashMap<String, String>, listed: HashSet<String>, newHandle: () -> String): ByteArray {
        val kind = request.byte()
        if (kind == Sftp.INIT) return SftpWriter(Sftp.VERSION_ANSWER).int(3).apply { if (replaces) text("posix-rename@openssh.com").text("1") }.packet()
        asked += kind
        val id = request.int()
        fun missing() = status(id, Sftp.NO_SUCH_FILE, "No such file")
        fun denied() = status(id, Sftp.DENIED, "Permission denied")
        fun ok() = status(id, Sftp.OK)
        when (kind) {
            Sftp.REAL_PATH -> {
                var path = request.text()
                if (!path.startsWith('/')) path = if (path == ".") "/home/me" else "/home/me/$path"
                return SftpWriter(Sftp.NAME).int(id).int(1).text(path).text(path).int(0).packet()
            }
            Sftp.FILE_STATUS, Sftp.LINK_STATUS -> {
                val asked = request.text()
                val path = if (kind == Sftp.FILE_STATUS) resolved(asked) else asked
                if (path !in files && path !in folders && path !in links) return missing()
                return SftpWriter(Sftp.ATTRIBUTES).int(id).attributes(path).packet()
            }
            Sftp.HANDLE_STATUS -> {
                val path = handles[request.text()] ?: return status(id, 4, "Bad handle")
                return SftpWriter(Sftp.ATTRIBUTES).int(id).attributes(path).packet()
            }
            Sftp.OPEN_FOLDER -> {
                val path = resolved(request.text())
                if (path !in folders) return missing()
                val handle = newHandle()
                handles[handle] = path
                return SftpWriter(Sftp.HANDLE).int(id).text(handle).packet()
            }
            Sftp.READ_FOLDER -> {
                val handle = request.text()
                val path = handles[handle] ?: return status(id, 4, "Bad handle")
                if (!listed.add(handle)) return status(id, Sftp.END, "End of file")
                val names = (files.keys + folders + links.keys).filter { it != "/" && SshFs.parent(it) == path }.sorted()
                val answer = SftpWriter(Sftp.NAME).int(id).int(names.size + 2)
                for (dots in listOf(".", "..")) answer.text(dots).text(dots).attributes(path)
                for (name in names) answer.text(name.substringAfterLast('/')).text("-rw-r--r-- ${name.substringAfterLast('/')}").attributes(name)
                return answer.packet()
            }
            Sftp.OPEN -> {
                val asked = request.text()
                val how = request.int()
                val path = resolved(asked)
                if (path in folders) return status(id, 4, "Is a directory")
                if (how and Sftp.WRITES != 0) {
                    if (path in locked) return denied()
                    if (SshFs.parent(path) !in folders) return missing()
                    if (how and Sftp.ONLY_NEW != 0 && (path in files || asked in links)) return status(id, 4, "File exists")
                    if (how and Sftp.CREATES == 0 && path !in files) return missing()
                    if (path !in files || how and Sftp.EMPTIES != 0) {
                        files[path] = ByteArray(0)
                        written[path] = ++clock
                    }
                } else if (path !in files) return missing()
                val handle = newHandle()
                handles[handle] = path
                return SftpWriter(Sftp.HANDLE).int(id).text(handle).packet()
            }
            Sftp.CLOSE -> return if (handles.remove(request.text()) != null) ok() else status(id, 4, "Bad handle")
            Sftp.READ -> {
                val bytes = files[handles[request.text()]] ?: return status(id, 4, "Bad handle")
                val from = request.long()
                val count = minOf(request.int(), mostAtOnce)
                if (from >= bytes.size) return status(id, Sftp.END, "End of file")
                val piece = bytes.copyOfRange(from.toInt(), minOf(bytes.size.toLong(), from + count).toInt())
                return SftpWriter(Sftp.DATA).int(id).bytes(piece).packet()
            }
            Sftp.WRITE -> {
                val path = handles[request.text()] ?: return status(id, 4, "Bad handle")
                val from = request.long().toInt()
                val piece = request.bytes()
                val before = files.getValue(path)
                val after = before.copyOf(maxOf(before.size, from + piece.size))
                piece.copyInto(after, from)
                files[path] = after
                written[path] = ++clock
                return ok()
            }
            Sftp.MAKE_FOLDER -> {
                val path = request.text()
                if (path in folders || path in files) return status(id, 4, "File exists")
                if (SshFs.parent(path) !in folders) return missing()
                if (SshFs.parent(path) in locked) return denied()
                folders += path
                return ok()
            }
            Sftp.REMOVE -> {
                val path = request.text()
                if (path in locked) return denied()
                return if (files.remove(path) != null || links.remove(path) != null) ok() else missing()
            }
            Sftp.REMOVE_FOLDER -> {
                val path = request.text()
                if (path !in folders) return missing()
                if ((files.keys + folders + links.keys).any { SshFs.parent(it) == path }) return status(id, 4, "Directory not empty")
                folders -= path
                return ok()
            }
            Sftp.RENAME, Sftp.EXTENDED -> {
                if (kind == Sftp.EXTENDED && (request.text() != "posix-rename@openssh.com" || !replaces)) return status(id, 8, "Unsupported")
                val from = request.text()
                val to = request.text()
                if (kind == Sftp.RENAME && (to in files || to in folders || to in links)) return status(id, 4, "File exists")
                if (from in folders) {
                    for (folder in folders.filter { it == from || it.startsWith("$from/") }) {
                        folders -= folder
                        folders += to + folder.removePrefix(from)
                    }
                    for (file in files.keys.filter { it.startsWith("$from/") }) files[to + file.removePrefix(from)] = files.remove(file)!!
                    return ok()
                }
                files[to] = files.remove(from) ?: return missing()
                written[to] = ++clock
                return ok()
            }
        }
        return status(id, 8, "Unsupported")
    }
}

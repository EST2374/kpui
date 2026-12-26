package dev.kpui.editor.model.lsp

import dev.kpui.editor.model.FileIndex
import dev.kpui.editor.model.ProjectFs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What happened to a file on the disk; [number] is the protocol's. */
enum class FileChangeKind(internal val number: Int) { Created(1), Changed(2), Deleted(3) }

/** A file at [path] that was made, written or removed, by the editor or by another program. */
data class FileChange(val path: String, val kind: FileChangeKind)

/**
 * The files a server wants to hear of when they change (`workspace/didChangeWatchedFiles`): those
 * whose path matches [pattern], below [base] when it is given, and only the [kinds] of change.
 */
internal class FileWish(private val base: String?, pattern: String, private val kinds: Int) {
    private val regex = Regex(regexOf(pattern))

    fun covers(change: FileChange): Boolean {
        // The protocol's numbers for what is wished for are bits: 1 made, 2 written, 4 removed.
        if (kinds and (1 shl change.kind.ordinal) == 0) return false
        val path = change.path.replace('\\', '/')
        if (base == null) return regex.matches(path)
        val folder = base.trimEnd('/') + "/"
        return path.startsWith(folder) && regex.matches(path.substring(folder.length))
    }

    companion object {
        /** Reads one `FileSystemWatcher`; [pathOf] turns the URI of its folder into a path. `null` for one that makes no sense. */
        fun from(json: Any?, pathOf: (uri: String) -> String?): FileWish? {
            val glob = json["globPattern"]
            val kinds = json["kind"].asInt() ?: 7
            val text = glob.asString()
            if (text != null) return wish(null, text, kinds)
            val base = glob["baseUri"].let { it.asString() ?: it["uri"].asString() }?.let(pathOf) ?: return null
            return wish(base.replace('\\', '/'), glob["pattern"].asString() ?: return null, kinds)
        }

        // `[z-a]` and the like are for the platform's regular expressions to refuse, each with an exception of its own.
        private fun wish(base: String?, pattern: String, kinds: Int): FileWish? = runCatching { FileWish(base, pattern, kinds) }.getOrNull()

        /**
         * The regular expression for a pattern of the protocol: `*` and `?` within a part of the
         * path, `**` for any number of parts, `{a,b}` for one of several, `[a-z]` and `[!a-z]`.
         */
        fun regexOf(pattern: String): String {
            val out = StringBuilder()
            var i = 0
            var depth = 0
            while (i < pattern.length) {
                val c = pattern[i]
                when {
                    pattern.startsWith("**/", i) -> {
                        // Also none: `**/a` is `a`, too. After a `/` any path before it has ended there.
                        out.append("(?:.*/)?")
                        i += 2
                    }
                    pattern.startsWith("**", i) -> {
                        out.append(".*")
                        i++
                    }
                    c == '*' -> out.append("[^/]*")
                    c == '?' -> out.append("[^/]")
                    c == '{' -> {
                        out.append("(?:")
                        depth++
                    }
                    c == '}' && depth > 0 -> {
                        out.append(')')
                        depth--
                    }
                    c == ',' && depth > 0 -> out.append('|')
                    c == '[' && endOfSet(pattern, i) > 0 -> {
                        val end = endOfSet(pattern, i)
                        val isNot = pattern[i + 1] == '!' || pattern[i + 1] == '^'
                        out.append(if (isNot) "[^" else "[")
                        for (one in pattern.substring(if (isNot) i + 2 else i + 1, end)) {
                            if (one != '-' && !one.isLetterOrDigit()) out.append('\\')
                            out.append(one)
                        }
                        out.append(']')
                        i = end
                    }
                    c.isLetterOrDigit() || c == '/' || c == '_' || c == ' ' || c.code > 127 -> out.append(c)
                    else -> out.append('\\').append(c)
                }
                i++
            }
            // A brace that never closes stands for nothing sensible; the pattern stays readable.
            repeat(depth) { out.append(')') }
            return out.toString()
        }

        // Where the set of characters that opens at [start] closes, or -1; at least one is in it.
        private fun endOfSet(pattern: String, start: Int): Int {
            val not = pattern.getOrNull(start + 1).let { it == '!' || it == '^' }
            return pattern.indexOf(']', start + if (not) 3 else 2)
        }
    }
}

/**
 * Tells what changes on the disk below [root], whoever does it: another branch, a build that
 * writes sources, a package manager. Every folder is watched through [ProjectFs.watch] but those
 * that a search leaves out, too ([FileIndex.leavesOut]). What happened to a file is worked out by
 * looking, not by trusting the order of the events: a file that is written by replacing it was
 * changed, one that came and went was nothing. [onChanges] hears of all that happened within
 * [pauseMillis] at once, in [scope].
 */
internal class ProjectWatch(
    private val fs: ProjectFs,
    private val root: String,
    private val scope: CoroutineScope,
    private val pauseMillis: Long,
    private val onChanges: (List<FileChange>) -> Unit,
) : AutoCloseable {
    // By folder: how to stop watching it, and what is in it, by path, with whether that is a folder.
    private val watches = HashMap<String, AutoCloseable>()
    private val known = HashMap<String, Map<String, Boolean>>()

    // Folders that are not gone through: what a search leaves out, and what a link leads to, since that can be back up.
    private val left = HashSet<String>()

    // The watcher reports on a thread of its own; everything else here is on the scope's.
    private val events = Channel<String>(Channel.UNLIMITED)
    private var job: Job? = null

    /** Lists the project and begins; files that are there already are not reported. */
    fun start() {
        if (job != null) return
        job = scope.launch {
            enter(root, null)
            while (true) {
                val touched = LinkedHashSet<String>()
                touched += events.receive()
                delay(pauseMillis)
                while (true) touched += events.tryReceive().getOrNull() ?: break
                val changes = LinkedHashMap<String, FileChangeKind>()
                for (folder in touched.groupBy { parentOf(it) }) look(folder.key, folder.value.toSet(), changes)
                if (changes.isNotEmpty()) onChanges(changes.map { (path, kind) -> FileChange(path, kind) })
            }
        }
    }

    override fun close() {
        job?.cancel()
        for (watch in watches.values) watch.close()
        watches.clear()
        known.clear()
    }

    // What became of [touched], entries of [folder].
    private suspend fun look(folder: String, touched: Set<String>, changes: MutableMap<String, FileChangeKind>) {
        val before = known[folder] ?: return
        val now = list(folder)
        if (now == null) {
            leave(folder, changes)
            return
        }
        known[folder] = now
        for (path in touched + (before.keys - now.keys) + (now.keys - before.keys)) {
            val was = before[path]
            val isNow = now[path]
            if (was == true && isNow != true) leave(path, changes)
            if (was == false && isNow != false) changes[path] = FileChangeKind.Deleted
            if (isNow == true && was != true && isFollowed(path)) enter(path, changes)
            if (isNow == false) changes[path] = if (was == false) FileChangeKind.Changed else FileChangeKind.Created
        }
    }

    // Watches [top] and what is below it, and adds its files to [changes] as new ones.
    private suspend fun enter(top: String, changes: MutableMap<String, FileChangeKind>?) {
        val pending = ArrayDeque(listOf(top))
        while (pending.isNotEmpty()) {
            val folder = pending.removeFirst()
            if (folder in watches) continue
            if (watches.size >= MOST_FOLDERS) return
            // Watched first and listed then, so that nothing falls in between.
            watches[folder] = fs.watch(folder) { events.trySend(it) } ?: continue
            val entries = list(folder)
            if (entries == null) {
                watches.remove(folder)?.close()
                continue
            }
            known[folder] = entries
            for ((path, isFolder) in entries) {
                if (!isFolder) changes?.put(path, FileChangeKind.Created)
                else if (isFollowed(path)) pending += path
            }
        }
    }

    private fun leave(top: String, changes: MutableMap<String, FileChangeKind>) {
        val pending = ArrayDeque(listOf(top))
        while (pending.isNotEmpty()) {
            val folder = pending.removeFirst()
            watches.remove(folder)?.close()
            for ((path, isFolder) in known.remove(folder) ?: continue) {
                if (isFolder) pending += path else changes[path] = FileChangeKind.Deleted
            }
        }
    }

    private suspend fun list(folder: String): Map<String, Boolean>? = try {
        val entries = fs.list(folder)
        entries.associate { entry ->
            if (entry.isLink || entry.isDirectory && FileIndex.leavesOut(entry.name, entries)) left += entry.path else left -= entry.path
            entry.path to entry.isDirectory
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (gone: Exception) {
        null
    }

    private fun isFollowed(folder: String) = folder !in left

    private fun parentOf(path: String): String {
        val end = path.lastIndexOfAny(charArrayOf('/', '\\'))
        // The root may be given with a separator at its end, or be the disk's.
        return if (path.substring(0, end + 1) == root || end <= 0) root else path.substring(0, end)
    }

    private companion object {
        // A system watches only so many folders; a project with more is not one to follow.
        const val MOST_FOLDERS = 20_000
    }
}

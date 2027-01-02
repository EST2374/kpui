package dev.kpui.examples.apps

import dev.kpui.examples.platform.Folder
import dev.kpui.examples.platform.FolderEntry
import dev.kpui.examples.platform.IOException

/**
 * A [Folder] in memory, for the tests that run on every system: a browser has no files. A folder is
 * there from the first file written below it until [delete] takes it away, empty. [refuses] names
 * the paths that cannot be written, as on a disk that is full.
 */
internal class MemoryFolder(var refuses: (path: String) -> Boolean = { false }) : Folder {
    private class Kept(val bytes: ByteArray, val modified: Long)

    private val files = LinkedHashMap<String, Kept>()
    private val folders = LinkedHashSet<String>()
    private var written = 0L

    /** Every file there is, by its path. */
    val paths: Set<String> get() = files.keys

    private fun below(path: String, inside: String): String? {
        val start = if (path.isEmpty()) "" else "$path/"
        return inside.takeIf { it.startsWith(start) && it.length > start.length }?.substring(start.length)?.takeIf { '/' !in it }
    }

    override fun list(path: String): List<FolderEntry>? {
        if (path.isNotEmpty() && path !in folders) return null
        return folders.mapNotNull { below(path, it)?.let { name -> FolderEntry(name, true, 0) } } +
            files.mapNotNull { (at, kept) -> below(path, at)?.let { name -> FolderEntry(name, false, kept.modified, kept.bytes.size.toLong()) } }
    }

    override fun entry(path: String): FolderEntry? {
        if (path.isEmpty()) return FolderEntry("", true, 0)
        val name = path.substringAfterLast('/')
        files[path]?.let { return FolderEntry(name, false, it.modified, it.bytes.size.toLong()) }
        return if (path in folders) FolderEntry(name, true, 0) else null
    }

    override fun exists(path: String): Boolean = path.isEmpty() || path in files || path in folders

    override fun read(path: String): ByteArray = files[path]?.bytes?.copyOf() ?: throw IOException("$path is not there")

    override fun write(path: String, bytes: ByteArray, modified: Long?) {
        if (refuses(path)) throw IOException("$path cannot be written")
        var above = path.substringBeforeLast('/', "")
        while (above.isNotEmpty()) {
            folders += above
            above = above.substringBeforeLast('/', "")
        }
        files[path] = Kept(bytes.copyOf(), modified ?: ++written)
    }

    override fun move(from: String, to: String, modified: Long?): Boolean {
        val kept = files.remove(from) ?: return false
        files[to] = Kept(kept.bytes, modified ?: kept.modified)
        return true
    }

    override fun mark(path: String, modified: Long): Boolean {
        val kept = files[path] ?: return false
        files[path] = Kept(kept.bytes, modified)
        return true
    }

    override fun delete(path: String): Boolean = when {
        files.remove(path) != null -> true
        path in folders && files.keys.none { it.startsWith("$path/") } && folders.none { it.startsWith("$path/") } -> folders.remove(path)
        else -> false
    }
}

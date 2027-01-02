package dev.kpui.examples.platform

import java.io.File

/** [Folder], and [Disk], over Java's files, on the desktop's JVM and on Android; [root] is the folder. */
class JavaFolder(private val root: File) : Disk {
    private fun at(path: String) = if (path.isEmpty()) root else File(root, path)

    // A folder that may be listed and not entered names files of which nothing else can be known: it
    // cannot be read, which is not the same as nothing being in it.
    override fun list(path: String): List<FolderEntry>? =
        at(path).takeIf { it.canExecute() }?.listFiles()?.mapNotNull(::entry)

    override fun entry(path: String): FolderEntry? = entry(at(path))

    private fun entry(file: File): FolderEntry? = entryOf(file)

    override fun exists(path: String): Boolean = at(path).exists()

    override fun read(path: String): ByteArray = at(path).readBytes()

    // Held open where there is a disk (ChannelFile.kt). A page in a browser, which compiles this file over
    // its own files in memory, has nothing to hold: there it is read whole, as a folder does by itself.
    override fun open(path: String): OpenFile = opened(at(path)) ?: super.open(path)

    override fun write(path: String, bytes: ByteArray, modified: Long?) {
        val temp = at(besides(path))
        temp.parentFile?.mkdirs()
        try {
            temp.writeBytes(bytes)
            if (modified != null) temp.setLastModified(modified)
            if (!put(temp, at(path))) throw IOException("${path.substringAfterLast('/')} could not be written")
        } catch (e: IOException) {
            temp.delete()
            throw e
        }
    }

    override fun move(from: String, to: String, modified: Long?): Boolean {
        val source = at(from)
        val target = at(to)
        if (!source.exists()) return false
        target.parentFile?.mkdirs()
        if (!put(source, target)) return false
        if (modified != null) target.setLastModified(modified)
        return true
    }

    override fun mark(path: String, modified: Long): Boolean = at(path).setLastModified(modified)

    // Windows does not rename onto a file that is there.
    private fun put(source: File, target: File): Boolean = source.renameTo(target) || target.delete() && source.renameTo(target)

    override fun delete(path: String): Boolean = at(path).delete()

    override fun names(path: String): List<String>? = at(path).list()?.toList()

    override fun isLink(path: String): Boolean = isLink(at(path))

    override fun real(path: String): String? = try {
        at(path).takeIf { it.exists() }?.canonicalFile?.invariantSeparatorsPath
    } catch (_: IOException) {
        null
    }

    override fun makeFolder(path: String): Boolean = at(path).mkdir()

    override fun rename(from: String, to: String): Boolean = at(from).renameTo(at(to))

    override fun copy(from: String, to: String, step: () -> Unit) = copied(at(from), at(to), step)

    override fun create(path: String): NewFile = created(at(path))

    override val total: Long? get() = root.totalSpace

    override fun free(path: String): Long? = at(path).usableSpace
}

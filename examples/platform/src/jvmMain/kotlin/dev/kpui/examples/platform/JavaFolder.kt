package dev.kpui.examples.platform

import java.io.File

/** [Folder] over Java's files, on the desktop's JVM and on Android; [root] is the folder. */
class JavaFolder(private val root: File) : Folder {
    private fun at(path: String) = if (path.isEmpty()) root else File(root, path)

    override fun list(path: String): List<FolderEntry>? =
        at(path).listFiles()?.mapNotNull { file ->
            val isFolder = file.isDirectory
            if (isFolder || file.isFile) FolderEntry(file.name, isFolder, file.lastModified()) else null
        }

    override fun exists(path: String): Boolean = at(path).exists()

    override fun read(path: String): ByteArray = at(path).readBytes()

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

    // Windows does not rename onto a file that is there.
    private fun put(source: File, target: File): Boolean = source.renameTo(target) || target.delete() && source.renameTo(target)

    override fun delete(path: String): Boolean = at(path).delete()
}

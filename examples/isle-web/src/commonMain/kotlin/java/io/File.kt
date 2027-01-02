package java.io

/**
 * A file by its path, by Java's name, on a disk that is the page's memory: a page has no files of
 * the computer it is on. The files app, the notes and what else keeps something in files work on
 * it as on a real one. It is empty again when the page is loaded anew, but for what its [FileKeeper]
 * put away and brings back.
 *
 * What Kotlin's library adds to Java's class for the JVM ([readText], [walkBottomUp], ...) are
 * members here, since only that library may put functions into its packages.
 */
class File(path: String) {
    constructor(parent: File, child: String) : this(parent.path + "/" + child)
    constructor(parent: String, child: String) : this("$parent/$child")

    /** The path as it was given, without doubled or closing slashes. */
    val path: String = path.replace(slashes, "/").let { if (it.length > 1) it.removeSuffix("/") else it }

    val name: String get() = path.substringAfterLast('/')

    /** The folder it is in, the root for the root itself. Java has `null` there, and Kotlin takes that for a File. */
    val parentFile: File get() = File(path.substringBeforeLast('/', "").ifEmpty { "/" })
    val absoluteFile: File get() = if (path.startsWith("/")) this else File("/$path")

    /** The path from the root without `.` and `..`. */
    val canonicalFile: File get() = File(key)
    val invariantSeparatorsPath: String get() = path

    private val key: String by lazy {
        val parts = ArrayList<String>()
        for (part in this.path.split('/')) when (part) {
            "", "." -> {}
            ".." -> parts.removeLastOrNull()
            else -> parts += part
        }
        "/" + parts.joinToString("/")
    }

    private val node: Node? get() = disk[key]

    fun exists(): Boolean = node != null
    val isFile: Boolean get() = node?.children == null && node != null
    val isDirectory: Boolean get() = node?.children != null

    /** Nothing here is a program; of a folder it says that it may be entered. */
    fun canExecute(): Boolean = isDirectory

    fun length(): Long = node?.length ?: 0L
    fun lastModified(): Long = node?.modified ?: 0L

    fun setLastModified(millis: Long): Boolean {
        val node = node ?: return false
        node.modified = millis
        tell(key, node)
        return true
    }

    /** What a phone of 128 GB has, less what the files take. */
    val totalSpace: Long get() = TOTAL
    val usableSpace: Long get() = TOTAL - disk.values.sumOf { it.length }

    fun list(): Array<String>? = node?.children?.toTypedArray()
    fun listFiles(): Array<File>? = node?.children?.map { File(this, it) }?.toTypedArray()

    fun listFiles(filter: (File) -> Boolean): Array<File>? = listFiles()?.filter(filter)?.toTypedArray()

    fun mkdir(): Boolean = !exists() && parentIsFolder() && put(Node(LinkedHashSet()))

    fun mkdirs(): Boolean {
        if (exists()) return false
        canonicalFile.parentFile.let { if (!it.exists()) it.mkdirs() }
        return mkdir()
    }

    fun delete(): Boolean {
        val node = node ?: return false
        if (key == "/" || !node.children.isNullOrEmpty()) return false
        remove()
        if (node.children == null) keeper?.removed(key)
        return true
    }

    private fun remove() {
        disk.remove(key)
        disk[parentKey()]?.children?.remove(key.substringAfterLast('/'))
    }

    fun deleteRecursively(): Boolean {
        listFiles()?.forEach { it.deleteRecursively() }
        return delete()
    }

    /** Moves the file or folder to [to]; a file that is there is replaced, as on Linux. */
    fun renameTo(to: File): Boolean {
        val node = node ?: return false
        if (to.key == key) return true
        if (to.isDirectory || !to.parentIsFolder() || to.key.startsWith("$key/")) return false
        to.delete()
        for (old in disk.keys.filter { it.startsWith("$key/") }) moved(disk.remove(old)!!, old, to.key + old.substring(key.length))
        remove()
        moved(node, key, to.key)
        return to.put(node)
    }

    private fun moved(node: Node, from: String, to: String) {
        disk[to] = node
        if (node.children == null) keeper?.removed(from)
        tell(to, node)
    }

    fun relativeTo(base: File): File {
        if (key == base.key) return File("")
        val start = if (base.key == "/") "/" else base.key + "/"
        require(key.startsWith(start)) { "$path is not below ${base.path}" }
        return File(key.substring(start.length))
    }

    fun walkBottomUp(): Sequence<File> = sequence {
        for (file in listFiles().orEmpty()) yieldAll(file.walkBottomUp())
        if (exists()) yield(this@File)
    }

    fun walkTopDown(): Sequence<File> = sequence {
        if (exists()) yield(this@File)
        for (file in listFiles().orEmpty()) yieldAll(file.walkTopDown())
    }

    fun copyTo(to: File, overwrite: Boolean = false): File {
        val from = node ?: throw IOException("$path is not there")
        if (to.exists() && !overwrite) throw IOException("${to.path} is there already")
        to.canonicalFile.parentFile.mkdirs()
        if (from.children != null) to.mkdirs() else to.write(from.bytes, from.length)
        return to
    }

    fun copyRecursively(to: File, overwrite: Boolean = false): Boolean {
        for (file in walkTopDown()) file.copyTo(if (file.key == key) to else File(to, file.relativeTo(this).path), overwrite)
        return true
    }

    fun readBytes(): ByteArray {
        val node = node?.takeIf { it.children == null } ?: throw IOException("$path is no file")
        return node.bytes.copyOf(node.length.toInt())
    }

    fun readText(): String = readBytes().decodeToString()
    fun readLines(): List<String> = readText().removeSuffix("\n").let { if (it.isEmpty()) emptyList() else it.lines() }
    fun <T> useLines(read: (Sequence<String>) -> T): T = read(readLines().asSequence())
    fun forEachLine(action: (String) -> Unit) = readLines().forEach(action)
    fun writeBytes(bytes: ByteArray) = write(bytes, bytes.size.toLong())
    fun writeText(text: String) = writeBytes(text.encodeToByteArray())
    fun appendText(text: String) = writeBytes((if (exists()) readBytes() else ByteArray(0)) + text.encodeToByteArray())

    fun inputStream(): InputStream = ByteArrayInputStream(readBytes())

    /** The file holds what was written once the stream is closed. */
    fun outputStream(): OutputStream {
        writeBytes(ByteArray(0))
        return object : ByteArrayOutputStream() {
            override fun close() = writeBytes(toByteArray())
        }
    }

    /** Puts [bytes] into the file, and says it is [length] long: what is missing reads as zeros. */
    internal fun write(bytes: ByteArray, length: Long) {
        if (isDirectory || !parentIsFolder()) throw IOException("$path cannot be written")
        val node = node ?: Node(null).also { put(it) }
        node.bytes = bytes
        node.length = length
        node.modified = System.currentTimeMillis()
        tell(key, node)
    }

    private fun tell(path: String, node: Node) {
        if (node.children == null) keeper?.wrote(path, node.bytes, node.modified)
    }

    private fun parentKey() = key.substringBeforeLast('/').ifEmpty { "/" }
    private fun parentIsFolder() = disk[parentKey()]?.children != null

    private fun put(node: Node): Boolean {
        disk[key] = node
        disk[parentKey()]?.children?.add(key.substringAfterLast('/'))
        return true
    }

    override fun equals(other: Any?): Boolean = other is File && other.path == path
    override fun hashCode(): Int = path.hashCode()
    override fun toString(): String = path

    // A folder has the names of its children, a file has bytes.
    private class Node(val children: LinkedHashSet<String>?) {
        var bytes = ByteArray(0)
        var length = 0L
        var modified = System.currentTimeMillis()
    }

    companion object {
        const val separator: String = "/"

        private const val TOTAL = 128_000_000_000L
        private val slashes = Regex("/{2,}")
        private val disk = hashMapOf("/" to Node(LinkedHashSet()))

        /** Hears of every file that is written or gone from now on. */
        internal var keeper: FileKeeper? = null

        /** Puts back a file the [keeper] kept, with the folders it is in, without telling it. */
        internal fun restore(path: String, bytes: ByteArray, modified: Long) = untold {
            val file = File(path)
            file.canonicalFile.parentFile.mkdirs()
            file.writeBytes(bytes)
            file.setLastModified(modified)
        }

        /** Takes a file away that is no longer kept, without telling the [keeper]. */
        internal fun forget(path: String) = untold { File(path).delete() }

        private fun untold(change: () -> Unit) {
            val told = keeper
            keeper = null
            try {
                change()
            } finally {
                keeper = told
            }
        }
    }
}

/** Keeps files for longer than the page's memory lasts; paths are from the root, without `.` and `..`. */
internal interface FileKeeper {
    fun wrote(path: String, bytes: ByteArray, modified: Long)
    fun removed(path: String)
}

/** A file opened to be read from any place or made as long as wanted, which is all the apps use of Java's class. */
class RandomAccessFile(private val file: File, private val mode: String) : AutoCloseable {
    private var at = 0L

    init {
        require(mode == "r" || mode == "rw") { "Only r and rw, not $mode" }
        if (mode == "r" && !file.isFile) throw IOException("${file.path} is no file")
    }

    fun length(): Long = file.length()

    /** The next [readFully] begins at [position]. */
    fun seek(position: Long) {
        if (position < 0) throw IOException("Negative seek offset")
        at = position
    }

    /** Fills [into] from where it stands, or throws an [EOFException] where the file ends before. */
    fun readFully(into: ByteArray) {
        if (at + into.size > length()) throw EOFException("${into.size} bytes at $at of ${length()}")
        file.readBytes().copyInto(into, 0, at.toInt(), at.toInt() + into.size)
        at += into.size
    }

    /** Makes the file [length] bytes long; the new ones are zeros and take no memory. */
    fun setLength(length: Long) {
        if (mode == "r") throw IOException("${file.path} is open for reading only")
        val old = if (file.exists()) file.readBytes() else ByteArray(0)
        file.write(if (old.size > length) old.copyOf(length.toInt()) else old, length)
    }

    override fun close() {}
}

private typealias System = java.lang.System

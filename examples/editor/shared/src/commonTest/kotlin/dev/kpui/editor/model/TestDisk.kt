package dev.kpui.editor.model

/**
 * A disk in memory for the tests of opening folders and files: files by path, folders that
 * are there without a file in them ([folders]), folders that may not be read ([denied]).
 * Unlike `MemoryFs` it fails for a folder that is not there, as a disk does, and it notes every
 * listing ([listed]), so a test can say that nothing below a folder was walked.
 */
internal class TestDisk(vararg files: Pair<String, String>) : ProjectFs {
    val contents = linkedMapOf(*files)
    val folders = HashSet<String>()
    val denied = HashSet<String>()
    val listed = ArrayList<String>()

    /** Makes every write fail, as a disk that is full or read-only does. */
    var failWrites = false

    /** Files that stay where they are, as those of another user do. */
    val stuck = HashSet<String>()

    private fun below(path: String): String = if (path.endsWith('/')) path else "$path/"

    private fun isThere(path: String): Boolean {
        val prefix = below(path)
        return path == "/" || path in folders || contents.keys.any { it.startsWith(prefix) } || folders.any { it.startsWith(prefix) }
    }

    override suspend fun list(path: String): List<FsEntry> {
        listed += path
        if (path in denied) throw IllegalStateException("Cannot list $path: permission denied")
        if (!isThere(path)) throw IllegalStateException("Cannot list $path: it is not there")
        val prefix = below(path)
        val names = LinkedHashMap<String, Boolean>()
        for (file in contents.keys) {
            if (!file.startsWith(prefix)) continue
            val rest = file.removePrefix(prefix)
            val name = rest.substringBefore('/')
            names[name] = (names[name] ?: false) || '/' in rest
        }
        for (folder in folders) if (folder.startsWith(prefix)) names[folder.removePrefix(prefix).substringBefore('/')] = true
        return names.map { (name, folder) -> FsEntry(name, prefix + name, folder) }.sortedForListing()
    }

    override suspend fun read(path: String): String = contents[path] ?: error("Cannot read $path: it is not there")

    /** Files that are no text, by their paths; only [readBytes] knows of them. */
    val pictures = HashMap<String, ByteArray>()

    override suspend fun readBytes(path: String, atMost: Int): ByteArray {
        val bytes = pictures[path] ?: read(path).encodeToByteArray()
        if (bytes.size > atMost) error("Cannot read $path: ${largerThan(atMost)}")
        return bytes
    }

    override suspend fun write(path: String, text: String) {
        if (failWrites) error("Cannot write $path: the disk is full")
        contents[path] = text
    }

    private val watchers = HashMap<String, MutableList<(String) -> Unit>>()

    /** The folders that are watched. */
    val watched: Set<String> get() = watchers.filterValues { it.isNotEmpty() }.keys

    override fun watch(folder: String, changed: (path: String) -> Unit): AutoCloseable {
        watchers.getOrPut(folder) { ArrayList() }.add(changed)
        return AutoCloseable { watchers[folder]?.remove(changed) }
    }

    /** Writes [text] to [path] as another program does, or deletes it with `null`; the watchers of its folder hear of it. */
    fun writeElsewhere(path: String, text: String?) {
        if (text == null) contents.remove(path) else contents[path] = text
        watchers[PathText.parent(path)]?.toList()?.forEach { it(path) }
    }

    override val managesFiles: Boolean get() = true

    /** What [delete] was asked to delete, oldest first. */
    val deleted = ArrayList<String>()

    override suspend fun createFile(path: String) {
        if (failWrites) error("Cannot make $path: the disk is full")
        if (exists(path)) error("Cannot make $path: it is already there")
        contents[path] = ""
    }

    override suspend fun createFolder(path: String) {
        if (failWrites) error("Cannot make $path: the disk is full")
        if (exists(path)) error("Cannot make $path: it is already there")
        folders += path
    }

    /** Called before something gets another name. */
    var beforeRename: () -> Unit = {}

    override suspend fun rename(from: String, to: String) {
        beforeRename()
        if (failWrites) error("Cannot rename $from: the disk is read-only")
        if (from in stuck) error("Cannot rename $from: permission denied")
        if (!exists(from)) error("Cannot rename $from: it is not there")
        if (exists(to)) error("Cannot rename $from: $to is already there")
        val text = contents.remove(from)
        if (text != null) {
            contents[to] = text
            return
        }
        val prefix = below(from)
        for (file in contents.keys.filter { it.startsWith(prefix) }) contents[below(to) + file.removePrefix(prefix)] = contents.remove(file)!!
        for (folder in folders.filter { it == from || it.startsWith(prefix) }) {
            folders -= folder
            folders += if (folder == from) to else below(to) + folder.removePrefix(prefix)
        }
        // A folder that was only there through its files is there under its new name the same way.
        if (!isThere(to)) folders += to
    }

    override suspend fun delete(path: String) {
        if (failWrites) error("Cannot delete $path: the disk is read-only")
        if (path in stuck) error("Cannot delete $path: permission denied")
        if (!exists(path)) error("Cannot delete $path: it is not there")
        deleted += path
        val parent = PathText.parent(path)
        contents.remove(path)
        val prefix = below(path)
        contents.keys.removeAll { it.startsWith(prefix) }
        folders.removeAll { it == path || it.startsWith(prefix) }
        // The folder it was in stays, also when this was the last thing in it.
        if (parent != null && !isThere(parent)) folders += parent
    }

    /** Whether [path] is there, a file or a folder, for `projectRoot` and `StartPlan`. */
    fun exists(path: String): Boolean = path in contents || isThere(path)

    /** What [path] names, as a program's start asks without suspending. */
    fun kind(path: String): Boolean? = if (path in contents) false else if (isThere(path)) true else null
}

/** An [EditorStore] in memory, as a test's `~/.config/kpui-editor`. */
internal class MemoryStore : EditorStore {
    val texts = HashMap<String, String>()

    override fun read(name: String): String? = texts[name]

    override fun write(name: String, text: String) {
        texts[name] = text
    }
}

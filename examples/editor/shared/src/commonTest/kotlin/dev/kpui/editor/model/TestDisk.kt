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

    override suspend fun write(path: String, text: String) {
        if (failWrites) error("Cannot write $path: the disk is full")
        contents[path] = text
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

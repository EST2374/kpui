package dev.kpui.editor.web

/**
 * The files in a tar archive as Git servers make them: everything is in one folder, named after the
 * repository and its commit, which is left out of the paths here. Links and submodules, which a
 * page could not follow, are left out as well.
 */
internal class TarFiles(private val archive: JsAny, private val server: String) {
    private class Place(val at: Int, val size: Int)

    private val places = LinkedHashMap<String, Place>()

    /** The path of every file. */
    val paths: Set<String> get() = places.keys

    init {
        val end = sizeOf(archive)
        var at = 0
        // The path of the next entry, where its own header has no room for it.
        var longPath: String? = null
        while (at + BLOCK <= end) {
            val name = text(at, 100)
            if (name.isEmpty()) break
            val size = text(at + 124, 12).trim().toIntOrNull(8) ?: unreadable()
            val start = at + BLOCK
            if (size > end - start) unreadable()
            when (text(at + 156, 1)) {
                // POSIX's way for a long path, and GNU's.
                "x" -> longPath = PAX_PATH.find(textOf(partOf(archive, start, start + size)))?.groupValues?.get(1) ?: longPath
                "L" -> longPath = text(start, size)
                "g" -> {}
                else -> {
                    // A file is "0", and nothing in the oldest archives.
                    val kind = text(at + 156, 1)
                    val folder = if (text(at + 257, 5) == "ustar") text(at + 345, 155) else ""
                    val path = longPath ?: if (folder.isEmpty()) name else "$folder/$name"
                    val inside = path.substringAfter('/', "")
                    if ((kind.isEmpty() || kind == "0") && inside.isNotEmpty() && !inside.endsWith('/')) places[inside] = Place(start, size)
                    longPath = null
                }
            }
            at = start + (size + BLOCK - 1) / BLOCK * BLOCK
        }
    }

    /** What is in the file at [path], or null where there is none. */
    fun read(path: String): JsAny? = places[path]?.let { partOf(archive, it.at, it.at + it.size) }

    private fun unreadable(): Nothing = throw BrowserFilesException("$server gave an archive that the editor cannot read.")

    // A field ends at a zero, or where its room does.
    private fun text(at: Int, room: Int): String = field(archive, at, room)

    private companion object {
        const val BLOCK = 512
        val PAX_PATH = Regex("(?:^|\\n)\\d+ path=([^\\n]*)\\n")
    }
}

private fun field(bytes: JsAny, at: Int, room: Int): String = js(
    """(() => {
        const part = bytes.subarray(at, at + room), end = part.indexOf(0);
        return new TextDecoder().decode(end < 0 ? part : part.subarray(0, end));
    })()""",
)

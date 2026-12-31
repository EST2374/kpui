package dev.kpui.editor.model

/**
 * The projects opened lately, the latest first, for the start screen and the Open Folder
 * prompt: at most [limit] folders, each once. Kept across starts as text ([encode], [decode]).
 */
class RecentProjects(paths: List<String> = emptyList(), private val limit: Int = 20) {
    private val list = ArrayList(paths.distinct().take(limit))

    /** The folders, the one opened last first. */
    val paths: List<String> get() = list

    /** Puts [path] first, as opening it does. */
    fun touch(path: String) {
        list.remove(path)
        list.add(0, path)
        while (list.size > limit) list.removeAt(list.lastIndex)
    }

    /** Forgets [path]: it is gone, or the user took it off the list. */
    fun remove(path: String) {
        list.remove(path)
    }

    /** The folders as text, one line each; a path holds no line break. */
    fun encode(): String = list.joinToString("") { it + "\n" }

    companion object {
        /** Reads what [encode] wrote; empty lines are left out. */
        fun decode(text: String, limit: Int = 20): RecentProjects =
            RecentProjects(text.lineSequence().map { it.trimEnd('\r') }.filter { it.isNotEmpty() }.toList(), limit)
    }
}

/**
 * Where the desktop editor keeps what outlives it, by name: the settings, the
 * recent projects and each project's open files. The programs give it a folder (`~/.config/kpui-editor/`); tests keep
 * it in memory. Small texts, read and written on the UI thread.
 */
interface EditorStore {
    /** The text kept under [name], or `null` when there is none or it cannot be read. */
    fun read(name: String): String?

    /** Keeps [text] under [name]; a store that cannot write drops it. */
    fun write(name: String, text: String)

    /**
     * Where the text under [name] is as a file of its own that the user may open and change, there
     * or not yet; `null` where the store keeps its texts another way.
     */
    fun pathOf(name: String): String? = null

    companion object {
        /** The name the recent projects are kept under. */
        const val RECENT = "recent-projects"

        /** The name the settings are kept under ([EditorSettings.encode]). */
        const val SETTINGS = "settings"

        /** The name the session of the project at [root] is kept under: its path's hash, since a path is no file name. */
        fun sessionOf(root: String): String {
            // FNV-1a over the path's UTF-16 units: the same on every platform and start.
            var hash = -0x340d631b7bdddcdbL
            for (c in root) {
                hash = hash xor c.code.toLong()
                hash *= 0x100000001b3L
            }
            return "session-" + hash.toULong().toString(16).padStart(16, '0')
        }
    }
}

/**
 * What the editor opens for the paths it was started with: the folder that becomes the
 * project ([root], `null` for the start screen), the [files] that open in tabs, in the order
 * given, the paths that name nothing ([missing]), and the folders after the first, which a
 * window with one project has no place for ([extraFolders]).
 */
class StartPlan(val root: String?, val files: List<String>, val missing: List<String>, val extraFolders: List<String>) {
    /** What to tell the user about the paths that were not opened, or `null`. */
    val notice: String?
        get() {
            val parts = ArrayList<String>()
            if (missing.isNotEmpty()) parts += "Not found: " + missing.joinToString(", ")
            if (extraFolders.isNotEmpty()) parts += "Not opened, a window shows one project: " + extraFolders.joinToString(", ")
            return parts.joinToString("\n").ifEmpty { null }
        }

    companion object {
        /**
         * Plans the start for [paths], absolute, as a command line or a file manager's "Open
         * with" hands them over. The first folder is the project and the files open in it;
         * without a folder the project is that of the first file ([projectRoot]). [isFolder]
         * says what a path names, as [ProjectFs.isFolder] does, and [exists] whether one is there.
         */
        fun of(paths: List<String>, isFolder: (String) -> Boolean?, exists: (String) -> Boolean): StartPlan {
            val folders = ArrayList<String>()
            val files = ArrayList<String>()
            val missing = ArrayList<String>()
            for (path in paths.distinct()) {
                when (isFolder(path)) {
                    true -> folders += path
                    false -> files += path
                    null -> missing += path
                }
            }
            val root = folders.firstOrNull() ?: files.firstOrNull()?.let { projectRoot(PathText.parent(it) ?: it, exists) }
            return StartPlan(root, files, missing, folders.drop(1))
        }
    }
}

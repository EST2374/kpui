package dev.kpui.examples.apps

import java.io.File

/**
 * What an app keeps as text files in [folder], for [Moving]: a value for each file, by its path in
 * the folder, and one for when it was last changed, which is the order of the notes. Only files
 * that [moves] says yes to go into the export and come out of one.
 */
class MovedFiles(private val folder: File, private val moves: (path: String) -> Boolean) {
    /** The files there are, as the values of a store. */
    fun read(): Map<String, Any> {
        val found = LinkedHashMap<String, Any>()
        fun look(at: File, path: String) {
            for (file in at.listFiles().orEmpty().sortedBy { it.name }) {
                val name = path + file.name
                if (file.isDirectory) look(file, "$name/")
                else if (moves(name)) {
                    found[name] = file.readText()
                    found[name + CHANGED] = file.lastModified()
                }
            }
        }
        look(folder, "")
        return found
    }

    /**
     * Writes the files among [values] beside those there are; one of the same name is replaced. The
     * export went through the user's hands, so a path that leads out of the folder is left out.
     */
    fun add(values: Map<String, Any>) {
        for ((path, text) in values) {
            if (text !is String || path.split('/').any { it.isEmpty() || it == "." || it == ".." } || !moves(path)) continue
            val file = File(folder, path)
            file.parentFile.mkdirs()
            file.writeText(text)
            (values[path + CHANGED] as? Long)?.let { file.setLastModified(it) }
        }
    }

    companion object {
        // No file has a line break in its name here, so the two kinds of values are never mixed up.
        private const val CHANGED = "\nchanged"

        /** The notes, those in the trash too, without what the sync knows of them: the first one after signing in finds them again. */
        fun notes(folder: File) = MovedFiles(folder) { path ->
            (path.endsWith(".md") || path.endsWith(".txt")) && path.removePrefix(".trash/").none { it == '/' }
        }

        /** The calendars from the web, each a folder of its own in [folder]. Those of an account come back with it. */
        fun webCalendars(folder: File) = MovedFiles(folder) { path ->
            path.count { it == '/' } == 1 && !path.startsWith(".") && !path.endsWith(".tmp")
        }
    }
}

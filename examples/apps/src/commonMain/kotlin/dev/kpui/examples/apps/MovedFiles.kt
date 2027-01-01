package dev.kpui.examples.apps

import dev.kpui.examples.platform.Folder
import dev.kpui.examples.platform.readText

/**
 * What an app keeps as text files in [folder], for [Moving]: a value for each file, by its path in
 * the folder, and one for when it was last changed, which is the order of the notes. Only files
 * that [moves] says yes to go into the export and come out of one.
 */
class MovedFiles(private val folder: Folder, private val moves: (path: String) -> Boolean) {
    /** The files there are, as the values of a store. */
    fun read(): Map<String, Any> {
        val found = LinkedHashMap<String, Any>()
        fun look(at: String) {
            for (file in folder.list(at).orEmpty().sortedBy { it.name }) {
                val name = if (at.isEmpty()) file.name else "$at/${file.name}"
                if (file.isFolder) look(name)
                else if (moves(name)) {
                    found[name] = folder.readText(name)
                    found[name + CHANGED] = file.modified
                }
            }
        }
        look("")
        return found
    }

    /**
     * Writes the files among [values] beside those there are; one of the same name is replaced. The
     * export went through the user's hands, so a path that leads out of the folder is left out.
     */
    fun add(values: Map<String, Any>) {
        for ((path, text) in values) {
            if (text !is String || path.split('/').any { it.isEmpty() || it == "." || it == ".." } || !moves(path)) continue
            folder.write(path, text.encodeToByteArray(), values[path + CHANGED] as? Long)
        }
    }

    companion object {
        // No file has a line break in its name here, so the two kinds of values are never mixed up.
        private const val CHANGED = "\nchanged"

        /** The notes, those in the trash too, without what the sync knows of them: the first one after signing in finds them again. */
        fun notes(folder: Folder) = MovedFiles(folder) { path ->
            (path.endsWith(".md") || path.endsWith(".txt")) && path.removePrefix(".trash/").none { it == '/' }
        }

        /** The calendars from the web, each a folder of its own in [folder]. Those of an account come back with it. */
        fun webCalendars(folder: Folder) = MovedFiles(folder) { path ->
            path.count { it == '/' } == 1 && !path.startsWith(".") && !path.endsWith(".tmp")
        }
    }
}

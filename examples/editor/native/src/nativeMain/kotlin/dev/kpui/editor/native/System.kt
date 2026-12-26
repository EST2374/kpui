package dev.kpui.editor.native

import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.Shells
import dev.kpui.editor.model.lsp.LanguageServerSpec
import dev.kpui.editor.model.lsp.ServerCommand

/** What the native editor needs of the system it runs on, Linux's or Windows'; the rest is [main]'s, shared. */
internal interface EditorSystem {
    /** The files, folders, watching and Git of the system. */
    val fs: ProjectFs

    /** The terminal's shells, or null where the system has none for the editor. */
    val shells: Shells?

    /** The user's home folder, with forward slashes. */
    val home: String

    /** [path] made absolute and normalised, links resolved where it exists, with forward slashes. */
    fun absolute(path: String): String

    fun isDirectory(path: String): Boolean

    fun exists(path: String): Boolean

    /** Makes [folder] and its parents where they are missing, for the user alone. */
    fun makeFolders(folder: String)

    /** The memory the process holds now and at most so far, as the system counts it. */
    fun memory(): String

    /** Opens a web address in the user's browser. */
    fun openUrl(url: String)

    /** The language server [command] started as a program of the system. */
    fun server(command: ServerCommand, log: (String) -> Unit): LanguageServerSpec
}

/** The system the program was built for. */
internal expect val System: EditorSystem

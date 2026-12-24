package dev.kpui.editor.model

/**
 * The names a project's new files and folders may be given, as they are typed into the
 * editor's prompt, and the paths they make. Paths are the system's own ([PathText]).
 */
object FileNames {
    /**
     * Why [typed] cannot name a new entry of a folder, in words for the prompt, or `null` when
     * it can. With [nested] it may name folders on the way (`ui/Main.kt`), as IntelliJ's New
     * File takes them; a rename takes one name only.
     */
    fun problem(typed: String, nested: Boolean): String? {
        val name = typed.trim()
        if (name.isEmpty()) return "Type a name"
        if ('\u0000' in name) return "A name cannot hold this character"
        if (!nested && ('/' in name || '\\' in name)) return "A name cannot hold a slash"
        if (name.startsWith('/') || name.startsWith('\\')) return "The name is taken from this folder: no slash in front"
        val parts = parts(name)
        if (parts.isEmpty()) return "Type a name"
        if (parts.any { it == "." || it == ".." }) return "\".\" and \"..\" are not names"
        if (parts.any { it.isBlank() }) return "A part of the name is empty"
        return null
    }

    /** The path [typed] names inside [folder]; ask [problem] first. */
    fun path(folder: String, typed: String): String = parts(typed.trim()).fold(folder) { at, part -> PathText.child(at, part) }

    private fun parts(name: String): List<String> = name.split('/', '\\').let { all ->
        // A slash at the end ("ui/") is how some type a folder; it names nothing more.
        if (all.size > 1 && all.last().isEmpty()) all.dropLast(1) else all
    }
}

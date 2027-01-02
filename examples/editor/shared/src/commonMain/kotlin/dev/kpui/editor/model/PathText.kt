package dev.kpui.editor.model

/**
 * Paths of a desktop's file system as the text a user types and reads: `/home/me/work`, with
 * `~` for the home folder. Only text is looked at, nothing is asked of the disk. A backslash
 * counts as a slash, and a drive (`C:`) stays in front, so that what Windows writes is read too.
 */
object PathText {
    /** Whether [path] starts at the top of the file system (`/…`, `C:/…`) rather than at some folder. */
    fun isAbsolute(path: String): Boolean = path.startsWith('/') || path.startsWith('\\') || drive(path).isNotEmpty() && path.length > 2

    /**
     * The absolute [path] without `.`, `..`, doubled slashes and a slash at its end: the one
     * way to write it, so that two spellings of a folder compare equal.
     */
    fun normalize(path: String): String {
        val drive = drive(path)
        val parts = ArrayList<String>()
        for (part in path.substring(drive.length).split('/', '\\')) {
            when (part) {
                "", "." -> {}
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts.add(part)
            }
        }
        return drive + "/" + parts.joinToString("/")
    }

    /**
     * [path] as the editor writes paths: with slashes, also where Windows gave it with backslashes
     * (`C:\src\A.kt`, `\\server\share`). Anywhere else a backslash is a letter of a name, and stays.
     */
    fun slashed(path: String): String = if (drive(path).isNotEmpty() || path.startsWith("\\\\")) path.replace('\\', '/') else path

    /** The folder [path] is in, or `null` for the top (`/`, `C:/`). */
    fun parent(path: String): String? {
        val whole = normalize(path)
        val cut = whole.lastIndexOf('/')
        val top = drive(whole).length
        if (whole.length == top + 1) return null
        return if (cut == top) whole.substring(0, top + 1) else whole.substring(0, cut)
    }

    /** The last part of [path], its name; empty for the top. */
    fun name(path: String): String = path.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\')

    /** The path of [name] inside [folder]. */
    fun child(folder: String, name: String): String = if (folder.endsWith('/') || folder.endsWith('\\')) folder + name else "$folder/$name"

    /**
     * The absolute [path], which another program wrote, in the spelling of the paths below [folder]:
     * without `..`, and on [folder]'s drive with the same letter, which some write small (`c:/src`).
     */
    fun spelledAs(path: String, folder: String): String {
        val whole = if (".." in path.split('/', '\\')) normalize(path) else path
        val drive = drive(folder)
        return if (drive.isNotEmpty() && drive(whole).equals(drive, ignoreCase = true)) drive + whole.substring(drive.length) else whole
    }

    /** Whether [path] is somewhere below [folder]; a folder is not inside itself. */
    fun isInside(path: String, folder: String): Boolean {
        val base = folder.trimEnd('/', '\\')
        return path.length > base.length + 1 && path.startsWith(base) && path[base.length].let { it == '/' || it == '\\' }
    }

    /**
     * Where [path] is after the file or folder at [from] became [to]: [to] itself, a path below
     * it, or `null` when [path] has nothing to do with [from].
     */
    fun moved(path: String, from: String, to: String): String? = when {
        path == from -> to
        isInside(path, from) -> to + path.substring(from.length)
        else -> null
    }

    /** [text] with a `~` at its start replaced by [home]; `~user` is left as it is. */
    fun expandHome(text: String, home: String): String = when {
        text == "~" -> home
        text.startsWith("~/") || text.startsWith("~\\") -> child(home, text.substring(2))
        else -> text
    }

    /** [path] with [home] at its start written as `~`, the way a path is shown. */
    fun abbreviate(path: String, home: String): String {
        val base = slashed(home).trimEnd('/')
        return when {
            base.isEmpty() -> path
            path == base -> "~"
            path.startsWith(base) && path[base.length] == '/' -> "~" + path.substring(base.length)
            else -> path
        }
    }

    // "C:" where the path starts with a drive, else nothing.
    private fun drive(path: String): String =
        if (path.length >= 2 && path[1] == ':' && path[0].isLetter()) path.substring(0, 2) else ""
}

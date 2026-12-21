package dev.kpui.examples.apps.notes

import dev.kpui.examples.apps.notes.markdown.NoteText

/**
 * The names an export gives the notes' files. In the app's storage a new note is named by the
 * moment it was made (`1765022400000.md`), which says nothing in a folder the user browses; an
 * export names each file after the note's title, or its first line, as a Markdown file:
 * `Pumpkin soup.md`.
 *
 * A name keeps only what every file system and provider takes (no `/ \ : * ? " < > |`, no
 * control characters, no dot or space at its end, not one of Windows' device names, at most
 * [MAX_BYTES] bytes of UTF-8), and is unique in the export without regard to case, since the
 * phone's shared storage and SD cards do not tell `Soup.md` from `soup.md`. Notes with the
 * same title are told apart as `Soup (2).md`, in the order of their own file names, which is
 * the order they were made in: exporting again gives every note the name it had, so the files
 * of an earlier export are written over and not copied ([DocumentTreeFolder]).
 */
object ExportNames {
    /** How long a name may be before its `.md`, in bytes of UTF-8; file systems allow 255. */
    const val MAX_BYTES = 120

    /** The export's file name of every note in [notes], by the note's own [Note.name]. */
    fun of(notes: List<Note>): Map<String, String> {
        val taken = HashSet<String>()
        val names = LinkedHashMap<String, String>()
        for (note in notes.sortedBy { it.name }) {
            val base = baseOf(note)
            var name = "$base.md"
            var n = 2
            while (!taken.add(name.lowercase())) name = "$base (${n++}).md"
            names[note.name] = name
        }
        return names
    }

    /** What [note]'s name is made of: its title, else its first line, else its own file name. */
    private fun baseOf(note: Note): String {
        val (title, body) = NoteText.split(note.text)
        val words = title.ifEmpty { NoteText.preview(body, 1).firstOrNull()?.text.orEmpty() }
        return safe(words).ifEmpty { safe(note.name.substringBeforeLast('.')) }.ifEmpty { "Note" }
    }

    /** [text] as a file name without its extension: see [ExportNames]. Empty if nothing is left. */
    fun safe(text: String): String {
        val out = StringBuilder()
        for (c in text) {
            out.append(if (c < ' ' || c == '\u007F' || c in FORBIDDEN) ' ' else c)
        }
        // One space between words, and nothing a name may not end (or, for a dot, start) with.
        var name = out.toString().replace(spaces, " ").trim().trimStart('.').trimEnd('.', ' ')
        name = shorten(name).trimEnd('.', ' ')
        if (name.uppercase() in DEVICES) name += "_"
        return name
    }

    // Cuts [name] to MAX_BYTES of UTF-8, at a word where one is near, never inside a character.
    private fun shorten(name: String): String {
        if (name.encodeToByteArray().size <= MAX_BYTES) return name
        var bytes = 0
        var end = 0
        while (end < name.length) {
            val step = if (name[end].isHighSurrogate() && end + 1 < name.length) 2 else 1
            val size = name.substring(end, end + step).encodeToByteArray().size
            if (bytes + size > MAX_BYTES) break
            bytes += size
            end += step
        }
        val space = name.lastIndexOf(' ', end)
        return name.substring(0, if (space > end * 2 / 3) space else end)
    }

    private const val FORBIDDEN = "/\\:*?\"<>|"
    private val spaces = Regex("\\s+")

    // Names Windows keeps for devices, whatever follows the dot; an SD card may meet Windows.
    private val DEVICES = setOf("CON", "PRN", "AUX", "NUL") +
        (1..9).flatMap { listOf("COM$it", "LPT$it") }
}

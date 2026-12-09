package dev.kpui.editor.ui

/**
 * Kotlin to show when there is no file: in the desktop program without an argument, in the
 * tests' pictures and in the benchmarks, which repeat it to any length with [lines].
 */
object SampleCode {
    /** One screenful of Kotlin that uses most of what the tokenizer tells apart. */
    val kotlin: String = """
        |package dev.example.notes
        |
        |import kotlin.math.max
        |
        |/**
        | * A note with a title and a body. Notes are sorted by when they changed last;
        | * /* nested comments */ end where they should.
        | */
        |@JvmInline
        |value class NoteId(val value: Long)
        |
        |data class Note(
        |    val id: NoteId,
        |    val title: String,
        |    val body: String = "",
        |    val changed: Long = 0L,
        |)
        |
        |sealed interface Change {
        |    data class Rename(val title: String) : Change
        |    data object Clear : Change
        |}
        |
        |class Notebook(private val clock: () -> Long) {
        |    private val notes = LinkedHashMap<NoteId, Note>()
        |    private var nextId = 1L
        |
        |    fun add(title: String): Note {
        |        val note = Note(NoteId(nextId++), title, changed = clock())
        |        notes[note.id] = note
        |        return note
        |    }
        |
        |    fun apply(id: NoteId, change: Change): Note? {
        |        val note = notes[id] ?: return null
        |        val changed = when (change) {
        |            is Change.Rename -> note.copy(title = change.title.trim())
        |            Change.Clear -> note.copy(body = "")
        |        }
        |        notes[id] = changed.copy(changed = max(clock(), note.changed + 1))
        |        return notes[id]
        |    }
        |
        |    fun summary(): String {
        |        val longest = notes.values.maxOfOrNull { it.title.length } ?: 0
        |        // Titles in one column, padded to the longest.
        |        return notes.values.sortedByDescending { it.changed }.joinToString("\n") {
        |            "${'$'}{it.title.padEnd(longest)}  \t${'$'}{it.body.length} chars, id=${'$'}{it.id.value}"
        |        }
        |    }
        |
        |    val size: Int get() = notes.size
        |    val isEmpty get() = size == 0 && nextId > 0x10 || 1.5e3 < 0.25f
        |    val banner = ${"\"\"\""}
        |        Notebook of ${'$'}size notes
        |    ${"\"\"\""}.trimIndent()
        |}
        |""".trimMargin()

    /** [kotlin] repeated until it is [count] lines long, for scrolling through a large file. */
    fun lines(count: Int): String {
        val source = kotlin.lines()
        val out = StringBuilder(count * 40)
        for (i in 0 until count) {
            out.append(source[i % source.size])
            if (i < count - 1) out.append('\n')
        }
        return out.toString()
    }
}

package dev.kpui.examples.apps.notes

import dev.kpui.examples.apps.SampleDates
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Where a note's file lies: with the notes, or in the trash. */
enum class Shelf { Notes, Trash }

/**
 * A note as its file holds it: [name] is the file's name (`1765022400000.md`), [text] its
 * Markdown, [modified] when it was last changed, or for a note in the trash when it went there.
 */
data class Note(val name: String, val text: String, val modified: Long) {
    /** The title: the first line when it is a heading (`# Shopping`), else empty. */
    val title: String get() = NoteText.split(text).first

    /** Everything below the title. */
    val body: String get() = NoteText.split(text).second

    /** Whether the note holds nothing worth keeping: no title and no text. */
    val isBlank: Boolean get() = text.isBlank()
}

/**
 * Where the notes are kept (APPS-ROADMAP.md, W3): one Markdown file per note, so that the notes
 * can be read, copied and moved without the app. [FolderNoteStore] keeps them in a folder, on
 * Android in the app's storage; the tests and the desktop preview use [MemoryNoteStore].
 *
 * Reading suspends, writing does not: a write is queued and done in order, off the UI thread,
 * and [flush] waits for all of them.
 */
interface NoteStore {
    /** Every note on [shelf], in no particular order. */
    suspend fun load(shelf: Shelf): List<Note>

    /** Writes [note] onto [shelf], replacing the file of the same name. */
    fun write(note: Note, shelf: Shelf = Shelf.Notes)

    /** Moves the note [name] from one shelf to the other, marking it changed at [modified]. */
    fun move(name: String, from: Shelf, to: Shelf, modified: Long)

    /** Deletes the note [name] from [shelf] for good. */
    fun delete(name: String, shelf: Shelf)

    /** Waits until every write so far has reached the disk. */
    fun flush() {}
}

/**
 * How a note's Markdown is split into a title and a body, and the body into [NoteBlock]s, and
 * written back. A note that starts with a level-one heading has that as its title; a checklist
 * item is a line `- [ ] text` or `- [x] text` (also with `*` or `+`). Everything else is text and
 * stays as it was written: reading a note and writing it back changes nothing.
 */
object NoteText {
    private val item = Regex("^[-*+] \\[([ xX])] ?(.*)$")

    /** The title and the body of [text]. */
    fun split(text: String): Pair<String, String> {
        if (!text.startsWith("# ")) return "" to text
        val end = text.indexOf('\n')
        if (end < 0) return text.substring(2).trim() to ""
        // One empty line after the title belongs to it.
        val rest = text.substring(end + 1)
        return text.substring(2, end).trim() to (if (rest.startsWith("\n")) rest.substring(1) else rest)
    }

    /** [title] and [body] as one Markdown text. */
    fun join(title: String, body: String): String {
        val heading = title.replace('\n', ' ').trim()
        return when {
            heading.isEmpty() -> body
            body.isEmpty() -> "# $heading\n"
            else -> "# $heading\n\n$body"
        }
    }

    /** The checklist item [line] is, or `null` when it is text. */
    fun itemOf(line: String): Pair<Boolean, String>? {
        val match = item.find(line) ?: return null
        return (match.groupValues[1] != " ") to match.groupValues[2]
    }

    /**
     * [body] as blocks: runs of text lines (their empty lines among them, so that reading a note
     * and writing it back changes nothing), each table, and each checklist item on its own. A
     * table becomes a block of its own so that the editor shows it as a grid of cells.
     */
    fun blocks(body: String, ids: () -> Int): List<NoteBlock> {
        val out = ArrayList<NoteBlock>()
        val text = ArrayList<String>()
        fun endText() {
            if (text.isNotEmpty()) out += NoteBlock(ids(), text.joinToString("\n"))
            text.clear()
        }
        val lines = body.split('\n')
        var i = 0
        while (i < lines.size) {
            val table = Markdown.tableAt(lines, i)
            if (table != null) {
                endText()
                out += NoteBlock(ids(), lines.subList(i, table.second).joinToString("\n"))
                i = table.second
                continue
            }
            val item = itemOf(lines[i])
            if (item == null) {
                text += lines[i]
            } else {
                endText()
                out += NoteBlock(ids(), item.second, item = true, checked = item.first)
            }
            i++
        }
        endText()
        return out
    }

    /**
     * [blocks] written as Markdown, each on its own lines. A table is followed by an empty line
     * where what comes next starts with a `|`: read again, the table would take that line as
     * one of its rows (a table inserted after a table would join it).
     */
    fun write(blocks: List<NoteBlock>): String {
        val out = StringBuilder()
        for (i in blocks.indices) {
            val block = blocks[i]
            if (i > 0) {
                out.append('\n')
                val before = blocks[i - 1]
                if (!before.item && Markdown.tableOf(before.text) != null && !block.item &&
                    block.text.substringBefore('\n').contains('|')
                ) out.append('\n')
            }
            out.append(if (block.item) "- [${if (block.checked) "x" else " "}] ${block.text}" else block.text)
        }
        return out.toString()
    }

    /**
     * The first lines of [body] for a note's card in the list, at most [count] of them, without
     * the empty ones: text as it is, checklist items with whether they are done.
     */
    fun preview(body: String, count: Int): List<PreviewLine> {
        val out = ArrayList<PreviewLine>(count)
        for (line in body.split('\n')) {
            if (out.size == count) break
            if (line.isBlank()) continue
            val item = itemOf(line)
            if (item != null) {
                out += PreviewLine(Markdown.plain(item.second), item = true, checked = item.first)
                continue
            }
            // A card shows what the note reads, not its Markdown: no marks, no table rules, and
            // a callout's card by its text, not by its marker.
            val trimmed = line.trim()
            if (fenceOrRule.matches(trimmed)) continue
            val shown = Markdown.plain(
                trimmed.replace(leadingMarks, "").replace(calloutMark, "").trim().trim('|').replace(" | ", "  ·  "),
            )
            if (shown.isNotBlank()) out += PreviewLine(shown)
        }
        return out
    }

    private val leadingMarks = Regex("^(#{1,6}\\s+|>\\s?|[-*+]\\s+)+")
    private val calloutMark = Regex("^\\[!\\w+]\\s*")
    private val fenceOrRule = Regex("^(```.*|~~~.*|([-*_]\\s*){3,}|\\|?[\\s:|-]*-[\\s:|-]*)$")

    /** How many of the checklist items in [body] are done, and how many there are. */
    fun progress(body: String): Pair<Int, Int> {
        var done = 0
        var all = 0
        for (line in body.split('\n')) {
            val item = itemOf(line) ?: continue
            all++
            if (item.first) done++
        }
        return done to all
    }
}

/**
 * A piece of a note in the editor: a run of text, or one checklist [item]. [id] tells the
 * editor's fields apart while blocks come and go; it is not saved.
 */
data class NoteBlock(val id: Int, val text: String, val item: Boolean = false, val checked: Boolean = false)

/** One line of a note's preview in the list. */
data class PreviewLine(val text: String, val item: Boolean = false, val checked: Boolean = false)

/**
 * The notes as files in [folder] (`*.md`, also `*.txt` put there by hand), the trash in its
 * `.trash` folder. A file is written next to its place and then renamed, so a crash never leaves
 * half a note. The files' modification time is the note's [Note.modified].
 */
class FolderNoteStore(private val folder: File) : NoteStore {
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "kpui-notes").apply { isDaemon = true } }
    private val dispatcher = writer.asCoroutineDispatcher()

    private fun dir(shelf: Shelf) = if (shelf == Shelf.Notes) folder else File(folder, ".trash")

    // Reading goes through the writer too, so it sees every write queued before it.
    override suspend fun load(shelf: Shelf): List<Note> = withContext(dispatcher) {
        val files = dir(shelf).listFiles() ?: return@withContext emptyList()
        files.filter { it.isFile && (it.name.endsWith(".md") || it.name.endsWith(".txt")) }
            .mapNotNull { file -> runCatching { Note(file.name, file.readText(), file.lastModified()) }.getOrNull() }
    }

    override fun write(note: Note, shelf: Shelf) {
        writer.execute {
            val dir = dir(shelf)
            dir.mkdirs()
            val temp = File(dir, ".${note.name}.tmp")
            temp.writeText(note.text)
            temp.setLastModified(note.modified)
            val target = File(dir, note.name)
            if (!temp.renameTo(target)) {
                target.delete()
                temp.renameTo(target)
            }
        }
    }

    override fun move(name: String, from: Shelf, to: Shelf, modified: Long) {
        writer.execute {
            val source = File(dir(from), name)
            if (!source.exists()) return@execute
            val dir = dir(to)
            dir.mkdirs()
            val target = File(dir, name)
            target.delete()
            if (source.renameTo(target)) target.setLastModified(modified)
        }
    }

    override fun delete(name: String, shelf: Shelf) {
        writer.execute { File(dir(shelf), name).delete() }
    }

    override fun flush() {
        writer.submit {}.get(10, TimeUnit.SECONDS)
    }
}

/** A [NoteStore] in memory, for the tests and the desktop preview. */
class MemoryNoteStore(notes: List<Note> = emptyList(), trash: List<Note> = emptyList()) : NoteStore {
    private val shelves = mapOf(
        Shelf.Notes to notes.associateBy { it.name }.toMutableMap(),
        Shelf.Trash to trash.associateBy { it.name }.toMutableMap(),
    )

    /** What is on [shelf] now, by name. */
    fun on(shelf: Shelf): Map<String, Note> = shelves.getValue(shelf).toMap()

    override suspend fun load(shelf: Shelf): List<Note> = shelves.getValue(shelf).values.toList()

    override fun write(note: Note, shelf: Shelf) {
        shelves.getValue(shelf)[note.name] = note
    }

    override fun move(name: String, from: Shelf, to: Shelf, modified: Long) {
        val note = shelves.getValue(from).remove(name) ?: return
        shelves.getValue(to)[name] = note.copy(modified = modified)
    }

    override fun delete(name: String, shelf: Shelf) {
        shelves.getValue(shelf).remove(name)
    }
}

/** Made-up notes for the desktop, the tests and the screenshots, dated around [SampleDates]. */
object SampleNotes {
    private const val NOW = SampleDates.DEC_6_2026_NOON
    private const val HOUR = 3_600_000L
    private const val DAY = 24 * HOUR

    val notes = listOf(
        Note("shopping.md", "# Shopping\n\n- [ ] Oat milk\n- [x] Apples\n- [ ] Bread\n- [ ] Coffee beans\n- [x] Basil", NOW - 2 * HOUR),
        Note("door-code.md", "# Door code\n\nGarden gate 4711, bike shed key is under the blue pot.", NOW - 9 * DAY),
        Note("trip.md", "# Weekend in Salzburg\n\nTrain at 8:12 from the main station, back Sunday 18:40.\n\n- [x] Book the hotel\n- [ ] Ask Anna about the museum pass\n- [ ] Rain jacket", NOW - DAY),
        Note("ideas.md", "Ideas for the garden: a bench under the apple tree, more lavender along the path, a small pond?", NOW - 3 * DAY),
        Note("soup.md", "# Pumpkin soup\n\n1 Hokkaido pumpkin, 2 carrots, 1 onion, ginger, 400 ml coconut milk.\nRoast the pumpkin first, then everything into the pot for 20 minutes.", NOW - 20 * DAY),
        Note("talk.md", TALK, NOW - 30 * DAY),
        Note("books.md", "# Books\n\n- [x] The Left Hand of Darkness\n- [ ] Piranesi\n- [ ] A Psalm for the Wild-Built", NOW - 40 * DAY),
    )

    /** A note that uses more of Markdown: sections to present, a table, code, a quote, a callout and links. */
    const val TALK = """# Composting at home

A short talk for the garden club, **ten minutes** and a few questions.
Its point: kitchen and garden ==waste== wants to be soil.

## Why compost

- Less waste in the bin: about *a third* of it is kitchen scraps
- Better soil for the beds
  - holds water longer
  - feeds the worms

> The best time to start a heap was last year. The second best is now.

> [!TIP]
> Start with leaves: they heat the heap up.

## Green and brown

| Green | Brown | Ratio |
| --- | --- | :-: |
| Vegetable peel | Dry leaves | 1 : 2 |
| Grass cuttings | Cardboard | 1 : 3 |
| Coffee grounds | Straw | 1 : 2 |

## Checklist for the heap

- [x] A shady spot
- [ ] Mix in the `brown` layer each week
- [ ] Turn it every ~~month~~ two weeks

---

1. Start small
2. Keep it moist
3. Be patient

```
temperature: 55 °C after a week
```

More at [the soil guide](https://example.com/compost) or https://example.org."""

    val trash = listOf(
        Note("old-list.md", "# Old list\n\n- [x] Batteries\n- [x] Stamps", NOW - 5 * DAY),
    )

    /** The notes the samples pin, as [NotesModel] saves them. */
    val pinned = "shopping.md\ndoor-code.md"
}

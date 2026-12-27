package dev.kpui.examples.apps.notes

import dev.kpui.Image
import dev.kpui.ImageRequest
import dev.kpui.decodeImage
import dev.kpui.examples.apps.SampleDates
import dev.kpui.examples.apps.notes.markdown.NoteText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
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

    /**
     * Keeps a picture for a note, added at [at], and answers what the note names it by:
     * `pictures/note-<at>.<extension>`, a path from the notes' folder, so that the Markdown shows
     * it in other programs too. Throws an `IOException` when it cannot be kept.
     */
    suspend fun addPicture(bytes: ByteArray, extension: String, at: Long): String

    /** The bytes of the picture [source] that [addPicture] kept, or `null` when it is not there. */
    suspend fun readPicture(source: String): ByteArray?

    /** The picture [source] to show, where [addPicture] kept it; `null` for any other. */
    fun picture(source: String): ImageRequest? = if (NoteText.isOwnPicture(source)) StoredPicture(this, source) else null

    /**
     * Deletes the pictures added before [before] that no note on either shelf names any more:
     * those of notes deleted for good, and those taken out of a note.
     */
    fun sweepPictures(before: Long)

    /** Waits until every write so far has reached the disk. */
    fun flush() {}
}

/** When the picture [name] was added, from its name (`note-1765022400000-1.png`). */
private fun addedAt(name: String): Long = name.removePrefix("note-").takeWhile { it.isDigit() }.toLongOrNull() ?: Long.MAX_VALUE

/** A picture of [store], decoded whole; hosts that can decode to size show the file instead ([NotesPlatform.image]). */
private class StoredPicture(private val store: NoteStore, private val source: String) : ImageRequest() {
    // Its store too: two of them can have a picture of the same name.
    override val key: Any = store to source

    override suspend fun load(width: Int, height: Int): Image? {
        val bytes = store.readPicture(source) ?: return null
        return withContext(Dispatchers.Default) { decodeImage(bytes) }
    }
}

/**
 * The colour of a note's card and page, as other notes apps tint theirs: each colour as an RGB
 * value for the [light] and the [dark] theme. [None] is the app's plain surface. A note's
 * colour is kept in the settings, not in its Markdown file, which stays as it was written.
 */
enum class NoteColor(val label: String, val light: Int, val dark: Int) {
    None("None", 0, 0),
    Amber("Amber", 0xFBE9A6, 0x4F4020),
    Green("Green", 0xCDE8D5, 0x21432F),
    Blue("Blue", 0xC9E1F2, 0x22374D),
    Pink("Pink", 0xF6CBD9, 0x4B2A38),
    Lavender("Lavender", 0xDDD3F0, 0x362D52),
    Grey("Grey", 0xE8E8E4, 0x3A3A37),
}

/**
 * The notes as files in [folder] (`*.md`, also `*.txt` put there by hand), the trash in its
 * `.trash` folder, their pictures in `pictures`. A file is written next to its place and then renamed, so a crash never leaves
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

    override suspend fun addPicture(bytes: ByteArray, extension: String, at: Long): String = withContext(dispatcher) {
        val dir = File(folder, PICTURES)
        dir.mkdirs()
        var file = File(dir, "note-$at.$extension")
        var n = 1
        while (file.exists()) file = File(dir, "note-$at-${n++}.$extension")
        val temp = File(dir, ".${file.name}.tmp")
        try {
            temp.writeBytes(bytes)
            if (!temp.renameTo(file)) throw IOException("${file.name} could not be written")
        } catch (e: IOException) {
            temp.delete()
            throw e
        }
        "$PICTURES/${file.name}"
    }

    override suspend fun readPicture(source: String): ByteArray? = withContext(dispatcher) {
        if (!NoteText.isOwnPicture(source)) null else File(folder, source).takeIf { it.isFile }?.readBytes()
    }

    override fun sweepPictures(before: Long) {
        writer.execute {
            val old = File(folder, PICTURES).listFiles().orEmpty()
                .filter { NoteText.isOwnPicture("$PICTURES/${it.name}") && addedAt(it.name) < before }
            if (old.isEmpty()) return@execute
            val named = HashSet<String>()
            try {
                for (shelf in Shelf.entries) {
                    val dir = dir(shelf)
                    if (!dir.exists()) continue
                    val files = dir.listFiles() ?: return@execute
                    for (file in files) if (file.isFile) named += NoteText.pictures(file.readText())
                }
            } catch (e: IOException) {
                // A note that cannot be read now may name any of them: they stay.
                return@execute
            }
            for (file in old) if ("$PICTURES/${file.name}" !in named) file.delete()
        }
    }

    override fun flush() {
        writer.submit {}.get(10, TimeUnit.SECONDS)
    }

    private companion object {
        const val PICTURES = "pictures"
    }
}

/** A [NoteStore] in memory, for the tests and the desktop preview. */
class MemoryNoteStore(notes: List<Note> = emptyList(), trash: List<Note> = emptyList()) : NoteStore {
    private val shelves = mapOf(
        Shelf.Notes to notes.associateBy { it.name }.toMutableMap(),
        Shelf.Trash to trash.associateBy { it.name }.toMutableMap(),
    )

    /** The pictures of the notes, by what a note names them. */
    val pictures = LinkedHashMap<String, ByteArray>()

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

    override suspend fun addPicture(bytes: ByteArray, extension: String, at: Long): String {
        var source = "pictures/note-$at.$extension"
        var n = 1
        while (source in pictures) source = "pictures/note-$at-${n++}.$extension"
        pictures[source] = bytes
        return source
    }

    override suspend fun readPicture(source: String): ByteArray? = pictures[source]

    override fun sweepPictures(before: Long) {
        val named = shelves.values.flatMap { it.values }.flatMapTo(HashSet()) { NoteText.pictures(it.text) }
        pictures.keys.filter { it !in named && addedAt(it.substringAfter('/')) < before }.forEach(pictures::remove)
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

package dev.kpui.examples.apps.notes

import dev.kpui.Image
import dev.kpui.ImageRequest
import dev.kpui.decodeImage
import dev.kpui.examples.apps.SampleDates
import dev.kpui.examples.apps.notes.markdown.NoteText
import dev.kpui.examples.apps.reasonOf
import dev.kpui.examples.platform.Folder
import dev.kpui.examples.platform.IOException
import dev.kpui.examples.platform.WorkQueue
import dev.kpui.examples.platform.readText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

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

/** Changes that did not reach the disk: to the notes [names], the last time because of [reason] ([reasonOf]). */
data class Unsaved(val names: Set<String>, val reason: String)

/** Notes that are there and could not be read: those in the files [names], or a whole shelf where that is empty, because of [reason] ([reasonOf]). */
data class Unread(val names: Set<String>, val reason: String)

/**
 * That a shelf was not read whole ([NoteStore.load]). The notes in the files [names] are there and
 * cannot be read, or, where that is empty, not even which notes there are is known. [read] are the
 * others: not all there are, so what is missing in them must not be taken for deleted.
 */
class UnreadNotesException(val read: List<Note>, val names: Set<String>, cause: Throwable) : IOException(cause.message, cause)

/**
 * Where the notes are kept (APPS-ROADMAP.md, W3): one Markdown file per note, so that the notes
 * can be read, copied and moved without the app. [FolderNoteStore] keeps them in a folder, on
 * Android in the app's storage; the tests and the desktop preview use [MemoryNoteStore].
 *
 * Reading suspends, writing does not: a write is queued and done in order, off the UI thread,
 * and [flush] waits for all of them. One that fails is told in [unsaved] and stays queued.
 */
interface NoteStore {
    /**
     * Every note on [shelf], in no particular order. Throws an [UnreadNotesException] when there may
     * be more than could be read; a shelf that is not there yet has none.
     */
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

    /** The changes that could not be made, for as long as there are any: [load] has them, the disk does not. */
    val unsaved: StateFlow<Unsaved?> get() = allSaved

    /** Tries the [unsaved] changes once more. A further change to the same note does that too. */
    fun retry() {}

    /**
     * Does [task] once every change so far is made: at once, or when the [unsaved] ones are. Only the
     * last such task is kept. For what says of the notes that they are here ([NotesSync]'s state).
     */
    fun whenSaved(task: () -> Unit) = task()

    /** Waits until every write so far has reached the disk, or failed again. */
    fun flush() {}
}

private val allSaved = MutableStateFlow<Unsaved?>(null)

/** When the picture [name] was added, from its name (`note-1765022400000-1.png`). */
private fun addedAt(name: String): Long = name.removePrefix("note-").takeWhile { it.isDigit() }.toLongOrNull() ?: Long.MAX_VALUE

/** A picture of [store]; hosts that read one from its file without holding all of it show that instead ([NotesPlatform.image]). */
private class StoredPicture(private val store: NoteStore, private val source: String) : ImageRequest() {
    // Its store too: two of them can have a picture of the same name.
    override val key: Any = store to source

    override suspend fun load(width: Int, height: Int): Image? {
        val bytes = store.readPicture(source) ?: return null
        return withContext(Dispatchers.Default) { decodeImage(bytes, width, height) }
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
 * `.trash` folder, their pictures in `pictures`. A crash never leaves half a note ([Folder.write]).
 * The files' modification time is the note's [Note.modified].
 *
 * A change that fails, as on a full disk, is kept and made later ([retry]), and what is done to the
 * same note after it waits behind it. The other notes go on being saved.
 */
class FolderNoteStore(private val folder: Folder) : NoteStore {
    private val writer = WorkQueue("kpui-notes")

    // The changes that failed, and those behind them, by the note's name. Only the writer's thread has them.
    private val waiting = LinkedHashMap<String, ArrayList<Change>>()
    private var reason = ""
    private var afterwards: (() -> Unit)? = null

    private val told = MutableStateFlow<Unsaved?>(null)
    override val unsaved: StateFlow<Unsaved?> get() = told

    private sealed class Change(val name: String) {
        class Write(val note: Note, val shelf: Shelf) : Change(note.name)
        class Move(name: String, val from: Shelf, val to: Shelf, val modified: Long) : Change(name)
        class Delete(name: String, val shelf: Shelf) : Change(name)
    }

    private fun change(change: Change) = writer.execute {
        val changes = waiting.getOrPut(change.name) { ArrayList() }
        // A file written over or deleted next need not be written first.
        val last = changes.lastOrNull() as? Change.Write
        val over = when (change) {
            is Change.Write -> change.shelf
            is Change.Delete -> change.shelf
            is Change.Move -> null
        }
        if (last != null && last.shelf == over) changes.removeAt(changes.lastIndex)
        changes += change
        makeAll(change.name)
        settle()
    }

    // Makes the changes to the note [name] in their order, up to the first that fails.
    private fun makeAll(name: String) {
        val changes = waiting[name] ?: return
        try {
            while (changes.isNotEmpty()) {
                make(changes.first())
                changes.removeAt(0)
            }
            waiting.remove(name)
        } catch (e: Exception) {
            reason = reasonOf(e)
        }
    }

    private fun make(change: Change) {
        when (change) {
            is Change.Write -> folder.write(path(change.shelf, change.name), change.note.text.encodeToByteArray(), change.note.modified)
            // A file that is not there is not what failed: another program may have taken it.
            is Change.Move -> {
                val from = path(change.from, change.name)
                if (!folder.move(from, path(change.to, change.name), change.modified) && folder.exists(from)) throw IOException("a file could not be moved")
            }
            is Change.Delete -> {
                val path = path(change.shelf, change.name)
                if (!folder.delete(path) && folder.exists(path)) throw IOException("a file could not be deleted")
            }
        }
    }

    private fun makeWaiting() {
        for (name in waiting.keys.toList()) makeAll(name)
        settle()
    }

    // Tells what still waits, and does what waited for the last of it.
    private fun settle() {
        told.value = if (waiting.isEmpty()) null else Unsaved(waiting.keys.toSet(), reason)
        val task = afterwards ?: return
        if (waiting.isNotEmpty()) return
        try {
            task()
            afterwards = null
        } catch (e: Exception) {
            // It is done with the next change, or by the next task in its place.
        }
    }

    override fun retry() = writer.execute { makeWaiting() }

    override fun whenSaved(task: () -> Unit) = writer.execute {
        afterwards = task
        settle()
    }

    private fun path(shelf: Shelf, name: String) = if (shelf == Shelf.Notes) name else "$TRASH/$name"

    private fun dir(shelf: Shelf) = if (shelf == Shelf.Notes) "" else TRASH

    // Reading goes through the writer too, so it sees every write queued before it.
    override suspend fun load(shelf: Shelf): List<Note> = withContext(writer.dispatcher) {
        makeWaiting()
        if (waiting.isEmpty()) return@withContext files(shelf).all()
        // The notes as they are to be, not as an old file has them.
        val shelves = Shelf.entries.associateWith(::files)
        for (change in waiting.values.flatten()) when (change) {
            is Change.Write -> shelves.getValue(change.shelf).put(change.note)
            is Change.Delete -> shelves.getValue(change.shelf).remove(change.name)
            is Change.Move -> shelves.getValue(change.from).notes.remove(change.name)?.let {
                shelves.getValue(change.to).put(it.copy(modified = change.modified))
            }
        }
        shelves.getValue(shelf).all()
    }

    // What is on a shelf, by name, and what could not be read of it.
    private class Found {
        val notes = LinkedHashMap<String, Note>()
        private val unread = LinkedHashSet<String>()
        private var failure: Throwable? = null
        private var listed = true

        fun put(note: Note) {
            notes[note.name] = note
            unread -= note.name
        }

        fun remove(name: String) {
            notes -= name
            unread -= name
        }

        fun unread(name: String, e: Throwable) {
            unread += name
            failure = failure ?: e
        }

        fun notListed(e: Throwable) {
            listed = false
            failure = e
        }

        fun all(): List<Note> {
            val read = notes.values.toList()
            val e = failure
            if (e != null && (!listed || unread.isNotEmpty())) throw UnreadNotesException(read, if (listed) unread else emptySet(), e)
            return read
        }
    }

    private fun files(shelf: Shelf): Found {
        val found = Found()
        val files = folder.list(dir(shelf))
        if (files == null) {
            // Not there is an empty shelf; there and not to be listed is one nobody knows.
            if (folder.exists(dir(shelf))) found.notListed(IOException("the notes' folder cannot be read"))
            return found
        }
        for (file in files) {
            if (file.isFolder || !file.name.endsWith(".md") && !file.name.endsWith(".txt")) continue
            val path = path(shelf, file.name)
            try {
                found.put(Note(file.name, folder.readText(path), file.modified))
            } catch (e: Throwable) {
                // Also a file too large for the memory. One that went since it was listed is no failure.
                if (folder.exists(path)) found.unread(file.name, e)
            }
        }
        return found
    }

    override fun write(note: Note, shelf: Shelf) {
        change(Change.Write(note, shelf))
    }

    override fun move(name: String, from: Shelf, to: Shelf, modified: Long) {
        change(Change.Move(name, from, to, modified))
    }

    override fun delete(name: String, shelf: Shelf) {
        change(Change.Delete(name, shelf))
    }

    override suspend fun addPicture(bytes: ByteArray, extension: String, at: Long): String = withContext(writer.dispatcher) {
        var source = "$PICTURES/note-$at.$extension"
        var n = 1
        while (folder.exists(source)) source = "$PICTURES/note-$at-${n++}.$extension"
        folder.write(source, bytes)
        source
    }

    override suspend fun readPicture(source: String): ByteArray? = withContext(writer.dispatcher) {
        if (NoteText.isOwnPicture(source) && folder.exists(source)) folder.read(source) else null
    }

    override fun sweepPictures(before: Long) {
        writer.execute {
            val old = folder.list(PICTURES).orEmpty().map { "$PICTURES/${it.name}" to it.name }
                .filter { (source, name) -> NoteText.isOwnPicture(source) && addedAt(name) < before }
            if (old.isEmpty()) return@execute
            val named = HashSet<String>()
            for (change in waiting.values.flatten()) if (change is Change.Write) named += NoteText.pictures(change.note.text)
            try {
                for (shelf in Shelf.entries) {
                    if (!folder.exists(dir(shelf))) continue
                    val files = folder.list(dir(shelf)) ?: return@execute
                    for (file in files) if (!file.isFolder) named += NoteText.pictures(folder.readText(path(shelf, file.name)))
                }
            } catch (e: IOException) {
                // A note that cannot be read now may name any of them: they stay.
                return@execute
            }
            for ((source, _) in old) if (source !in named) folder.delete(source)
        }
    }

    override fun flush() {
        retry()
        writer.flush()
    }

    private companion object {
        const val PICTURES = "pictures"
        const val TRASH = ".trash"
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

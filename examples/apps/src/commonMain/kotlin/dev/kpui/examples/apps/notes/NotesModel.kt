package dev.kpui.examples.apps.notes

import dev.kpui.Entity
import dev.kpui.examples.apps.Dates
import dev.kpui.examples.apps.MemorySettings
import dev.kpui.examples.apps.Nav
import dev.kpui.examples.apps.SampleDates
import dev.kpui.examples.apps.SettingsStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/** The screens of the notes app. */
sealed interface NotesScreen {
    /** The notes, the first screen. */
    data object List : NotesScreen

    /** The note in the file [name], open for writing. */
    data class Open(val name: String) : NotesScreen

    /** The notes in the trash. */
    data object Trash : NotesScreen
}

/** What the notes app asks of the platform besides its files. */
interface NotesPlatform {
    /** Offers [text] to other apps, with [subject] where they take one (an e-mail's). */
    fun share(subject: String, text: String) {}
}

/**
 * The notes app of APPS-ROADMAP.md (W3): the notes, the one open for writing ([draft]), the
 * trash, and which notes are pinned. It reads nothing before [start].
 *
 * What is typed is saved a moment after the typing stops, at once when the note is closed, and
 * when the app goes to the background ([saveNow]). A note left empty is not kept. Moving a note
 * to the trash can be undone for a few seconds; notes stay in the trash for [TRASH_DAYS] days.
 */
class NotesModel(
    private val store: NoteStore = MemoryNoteStore(SampleNotes.notes, SampleNotes.trash),
    private val settings: SettingsStore = MemorySettings(mapOf(PINNED to SampleNotes.pinned)),
    val dates: Dates = SampleDates(),
    private val platform: NotesPlatform = object : NotesPlatform {},
) : Entity() {
    /** The notes, in no particular order; see [pinnedNotes] and [otherNotes]. */
    var notes: List<Note> by state(emptyList())
        private set

    /** The notes in the trash, the newest first. */
    var trash: List<Note> by state(emptyList())
        private set

    /** Whether the notes have been read, to tell "none" from "not yet". */
    var loaded: Boolean by state(false)
        private set

    /** The names of the pinned notes. */
    var pinned: Set<String> by state(emptySet())
        private set

    /** What the search field holds. */
    var query: String by state("")

    /** The note just moved to the trash, while its move can be undone. */
    var trashed: Note? by state(null)
        private set

    /** The screens. */
    val nav = Nav<NotesScreen>(NotesScreen.List)

    /**
     * The note open for writing, or the one last open while its screen slides out; `null`
     * before any was opened.
     */
    var draft: NoteDraft? by state(null)
        private set

    private var saveJob: Job? = null
    private var undoJob: Job? = null

    // The text of the draft as last written, to tell whether it changed since.
    private var savedText: String? = null

    init {
        pinned = settings[PINNED]?.split('\n')?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()
    }

    /** The pinned notes that match [query], the last changed first. */
    val pinnedNotes: List<Note> get() = matching().filter { it.name in pinned }

    /** The other notes that match [query], the last changed first. */
    val otherNotes: List<Note> get() = matching().filter { it.name !in pinned }

    private fun matching(): List<Note> {
        val q = query.trim().lowercase()
        val all = notes.sortedByDescending { it.modified }
        return if (q.isEmpty()) all else all.filter { q in it.text.lowercase() }
    }

    /**
     * Reads the notes, once the host is up (its coroutines run on the UI thread). Call it again
     * to read them anew, as after another window of the app changed them.
     */
    fun start() = load()

    private fun load() {
        launch {
            val read = store.load(Shelf.Notes)
            val bin = store.load(Shelf.Trash)
            // Notes longer in the trash than its days are gone for good.
            val limit = dates.now() - TRASH_DAYS * DAY
            val (old, kept) = bin.partition { it.modified < limit }
            for (note in old) store.delete(note.name, Shelf.Trash)
            notes = read
            trash = kept.sortedByDescending { it.modified }
            loaded = true
        }
    }

    // -----------------------------------------------------------------------------------------
    // Writing
    // -----------------------------------------------------------------------------------------

    /** Opens [note] for writing. */
    fun open(note: Note) {
        startDraft(note, new = false)
        nav.push(NotesScreen.Open(note.name))
    }

    /** Starts a new note, with [title] and [body] when another app shared them, and opens it. */
    fun create(title: String = "", body: String = "") {
        saveNow()
        val now = dates.now()
        var name = "$now.md"
        var n = 1
        while (notes.any { it.name == name }) name = "$now-${n++}.md"
        startDraft(Note(name, NoteText.join(title, body), now), new = true)
        nav.reset(listOf(NotesScreen.List, NotesScreen.Open(name)))
        // Something shared is kept at once, even if the app is left before a key is typed.
        if (title.isNotBlank() || body.isNotBlank()) save()
    }

    /** What another app shared ([subject] and [text] of `ACTION_SEND`), as a new note. */
    fun receive(subject: String?, text: String?) {
        val body = text.orEmpty().trim()
        val title = subject.orEmpty().trim().takeIf { it.isNotEmpty() && '\n' !in it && it.length <= 80 && it != body } ?: ""
        if (title.isEmpty() && body.isEmpty()) return
        create(title, body)
    }

    private fun startDraft(note: Note, new: Boolean) {
        saveNow()
        val (title, body) = NoteText.split(note.text)
        val draft = NoteDraft(note.name, title, body, focusBody = new, onChange = ::changed)
        this.draft?.release()
        this.draft = draft
        savedText = if (new) null else note.text
    }

    /** Closes the note that is open, saving it. */
    fun close() {
        if (nav.top is NotesScreen.Open) {
            saveNow()
            nav.pop()
        }
    }

    /** Back: closes the note or the trash; `false` at the list, where back leaves the app. */
    fun back(): Boolean {
        if (nav.top is NotesScreen.Open) saveNow()
        return nav.pop()
    }

    private fun changed() {
        saveJob?.cancel()
        saveJob = launch {
            delay(SAVE_DELAY_MILLIS)
            save()
        }
    }

    /** Writes what is typed now instead of a moment later: when the app goes to the background. */
    fun saveNow() {
        val pending = saveJob ?: return
        pending.cancel()
        save()
    }

    private fun save() {
        saveJob = null
        val draft = draft ?: return
        val text = draft.text()
        if (text == savedText) return
        val existed = notes.any { it.name == draft.name }
        if (text.isBlank()) {
            // A note emptied by hand is removed, a new one left empty never written: there is
            // nothing in it to keep.
            if (existed) {
                store.delete(draft.name, Shelf.Notes)
                notes = notes.filter { it.name != draft.name }
            }
            savedText = null
            return
        }
        val note = Note(draft.name, text, dates.now())
        store.write(note)
        notes = if (existed) notes.map { if (it.name == note.name) note else it } else notes + note
        savedText = text
    }

    /** Offers [note] to other apps as text. */
    fun share(note: Note) {
        val (title, body) = NoteText.split(note.text)
        platform.share(title, if (title.isEmpty()) body else "$title\n\n$body")
    }

    /** Offers the open note to other apps. */
    fun shareOpen() {
        val draft = draft ?: return
        saveNow()
        val body = NoteText.write(draft.blocks)
        platform.share(draft.title, if (draft.title.isEmpty()) body else "${draft.title}\n\n$body")
    }

    // -----------------------------------------------------------------------------------------
    // Pins and the trash
    // -----------------------------------------------------------------------------------------

    /** Whether the note [name] is pinned. */
    fun isPinned(name: String): Boolean = name in pinned

    /** Pins the note [name] at the top of the list, or takes it off when it is pinned. */
    fun togglePin(name: String) {
        pinned = if (name in pinned) pinned - name else pinned + name
        settings[PINNED] = pinned.joinToString("\n").ifEmpty { null }
    }

    /** Moves the note [name] to the trash; [undoTrash] brings it back for a few seconds. */
    fun moveToTrash(name: String) {
        saveNow()
        val note = notes.firstOrNull { it.name == name }
        if (nav.top == NotesScreen.Open(name)) nav.pop()
        if (note == null) {
            // A note that was never saved has nothing to keep.
            if (draft?.name == name) savedText = null
            return
        }
        val now = dates.now()
        store.move(name, Shelf.Notes, Shelf.Trash, now)
        notes = notes.filter { it.name != name }
        trash = listOf(note.copy(modified = now)) + trash.filter { it.name != name }
        if (name in pinned) togglePin(name).also { unpinnedByTrash = name }
        trashed = note
        undoJob?.cancel()
        undoJob = launch {
            delay(UNDO_MILLIS)
            trashed = null
            unpinnedByTrash = null
        }
    }

    // The pin the last move to the trash took off, put back by an undo.
    private var unpinnedByTrash: String? = null

    /** Takes the note just moved to the trash back out, as it was. */
    fun undoTrash() {
        val note = trashed ?: return
        undoJob?.cancel()
        trashed = null
        store.move(note.name, Shelf.Trash, Shelf.Notes, note.modified)
        trash = trash.filter { it.name != note.name }
        notes = notes + note
        if (unpinnedByTrash == note.name) togglePin(note.name)
        unpinnedByTrash = null
    }

    /** Opens the trash. */
    fun openTrash() {
        saveNow()
        nav.push(NotesScreen.Trash)
    }

    /** Takes [note] out of the trash, back to the notes as last changed now. */
    fun restore(note: Note) {
        val now = dates.now()
        store.move(note.name, Shelf.Trash, Shelf.Notes, now)
        trash = trash.filter { it.name != note.name }
        notes = notes.filter { it.name != note.name } + note.copy(modified = now)
    }

    /** Deletes [note] from the trash for good. */
    fun deleteForever(note: Note) {
        store.delete(note.name, Shelf.Trash)
        trash = trash.filter { it.name != note.name }
    }

    /** Deletes everything in the trash for good. */
    fun emptyTrash() {
        for (note in trash) store.delete(note.name, Shelf.Trash)
        trash = emptyList()
    }

    /** How many days ago [note] went to the trash, and how many it has left there. */
    fun daysLeft(note: Note): Int =
        (TRASH_DAYS - ((dates.now() - note.modified) / DAY).toInt()).coerceAtLeast(1)

    override fun release() {
        saveNow()
        draft?.release()
        nav.release()
        super.release()
    }

    companion object {
        /** How many days a note stays in the trash. */
        const val TRASH_DAYS = 30

        /** How long after the last key a note is saved. */
        const val SAVE_DELAY_MILLIS = 800L

        /** How long a move to the trash can be undone. */
        const val UNDO_MILLIS = 5_000L

        private const val DAY = 86_400_000L
        private const val PINNED = "pinned"
    }
}

/**
 * The note open for writing: its title and its [blocks], each block a field of its own in the
 * editor. Its own entity, so that typing renders the editor and not the list behind it.
 * [onChange] runs after every change.
 */
class NoteDraft(
    /** The note's file. */
    val name: String,
    title: String,
    body: String,
    focusBody: Boolean,
    private val onChange: () -> Unit,
) : Entity() {
    private var nextId = 0

    /** The title. */
    var title: String by state(title)
        private set

    /** The text and the checklist items, in order; never empty. */
    var blocks: List<NoteBlock> by state(NoteText.blocks(body) { nextId++ }.ifEmpty { listOf(NoteBlock(nextId++, "")) })
        private set

    /**
     * The block whose field takes the focus when it first shows: the body of a new note, an item
     * just added. Read by the editor; a field takes the focus only when it first appears.
     */
    var focusOnShow: Int? by state(if (focusBody) blocks.first().id else null)
        private set

    /** The block whose field has the focus, where [addItem] adds; not state, nothing shows it. */
    var focused: Int? = null

    /** The note as Markdown. */
    fun text(): String = NoteText.join(title, NoteText.write(blocks))

    /** Whether the note has checklist items. */
    val hasItems: Boolean get() = blocks.any { it.item }

    /** The title was edited. */
    fun editTitle(text: String) {
        val line = text.replace('\n', ' ')
        if (line == title) return
        title = line
        onChange()
    }

    /**
     * The block [id] was edited to [text]. An item that gets a line break splits there into two
     * items, and the second takes the focus, as Enter does in a checklist; Enter in an empty item
     * ends the list with a line of text instead.
     */
    fun edit(id: Int, text: String) {
        val index = blocks.indexOfFirst { it.id == id }
        if (index < 0) return
        val block = blocks[index]
        if (block.text == text) return
        val list = blocks.toMutableList()
        val br = text.indexOf('\n')
        if (!block.item || br < 0) {
            list[index] = block.copy(text = text)
        } else if (block.text.isEmpty() && text.isBlank()) {
            val line = NoteBlock(nextId++, "")
            list[index] = line
            focusOnShow = line.id
        } else {
            val next = NoteBlock(nextId++, text.substring(br + 1).replace('\n', ' '), item = true)
            list[index] = block.copy(text = text.substring(0, br))
            list.add(index + 1, next)
            focusOnShow = next.id
        }
        blocks = list
        onChange()
    }

    /** Ticks the item [id] off, or back on. */
    fun toggle(id: Int) {
        blocks = blocks.map { if (it.id == id) it.copy(checked = !it.checked) else it }
        onChange()
    }

    /** Removes the item [id]. */
    fun remove(id: Int) {
        val list = blocks.filter { it.id != id }
        blocks = list.ifEmpty { listOf(NoteBlock(nextId++, "")) }
        if (focused == id) focused = null
        onChange()
    }

    /**
     * Adds an empty checklist item after the block that has the focus, or at the end, and gives
     * it the focus. An empty line of text where it goes becomes the item.
     */
    fun addItem() {
        val list = blocks.toMutableList()
        val at = list.indexOfFirst { it.id == focused }.takeIf { it >= 0 } ?: list.lastIndex
        val item = NoteBlock(nextId++, "", item = true)
        val here = list[at]
        when {
            !here.item && here.text.isBlank() -> list[at] = item
            // A text that ends in an empty line takes the item in its place.
            !here.item && here.text.endsWith("\n") -> {
                list[at] = here.copy(text = here.text.dropLast(1))
                list.add(at + 1, item)
            }
            else -> list.add(at + 1, item)
        }
        blocks = list
        focusOnShow = item.id
        onChange()
    }

    /** Removes every ticked item. */
    fun removeChecked() {
        blocks = blocks.filter { !(it.item && it.checked) }.ifEmpty { listOf(NoteBlock(nextId++, "")) }
        onChange()
    }

    /** Unticks every item, to use the list again. */
    fun uncheckAll() {
        blocks = blocks.map { if (it.item) it.copy(checked = false) else it }
        onChange()
    }
}

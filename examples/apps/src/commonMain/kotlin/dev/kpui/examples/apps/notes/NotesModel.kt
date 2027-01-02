package dev.kpui.examples.apps.notes

import dev.kpui.Entity
import dev.kpui.SettingsStore
import dev.kpui.examples.apps.Dates
import dev.kpui.examples.apps.SavedFormat
import dev.kpui.examples.apps.counted
import dev.kpui.Nav
import dev.kpui.PickedFile
import dev.kpui.StateSaver
import dev.kpui.examples.apps.SaidException
import dev.kpui.examples.apps.SampleDates
import dev.kpui.examples.apps.notes.markdown.*
import dev.kpui.examples.apps.readingMillis
import dev.kpui.examples.apps.reasonOf
import dev.kpui.examples.platform.waitingDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** The screens of the notes app. */
sealed interface NotesScreen {
    /** The notes, the first screen. */
    data object List : NotesScreen

    /** The note in the file [name], open for writing. */
    data class Open(val name: String) : NotesScreen

    /** The notes in the trash. */
    data object Trash : NotesScreen

    /** The note in the file [name] as slides, one at a time, filling the screen. */
    data class Present(val name: String) : NotesScreen

    /** The account the notes sync with (kpui-backend), its devices, or the form to sign in. */
    data object Account : NotesScreen
}

/** What the notes app asks of the platform besides its files. */
interface NotesPlatform {
    /** Whether a note can be handed to other apps; where it cannot, nothing offers it. */
    val canShare: Boolean get() = false

    /** Offers [text] to other apps, with [subject] where they take one (an e-mail's), where that can be done ([canShare]). */
    fun share(subject: String, text: String) {}

    /** Opens [url], a link in a note, in the app that shows it: a web page or a mail address ([NotesModel.opens]). */
    fun openLink(url: String) {}

    /**
     * The picture `![...](source)` in a note: [source] is an address, or a path relative to the
     * notes' folder; `null` when the platform cannot show it, and the note shows its description.
     */
    fun image(source: String): dev.kpui.ImageRequest? = null

    /** Whether the user can be asked for a picture from the device's files or photos. */
    val picksPictures: Boolean get() = true

    /** A presentation starts ([on]) or ends: the platform may hide its bars and keep the screen on. */
    fun presenting(on: Boolean) {}

    /**
     * Asks the user for a folder to export the notes into (Android's Storage Access Framework,
     * a directory chooser on the desktop) and answers with it, or with `null` when the user
     * cancelled. Runs on the UI thread and suspends while the picker is up; `null` by default,
     * where a platform has no picker.
     */
    suspend fun pickExportFolder(): NotesFolder? = null
}

/** A folder the notes are exported into, as [NotesPlatform.pickExportFolder] picked it. */
interface NotesFolder {
    /**
     * Writes [text] into the file [name] of the folder, replacing a file of that name. Called
     * off the UI thread, one note after the other; an exception (an `IOException` when the
     * folder is full or gone) ends the export and is reported to the user.
     */
    fun write(name: String, text: String)

    /** Writes [bytes], a picture of a note, into the file [name], as the other [write] does. */
    fun write(name: String, bytes: ByteArray)
}

/**
 * How the last export went: [written] of [total] notes reached the folder, and [failed] says
 * why the rest did not, `null` when all of them did.
 */
data class ExportResult(val written: Int, val total: Int, val failed: String? = null)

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
    private val settings: SettingsStore = SettingsStore.inMemory(mapOf(PINNED to SampleNotes.pinned)),
    val dates: Dates = SampleDates(),
    private val platform: NotesPlatform = object : NotesPlatform {},
    /** Where an export writes the files; the tests pass `Dispatchers.Unconfined`, which writes at once. */
    private val io: CoroutineDispatcher = waitingDispatcher,
) : Entity() {
    // Before anything below reads them.
    init { SavedFormat.open(settings, SavedFormat.NOTES) }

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

    /** The colour of every note that has one, by its file's name. */
    var colors: Map<String, NoteColor> by state(emptyMap())
        private set

    /** What the search field holds. */
    var query: String by state("")

    /** The note just moved to the trash, while its move can be undone. */
    var trashed: Note? by state(null)
        private set

    /** The changes that are only here and not on the disk, while there are any. */
    var unsaved: Unsaved? by state(null)
        private set

    /** Whether the [unsaved] changes are being tried again, asked for by [saveAgain]. */
    var savingAgain: Boolean by state(false)
        private set

    /** The notes that are there and could not be read, while there are any: [notes] and [trash] lack them, or have them as they were read before. */
    var unread: Unread? by state(null)
        private set

    /** Whether the [unread] notes are being read again, asked for by [readAgain]. */
    var readingAgain: Boolean by state(false)
        private set

    private var watchJob: Job? = null
    private var loadJob: Job? = null

    /** Tries now to read what is [unread], as the app does by itself now and then. */
    fun readAgain() {
        if (readingAgain) return
        readingAgain = true
        load()
        launch {
            delay(TRYING_AGAIN_MILLIS)
            readingAgain = false
        }
    }

    /** Tries now to save what is [unsaved], as the app does by itself now and then. */
    fun saveAgain() {
        if (savingAgain) return
        savingAgain = true
        store.retry()
        launch {
            // Long enough to see that something was done, when it fails once more.
            delay(TRYING_AGAIN_MILLIS)
            savingAgain = false
        }
    }

    /** Does [task] once what was changed so far is on the disk ([NoteStore.whenSaved]). */
    fun whenSaved(task: () -> Unit) = store.whenSaved(task)

    private fun watchStore() {
        if (watchJob != null) return
        watchJob = launch {
            store.unsaved.collectLatest {
                unsaved = it
                // Space may have been made since.
                while (it != null) {
                    delay(RETRY_MILLIS)
                    store.retry()
                }
            }
        }
    }

    /** The screens. */
    val nav = Nav<NotesScreen>(NotesScreen.List)

    /**
     * Whether a note opens as formatted Markdown to read, rather than for writing. The editor's
     * button switches it, and the app remembers the choice; a new note always opens for writing.
     */
    var reading: Boolean by saved(READING, false, settings)
        private set

    /** The slides of the note being presented, and which one shows. */
    var slides: List<List<MdBlock>> by state(emptyList())
        private set

    /** The index of the slide that shows. */
    var slide: Int by state(0)
        private set

    /**
     * The note open for writing, or the one last open while its screen slides out; `null`
     * before any was opened.
     */
    var draft: NoteDraft? by state(null)
        private set

    private var saveJob: Job? = null
    private var undoJob: Job? = null

    /**
     * Called after every change the user makes to the notes, the trash or the pins: [NotesSync]
     * pushes them a moment later. Nothing by default, where the notes do not sync.
     */
    var onLocalChange: () -> Unit = {}

    /** Called each time the notes have been read ([start]), all of them: not while some are [unread]. */
    var onLoaded: () -> Unit = {}

    // The text of the draft as last written, to tell whether it changed since.
    private var savedText: String? = null

    init {
        pinned = settings.lines(PINNED).toSet()
        colors = readColors()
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
    fun start() {
        watchStore()
        load()
    }

    private fun load() {
        loadJob?.cancel()
        loadJob = launch {
            readNotes()
            // What was in the way may pass by itself, like too many open files.
            while (unread != null) {
                delay(RETRY_MILLIS)
                readNotes()
            }
        }
    }

    private suspend fun readNotes() {
        var found: Pair<List<Note>, Unread?>
        var bin: Pair<List<Note>, Unread?>
        do {
            val notesBefore = notes
            val trashBefore = trash
            found = readShelf(Shelf.Notes, notesBefore)
            bin = readShelf(Shelf.Trash, trashBefore)
            // What was changed here meanwhile, a new note say, may be missing in what was read.
            // Every change makes a new list.
        } while (notes !== notesBefore || trash !== trashBefore)
        // Notes longer in the trash than its days are gone for good.
        val limit = dates.now() - TRASH_DAYS * DAY
        val (old, kept) = bin.first.partition { it.modified < limit }
        for (note in old) {
            store.delete(note.name, Shelf.Trash)
            forgetColor(note.name)
        }
        notes = found.first
        trash = kept.sortedByDescending { it.modified }
        val wasUnread = unread != null
        unread = both(found.second, bin.second)
        loaded = true
        reopen?.let { name ->
            reopen = null
            reopenNote(name)
        }
        sweepPictures()
        val whole = unread == null
        // The sync that waited for the unread ones goes on.
        if (old.isNotEmpty() || wasUnread && whole) onLocalChange()
        if (whole) onLoaded()
    }

    // The notes on [shelf], and what could not be read of it. Of that, what is known from before stays.
    private suspend fun readShelf(shelf: Shelf, before: List<Note>): Pair<List<Note>, Unread?> = try {
        store.load(shelf) to null
    } catch (e: UnreadNotesException) {
        val read = e.read.mapTo(HashSet()) { it.name }
        e.read + before.filter { it.name !in read && (e.names.isEmpty() || it.name in e.names) } to Unread(e.names, reasonOf(e))
    }

    private fun both(notes: Unread?, trash: Unread?): Unread? {
        if (notes == null || trash == null) return notes ?: trash
        // Of a shelf that could not be listed there are no names, and so none of the two.
        val names = if (notes.names.isEmpty() || trash.names.isEmpty()) emptySet() else notes.names + trash.names
        return Unread(names, notes.reason)
    }

    // -----------------------------------------------------------------------------------------
    // Writing
    // -----------------------------------------------------------------------------------------

    /** Opens [note], to read or to write as [reading] says. */
    fun open(note: Note) {
        val screen = NotesScreen.Open(note.name)
        // Its card tapped again, beside it: what is being written goes on.
        if (nav.top == screen) return
        startDraft(note, new = false, read = reading)
        showFromList(screen)
    }

    // On a tablet the list stays beside what is open, whose place [screen] takes then.
    private fun showFromList(screen: NotesScreen) {
        if (nav.canPop) nav.reset(listOf(NotesScreen.List, screen)) else nav.push(screen)
    }

    /** Starts a new note, with [title] and [body] when another app shared them, and opens it. */
    fun create(title: String = "", body: String = "") {
        saveNow()
        val now = dates.now()
        var name = "$now.md"
        var n = 1
        while (notes.any { it.name == name }) name = "$now-${n++}.md"
        startDraft(Note(name, NoteText.join(title, body), now), new = true, read = false)
        nav.reset(listOf(NotesScreen.List, NotesScreen.Open(name)))
        // Something shared is kept at once, even if the app is left before a key is typed.
        if (title.isNotBlank() || body.isNotBlank()) save()
    }

    /**
     * What another app shared ([subject] and [text] of `ACTION_SEND`, and the [pictures] with
     * it), as a new note.
     */
    fun receive(subject: String?, text: String?, pictures: List<PickedFile> = emptyList()) {
        val body = text.orEmpty().trim()
        val title = subject.orEmpty().trim().takeIf { it.isNotEmpty() && '\n' !in it && it.length <= 80 && it != body } ?: ""
        if (pictures.isEmpty()) {
            if (title.isNotEmpty() || body.isNotEmpty()) create(title, body)
            return
        }
        addingPictures {
            // The share may be what started the app: the note that was open before opens again once
            // the notes are read, and would lie over the new one.
            while (!loaded) delay(20)
            val sources = ArrayList<String>()
            try {
                for (file in pictures) sources += keep(file)
            } finally {
                // What came before one that failed is a note all the same. The empty line at the
                // end is the one to write on, below the pictures.
                val shown = sources.joinToString("") { "![]($it)\n" }
                val all = if (body.isEmpty() || shown.isEmpty()) body + shown else "$body\n\n$shown"
                if (title.isNotEmpty() || all.isNotEmpty()) create(title, all)
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Pictures
    // -----------------------------------------------------------------------------------------

    /** How many times pictures are being read and kept right now: a large one takes a moment. */
    var adding: Int by state(0)
        private set

    /** Why a picture was not added, while the message about it shows. */
    var pictureProblem: String? by state(null)
        private set

    private var problemJob: Job? = null

    /**
     * Adds [files], pictures that were pasted or picked, to the open note at [place], or after
     * the text that has the focus. They are read and kept off the UI thread; writing goes on
     * meanwhile, and when another note is open by then they go to the end of the one they were
     * meant for.
     */
    fun addPictures(files: List<PickedFile>, place: PicturePlace? = null) {
        val draft = draft ?: return
        if (files.isEmpty()) return
        var at = place ?: draft.endOfFocused()
        addingPictures {
            for (file in files) {
                val source = keep(file)
                at = insertPicture(draft.name, source, at)
            }
        }
    }

    // Puts the picture into the note [name], and answers where the next one goes.
    private fun insertPicture(name: String, source: String, at: PicturePlace): PicturePlace {
        val open = draft
        if (open?.name == name && trash.none { it.name == name }) return open.insertPicture(source, at)
        val note = notes.firstOrNull { it.name == name } ?: return at
        val changed = note.copy(text = note.text.trimEnd('\n') + "\n\n![]($source)\n", modified = dates.now())
        store.write(changed)
        notes = notes.map { if (it.name == name) changed else it }
        onLocalChange()
        return at
    }

    private suspend fun keep(file: PickedFile): String {
        val extension = pictureExtension(file)
            ?: throw SaidException("${file.name.ifEmpty { "It" }} is no picture that notes can show. PNG, JPEG, WebP, GIF, BMP and HEIC pictures work")
        if ((file.size ?: 0) > MAX_PICTURE_BYTES) throw SaidException(TOO_LARGE)
        val bytes = file.read()
        if (bytes.size > MAX_PICTURE_BYTES) throw SaidException(TOO_LARGE)
        if (bytes.isEmpty()) throw SaidException("The picture is empty")
        return store.addPicture(bytes, extension, dates.now())
    }

    private fun addingPictures(work: suspend () -> Unit) {
        adding++
        launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val words = reasonOf(e)
                pictureProblem = words
                problemJob?.cancel()
                problemJob = launch {
                    delay(readingMillis(words, EXPORT_MESSAGE_MILLIS))
                    pictureProblem = null
                }
            } finally {
                adding--
            }
        }
    }

    /** Whether a picture can be picked from the device's files. */
    val picksPictures: Boolean get() = platform.picksPictures

    // A picture nobody names goes a day after it came, so that one just taken out of a note, or
    // added to one not written yet, is never the one that goes.
    private fun sweepPictures() {
        if (adding == 0 && draft?.removed == null) store.sweepPictures(dates.now() - DAY)
    }

    private fun startDraft(note: Note, new: Boolean, read: Boolean) {
        saveNow()
        val (title, body) = NoteText.split(note.text)
        val draft = NoteDraft(note.name, title, body, focusBody = new, onChange = ::changed)
        draft.reading = read
        this.draft?.release()
        this.draft = draft
        savedText = if (new) null else note.text
    }

    // The note that was open before Android dropped the activity, opened again once the notes
    // are read.
    private var reopen: String? = null

    /**
     * Keeps the screens across Android dropping the activity (`KpuiView.keepState`): the note
     * that was open opens again once the notes are read, as it was last saved. A presentation
     * does not come back; its note does.
     */
    fun stateSaver(): StateSaver = nav.saver(
        encode = { screen ->
            when (screen) {
                NotesScreen.List -> "list"
                is NotesScreen.Open -> "open:${screen.name}"
                NotesScreen.Trash -> "trash"
                NotesScreen.Account -> "account"
                is NotesScreen.Present -> null
            }
        },
        decode = { text ->
            when {
                text == "list" -> NotesScreen.List
                text.startsWith("open:") -> NotesScreen.Open(text.substringAfter(':'))
                text == "trash" -> NotesScreen.Trash
                text == "account" -> NotesScreen.Account
                else -> null
            }
        },
        restore = { screens ->
            val open = screens.last() as? NotesScreen.Open
            if (open == null) {
                nav.reset(screens)
            } else {
                nav.reset(screens.dropLast(1).ifEmpty { listOf(NotesScreen.List) })
                if (loaded) reopenNote(open.name) else reopen = open.name
            }
        },
    )

    // Opens the note [name] over the screens there are, if it still exists: the editor needs
    // its text, so the screen comes with it.
    private fun reopenNote(name: String) {
        val note = notes.firstOrNull { it.name == name } ?: return
        startDraft(note, new = false, read = reading)
        nav.push(NotesScreen.Open(note.name))
    }

    /** Closes the note that is open, saving it. */
    fun close() {
        if (nav.top is NotesScreen.Open) {
            saveNow()
            nav.pop()
        }
    }

    /** Back: ends the presentation, closes the note or the trash; `false` at the list, where back leaves the app. */
    fun back(): Boolean {
        if (nav.top is NotesScreen.Open) saveNow()
        if (nav.top is NotesScreen.Present) platform.presenting(false)
        return nav.pop()
    }

    // -----------------------------------------------------------------------------------------
    // Reading and presenting
    // -----------------------------------------------------------------------------------------

    /** Shows the open note formatted ([on]) or for writing, and remembers it for the next. */
    fun readMode(on: Boolean) {
        val draft = draft ?: return
        if (on) saveNow()
        draft.reading = on
        reading = on
    }

    /**
     * Opens [url], a link in a note, when it is a web page or a mail address ([opens]). A note
     * can come from somebody else (a shared account, a file that was imported), and its link
     * says one thing and leads to another: so it never leads to a file, to another app's own
     * address or to anything else the platform would run with this app's rights.
     */
    fun openLink(url: String) {
        if (opens(url)) platform.openLink(url)
    }

    /** The picture [source] of a note, when the platform can show it. */
    fun image(source: String): dev.kpui.ImageRequest? = platform.image(source) ?: store.picture(source)

    /** Presents the open note as slides, from the first. */
    fun present() {
        val draft = draft ?: return
        saveNow()
        slides = Slides.of(draft.title, NoteText.write(draft.blocks))
        slide = 0
        platform.presenting(true)
        nav.push(NotesScreen.Present(draft.name))
    }

    /** Shows the slide [by] steps on (back when negative); `false` past the first or the last. */
    fun turn(by: Int): Boolean {
        val next = slide + by
        if (next !in slides.indices) return false
        slide = next
        return true
    }

    /** Ends the presentation, back at the note. */
    fun endPresentation() {
        if (nav.top is NotesScreen.Present) back()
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
        if (unsaved != null) store.retry()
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
                onLocalChange()
            }
            savedText = null
            return
        }
        val note = Note(draft.name, text, dates.now())
        store.write(note)
        notes = if (existed) notes.map { if (it.name == note.name) note else it } else notes + note
        savedText = text
        onLocalChange()
    }

    /** Whether a note can be offered to other apps ([shareOpen]). */
    val canShare: Boolean get() = platform.canShare

    /** Offers [note] to other apps as text. */
    fun share(note: Note) {
        val (title, body) = NoteText.split(note.text)
        shareText(title, body)
    }

    /** Offers the open note to other apps. */
    fun shareOpen() {
        val draft = draft ?: return
        saveNow()
        shareText(draft.title, NoteText.write(draft.blocks))
    }

    // Only text is shared: where a picture stands it says so, not the name of a file nobody else has.
    private fun shareText(title: String, body: String) {
        val text = NoteText.replacePictures(body) { "[${it.description}]" }
        platform.share(title, if (title.isEmpty()) text else "$title\n\n$text")
    }

    // -----------------------------------------------------------------------------------------
    // Export
    // -----------------------------------------------------------------------------------------

    /** Whether an export is under way, from the picker until the last file is written. */
    var exporting: Boolean by state(false)
        private set

    /** How the last export went, while the message about it shows. */
    var exported: ExportResult? by state(null)
        private set

    private var exportMessageJob: Job? = null

    /**
     * Exports the notes: the platform asks for a folder, and every note goes into it as a
     * Markdown file named after its title ([ExportNames]), replacing what an earlier export
     * wrote there; with [only], the note of that name alone, under the name it gets among all
     * of them. Its pictures lie beside it, and the exported note names them there. The trash is not part of it. Without notes no folder is asked for; while an
     * export runs, another one does not start. The files are written off the UI thread, and a
     * failure, of the picker or of a write, ends the export with a message instead of the app.
     */
    fun export(only: String? = null) {
        if (exporting) return
        saveNow()
        if (notes.isEmpty() || (only != null && notes.none { it.name == only })) {
            showExported(ExportResult(0, 0))
            return
        }
        exporting = true
        launch {
            var written = 0
            var total = if (only != null) 1 else notes.size
            try {
                val folder = platform.pickExportFolder() ?: return@launch
                // What was typed while the picker was up is part of it; the files are written
                // from the notes in memory, so the store's own writes need not be waited for.
                saveNow()
                val all = notes
                val names = ExportNames.of(all)
                val chosen = if (only != null) all.filter { it.name == only } else all
                total = chosen.size
                withContext(io) {
                    for (note in chosen) {
                        ensureActive()
                        // Those that are here: a note synced from another device can name others.
                        val beside = HashMap<String, String>()
                        for (source in NoteText.pictures(note.text)) {
                            val bytes = store.readPicture(source) ?: continue
                            beside[source] = source.substringAfterLast('/')
                            folder.write(beside.getValue(source), bytes)
                        }
                        val text = NoteText.replacePictures(note.text) { "![${it.alt}](${beside[it.source] ?: it.source})" }
                        folder.write(names.getValue(note.name), text)
                        written++
                    }
                }
                showExported(ExportResult(written, total))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showExported(ExportResult(written, total, reasonOf(e)))
            } finally {
                exporting = false
            }
        }
    }

    private fun showExported(result: ExportResult) {
        exported = result
        exportMessageJob?.cancel()
        exportMessageJob = launch {
            delay(readingMillis(result.failed.orEmpty(), EXPORT_MESSAGE_MILLIS))
            exported = null
        }
    }

    // -----------------------------------------------------------------------------------------
    // Pins and the trash
    // -----------------------------------------------------------------------------------------

    /** Whether the note [name] is pinned. */
    fun isPinned(name: String): Boolean = name in pinned

    /** Pins the note [name] at the top of the list, or takes it off when it is pinned. */
    fun togglePin(name: String) {
        pinned = if (name in pinned) pinned - name else pinned + name
        settings.setLines(PINNED, pinned)
        onLocalChange()
    }

    /** The colour the note [name]'s card and page show. */
    fun colorOf(name: String): NoteColor = colors[name] ?: NoteColor.None

    /** Gives the note [name] the [color]; [NoteColor.None] takes it off. */
    fun setColor(name: String, color: NoteColor) {
        if (colorOf(name) == color) return
        colors = if (color == NoteColor.None) colors - name else colors + (name to color)
        settings.setLines(COLORS, colors.map { "${it.key}\t${it.value.name}" })
    }

    // One line per note, its file's name and its colour's; a line that is not one is skipped.
    private fun readColors(): Map<String, NoteColor> = settings.lines(COLORS).mapNotNull { line ->
        val name = line.substringBefore('\t', "")
        val color = NoteColor.entries.firstOrNull { it.name == line.substringAfter('\t', "") }
        if (name.isEmpty() || color == null || color == NoteColor.None) null else name to color
    }.toMap()

    // The colour of a note that is gone for good is gone with it; one in the trash keeps it.
    private fun forgetColor(name: String) = setColor(name, NoteColor.None)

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
        onLocalChange()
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
        onLocalChange()
    }

    /** Opens the account the notes sync with. */
    fun openAccount() {
        saveNow()
        showFromList(NotesScreen.Account)
    }

    /** Opens the trash. */
    fun openTrash() {
        saveNow()
        showFromList(NotesScreen.Trash)
    }

    /** Takes [note] out of the trash, back to the notes as last changed now. */
    fun restore(note: Note) {
        val now = dates.now()
        store.move(note.name, Shelf.Trash, Shelf.Notes, now)
        trash = trash.filter { it.name != note.name }
        notes = notes.filter { it.name != note.name } + note.copy(modified = now)
        onLocalChange()
    }

    /** Deletes [note] from the trash for good. */
    fun deleteForever(note: Note) {
        store.delete(note.name, Shelf.Trash)
        trash = trash.filter { it.name != note.name }
        forgetColor(note.name)
        sweepPictures()
        onLocalChange()
    }

    /** Deletes everything in the trash for good. */
    fun emptyTrash() {
        for (note in trash) {
            store.delete(note.name, Shelf.Trash)
            forgetColor(note.name)
        }
        trash = emptyList()
        sweepPictures()
        onLocalChange()
    }

    /** How many days ago [note] went to the trash, and how many it has left there. */
    fun daysLeft(note: Note): Int =
        (TRASH_DAYS - ((dates.now() - note.modified) / DAY).toInt()).coerceAtLeast(1)

    // -----------------------------------------------------------------------------------------
    // Sync (NotesSync)
    // -----------------------------------------------------------------------------------------

    /** Every note and every note in the trash, with what was typed so far saved first; for [NotesSync]. */
    fun allNotes(): Pair<List<Note>, List<Note>> {
        saveNow()
        return notes to trash
    }

    /**
     * Keeps a note another device wrote: [text] in the file [name], or in a new file when [name]
     * is `null` (named after [modified], or the name of one of [sameAs] that holds the same
     * text: a note this device had before it first synced). It goes to the trash when [trashedAt]
     * is set. Answers the file's name. A note open here shows the new text, unless something
     * typed is still waiting to be saved, which is then saved over it and syncs as a change.
     */
    fun putFromSync(name: String?, text: String, pin: Boolean, modified: Long, trashedAt: Long?, sameAs: Set<String> = emptySet()): String {
        val file = name
            ?: sameAs.firstOrNull { n -> (notes + trash).any { it.name == n && it.text == text } }
            ?: freeName(modified)
        val note = Note(file, text, trashedAt ?: modified)
        val inNotes = notes.any { it.name == file }
        val inTrash = trash.any { it.name == file }
        if (trashedAt == null) {
            if (inTrash) { store.delete(file, Shelf.Trash); trash = trash.filter { it.name != file } }
            store.write(note, Shelf.Notes)
            notes = if (inNotes) notes.map { if (it.name == file) note else it } else notes + note
        } else {
            if (inNotes) { store.delete(file, Shelf.Notes); notes = notes.filter { it.name != file } }
            store.write(note, Shelf.Trash)
            trash = (listOf(note) + trash.filter { it.name != file }).sortedByDescending { it.modified }
            if (nav.top == NotesScreen.Open(file)) nav.pop()
        }
        if (pin != (file in pinned)) {
            pinned = if (pin) pinned + file else pinned - file
            settings.setLines(PINNED, pinned)
        }
        val open = draft
        if (open != null && open.name == file && saveJob == null && savedText != text && trashedAt == null) {
            // The open note shows what came: a new draft over the same screen.
            val reading = open.reading
            startDraft(note, new = false, read = reading)
        }
        return file
    }

    /** Removes the note [name] that was deleted for good on another device. */
    fun deleteFromSync(name: String) {
        if (nav.top == NotesScreen.Open(name)) {
            saveJob?.cancel(); saveJob = null
            savedText = null
            nav.pop()
        }
        if (notes.any { it.name == name }) { store.delete(name, Shelf.Notes); notes = notes.filter { it.name != name } }
        if (trash.any { it.name == name }) { store.delete(name, Shelf.Trash); trash = trash.filter { it.name != name } }
        if (name in pinned) { pinned = pinned - name; settings.setLines(PINNED, pinned) }
        forgetColor(name)
    }

    // A file name no note has yet, from the time the note was made.
    private fun freeName(millis: Long): String {
        var name = "$millis.md"
        var n = 1
        while ((notes + trash).any { it.name == name }) name = "$millis-${n++}.md"
        return name
    }

    override fun release() {
        saveNow()
        draft?.release()
        nav.release()
        super.release()
    }

    companion object {
        /**
         * Whether [url] is a link the notes open: `http://`, `https://` or `mailto:`, in small
         * or capital letters, and without a space or an invisible character in it.
         */
        fun opens(url: String): Boolean {
            if (url.any { it.isWhitespace() || it.isISOControl() }) return false
            val scheme = url.substringBefore(':', "").lowercase()
            return when (scheme) {
                "http", "https" -> url.startsWith("//", scheme.length + 1) && url.length > scheme.length + 3
                "mailto" -> url.length > "mailto:".length
                else -> false
            }
        }

        /** How many days a note stays in the trash. */
        const val TRASH_DAYS = 30

        /** How long after the last key a note is saved. */
        const val SAVE_DELAY_MILLIS = 800L

        /** How long after a failed save, or a failed reading of the notes, the next try comes by itself. */
        const val RETRY_MILLIS = 20_000L

        private const val TRYING_AGAIN_MILLIS = 600L

        /** How long a move to the trash can be undone. */
        const val UNDO_MILLIS = 5_000L

        /** How long the message about a finished export shows. */
        const val EXPORT_MESSAGE_MILLIS = 4_000L

        /** The largest picture a note takes; a phone's largest photos have about half of it. */
        const val MAX_PICTURE_BYTES = 50_000_000L

        private const val TOO_LARGE = "It is larger than 50 MB. Make it smaller first, or take a screenshot of it"

        /** The ending of the file [file] is kept in, by its type or its name; `null` when it is no picture a note shows. */
        internal fun pictureExtension(file: PickedFile): String? = when (file.type?.lowercase()) {
            "image/png" -> "png"
            "image/jpeg", "image/jpg" -> "jpg"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            "image/bmp", "image/x-ms-bmp" -> "bmp"
            "image/heic" -> "heic"
            "image/heif" -> "heif"
            // Where the platform cannot tell the type, the name does.
            null, "image/*", "application/octet-stream" -> file.name.substringAfterLast('.', "").lowercase()
                .let { if (it == "jpeg") "jpg" else it }.takeIf { it in setOf("png", "jpg", "webp", "gif", "bmp", "heic", "heif") }
            else -> null
        }

        private const val DAY = 86_400_000L
        private const val PINNED = "pinned"
        private const val COLORS = "colors"
        private const val READING = "reading"

        /** The keys with a line for each note, which two devices' settings can be joined by. */
        internal val LINES = setOf(PINNED, COLORS)
    }
}

/**
 * Where in a note a picture goes: into the text block [block] that read [text], in place of what
 * was selected from [start] to [end], or at the caret when both are the same.
 */
data class PicturePlace(val block: Int, val text: String, val start: Int, val end: Int)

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

    /**
     * The cell being typed in, as it was typed: the table is written back and read again on
     * every key, which trims its cells, so a field that showed the table's value would lose the
     * space just typed after a word. Shown in place of the table's cell while it has the focus.
     */
    private var typedCell: TypedCell? by state(null)

    /** What [cellText] shows for the cell at [row] and [column] of the table block [id]. */
    fun cellText(id: Int, row: Int, column: Int, inTable: String): String =
        typedCell?.takeIf { it.id == id && it.row == row && it.column == column }?.text ?: inTable

    /** The cell lost the focus: from now on it shows what the table holds. */
    fun leaveCell(id: Int, row: Int, column: Int) {
        val typed = typedCell ?: return
        if (typed.id == id && typed.row == row && typed.column == column) typedCell = null
    }

    /** Whether the note shows formatted, to read, rather than in fields to write in. */
    var reading: Boolean by state(false)

    /** The text below the title, as Markdown. */
    fun body(): String = NoteText.write(blocks)

    /** Ticks the checklist item on [line] of [body], or back on: a tap in the reading view. */
    fun toggleLine(line: Int) {
        val body = body()
        val next = Markdown.toggleItem(body, line)
        if (next == body) return
        blocks = NoteText.blocks(next) { nextId++ }.ifEmpty { listOf(NoteBlock(nextId++, "")) }
        onChange()
    }

    /**
     * Adds [snippet], a piece of Markdown (a table, a code block, ...), on lines of its own after
     * the text that has the focus, or at the end of the note. A field's caret cannot be read
     * (FEEDBACK.md, apps 51), so it goes after the field's text, not where the caret is. A block
     * that is one unit of its own (a checklist item, a table) takes the snippet as a block after
     * it: appending to the table's text would break the table that the grid is showing, and a
     * table snippet is spliced in as one, so the grid is there at once.
     */
    fun insert(snippet: String) {
        val list = blocks.toMutableList()
        val at = list.indexOfFirst { it.id == focused }.takeIf { it >= 0 } ?: list.lastIndex
        val here = list[at]
        if (here.item || Markdown.tableOf(here.text) != null || NoteText.pictureOf(here.text) != null) {
            val block = NoteBlock(nextId++, snippet)
            list.add(at + 1, block)
            focusOnShow = block.id
        } else {
            val text = here.text.trimEnd('\n')
            val combined = if (text.isBlank()) snippet else "$text\n\n$snippet"
            // Read back as the note would be on its next open: only a table comes out as a block
            // of its own; the rest stays one field of text, where the caret is.
            val split = NoteText.blocks(combined) { nextId++ }
            if (split.size > 1 && split.last().text == snippet) {
                list.removeAt(at)
                list.addAll(at, split)
                focusOnShow = split.last().id
            } else {
                list[at] = here.copy(text = combined)
            }
        }
        blocks = list
        onChange()
    }

    /** After what is written in the block that has the focus, or at the end of the note. */
    fun endOfFocused(): PicturePlace {
        val block = blocks.firstOrNull { it.id == focused } ?: blocks.last()
        return PicturePlace(block.id, block.text, block.text.length, block.text.length)
    }

    /**
     * Puts the picture [source] at [place], on a line of its own, and answers the place after it,
     * for the next. The text it is put into goes on below it, in a field that takes the focus. A
     * checklist item, a table and a picture stay whole, and it goes after them. What was typed
     * while the picture was read stays too: the caret's place is looked for in the text as it is
     * now, and without it the picture goes to the text's end.
     */
    fun insertPicture(source: String, place: PicturePlace): PicturePlace {
        val list = blocks.toMutableList()
        val at = list.indexOfFirst { it.id == place.block }.takeIf { it >= 0 } ?: list.lastIndex
        val here = list[at]
        val picture = NoteBlock(nextId++, "![]($source)")
        val below: NoteBlock
        if (here.item || Markdown.tableOf(here.text) != null || NoteText.pictureOf(here.text) != null) {
            below = NoteBlock(nextId++, "")
            list.add(at + 1, picture)
            list.add(at + 2, below)
        } else {
            val before = place.text.substring(0, place.start)
            val (start, end) = when {
                here.text == place.text -> place.start to place.end
                here.id == place.block && here.text.startsWith(before) -> place.start to place.start
                else -> here.text.length to here.text.length
            }
            val above = here.text.substring(0, start)
            below = NoteBlock(nextId++, here.text.substring(end).removePrefix("\n"))
            list[at] = here.copy(text = above.removeSuffix("\n"))
            list.add(at + 1, picture)
            list.add(at + 2, below)
            // An empty line above stays only at the note's start, where one writes above the picture.
            if (above.isEmpty() && at > 0) list.removeAt(at)
        }
        blocks = list
        focusOnShow = below.id
        onChange()
        return PicturePlace(below.id, below.text, 0, 0)
    }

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
            val next = NoteBlock(nextId++, text.substring(br + 1).replace('\n', ' '), item = true, bullet = block.bullet)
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

    /** Removes the item or the picture [id]; with something written in it, [undoRemoval] brings it back. */
    fun remove(id: Int) {
        val gone = blocks.firstOrNull { it.id == id } ?: return
        val before = blocks
        blocks = before.filter { it.id != id }.ifEmpty { listOf(NoteBlock(nextId++, "")) }
        if (focused == id) focused = null
        if (gone.text.isNotBlank()) offerUndo(if (!gone.item && NoteText.pictureOf(gone.text) != null) "Picture removed" else "Item removed", before)
        onChange()
    }

    // What was removed last, with the blocks before and after it.
    private class Removal(val text: String, val before: List<NoteBlock>, val after: List<NoteBlock>)

    private var removal: Removal? by state(null)
    private var removalJob: Job? = null

    /**
     * What was just removed, in words ("Item removed"), while [undoRemoval] can bring it back:
     * for a few seconds, and until the note is written on.
     */
    val removed: String? get() = removal?.takeIf { it.after === blocks }?.text

    private fun offerUndo(text: String, before: List<NoteBlock>) {
        removal = Removal(text, before, blocks)
        removalJob?.cancel()
        removalJob = launch {
            delay(NotesModel.UNDO_MILLIS)
            removal = null
        }
    }

    /** Brings back what [removed] names. */
    fun undoRemoval() {
        val last = removal?.takeIf { it.after === blocks } ?: return
        removalJob?.cancel()
        removal = null
        typedCell = null
        blocks = last.before
        onChange()
    }

    // -----------------------------------------------------------------------------------------
    // Tables
    // -----------------------------------------------------------------------------------------

    /** The table of the block [id], or `null` when that block is not exactly a table any more. */
    private fun tableOf(id: Int): MdBlock.Table? =
        blocks.firstOrNull { it.id == id }?.let { Markdown.tableOf(it.text) }

    /** Writes [rows] under [header] back into the table block [id], keeping its columns' alignment. */
    private fun writeTable(id: Int, header: List<String>, align: List<MdAlign>, rows: List<List<String>>) {
        edit(id, Markdown.writeTable(header, align, rows))
    }

    /**
     * The cell at [row] and [column] of the table block [id] (the header is row 0) was written as
     * [text]; a line break in a cell becomes a space, so the table stays a table. Nothing happens
     * when the block is no longer a table, which the field of text beside it shows.
     */
    fun editCell(id: Int, row: Int, column: Int, text: String) {
        val table = tableOf(id) ?: return
        val header = table.header.toMutableList()
        val rows = table.rows.map { it.toMutableList() }
        val value = text.replace('\n', ' ')
        val target = if (row == 0) null else rows.getOrNull(row - 1)
        when {
            row == 0 && column < header.size -> header[column] = value
            target != null && column < target.size -> rows[row - 1][column] = value
            else -> return
        }
        typedCell = TypedCell(id, row, column, value)
        writeTable(id, header, table.align, rows)
    }

    /** Adds a row of empty cells at the end of the table block [id]. */
    fun addTableRow(id: Int) {
        val table = tableOf(id) ?: return
        writeTable(id, table.header, table.align, table.rows + listOf(List(table.header.size) { "" }))
    }

    /** Adds a column of empty cells at the right end of the table block [id]. */
    fun addTableColumn(id: Int) {
        val table = tableOf(id) ?: return
        writeTable(id, table.header + "", table.align + MdAlign.Start, table.rows.map { it + "" })
    }

    /**
     * Takes the last row of cells out of the table block [id], while a row is left to take;
     * with something written in it, [undoRemoval] brings it back.
     */
    fun removeTableRow(id: Int) {
        val table = tableOf(id) ?: return
        if (table.rows.isEmpty()) return
        val before = blocks
        writeTable(id, table.header, table.align, table.rows.dropLast(1))
        if (table.rows.last().any { it.isNotBlank() }) offerUndo("Row removed", before)
    }

    /**
     * Takes the last column out of the table block [id], while one column is left to show; with
     * something written in it, [undoRemoval] brings it back.
     */
    fun removeTableColumn(id: Int) {
        val table = tableOf(id) ?: return
        if (table.header.size <= 1) return
        val before = blocks
        writeTable(id, table.header.dropLast(1), table.align.dropLast(1), table.rows.map { it.dropLast(1) })
        if (table.header.last().isNotBlank() || table.rows.any { it.lastOrNull().orEmpty().isNotBlank() }) offerUndo("Column removed", before)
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

    /** Removes every ticked item; [undoRemoval] brings them back. */
    fun removeChecked() {
        val before = blocks
        val gone = before.count { it.item && it.checked }
        if (gone == 0) return
        blocks = before.filter { !(it.item && it.checked) }.ifEmpty { listOf(NoteBlock(nextId++, "")) }
        offerUndo("${counted(gone, "item")} removed", before)
        onChange()
    }

    /** Unticks every item, to use the list again. */
    fun uncheckAll() {
        blocks = blocks.map { if (it.item) it.copy(checked = false) else it }
        onChange()
    }
}

/** A cell of a table block and the text typed into it, see [NoteDraft.cellText]. */
private data class TypedCell(val id: Int, val row: Int, val column: Int, val text: String)

package dev.kpui.examples.apps.files

import dev.kpui.Entity
import dev.kpui.ImageRequest
import dev.kpui.SettingsStore
import dev.kpui.examples.apps.Dates
import dev.kpui.Nav
import dev.kpui.StateSaver
import dev.kpui.examples.apps.OpenPlace
import dev.kpui.examples.apps.SampleDates
import dev.kpui.examples.apps.readingMillis
import dev.kpui.examples.apps.reasonOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/** The screens of the files app. */
sealed interface FilesScreen {
    /** The start: storage, categories, recent files. */
    data object Home : FilesScreen

    /** The folder [path] of the storage. */
    data class Folder(val path: String) : FilesScreen

    /** Every file of one [kind], from the whole storage. */
    data class Category(val kind: FileKind) : FilesScreen

    /** The files changed last. */
    data object Recent : FilesScreen

    /** The files deleted in the last [FilesModel.TRASH_DAYS] days. */
    data object Trash : FilesScreen
}

/** How a list is ordered. */
enum class FileSort(val label: String) { Name("Name"), Date("Date"), Size("Size"), Type("Type") }

/** What the files app asks of the platform besides the storage. */
interface FilesPlatform {
    /** Whether the app may read and write all files; on the desktop it may. */
    fun hasAccess(): Boolean = true

    /** Asks the user for access to all files (Android's settings page); [FilesModel.checkAccess] looks again after. */
    fun askAccess() {}

    /** Opens [item] in the app that shows its kind; `false` when there is none. */
    fun open(item: FileItem): Boolean = false

    /** Whether files can be handed to other apps; where they cannot, nothing offers it. */
    val canShare: Boolean get() = false

    /** Offers [items] to other apps, where that can be done ([canShare]). */
    fun share(items: List<FileItem>) {}

    /** Where else there are files to show, listed under the storage; what it reads must be `state`. */
    val places: List<OpenPlace> get() = emptyList()
}

/**
 * The files app of APPS-ROADMAP.md (W4): the storage's folders, the categories and recent files
 * from all of it, a selection to copy, move, rename, share and delete, and a trash. It reads
 * nothing before [start].
 */
class FilesModel(
    private val source: FileSource,
    private val settings: SettingsStore = SettingsStore.inMemory(),
    val dates: Dates = SampleDates(),
    private val platform: FilesPlatform = object : FilesPlatform {},
) : Entity() {
    /** The picture that stands for [item] in its row and its card, or `null` for the kind's icon. */
    fun preview(item: FileItem): ImageRequest? = if (item.folder) null else source.preview(item)

    /** The screens. */
    val nav = Nav<FilesScreen>(FilesScreen.Home)

    /** Whether the app may see the files; `null` before the first look. */
    var access: Boolean? by state(null)
        private set

    /** What the storage holds, for the categories, recent files and the search; `null` while it is read. */
    var index: List<FileItem>? by state(null)
        private set

    /** How much room there is; `null` while it is read. */
    var space: Space? by state(null)
        private set

    /** Whether the system says how much room there is; the start counts the files where it does not. */
    var knowsSpace: Boolean by state(true)
        private set

    /** The folders read so far, by path; a folder not in it is being read. */
    var listings: Map<String, List<FileItem>> by state(emptyMap())
        private set

    /** Why folders could not be read, by their paths; in [listings] such a folder is empty. */
    var unreadable: Map<String, String> by state(emptyMap())
        private set

    /** The order of the lists, kept between runs. */
    var sort: FileSort by state(FileSort.Name)
        private set

    /** Whether the order is reversed (the newest, the largest, Z first). */
    var descending: Boolean by state(false)
        private set

    /** Whether files and folders whose name starts with a dot show; the settings app (W9) switches it too. */
    var showHidden: Boolean by saved("hidden", false, settings)
        private set

    /** Whether the lists show files as a grid of pictures instead of rows, kept between runs. */
    var grid: Boolean by state(false)
        private set

    /** The file or folder whose details are open, or `null`. */
    var details: FileItem? by state(null)
        private set

    /** What the folder in [details] holds; `null` while it is counted, and for a file. */
    var detailsSize: FolderSize? by state(null)
        private set

    private var measureJob: Job? = null

    /** What the search field holds: on the start screen it searches all files, in a list it narrows it. */
    var query: String by state("")

    /** The paths selected in the list shown; empty when nothing is. */
    var selected: Set<String> by state(emptySet())
        private set

    /** What waits to be pasted, and whether it moves; `null` when nothing does. */
    var clip: Clip? by state(null)
        private set

    /** The trash, the latest first. */
    var trash: List<TrashedFile> by state(emptyList())
        private set

    /** A short message at the bottom ("3 items moved to trash"), with an undo while [undoable]. */
    var message: String? by state(null)
        private set

    /** Whether [message] can be undone. */
    var undoable: Boolean by state(false)
        private set

    /** Whether a copy, a move or a delete is under way. */
    var busy: Boolean by state(false)
        private set

    private var lastTrashed: List<TrashedFile> = emptyList()
    private var messageJob: Job? = null
    private var indexJob: Job? = null

    /** What [paste] copies or moves. */
    data class Clip(val items: List<FileItem>, val move: Boolean)

    init {
        settings["sort"]?.let { name -> FileSort.entries.firstOrNull { it.name == name } }?.let { sort = it }
        descending = settings["descending"] == "true"
        grid = settings["grid"] == "true"
    }

    /** Looks at the access and reads the storage, once the host is up. */
    fun start() = checkAccess()

    /** Looks again whether the app may see the files: on start and each time it comes back to the front. */
    fun checkAccess() {
        val had = access
        val now = platform.hasAccess()
        access = now
        if (now && had != true) reload()
        else if (now) refresh()
    }

    /** Asks for access to all files. */
    fun askAccess() = platform.askAccess()

    private fun reload() {
        listings = emptyMap()
        index = null
        refresh()
    }

    /** Reads what is shown again: the folder on top, the index, the room, the trash. */
    fun refresh() {
        if (access != true) return
        for (screen in nav.stack) if (screen is FilesScreen.Folder) read(screen.path)
        indexJob?.cancel()
        indexJob = launch {
            index = runCatching { source.all() }.getOrDefault(emptyList())
        }
        launch {
            runCatching { source.space() }.onSuccess { knowsSpace = it != null }.getOrNull().let { space = it }
        }
        launch { trash = runCatching { source.trashed() }.getOrDefault(emptyList()) }
    }

    private fun read(path: String) {
        launch {
            try {
                val items = source.list(path)
                unreadable = unreadable - path
                listings = listings + (path to items)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                unreadable = unreadable + (path to reasonOf(e))
                listings = listings + (path to emptyList())
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Going places
    // -----------------------------------------------------------------------------------------

    /** Opens the folder [path]. */
    fun openFolder(path: String) {
        clearSelection()
        query = ""
        read(path)
        nav.push(FilesScreen.Folder(path))
    }

    /**
     * Shows the folder [path] with the folders above it below it on the stack, as when one
     * walked there: a tap on the path bar, or a recent file's folder.
     */
    fun goTo(path: String) {
        clearSelection()
        query = ""
        val screens = ArrayList<FilesScreen>()
        screens += nav.stack.first()
        screens += FilesScreen.Folder("")
        var at = ""
        for (part in path.split('/').filter { it.isNotEmpty() }) {
            at = if (at.isEmpty()) part else "$at/$part"
            screens += FilesScreen.Folder(at)
        }
        for (s in screens) if (s is FilesScreen.Folder) read(s.path)
        nav.reset(screens)
    }

    /**
     * Keeps the screens across Android dropping the activity (`KpuiView.keepState`): each
     * folder on the stack is read again, as after a tap on the path bar.
     */
    fun stateSaver(): StateSaver = nav.saver(
        encode = { screen ->
            when (screen) {
                FilesScreen.Home -> "home"
                is FilesScreen.Folder -> "folder:${screen.path}"
                is FilesScreen.Category -> "category:${screen.kind.name}"
                FilesScreen.Recent -> "recent"
                FilesScreen.Trash -> "trash"
            }
        },
        decode = { text ->
            when {
                text == "home" -> FilesScreen.Home
                text.startsWith("folder:") -> FilesScreen.Folder(text.substringAfter(':'))
                text.startsWith("category:") -> FileKind.entries.firstOrNull { it.name == text.substringAfter(':') }?.let { FilesScreen.Category(it) }
                text == "recent" -> FilesScreen.Recent
                text == "trash" -> FilesScreen.Trash
                else -> null
            }
        },
        restore = { screens ->
            clearSelection()
            query = ""
            for (s in screens) if (s is FilesScreen.Folder) read(s.path)
            if (FilesScreen.Trash in screens) launch { trash = runCatching { source.trashed() }.getOrDefault(emptyList()) }
            nav.reset(screens)
        },
    )

    /** Opens the category [kind]. */
    fun openCategory(kind: FileKind) = openPlace(FilesScreen.Category(kind))

    /** Opens the recent files. */
    fun openRecent() {
        clearSelection()
        query = ""
        nav.push(FilesScreen.Recent)
    }

    /** Opens the trash. */
    fun openTrash() {
        clearSelection()
        launch { trash = runCatching { source.trashed() }.getOrDefault(emptyList()) }
        nav.push(FilesScreen.Trash)
    }

    /**
     * Opens [screen] from the places that stay beside the lists on a tablet: in place of
     * whatever is open there. The start itself shows the recent files.
     */
    fun openPlace(screen: FilesScreen) {
        clearSelection()
        query = ""
        if (screen == FilesScreen.Trash) launch { trash = runCatching { source.trashed() }.getOrDefault(emptyList()) }
        when {
            screen == FilesScreen.Home -> nav.popTo { it == FilesScreen.Home }
            nav.canPop -> nav.reset(listOf(FilesScreen.Home, screen))
            else -> nav.push(screen)
        }
    }

    /** Back: ends a selection first, then goes up; `false` at the start, where back leaves the app. */
    fun back(): Boolean {
        if (selected.isNotEmpty()) {
            clearSelection()
            return true
        }
        query = ""
        return nav.pop()
    }

    /** The zip file that was tapped, while the app asks whether to unpack it. */
    var unpacking: FileItem? by state(null)

    /** A tap on [item]: picks it while selecting, opens a folder, offers to unpack a zip file, or opens a file in its app. */
    fun tap(item: FileItem) {
        if (selected.isNotEmpty()) {
            toggle(item.path)
            return
        }
        if (item.folder) openFolder(item.path)
        // Not even asked: a made-up file has a name and a size and nothing in it.
        else if (source.madeUp) show("A made-up file, with nothing in it to open")
        // No other app is needed for it, and most phones have none.
        else if (canExtract(item)) unpacking = item
        else if (!platform.open(item)) show("No app on this device can open “${item.name}”")
    }

    /** Goes to other files than these. */
    fun open(place: OpenPlace) {
        launch {
            try {
                place.open()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                show(reasonOf(e))
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // What a screen shows
    // -----------------------------------------------------------------------------------------

    /** The entries of [screen] in [sort] order, narrowed by [query]; `null` while they are read. */
    fun itemsOf(screen: FilesScreen): List<FileItem>? {
        val all = when (screen) {
            is FilesScreen.Folder -> listings[screen.path] ?: return null
            is FilesScreen.Category -> index?.filter { it.kind == screen.kind } ?: return null
            FilesScreen.Recent -> return index?.let { recent(RECENT_COUNT).filter(::matches) }
            FilesScreen.Home -> return index?.let { if (query.isBlank()) emptyList() else sorted(it.filter(::matches)).take(SEARCH_COUNT) }
            FilesScreen.Trash -> return emptyList()
        }
        return sorted(all.filter { (showHidden || !it.hidden) && matches(it) })
    }

    /** The files changed last, the latest first. */
    fun recent(count: Int): List<FileItem> = index.orEmpty().sortedByDescending { it.modified }.take(count)

    /** How many files of [kind] there are and how much room they take; `null` while the storage is read. */
    fun categoryOf(kind: FileKind): Pair<Int, Long>? {
        val files = index ?: return null
        var count = 0
        var bytes = 0L
        for (f in files) if (f.kind == kind) {
            count++
            bytes += f.size
        }
        return count to bytes
    }

    private fun matches(item: FileItem): Boolean {
        val q = query.trim()
        return q.isEmpty() || item.name.contains(q, ignoreCase = true)
    }

    private fun sorted(items: List<FileItem>): List<FileItem> {
        val byField: Comparator<FileItem> = when (sort) {
            FileSort.Name -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }
            FileSort.Date -> compareBy { it.modified }
            FileSort.Size -> compareBy { it.size }
            FileSort.Type -> compareBy<FileItem> { it.name.substringAfterLast('.', "").lowercase() }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
        }
        // Folders stay above files whichever way the files go, as in every file manager.
        val within = if (descending) byField.reversed() else byField
        return items.sortedWith(compareBy<FileItem> { !it.folder }.then(within))
    }

    /** Orders the lists by [by]; the same choice again turns the order round. */
    fun sortBy(by: FileSort) {
        if (sort == by) descending = !descending
        else {
            sort = by
            // Dates and sizes are wanted the newest and the largest first.
            descending = by == FileSort.Date || by == FileSort.Size
        }
        settings["sort"] = sort.name
        settings["descending"] = descending
    }

    /** Shows or hides the files whose name starts with a dot. */
    fun toggleHidden() {
        showHidden = !showHidden
    }

    /** Switches the lists between rows and a grid of pictures. */
    fun toggleGrid() {
        grid = !grid
        settings["grid"] = grid
    }

    /**
     * Opens the details of [item]: what it is, how big, where and since when; a folder's size
     * is counted through all its folders meanwhile.
     */
    fun showDetails(item: FileItem) {
        measureJob?.cancel()
        details = item
        detailsSize = null
        if (item.folder) {
            measureJob = launch {
                val size = runCatching { source.measure(item.path) }.getOrNull()
                if (details == item) detailsSize = size
            }
        }
    }

    /** Closes the details, and stops counting. */
    fun closeDetails() {
        measureJob?.cancel()
        details = null
        detailsSize = null
    }

    // -----------------------------------------------------------------------------------------
    // Selection and what is done with it
    // -----------------------------------------------------------------------------------------

    /** Picks [path], or drops it when it was picked; a long press starts a selection so. */
    fun toggle(path: String) {
        selected = if (path in selected) selected - path else selected + path
    }

    /** Picks everything [screen] shows. */
    fun selectAll(screen: FilesScreen) {
        selected = itemsOf(screen).orEmpty().map { it.path }.toSet()
    }

    /** Ends the selection. */
    fun clearSelection() {
        if (selected.isNotEmpty()) selected = emptySet()
    }

    fun selectedItems(): List<FileItem> {
        val known = listings.values.flatten() + index.orEmpty()
        return selected.mapNotNull { path -> known.firstOrNull { it.path == path } }
    }

    /** Takes the selection to copy or [move] it into the folder that is open when [paste] is tapped. */
    fun takeSelection(move: Boolean) {
        val items = selectedItems()
        if (items.isEmpty()) return
        clip = Clip(items, move)
        clearSelection()
    }

    /** Drops what was taken. */
    fun cancelClip() {
        clip = null
    }

    /** Copies or moves what was taken into the folder [into]. */
    fun paste(into: String) {
        val clip = clip ?: return
        this.clip = null
        work {
            for (item in clip.items) source.transfer(item.path, into, clip.move)
            val n = clip.items.size
            show("${count(n)} ${if (clip.move) "moved" else "copied"}")
        }
    }

    /** Renames [item] to [name]. */
    fun rename(item: FileItem, name: String) {
        if (name.trim() == item.name) return
        clearSelection()
        work { source.rename(item.path, name) }
    }

    /** Makes the folder [name] in [parent]. */
    fun makeFolder(parent: String, name: String) {
        work { source.makeFolder(parent, name) }
    }

    /** Moves the selection to the trash; [undo] brings it back for a few seconds. */
    fun deleteSelection() {
        val items = selectedItems()
        if (items.isEmpty()) return
        clearSelection()
        work {
            val now = dates.now()
            val gone = items.map { source.trash(it.path, now) }
            lastTrashed = gone
            show("${count(gone.size)} moved to trash", undo = true)
        }
    }

    /** Puts back what the last delete moved to the trash. */
    fun undo() {
        val gone = lastTrashed
        lastTrashed = emptyList()
        dismissMessage()
        if (gone.isEmpty()) return
        work { for (t in gone) source.restore(t) }
    }

    /**
     * Packs the selection into a zip file in the folder it is in: named after the one item, or
     * after the folder for several.
     */
    fun compressSelection() {
        val items = selectedItems()
        if (items.isEmpty()) return
        val into = items.first().parent
        if (items.any { it.parent != into }) {
            show("Pick files of one folder to pack them")
            return
        }
        val stem = items.singleOrNull()?.let { if (it.folder) it.name else it.name.substringBeforeLast('.').ifEmpty { it.name } }
            ?: into.substringAfterLast('/').ifEmpty { "Archive" }
        clearSelection()
        work {
            val zip = source.compress(items.map { it.path }, into, "$stem.zip")
            show("${count(items.size)} packed into ${zip.substringAfterLast('/')}")
        }
    }

    /** Whether [item] is a zip file the app unpacks itself. */
    fun canExtract(item: FileItem): Boolean = !readOnly && !item.folder && item.name.endsWith(".zip", ignoreCase = true)

    /** Unpacks the zip file [item] into a folder beside it. */
    fun extract(item: FileItem) {
        if (!canExtract(item)) return
        clearSelection()
        work {
            val folder = source.extract(item.path)
            show("Unpacked into ${folder.substringAfterLast('/')}")
        }
    }

    /** Whether the selection can be offered to other apps ([shareSelection]). */
    val canShare: Boolean get() = platform.canShare

    /** Offers the selection to other apps; folders cannot go. */
    fun shareSelection() {
        val files = selectedItems().filter { !it.folder }
        if (files.isEmpty()) {
            show("Folders cannot be shared")
            return
        }
        platform.share(files)
        clearSelection()
    }

    /** Puts [file] back from the trash. */
    fun restore(file: TrashedFile) {
        work {
            val path = source.restore(file)
            show("Restored to ${path.substringBeforeLast('/', "").ifEmpty { source.name }}")
        }
    }

    /** Deletes [file] for good. */
    fun deleteForever(file: TrashedFile) {
        work { source.deleteForever(file) }
    }

    /** Deletes everything in the trash for good. */
    fun emptyTrash() {
        val all = trash
        work { for (t in all) source.deleteForever(t) }
    }

    /** How many days [file] has left in the trash. */
    fun daysLeft(file: TrashedFile): Int =
        (TRASH_DAYS - ((dates.now() - file.trashed) / DAY).toInt()).coerceAtLeast(1)

    /** Runs a change of the storage, says what failed, and reads what is shown again. */
    private fun work(change: suspend () -> Unit) {
        busy = true
        launch {
            try {
                change()
            } catch (e: Exception) {
                show(reasonOf(e))
            }
            busy = false
            // Files longer in the trash than its days go for good.
            val limit = dates.now() - TRASH_DAYS * DAY
            val kept = ArrayList<TrashedFile>()
            for (t in runCatching { source.trashed() }.getOrDefault(emptyList())) {
                if (t.trashed < limit) runCatching { source.deleteForever(t) } else kept += t
            }
            trash = kept
            refresh()
        }
    }

    private fun show(text: String, undo: Boolean = false) {
        message = text
        undoable = undo
        messageJob?.cancel()
        messageJob = launch {
            delay(readingMillis(text, MESSAGE_MILLIS))
            message = null
            undoable = false
            lastTrashed = emptyList()
        }
    }

    /** Takes the message away. */
    fun dismissMessage() {
        messageJob?.cancel()
        message = null
        undoable = false
    }

    private fun count(n: Int) = if (n == 1) "1 item" else "$n items"

    /** The storage's name, for the path bar and the start. */
    val storageName: String get() = source.name

    /** Whether nothing here can be changed. */
    val readOnly: Boolean get() = source.readOnly

    /** The folder that downloads go to, or `null`. */
    val downloads: String? get() = source.downloads

    /** Where else there are files to show. */
    val places: List<OpenPlace> get() = platform.places

    override fun release() {
        nav.release()
        super.release()
    }

    companion object {
        /** How many days a file stays in the trash. */
        const val TRASH_DAYS = 30

        /** How long, at least, a message stays, with its undo. */
        const val MESSAGE_MILLIS = 5_000L

        /** How many recent files the start shows in full. */
        const val RECENT_COUNT = 50

        /** How many results a search of all files shows. */
        const val SEARCH_COUNT = 200

        private const val DAY = 86_400_000L
    }
}

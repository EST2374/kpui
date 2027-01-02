package dev.kpui.examples.apps.sync

import dev.kpui.Subscription
import dev.kpui.examples.platform.Folder
import dev.kpui.examples.platform.IOException
import dev.kpui.examples.platform.readText
import dev.kpui.examples.platform.waitingDispatcher
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Texts in folders of this device's, as calendars and address books are kept: a folder for each
 * of them (a [Shelf]) and in it a file for each event or person. That is the layout other
 * programs use too (vdirsyncer's "vdir", khal, khard); the name and the colour of a shelf are the
 * files `displayname` and `color` in its folder. [FolderSync] keeps them in step with kpui-backend.
 *
 * Everything is read once ([loadAgain] does it anew) and then kept in memory, [read] making a [T]
 * of each text; the calls and the changes are the UI thread's.
 */
internal class FolderStore<T>(
    private val folder: Folder,
    /** What the files are called, `.ics` for one. */
    private val extension: String,
    private val io: CoroutineDispatcher = waitingDispatcher,
    /** The shelf that is there from the start, for a device that has no other place for new things. */
    private val starting: Shelf? = null,
    private val read: (String) -> T,
) {
    /** A calendar or an address book as its folder says it is. */
    data class Shelf(val key: String, val name: String, val color: Int? = null, val order: Int? = null)

    /** An event or a person: its file is `<shelf>/<key>` with the store's extension. */
    class Kept<T>(val key: String, val shelf: String, val text: String, val item: T)

    private val shelvesByKey = LinkedHashMap<String, Shelf>()
    private val itemsByKey = LinkedHashMap<String, Kept<T>>()
    private val reading = Mutex()
    private var loaded = false

    // Counts what is written here, for [loadAgain].
    private var writes = 0
    private var listeners = emptyList<() -> Unit>()

    /** Called after a change made here, for the sync. */
    var onLocalChange: () -> Unit = {}

    /** Whether there is any shelf; `false` while nobody knows. */
    val isEmpty: Boolean get() = loaded && shelvesByKey.isEmpty()

    val shelves: List<Shelf> get() = shelvesByKey.values.toList()
    val items: List<Kept<T>> get() = itemsByKey.values.toList()

    fun shelf(key: String): Shelf? = shelvesByKey[key]
    fun item(key: String): Kept<T>? = itemsByKey[key]

    /** The shelves as an app lists them, the first one first. */
    val sorted: List<Shelf> get() = shelvesByKey.values.sortedWith(compareBy({ it.order ?: Int.MAX_VALUE }, { it.key != FIRST }, { it.name.lowercase() }, { it.key }))

    /**
     * Reads the folder, once. An [IOException] says that it cannot be read: then nothing is
     * known, which is not the same as nothing being there.
     */
    suspend fun load() = reading.withLock {
        if (loaded) return@withLock
        take(readFolder())
        loaded = true
        if (shelvesByKey.isEmpty() && starting != null) write(starting)
    }

    /**
     * Reads the folder once more, after somebody else wrote into it, and tells the app. What is
     * known stays where it cannot be read; a store that nobody asked yet reads it when somebody does.
     */
    suspend fun loadAgain() {
        reading.withLock {
            if (!loaded) return
            do {
                val before = writes
                val found = try {
                    readFolder()
                } catch (e: IOException) {
                    return
                }
                // Something written here meanwhile may be missing in what was read.
                val whole = before == writes
                if (whole) take(found)
            } while (!whole)
        }
        changed()
    }

    private class Found<T>(val shelves: List<Shelf>, val items: List<Kept<T>>)

    private fun take(found: Found<T>) {
        shelvesByKey.clear()
        itemsByKey.clear()
        for (shelf in found.shelves) shelvesByKey[shelf.key] = shelf
        for (kept in found.items) itemsByKey[kept.key] = kept
    }

    private suspend fun readFolder(): Found<T> {
        val known = HashMap(itemsByKey)
        val foundShelves = ArrayList<Shelf>()
        val foundItems = ArrayList<Kept<T>>()
        withContext(io) {
            // A folder that is not there yet is made with the first thing written into it.
            val dirs = folder.list() ?: if (folder.exists("")) throw IOException("The folder cannot be read") else emptyList()
            for (dir in dirs.sortedBy { it.name }) {
                if (!dir.isFolder || dir.name.startsWith(".")) continue
                val files = (folder.list(dir.name) ?: throw IOException("${dir.name} cannot be read")).filter { !it.isFolder }.map { it.name }.sorted()
                fun line(name: String): String? = if (name in files) folder.readText("${dir.name}/$name").trim() else null
                val name = line(NAME)
                // A folder with an id and no name holds things whose shelf has not come yet.
                if (name != null || !isId(dir.name)) {
                    foundShelves += Shelf(dir.name, name?.ifEmpty { null } ?: dir.name, color(line(COLOR)), line(ORDER)?.toIntOrNull())
                }
                for (file in files) {
                    if (!file.endsWith(extension) || file.startsWith(".")) continue
                    val key = file.removeSuffix(extension)
                    val text = folder.readText("${dir.name}/$file")
                    foundItems += known[key]?.takeIf { it.shelf == dir.name && it.text == text } ?: Kept(key, dir.name, text, read(text))
                }
            }
        }
        return Found(foundShelves, foundItems)
    }

    /** Whether the folder is read, reading it when it was not yet. */
    suspend fun ready(): Boolean = try {
        load()
        true
    } catch (e: IOException) {
        false
    }

    /** Makes the [T]s anew from the same texts, when what [read] makes of them depends on more than the text. */
    fun readAgain() {
        for (kept in items) itemsByKey[kept.key] = Kept(kept.key, kept.shelf, kept.text, read(kept.text))
    }

    /** Tells the app and the sync of a change made here. */
    fun changedHere() {
        changed()
        onLocalChange()
    }

    /** Tells the app of a change. */
    fun changed() {
        for (listener in listeners) listener()
    }

    fun observe(onChange: () -> Unit): Subscription {
        listeners = listeners + onChange
        return Subscription { listeners = listeners - onChange }
    }

    /** Makes a shelf where there is none, under a key that every device of an account comes to: the first, or after [before] others that are gone the next. */
    fun addFirst(name: String, color: Int?, before: Int) {
        writing { write(Shelf(if (before == 0) FIRST else "$FIRST-${before + 1}", name, color)) } ?: return
        changedHere()
    }

    // -----------------------------------------------------------------------------------------
    // The files
    // -----------------------------------------------------------------------------------------

    /** What [block], which writes, returns, or `null` when the disk did not take it. */
    inline fun <R> writing(block: () -> R): R? = try {
        block()
    } catch (e: IOException) {
        null
    }

    fun write(shelf: Shelf) {
        writes++
        write("${shelf.key}/$NAME", shelf.name)
        if (shelf.color != null) write("${shelf.key}/$COLOR", hex(shelf.color))
        if (shelf.order != null) write("${shelf.key}/$ORDER", shelf.order.toString())
        shelvesByKey[shelf.key] = shelf
    }

    fun write(key: String, shelf: String, text: String) {
        writes++
        val old = itemsByKey[key]
        if (old == null || old.shelf != shelf || old.text != text) write("$shelf/$key$extension", text)
        if (old != null && old.shelf != shelf) delete("${old.shelf}/$key$extension")
        itemsByKey[key] = Kept(key, shelf, text, read(text))
    }

    // The folder writes it beside its place and moves it there, so that a crash leaves the old one whole.
    private fun write(path: String, text: String) = folder.write(path, text.encodeToByteArray())

    fun remove(key: String) {
        val kept = itemsByKey[key] ?: return
        writes++
        delete("${kept.shelf}/$key$extension")
        itemsByKey.remove(key)
    }

    fun removeShelf(key: String) {
        if (key !in shelvesByKey) return
        writes++
        for (name in listOf(NAME, COLOR, ORDER)) delete("$key/$name")
        // Goes only when nothing is left in it.
        folder.delete(key)
        shelvesByKey.remove(key)
    }

    private fun delete(path: String) {
        if (!folder.delete(path) && folder.exists(path)) throw IOException("${path.substringAfterLast('/')} cannot be deleted")
    }

    companion object {
        /** The folder of the shelf that is there from the start; on a server it has the id the contract gives an account's first one. */
        const val FIRST = "personal"

        private const val NAME = "displayname"
        private const val COLOR = "color"
        private const val ORDER = "order"
        private val ID = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")

        /** Whether [key] is an id as the server's are. */
        fun isId(key: String): Boolean = ID.matches(key)

        fun hex(color: Int): String = "#" + (color and 0xFFFFFF).toString(16).padStart(6, '0').uppercase()

        /** `#RRGGBB`, or `null`. */
        fun color(text: String?): Int? = text?.trim()?.takeIf { it.length >= 7 && it[0] == '#' }?.substring(1, 7)?.toIntOrNull(16)

        /**
         * The key of something new, made at the moment [millis]: a UUID of version 7, as the server's
         * ids are, which begins with the time, so that what is made later sorts later.
         */
        @OptIn(ExperimentalUuidApi::class)
        fun newKey(millis: Long): String = Uuid.generateV7NonMonotonicAt(Instant.fromEpochMilliseconds(millis)).toString()
    }
}

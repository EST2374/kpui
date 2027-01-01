package dev.kpui.examples.apps.notes

import dev.kpui.Div
import dev.kpui.ParentElement
import dev.kpui.View
import dev.kpui.backend.AccountView
import dev.kpui.backend.Backend
import dev.kpui.backend.FieldClocks
import dev.kpui.backend.Iso
import dev.kpui.backend.LineMerge
import dev.kpui.backend.Merged
import dev.kpui.backend.Problem
import dev.kpui.backend.ProblemException
import dev.kpui.backend.Sync
import dev.kpui.backend.SyncStore
import dev.kpui.backend.SyncedCollection
import dev.kpui.backend.outdatedNote
import dev.kpui.examples.apps.notes.markdown.NoteText
import kotlinx.coroutines.delay

/**
 * The notes on kpui-backend (its roadmap B4): with an account signed in, every note, the trash
 * and the pins are kept in step with the account's other devices; without one the app works as
 * before, and nothing leaves the device. The files stay the truth here: a note is synced from
 * its Markdown file, so a file put into the folder by hand syncs too.
 *
 * A note's colour stays on its device (the contract has no field for it).
 */
class NotesSync(
    private val model: NotesModel,
    /** The account, shared with the app's other users of the backend. */
    val backend: Backend,
    store: SyncStore,
    now: () -> Long = System::currentTimeMillis,
    listen: Boolean = true,
) : NotesAccount {
    private val collection = NotesCollection(model)

    /** The sync of the notes; its status shows on the account screen. */
    val sync = Sync(backend, listOf(collection), AfterTheNotes(model, store), now, listen = listen)

    init {
        model.onLocalChange = { sync.requestSync() }
        // The first round waits for all notes to be read: an empty list is not "all deleted".
        model.onLoaded = { sync.start() }
        if (model.loaded) sync.start()
    }

    override fun view(onBack: () -> Unit): View = AccountView(backend, sync, title = "Sync", onBack = onBack)

    override fun ParentElement.notice(look: Div.() -> Unit) = outdatedNote(sync, look)

    /** Stops syncing; the account stays signed in. */
    fun release() = sync.release()
}

/**
 * The sync's state, written once the notes it speaks of are on the disk. Were it there without them,
 * the next start would take a note whose file is missing for one that was deleted, and delete it on
 * the server too. An old state only has the server's notes come again.
 */
private class AfterTheNotes(private val model: NotesModel, private val store: SyncStore) : SyncStore {
    override fun read(): String? = store.read()
    override fun write(text: String) = model.whenSaved { store.write(text) }
}

/** The collection `notes` as [NotesModel] keeps it: a file per note, the trash a shelf of its own. */
internal class NotesCollection(private val model: NotesModel) : SyncedCollection {
    override val name = "notes"

    override suspend fun snapshot(base: (key: String) -> Map<String, Any?>?): Map<String, Map<String, Any?>> {
        while (!model.loaded) delay(50)
        // A note that is missing here is deleted on the server and with it on every other device. One
        // that could not be read is not deleted, so nothing is synced until all of them are.
        if (model.unread != null) throw ProblemException(Problem(0, "notes_unread", "Some notes on this device could not be read. Nothing is synced until they are."))
        val (notes, trash) = model.allNotes()
        val out = LinkedHashMap<String, Map<String, Any?>>()
        for (note in notes) out[note.name] = fields(note, null, base(note.name))
        for (note in trash) out[note.name] = fields(note, note.modified, base(note.name))
        return out
    }

    private fun fields(note: Note, trashed: Long?, base: Map<String, Any?>?): Map<String, Any?> {
        val (title, body) = NoteText.split(note.text)
        // A time the server wrote another way, but the same to the second, stays as it was written.
        val trashedAt = trashed?.let { at ->
            val kept = base?.get("trashed_at") as? String
            if (kept != null && Iso.parse(kept)?.let { kotlin.math.abs(it - at) < 1000 } == true) kept else Iso.format(at)
        }
        return linkedMapOf(
            "title" to title.take(1000),
            "body" to body,
            "pinned" to model.isPinned(note.name),
            "trashed_at" to trashedAt,
        )
    }

    override fun put(key: String?, id: String, payload: Map<String, Any?>, updatedAt: Long, unsynced: Set<String>): String {
        val title = payload["title"] as? String ?: ""
        val body = payload["body"] as? String ?: ""
        val trashedAt = (payload["trashed_at"] as? String)?.let(Iso::parse)
        return model.putFromSync(key, NoteText.join(title, body), payload["pinned"] == true, updatedAt, trashedAt, unsynced)
    }

    override fun delete(key: String) = model.deleteFromSync(key)

    /**
     * The contract's rule for notes: the body by a three-way merge of lines; where both sides
     * changed the same lines, the server's version stays and this device's becomes a new note,
     * "(conflict)" after its title. Every other field by its clock.
     */
    override fun merge(base: Map<String, Any?>?, local: Map<String, Any?>, remote: Map<String, Any?>): Merged {
        val merged = FieldClocks.merge(local, remote, except = setOf("body"))
        val localBody = local["body"] as? String ?: ""
        val remoteBody = remote["body"] as? String ?: ""
        val baseBody = base?.get("body") as? String
        val body = if (baseBody != null) LineMerge.merge(baseBody, localBody, remoteBody) else if (localBody == remoteBody) localBody else null
        if (body != null) {
            merged["body"] = body
            return Merged(merged)
        }
        merged["body"] = remoteBody
        val copy = LinkedHashMap(local)
        copy["title"] = ((local["title"] as? String).orEmpty().ifEmpty { "Note" } + " (conflict)").take(1000)
        copy["pinned"] = false
        copy.remove(FieldClocks.FIELD_CLOCK)
        return Merged(merged, listOf(copy))
    }
}

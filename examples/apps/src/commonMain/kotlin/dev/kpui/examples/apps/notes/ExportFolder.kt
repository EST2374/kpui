package dev.kpui.examples.apps.notes

import dev.kpui.SettingsStore

/**
 * A folder of documents behind a provider, as Android's Storage Access Framework gives one
 * (`ACTION_OPEN_DOCUMENT_TREE`): what the export needs of it, so that the decisions stay here
 * and the host only translates them into `DocumentsContract` calls.
 */
interface DocumentTree {
    /**
     * The documents directly inside the folder, their display names to their document ids;
     * never the folder itself, which a query of the tree's own document would answer with.
     */
    fun children(): Map<String, String>

    /** Creates an empty document [name] in the folder and answers with its id. */
    fun create(name: String): String

    /** Writes [bytes] as the whole content of the document [id], truncating what was there. */
    fun overwrite(id: String, bytes: ByteArray)
}

/**
 * The export's [NotesFolder] over a [DocumentTree]. A provider never replaces a file on its
 * own: creating a name that exists gives a second document ("soup (1).md"). So the folder's
 * documents are read once, a note whose file is there already is written over in place, and
 * only the others are created. Nothing is ever deleted.
 */
class DocumentTreeFolder(private val tree: DocumentTree) : NotesFolder {
    // By the name in lower case: the phone's shared storage and SD cards do not tell `Soup.md`
    // from `soup.md`, and creating the one where the other lies would give "Soup (1).md".
    private val existing: MutableMap<String, String> by lazy {
        tree.children().entries.associateTo(HashMap()) { (name, id) -> name.lowercase() to id }
    }

    override fun write(name: String, text: String) = write(name, text.encodeToByteArray())

    override fun write(name: String, bytes: ByteArray) {
        val key = name.lowercase()
        val id = existing[key] ?: tree.create(name).also { existing[key] = it }
        tree.overwrite(id, bytes)
    }
}

/**
 * Lasting access to folders, as Android grants it with `takePersistableUriPermission`: a
 * folder's grant from the picker ends with the app's process, a taken one lasts until it is
 * released. The system keeps only a limited number per app.
 */
interface FolderGrants {
    /** Keeps the access to [uri]. */
    fun take(uri: String)

    /** Gives the access to [uri] back. */
    fun release(uri: String)
}

/**
 * The folder the notes were last exported to: its grant is taken, so it stays writable while
 * a long export outlives the screen that started it, and the next picker can open there. Only
 * that one grant is kept; the one before it is released when another folder is picked.
 */
class ExportFolderMemory(private val settings: SettingsStore, private val grants: FolderGrants) {
    /** The address of the folder of the last export, or `null` before the first. */
    val last: String? get() = settings[KEY]

    /** The user picked [uri] for an export. */
    fun picked(uri: String) {
        val previous = last
        grants.take(uri)
        settings[KEY] = uri
        // A grant that is gone already (the folder was deleted) cannot be given back; that
        // changes nothing for the export.
        if (previous != null && previous != uri) runCatching { grants.release(previous) }
    }

    private companion object {
        const val KEY = "exportFolder"
    }
}

package dev.kpui.editor.model

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

/**
 * A folder whose files have no paths, only ids that their provider makes up, as Android's
 * Storage Access Framework hands them out. [DocumentProjectFs] gives them paths.
 *
 * An id says nothing about where its document is, and a new name may come with a new id, for
 * the document itself and for everything in it.
 */
interface DocumentTree {
    /** The id of the folder itself. */
    val rootId: String

    /** What the provider calls the document [id], or `null` when it does not say. */
    suspend fun name(id: String): String?

    /** The documents directly inside the folder [id], in any order. */
    suspend fun children(id: String): List<DocumentEntry>

    /** The whole text of the file [id]. */
    suspend fun read(id: String): String

    /** The text of the file [id], or `null` when it looks like none, see [ProjectFs.readIfText]. */
    suspend fun readIfText(id: String): String? = read(id).takeUnless(::looksBinary)

    /** The text of the file [id] where [wanted] may have a match in it, see [ProjectFs.readIfHas]. */
    suspend fun readIfHas(id: String, wanted: ByteScan): String? = readIfText(id)

    /** The file [id] as it is, see [ProjectFs.readBytes]. */
    suspend fun readBytes(id: String, atMost: Int): ByteArray = throw UnsupportedOperationException("Only text can be read here")

    /** Replaces what is in the file [id] with [text]. */
    suspend fun write(id: String, text: String)

    /**
     * Makes an empty file, or a folder, in the folder [parent]. The provider may give it another
     * name than [name], for one that is taken or holds a character it does not allow; the
     * returned entry says which.
     */
    suspend fun create(parent: String, name: String, isFolder: Boolean): DocumentEntry

    /** Gives the document [id] the name [name], or another one as [create] does; returns what it is now. */
    suspend fun rename(id: String, name: String): DocumentEntry

    /** Moves the document [id] from the folder [parent] to the folder [to]; returns what it is now. By default a provider moves nothing. */
    suspend fun move(id: String, parent: String, to: String): DocumentEntry = throw UnsupportedOperationException("Nothing can be moved to another folder here")

    /** Deletes the document [id], a folder with everything in it. */
    suspend fun delete(id: String)
}

/** A document of a [DocumentTree]: its [id], the [name] to show, and whether it is a folder. */
data class DocumentEntry(val id: String, val name: String, val isFolder: Boolean)

/**
 * [ProjectFs] over a [DocumentTree]. The editor sees paths that nest (`/kpui/src/Main.kt`), so
 * whatever it does with a path (a file's folder, what a renamed folder takes along, where a
 * file is in the project) works as on a disk; which document a path means is looked up here
 * from the names in each folder, and kept until a listing says otherwise.
 */
class DocumentProjectFs(private val tree: DocumentTree) : ProjectFs {
    // A document that was found, and what is in it by the last part of the path, once listed.
    private class Node(val id: String, val isFolder: Boolean) {
        var children: Map<String, Node>? = null
    }

    private val top = Node(tree.rootId, isFolder = true)

    // Guards every Node's children: files are read and folders listed at the same time.
    private val nodes = Mutex()

    /**
     * The path of the folder itself. Its name is taken from the id, where most providers write
     * it, so that nobody has to be asked before the editor shows; [displayName] asks.
     */
    val root: String = "/" + part(tree.rootId.trimEnd('/', ':').substringAfterLast('/').substringAfterLast(':'))

    /**
     * The path of the document [id] where ids nest as paths do (`primary:kpui/src/Main.kt`, the
     * phone's own storage), else `null`. For what an editor from before kept, which used the
     * ids themselves.
     */
    fun pathOfNested(id: String): String? {
        val base = if (tree.rootId.endsWith(':')) tree.rootId else tree.rootId + "/"
        return if (id.length > base.length && id.startsWith(base)) root + "/" + id.substring(base.length) else null
    }

    override suspend fun list(path: String): List<FsEntry> = on(path) { folder ->
        listed(folder).map { (part, entry) -> FsEntry(entry.name, PathText.child(path, part), entry.isFolder) }.sortedForListing()
    }

    override suspend fun read(path: String): String = on(path) { tree.read(it.id) }

    override suspend fun readIfText(path: String): String? = on(path) { tree.readIfText(it.id) }

    override suspend fun readIfHas(path: String, wanted: ByteScan): String? = on(path) { tree.readIfHas(it.id, wanted) }

    override suspend fun readBytes(path: String, atMost: Int): ByteArray = on(path) { tree.readBytes(it.id, atMost) }

    override suspend fun write(path: String, text: String) = on(path) { tree.write(it.id, text) }

    override suspend fun displayName(path: String): String =
        if (path == root) tree.name(tree.rootId) ?: PathText.name(root) else PathText.name(path)

    override suspend fun isFolder(path: String): Boolean? = try {
        find(path).isFolder
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        null
    }

    override val managesFiles: Boolean get() = true

    override suspend fun createFile(path: String) = make(path, isFolder = false)

    override suspend fun createFolder(path: String) = make(path, isFolder = true)

    private suspend fun make(path: String, isFolder: Boolean) {
        val parts = partsOf(path)
        if (parts.isEmpty()) error("Cannot make $path: it is already there")
        var folder = top
        for ((i, part) in parts.withIndex()) {
            val last = i == parts.lastIndex
            listed(folder)
            val there = nodes.withLock { folder.children?.get(part) }
            if (there != null && last) error("Cannot make $path: it is already there")
            if (there != null && !there.isFolder) error("Cannot make $path: $part is not a folder")
            folder = there ?: makeIn(folder, part, isFolder || !last, path)
        }
    }

    // Not left halfway when the editor closes: a name that was not asked for would stay behind.
    private suspend fun makeIn(folder: Node, name: String, isFolder: Boolean, path: String): Node = withContext(NonCancellable) {
        val made = tree.create(folder.id, name, isFolder)
        if (made.name != name) {
            tree.delete(made.id)
            error("Cannot make $path: this folder does not take the name $name")
        }
        val node = Node(made.id, isFolder)
        nodes.withLock { folder.children = folder.children.orEmpty() + (name to node) }
        node
    }

    /** Gives the file or folder at [from] a new name, or another folder; not both at once, which providers do in two steps. */
    override suspend fun rename(from: String, to: String) {
        val parent = PathText.parent(from)
        if (partsOf(from).isEmpty() || parent == null) error("Cannot rename $from: it is the project itself")
        val old = PathText.name(from)
        val new = PathText.name(to)
        val target = PathText.parent(to)
        if (target != null && target != parent) {
            if (old != new) error("Cannot rename $from: it can get a new name or go to another folder, not both at once")
            if (target == from || PathText.isInside(target, from)) error("Cannot move $from: it cannot go into itself")
            return move(from, find(parent), target, old)
        }
        val folder = find(parent)
        listed(folder)
        val (node, taken) = nodes.withLock { folder.children?.get(old) to folder.children?.get(new) }
        if (node == null) error("Cannot rename $from: it is not there")
        if (taken != null) error("Cannot rename $from: $new is already there")
        withContext(NonCancellable) {
            var at = node.id
            var changed = false
            try {
                // Where the disk ignores case the new name is taken, by the file itself, and
                // the provider would call it "Main (1).kt": it goes there in two steps.
                if (old.equals(new, ignoreCase = true)) {
                    at = tree.rename(at, "$new.renamed").id
                    changed = true
                }
                val now = tree.rename(at, new)
                at = now.id
                changed = true
                if (now.name != new) error("Cannot rename $from: this folder does not take the name $new")
                nodes.withLock { folder.children = folder.children.orEmpty() - old + (new to Node(at, node.isFolder)) }
            } catch (failure: Exception) {
                if (changed) {
                    try {
                        tree.rename(at, old)
                    } catch (again: Exception) {
                        failure.addSuppressed(again)
                    }
                    // Its id may be another one now.
                    nodes.withLock { folder.children = null }
                }
                throw failure
            }
        }
    }

    private suspend fun move(from: String, folder: Node, to: String, name: String) {
        val target = find(to)
        if (!target.isFolder) error("Cannot move $from: $to is not a folder")
        listed(folder)
        listed(target)
        val (node, taken) = nodes.withLock { folder.children?.get(name) to target.children?.keys?.firstOrNull { it.equals(name, ignoreCase = true) } }
        if (node == null) error("Cannot move $from: it is not there")
        if (taken != null) error("Cannot move $from: $taken is already in $to")
        withContext(NonCancellable) {
            val now = tree.move(node.id, folder.id, target.id)
            // A provider may have called it otherwise there; what the folders say counts then.
            nodes.withLock {
                folder.children = folder.children.orEmpty() - name
                target.children = if (now.name == name) target.children.orEmpty() + (name to Node(now.id, node.isFolder)) else null
            }
        }
    }

    override suspend fun delete(path: String) {
        val parent = PathText.parent(path)
        if (partsOf(path).isEmpty() || parent == null) error("Cannot delete $path: it is the project itself")
        val name = PathText.name(path)
        val folder = find(parent)
        // Asked anew: what is deleted for good is what has the name now.
        listed(folder)
        val node = nodes.withLock { folder.children?.get(name) } ?: error("Cannot delete $path: it is not there")
        tree.delete(node.id)
        nodes.withLock { folder.children = folder.children.orEmpty() - name }
    }

    // Another app may have moved the document that a path meant: what fails is tried once more
    // if the folders, asked anew, say that the path means another one now.
    private suspend fun <T> on(path: String, work: suspend (Node) -> T): T {
        val node = find(path)
        return try {
            work(node)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            val now = try {
                walk(path, anew = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (alsoFailed: Exception) {
                null
            }
            if (now == null || now.id == node.id) throw failure
            work(now)
        }
    }

    private suspend fun find(path: String): Node {
        val known = try {
            walk(path, anew = false)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // A folder on the way may have got another id.
            null
        }
        return known ?: walk(path, anew = true) ?: error("$path is not there")
    }

    // The document at path, or null; folders that were listed before are listed again with anew.
    private suspend fun walk(path: String, anew: Boolean): Node? {
        var node = top
        for (part in partsOf(path)) {
            val folder = node
            if (anew || nodes.withLock { folder.children == null }) listed(folder)
            node = nodes.withLock { folder.children?.get(part) } ?: return null
        }
        return node
    }

    // Lists the folder and keeps what is in it, by the last part of its path.
    private suspend fun listed(folder: Node): List<Pair<String, DocumentEntry>> {
        val taken = HashSet<String>()
        // By id, so that of two with the same name each keeps its path from listing to listing.
        val entries = tree.children(folder.id).sortedBy { it.id }.map { entry ->
            val name = part(entry.name)
            var path = name
            var next = 2
            while (!taken.add(path)) path = "$name ~${next++}"
            path to entry
        }
        nodes.withLock {
            val before = folder.children.orEmpty()
            folder.children = entries.associate { (path, entry) ->
                path to (before[path]?.takeIf { it.id == entry.id && it.isFolder == entry.isFolder } ?: Node(entry.id, entry.isFolder))
            }
        }
        return entries
    }

    private fun partsOf(path: String): List<String> {
        if (path == root) return emptyList()
        if (!PathText.isInside(path, root)) error("$path is not in the project")
        return path.substring(root.length + 1).split('/')
    }

    private companion object {
        // A provider's name may hold what separates the parts of a path; look-alikes take its place.
        fun part(name: String): String = when (name) {
            "", ".", ".." -> "_$name"
            else -> name.replace('/', '\u2215').replace('\\', '\u2216')
        }
    }
}

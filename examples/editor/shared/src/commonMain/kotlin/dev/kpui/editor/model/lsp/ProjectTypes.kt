package dev.kpui.editor.model.lsp

import dev.kpui.editor.model.FileIndex
import dev.kpui.editor.model.Rope
import dev.kpui.editor.model.Tokenizer
import dev.kpui.editor.model.TypeHeader
import dev.kpui.editor.model.TypeHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * What the types of a project extend, read from its files where no language server tells it
 * ([TypeHeaders]): for a hierarchy of types and what implements one. It goes by names, so two types
 * of one name are the same to it, the one in the file that asks before the others.
 */
class ProjectTypes(internal val uriOf: (path: String) -> String, private val sources: suspend () -> Sources) {
    /** The [files] of the project as they are now, and how to [read] one; `null` for one that is gone. */
    class Sources(val files: List<FileIndex.File>, val read: suspend (path: String) -> Rope?)

    // What a file said when its text had this length and hash.
    private class Read(val length: Int, val hash: Int, val types: List<TypeHeader>)

    // Reading the types is what takes time, and each step of a hierarchy asks the same files again.
    private val known = HashMap<String, Read>()
    private val reading = Mutex()

    private class Found(val file: FileIndex.File, val rope: Rope, val type: TypeHeader)

    /** The type [name] as code in the file at [path] would mean it, or `null` if the project has none. */
    suspend fun named(name: String, path: String): HierarchyItem? =
        naming(setOf(name), Tokenizer.forFile(path)).filter { it.type.isDeclaration && it.type.name == name }.nearest(path)?.let { item(it) }

    /** The types that extend [item] or those that it extends; nothing for the other sides, whose calls only a server knows. */
    suspend fun around(item: HierarchyItem, side: HierarchySide): List<Call> = when (side) {
        HierarchySide.Subtypes -> below(item)
        HierarchySide.Supertypes -> above(item)
        else -> emptyList()
    }.map { Call(it, emptyList()) }

    private suspend fun below(item: HierarchyItem): List<HierarchyItem> =
        naming(setOf(item.name), Tokenizer.forFile(item.location.uri))
            .filter { found -> found.type.supers.any { it.name == item.name } }
            .map { item(it) }

    private suspend fun above(item: HierarchyItem): List<HierarchyItem> {
        val tokenizer = Tokenizer.forFile(item.location.uri)
        // What the type itself says, and in Rust each `impl` for it, wherever that is.
        val sayings = naming(setOf(item.name), tokenizer).filter { found ->
            found.type.name == item.name && (!found.type.isDeclaration || item(found).isSame(item))
        }
        val names = sayings.flatMap { found -> found.type.supers.map { it.name } }.toSet()
        if (names.isEmpty()) return emptyList()
        val declared = naming(names, tokenizer).filter { it.type.isDeclaration }.groupBy { it.type.name }
        return sayings.flatMap { found ->
            found.type.supers.map { wanted ->
                val known = declared[wanted.name]?.nearest(found.file.path)
                // One from a library is shown where the project names it.
                if (known != null) item(known) else item(found, wanted.name, wanted.offset)
            }
        }.distinctBy { it.name }
    }

    private fun List<Found>.nearest(path: String): Found? = firstOrNull { it.file.path == path } ?: firstOrNull()

    private fun item(found: Found) = item(found, found.type.name, found.type.offset)

    private fun item(found: Found, name: String, offset: Int): HierarchyItem {
        val range = LspRange(found.rope.positionOf(offset), found.rope.positionOf(offset + name.length))
        return HierarchyItem(name, null, LspLocation(uriOf(found.file.path), range), null)
    }

    // The types of every file in that language which has one of the [words] in it.
    private suspend fun naming(words: Set<String>, tokenizer: Tokenizer): List<Found> {
        if (!TypeHeaders.reads(tokenizer)) return emptyList()
        val now = sources()
        return withContext(Dispatchers.Default) { reading.withLock { naming(words, tokenizer, now) } }
    }

    private suspend fun naming(words: Set<String>, tokenizer: Tokenizer, now: Sources): List<Found> {
        val found = ArrayList<Found>()
        for (file in now.files) {
            val own = Tokenizer.forFile(file.name)
            if (!TypeHeaders.reads(own) || !TypeHeaders.mix(own, tokenizer)) continue
            currentCoroutineContext().ensureActive()
            val rope = try {
                now.read(file.path)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (gone: Exception) {
                null
            } ?: continue
            if (rope.length > MAX_FILE_CHARS) continue
            val text = rope.toString()
            if (words.none { it in text }) continue
            val hash = text.hashCode()
            val read = known[file.path]?.takeIf { it.length == text.length && it.hash == hash }
                ?: Read(text.length, hash, TypeHeaders.of(rope, own)).also { known[file.path] = it }
            for (type in read.types) found += Found(file, rope, type)
        }
        return found
    }

    private companion object {
        // A file longer than this is generated or data.
        const val MAX_FILE_CHARS = 1_000_000
    }
}

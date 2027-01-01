package dev.kpui.editor.model

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * [ProjectFs] for single files of Android's: a path is the `content://` URI of a file that
 * another app handed over. Such a file comes without its folder; a folder that the user picked
 * is a [DocumentProjectFs] over a [SafDocumentTree].
 */
class SafProjectFs(private val resolver: ContentResolver) : ProjectFs {
    override suspend fun list(path: String): List<FsEntry> = throw UnsupportedOperationException("No folder: $path")

    override suspend fun read(path: String): String = withContext(Dispatchers.IO) { resolver.readText(Uri.parse(path)) }

    override suspend fun readIfText(path: String): String? = withContext(Dispatchers.IO) { resolver.readIfText(Uri.parse(path)) }

    override suspend fun readIfHas(path: String, wanted: ByteScan): String? = withContext(Dispatchers.IO) { resolver.readIfText(Uri.parse(path), wanted) }

    override suspend fun readBytes(path: String, atMost: Int): ByteArray = withContext(Dispatchers.IO) { resolver.readBytes(Uri.parse(path), atMost) }

    override suspend fun write(path: String, text: String) {
        withContext(Dispatchers.IO) { resolver.writeText(Uri.parse(path), text) }
    }

    /** What the document's provider calls it, else the URI's last part. */
    override suspend fun displayName(path: String): String = withContext(Dispatchers.IO) {
        val uri = Uri.parse(path)
        val named = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { rows ->
                if (rows.moveToFirst()) rows.getString(0) else null
            }
        }.getOrNull()
        named ?: (uri.lastPathSegment ?: path).substringAfterLast('/').substringAfterLast(':')
    }
}

/**
 * The folder that the system's picker (`ACTION_OPEN_DOCUMENT_TREE`) returned as [uri], for a
 * [DocumentProjectFs]. An app keeps the right to it only while the activity that received it
 * lives, unless it takes a persistable permission.
 */
class SafDocumentTree(private val resolver: ContentResolver, private val uri: Uri) : DocumentTree {
    override val rootId: String = DocumentsContract.getTreeDocumentId(uri)

    private fun uriOf(id: String): Uri = DocumentsContract.buildDocumentUriUsingTree(uri, id)

    override suspend fun name(id: String): String? = withContext(Dispatchers.IO) {
        runCatching { entry(uriOf(id)).name }.getOrNull()
    }

    /**
     * Whether the folder can be opened now. Not when it was deleted or renamed since, and not while
     * what it lies on, such as a memory card, is out of the phone: a provider does not say which.
     * The right to it is kept in all of these, so that alone tells nothing.
     */
    suspend fun isThere(): Boolean = name(rootId) != null ||
        // A provider may know what is in a folder and nothing of the folder itself.
        withContext(Dispatchers.IO) { runCatching { children(rootId) }.isSuccess }

    override suspend fun children(id: String): List<DocumentEntry> = withContext(Dispatchers.IO) {
        val rows = resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(uri, id), COLUMNS, null, null, null)
            ?: error("The folder cannot be listed")
        rows.use {
            val entries = ArrayList<DocumentEntry>(it.count)
            while (it.moveToNext()) entries += DocumentEntry(it.getString(0), it.getString(1) ?: it.getString(0), it.getString(2) == Document.MIME_TYPE_DIR)
            entries
        }
    }

    override suspend fun read(id: String): String = withContext(Dispatchers.IO) { resolver.readText(uriOf(id)) }

    override suspend fun readIfText(id: String): String? = withContext(Dispatchers.IO) { resolver.readIfText(uriOf(id)) }

    override suspend fun readIfHas(id: String, wanted: ByteScan): String? = withContext(Dispatchers.IO) { resolver.readIfText(uriOf(id), wanted) }

    override suspend fun readBytes(id: String, atMost: Int): ByteArray = withContext(Dispatchers.IO) { resolver.readBytes(uriOf(id), atMost) }

    override suspend fun write(id: String, text: String) {
        withContext(Dispatchers.IO) { resolver.writeText(uriOf(id), text) }
    }

    override suspend fun create(parent: String, name: String, isFolder: Boolean): DocumentEntry = withContext(Dispatchers.IO) {
        // A file of a type that Android knows gets that type's ending added when its name has
        // another; this type has none, so the name stays as it was typed.
        val type = if (isFolder) Document.MIME_TYPE_DIR else "application/octet-stream"
        entry(DocumentsContract.createDocument(resolver, uriOf(parent), type, name) ?: error("$name could not be made in this folder"))
    }

    override suspend fun rename(id: String, name: String): DocumentEntry = withContext(Dispatchers.IO) {
        entry(DocumentsContract.renameDocument(resolver, uriOf(id), name) ?: error("This folder's files cannot be renamed"))
    }

    override suspend fun move(id: String, parent: String, to: String): DocumentEntry = withContext(Dispatchers.IO) {
        entry(DocumentsContract.moveDocument(resolver, uriOf(id), uriOf(parent), uriOf(to)) ?: error("This folder's files cannot be moved"))
    }

    override suspend fun delete(id: String) {
        withContext(Dispatchers.IO) {
            if (!DocumentsContract.deleteDocument(resolver, uriOf(id))) error("This folder's files cannot be deleted")
        }
    }

    private fun entry(document: Uri): DocumentEntry =
        resolver.query(document, COLUMNS, null, null, null)?.use {
            if (it.moveToFirst()) DocumentEntry(it.getString(0), it.getString(1) ?: it.getString(0), it.getString(2) == Document.MIME_TYPE_DIR) else null
        } ?: error("The file is not there")

    private companion object {
        val COLUMNS = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
    }
}

private fun ContentResolver.readText(uri: Uri): String {
    val stream = openInputStream(uri) ?: error("Cannot open $uri")
    return stream.use { it.readBytes().decodeToString() }
}

// With [wanted], only a text that may have a match of it.
private fun ContentResolver.readIfText(uri: Uri, wanted: ByteScan? = null): String? {
    val stream = openInputStream(uri) ?: error("Cannot open $uri")
    return stream.use { it.readIfHas(wanted) }
}

private fun ContentResolver.readBytes(uri: Uri, atMost: Int): ByteArray {
    val stream = openInputStream(uri) ?: error("Cannot open $uri")
    // Not asked for its size first: a provider need not know it.
    val read = ByteArrayOutputStream()
    val part = ByteArray(64 * 1024)
    stream.use {
        while (true) {
            val count = it.read(part)
            if (count < 0) return read.toByteArray()
            read.write(part, 0, count)
            if (read.size() > atMost) error("The file cannot be shown: ${largerThan(atMost)}")
        }
    }
}

private fun ContentResolver.writeText(uri: Uri, text: String) {
    // "wt" truncates; plain "w" leaves the old end of a longer file behind on some providers.
    val stream = openOutputStream(uri, "wt") ?: error("Cannot write $uri")
    stream.use { it.write(text.encodeToByteArray()) }
}

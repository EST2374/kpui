package dev.kpui.editor.model

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [ProjectFs] on Android's Storage Access Framework: paths are `content://` URIs, as the
 * system's file picker hands them out (`ACTION_OPEN_DOCUMENT` for a file,
 * `ACTION_OPEN_DOCUMENT_TREE` for a folder). An app keeps the right to read a URI only while the
 * activity that received it lives, unless it takes a persistable permission on it.
 */
class SafProjectFs(private val resolver: ContentResolver) : ProjectFs {
    override suspend fun list(path: String): List<FsEntry> = withContext(Dispatchers.IO) {
        val uri = Uri.parse(path)
        // A tree URI from the picker (`/tree/<id>`) names the folder chosen; a document URI built
        // from it (`/tree/<id>/document/<id>`) names a folder below. Both carry the tree, which
        // the children are asked through. (`DocumentsContract.isDocumentUri` would tell them
        // apart too, but needs a Context for tree URIs and throws without one.)
        val segments = uri.pathSegments
        val parent = if (segments.size >= 4 && segments[2] == "document") DocumentsContract.getDocumentId(uri)
        else DocumentsContract.getTreeDocumentId(uri)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(uri, parent)
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        val entries = ArrayList<FsEntry>()
        resolver.query(children, columns, null, null, null)?.use { rows ->
            while (rows.moveToNext()) {
                val id = rows.getString(0)
                val isDirectory = rows.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR
                val child = DocumentsContract.buildDocumentUriUsingTree(uri, id)
                entries += FsEntry(rows.getString(1) ?: id, child.toString(), isDirectory)
            }
        }
        entries.sortedForListing()
    }

    override suspend fun read(path: String): String = withContext(Dispatchers.IO) {
        val stream = resolver.openInputStream(Uri.parse(path)) ?: error("Cannot open $path")
        stream.use { it.readBytes().decodeToString() }
    }

    override suspend fun write(path: String, text: String) {
        withContext(Dispatchers.IO) {
            // "wt" truncates; plain "w" leaves the old end of a longer file behind on some providers.
            val stream = resolver.openOutputStream(Uri.parse(path), "wt") ?: error("Cannot write $path")
            stream.use { it.write(text.encodeToByteArray()) }
        }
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

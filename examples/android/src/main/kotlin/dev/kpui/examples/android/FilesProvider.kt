package dev.kpui.examples.android

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException

/**
 * Hands a file of the shared storage to another app (Files, W4): `content://<package>.files/<path>`,
 * read-only, to apps given the permission for that one URI. Not exported: no app reads through
 * it unless Files granted it the file. A `file://` URI would be refused by Android since 7.
 */
class FilesProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    private fun fileOf(uri: Uri): File {
        val root = Environment.getExternalStorageDirectory().canonicalFile
        val path = uri.path?.removePrefix("/") ?: throw FileNotFoundException("No path")
        val file = File(root, path).canonicalFile
        // A path with ".." must not lead out of the storage.
        if (!file.path.startsWith(root.path + File.separator) || !file.isFile) throw FileNotFoundException(path)
        return file
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("Files are shared to read")
        return ParcelFileDescriptor.open(fileOf(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val file = fileOf(uri)
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val row = columns.map {
            when (it) {
                OpenableColumns.DISPLAY_NAME -> file.name
                OpenableColumns.SIZE -> file.length()
                else -> null
            }
        }
        return MatrixCursor(columns, 1).apply { addRow(row) }
    }

    override fun getType(uri: Uri): String = mimeOf(uri.lastPathSegment.orEmpty())

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        /** The URI of the file at [path] of the shared storage. */
        fun uriOf(context: Context, path: String): Uri {
            val builder = Uri.Builder().scheme("content").authority("${context.packageName}.files")
            for (part in path.split('/')) builder.appendPath(part)
            return builder.build()
        }

        /** The type of a file called [name], `application/octet-stream` when unknown. */
        fun mimeOf(name: String): String {
            val ext = name.substringAfterLast('.', "").lowercase()
            return when (ext) {
                "md" -> "text/markdown"
                "kt", "log" -> "text/plain"
                // SQLite's registered type, so that the database client offers itself for these.
                "db", "sqlite", "sqlite3" -> "application/vnd.sqlite3"
                // Android's own table does not know these on every version; the animation viewer opens them.
                "glb" -> "model/gltf-binary"
                "gltf" -> "model/gltf+json"
                "lottie" -> "application/zip+dotlottie"
                "apk" -> "application/vnd.android.package-archive"
                else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
            }
        }
    }
}

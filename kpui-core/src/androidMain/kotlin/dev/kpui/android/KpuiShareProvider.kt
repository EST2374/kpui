package dev.kpui.android

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException

/**
 * Hands a file the share of [dev.kpui.Window.shareFiles] staged into the cache to the app the
 * user sends it to: `content://<package>.kpui-share/<token>/<name>`, read-only, to apps given
 * the permission for that one URI. Not exported: no app reads through it unless the share
 * granted it the file. A `file://` URI would be refused by Android since version 7.
 */
class KpuiShareProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    private fun fileOf(uri: Uri): File {
        val segments = uri.pathSegments
        val context = context ?: throw FileNotFoundException("No context")
        if (segments.size != 2) throw FileNotFoundException(uri.toString())
        val root = File(context.cacheDir, STAGED).canonicalFile
        val file = File(File(root, segments[0]), segments[1]).canonicalFile
        // A token or a name with ".." must not lead out of the staged folder.
        if (!file.path.startsWith(root.path + File.separator) || !file.isFile) throw FileNotFoundException(uri.toString())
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

    override fun getType(uri: Uri): String = mimeOf(fileOf(uri).name)

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    internal companion object {
        /** The URI a share hands out for [name] in the staged folder [token]. */
        fun uriOf(context: Context, token: String, name: String): Uri =
            Uri.Builder()
                .scheme("content")
                .authority("${context.packageName}.kpui-share")
                .appendPath(token)
                .appendPath(name)
                .build()
    }
}

/** The MIME type a file's [name] suggests, `application/octet-stream` where none is known. */
internal fun mimeOf(name: String): String =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
        ?: "application/octet-stream"

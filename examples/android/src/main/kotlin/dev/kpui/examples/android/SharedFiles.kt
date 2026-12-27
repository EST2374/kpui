package dev.kpui.examples.android

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import dev.kpui.PickedFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException

/** The files that another app shares with [intent], one or several. */
@Suppress("DEPRECATION")
fun sharedFiles(intent: Intent): List<Uri> = when {
    intent.action == Intent.ACTION_SEND_MULTIPLE && Build.VERSION.SDK_INT >= 33 -> intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
    intent.action == Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
    intent.action != Intent.ACTION_SEND -> emptyList()
    Build.VERSION.SDK_INT >= 33 -> listOfNotNull(intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
    else -> listOfNotNull(intent.getParcelableExtra(Intent.EXTRA_STREAM))
}

/**
 * Whether [uri] is somebody else's to give. The path of a file, or this app's own provider, would
 * have the app read for another one what only it may read, and send it on.
 */
fun Context.isGiven(uri: Uri): Boolean =
    uri.scheme == ContentResolver.SCHEME_CONTENT && uri.authority?.substringAfterLast('@')?.startsWith(packageName) == false

/** [uri] as the system's picker answers with a file (FEEDBACK.md, 234). */
fun Context.picked(uri: Uri): PickedFile {
    var name: String? = null
    var size: Long? = null
    try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                name = cursor.getString(0)
                if (!cursor.isNull(1)) size = cursor.getLong(1)
            }
        }
    } catch (e: Exception) {
        // A provider that tells nothing, or a grant that ran out: reading the file says so.
    }
    return PickedFile(name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "File", size, contentResolver.getType(uri)) {
        withContext(Dispatchers.IO) {
            contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw FileNotFoundException(uri.toString())
        }
    }
}

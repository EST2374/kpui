package dev.kpui.examples.android

import android.app.Activity
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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

/** The files that [intent] has in its clip data, where some apps put what they share and nothing else. */
internal fun clippedFiles(intent: Intent): List<Uri> =
    intent.clipData?.let { clip -> (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri } }.orEmpty()

/**
 * Those of the [shared] files of [intent] that the app which sent it may hand over; the user is
 * told when one is left out. [again] says that the intent came to `onNewIntent`.
 */
internal fun Activity.givenFiles(intent: Intent, again: Boolean = false, shared: List<Uri> = sharedFiles(intent)): List<Uri> {
    if (shared.isEmpty()) return shared
    val given = shared.filter { isGiven(it, senderMayRead(it, again)) }
    if (given.size < shared.size) tell(this, "A shared file was not taken: the other app has no access to it itself")
    return given
}

/**
 * Whether the app that sent the activity its intent may read [uri] itself, as Android saw it when
 * the intent was sent; `null` before Android 15, which does not tell.
 */
private fun Activity.senderMayRead(uri: Uri, again: Boolean): Boolean? {
    if (Build.VERSION.SDK_INT < 35) return null
    // Android refuses to answer for an address that did not come with the intent as one to read,
    // and for one that this app may not read either: neither was given.
    return runCatching {
        val sender = if (again) currentCaller else initialCaller
        sender?.checkContentUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)
}

/**
 * Whether the app that shares [uri] may give it: [senderMayRead] where Android knows whether it
 * could read the address itself. This app reads messages, contacts and the whole library; what it
 * was sent and then keeps or sends on must not be more than the sender had. Without Android's
 * answer the address must at least be another app's ([isGiven]).
 */
internal fun Context.isGiven(uri: Uri, senderMayRead: Boolean?): Boolean = when (senderMayRead) {
    null -> isGiven(uri)
    // This app's own provider too: one of its apps shares with another, as Files does with the notes.
    else -> uri.scheme == ContentResolver.SCHEME_CONTENT && senderMayRead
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

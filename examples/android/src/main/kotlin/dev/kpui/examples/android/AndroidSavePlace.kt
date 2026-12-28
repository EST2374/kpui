package dev.kpui.examples.android

import android.content.Context
import android.content.Intent
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import dev.kpui.Window
import dev.kpui.android.ActivityResultRequest
import dev.kpui.backend.SavePlace
import java.io.FileNotFoundException
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Keeps a download where the user says in the system's own dialog (`ACTION_CREATE_DOCUMENT`: the
 * phone's storage, a stick, a cloud app), which needs no permission.
 */
class AndroidSavePlace(private val context: Context) : SavePlace {
    override suspend fun save(window: Window, name: String, write: suspend (OutputStream) -> Unit): Boolean {
        val pick = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(typeOf(name))
            .putExtra(Intent.EXTRA_TITLE, name)
        val result = window.ask(ActivityResultRequest(pick))
        val uri = result.data?.data?.takeIf { result.ok } ?: return false
        val resolver = context.contentResolver
        var whole = false
        try {
            // "wt" truncates: a file picked to be written over does not keep the end of the old one.
            val out = withContext(Dispatchers.IO) { resolver.openOutputStream(uri, "wt") } ?: throw FileNotFoundException(name)
            try {
                write(out)
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { out.close() }
            }
            whole = true
        } finally {
            // The dialog made the file before anything was in it. Not every cloud app lets one be deleted.
            if (!whole) withContext(NonCancellable + Dispatchers.IO) { runCatching { DocumentsContract.deleteDocument(resolver, uri) } }
        }
        return true
    }

    // A name whose ending doesn't belong to the type gets a second one from the system: "plan.pdf.zip".
    private fun typeOf(name: String): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
}

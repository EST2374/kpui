package dev.kpui.examples.android

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import dev.kpui.android.ActivityResult
import dev.kpui.android.ActivityResultRequest
import dev.kpui.android.KpuiView
import dev.kpui.examples.apps.messages.Attachment
import dev.kpui.examples.apps.messages.MessagePictures

/**
 * The messages app's attachments on Android (S4): the system's photo picker for pictures and
 * videos, which needs no permission and grants the app the ones picked, the document picker for
 * any other file, and kpui Photos' viewer for a picture or a video of a message.
 */
class AndroidMessagePictures(private val activity: Activity, private val view: () -> KpuiView) : MessagePictures {
    override suspend fun pick(max: Int): List<Attachment> {
        val intent = if (Build.VERSION.SDK_INT >= 33) {
            // Without a type the photo picker offers pictures and videos alike, as one pick.
            Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                // One picture is the picker's default; more must be asked for, up to its limit.
                val most = minOf(max, MediaStore.getPickImagesMaxLimit())
                if (most > 1) putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, most)
            }
        } else {
            // A type is one MIME type; several are a list beside the widest of them.
            Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, max > 1)
        }
        return picked(view().ask(ActivityResultRequest(intent)), max)
    }

    /** Any other file, from the document picker (a recording is made, not picked). */
    override suspend fun pickFiles(max: Int): List<Attachment> {
        val intent = Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, max > 1)
        return picked(view().ask(ActivityResultRequest(intent)), max)
    }

    private fun picked(result: ActivityResult, max: Int): List<Attachment> {
        val data = result.data ?: return emptyList()
        if (!result.ok) return emptyList()
        val uris = ArrayList<Uri>()
        data.clipData?.let { clip -> for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris += it } }
        if (uris.isEmpty()) data.data?.let { uris += it }
        return uris.take(max).map(::attachment)
    }

    // What the provider says of [uri]: its type, its name and its size, which the composer
    // weighs against what one MMS takes before the user writes the rest.
    private fun attachment(uri: Uri): Attachment {
        val resolver = activity.contentResolver
        val type = resolver.getType(uri) ?: "application/octet-stream"
        var name = ""
        var size = -1L
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    if (!c.isNull(0)) name = c.getString(0)
                    if (!c.isNull(1)) size = c.getLong(1)
                }
            }
        } catch (e: RuntimeException) {
            // A provider that does not say: the transport still checks when it sends.
        }
        return Attachment(uri.toString(), type, name, size)
    }

    override fun show(key: String) {
        val uri = if (key.startsWith("part:")) Uri.parse("content://mms/part/" + key.removePrefix("part:")) else Uri.parse(key)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, activity.contentResolver.getType(uri) ?: "image/*")
            .setClass(activity, PhotoViewerActivity::class.java)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            activity.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            // The viewer is part of this app; a build without it shows nothing.
        } catch (e: SecurityException) {
            // A picture whose access went (the picker's grant ends with the process).
        }
    }
}

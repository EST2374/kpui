package dev.kpui.examples.android

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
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
            Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                // Pictures and videos, as one pick: the compound type is what the picker takes.
                type = "image/* video/*"
                // One picture is the picker's default; more must be asked for, up to its limit.
                val most = minOf(max, MediaStore.getPickImagesMaxLimit())
                if (most > 1) putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, most)
            }
        } else {
            Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, max > 1)
        }
        val result = try {
            view().ask(ActivityResultRequest(intent))
        } catch (e: IllegalArgumentException) {
            // A picker that does not take the compound type: pictures only.
            view().ask(ActivityResultRequest(intent.cloneFilter().apply { type = "image/*" }))
        }
        return picked(result, max)
    }

    /** Any other file, from the document picker (a recording is made, not picked). */
    suspend fun pickFile(max: Int): List<Attachment> {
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
        return uris.take(max).map { Attachment(it.toString(), activity.contentResolver.getType(it) ?: "application/octet-stream") }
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

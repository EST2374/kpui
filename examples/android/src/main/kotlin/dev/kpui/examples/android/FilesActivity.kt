package dev.kpui.examples.android

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.media.ThumbnailUtils
import android.os.CancellationSignal
import android.util.Size
import dev.kpui.Image
import dev.kpui.ImageRequest
import dev.kpui.Kpui
import dev.kpui.android.ContentImage
import dev.kpui.examples.apps.files.FileKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.files.DiskFiles
import dev.kpui.examples.apps.files.FileItem
import dev.kpui.examples.apps.files.FilesModel
import dev.kpui.examples.apps.files.FilesPlatform
import dev.kpui.examples.apps.files.FilesView

/**
 * The files of APPS-ROADMAP.md (W4): the phone's shared storage, read and written as files once
 * the user allows access to all of them (Android 11 and later ask for it on a settings page of
 * its own; earlier versions with the storage permissions). Files go to other apps through
 * [FilesProvider], each with a read permission of its own.
 */
class FilesActivity : Activity() {
    private val root by lazy { Environment.getExternalStorageDirectory() }

    private val model by lazy {
        FilesModel(
            DiskFiles(root, pictures = { file, kind ->
                when {
                    Build.VERSION.SDK_INT >= 29 -> FileThumbnail(file, video = kind == FileKind.Video)
                    kind == FileKind.Image -> ContentImage(this, Uri.fromFile(file))
                    else -> null
                }
            }),
            Kpui.settings("files"),
            AndroidDates(this),
            object : FilesPlatform {
                override fun hasAccess(): Boolean =
                    if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
                    else checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

                override fun askAccess() {
                    if (Build.VERSION.SDK_INT >= 30) {
                        val page = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
                        // Some phones have only the list of all apps with the access.
                        startOrTell(
                            this@FilesActivity, "This phone does not show the page. Look for “all files access” in its settings",
                            page, Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
                        )
                    } else {
                        requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), ASK)
                    }
                }

                override fun open(item: FileItem): Boolean {
                    val uri = FilesProvider.uriOf(this@FilesActivity, item.path)
                    val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, FilesProvider.mimeOf(item.name))
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    // Where this app's own database client is what opens the file, it is started
                    // by the name that only this app can use, under which it changes the file
                    // where it lies. Started like any other app, it works on a copy.
                    val opener = packageManager.resolveActivity(view, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
                    if (opener?.packageName == packageName && opener.name == DatabaseActivity::class.java.name) {
                        view.setClassName(this@FilesActivity, DatabaseActivity.IN_PLACE)
                    }
                    return try {
                        startActivity(view)
                        true
                    } catch (e: ActivityNotFoundException) {
                        false
                    } catch (e: SecurityException) {
                        // An app that answers the kind of file but keeps the door shut to others.
                        false
                    }
                }

                override val canShare: Boolean get() = true

                override fun share(items: List<FileItem>) {
                    val uris = ArrayList(items.map { FilesProvider.uriOf(this@FilesActivity, it.path) })
                    val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
                    else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                    send.type = items.map { FilesProvider.mimeOf(it.name) }.distinct().singleOrNull() ?: "*/*"
                    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    // The share sheet grants and previews what the clip data carries too.
                    send.clipData = ClipData.newRawUri("", uris[0]).apply { for (u in uris.drop(1)) addItem(ClipData.Item(u)) }
                    startOrTell(this@FilesActivity, "No app on this device takes files", Intent.createChooser(send, null))
                }
            },
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val view = setKpuiContent { FilesView(model) }
        // The screens come back after Android dropped the activity in the background.
        view.keepState("screens", model.stateSaver())
        model.start()
    }

    // The user may have allowed access, or changed files in another app, meanwhile.
    override fun onResume() {
        super.onResume()
        model.checkAccess()
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode == ASK) model.checkAccess()
    }

    override fun onDestroy() {
        model.release()
        super.onDestroy()
    }

    private companion object {
        const val ASK = 41
    }
}

/**
 * The system's thumbnail of a photo or a video on the storage (Android 10 and later), as
 * Samsung's My Files shows them: a photo's EXIF thumbnail where it is large enough, else the
 * photo decoded small and upright; a video's frame.
 */
private class FileThumbnail(val file: File, val video: Boolean) : ImageRequest() {
    override val key: Any = "file-thumb:" + file.path

    override suspend fun load(width: Int, height: Int): Image? {
        if (Build.VERSION.SDK_INT < 29) return null
        val signal = CancellationSignal()
        // A row scrolled away stops the decoder too, not only the coroutine that waits for it.
        val job = coroutineContext[Job]
        val handle = job?.invokeOnCompletion { if (job.isCancelled) signal.cancel() }
        try {
            val size = Size(width.coerceAtLeast(1), height.coerceAtLeast(1))
            val bitmap = withContext(Dispatchers.IO) {
                try {
                    if (video) ThumbnailUtils.createVideoThumbnail(file, size, signal)
                    else ThumbnailUtils.createImageThumbnail(file, size, signal)
                } catch (e: IOException) {
                    // Not a picture Android reads, or a video without frames.
                    null
                }
            }
            return bitmap?.let { Image(it.width, it.height, it) }
        } finally {
            handle?.dispose()
        }
    }
}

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
import dev.kpui.Kpui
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
            DiskFiles(root),
            Kpui.settings("files"),
            AndroidDates(this),
            object : FilesPlatform {
                override fun hasAccess(): Boolean =
                    if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
                    else checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

                override fun askAccess() {
                    if (Build.VERSION.SDK_INT >= 30) {
                        val page = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
                        try {
                            startActivity(page)
                        } catch (e: ActivityNotFoundException) {
                            // Some phones have only the list of all apps with the access.
                            startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                        }
                    } else {
                        requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), ASK)
                    }
                }

                override fun open(item: FileItem): Boolean {
                    val uri = FilesProvider.uriOf(this@FilesActivity, item.path)
                    val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, FilesProvider.mimeOf(item.name))
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    return try {
                        startActivity(view)
                        true
                    } catch (e: ActivityNotFoundException) {
                        false
                    }
                }

                override fun share(items: List<FileItem>) {
                    val uris = ArrayList(items.map { FilesProvider.uriOf(this@FilesActivity, it.path) })
                    val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
                    else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                    send.type = items.map { FilesProvider.mimeOf(it.name) }.distinct().singleOrNull() ?: "*/*"
                    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    // The share sheet grants and previews what the clip data carries too.
                    send.clipData = ClipData.newRawUri("", uris[0]).apply { for (u in uris.drop(1)) addItem(ClipData.Item(u)) }
                    try {
                        startActivity(Intent.createChooser(send, null))
                    } catch (e: ActivityNotFoundException) {
                        // Nothing takes files: there is nothing to share with.
                    }
                }
            },
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setKpuiContent { FilesView(model) }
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

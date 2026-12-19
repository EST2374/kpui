package dev.kpui.examples.android

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import dev.kpui.android.ActivityResultRequest
import dev.kpui.examples.apps.messages.BackupPlatform
import dev.kpui.examples.apps.messages.BackupSink
import dev.kpui.examples.apps.messages.BackupSource
import java.io.FileNotFoundException
import java.io.InputStreamReader
import java.io.OutputStreamWriter

/**
 * The backups of the messages app (S7) on Android: a backup is saved where the user says in the
 * system's document picker (`ACTION_CREATE_DOCUMENT`: the phone's storage, a USB stick, a
 * cloud drive that offers itself there), and restored from a file picked the same way
 * (`ACTION_OPEN_DOCUMENT`). Both are streamed, so a backup with years of pictures never sits in
 * memory whole. The system's page of default apps is where the user switches back.
 */
class AndroidMessageBackups(private val activity: Activity, private val asker: AndroidAsker) : BackupPlatform {
    override suspend fun create(name: String, type: String): BackupSink? {
        val pick = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(type)
            .putExtra(Intent.EXTRA_TITLE, name)
        val result = asker.ask(ActivityResultRequest(pick))
        val uri = result.data?.data?.takeIf { result.ok } ?: return null
        // "wt" truncates: a file picked to be written over does not keep the end of the old one.
        val out = activity.contentResolver.openOutputStream(uri, "wt") ?: throw FileNotFoundException("The file cannot be written")
        val writer = OutputStreamWriter(out.buffered(), Charsets.UTF_8)
        return object : BackupSink {
            override fun write(text: String) = writer.write(text)
            override fun close() = writer.close()
        }
    }

    override suspend fun open(): BackupSource? {
        // Backups come as XML, but drives and mail often hand them out as something else.
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("text/xml", "application/xml", "application/octet-stream", "text/plain"))
        val result = asker.ask(ActivityResultRequest(pick))
        val uri = result.data?.data?.takeIf { result.ok } ?: return null
        val input = activity.contentResolver.openInputStream(uri) ?: throw FileNotFoundException("The file cannot be read")
        val reader = InputStreamReader(input.buffered(), Charsets.UTF_8)
        return object : BackupSource {
            override fun read(buffer: CharArray): Int = reader.read(buffer)
            override fun close() = reader.close()
        }
    }

    override fun openDefaultApps() {
        try {
            activity.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        } catch (e: ActivityNotFoundException) {
            // A phone without that page: the settings' start, where "Apps" leads to it.
            try {
                activity.startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (e: ActivityNotFoundException) {
                // No settings app at all: nothing to open.
            }
        } catch (e: SecurityException) {
            // Refused by the system: the button does nothing rather than end the app.
        }
    }
}

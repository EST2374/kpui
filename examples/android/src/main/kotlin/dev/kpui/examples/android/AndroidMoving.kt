package dev.kpui.examples.android

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import dev.kpui.Window
import dev.kpui.android.ActivityResultRequest
import dev.kpui.examples.apps.MovedFiles
import dev.kpui.examples.apps.MovedLayout
import dev.kpui.examples.apps.Moving
import dev.kpui.examples.apps.calendar.SubscribedCalendars
import dev.kpui.examples.apps.launcher.LauncherLayout
import dev.kpui.examples.apps.launcher.movedLayout
import dev.kpui.examples.platform.JavaFolder
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The move from the test build to the released apps (UPDATES-ROADMAP.md, R4) on Android: a store
 * is a `SharedPreferences` file, under the name `Kpui.settings` and the launcher use for it, and the
 * notes and the calendars from the web are files.
 */
class AndroidMoving(private val context: Context) : Moving.Host {
    private fun preferences(name: String) = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    override fun read(name: String): Map<String, Any> =
        preferences(name).all.mapNotNull { (key, value) -> value?.let { key to it } }.toMap()

    // commit, not apply: the process ends right after, before a write in the background is done.
    @SuppressLint("ApplySharedPref")
    override fun replace(name: String, values: Map<String, Any>) {
        val editor = preferences(name).edit().clear()
        for ((key, value) in values) when (value) {
            is String -> editor.putString(key, value)
            is Boolean -> editor.putBoolean(key, value)
            is Int -> editor.putInt(key, value)
            is Long -> editor.putLong(key, value)
            is Float -> editor.putFloat(key, value)
        }
        editor.commit()
    }

    // Where NotesActivity and OwnCalendars keep them.
    override fun files(name: String): MovedFiles? = when (name) {
        "notes" -> MovedFiles.notes(JavaFolder(File(context.filesDir, "notes")))
        "calendar" -> MovedFiles.webCalendars(JavaFolder(File(context.filesDir, "calendars/${SubscribedCalendars.FOLDER}")))
        else -> null
    }

    override fun layout(text: String?, installed: (String) -> Boolean): MovedLayout? = movedLayout(text, installed)

    override fun layoutWithoutPin(text: String): String = LauncherLayout.withoutPin(text)

    override fun installed(id: String): Boolean = try {
        val screen = ComponentName.unflattenFromString(id)
        if (screen != null) context.packageManager.getActivityInfo(screen, 0) else context.packageManager.getPackageInfo(id, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    override suspend fun save(window: Window, name: String, text: String): Boolean {
        val pick = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TITLE, name)
        val result = window.ask(ActivityResultRequest(pick))
        val uri = result.data?.data?.takeIf { result.ok } ?: return false
        withContext(Dispatchers.IO) {
            // "wt" truncates: a file picked to be written over does not keep the end of the old one.
            val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw FileNotFoundException(name)
            out.use { it.write(text.encodeToByteArray()) }
        }
        return true
    }

    override fun restart() {
        // Models and Kpui.settings keep what they read when they were made. A new process reads
        // it all again; a home app would be started again by the system anyway.
        val start = context.packageManager.getLaunchIntentForPackage(context.packageName)?.component
        if (start != null) context.startActivity(Intent.makeRestartActivityTask(start))
        Runtime.getRuntime().exit(0)
    }

    companion object {
        /** The store of the released app [id] (`dev.kpui.photos`), or `null` for one that has none to take over. */
        fun storeOf(id: String): String? = when (val app = id.removePrefix("dev.kpui.").removeSuffix(".dev")) {
            "photos" -> "gallery"
            else -> app.takeIf { it in Moving.STORES }
        }
    }
}

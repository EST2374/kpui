package dev.kpui.examples.keyboard.android

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import dev.kpui.examples.keyboard.KeyboardLook
import kotlin.concurrent.thread

/**
 * Asks kpui's apps for the shape and the colour picked under "Shape and colour" and passes them to
 * [look], again whenever they change. Those with that page answer through their `LookProvider`: the
 * example app and the released launcher. Where neither is installed the keys keep their look.
 */
internal class AppsLook(context: Context, private val look: KeyboardLook) {
    private val resolver = context.applicationContext.contentResolver
    private val main = Handler(Looper.getMainLooper())
    private val watched = mutableSetOf<String>()

    private class Picked(val shape: String?, val color: String?)

    private val changes = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) = ask()
    }

    /** Asks now, away from the UI thread since it may start the app that answers. Called on the UI thread. */
    fun ask() {
        // Android refuses to watch an app that is not there, which may have come since the last time.
        for (app in APPS) if (app !in watched) {
            runCatching { resolver.registerContentObserver(address(app), false, changes) }.onSuccess { watched += app }
        }
        thread(name = "kpui look") {
            val answers = APPS.mapNotNull(::askApp)
            // Whoever has both apps may have picked something in either.
            val picked = answers.firstOrNull { it.shape != null || it.color != null } ?: answers.firstOrNull() ?: return@thread
            main.post { look.appsChose(picked.shape, picked.color) }
        }
    }

    private fun askApp(app: String): Picked? = runCatching {
        // Unstable: should the app end while it answers, Android would end the keyboard with it otherwise.
        resolver.acquireUnstableContentProviderClient(address(app))?.use { client ->
            client.query(address(app), null, null, null, null)?.use { row ->
                if (row.moveToFirst()) Picked(shape = row.getString(0), color = row.getString(1)) else null
            }
        }
    }.getOrNull()

    private fun address(app: String): Uri = Uri.parse("content://$app.look")

    private companion object {
        // Each is under `queries` in the manifest as well.
        val APPS = listOf("dev.kpui.examples.gallery", "dev.kpui.launcher")
    }
}

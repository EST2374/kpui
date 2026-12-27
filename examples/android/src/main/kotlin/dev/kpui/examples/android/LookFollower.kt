package dev.kpui.examples.android

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.database.ContentObserver
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.RemoteException
import android.util.Log
import dev.kpui.Kpui
import dev.kpui.examples.android.shared.R
import dev.kpui.examples.apps.AppLook
import dev.kpui.examples.apps.FollowedLook
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Lets an app that is released alone look as the user has the other kpui apps ([FollowedLook]):
 * asks the [LookProvider] of the launcher or of the APK with all apps, once at the start and again
 * whenever the look changes there. In the background, since the answer may have to start that
 * app's process; the app shows itself in the look it had last until then.
 */
internal class LookFollower private constructor(context: Context) {
    val look = FollowedLook(Kpui.settings(AppLook.STORE))

    private val resolver: ContentResolver = context.contentResolver
    private val main = Handler(Looper.getMainLooper())

    // One thread, so that a later answer never arrives before an earlier one; it ends when idle.
    private val background = ThreadPoolExecutor(1, 1, 5, TimeUnit.SECONDS, LinkedBlockingQueue()).apply { allowCoreThreadTimeOut(true) }
    private val watched = HashSet<Uri>()

    private val observer = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) = ask()
    }

    init {
        ask()
        background.execute { offerPage(context) }
    }

    /** Asks now, and watches those that came to the phone since the last time. */
    fun ask() {
        for (address in OTHERS) if (address !in watched) {
            try {
                resolver.registerContentObserver(address, false, observer)
                watched += address
            } catch (e: SecurityException) {
                // How Android says that there is no such app.
            }
        }
        background.execute {
            // Where something was picked counts before one that is as designed.
            val answers = OTHERS.mapNotNull { askOtherApp(resolver, it) }
            val answer = answers.firstOrNull { it.isNotEmpty() } ?: answers.firstOrNull()
            main.post { look.heard(answer) }
        }
    }

    /** Puts the page into the menu of the app's icon, once: Android keeps it there. */
    private fun offerPage(context: Context) {
        if (Build.VERSION.SDK_INT < 25) return
        val shortcuts = context.getSystemService(ShortcutManager::class.java) ?: return
        try {
            if (shortcuts.dynamicShortcuts.any { it.id == PAGE }) return
            shortcuts.addDynamicShortcuts(
                listOf(
                    ShortcutInfo.Builder(context, PAGE)
                        .setShortLabel(context.getString(R.string.look_name))
                        .setIcon(Icon.createWithResource(context, R.drawable.ic_shortcut_look))
                        .setIntent(Intent(context, LookActivity::class.java).setAction(Intent.ACTION_VIEW))
                        .build(),
                ),
            )
        } catch (e: IllegalStateException) {
            // The user has not unlocked the phone since it started; the next start does it.
            Log.w(TAG, "No shortcut to the look yet", e)
        }
    }

    companion object {
        private const val TAG = "KpuiLook"
        private const val PAGE = "look"

        // The manifest of examples/released-apps names the same two under `queries`.
        // The keyboard asks them in the same order.
        private val OTHERS = listOf("dev.kpui.examples.gallery.look", "dev.kpui.launcher.look").map { Uri.parse("content://$it") }

        /** This process's, or null in an APK that is asked itself. */
        var current: LookFollower? = null
            private set

        /** Follows the others, unless this APK has the provider itself and is the one they follow. */
        fun start(context: Context) {
            if (current != null || context.packageManager.resolveContentProvider("${context.packageName}.look", 0) != null) return
            current = LookFollower(context.applicationContext)
        }
    }
}

/**
 * The one row that the provider of another kpui app has at [address], without its empty columns; `null`
 * when it does not answer. Waits for that app's process, so not for the main thread.
 */
internal fun askOtherApp(resolver: ContentResolver, address: Uri): Map<String, String>? = try {
    // Unstable: the end of the other app's process must not end this one with it.
    resolver.acquireUnstableContentProviderClient(address)?.let { client ->
        try {
            client.query(address, null, null, null, null)?.use { row ->
                if (!row.moveToFirst()) null
                else (0 until row.columnCount).filter { !row.isNull(it) }.associate { row.getColumnName(it) to row.getString(it) }
            }
        } finally {
            client.close()
        }
    }
} catch (e: RemoteException) {
    Log.w("KpuiApps", "$address went away while asked", e)
    null
} catch (e: RuntimeException) {
    Log.w("KpuiApps", "$address could not be read", e)
    null
}

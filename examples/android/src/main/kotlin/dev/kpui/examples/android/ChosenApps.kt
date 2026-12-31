package dev.kpui.examples.android

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import dev.kpui.Kpui
import dev.kpui.SettingsStore
import dev.kpui.examples.apps.launcher.AppJob
import dev.kpui.examples.apps.launcher.choicesThatCount
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * The apps the user chose on the launcher's page "Your apps", for kpui's other apps: a place in
 * the calendar opens in the maps app that was chosen there. The launcher of this APK keeps them in
 * the settings that all its apps share, also those in a process of their own (the camera); one in
 * a package of its own is asked for them ([refresh], [ChoicesProvider]).
 */
internal object ChosenApps {
    /** Where the launcher of this APK keeps what was chosen, by [AppJob.name]. */
    const val STORE = "your-apps"

    // The launchers there can be beside this app. An app that is released alone sees them by the
    // `queries` it has for their look.
    private val LAUNCHERS = listOf("dev.kpui.launcher", "dev.kpui.examples.gallery")

    // In [heard]: that a launcher of another package is the one that counts.
    private const val FROM_OTHERS = "from-others"

    private val kept get() = Kpui.settings(STORE)
    private val heard get() = Kpui.settings("your-apps-heard")
    private val main = Handler(Looper.getMainLooper())

    // One thread, so that a later answer never arrives before an earlier one; it ends when idle.
    private val background by lazy {
        ThreadPoolExecutor(1, 1, 5, TimeUnit.SECONDS, LinkedBlockingQueue()).apply { allowCoreThreadTimeOut(true) }
    }

    /** Keeps what the launcher says was [chosen]: the ids of the apps by [AppJob.name]. */
    fun keep(chosen: Map<String, String>) = write(kept, chosen)

    /** The activity the user chose for [job], or `null` where they never chose: then an app does what it did before. */
    fun of(job: AppJob): ComponentName? {
        val store = if (heard[FROM_OTHERS] != null) heard else kept
        return store[job.name]?.let { ComponentName.unflattenFromString(it) }
    }

    /**
     * Asks kpui's launcher in a package of its own, where there is one, for what was chosen there.
     * For an app that opens others, whenever it comes to the front, since the user may just have
     * been in the launcher. In the background: the answer may have to start the launcher's process.
     */
    fun refresh(context: Context) {
        val app = context.applicationContext
        background.execute {
            val there = launchersBeside(app)
            val answers = there.mapNotNull { name -> askOtherApp(app.contentResolver, Uri.parse("content://$name.apps"))?.let { name to it } }.toMap()
            // Installed, but in the middle of its update: what was heard last still holds.
            if (there.isNotEmpty() && answers.isEmpty()) return@execute
            val home = app.packageManager
                .resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName
            main.post {
                val others = choicesThatCount(read(kept), app.packageName, answers, home)
                write(heard, others.orEmpty())
                heard[FROM_OTHERS] = if (others != null) "yes" else null
            }
        }
    }

    /**
     * The kpui launchers there are beside [app], by package. A name in the manifest is anybody's to
     * write, so only one that is signed as this app is counts, as the launcher holds it with those
     * that ask: its answer decides where an address or a photo opens.
     */
    internal fun launchersBeside(app: Context): List<String> = LAUNCHERS.filter { name ->
        val provider = if (name == app.packageName) null else app.packageManager.resolveContentProvider("$name.apps", 0)
        provider != null && app.packageManager.checkSignatures(app.packageName, provider.packageName) == PackageManager.SIGNATURE_MATCH
    }

    /**
     * Opens [intent] in the app chosen for [job]. Where none was chosen, or it is gone or does not
     * answer this (not every calendar takes a new event from outside), in kpui's: [own], or where
     * this APK does not have that, the released app. Without either, in whatever answers. Says
     * whether anything did.
     */
    fun open(context: Context, intent: Intent, job: AppJob?, own: Class<out Activity>? = null): Boolean {
        val chosen = job?.let(::of)?.packageName
        // Tried, not asked: since Android 11 an app cannot see all that would answer.
        return (chosen != null && start(context, Intent(intent).setPackage(chosen))) ||
            (own != null && start(context, Intent(intent).setClass(context, own))) ||
            (own != null && RELEASED_APPS[job]?.let { start(context, Intent(intent).setPackage(it)) } == true) ||
            start(context, intent)
    }

    private fun start(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        false
    } catch (e: SecurityException) {
        false
    }

    private fun read(store: SettingsStore): Map<String, String> =
        AppJob.entries.mapNotNull { job -> store[job.name]?.let { job.name to it } }.toMap()

    private fun write(store: SettingsStore, chosen: Map<String, String>) {
        for (job in AppJob.entries) if (store[job.name] != chosen[job.name]) store[job.name] = chosen[job.name]
    }
}

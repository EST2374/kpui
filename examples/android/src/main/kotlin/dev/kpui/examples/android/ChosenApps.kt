package dev.kpui.examples.android

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import dev.kpui.Kpui
import dev.kpui.examples.apps.launcher.AppJob

/**
 * The apps the user chose on the launcher's page "Your apps", for kpui's other apps: a place in
 * the calendar opens in the maps app that was chosen there. Kept in the settings that all apps
 * of the APK share, also those in a process of their own (the camera).
 */
internal object ChosenApps {
    private val kept get() = Kpui.settings("your-apps")

    /** Keeps what the launcher says was [chosen]: the ids of the apps by [AppJob.name]. */
    fun keep(chosen: Map<String, String>) {
        for (job in AppJob.entries) kept[job.name] = chosen[job.name]
    }

    /** The activity the user chose for [job], or `null` where they never chose: then an app does what it did before. */
    fun of(job: AppJob): ComponentName? = kept[job.name]?.let { ComponentName.unflattenFromString(it) }

    /**
     * [intent] for the app chosen for [job], or `null` when none was chosen, or it is gone or
     * does not answer this: not every calendar takes a new event from outside.
     */
    fun made(intent: Intent, job: AppJob, context: Context): Intent? {
        val out = Intent(intent).setPackage(of(job)?.packageName ?: return null)
        return out.takeIf { context.packageManager.resolveActivity(it, PackageManager.MATCH_DEFAULT_ONLY) != null }
    }
}

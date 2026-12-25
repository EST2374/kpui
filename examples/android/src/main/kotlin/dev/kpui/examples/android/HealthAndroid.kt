package dev.kpui.examples.android

import android.app.AppOpsManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import dev.kpui.Kpui
import dev.kpui.examples.apps.health.HealthModel
import dev.kpui.examples.apps.health.HealthPlatform
import dev.kpui.examples.apps.health.UseEvent
import dev.kpui.examples.apps.health.UseKind
import dev.kpui.examples.apps.health.UsedApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What kpui Health (APPS-ROADMAP.md, W13) shares in its process: one [HealthModel] around the one of [Steps]. */
object Health {
    private var made: HealthModel? = null

    /** The model of the process, made for [context] the first time. */
    fun of(context: Context): HealthModel = made ?: HealthModel(
        Steps.of(context), Kpui.settings("health"), AndroidHealthPlatform(context.applicationContext),
    ).also { made = it }
}

/** The user's leave to read how the phone is used, which kpui Settings and kpui Health share. */
object UsageAccess {
    /** Whether kpui has it. It is an app op, not a permission: the switch on Android's page sets the op. */
    fun allowed(context: Context): Boolean = quiet {
        val ops = context.getSystemService(AppOpsManager::class.java)
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        mode == AppOpsManager.MODE_ALLOWED
    } == true

    /** Android's page with that switch: kpui's own where the phone has one, the list of apps otherwise. */
    fun intent(context: Context): Intent =
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:${context.packageName}"))
            .takeIf { it.resolveActivity(context.packageManager) != null }
            ?: Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
}

/** Android's own record of what was used when, which it keeps for a few days. */
private class AndroidHealthPlatform(private val context: Context) : HealthPlatform {
    override val knowsUse: Boolean get() = true

    override fun useAllowed(): Boolean = UsageAccess.allowed(context)

    override fun askForUse() {
        try {
            context.startActivity(UsageAccess.intent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            // A phone without that page has nobody to ask.
        }
    }

    override suspend fun uses(from: Long, to: Long): List<UseEvent> = withContext(Dispatchers.Default) {
        val found = ArrayList<UseEvent>()
        // Nothing to read while the phone was not unlocked since its start.
        val events = quiet { context.getSystemService(UsageStatsManager::class.java)?.queryEvents(from, to) } ?: return@withContext found
        val event = UsageEvents.Event()
        while (events.getNextEvent(event)) {
            val kind = when (event.eventType) {
                // Called MOVE_TO_FOREGROUND and MOVE_TO_BACKGROUND before Android 10.
                UsageEvents.Event.ACTIVITY_RESUMED -> UseKind.Front
                UsageEvents.Event.ACTIVITY_PAUSED -> UseKind.Left
                UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.DEVICE_SHUTDOWN -> UseKind.Dark
                UsageEvents.Event.KEYGUARD_HIDDEN -> UseKind.Unlocked
                else -> continue
            }
            val page = event.className.orEmpty()
            found += UseEvent(event.timeStamp, kind, name(event.packageName.orEmpty(), page), page)
        }
        found
    }

    // kpui's apps share one package here: each is told apart by its activity.
    private fun name(app: String, page: String): String = if (app == context.packageName && page.isNotEmpty()) "$app/$page" else app

    override suspend fun apps(ids: Set<String>): Map<String, UsedApp> = withContext(Dispatchers.Default) {
        val packages = context.packageManager
        val side = (40 * context.resources.displayMetrics.density).toInt()
        ids.mapNotNull { id ->
            val app = id.substringBefore('/')
            quiet {
                val info = if (app == id) packages.getApplicationInfo(app, 0) else packages.getActivityInfo(ComponentName(app, id.substringAfter('/')), 0)
                id to UsedApp(info.loadLabel(packages).toString(), quiet { info.loadIcon(packages).toImage(side) })
            }
        }.toMap()
    }
}

/**
 * Writes down once a day how the phone was used, since Android forgets it after a few days and
 * nobody opens the app that often. It runs when the phone is awake for something else anyway.
 */
class ScreenTimeJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Health.of(this).readUse().invokeOnCompletion { jobFinished(params, false) }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = false

    companion object {
        private const val ID = 0x535452
        private const val DAY = 86_400_000L

        /** Runs once a day from now on, or not any more. */
        fun plan(context: Context, on: Boolean) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            if (!on) jobs.cancel(ID)
            else if (jobs.getPendingJob(ID) == null) {
                jobs.schedule(JobInfo.Builder(ID, ComponentName(context, ScreenTimeJob::class.java)).setPeriodic(DAY).setPersisted(true).build())
            }
        }
    }
}

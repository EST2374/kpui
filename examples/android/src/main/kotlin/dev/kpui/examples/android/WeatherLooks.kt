package dev.kpui.examples.android

import android.Manifest
import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import dev.kpui.Kpui
import dev.kpui.examples.android.shared.R
import dev.kpui.examples.apps.weather.NoticeChoices
import dev.kpui.examples.apps.weather.NoticePlanner
import dev.kpui.examples.apps.weather.WeatherModel
import dev.kpui.examples.apps.weather.WeatherNotices
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.TimeZone

/**
 * The looks at the weather behind its notifications (`WeatherNotices`), while the app is closed.
 * Android's `JobScheduler` starts them, which costs the battery least: it waits for a network
 * that is there anyway, puts the look together with other apps' work, and holds it back while
 * the phone sleeps deeply, so a notification comes when the phone is next awake, not at the
 * second. Nothing is planned until the user turns a notification on:
 *
 * - for rain and warnings one look in about an hour ([WATCH]), not while the battery is low;
 * - for the day's weather one look at its hour ([DAILY]), planned anew each day.
 *
 * A look fetches the forecast of the place the app shows, and only when the one kept is older
 * than half an hour: the widgets fetch too, and whoever comes first does it for both. While the
 * phone does not let the app show notifications, a look fetches nothing.
 */
object WeatherLooks {
    /** The job that looks through the day, for rain and warnings. */
    const val WATCH = 0x575452

    /** The job that looks at the hour of the day's weather. */
    const val DAILY = 0x575453

    /** The extra of the intent a notification opens the app with: show the weather, whatever page was left. */
    const val SHOW_WEATHER = "dev.kpui.examples.weather.SHOW"

    private const val HOUR = 3_600_000L

    // The part at the end of each hour in which the look through the day may run.
    private const val FLEX = 20 * 60_000L

    // Once more after this long when the day's weather could not be told: no forecast came.
    private const val AGAIN = 20 * 60_000L

    // As long as a look waits for the forecast and the warnings; the services answer in a second or two.
    private const val FETCH_MILLIS = 20_000L

    /** How far the phone's clock is ahead of UTC at [now], in seconds. */
    fun zoneOffset(now: Long): Int = TimeZone.getDefault().getOffset(now) / 1000

    /** The weather's notifications as Android shows them: a tap opens the app. */
    internal fun notifications(context: Context): AppNotifications {
        val app = context.applicationContext
        return AppNotifications(app, WeatherActivity::class.java, smallIcon = R.drawable.ic_weather_notification, open = {
            // To the activity that is there, as a new intent: it shows the weather the notification
            // was about, not the page the app was left on.
            Intent(app, WeatherActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(SHOW_WEATHER, true)
        })
    }

    /** What the app's model plans with: the looks its choices need, and what is turned off leaves the screen. */
    fun planner(context: Context): NoticePlanner {
        val app = context.applicationContext
        return NoticePlanner { choices, gone ->
            if (gone.isNotEmpty()) notifications(app).let { host -> gone.forEach(host::cancel) }
            plan(app, choices)
        }
    }

    /**
     * Plans the looks that [choices] need, or none. Called again it changes nothing for the look
     * through the day. The day's look is put where its hour is now with [anew], after the choices
     * changed and after a look; without it only a look that is missing is planned, as when the
     * app opens and an update may have taken the plans away. [after] says that a look just ended:
     * if the day's weather is still to tell then, no forecast came, and the next try waits a while.
     */
    fun plan(
        context: Context,
        choices: NoticeChoices = WeatherNotices.choices(Kpui.settings("weather")),
        anew: Boolean = true,
        after: Boolean = false,
    ) {
        val jobs = context.getSystemService(JobScheduler::class.java) ?: return
        val job = ComponentName(context, WeatherNoticeJob::class.java)
        if (!choices.watches) {
            jobs.cancel(WATCH)
        } else if (jobs.getPendingJob(WATCH) == null) {
            // In the last third of each hour: two looks are about an hour apart then, where Android
            // could otherwise run one at the end of an hour and the next at the start of the following.
            schedule(context, jobs, JobInfo.Builder(WATCH, job).setPeriodic(HOUR, FLEX).setRequiresBatteryNotLow(true))
        }
        if (!choices.summary) {
            jobs.cancel(DAILY)
            return
        }
        if (!anew && jobs.getPendingJob(DAILY) != null) return
        val now = System.currentTimeMillis()
        // Its hour is now and nothing was told: the look just failed and tries again later, or the
        // user just turned it on or chose this hour, and sees at once what they asked for.
        val until = WeatherNotices.untilSummary(choices, Kpui.settings("weather"), now, zoneOffset(now))
        val wait = if (until > 0) until else if (after) AGAIN else 0L
        schedule(context, jobs, JobInfo.Builder(DAILY, job).setMinimumLatency(wait))
    }

    // A look waits for a network and is there again after the phone was started anew. Android
    // lets an app ask for either only with a permission in its manifest (ACCESS_NETWORK_STATE,
    // RECEIVE_BOOT_COMPLETED) and throws without: an app that lacks one looks all the same, now
    // and then in vain, and turning a switch on never takes it down.
    private fun schedule(context: Context, jobs: JobScheduler, job: JobInfo.Builder) {
        fun has(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        if (has(Manifest.permission.ACCESS_NETWORK_STATE)) job.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
        if (has(Manifest.permission.RECEIVE_BOOT_COMPLETED)) job.setPersisted(true)
        try {
            jobs.schedule(job.build())
        } catch (e: RuntimeException) {
            // What Android refuses for another reason: the widgets' fetches still tell what is due.
        }
    }

    /**
     * Looks at the weather and tells what is due: fetches the forecast of the place the app
     * shows when the one kept is older than half an hour, then posts. Returns without a request
     * when nothing could be told now (rain alone, at night).
     */
    suspend fun look(context: Context) {
        val app = context.applicationContext
        val settings = Kpui.settings("weather")
        val choices = WeatherNotices.choices(settings)
        val now = System.currentTimeMillis()
        if (!choices.any || !allowed(app) || !WeatherNotices.worthALook(choices, settings, now, zoneOffset(now))) return
        val model = WeatherModel(weatherService(), settings, warningService = weatherWarnings())
        try {
            val place = model.place ?: return
            val before = model.forecasts[place.id]?.fetched
            model.refresh(force = false, only = place)
            withTimeoutOrNull(FETCH_MILLIS) {
                while (model.loading.isNotEmpty()) delay(200)
            }
            tell(app, model)
            // What was fetched for the notifications shows on the home screen too.
            if (model.forecasts[place.id]?.fetched != before) WeatherWidgets.updateAll(app)
        } finally {
            model.release()
        }
    }

    // Whether Android shows the app's notifications at all. While it does not, nothing is fetched
    // for them and nothing counts as told, so they come once the user lets the app.
    private fun allowed(context: Context): Boolean =
        context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true

    /** Posts what [model] finds to tell now from what it holds, and takes away what is over. */
    fun tell(context: Context, model: WeatherModel) {
        if (!model.notices.any || !allowed(context)) return
        val due = model.noticesDue(zoneOffset(System.currentTimeMillis()))
        if (due.post.isEmpty() && due.cancel.isEmpty()) return
        val host = notifications(context)
        due.cancel.forEach(host::cancel)
        due.post.forEach(host::post)
    }
}

/** One look at the weather for its notifications ([WeatherLooks]), started by Android when it suits the phone. */
class WeatherNoticeJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        work = MainScope().launch {
            try {
                WeatherLooks.look(app)
            } finally {
                jobFinished(params, false)
                // After the job has ended: planning the job that runs would stop it.
                WeatherLooks.plan(app, after = true)
            }
        }
        return true
    }

    // The network went away: the look through the day comes again by itself, the day's is planned anew.
    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return false
    }
}

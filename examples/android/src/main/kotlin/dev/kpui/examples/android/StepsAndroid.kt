package dev.kpui.examples.android

import android.app.Service
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import dev.kpui.Kpui
import dev.kpui.Notification
import dev.kpui.android.AndroidNotifications
import dev.kpui.examples.android.shared.R
import dev.kpui.examples.apps.calculator.NumberSymbols
import dev.kpui.examples.apps.health.HealthScreen
import dev.kpui.examples.apps.steps.StepReading
import dev.kpui.examples.apps.steps.StepsModel
import dev.kpui.examples.apps.steps.StepsPlatform
import java.util.Calendar
import java.util.Locale

/**
 * What the step counter (APPS-ROADMAP.md, W13) shares in its process: one [StepsModel] for its
 * screen, the service that counts all day, and what wakes them. Everything here runs on the main
 * thread.
 */
object Steps {
    /** What Android 10 and later ask the user for before an app may read the step sensor. */
    const val PERMISSION = "android.permission.ACTIVITY_RECOGNITION"

    private var made: StepsModel? = null
    private var platform: AndroidStepsPlatform? = null
    private var refused = 0

    /** The model of the process, made for [context] the first time. */
    fun of(context: Context): StepsModel = made ?: make(context.applicationContext).also { made = it }

    private fun make(context: Context): StepsModel {
        val platform = AndroidStepsPlatform(
            context, { watched(of(context)) }, { steps, from, to -> of(context).find(steps, from, to) },
        ) { of(context).read(it) }.also { platform = it }
        return StepsModel(
            Kpui.settings("steps"), AndroidClockTime(context), platform, NumberSymbols.system(),
            // Calendar counts Sunday as 1; the app's days start with Monday.
            firstDayOfWeek = (Calendar.getInstance(Locale.getDefault()).firstDayOfWeek + 5) % 7 + 1,
        )
    }

    private fun watched(model: StepsModel) {
        // The one trace of who saw which steps, for whoever wonders about a drive that counted.
        val log = model.log
        if (log.counted > 0L || log.found > 0L || log.refused != refused) {
            Log.i("kpui-steps", "Since the last look ${log.counted} by the counter, ${log.found} by the motion, ${log.refused - refused} refused")
            refused = log.refused
        }
        model.watch()
    }

    /**
     * Counts on if steps are counted and nothing has begun it again. The launcher calls it, since
     * [StepsReceiver] cannot be relied on there: Android stops an app twice while it updates it, and
     * the home screen is back before the second time. The message about the update that waits for
     * it by then is thrown away.
     */
    fun goOn(context: Context) {
        val model = of(context)
        if (model.counting) model.tell()
    }

    /** Asks the sensor for the steps it has not told yet, which come to the model a moment later. */
    fun flush() {
        platform?.flush()
    }

    /** Whether Android lets the app read the sensor. */
    fun mayRead(context: Context): Boolean = Build.VERSION.SDK_INT < 29 ||
        context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** Shows the notification of the counting, which opens the app. */
    internal fun notifications(context: Context) =
        AppNotifications(context, HealthActivity::class.java, smallIcon = R.drawable.ic_steps_status, open = { HealthActivity.intent(context, HealthScreen.Steps) })
}

/**
 * The phone's own step sensor (`TYPE_STEP_COUNTER`), a chip that counts while the phone sleeps;
 * no service of Google's or Samsung's is asked. It counts only while someone listens, so all day
 * needs a process that stays: [StepsService], in the foreground. Without that the app listens
 * while its process lives, and [StepsJob] looks at the counter every hour; what was walked
 * meanwhile is there if another app, or the maker's own, kept the sensor on.
 */
private class AndroidStepsPlatform(
    private val context: Context,
    begin: () -> Unit,
    found: (steps: Int, from: Long, to: Long) -> Boolean,
    private val read: (StepReading) -> Unit,
) : StepsPlatform {
    private val sensors = context.getSystemService(SensorManager::class.java)
    // The one that does not wake the phone: a step can wait until something else does.
    private val sensor: Sensor? = sensors?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
    // Whether the sensor can keep steps back. One that cannot loses what it says while the phone
    // sleeps, though it counts on: its next word has those steps in it.
    private val holdsBack = sensor != null && sensor.fifoMaxEventCount > 0
    private val main = Handler(Looper.getMainLooper())
    private val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)

    // How the sensor is listened to now: null not at all, true step by step.
    private var listening: Boolean? = null
    private var last = -1L

    override val hasSensor: Boolean get() = sensor != null

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val now = System.currentTimeMillis()
            val sinceBoot = SystemClock.elapsedRealtime()
            // The event is as old as the step. A few phones count its time from elsewhere, and
            // then the step is of now.
            val age = (sinceBoot - event.timestamp / 1_000_000L).takeIf { it in 0..sinceBoot } ?: 0L
            val count = event.values[0].toLong()
            // Being listened to anew the sensor only says where it stands.
            if (last in 0 until count) motion.stepped()
            last = count
            recorder.counter(event.timestamp / 1_000_000L, count)
            read(StepReading(count, now - age, boot, now - sinceBoot))
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private val recorder = StepRecorder(context)
    private val motion = MotionSteps(context, main, recorder, begin, found)

    override fun count(on: Boolean, allDay: Boolean, live: Boolean) {
        val may = on && sensor != null && Steps.mayRead(context)
        // Without a screen or "Count all day" nobody asked for a phone that wakes for a walk.
        motion.watch(may && (allDay || live), live)
        listen(if (may) live else null)
        StepsService.run(context, may && allDay)
        StepsJob.plan(context, may)
    }

    private fun listen(how: Boolean?) {
        if (how == listening) return
        val sensors = sensors ?: return
        if (listening != null) sensors.unregisterListener(listener)
        listening = null
        if (how == null) return
        // Asleep, the phone keeps the steps in the sensor and hands them over when it wakes; awake
        // it does so every few minutes. With the screen on them they come one by one. A sensor that
        // holds nothing back is not asked to: Android should ignore it there, but Samsung's
        // (Galaxy S24) is handed the five minutes all the same.
        val latency = if (how || !holdsBack) 0 else BATCH_MICROS
        if (sensors.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL, latency, main)) listening = how
        else Log.w(TAG, "The step sensor cannot be listened to")
    }

    override fun show(notification: Notification) {
        if (StepsService.running) Steps.notifications(context).post(notification)
    }

    override fun changed() = StepsWidgets.update(context)

    fun flush() {
        if (listening != false) return
        if (holdsBack) {
            sensors?.flush(listener)
        } else {
            // Nothing is held back that a flush could bring, but a sensor that is listened to anew
            // says at once where it stands.
            listen(null)
            listen(false)
        }
    }

    private companion object {
        const val TAG = "kpui-steps"
        const val BATCH_MICROS = 5 * 60 * 1_000_000
    }
}

/**
 * Keeps the process, and with it the sensor, while steps are counted all day. It does nothing
 * itself and holds no wake lock: the phone sleeps as before, and the steps wait in the sensor.
 */
class StepsService : Service() {
    // Midnight and a changed clock begin another day, a screen that turns on wants today's steps.
    private val woken = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_ON) Steps.flush() else Steps.of(context).tick()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val actions = IntentFilter(Intent.ACTION_SCREEN_ON).apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        // Only the system sends these, so nobody else's broadcasts are let in.
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(woken, actions, RECEIVER_NOT_EXPORTED) else registerReceiver(woken, actions)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val model = Steps.of(this)
        val notification = Steps.notifications(this).build(model.notification())
        val id = AndroidNotifications.androidId(StepsModel.NOTIFICATION_ID)
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH)
            else startForeground(id, notification)
        } catch (e: RuntimeException) {
            // Refused, as after the permission was taken away. The job still looks at the counter.
            Log.w(TAG, "No foreground for the step counter", e)
            wanted = false
            stopSelf()
            return START_NOT_STICKY
        }
        running = true
        if (!wanted && intent != null) {
            // Turned off again before it had begun: it had to show itself first all the same.
            stopSelf()
            return START_NOT_STICKY
        }
        // Android brought the service back after it had ended the process for its memory.
        if (intent == null) {
            wanted = true
            model.tell()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        unregisterReceiver(woken)
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "kpui-steps"

        /** Whether it shows its notification, which can be replaced then. */
        var running = false
            private set

        // What run() was told last. A service asked for is not there yet, and one that is stopped
        // before it showed its notification takes the app down with it.
        private var wanted = false

        /** Starts it, or stops it. */
        fun run(context: Context, on: Boolean) {
            if (on == wanted) return
            wanted = on
            val intent = Intent(context, StepsService::class.java)
            if (!on) {
                if (running) context.stopService(intent)
                return
            }
            try {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
            } catch (e: RuntimeException) {
                // From the background Android 12 allows it only after a restart or an update; the
                // next time the app is opened it starts.
                Log.i(TAG, "The step counter cannot run all day from here: ${e.message}")
                wanted = false
            }
        }
    }
}

/** Counts again after the phone restarted, which sets the sensor to zero, and after an update of the app. */
class StepsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> Steps.of(context).tell()
        }
    }
}

/**
 * Looks at the counter about once an hour, for when nothing of the app runs: counting all day is
 * off, or the phone's battery saver ended it.
 */
class StepsJob : JobService() {
    private val main = Handler(Looper.getMainLooper())
    private var end: Runnable? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val model = Steps.of(this)
        // Listening is enough: the sensor says at once where it stands.
        model.tell()
        if (!model.counting) return false
        Steps.flush()
        end = Runnable { jobFinished(params, false) }.also { main.postDelayed(it, ANSWER_MILLIS) }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        end?.let(main::removeCallbacks)
        return false
    }

    companion object {
        private const val ID = 0x535450
        private const val HOUR = 3_600_000L

        // Until the sensor has answered and the model has written it down.
        private const val ANSWER_MILLIS = 4_000L

        /** Looks every hour from now on, or not any more. */
        fun plan(context: Context, on: Boolean) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            if (!on) {
                jobs.cancel(ID)
                return
            }
            if (jobs.getPendingJob(ID) != null) return
            jobs.schedule(
                JobInfo.Builder(ID, ComponentName(context, StepsJob::class.java)).setPeriodic(HOUR).setPersisted(true).build(),
            )
        }
    }
}

package dev.kpui.examples.android

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.text.format.DateFormat
import android.util.Log
import dev.kpui.Kpui
import dev.kpui.Notification
import dev.kpui.NotificationHost
import dev.kpui.android.AndroidNotifications
import dev.kpui.examples.android.shared.R
import dev.kpui.examples.apps.clock.Alarm
import dev.kpui.examples.apps.clock.ClockModel
import dev.kpui.examples.apps.clock.ClockPlatform
import dev.kpui.examples.apps.clock.ClockTime
import java.util.TimeZone

/**
 * What the clock app (APPS-ROADMAP.md, W1) shares in its process: one [ClockModel] for the
 * clock's screen, the ringing screen and the receivers that the alarms wake, made by whoever
 * comes first. Everything here runs on the main thread, as receivers and activities do.
 */
object Clocks {
    private const val TAG = "kpui-clock"

    @Volatile
    private var made: ClockModel? = null

    /** The model of the process, made for [context] the first time. */
    fun of(context: Context): ClockModel = made ?: synchronized(this) {
        made ?: make(context.applicationContext).also { made = it }
    }

    /** The platform of the model, for the activity that lets the user pick a sound. */
    lateinit var platform: AndroidClockPlatform
        private set

    private fun make(context: Context): ClockModel {
        val host = AppNotifications(context, ClockActivity::class.java, smallIcon = R.drawable.ic_clock_notification, open = { notification ->
            if (notification.target == ClockModel.TARGET_RING) RingingActivity.intent(context) else home(context)
        })
        platform = AndroidClockPlatform(context)
        val model = ClockModel(Kpui.settings("clock"), AndroidClockTime(context), platform, RingerOwnsRinging(host))
        val main = Handler(Looper.getMainLooper())
        for (channel in listOf(ClockModel.ringingChannel, ClockModel.running)) {
            Kpui.notifications.onResponse(channel.id) { response -> main.post { model.respond(response) } }
        }
        // An alarm the calendar asked for leads to its event. The released clock has no calendar in
        // its APK, and so never such an alarm: there CalendarAlarms finds nothing to plan.
        model.openLinked = { link -> startFirst(context, CalendarActivity.event(context, link)) }
        // The wakes are the platform's: after an update or a reboot none may be set.
        main.post { model.refresh() }
        Log.i(TAG, "clock model made")
        return model
    }

    /**
     * Opens the app the alarms are in: the clock, or in the released calendar, which has of the
     * clock only what makes its events ring, the calendar.
     */
    fun home(context: Context): Intent {
        val clock = ClockActivity.intent(context)
        if (clock.resolveActivityInfo(context.packageManager, 0) != null) return clock
        return Intent(context, CalendarActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

/**
 * Leaves posting the ringing notification to [ClockRinger], which shows it as its foreground
 * notification. Posted from here as well, Android marks it as the service's, and it stayed
 * after the service ended. Cancels pass, so one left by an ended process goes.
 */
private class RingerOwnsRinging(private val host: NotificationHost) : NotificationHost by host {
    override fun post(notification: Notification) {
        if (notification.id != ClockModel.RING_ID) host.post(notification)
    }
}

/** The phone's clock: its time, its zone as it is now, and its choice of 24 hours. */
class AndroidClockTime(private val context: Context) : ClockTime {
    override fun now(): Long = System.currentTimeMillis()
    override val zone: TimeZone get() = TimeZone.getDefault()
    override val is24Hour: Boolean get() = DateFormat.is24HourFormat(context)
}

/**
 * Wakes the app with `AlarmManager`: the next alarm as an alarm clock, which rings in Doze and
 * shows in the status bar and on the lock screen; the timer's end as an exact alarm. Rings
 * through [ClockRinger], a foreground service, so the sound goes on while the app is gone.
 */
class AndroidClockPlatform(private val context: Context) : ClockPlatform {
    private val alarms = context.getSystemService(AlarmManager::class.java)

    /** Set by the clock's activity while it is open: shows Android's sound picker. */
    var picker: ((String?, (String?) -> Unit) -> Unit)? = null

    override fun wakeForAlarm(at: Long?) {
        val wake = wake(ClockReceiver.ALARM)
        if (at == null) {
            alarms.cancel(wake)
            return
        }
        val show = PendingIntent.getActivity(context, 0, Clocks.home(context), PendingIntent.FLAG_IMMUTABLE)
        try {
            alarms.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), wake)
        } catch (e: SecurityException) {
            // No exact alarms allowed: the alarm comes, a few minutes late at worst.
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, wake)
        }
    }

    override fun wakeForTimer(at: Long?) {
        val wake = wake(ClockReceiver.TIMER)
        if (at == null) {
            alarms.cancel(wake)
            return
        }
        try {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, wake)
        } catch (e: SecurityException) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, wake)
        }
    }

    private fun wake(action: String): PendingIntent = PendingIntent.getBroadcast(
        context, action.hashCode(), Intent(context, ClockReceiver::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    override fun ring(sound: String?, vibrate: Boolean) {
        val intent = Intent(context, ClockRinger::class.java)
            .putExtra(ClockRinger.SOUND, sound)
            .putExtra(ClockRinger.VIBRATE, vibrate)
        try {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
        } catch (e: RuntimeException) {
            // Android refused the service: the full-screen notification still shows.
            Log.w("kpui-clock", "Could not start the ringer", e)
        }
    }

    override fun silence() {
        context.stopService(Intent(context, ClockRinger::class.java))
    }

    override fun soundName(sound: String?): String = when (sound) {
        null -> "Default"
        Alarm.SILENT -> "Silent"
        else -> runCatching { RingtoneManager.getRingtone(context, Uri.parse(sound))?.getTitle(context) }.getOrNull() ?: "Sound"
    }

    override fun pickSound(current: String?, picked: (String?) -> Unit) {
        picker?.invoke(current, picked)
    }
}

/**
 * Wakes the clock: the next alarm, the timer's end, and the moments when the wakes must be set
 * again (a reboot, an update, a change of the time or the zone). An alarm that fell due while the
 * phone was starting does not ring from here: [ClockModel.refresh] sets a wake for it that has
 * passed, which comes back as [ALARM] at once. Since Android 15 an app may not play sound in the
 * foreground from the broadcast of a start, but from that of an alarm.
 */
class ClockReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val model = Clocks.of(context)
        when (intent.action) {
            ALARM, TIMER -> model.fire()
            else -> model.refresh()
        }
        // The calendar's next alarms: after one of them rang, and when the clock was set or restarted.
        if (intent.action != TIMER) CalendarAlarms.plan(context, this)
    }

    companion object {
        const val ALARM = "dev.kpui.examples.clock.ALARM"
        const val TIMER = "dev.kpui.examples.clock.TIMER"
    }
}

/**
 * Plays what rings, on the alarm's sound stream (which Do Not Disturb lets through when the
 * user allows alarms), and vibrates; runs in the foreground with the ringing notification as
 * its own. After [ClockModel.RING_MINUTES] it gives up and the alarm counts as missed.
 */
class ClockRinger : Service() {
    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var wake: PowerManager.WakeLock? = null
    private val main = Handler(Looper.getMainLooper())
    private val timeout = Runnable { Clocks.of(this).ringTimedOut() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val model = Clocks.of(this)
        val notification = model.ringingNotification()
        if (notification == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val host = AppNotifications(this, ClockActivity::class.java, smallIcon = R.drawable.ic_clock_notification, open = { RingingActivity.intent(this) })
        try {
            val built = host.build(notification)
            val id = AndroidNotifications.androidId(notification.id)
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(id, built, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(id, built)
            }
        } catch (e: RuntimeException) {
            // Without the foreground the notification still shows, and opens the ringing screen.
            Log.w("kpui-clock", "No foreground for the ringer", e)
            host.post(notification)
        }
        stopRinging()
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kpui:ring").apply {
            acquire(ClockModel.RING_MINUTES * 60_000L + 5_000L)
        }
        val sound = intent?.getStringExtra(SOUND)
        if (sound != Alarm.SILENT) play(sound)
        if (intent?.getBooleanExtra(VIBRATE, true) != false) vibrate()
        main.removeCallbacks(timeout)
        main.postDelayed(timeout, ClockModel.RING_MINUTES * 60_000L)
        return START_NOT_STICKY
    }

    private fun play(sound: String?) {
        val uri = sound?.let(Uri::parse)
            ?: RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        player = try {
            MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                setDataSource(this@ClockRinger, uri)
                isLooping = true
                prepare()
                start()
            }
        } catch (e: Exception) {
            // A sound that is gone (a ringtone deleted): the vibration and the screen remain.
            Log.w("kpui-clock", "Cannot play $uri", e)
            null
        }
    }

    private fun vibrate() {
        val vibrator = if (Build.VERSION.SDK_INT >= 31) {
            getSystemService(VibratorManager::class.java).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Vibrator::class.java)
        }
        this.vibrator = vibrator
        val pattern = longArrayOf(0, 600, 400, 600, 1200)
        if (Build.VERSION.SDK_INT >= 33) {
            vibrator.vibrate(
                VibrationEffect.createWaveform(pattern, 0),
                android.os.VibrationAttributes.createForUsage(android.os.VibrationAttributes.USAGE_ALARM),
            )
        } else if (Build.VERSION.SDK_INT >= 26) {
            @Suppress("DEPRECATION")
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0), AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(pattern, 0)
        }
    }

    private fun stopRinging() {
        player?.runCatching { stop(); release() }
        player = null
        vibrator?.cancel()
        vibrator = null
        wake?.let { if (it.isHeld) it.release() }
        wake = null
    }

    // Android keeps a foreground service's notification while the service runs, so the
    // model's cancel does not reach it: the service takes it away as it stops.
    override fun onDestroy() {
        main.removeCallbacks(timeout)
        stopRinging()
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE)
        getSystemService(android.app.NotificationManager::class.java)
            .cancel(AndroidNotifications.androidId(ClockModel.RING_ID))
        super.onDestroy()
    }

    companion object {
        const val SOUND = "sound"
        const val VIBRATE = "vibrate"
    }
}

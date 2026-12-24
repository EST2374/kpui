package dev.kpui.examples.android

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.AlarmClock
import android.view.WindowManager
import dev.kpui.Subscription
import dev.kpui.android.AndroidNotifications
import dev.kpui.android.KpuiView
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.AccessModel
import dev.kpui.examples.apps.Need
import dev.kpui.examples.apps.clock.Alarm
import dev.kpui.examples.apps.clock.ClockTab
import dev.kpui.examples.apps.clock.ClockView
import dev.kpui.examples.apps.clock.ClockRequests
import dev.kpui.examples.apps.clock.RingingView
import dev.kpui.examples.apps.clock.clockThemes

/**
 * The clock of APPS-ROADMAP.md (W1): alarms, world clock, stopwatch and timer. It answers what
 * other apps ask of a clock (`AlarmClock.ACTION_SET_ALARM`, `ACTION_SET_TIMER`,
 * `ACTION_SHOW_ALARMS`, `ACTION_SHOW_TIMERS`), the launcher's tap on its time among them, and
 * the taps on its notifications. Those requests come through the manifest's `ClockRequests`,
 * which asks the other app for the permission to set alarms ([ClockRequests]). The model is the process's ([Clocks]), so it is not released
 * here.
 */
class ClockActivity : Activity() {
    private val model by lazy { Clocks.of(this) }
    private var picked: ((String?) -> Unit)? = null
    private lateinit var view: KpuiView
    private var notifications: AccessModel? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Before Android 13 every app may show notifications.
        if (Build.VERSION.SDK_INT >= 33) {
            notifications = AccessModel(Need(listOf(Manifest.permission.POST_NOTIFICATIONS)), AndroidAsker(this) { view })
        }
        view = setKpuiContent { ClockView(model, notifications = notifications) }
        // The screens come back after Android dropped the activity in the background.
        view.keepState("screens", model.stateSaver())
        if (savedInstanceState == null) follow(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        follow(intent)
    }

    private fun follow(intent: Intent?) {
        val model = model
        if (AndroidNotifications.handleIntent(intent)) return
        // An app that names this activity itself, around the door that asks for the permission
        // to set alarms, gets the clock and nothing set in it.
        if (!ClockRequests.taken(intent?.action, intent?.component?.className)) return
        when (intent?.action) {
            AlarmClock.ACTION_SET_ALARM -> {
                if (!intent.hasExtra(AlarmClock.EXTRA_HOUR)) {
                    model.tab = ClockTab.Alarms
                    model.newAlarm()
                    return
                }
                val days = intent.getIntegerArrayListExtra(AlarmClock.EXTRA_DAYS).orEmpty()
                    // Calendar counts Sunday as 1; the model's days start with Monday.
                    .fold(0) { bits, day -> bits or (1 shl ((day + 5) % 7)) }
                model.requestAlarm(
                    hour = intent.getIntExtra(AlarmClock.EXTRA_HOUR, 7).coerceIn(0, 23),
                    minute = intent.getIntExtra(AlarmClock.EXTRA_MINUTES, 0).coerceIn(0, 59),
                    days = days and Alarm.EVERY_DAY,
                    label = intent.getStringExtra(AlarmClock.EXTRA_MESSAGE).orEmpty(),
                    vibrate = intent.getBooleanExtra(AlarmClock.EXTRA_VIBRATE, true),
                    skipUi = intent.getBooleanExtra(AlarmClock.EXTRA_SKIP_UI, false),
                )
            }
            AlarmClock.ACTION_SET_TIMER -> model.requestTimer(
                if (intent.hasExtra(AlarmClock.EXTRA_LENGTH)) intent.getIntExtra(AlarmClock.EXTRA_LENGTH, 0) else null,
            )
            AlarmClock.ACTION_SHOW_ALARMS -> model.show(ClockTab.Alarms)
            AlarmClock.ACTION_SHOW_TIMERS -> model.show(ClockTab.Timer)
        }
    }

    override fun onResume() {
        super.onResume()
        Clocks.platform.picker = { current, then -> pickSound(current, then) }
        model.resume()
        // They may have been allowed or taken away in the settings meanwhile.
        notifications?.check()
    }

    override fun onDestroy() {
        notifications?.release()
        super.onDestroy()
    }

    override fun onPause() {
        model.pause()
        super.onPause()
    }

    // Android's own list of sounds, the alarm sounds first.
    private fun pickSound(current: String?, then: (String?) -> Unit) {
        picked = then
        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM))
            .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, current?.takeIf { it != Alarm.SILENT }?.let(Uri::parse))
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, PICK_SOUND)
        } catch (e: android.content.ActivityNotFoundException) {
            picked = null
            tell(this, "This phone has no list of sounds to choose from")
        }
    }

    @Deprecated("Activity results are kept simple here.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PICK_SOUND || resultCode != RESULT_OK) return
        val uri = if (Build.VERSION.SDK_INT >= 33) {
            data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        }
        val default = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        picked?.invoke(
            when (uri) {
                null -> Alarm.SILENT
                default -> null
                else -> uri.toString()
            },
        )
        picked = null
    }

    companion object {
        private const val PICK_SOUND = 7

        /** Opens the clock, in its own task. */
        fun intent(context: Context): Intent = Intent(context, ClockActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

/**
 * What rings, over the lock screen: the alarm with Snooze and Dismiss, or the timer with +1 min
 * and Stop. Turns the screen on and keeps it on; closes itself once nothing rings.
 */
class RingingActivity : Activity() {
    private val model by lazy { Clocks.of(this) }
    private var watching: Subscription? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        AndroidNotifications.handleIntent(intent)
        setKpuiContent { RingingView(model, clockThemes(dev.kpui.ThemeMode.Dark)) }
        watching = model.observe { if (model.ringing == null) finishAndRemoveTask() }
        if (model.ringing == null) finishAndRemoveTask()
    }

    // Its clock ticks while it shows.
    override fun onResume() {
        super.onResume()
        model.resume()
    }

    override fun onPause() {
        model.pause()
        super.onPause()
    }

    override fun onDestroy() {
        watching?.cancel()
        super.onDestroy()
    }

    companion object {
        fun intent(context: Context): Intent = Intent(context, RingingActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
    }
}

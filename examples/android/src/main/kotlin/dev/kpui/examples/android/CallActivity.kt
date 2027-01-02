package dev.kpui.examples.android

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.WindowManager
import dev.kpui.Subscription
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.phone.AudioRouteKind
import dev.kpui.examples.apps.phone.CallPhase
import dev.kpui.examples.apps.phone.CallView

/**
 * The call screen (APPS-ROADMAP.md, T3 and T4): shows [PhoneCalls.model] over the lock screen,
 * turns the screen on for a call, and off while the phone is at the ear. It closes itself a
 * moment after the last call ended.
 */
class CallActivity : Activity() {
    private var watching: Subscription? = null
    private var proximity: PowerManager.WakeLock? = null
    private val main = Handler(Looper.getMainLooper())
    private val close = Runnable { if (PhoneCalls.model.control == null) finishAndRemoveTask() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PhoneCalls.appContext = applicationContext
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val power = getSystemService(PowerManager::class.java)
        if (power.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
            proximity = power.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "kpui:call").apply { setReferenceCounted(false) }
        }
        setKpuiContent { CallView(PhoneCalls.model, skins = PhoneCalls.skins) }
        watching = PhoneCalls.model.observe { follow() }
        follow()
    }

    private fun follow() {
        val model = PhoneCalls.model
        // At the ear only while talking through the earpiece; on the speaker, with headphones
        // or in a car the phone is looked at, and its screen stays.
        val atEar = model.control != null && model.route?.kind == AudioRouteKind.Earpiece &&
            (model.phase == CallPhase.Active || model.phase == CallPhase.Dialing)
        proximity?.let { if (atEar && !it.isHeld) it.acquire() else if (!atEar && it.isHeld) it.release() }
        if (model.control == null) {
            main.removeCallbacks(close)
            main.postDelayed(close, ENDED_MILLIS)
        } else if (model.phase == CallPhase.Ringing || model.phase == CallPhase.Dialing) {
            // Answering from the screen asks the keyguard to go only once the call is taken.
            main.removeCallbacks(close)
        }
    }

    override fun onResume() {
        super.onResume()
        CallNotifier.screenInFront(this, true)
    }

    override fun onPause() {
        CallNotifier.screenInFront(this, false)
        super.onPause()
    }

    override fun onDestroy() {
        watching?.cancel()
        main.removeCallbacks(close)
        proximity?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    companion object {
        private const val ENDED_MILLIS = 1200L

        fun intent(context: Context): Intent = Intent(context, CallActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)

        /** Brings the call screen to the front, from the service or the notification. */
        fun open(context: Context) {
            try {
                context.startActivity(intent(context))
            } catch (e: ActivityNotFoundException) {
                // Cannot happen within the app; the notification still controls the call.
            } catch (e: SecurityException) {
                // A start from the background that Android refused: the notification remains.
            }
        }
    }
}

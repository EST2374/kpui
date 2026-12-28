package dev.kpui.examples.statusbar

import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import android.provider.Settings
import android.util.Log
import dev.kpui.Color
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.android.KpuiView
import java.util.WeakHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** What an app and the launcher's status bar say to each other. */
object StatusBarWords {
    /** `what` of a message: the activity `arg1` is in front, with [COLOR] and [DARK] where it knows them. */
    const val TELL = 1

    /** `what` of a message: the activity `arg1` cannot be seen any more. */
    const val LEFT = 2
    const val COLOR = "color"
    const val DARK = "dark"

    /** In the answer of the provider `<package>.statusbar`: the binder of the messenger to write to. */
    const val MESSENGER = "messenger"

    /** The accessibility service that carries the bar, in whichever package it is. */
    const val SERVICE = "dev.kpui.examples.android.LockService"
}

/**
 * Tells kpui's own status bar what the activity in front shows behind it. That bar lies over the
 * system's and is opaque, and Android tells nobody which colour an app has there, so kpui's apps
 * say it themselves: each process starts this once, and an activity has nothing to do for it.
 * While the service that carries the bar is off, nothing is sent.
 */
class StatusBarTeller private constructor(private val app: Application) : Application.ActivityLifecycleCallbacks {
    /** [color] is `null` where the activity does not know it: over a picture, or not below the bar. */
    private class Shown(val color: Color?, val dark: Boolean)

    private val main = Handler(Looper.getMainLooper())
    private var front: Activity? = null
    private val shown = WeakHashMap<Activity, Shown>()

    // By the activity's name: before its first frame is there, what it showed last time is the best guess.
    private val before = HashMap<String, Shown>()

    // The package that has the bar, looked up whenever an activity comes to the front.
    private var bar: String? = null
    private var there: Messenger? = null
    private var asking = false

    // Whose word it is, for the bar.
    private val self = Messenger(main)

    // One thread, which ends when idle: the bar's process may be slow to answer.
    private val background by lazy {
        ThreadPoolExecutor(1, 1, 5, TimeUnit.SECONDS, LinkedBlockingQueue()).apply { allowCoreThreadTimeOut(true) }
    }

    private fun changed(activity: Activity, color: Color?, dark: Boolean?) {
        val known = color != null && color.alpha == 0xFF && dark != null
        val now = Shown(if (known) color else null, dark ?: false)
        shown[activity] = now
        before[activity.javaClass.name] = now
        if (activity === front) tell(activity)
    }

    override fun onActivityResumed(activity: Activity) {
        front = activity
        val found = findBar()
        if (found != bar) there = null
        bar = found
        tell(activity)
    }

    // It may still be seen, below a question about a permission: the bar stays as it is.
    override fun onActivityPaused(activity: Activity) {
        if (front === activity) front = null
    }

    override fun onActivityStopped(activity: Activity) {
        if (there != null) send(StatusBarWords.LEFT, activity)
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
    override fun onActivityStarted(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}

    private fun tell(activity: Activity) {
        // One without a KpuiView, such as an activity that only asks for a permission, says nothing.
        val now = shown[activity] ?: before[activity.javaClass.name] ?: return
        send(StatusBarWords.TELL, activity, now)
    }

    private fun send(what: Int, activity: Activity, now: Shown? = null) {
        val there = there ?: return connect()
        val message = Message.obtain(null, what, System.identityHashCode(activity), 0)
        message.replyTo = self
        val color = now?.color
        if (color != null) {
            message.data = Bundle().apply {
                putInt(StatusBarWords.COLOR, color.argb)
                putBoolean(StatusBarWords.DARK, now.dark)
            }
        }
        try {
            there.send(message)
        } catch (e: RemoteException) {
            gone(there)
        }
    }

    /** Asks for the bar's messenger; what is in front then is told once it is there. */
    private fun connect() {
        val bar = bar ?: return
        if (asking) return
        asking = true
        background.execute {
            val answer = try {
                app.contentResolver.call(Uri.parse("content://$bar.statusbar"), "messenger", null, null)?.getBinder(StatusBarWords.MESSENGER)
            } catch (e: RuntimeException) {
                // A launcher from before there was this, or in the middle of its update.
                Log.w(TAG, "$bar does not say where its status bar is", e)
                null
            }
            main.post {
                asking = false
                if (answer != null) follow(answer)
            }
        }
    }

    private fun follow(answer: IBinder) {
        val messenger = Messenger(answer)
        try {
            answer.linkToDeath({ main.post { gone(messenger) } }, 0)
        } catch (e: RemoteException) {
            return
        }
        there = messenger
        front?.let(::tell)
    }

    // The launcher was updated or ended. Its bar comes back with a messenger of its own.
    private fun gone(messenger: Messenger) {
        if (there != messenger) return
        there = null
        main.postDelayed({ if (there == null && front != null) connect() }, COMES_BACK_MILLIS)
    }

    private fun findBar(): String? =
        Settings.Secure.getString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?.split(':')
            ?.firstNotNullOfOrNull { name -> ComponentName.unflattenFromString(name)?.takeIf { it.className == StatusBarWords.SERVICE } }
            ?.packageName

    companion object {
        private const val TAG = "KpuiStatusBar"
        private const val COMES_BACK_MILLIS = 2000L
        private var started = false

        /** Starts it for all activities of this process, those of now and those to come. */
        @OptIn(ExperimentalKpuiApi::class)
        fun start(app: Application) {
            if (started) return
            started = true
            val teller = StatusBarTeller(app)
            app.registerActivityLifecycleCallbacks(teller)
            KpuiView.onStatusBarGround = teller::changed
        }
    }
}

package dev.kpui.examples.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import dev.kpui.Kpui
import dev.kpui.PlatformRequest
import dev.kpui.examples.android.shared.R
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.maps.JourneyGlance
import dev.kpui.examples.apps.maps.MapsModel
import dev.kpui.examples.apps.maps.TileStore
import dev.kpui.examples.apps.maps.UrlHttp
import kotlinx.coroutines.awaitCancellation
import java.io.File

/**
 * The maps app's model, which outlives its activity while a journey is on: Android may take the
 * activity away, or the user swipe it off the recent apps, and [JourneyKeeper] still tells
 * where to get off. Everything here runs on the main thread.
 */
internal object MapsHolder {
    private var model: MapsModel? = null
    private var activity: MapsActivity? = null
    private var tiles: TileStore? = null

    fun store(context: Context): TileStore =
        tiles ?: TileStore(File(context.applicationContext.cacheDir, "map-tiles")).also { tiles = it }

    fun attach(activity: MapsActivity): MapsModel {
        this.activity = activity
        return model ?: MapsModel(
            UrlHttp(), store(activity), Kpui.settings("maps"), AndroidMaps(activity.applicationContext) { this.activity }, Asker,
        ).also { model = it }
    }

    /** [activity] is gone. When the user closed it ([forGood]) the model goes too, unless a journey needs it. */
    fun detach(activity: MapsActivity, forGood: Boolean) {
        if (this.activity !== activity) return
        this.activity = null
        if (forGood && !JourneyNotes.running) close()
    }

    /** The journey is over: without an activity nobody needs the model any more. */
    fun journeyOver() {
        // After the model is done with what made it say so.
        Handler(Looper.getMainLooper()).post { if (activity == null && !JourneyNotes.running) close() }
    }

    fun endJourney() {
        model?.journey?.end()
    }

    fun journeyLost() {
        model?.accompanyLost()
        journeyOver()
    }

    private fun close() {
        model?.release()
        model = null
    }

    // Questions go through whichever activity shows the model now; without one they wait for good.
    private object Asker : PlatformAsker {
        override suspend fun <A> ask(request: PlatformRequest<A>): A = (activity?.asker ?: awaitCancellation()).ask(request)

        override suspend fun openSettings() {
            activity?.asker?.openSettings()
        }
    }
}

/**
 * What a journey says outside the maps app: a silent notification that stays while it goes on,
 * another that may make itself heard when something goes wrong while nobody looks, and a last
 * one at the destination. The first asks Android 16 for a place in the status bar, where its
 * few letters stand beside the clock; kpui's own bar shows them on every version.
 */
internal object JourneyNotes {
    private const val ONGOING = "maps-journey"
    private const val TROUBLE = "maps-trouble"
    private const val EXIT = "maps-get-off"
    const val ID = 0x6d61_7001
    private const val TROUBLE_ID = ID + 1
    private const val ARRIVED_ID = ID + 2
    private const val EXIT_ID = ID + 3

    // Twice, and longer than a message's: to be felt through a coat.
    private val BUZZ = longArrayOf(0, 400, 200, 400)

    /** Where Android keeps a notification's few letters for the status bar (`setShortCriticalText`). */
    const val EXTRA_SHORT_TEXT = "android.shortCriticalText"

    private var glance: JourneyGlance? = null
    private var service: JourneyKeeper? = null

    /** Whether the map is on the screen: what goes wrong is seen there. */
    var seen = false

    /** Whether a journey keeps the app running, or is about to. */
    val running: Boolean get() = glance != null

    /** See `MapsPlatform.accompany`. */
    fun show(context: Context, glance: JourneyGlance?): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (glance == null || glance.arrived) {
            stop(manager)
            if (glance != null) manager.notify(ARRIVED_ID, arrived(context, glance))
            MapsHolder.journeyOver()
            return false
        }
        // Nothing asks for the phone's place unseen without a sign of it.
        if (!manager.areNotificationsEnabled()) {
            stop(manager)
            return false
        }
        val before = this.glance
        this.glance = glance
        if (!glance.getsOff) manager.cancel(EXIT_ID) else if (before?.getsOff != true) callOut(context, manager, glance)
        manager.cancel(ARRIVED_ID)
        if (service != null) {
            manager.notify(ID, build(context, glance))
        } else if (before == null) {
            // startService, as the app is on screen now: unlike startForegroundService it does
            // not end the app when the journey is over before the service runs.
            try {
                context.startService(Intent(context, JourneyKeeper::class.java))
            } catch (e: RuntimeException) {
                this.glance = null
                return false
            }
        }
        if (glance.trouble == null) {
            manager.cancel(TROUBLE_ID)
        } else if (glance.trouble != before?.trouble && !seen) {
            manager.notify(TROUBLE_ID, trouble(context, glance))
        }
        return true
    }

    /** The user looks at the map: what was said for want of that goes. */
    fun looked(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.cancel(TROUBLE_ID)
        manager.cancel(EXIT_ID)
        manager.cancel(ARRIVED_ID)
    }

    private fun stop(manager: NotificationManager) {
        glance = null
        manager.cancel(TROUBLE_ID)
        manager.cancel(EXIT_ID)
        service?.finish()
        service = null
    }

    fun started(service: JourneyKeeper) {
        // The journey ended while the service was on its way.
        val glance = glance ?: return service.finish()
        try {
            val note = build(service, glance)
            if (Build.VERSION.SDK_INT >= 29) {
                service.startForeground(ID, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                service.startForeground(ID, note)
            }
            this.service = service
        } catch (e: RuntimeException) {
            // Android refused: the leave to read the location went meanwhile, or the app is no
            // longer on screen. The journey rests until somebody looks.
            this.glance = null
            service.finish()
            MapsHolder.journeyLost()
        }
    }

    fun gone(service: JourneyKeeper) {
        if (this.service !== service) return
        // Not by [stop]: the system ended it.
        this.service = null
        glance = null
        MapsHolder.journeyLost()
    }

    private fun build(context: Context, glance: JourneyGlance): Notification {
        val end = PendingIntent.getService(
            context, 0, Intent(context, JourneyKeeper::class.java).setAction(JourneyKeeper.END), PendingIntent.FLAG_IMMUTABLE,
        )
        val words = listOfNotNull(glance.trouble, glance.text).joinToString("\n")
        val builder = builder(context, ONGOING, glance)
            .setContentText(glance.trouble ?: glance.text)
            .setStyle(Notification.BigTextStyle().bigText(words))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(if (Build.VERSION.SDK_INT >= 28) Notification.CATEGORY_NAVIGATION else Notification.CATEGORY_STATUS)
            .addAction(Notification.Action.Builder(Icon.createWithResource(context, R.drawable.ic_on_the_way), "End", end).build())
        builder.extras.putString(EXTRA_SHORT_TEXT, glance.short)
        // By its name, as Android 16 reads it and the versions before do not know it.
        builder.extras.putBoolean("android.requestPromotedOngoing", true)
        if (Build.VERSION.SDK_INT >= 36) builder.setShortCriticalText(glance.short)
        // Shown at once: Android 12 else waits ten seconds with a service's notification.
        if (Build.VERSION.SDK_INT >= 31) builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        return builder.build()
    }

    // Time to get up: on the map the card says it, and the phone only has to be felt.
    private fun callOut(context: Context, manager: NotificationManager, glance: JourneyGlance) {
        if (!seen) {
            val note = builder(context, EXIT, glance).setContentText(glance.text).setCategory(Notification.CATEGORY_REMINDER).setAutoCancel(true)
            if (Build.VERSION.SDK_INT < 26) {
                @Suppress("DEPRECATION")
                note.setPriority(Notification.PRIORITY_HIGH).setVibrate(BUZZ)
            }
            manager.notify(EXIT_ID, note.build())
            return
        }
        @Suppress("DEPRECATION") // VibratorManager is Android 12's name for the same.
        val vibrator = context.getSystemService(Vibrator::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 33) {
            vibrator.vibrate(VibrationEffect.createWaveform(BUZZ, -1), VibrationAttributes.createForUsage(VibrationAttributes.USAGE_NOTIFICATION))
        } else if (Build.VERSION.SDK_INT >= 26) {
            vibrator.vibrate(VibrationEffect.createWaveform(BUZZ, -1))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(BUZZ, -1)
        }
    }

    private fun trouble(context: Context, glance: JourneyGlance): Notification = builder(context, TROUBLE, glance)
        .setContentTitle(glance.trouble)
        .setContentText("Tap to find another way")
        .setAutoCancel(true)
        .build()

    private fun arrived(context: Context, glance: JourneyGlance): Notification = builder(context, ONGOING, glance)
        .setContentText(glance.text)
        .setAutoCancel(true)
        .build()

    private fun builder(context: Context, channel: String, glance: JourneyGlance): Notification.Builder {
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            val manager = context.getSystemService(NotificationManager::class.java)
            // Made anew each time, as Android asks for: one that is there stays as the user set it.
            manager.createNotificationChannel(NotificationChannel(ONGOING, "Journey", NotificationManager.IMPORTANCE_LOW))
            manager.createNotificationChannel(NotificationChannel(TROUBLE, "Trouble on a journey", NotificationManager.IMPORTANCE_DEFAULT))
            manager.createNotificationChannel(
                NotificationChannel(EXIT, "Time to get off", NotificationManager.IMPORTANCE_HIGH).apply {
                    // Felt, not heard, unless the user gives it a sound: the whole carriage would.
                    setSound(null, null)
                    enableVibration(true)
                    vibrationPattern = BUZZ
                },
            )
            Notification.Builder(context, channel)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MapsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE,
        )
        return builder.setSmallIcon(R.drawable.ic_on_the_way)
            .setContentTitle(glance.title)
            .setColor(glance.color.argb)
            .setContentIntent(open)
    }
}

/**
 * Runs in the foreground while the user is on the way (APPS-ROADMAP.md, W8), so that Android
 * keeps telling the maps app where the phone is with another app on screen or the screen off.
 * The journey itself is the model's ([MapsHolder]); this only holds its notification.
 */
class JourneyKeeper : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == END) {
            MapsHolder.endJourney()
            // Pressed on a notification that outlived its journey: this was started for nothing.
            if (!JourneyNotes.running) finish()
        } else {
            JourneyNotes.started(this)
        }
        // The process went: the journey is there again when the app is opened.
        return START_NOT_STICKY
    }

    fun finish() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        JourneyNotes.gone(this)
        super.onDestroy()
    }

    companion object {
        const val END = "dev.kpui.examples.maps.END_JOURNEY"
    }
}

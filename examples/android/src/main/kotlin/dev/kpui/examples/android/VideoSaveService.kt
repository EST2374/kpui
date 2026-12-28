package dev.kpui.examples.android

import android.annotation.TargetApi
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import dev.kpui.examples.android.shared.R

/**
 * Keeps the app at work while it saves a video (APPS-ROADMAP.md, G9), which can take as long as
 * the video plays: a foreground service, so that Android neither freezes nor ends the app once
 * the user leaves it, and a wake lock, so that the phone does not sleep over it with its screen
 * off. The saving itself is [VideoExport]'s, in the gallery's own coroutine: this only stands by
 * and shows how far it is. It ends with the saving, however that ends. Only where videos are
 * saved at all, from Android 10 on.
 */
@TargetApi(29)
class VideoSaveService : Service() {
    private var lock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            val notification = notification(this, percent)
            when {
                Build.VERSION.SDK_INT >= 35 -> startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
                // Before Android 15 had a kind for it, work on a file was "data sync".
                Build.VERSION.SDK_INT >= 29 -> startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                else -> startForeground(ID, notification)
            }
        } catch (e: RuntimeException) {
            // Refused, as when the app has left the front meanwhile: the video is saved as long as the app stays open.
            Log.w(TAG, "No foreground while a video is saved", e)
            stopSelf()
            return START_NOT_STICKY
        }
        running = this
        // Done or cancelled before this had begun.
        if (!wanted) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (lock == null) {
            lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kpui:video-save").apply {
                setReferenceCounted(false)
                acquire(LONGEST)
            }
        }
        // Nothing to go on with once the process is gone: the copy is half written and the edit lost.
        return START_NOT_STICKY
    }

    // Android 15 and later give such a service six hours a day and end the app if it stays beyond.
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    override fun onDestroy() {
        if (running === this) running = null
        lock?.let { if (it.isHeld) it.release() }
        lock = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "kpui-video"
        private const val CHANNEL = "video-save"
        private const val ID = 0x5A7E

        /** The longest a video is given, in milliseconds: a lock that nobody lets go of must not keep the phone awake. */
        private const val LONGEST = 3 * 60 * 60 * 1000L

        // All three only on the main thread, where a service's own calls come.
        private val main = Handler(Looper.getMainLooper())
        private var wanted = false
        private var running: VideoSaveService? = null
        private var percent = 0

        /** Whether [context]'s app has this service: one that hosts the gallery without it saves as long as it is open. */
        fun declared(context: Context): Boolean =
            context.packageManager.resolveService(Intent(context, VideoSaveService::class.java), 0) != null

        /**
         * A video begins to be saved. Called while the app is in front, where it may start a
         * service as it is and that service may come to the foreground. Not started with
         * `startForegroundService`: a service started so that is then refused the foreground,
         * or ends first, takes the whole app down.
         */
        fun begin(context: Context) {
            val app = context.applicationContext
            main.post {
                wanted = true
                percent = 0
                try {
                    app.startService(Intent(app, VideoSaveService::class.java))
                } catch (e: RuntimeException) {
                    Log.w(TAG, "The service for saving a video did not start", e)
                    wanted = false
                }
            }
        }

        /** How much of it is done, 0 to 1. */
        fun show(context: Context, share: Float) {
            val now = (share * 100).toInt().coerceIn(0, 100)
            val app = context.applicationContext
            main.post {
                // A hundred times at most: Android drops notifications that come faster than a few a second.
                if (now == percent || running == null || !wanted) return@post
                percent = now
                app.getSystemService(NotificationManager::class.java).notify(ID, notification(app, now))
            }
        }

        /** It is saved, has failed or was cancelled. */
        fun end(context: Context) {
            val app = context.applicationContext
            main.post {
                wanted = false
                app.stopService(Intent(app, VideoSaveService::class.java))
            }
        }

        private fun notification(context: Context, percent: Int): Notification {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL) == null) {
                // Low: it makes no sound and does not come up over what the user does.
                manager.createNotificationChannel(NotificationChannel(CHANNEL, "Saving videos", NotificationManager.IMPORTANCE_LOW))
            }
            // The intent of the app's icon, so that a tap brings back the editor as it is and opens no second one.
            val open = Intent(context, GalleryActivity::class.java)
                .setAction(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            return Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_video_save)
                .setContentTitle("Saving the video")
                .setContentText("$percent %")
                .setProgress(100, percent, false)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setContentIntent(PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                .build()
        }
    }
}

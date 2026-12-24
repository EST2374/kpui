package dev.kpui.examples.android

import android.app.Activity
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.Notification
import dev.kpui.NotificationHost
import dev.kpui.NotificationStyle
import dev.kpui.android.AndroidNotifications
import android.app.Notification as SystemNotification

/**
 * The notifications of one of kpui's apps, the one [activity] opens. In the development build all
 * of them are one package, and Android names the package over a notification and puts its icon
 * there; so these say themselves which app they are from: its name stands beside the package's,
 * and its icon at the side unless the notification has a picture of its own. An app released in a
 * package of its own ([separate] is `null`) shows them as they come.
 *
 * What only Android can say, such as its question for a permission, still names the package.
 */
@OptIn(ExperimentalKpuiApi::class)
class AppNotifications(
    context: Context,
    private val activity: Class<out Activity>,
    smallIcon: Int,
    open: (Notification) -> Intent?,
    private val host: AndroidNotifications = AndroidNotifications(context, smallIcon, open),
) : NotificationHost by host {
    private val context: Context = context.applicationContext
    private val manager = this.context.getSystemService(NotificationManager::class.java)

    private class Separate(val name: String, val short: String, val icon: Icon?)

    // The app's own name and icon where the package has others.
    private val separate: Separate? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val packages = this.context.packageManager
        val info = try {
            packages.getActivityInfo(ComponentName(this.context, activity), 0)
        } catch (e: PackageManager.NameNotFoundException) {
            return@lazy null
        }
        val name = info.loadLabel(packages).toString()
        val shared = this.context.applicationInfo.loadLabel(packages).toString()
        if (name == shared) return@lazy null
        // "kpui · Health" over the notification, not "kpui · kpui Health".
        val icon = info.iconResource.takeIf { it != 0 }?.let { Icon.createWithResource(this.context, it) }
        Separate(name, name.removePrefix("$shared "), icon)
    }

    override fun post(notification: Notification) {
        // As AndroidNotifications does: one that Android refuses must not take the app down.
        try {
            manager.notify(AndroidNotifications.androidId(notification.id), build(notification))
        } catch (e: RuntimeException) {
        }
    }

    /** Builds [notification] without posting it, for a service's `startForeground`. */
    fun build(notification: Notification): SystemNotification {
        val plain = host.build(notification)
        val app = separate ?: return plain
        // A conversation and a call show who they are from in the icon's place.
        val own = notification.style is NotificationStyle.Conversation || notification.style is NotificationStyle.Call
        val built = if (own || app.icon == null || plain.getLargeIcon() != null) {
            plain
        } else {
            SystemNotification.Builder.recoverBuilder(context, plain).setLargeIcon(app.icon).build()
        }
        built.extras.putCharSequence(SystemNotification.EXTRA_SUB_TEXT, app.short)
        built.extras.putString(EXTRA_APP, app.name)
        return built
    }

    companion object {
        /** The name of the app a notification of kpui's package is from, for kpui's own notification panel. */
        const val EXTRA_APP = "dev.kpui.examples.APP"
    }
}

package dev.kpui.examples.android

import android.app.Activity
import android.content.Context
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.UserHandle
import dev.kpui.Image
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.launcher.LauncherApp
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.PinRequest
import dev.kpui.examples.apps.launcher.PinRequestView

/**
 * Where an app's request to pin a shortcut lands (`ACTION_CONFIRM_PIN_SHORTCUT`), such as Chrome's
 * "Add to home screen". Android offers that only while the default home app has such an
 * activity: without it, `ShortcutManager.isRequestPinShortcutSupported` says no and apps hide
 * the entry. It asks the user over the app that asked, and on "Add" accepts the request; the
 * launcher places the shortcut when it comes back ([LauncherActivity.pinsChanged]).
 */
class PinShortcutActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val request = if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(LauncherApps::class.java).getPinItemRequest(intent)
        } else {
            null
        }
        val info = request?.takeIf { it.isValid && it.requestType == LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT }?.shortcutInfo
        if (Build.VERSION.SDK_INT < 26 || request == null || info == null) {
            finish()
            return
        }
        val side = (56 * resources.displayMetrics.density).toInt()
        val shortcut = PinnedShortcuts.toApp(this, info, side) { _, make -> make() }
        setKpuiContent {
            PinRequestView(PinRequest(shortcut, appLabel(info.`package`))) { add ->
                // The request ends with this activity: once it is gone, it can no longer be accepted.
                if (add && request.isValid && runCatching { request.accept() }.getOrDefault(false)) {
                    LauncherActivity.pinsChanged = true
                }
                finish()
            }
        }
    }

    private fun appLabel(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        pkg
    }
}

/**
 * The shortcuts pinned to this launcher, through `LauncherApps`, and their ids in the layout:
 * [LauncherModel.PIN], the app's package, a slash and the shortcut's own id, encoded so that it
 * holds no space or slash.
 */
internal object PinnedShortcuts {
    /** The id in the layout of the shortcut [info]. */
    fun idOf(info: ShortcutInfo): String = idOf(info.`package`, info.id)

    private fun idOf(pkg: String, shortcutId: String): String = LauncherModel.PIN + pkg + "/" + Uri.encode(shortcutId)

    /** The package and the shortcut's own id in [id], or `null` when it is no pin's. */
    fun parse(id: String): Pair<String, String>? {
        if (!id.startsWith(LauncherModel.PIN)) return null
        val rest = id.removePrefix(LauncherModel.PIN)
        val slash = rest.indexOf('/')
        if (slash <= 0) return null
        return rest.substring(0, slash) to Uri.decode(rest.substring(slash + 1))
    }

    /**
     * The shortcuts pinned to this launcher that can be started, or `null` while Android does
     * not tell it: only the default home app may read them.
     */
    fun read(context: Context, user: UserHandle): List<ShortcutInfo>? {
        if (Build.VERSION.SDK_INT < 26) return emptyList()
        val launcherApps = context.getSystemService(LauncherApps::class.java)
        if (!launcherApps.hasShortcutHostPermission()) return null
        val query = LauncherApps.ShortcutQuery().setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED)
        return try {
            // A disabled pin (its app took it back, or the web app was uninstalled) goes too, as
            // on Android's own launchers, which grey it out at most.
            launcherApps.getShortcuts(query, user).orEmpty().filter { it.isEnabled }
        } catch (e: SecurityException) {
            // The user chose another home app since the check.
            null
        } catch (e: IllegalStateException) {
            // The user is locked (before the first unlock after a restart).
            null
        }
    }

    /** [info] as the launcher shows it, with its icon from [icon], which may keep it by id. */
    fun toApp(context: Context, info: ShortcutInfo, side: Int, icon: (String, () -> Image) -> Image): LauncherApp {
        val id = idOf(info)
        val launcherApps = context.getSystemService(LauncherApps::class.java)
        val drawable = runCatching {
            launcherApps.getShortcutBadgedIconDrawable(info, context.resources.displayMetrics.densityDpi)
        }.getOrNull()
        return LauncherApp(
            id = id,
            label = (info.shortLabel ?: info.longLabel ?: info.id).toString(),
            hue = (id.hashCode() and 0xFFFF) % 360f,
            icon = drawable?.let { icon(id) { it.toImage(side) } },
        )
    }

    /** Lets go of [shortcutId] of [pkg]: Android keeps a launcher's pins as one list per app. */
    fun unpin(context: Context, pkg: String, shortcutId: String, user: UserHandle) {
        if (Build.VERSION.SDK_INT < 26) return
        val launcherApps = context.getSystemService(LauncherApps::class.java)
        try {
            val query = LauncherApps.ShortcutQuery()
                .setPackage(pkg)
                .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED)
            val keep = launcherApps.getShortcuts(query, user).orEmpty().map { it.id }.filter { it != shortcutId }
            launcherApps.pinShortcuts(pkg, keep, user)
        } catch (e: RuntimeException) {
            // No longer the home app (SecurityException) or the user is locked: the pin stays
            // with Android, and the next look at the pins puts it back on the home screen.
        }
    }
}

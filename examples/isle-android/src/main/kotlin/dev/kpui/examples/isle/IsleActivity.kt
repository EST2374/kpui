package dev.kpui.examples.isle

import android.app.Activity
import android.app.ActivityOptions
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.AlarmClock
import android.provider.MediaStore
import android.text.format.DateFormat
import android.view.WindowInsetsController
import dev.kpui.CalendarDate
import dev.kpui.Image
import dev.kpui.Kpui
import dev.kpui.Rect
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.isle.AppKinds
import dev.kpui.examples.apps.isle.AppPixels
import dev.kpui.examples.apps.isle.IsleModel
import dev.kpui.examples.apps.isle.IsleView
import dev.kpui.examples.apps.launcher.AppCatalog
import dev.kpui.examples.apps.launcher.AppShortcut
import dev.kpui.examples.apps.launcher.LauncherApp
import dev.kpui.examples.apps.launcher.LauncherClock
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * The showcase launcher: the phone's apps on a ring about an island in 3D. An app like any
 * other, not a home app, and a package of its own: installing it leaves the example apps, and
 * the launcher for every day among them, as they are.
 */
class IsleActivity : Activity() {
    private val model by lazy {
        val now = Calendar.getInstance()
        val catalog = IsleCatalog(this)
        IsleModel(
            catalog, clock(),
            minuteNow = { Calendar.getInstance().let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) } },
            today = CalendarDate(now.get(Calendar.YEAR), now.get(Calendar.MONTH) + 1, now.get(Calendar.DAY_OF_MONTH)),
            settings = Kpui.settings("isle"),
            pixels = IconPixels,
            kinds = catalog,
        )
    }

    private var buttonsAtNight: Boolean? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setKpuiContent { IsleView(model) }
        model.observe { if (model.dark != buttonsAtNight) showButtons(model.dark) }
        // The page draws behind the navigation buttons itself.
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
    }

    /**
     * The sky behind the status bar always wants white signs, the bar behind the navigation
     * buttons dark ones by day. kpui gives both the same (FEEDBACK.md), so the buttons' are set
     * here, once its first frame has set its own.
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) showButtons(model.dark)
    }

    private fun showButtons(night: Boolean) {
        buttonsAtNight = night
        if (Build.VERSION.SDK_INT < 30) return
        val dark = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (night) 0 else dark, dark)
    }

    // Apps may have come or gone meanwhile, and the time has moved on.
    override fun onStart() {
        super.onStart()
        model.refresh()
        model.tick()
    }

    override fun onDestroy() {
        if (isFinishing) model.release()
        super.onDestroy()
    }

    private fun clock() = LauncherClock {
        val now = Date()
        val pattern = DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM")
        DateFormat.getTimeFormat(this).format(now) to DateFormat.format(pattern, now).toString()
    }
}

/** An icon's colours for its tile, averaged down from the picture the rest of the page shows. */
private object IconPixels : AppPixels {
    override fun of(app: LauncherApp, side: Int): IntArray? {
        val icon = app.icon?.platformImage as? Bitmap ?: return null
        val small = Bitmap.createScaledBitmap(icon, side, side, true)
        val pixels = IntArray(side * side)
        small.getPixels(pixels, 0, side, 0, 0, side, side)
        return pixels
    }
}

/** The installed apps, for looking at and opening: what [IsleActivity] needs of an [AppCatalog]. */
private class IsleCatalog(private val activity: Activity) : AppCatalog, AppKinds {
    private val launcherApps = activity.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
    private val user = Process.myUserHandle()

    // Read each time: the activity lives on when the user picks another display size.
    private val density get() = activity.resources.displayMetrics.density
    private val icons = HashMap<String, Image>()
    private val kinds = HashMap<String, Int>()

    /**
     * The category an app's developer gave it; many give none. The apps made with kpui are a
     * kind of their own, whatever they say they are: this is their launcher.
     */
    override fun of(app: LauncherApp): String? = if (app.id.startsWith("dev.kpui.")) "kpui" else when (kinds[app.id]) {
        ApplicationInfo.CATEGORY_GAME -> "Games"
        ApplicationInfo.CATEGORY_AUDIO, ApplicationInfo.CATEGORY_VIDEO, ApplicationInfo.CATEGORY_IMAGE -> "Media"
        ApplicationInfo.CATEGORY_SOCIAL -> "People"
        ApplicationInfo.CATEGORY_NEWS -> "News"
        ApplicationInfo.CATEGORY_MAPS -> "On the way"
        ApplicationInfo.CATEGORY_PRODUCTIVITY -> "Work"
        else -> null
    }

    override fun apps(): List<LauncherApp> = launcherApps.getActivityList(null, user)
        .filter { it.name != IsleActivity::class.java.name }
        .map { info ->
            val id = info.componentName.flattenToString()
            if (Build.VERSION.SDK_INT >= 26) kinds[id] = info.applicationInfo.category
            LauncherApp(
                id = id, label = info.label.toString(), hue = (id.hashCode() and 0xFFFF) % 360f,
                icon = icons.getOrPut(id) { info.getBadgedIcon(0).toImage((56 * density).toInt()) },
            )
        }

    /** The app's window opens out of its tile or icon at [from]. */
    override fun launch(app: LauncherApp, from: Rect?) {
        val component = ComponentName.unflattenFromString(app.id) ?: return
        val bounds = from?.let {
            android.graphics.Rect((it.left * density).toInt(), (it.top * density).toInt(), (it.right * density).toInt(), (it.bottom * density).toInt())
        }
        val options = bounds?.let {
            ActivityOptions.makeClipRevealAnimation(activity.window.decorView, it.left, it.top, it.width(), it.height()).toBundle()
        }
        // Removed or disabled since the list was read: the tap does nothing.
        quietly { launcherApps.startMainActivity(component, user, bounds, options) }
    }

    override fun showDetails(app: LauncherApp) {
        val component = ComponentName.unflattenFromString(app.id) ?: return
        quietly { launcherApps.startAppDetailsActivity(component, user, null, null) }
    }

    /** Android shows shortcuts to the home app only; without that role there are none. */
    override fun shortcuts(app: LauncherApp): List<AppShortcut> {
        if (Build.VERSION.SDK_INT < 25 || !launcherApps.hasShortcutHostPermission()) return emptyList()
        val component = ComponentName.unflattenFromString(app.id) ?: return emptyList()
        val query = LauncherApps.ShortcutQuery().setPackage(component.packageName).setActivity(component)
            .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC)
        var found = emptyList<AppShortcut>()
        quietly {
            found = launcherApps.getShortcuts(query, user).orEmpty().filter { it.isEnabled }.sortedBy { it.rank }
                .map { info ->
                    val icon = runCatching { launcherApps.getShortcutIconDrawable(info, activity.resources.displayMetrics.densityDpi) }.getOrNull()
                    AppShortcut(info.id, (info.shortLabel ?: info.longLabel ?: info.id).toString(), icon?.toImage((24 * density).toInt()))
                }
        }
        return found
    }

    override fun startShortcut(app: LauncherApp, shortcut: AppShortcut) {
        if (Build.VERSION.SDK_INT < 25) return
        val component = ComponentName.unflattenFromString(app.id) ?: return
        quietly { launcherApps.startShortcut(component.packageName, shortcut.id, null, null, user) }
    }

    override fun showClock() = quietly {
        activity.startActivity(Intent(AlarmClock.ACTION_SHOW_ALARMS))
    }

    override fun showCalendar() = quietly {
        activity.startActivity(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR))
    }

    /** The apps that answer a call, a message, a web page and a photo. */
    override fun defaultDock(): List<String> {
        val all = launcherApps.getActivityList(null, user).map { it.componentName }
        return listOf(
            Intent(Intent.ACTION_DIAL),
            Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")),
            Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")),
            Intent(MediaStore.ACTION_IMAGE_CAPTURE),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_GALLERY),
        ).mapNotNull { intent ->
            val found = activity.packageManager.resolveActivity(intent, 0)?.activityInfo ?: return@mapNotNull null
            // A package may hold several apps, as kpui's examples do: the activity itself first.
            val app = all.firstOrNull { it.packageName == found.packageName && it.className == found.name }
                ?: all.firstOrNull { it.packageName == found.packageName }
            app?.flattenToString()
        }.distinct()
    }

    /** Runs [action]; an app that is gone or a right taken away is no reason to fall over. */
    private inline fun quietly(action: () -> Unit) {
        try {
            action()
        } catch (e: ActivityNotFoundException) {
            android.util.Log.w("kpui-isle", "nothing opens it", e)
        } catch (e: SecurityException) {
            android.util.Log.w("kpui-isle", "not allowed", e)
        } catch (e: IllegalStateException) {
            android.util.Log.w("kpui-isle", "not available", e)
        }
    }
}

/** Draws an icon into a square bitmap, the picture kpui's Android renderer draws. */
private fun Drawable.toImage(side: Int): Image {
    val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    setBounds(0, 0, side, side)
    draw(Canvas(bitmap))
    return Image(side, side, bitmap)
}

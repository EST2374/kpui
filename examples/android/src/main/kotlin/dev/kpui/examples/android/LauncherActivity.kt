package dev.kpui.examples.android

import android.annotation.TargetApi
import android.app.Activity
import android.app.ActivityOptions
import android.app.SearchManager
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect as Pixels
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Parcel
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.ContactsContract
import android.provider.Settings
import android.text.format.DateFormat
import android.view.WindowInsets
import android.view.WindowManager
import dev.kpui.Image
import dev.kpui.Kpui
import dev.kpui.Rect
import dev.kpui.Subscription
import dev.kpui.android.setKpuiContent
import dev.kpui.android.KpuiView
import dev.kpui.examples.apps.contacts.Contact
import dev.kpui.examples.apps.launcher.AppCatalog
import dev.kpui.examples.apps.launcher.AppJob
import dev.kpui.examples.apps.launcher.AppShortcut
import dev.kpui.examples.apps.launcher.BarGround
import dev.kpui.examples.apps.launcher.DeviceValue
import dev.kpui.examples.apps.launcher.IconPack
import dev.kpui.examples.apps.launcher.IconShape
import dev.kpui.examples.apps.launcher.LauncherApp
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherSettings
import dev.kpui.examples.apps.launcher.LauncherStore
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.OwnIcon
import dev.kpui.examples.apps.launcher.PackPictures
import dev.kpui.examples.apps.launcher.SearchEngine
import dev.kpui.examples.apps.launcher.SettingsPage
import dev.kpui.examples.apps.launcher.ShellRunner
import dev.kpui.examples.apps.launcher.WallpaperTone
import dev.kpui.examples.apps.launcher.launcherSkins
import dev.kpui.examples.apps.statusbar.Backdrop
import dev.kpui.examples.apps.statusbar.StatusBarSwitch
import java.io.ByteArrayInputStream
import java.util.function.Consumer
import java.io.File
import java.io.IOException
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The launcher example as a home screen: Android offers it when the home button is pressed, and
 * it shows the installed apps over the user's wallpaper.
 */
class LauncherActivity : Activity() {
    private lateinit var catalog: AndroidAppCatalog
    private lateinit var model: LauncherModel
    private lateinit var widgets: AndroidWidgets
    private var wallpaper: WallpaperWatcher? = null
    private lateinit var systemWallpaper: SystemWallpaper

    // Whether the wallpaper's picture is wider than the screen shows of it, as last read: then
    // another part of it is behind the bars on another page.
    private var wideWallpaper = false
    private val blurListener = Consumer<Boolean> { on -> systemWallpaper.blurs = on }
    private var packagesChanged = false

    // Apps installed, removed or updated while the launcher was out of sight are read again when
    // it comes back, once; reading the list on every return would delay the home screen's first
    // frame (the wallpaper alone showed for a moment).
    private val packages = object : LauncherApps.Callback() {
        override fun onPackageAdded(packageName: String, user: UserHandle) = changed(packageName)
        override fun onPackageRemoved(packageName: String, user: UserHandle) = changed(packageName)
        override fun onPackageChanged(packageName: String, user: UserHandle) = changed(packageName)
        override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = changed(*packageNames)
        override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = changed(*packageNames)

        // Any app's shortcuts, often its dynamic ones: the pins are read again only when they
        // may show, since most such changes are not about them.
        override fun onShortcutsChanged(packageName: String, shortcuts: MutableList<ShortcutInfo>, user: UserHandle) {
            if (hasWindowFocus()) model.refreshPins() else pinsChanged = true
        }

        private fun changed(vararg names: String) {
            names.forEach(catalog::forget)
            readAgain()
        }
    }

    // Not the activity's own: the system holds on to who asked for a while after the callback is
    // gone, and with it the activity and every icon.
    private val installed by lazy { applicationContext.getSystemService(LauncherApps::class.java) }

    private fun readAgain() = if (hasWindowFocus()) model.refresh() else packagesChanged = true

    // A work profile made, taken away, paused or turned on.
    private val profiles = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = readAgain()
    }

    // What kpui's own status bar needs to know: whether this is in front, and what it is over.
    private var inFront = false
    private var barHidden = false
    private val signs = ArrayList<Subscription>()

    internal val skins by lazy { launcherSkins(Kpui.settings("launcher")) }
    private lateinit var home: LauncherView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The side key, which can start kpui only as this activity: the app it stands for first,
        // before the home screen is made behind it.
        if (savedInstanceState == null) SideKeyStart.handle(this, intent)
        catalog = AndroidAppCatalog(this)
        widgets = AndroidWidgets(this, savedInstanceState)
        lateinit var view: KpuiView
        // Asked before the view is made: the model is told of the wallpaper's host first.
        var shown: KpuiView? = null
        systemWallpaper = SystemWallpaper(WallpaperManager.getInstance(applicationContext), window) { shown }
        systemWallpaper.onRest = { if (wideWallpaper) readWallpaper() }
        model = LauncherModel(
            catalog, AndroidClock(this), store = PreferencesStore(this), widgetHost = widgets,
            contactSource = AndroidContacts(this), asker = AndroidAsker(this) { view }, guideNewUsers = true,
            commandRunner = ShellRunner("/system/bin/sh", File(filesDir, "home"), cacheDir),
            wallpaperHost = systemWallpaper,
        )
        widgets.onKeptMade = model::addMadeWidget
        widgets.onGone = model::dropGoneWidgets
        home = LauncherView(model, systemWallpaper = true, skins = skins)
        view = setKpuiContent { home }
        shown = view
        widgets.view = view
        // With kpui's status bar the system's is hidden (placeStatusBar), but its room is not
        // free: the insets go on saying so, or the home screen would move up into it.
        if (Build.VERSION.SDK_INT >= 30) view.setOnApplyWindowInsetsListener { v, insets ->
            val bars = WindowInsets.Type.statusBars()
            v.onApplyWindowInsets(
                if (StatusBarOverlay.current == null) insets
                else WindowInsets.Builder(insets).setInsets(bars, insets.getInsetsIgnoringVisibility(bars)).build(),
            )
        }
        StatusBarOverlay.onCurrent = ::placeStatusBar
        signs += model.observe(::placeStatusBar)
        signs += model.observeDrawer(::placeStatusBar)
        signs += skins.observe(::placeStatusBar)
        model.startClock()
        if (Build.VERSION.SDK_INT >= 27) wallpaper = WallpaperWatcher(this) { tone ->
            model.wallpaperTone = tone
            readWallpaper()
        }
        BadgeListener.onChange = ::showBadges
        showBadges(BadgeListener.counts)
        // On the main thread, where the model's state is changed.
        val main = Handler(Looper.getMainLooper())
        installed.registerCallback(packages, main)
        // Not in the way of the first frame.
        main.postDelayed({ if (!isDestroyed) Steps.goOn(this) }, STEPS_AFTER_MILLIS)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_MANAGED_PROFILE_ADDED)
            addAction(Intent.ACTION_MANAGED_PROFILE_REMOVED)
            addAction(Intent.ACTION_MANAGED_PROFILE_AVAILABLE)
            addAction(Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE)
        }
        // Only the system may send these, so nobody else needs to be kept out.
        registerReceiver(profiles, filter)
        // Not again when Android brings the activity back.
        if (savedInstanceState == null) offerSkin(intent, skins)
    }

    /**
     * Over the home screen kpui's status bar lets the wallpaper through, which takes the
     * system's away below it. Without kpui's bar the system's is there as ever.
     */
    private fun placeStatusBar() {
        val bar = StatusBarOverlay.current
        val hidden = bar != null && !bar.covering
        if (barHidden != hidden) {
            barHidden = hidden
            model.ownStatusBar = hidden
            hideSystemBar(window.decorView, hidden, ownSwipes = bar != null)
        }
        // Before Android 11 hideSystemBar leaves the system's where it is.
        bar?.homeInFront(if (inFront && Build.VERSION.SDK_INT >= 30) Backdrop(home.darkSigns, home.signsNeedShade) else null)
    }

    /**
     * Looks how bright the wallpaper is behind each bar. Android tells an app only about the
     * picture as a whole, which can be dark below a white sky, and shows the picture to those
     * that may manage all files, as kpui's file manager asks to; without that the whole
     * picture's tone has to do, or what a Samsung phone says ([SamsungWallpaper]).
     */
    private fun readWallpaper() {
        if (Build.VERSION.SDK_INT < 30 || !Environment.isExternalStorageManager()) {
            model.behindStatusBar = SamsungWallpaper.behind(contentResolver, SamsungWallpaper.STATUS_BAR)
            model.behindButtons = SamsungWallpaper.behind(contentResolver, SamsungWallpaper.BUTTONS)
            placeStatusBar()
            return
        }
        val screen = getSystemService(WindowManager::class.java).currentWindowMetrics
        val bars = screen.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars())
        val width = screen.bounds.width()
        val height = screen.bounds.height()
        val top = Pixels(0, 0, width, bars.top)
        // Turned, the three buttons are at a side.
        val buttons = when {
            bars.bottom > 0 -> Pixels(0, height - bars.bottom, width, height)
            bars.right > 0 -> Pixels(width - bars.right, 0, width, height)
            else -> Pixels(0, 0, bars.left, height)
        }
        val shift = systemWallpaper.offset
        thread(name = "wallpaper") {
            var wide = false
            val grounds = try {
                val manager = WallpaperManager.getInstance(applicationContext)
                // A live one has a picture too, but not the one that is seen.
                if (manager.wallpaperInfo != null) null
                else (manager.drawable as? BitmapDrawable)?.bitmap?.let { hardware ->
                    // A hardware bitmap has no pixels to read.
                    val picture = if (hardware.config == Bitmap.Config.HARDWARE) hardware.copy(Bitmap.Config.ARGB_8888, false) else hardware
                    wide = picture.width * height > picture.height * width
                    groundOf(picture, top, width, height, shift) to groundOf(picture, buttons, width, height, shift)
                }
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                wideWallpaper = wide
                model.behindStatusBar =
                    if (grounds != null) grounds.first else SamsungWallpaper.behind(contentResolver, SamsungWallpaper.STATUS_BAR)
                model.behindButtons =
                    if (grounds != null) grounds.second else SamsungWallpaper.behind(contentResolver, SamsungWallpaper.BUTTONS)
                placeStatusBar()
            }
        }
    }

    /**
     * What [picture] has at [bar] when it fills a screen of [width] by [height]; `null` for a bar
     * that is not there. Of a picture wider than the screen the part at [shift] shows, from its
     * left edge (0) to its right one (1): it moves with the pages ([SystemWallpaper]).
     */
    private fun groundOf(picture: Bitmap, bar: Pixels, width: Int, height: Int, shift: Float): BarGround? {
        if (bar.isEmpty) return null
        val scale = maxOf(width / picture.width.toFloat(), height / picture.height.toFloat())
        val left = ((picture.width - width / scale) * shift + bar.left / scale).toInt().coerceIn(0, picture.width - 1)
        val top = ((picture.height - height / scale) / 2 + bar.top / scale).toInt().coerceIn(0, picture.height - 1)
        val part = Bitmap.createBitmap(
            picture, left, top,
            (bar.width() / scale).toInt().coerceIn(1, picture.width - left),
            (bar.height() / scale).toInt().coerceIn(1, picture.height - top),
        )
        // One small copy averages the pixels.
        val upright = bar.height() > bar.width()
        val small = Bitmap.createScaledBitmap(part, if (upright) 2 else 16, if (upright) 16 else 2, true)
        fun half(from: Int) = (0 until 16).sumOf { i ->
            val along = from + i / 2
            Color.luminance(if (upright) small.getPixel(i % 2, along) else small.getPixel(along, i % 2)).toDouble()
        } / 16
        return BarGround.of(half(0), half(8))
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Turned, another strip of the wallpaper is behind the bar.
        readWallpaper()
        // In dark mode a skin may have another ground. The view hears of it after this.
        window.decorView.post(::placeStatusBar)
    }

    override fun onPause() {
        super.onPause()
        inFront = false
        placeStatusBar()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        systemWallpaper.attached()
        // Answers at once, and again when the phone starts or stops saving power.
        if (Build.VERSION.SDK_INT >= 31) windowManager.addCrossWindowBlurEnabledListener(blurListener)
    }

    override fun onDetachedFromWindow() {
        if (Build.VERSION.SDK_INT >= 31) windowManager.removeCrossWindowBlurEnabledListener(blurListener)
        super.onDetachedFromWindow()
    }

    override fun onDestroy() {
        // A second launcher activity may have taken over already.
        if (StatusBarOverlay.onCurrent == ::placeStatusBar) StatusBarOverlay.onCurrent = null
        if (BadgeListener.onChange == ::showBadges) BadgeListener.onChange = null
        signs.forEach { it.cancel() }
        wallpaper?.stop()
        installed.unregisterCallback(packages)
        unregisterReceiver(profiles)
        // A new language or wallpaper makes the launcher anew: the clock and the contacts of this
        // one would go on, and keep it and every app's icon in memory.
        model.release()
        skins.release()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        inFront = true
        placeStatusBar()
        if (packagesChanged || catalog.isDated()) {
            packagesChanged = false
            pinsChanged = false
            model.refresh()
        } else {
            // A shortcut pinned meanwhile (PinShortcutActivity) goes on the home screen now.
            if (pinsChanged) {
                pinsChanged = false
                model.refreshPins()
            }
            // The user may have allowed the badges in the system's settings meanwhile.
            model.checkNotificationAccess()
        }
        // What was counted while another launcher activity had the listener never came here.
        showBadges(BadgeListener.counts)
        // And the contacts, for the search.
        model.checkContactsAccess()
        model.tick()
        model.arrive()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // After unlocking, the focus comes back from the lock screen once it has gone; a finger
        // on the fingerprint sensor under the screen is still down then, on the home screen.
        if (hasFocus) model.arrive()
    }

    override fun onStart() {
        super.onStart()
        // Another wallpaper is chosen in the settings or the edit mode's page, away from here.
        systemWallpaper.still = SystemWallpaper.staysPut(WallpaperManager.getInstance(this).wallpaperInfo?.component)
        // Widgets update their views only while their host listens.
        widgets.startListening()
    }

    override fun onStop() {
        super.onStop()
        widgets.stopListening()
        // An app came in front, the screen went off or the recent apps are shown: coming back
        // shows the first page, out of the drawer and the edit mode, as Android's launchers do.
        model.leave()
    }

    /** The badges by app id, from the notifications counted per package. */
    private fun showBadges(byPackage: Map<String, Int>) {
        model.badges = model.apps.mapNotNull { app ->
            val pkg = componentOf(app.id)?.packageName ?: return@mapNotNull null
            val profile = app.id.substringAfter(PROFILE, "")
            byPackage[if (profile.isEmpty()) pkg else "$pkg$PROFILE$profile"]?.let { app.id to it }
        }.toMap()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        widgets.save(outState, model.page)
    }

    @Deprecated("Activity results")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (!widgets.onActivityResult(requestCode, resultCode)) super.onActivityResult(requestCode, resultCode, data)
    }

    companion object {
        /** How long after the start the launcher looks whether the steps are counted. */
        private const val STEPS_AFTER_MILLIS = 1_500L

        /**
         * Whether a shortcut was pinned or unpinned since the launcher last looked: set by
         * [PinShortcutActivity] and by Android's callback, read when the launcher comes back.
         * Starts set, so that the first return reads the pins.
         */
        @Volatile
        var pinsChanged = true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (SideKeyStart.handle(this, intent)) return
        offerSkin(intent, skins, again = true)
        // The home button while the launcher is already in front. Pressed in an app, the same
        // intent brings the launcher to the front: then it shows what the user left ([leave]).
        // Android's launcher tells the two apart this way.
        val broughtToFront = intent.flags and Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT != 0
        val alreadyHome = hasWindowFocus() && !broughtToFront
        if (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME) && alreadyHome) model.goHome()
    }
}

/**
 * What [ask] answers about a profile, or [gone] when the profile was removed meanwhile: Android
 * answers a question about a user that is no longer there with a [SecurityException].
 */
internal inline fun <T> whileThere(gone: T, ask: () -> T): T = try {
    ask()
} catch (e: SecurityException) {
    gone
}

/**
 * Tells [onTone] how light the system wallpaper is, now and whenever it changes ([toneOf]).
 */
@TargetApi(27)
private class WallpaperWatcher(context: Context, private val onTone: (WallpaperTone) -> Unit) {
    private val resolver = context.contentResolver
    private val manager = WallpaperManager.getInstance(context)
    private val listener = WallpaperManager.OnColorsChangedListener { colors, which ->
        if (which and WallpaperManager.FLAG_SYSTEM != 0) tell(colors)
    }

    // On the main thread, where the model's state is changed.
    private val main = Handler(Looper.getMainLooper())

    // Samsung's word comes some time after the wallpaper, and no colours with it.
    private val samsungs = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) = look()
    }

    init {
        look()
        manager.addOnColorsChangedListener(listener, main)
        for (setting in listOf(SamsungWallpaper.FONT, SamsungWallpaper.STATUS_BAR, SamsungWallpaper.BUTTONS)) {
            resolver.registerContentObserver(Settings.System.getUriFor(setting), false, samsungs)
        }
    }

    private fun look() = tell(manager.getWallpaperColors(WallpaperManager.FLAG_SYSTEM))

    private fun tell(colors: WallpaperColors?) =
        onTone(if (colors == null && SamsungWallpaper.isLight(resolver, SamsungWallpaper.FONT)) WallpaperTone.Bright else toneOf(colors))

    fun stop() {
        manager.removeOnColorsChangedListener(listener)
        resolver.unregisterContentObserver(samsungs)
    }
}

/**
 * How light a wallpaper of these [colors] is. Android 12 and later say of a picture whether dark
 * text reads all over it, which they do of few: a twentieth of dark places is too much. They
 * also say whether it is dark as a whole. A picture that is neither, a light one with dark places
 * or one in between, goes by how much of it has which colour ([sharesOf]), and is of unknown tone
 * where that cannot be told. Before Android 12 the main colour decides, the one most of the
 * picture has.
 */
@TargetApi(27)
internal fun toneOf(colors: WallpaperColors?): WallpaperTone {
    // Live wallpapers often report nothing (Samsung's own on a Galaxy S24 does).
    if (colors == null) return WallpaperTone.Unknown
    if (Build.VERSION.SDK_INT < 31) return WallpaperTone.ofMainColour(colors.primaryColor.luminance())
    if (colors.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0) return WallpaperTone.Light
    if (colors.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_THEME != 0) return WallpaperTone.Dark
    // Since Android 12 the main colour is the one to make a theme of, a strong colour and not
    // the one most of the picture has: of a pale pink picture with a few lines of a dark magenta
    // it is the magenta.
    return sharesOf(colors)?.let(WallpaperTone::ofShares) ?: WallpaperTone.Unknown
}

/**
 * The colours Android counted in the wallpaper's picture and how many of its pixels have each,
 * or `null` where they cannot be read. Android keeps them in [colors] but shows an app the three
 * main ones only; the rest travels with them when they are packed for another process. So this
 * packs them and reads what is there, and takes it only if all of it is as expected: the main
 * colour and the hints where they belong and nothing left over. Another Android that packs them
 * another way gets `null`.
 */
@TargetApi(31)
internal fun sharesOf(colors: WallpaperColors): List<Pair<Int, Int>>? {
    val parcel = Parcel.obtain()
    try {
        colors.writeToParcel(parcel, 0)
        parcel.setDataPosition(0)
        fun has(ints: Int) = parcel.dataAvail() >= ints * Int.SIZE_BYTES
        if (!has(1)) return null
        val main = parcel.readInt()
        // Android names three main colours, Samsung's seven.
        if (main !in 1..COUNTED_COLOURS || !has(main + 1)) return null
        val first = parcel.readInt()
        repeat(main - 1) { parcel.readInt() }
        if (first != colors.primaryColor.toArgb()) return null
        val all = parcel.readInt()
        if (all !in 1..COUNTED_COLOURS || parcel.dataAvail() != (all * 2 + 1) * Int.SIZE_BYTES) return null
        val shares = List(all) { parcel.readInt() to parcel.readInt() }
        if (parcel.readInt() != colors.colorHints || shares.any { it.second < 0 }) return null
        return shares
    } finally {
        parcel.recycle()
    }
}

/** More colours than Android ever counts in a wallpaper, or names as its main ones. */
private const val COUNTED_COLOURS = 4096

/** The request code of the question which app is the home app; its answer is looked up, not read. */
private const val REQUEST_HOME = 0x6B74

/** How large a picture of the user's own is kept for an icon: enough for the largest icon on the sharpest screen. */
private const val PICTURE_SIDE = 288

/** The part of an adaptive icon's layer that lies outside the icon, at each edge. */
private const val LAYER_EDGE = 1f / 6f

/**
 * An app's id is its component, and for an app of another profile that and the profile's serial
 * number after an `@`, which no component has: the same app can be there twice.
 */
internal const val PROFILE = '@'

private fun componentOf(id: String): ComponentName? = ComponentName.unflattenFromString(id.substringBefore(PROFILE))

/** Whose app [id] is; `null` when that profile is gone. */
private fun userOf(context: Context, id: String): UserHandle? {
    if (PROFILE !in id) return Process.myUserHandle()
    val serial = id.substringAfter(PROFILE).toLongOrNull() ?: return null
    return context.getSystemService(UserManager::class.java).getUserForSerialNumber(serial)
}

/** The installed apps, from [LauncherApps], with their icons drawn into bitmaps once. */
private class AndroidAppCatalog(private val context: Context) : AppCatalog {
    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val user = Process.myUserHandle()
    private val users = context.getSystemService(UserManager::class.java)
    private val iconSide = (56 * context.resources.displayMetrics.density).toInt()

    // As large as the menu of an app draws them.
    private val shortcutSide = (24 * context.resources.displayMetrics.density).toInt()
    private val icons = HashMap<String, Image>()

    // As last read, for the page "Your apps", which asks for each job.
    private var listed: List<LauncherApp> = emptyList()

    private val jobs = JobApps(context, { listed }) { info -> info.loadIcon(context.packageManager).toImage(iconSide) }

    // Not the launcher itself: starting it from itself would do nothing. The one in another
    // APK (the development build's beside the released app) is an app like any other.
    private fun activities(of: UserHandle = user): List<LauncherActivityInfo> =
        launcherApps.getActivityList(null, of).filter { it.componentName != ComponentName(context, LauncherActivity::class.java) }

    /** The profiles beside the user's own whose apps are shown, and whether each is one for work. */
    private fun profiles(): List<Pair<UserHandle, Boolean>> {
        if (Build.VERSION.SDK_INT < 26) return emptyList()
        val others = try {
            launcherApps.profiles.filter { it != user }
        } catch (e: SecurityException) {
            return emptyList()
        }
        if (Build.VERSION.SDK_INT < 35) return others.map { it to true }
        // The second copies of chat apps that some phones make are apps like any other. What is
        // meant to be hidden, such as Android's private space, stays so.
        return others.mapNotNull { profile ->
            when (whileThere(null) { launcherApps.getLauncherUserInfo(profile)?.userType }) {
                UserManager.USER_TYPE_PROFILE_MANAGED -> profile to true
                UserManager.USER_TYPE_PROFILE_CLONE -> profile to false
                else -> null
            }
        }
    }

    // The first one: a phone has one work profile.
    private fun workProfile(): UserHandle? = profiles().firstOrNull { it.second }?.first

    override fun workPaused(): Boolean? {
        if (Build.VERSION.SDK_INT < 28) return null
        // Only the home app may change it.
        return workProfile()?.takeIf { isHomeApp() }?.let { profile -> whileThere(null) { users.isQuietModeEnabled(profile) } }
    }

    override fun pauseWork(paused: Boolean) {
        if (Build.VERSION.SDK_INT < 28) return
        try {
            users.requestQuietModeEnabled(paused, workProfile() ?: return)
        } catch (e: SecurityException) {
            // Another home app was chosen since the button showed.
        }
    }

    override fun apps(): List<LauncherApp> {
        val activities = activities()
        // A profile can be removed between any two of these questions; Android then answers the
        // next one about it with a SecurityException, and its apps are simply not there any more.
        val others = profiles().mapNotNull { (profile, isWork) -> whileThere(null) { Triple(profile, isWork, activities(profile)) } }
        val today = dayOfMonth()
        if (today != day) {
            day = today
            pack?.let { pack -> icons.keys.removeAll { it.substringBefore(PROFILE) in pack.dated } }
        }
        openPack(activities + others.flatMap { it.third })
        val own = activities.map { info ->
            val id = info.componentName.flattenToString()
            LauncherApp(
                id = id,
                label = info.label.toString(),
                hue = (id.hashCode() and 0xFFFF) % 360f,
                icon = icons.getOrPut(id) { info.picture(id).kept(id) },
            )
        }.also { listed = it }
        return own + others.flatMap { (profile, isWork, infos) ->
            whileThere(emptyList()) { appsOf(profile, isWork, infos) }
        }
    }

    private fun appsOf(profile: UserHandle, isWork: Boolean, infos: List<LauncherActivityInfo>): List<LauncherApp> {
        val serial = users.getSerialNumberForUser(profile)
        return infos.map { info ->
            val component = info.componentName.flattenToString()
            val id = "$component$PROFILE$serial"
            LauncherApp(
                id = id,
                label = info.label.toString(),
                hue = (component.hashCode() and 0xFFFF) % 360f,
                icon = icons.getOrPut(id) { info.picture(id).with { badged(it, profile) }.kept(id) },
                isWork = isWork,
            )
        }
    }

    override fun isAbsent(id: String): Boolean {
        val name = componentOf(id)?.packageName ?: return false
        val user = userOf(context, id) ?: return false
        fun info(flags: Int): ApplicationInfo? = try {
            if (Build.VERSION.SDK_INT >= 26) launcherApps.getApplicationInfo(name, flags, user) else context.packageManager.getApplicationInfo(name, flags)
        } catch (e: PackageManager.NameNotFoundException) {
            null
        }
        // Its files are gone, or it would be found without the flag, but nobody uninstalled it.
        val known = info(PackageManager.MATCH_UNINSTALLED_PACKAGES) ?: return false
        return known.enabled && known.flags and ApplicationInfo.FLAG_INSTALLED != 0 && info(0) == null
    }

    /** [icon] with the system's sign for [profile], a small briefcase for one for work. */
    private fun badged(icon: Image, profile: UserHandle): Image {
        val plain = BitmapDrawable(context.resources, icon.platformImage as Bitmap)
        // An icon is made when it is first shown, which can be after its profile was removed.
        return whileThere(icon) { context.packageManager.getUserBadgedIcon(plain, profile).toImage(iconSide) }
    }

    // The icon pack the settings name, and what was read of it: only what it has for the apps
    // that are installed, so a new app has it read again.
    private var packId: String? = null
    private var pack: AndroidIconPack? = null
    private var day = dayOfMonth()

    private fun dayOfMonth() = Calendar.getInstance().get(Calendar.DAY_OF_MONTH)

    /** Whether some icon shows another day than today's. */
    fun isDated(): Boolean = pack?.dated.orEmpty().isNotEmpty() && dayOfMonth() != day

    private fun openPack(activities: List<LauncherActivityInfo>) {
        val id = packId ?: return
        val ids = activities.mapTo(HashSet()) { it.componentName.flattenToString() }
        if (pack?.wanted?.containsAll(ids) != true) pack = AndroidIconPack.open(context, id, ids)
    }

    override fun iconPacks(): List<IconPack> = installedIconPacks(context, iconSide)

    override fun useIconPack(id: String?) {
        if (id == packId) return
        packId = id
        pack = null
        icons.clear()
    }

    /** Has the icons of the package [name] drawn again: it was installed, updated or removed. */
    fun forget(name: String) {
        clockApps = null
        if (name == packId) {
            pack = null
            icons.clear()
        }
        icons.keys.removeAll { componentOf(it)?.packageName == name || ownIcons[it]?.pack == name }
    }

    private var shape = IconShape.System

    override fun shapeIcons(shape: IconShape) {
        if (shape == this.shape) return
        this.shape = shape
        icons.clear()
    }

    // The icons the user picked for single apps, and where pictures of their own are kept.
    private var ownIcons: Map<String, OwnIcon> = emptyMap()
    private val ownPictures = File(context.filesDir, "launcher-icons")

    override fun useOwnIcons(icons: Map<String, OwnIcon>) {
        val before = ownIcons
        ownIcons = icons
        for (id in before.keys + icons.keys) if (before[id] != icons[id]) this.icons.remove(id)
    }

    override suspend fun picturesOf(pack: String, app: String): PackPictures =
        withContext(Dispatchers.IO) { picturesOfPack(context, pack, app.substringBefore(PROFILE)) }

    override suspend fun picture(icon: OwnIcon): Image? = withContext(Dispatchers.IO) { drawnOwn(icon) }

    private fun drawnOwn(icon: OwnIcon): Image? = ownPicture(icon)?.image

    private fun ownPicture(icon: OwnIcon): Picture? {
        val pack = icon.pack
        if (pack != null) {
            val drawable = pictureOfPack(context, pack, icon.picture) ?: return null
            // Read again only for a picture that can turn: a pack's file is long.
            val hands = if (!drawable.hasHands) null else (this.pack?.takeIf { it.id == pack }?.clocks ?: clocksOfPack(context, pack))[icon.picture]
            return drawable.picture(hands) { it.shaped() }
        }
        val bitmap = BitmapFactory.decodeFile(File(ownPictures, icon.picture).path) ?: return null
        val drawable = BitmapDrawable(context.resources, bitmap)
        // A photo fills the icon's shape; what brings a form of its own, as a logo, keeps it.
        if (bitmap.hasOwnForm || Build.VERSION.SDK_INT < 26) return Picture(drawable.toImage(iconSide))
        return Picture(AdaptiveIconDrawable(InsetDrawable(drawable, LAYER_EDGE), null).shaped())
    }

    override val takesPictures: Boolean get() = true

    override suspend fun keepPicture(bytes: ByteArray): OwnIcon? = withContext(Dispatchers.IO) {
        val square = squareOf(bytes, PICTURE_SIDE) ?: return@withContext null
        ownPictures.mkdirs()
        // A new name each time: an icon that changed is told from the one before by it.
        val file = File.createTempFile("icon", ".png", ownPictures)
        file.outputStream().use { square.compress(Bitmap.CompressFormat.PNG, 100, it) }
        OwnIcon(null, file.name)
    }

    override fun forgetPicture(icon: OwnIcon) {
        File(ownPictures, icon.picture).delete()
    }

    private fun LauncherActivityInfo.picture(id: String): Picture {
        ownIcons[id]?.let(::ownPicture)?.let { return it }
        // The sign of another profile comes on top of the finished icon ([badged]).
        val component = id.substringBefore(PROFILE)
        pack?.iconOf(component, day)?.let { (icon, hands) -> return icon.picture(hands) { it.shaped() } }
        val framed = { own: Drawable -> pack?.framed(component, own, iconSide) ?: own.shaped() }
        val clock = clockApps()[component]
        clock?.icon()?.let { return it.picture(clock.hands, framed) }
        return Picture(framed(getIcon(0)))
    }

    // The clocks among the icons, by the app's id, with what draws them for the time it then is.
    private val clocks = HashMap<String, () -> Image>()

    private fun Picture.kept(id: String): Image {
        if (again == null) clocks.remove(id) else clocks[id] = again
        return image
    }

    override fun clockIcons(): Map<String, Image> {
        // An icon that was let go is drawn anew with the apps, and may be no clock any more.
        clocks.keys.retainAll(icons.keys)
        return clocks.mapValues { (_, draw) -> draw() }.also { icons.putAll(it) }
    }

    // The apps whose own icon is a clock, asked for when an icon is needed.
    private var clockApps: Map<String, ClockApp>? = null

    private fun clockApps() = clockApps ?: clockAppsOn(context).also { clockApps = it }

    private fun Drawable.shaped(): Image {
        if (shape == IconShape.System || Build.VERSION.SDK_INT < 26) return toImage(iconSide)
        return (this as? AdaptiveIconDrawable)?.cutTo(shape, iconSide) ?: toImage(iconSide)
    }

    /**
     * Starts [app] out of its icon at [from]: the app's window grows from there, as it does from
     * Android's own launchers, instead of the system's default animation.
     */
    override fun launch(app: LauncherApp, from: Rect?) {
        val pin = PinnedShortcuts.parse(app.id)
        val component = if (pin == null) componentOf(app.id) ?: return else null
        val density = context.resources.displayMetrics.density
        val bounds = from?.let {
            android.graphics.Rect(
                (it.x * density).toInt(), (it.y * density).toInt(),
                ((it.x + it.width) * density).toInt(), ((it.y + it.height) * density).toInt(),
            )
        }
        val root = (context as? Activity)?.window?.decorView
        val options = if (bounds != null && root != null) {
            ActivityOptions.makeClipRevealAnimation(root, bounds.left, bounds.top, bounds.width(), bounds.height()).toBundle()
        } else {
            null
        }
        try {
            if (pin != null) {
                launcherApps.startShortcut(pin.first, pin.second, bounds, options, user)
            } else {
                launcherApps.startMainActivity(component ?: return, userOf(context, app.id) ?: return, bounds, options)
            }
        } catch (e: RuntimeException) {
            // Removed or disabled since the list was read (ActivityNotFoundException,
            // SecurityException, IllegalStateException for a shortcut): the home screen stays.
            tell(
                context,
                if (isAbsent(app.id)) "This app is on an SD card that is not in the phone, or not ready yet"
                else "${app.label} cannot be opened. It may have been removed or turned off",
            )
        }
    }

    override fun hasNotificationAccess(): Boolean = BadgeListener.isAllowed(context)

    override fun requestNotificationAccess() {
        val listener = ComponentName(context, BadgeListener::class.java)
        val intent = if (Build.VERSION.SDK_INT >= 30) {
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, listener.flattenToString())
        } else {
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        }
        start(intent, NO_NOTIFICATION_ACCESS_PAGE)
    }

    override fun isHomeApp(): Boolean {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        // Without a choice made this is the system's chooser, which is not this app either.
        return context.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == context.packageName
    }

    // Whether the system's question was asked: after "Don't ask again" it answers no by itself,
    // without showing anything, so a second tap goes to the settings.
    private var askedForHome = false

    override fun requestHomeApp() {
        val roles = if (Build.VERSION.SDK_INT >= 29) context.getSystemService(RoleManager::class.java) else null
        if (Build.VERSION.SDK_INT >= 29 && !askedForHome && context is Activity && roles?.isRoleAvailable(RoleManager.ROLE_HOME) == true) {
            askedForHome = true
            // For a result, although onResume looks by itself: the system wants to know who asks.
            try {
                context.startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), REQUEST_HOME)
                return
            } catch (e: ActivityNotFoundException) {
                // No such question on this system: its settings, then.
            }
        }
        start(Intent(Settings.ACTION_HOME_SETTINGS), "This phone does not show the page. Look for “default apps” in its settings")
    }

    override fun statusBar(): Boolean = StatusBarSwitch.isOn(Kpui.settings(StatusBarSwitch.STORE))

    override fun setStatusBar(on: Boolean) = StatusBarSwitch.set(Kpui.settings(StatusBarSwitch.STORE), on)

    override fun showNotifications() {
        // With kpui's own status bar on, its panel comes instead of the system's.
        if (LockService.openPanel()) return
        // StatusBarManager.expandNotificationsPanel is hidden API, but on the list that apps may
        // call (launchers do, for this very gesture); it needs EXPAND_STATUS_BAR, which is granted
        // at install. A system that refuses it leaves the swipe without effect.
        try {
            val statusBar = context.getSystemService("statusbar") ?: return
            statusBar.javaClass.getMethod("expandNotificationsPanel").invoke(statusBar)
        } catch (e: ReflectiveOperationException) {
        } catch (e: RuntimeException) {
        }
    }

    override fun hasLockAccess(): Boolean = LockService.canLock

    override fun requestLockAccess() {
        // The page of one service is only for the system's own apps
        // (ACTION_ACCESSIBILITY_DETAILS_SETTINGS); the list is where the user finds it.
        start(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    override fun lockScreen() = LockService.lock()

    override fun showDetails(app: LauncherApp) {
        val component = PinnedShortcuts.parse(app.id)?.let { (pkg, _) ->
            // A shortcut's app: its page needs a component, and any of the app's will do.
            launcherApps.getActivityList(pkg, user).firstOrNull()?.componentName
        } ?: componentOf(app.id) ?: return
        launcherApps.startAppDetailsActivity(component, if (PinnedShortcuts.parse(app.id) != null) user else userOf(context, app.id) ?: return, null, null)
    }

    override fun pinnedShortcuts(): List<LauncherApp>? = PinnedShortcuts.read(context, user)?.map { info ->
        PinnedShortcuts.toApp(context, info, iconSide) { id, make -> icons.getOrPut(id, make) }
    }

    override fun unpin(pin: LauncherApp) {
        val (pkg, id) = PinnedShortcuts.parse(pin.id) ?: return
        PinnedShortcuts.unpin(context, pkg, id, user)
    }

    /**
     * The app's shortcuts, static ones from its manifest first, then those it publishes while
     * running and those the user pinned, each by the app's rank. Only the default home app may
     * read them; any other launcher gets none instead of an exception.
     */
    override fun shortcuts(app: LauncherApp): List<AppShortcut> {
        if (Build.VERSION.SDK_INT < 25 || !launcherApps.hasShortcutHostPermission()) return emptyList()
        if (PinnedShortcuts.parse(app.id) != null) return emptyList()
        val component = componentOf(app.id) ?: return emptyList()
        val user = userOf(context, app.id) ?: return emptyList()
        val query = LauncherApps.ShortcutQuery()
            .setPackage(component.packageName)
            .setActivity(component)
            .setQueryFlags(
                LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                    LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                    LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED,
            )
        val found = try {
            launcherApps.getShortcuts(query, user).orEmpty()
        } catch (e: SecurityException) {
            // The user chose another home app since the check.
            return emptyList()
        } catch (e: IllegalStateException) {
            // The app's profile is paused or locked.
            return emptyList()
        }
        return found
            .filter { it.isEnabled }
            .sortedWith(compareBy({ !it.isDeclaredInManifest }, { it.rank }))
            // No more than are shown: every icon is drawn while the menu opens.
            .take(LauncherModel.MAX_SHORTCUTS)
            .map { info ->
                val icon = runCatching { launcherApps.getShortcutIconDrawable(info, context.resources.displayMetrics.densityDpi) }.getOrNull()
                AppShortcut(info.id, (info.shortLabel ?: info.longLabel ?: info.id).toString(), icon?.toImage(shortcutSide))
            }
    }

    override fun startShortcut(app: LauncherApp, shortcut: AppShortcut) {
        if (Build.VERSION.SDK_INT < 25) return
        val component = componentOf(app.id) ?: return
        try {
            launcherApps.startShortcut(component.packageName, shortcut.id, null, null, userOf(context, app.id) ?: return)
        } catch (e: RuntimeException) {
            // Removed or disabled since the menu opened (ActivityNotFoundException,
            // IllegalStateException), or no longer the home app (SecurityException).
            tell(context, "“${shortcut.label}” cannot be opened. ${app.label} may have taken it away")
        }
    }

    override fun canUninstall(app: LauncherApp): Boolean {
        if (PinnedShortcuts.parse(app.id) != null) return false
        val component = componentOf(app.id) ?: return false
        val info = try {
            if (PROFILE !in app.id || Build.VERSION.SDK_INT < 26) context.packageManager.getApplicationInfo(component.packageName, 0)
            else launcherApps.getApplicationInfo(component.packageName, 0, userOf(context, app.id) ?: return false)
        } catch (e: PackageManager.NameNotFoundException) {
            return false
        }
        return info.flags and ApplicationInfo.FLAG_SYSTEM == 0
    }

    override fun appsFor(job: AppJob): List<LauncherApp> = jobs.appsFor(job)
    override fun isKpui(app: LauncherApp): Boolean = jobs.isKpui(app)
    override fun systemChoice(job: AppJob): String? = jobs.systemChoice(job)
    override fun canAskFor(job: AppJob, app: LauncherApp): Boolean = jobs.canAskFor(job, app)
    override fun openSystemChoice(job: AppJob) = jobs.openSystemChoice(job)
    override fun chose(apps: Map<String, String>) = ChosenApps.keep(apps)

    // The clock the user chose ("Your apps"). Without one, kpui's own (W1), where the APK carries
    // it or it is installed as an app of its own: the system would ask which clock to open,
    // since Samsung's answers the same intent.
    override fun showClock(app: LauncherApp?) {
        val alarms = Intent(AlarmClock.ACTION_SHOW_ALARMS)
        if (app != null && jobs.open(app, alarms)) return
        val opened = startFirst(context, Intent(alarms).setClass(context, ClockActivity::class.java), Intent(alarms).setPackage(RELEASED_APPS[AppJob.Clock]), alarms)
        if (!opened) tell(context, "This device has no clock app")
    }

    // The calendar the user chose; without one kpui's own (W12), in this APK or installed as an
    // app of its own, and without that the phone's.
    override fun showCalendar(app: LauncherApp?) {
        if (app != null && jobs.open(app)) return
        val opened = startFirst(
            context, Intent(Intent.ACTION_MAIN).setClass(context, CalendarActivity::class.java),
            Intent(Intent.ACTION_MAIN).setClassName(RELEASED_APPS.getValue(AppJob.Calendar), CalendarActivity::class.java.name),
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR),
        )
        if (!opened) tell(context, "This device has no calendar app")
    }

    // The system's picker (on a Galaxy, Samsung's wallpaper settings), or a choice of the apps
    // that set wallpapers where there are several.
    override fun pickWallpaper() = start(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), null))

    // English labels, as the launcher's own; the keywords add the German words of the phone
    // this is tried on, and what people type for each page.
    override fun settingsPages(): List<SettingsPage> = listOf(
        SettingsPage(Settings.ACTION_WIFI_SETTINGS, "Wi-Fi", listOf("WLAN", "Network", "Netzwerk", "Internet")),
        SettingsPage(Settings.ACTION_BLUETOOTH_SETTINGS, "Bluetooth"),
        SettingsPage(Settings.ACTION_DISPLAY_SETTINGS, "Display", listOf("Bildschirm", "Anzeige", "Brightness", "Helligkeit", "Dark mode")),
        SettingsPage(Settings.ACTION_SOUND_SETTINGS, "Sound", listOf("Ton", "Volume", "Lautstärke", "Ringtone", "Klingelton")),
        SettingsPage(Intent.ACTION_POWER_USAGE_SUMMARY, "Battery", listOf("Akku", "Power")),
        SettingsPage(Settings.ACTION_LOCATION_SOURCE_SETTINGS, "Location", listOf("Standort", "GPS")),
        SettingsPage(Settings.ACTION_AIRPLANE_MODE_SETTINGS, "Aeroplane mode", listOf("Airplane mode", "Flugmodus", "Flight")),
        SettingsPage(Settings.ACTION_DATA_USAGE_SETTINGS, "Mobile data", listOf("Mobile Daten", "Data usage")),
        SettingsPage(Settings.ACTION_NFC_SETTINGS, "NFC", listOf("Contactless", "Kontaktlos")),
        SettingsPage(Settings.ACTION_INTERNAL_STORAGE_SETTINGS, "Storage", listOf("Speicher")),
        SettingsPage(Settings.ACTION_APPLICATION_SETTINGS, "Apps", listOf("Anwendungen")),
        SettingsPage(Settings.ACTION_SECURITY_SETTINGS, "Security", listOf("Sicherheit", "Lock screen", "Sperrbildschirm")),
        SettingsPage(Settings.ACTION_ACCESSIBILITY_SETTINGS, "Accessibility", listOf("Bedienungshilfen", "TalkBack")),
        SettingsPage(Settings.ACTION_LOCALE_SETTINGS, "Language", listOf("Sprache")),
        SettingsPage(Settings.ACTION_DATE_SETTINGS, "Date and time", listOf("Datum", "Uhrzeit")),
        SettingsPage(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, "Developer options", listOf("Entwickleroptionen", "USB debugging")),
        SettingsPage(Settings.ACTION_SETTINGS, "Settings", listOf("Einstellungen")),
    )

    override fun showContact(contact: Contact) =
        start(Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, contact.id)))

    override fun openSettings(page: SettingsPage) = start(Intent(page.id), "This phone has no page “${page.label}” in its settings")

    override suspend fun deviceValues(): List<DeviceValue> = withContext(Dispatchers.IO) { readDeviceValues(context) }

    override fun searchWeb(query: String, engine: SearchEngine) {
        engine.address(query)?.let { return start(Intent(Intent.ACTION_VIEW, Uri.parse(it))) }
        val search = Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, query)
        try {
            context.startActivity(search.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (e: ActivityNotFoundException) {
            // No app answers web searches (some browsers do not): the browser gets the search,
            // with the engine the launcher starts out with.
        } catch (e: SecurityException) {
        }
        LauncherSettings().searchEngine.address(query)?.let { start(Intent(Intent.ACTION_VIEW, Uri.parse(it))) }
    }

    /**
     * Starts [intent] in a task of its own, or says [otherwise] when no app answers it or the one
     * that does wants a permission this launcher lacks: a tap must never end the home screen.
     */
    private fun start(intent: Intent, otherwise: String = NO_APP) {
        startOrTell(context, otherwise, intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun uninstall(app: LauncherApp) {
        val component = componentOf(app.id) ?: return
        // The system asks the user; the launcher hears of the result when it is resumed.
        val intent = Intent(Intent.ACTION_DELETE, Uri.fromParts("package", component.packageName, null))
            .putExtra(Intent.EXTRA_USER, userOf(context, app.id) ?: return)
        startOrTell(context, "${app.label} cannot be uninstalled from here. Try it in the phone's settings, under Apps", intent)
    }

    /** The apps that answer a call, a message, a web page and a photo, as the phone's own launcher does. */
    override fun defaultDock(): List<String> {
        val intents = listOf(
            Intent(Intent.ACTION_DIAL),
            Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")),
            Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")),
            Intent(MediaStore.ACTION_IMAGE_CAPTURE),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_GALLERY),
        )
        // Without the icons, which are not drawn before the launcher knows their shape.
        val all = activities()
        return intents.mapNotNull { intent ->
            val pkg = context.packageManager.resolveActivity(intent, 0)?.activityInfo?.packageName ?: return@mapNotNull null
            all.firstOrNull { it.componentName.packageName == pkg }?.componentName?.flattenToString()
        }.distinct()
    }
}

/** Whether a picture has a form of its own, as a logo does: it does not reach its corners. */
private val Bitmap.hasOwnForm: Boolean
    get() = hasAlpha() && listOf(0 to 0, width - 1 to 0, 0 to height - 1, width - 1 to height - 1).any { (x, y) -> Color.alpha(getPixel(x, y)) < 255 }

/**
 * The picture in the file [bytes] as a square [side] wide: a photo's middle, upright, and a logo
 * whole. `null` when it is no picture.
 */
private fun squareOf(bytes: ByteArray, side: Int): Bitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    val shorter = minOf(options.outWidth, options.outHeight)
    if (shorter <= 0) return null
    options.inJustDecodeBounds = false
    options.inSampleSize = maxOf(1, Integer.highestOneBit(shorter / side))
    val picture = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
    val turned = try {
        ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    } catch (e: IOException) {
        ExifInterface.ORIENTATION_NORMAL
    }
    val edge = if (picture.hasOwnForm) maxOf(picture.width, picture.height) else minOf(picture.width, picture.height)
    val square = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    Canvas(square).apply {
        translate(side / 2f, side / 2f)
        when (turned) {
            ExifInterface.ORIENTATION_ROTATE_90 -> rotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> rotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> rotate(270f)
        }
        scale(side / edge.toFloat(), side / edge.toFloat())
        drawBitmap(picture, -picture.width / 2f, -picture.height / 2f, Paint(Paint.FILTER_BITMAP_FLAG))
    }
    return square
}

/** Draws a drawable into a square bitmap, the picture kpui's Android renderer draws. */
internal fun Drawable.toImage(side: Int): Image {
    val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    setBounds(0, 0, side, side)
    draw(Canvas(bitmap))
    return Image(side, side, bitmap)
}

/**
 * The icon's two layers without the system's mask, cut to [shape]. The layers are half as wide
 * again as what shows of them.
 */
@TargetApi(26)
private fun AdaptiveIconDrawable.cutTo(shape: IconShape, side: Int): Image {
    val whole = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(whole)
    val outside = (side * AdaptiveIconDrawable.getExtraInsetFraction()).toInt()
    for (layer in listOfNotNull(background, foreground)) {
        layer.setBounds(-outside, -outside, side + outside, side + outside)
        layer.draw(canvas)
    }
    // Filled with the picture and not clipped to the path: a clip leaves the edge jagged.
    val cut = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    val corners = shape.corners(side.toFloat())
    val path = Path().apply {
        val (topLeft, topRight, bottomRight, bottomLeft) = corners
        val radii = floatArrayOf(topLeft, topLeft, topRight, topRight, bottomRight, bottomRight, bottomLeft, bottomLeft)
        addRoundRect(0f, 0f, side.toFloat(), side.toFloat(), radii, Path.Direction.CW)
    }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.shader = BitmapShader(whole, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    Canvas(cut).drawPath(path, paint)
    return Image(side, side, cut)
}

/** The launcher's layout in the app's `SharedPreferences`, which outlive the process. */
private class PreferencesStore(context: Context) : LauncherStore {
    private val preferences = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    override fun load(): String? = preferences.getString("layout", null)

    override fun save(text: String) {
        preferences.edit().putString("layout", text).apply()
    }

    override fun keep(name: String, text: String) {
        val key = "layout.$name"
        if (!preferences.contains(key)) preferences.edit().putString(key, text).apply()
    }
}

/** The time in the user's 12- or 24-hour format, and the date in their language. */
private class AndroidClock(private val context: Context) : LauncherClock {
    override fun now(): Pair<String, String> {
        val now = Date()
        val time = DateFormat.getTimeFormat(context).format(now)
        val pattern = DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM")
        return time to DateFormat.format(pattern, now).toString()
    }
}

package dev.kpui.examples.android

import android.accessibilityservice.AccessibilityService
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.StatusBarNotification
import android.telephony.SignalStrength
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.text.format.DateFormat
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View as AndroidView
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import dev.kpui.Image
import dev.kpui.PlatformRequest
import dev.kpui.android.KpuiView
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.statusbar.Backdrop
import dev.kpui.examples.apps.statusbar.BarNotification
import dev.kpui.examples.apps.statusbar.BarStatus
import dev.kpui.examples.apps.statusbar.Cutout
import dev.kpui.examples.apps.statusbar.MediaCardView
import dev.kpui.examples.apps.statusbar.MediaKey
import dev.kpui.examples.apps.statusbar.ShadePanelView
import dev.kpui.examples.apps.statusbar.StatusBarModel
import dev.kpui.examples.apps.statusbar.StatusBarPlatform
import dev.kpui.examples.apps.statusbar.StatusBarView
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * kpui's own status bar over the system's, in every app (LAUNCHER-ROADMAP.md, H17): a small
 * window along the top edge that takes its touches, and the panel in a second window that is there
 * only while it shows. Both are accessibility overlays, the one kind of window that lies over
 * the system's bar; [service] is the launcher's accessibility service, which opens this while
 * the user has the bar turned on.
 *
 * The system's bar is still there underneath, and comes back wherever this one steps aside: on
 * the lock screen, in apps that hide the status bar, and when it is turned off.
 */
internal class StatusBarOverlay private constructor(private val service: AccessibilityService) : StatusBarPlatform {
    private val main = Handler(Looper.getMainLooper())
    private val windows = service.getSystemService(WindowManager::class.java)
    private val density get() = service.resources.displayMetrics.density
    private val model = StatusBarModel(AndroidPhoneSettings(service, NoAsker), this)

    // What reads the notifications' icons, off the main thread: loading one opens its app's
    // resources.
    private val worker = Executors.newSingleThreadExecutor()
    private val glyphs = HashMap<String, Image>()

    // The notifications as posted, by key, for their intents. Main thread only.
    private var posted: Map<String, StatusBarNotification> = emptyMap()
    private var reading = 0

    private var locked = false
    private var immersive = false
    private var held = false

    // The home screen in front, which hides the system's bar for this one to be see-through.
    private var home: Backdrop? = null
    private var homeChanged = 0L

    // Where the panel's window goes: all of the screen but the navigation buttons.
    private var panelX = 0
    private var panelWidth = WindowManager.LayoutParams.MATCH_PARENT
    private var panelHeight = WindowManager.LayoutParams.MATCH_PARENT
    private var closed = false

    private val bar = BarHolder(service)
    private var panel: KpuiView? = null

    // The player's card, in a window of its own from the bar down.
    private var card: KpuiView? = null
    private val player = PlayerWatcher(service, worker, ::describePlayer) { if (!closed) model.media = it }

    private inner class BarHolder(context: Context) : FrameLayout(context) {
        val content = KpuiView(context).apply { isOverlay = true }

        init {
            content.setContent(StatusBarView(model))
            addView(content)
        }

        private var downY = 0f
        private var onPill = false

        private fun grip() {
            cover(true)
            hold(true)
        }

        private fun pillEnd(): Float = (model.cutout?.left?.times(density) ?: (width / 2f))

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            keepSwipes(this)
        }

        // While a finger is on it, the window has the focus: see keepSwipes.
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downY = event.y
                    // A tap on the song's pill opens its card, below which the wallpaper stays:
                    // there the bar covers it only once the finger pulls.
                    onPill = home != null && model.pill && event.x < pillEnd()
                    if (!onPill) grip()
                }
                MotionEvent.ACTION_MOVE -> if (onPill && event.y > downY + PULL_STARTS * density) {
                    onPill = false
                    grip()
                }
                MotionEvent.ACTION_UP -> {
                    hold(false)
                    main.post(::uncover)
                }
                MotionEvent.ACTION_CANCEL -> {
                    hold(false)
                    // A flick can be faster than the focus. The finger is with the system's shade
                    // now: that goes, and the panel comes by itself.
                    if (event.y > downY + ViewConfiguration.get(context).scaledTouchSlop) main.post(::takeOver)
                    main.post(::uncover)
                }
            }
            return super.dispatchTouchEvent(event)
        }

    }

    private fun start() {
        measure()
        locked = isLocked()
        windows.addView(bar, barParams())
        stepAside()
        listen()
        readClock()
        readBattery(service.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)))
        readQuiet()
        readMobile(null)
        BadgeListener.onPosted = ::readNotifications
        readNotifications()
        model.refresh()
        StatusBarGrounds.onChange = { model.ground = it }
        watchImmersive()
    }

    /**
     * Whether the app in front hides the status bar. A window that lies above the system's bar is
     * told nothing about it in its own insets, and nothing reports a change, so the display is
     * asked, and only while the screen is on.
     */
    private val watchImmersive = object : Runnable {
        override fun run() {
            if (closed || locked || Build.VERSION.SDK_INT < 30) return
            val hidden = quiet { !windows.maximumWindowMetrics.windowInsets.isVisible(WindowInsets.Type.statusBars()) } ?: false
            // The panel takes the focus, and with it the say about the bars, as the bar does under a finger.
            // The home screen hides the system's bar for this one, and an app that comes in front
            // of it takes a moment to bring it back.
            val settled = home == null && SystemClock.uptimeMillis() - homeChanged > HOME_SETTLES_MILLIS
            if (panel == null && card == null && !held && settled && hidden != immersive) {
                immersive = hidden
                stepAside()
            }
            main.postDelayed(this, IMMERSIVE_CHECK_MILLIS)
        }
    }

    private fun watchImmersive() {
        main.removeCallbacks(watchImmersive)
        main.post(watchImmersive)
    }

    /** Takes both windows off and stops listening; the system's bar is on its own again. */
    fun close() {
        if (closed) return
        closed = true
        if (current === this) current = null
        main.removeCallbacks(clear)
        main.removeCallbacks(watchImmersive)
        BadgeListener.onPosted = null
        StatusBarGrounds.onChange = null
        player.stop()
        model.hideNow()
        for (stop in stops) quiet { stop() }
        stops.clear()
        quiet { windows.removeView(bar) }
        worker.shutdownNow()
        model.release()
    }

    fun openPanel() {
        if (!locked) model.openPanel()
    }

    private val clear = Runnable { if (!closed && !covering) model.backdrop = home }

    /**
     * Whether the bar is opaque over the home screen too, from the finger on it to the end of
     * the panel. Android brings a hidden status bar in with every swipe from the edge, below this
     * one; so the home screen shows it for as long, and hides it before this one clears again.
     */
    var covering = false
        private set

    private fun cover(on: Boolean) {
        if (closed || covering == on || on && home == null) return
        covering = on
        main.removeCallbacks(clear)
        if (on) model.backdrop = null else main.postDelayed(clear, SYSTEM_BAR_FADES_MILLIS)
        onCurrent?.invoke()
    }

    /** The finger is gone: unless it left the panel open, the wallpaper shows again. */
    private fun uncover() {
        if (panel == null) cover(false)
    }

    /**
     * The home screen is in front over [backdrop] with the system's bar hidden, so this one lets
     * the wallpaper through; `null` when it is left.
     */
    fun homeInFront(backdrop: Backdrop?) {
        if (closed || home == backdrop) return
        val came = home == null
        home = backdrop
        homeChanged = SystemClock.uptimeMillis()
        if (backdrop != null && immersive) {
            immersive = false
            stepAside()
        }
        when {
            backdrop == null -> {
                main.removeCallbacks(clear)
                model.backdrop = null
            }
            // Not before the system's bar has faded away below.
            came -> main.postDelayed(clear, SYSTEM_BAR_FADES_MILLIS)
            model.backdrop != null -> clear.run()
        }
    }

    /** The phone was turned, or its display or font size changed. */
    fun configurationChanged() {
        if (closed) return
        measure()
        quiet { windows.updateViewLayout(bar, barParams()) }
        card?.let { quiet { windows.updateViewLayout(it, cardParams()) } }
        readClock()
    }

    // -----------------------------------------------------------------------------------------
    // Windows
    // -----------------------------------------------------------------------------------------

    /** Reads how tall the system's bar is, which this one covers exactly, and where the cutout is. */
    private fun measure() {
        val scale = density
        if (Build.VERSION.SDK_INT >= 30) {
            val metrics = windows.maximumWindowMetrics
            val insets = metrics.windowInsets
            val top = insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top
            model.barHeight = (if (top > 0) top else systemBarHeight()) / scale
            // Navigation buttons stay in reach below the panel, as with the system's; the gesture
            // handle takes no touches of its own and lies over it.
            val buttons = insets.getInsets(WindowInsets.Type.tappableElement())
            panelX = buttons.left
            model.screenHeight = (metrics.bounds.height() - buttons.bottom) / scale
            model.bottomInset = (insets.getInsets(WindowInsets.Type.navigationBars()).bottom - buttons.bottom).coerceAtLeast(0) / scale
            panelWidth = metrics.bounds.width() - buttons.left - buttons.right
            panelHeight = metrics.bounds.height() - buttons.bottom
            val hole = insets.displayCutout?.boundingRectTop?.takeIf { !it.isEmpty }
            // One in a corner needs no gap in the middle of the bar; the bar's sides are
            // narrower than it, but no phone kpui is used on has one there.
            model.cutout = hole?.takeIf { it.left > 0 && it.right < metrics.bounds.width() }?.let { Cutout(it.left / scale, it.right / scale) }
        } else {
            model.barHeight = systemBarHeight() / scale
            model.screenHeight = service.resources.displayMetrics.heightPixels / scale
        }
    }

    private fun systemBarHeight(): Int {
        val id = service.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id != 0) service.resources.getDimensionPixelSize(id) else (24 * density).toInt()
    }

    private fun params(height: Int, flags: Int) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        height,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        // A service's windows are drawn in software unless they ask for the GPU.
        flags or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        // The bar itself, and the panel over all of the screen: neither keeps clear of anything.
        if (Build.VERSION.SDK_INT >= 30) {
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= 28) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    /**
     * The system hands a swipe from the top edge to its own bar, whatever window it began in,
     * unless the window with the focus wants the bars to come by swipes (`DisplayPolicy`'s
     * `requestTransientBars`). This makes the window of [view] one of those.
     */
    private fun keepSwipes(view: AndroidView) {
        if (Build.VERSION.SDK_INT >= 30) {
            view.windowInsetsController?.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun hold(on: Boolean) {
        if (closed || held == on) return
        held = on
        quiet { windows.updateViewLayout(bar, barParams()) }
    }

    private fun takeOver() {
        if (closed || locked) return
        if (Build.VERSION.SDK_INT >= 31) service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        model.openPanel()
    }

    private fun barParams(): WindowManager.LayoutParams {
        val aside = if (locked || immersive) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0
        val focus = if (held) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        return params(
            Math.round(model.barHeight * density),
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or focus or aside,
        ).apply { title = "kpui status bar" }
    }

    /**
     * Shows the bar, or lets the system's through: the window stays, empty and without touches,
     * so that coming back takes no new one.
     */
    private fun stepAside() {
        if (closed) return
        val aside = locked || immersive
        bar.content.visibility = if (aside) AndroidView.INVISIBLE else AndroidView.VISIBLE
        quiet { windows.updateViewLayout(bar, barParams()) }
        if (locked) model.hideNow()
    }

    override fun showPanel(shown: Boolean) {
        val old = panel
        panel = null
        if (old != null) quiet { windows.removeView(old) }
        cover(shown)
        if (!shown || closed) return
        // A new one each time: at its top, and rolled up.
        val view = KpuiView(service).apply { isOverlay = true }
        view.setContent(ShadePanelView(model))
        // It takes the focus, for back; the app below keeps its own for when the panel goes.
        val params = params(panelHeight, WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL).apply {
            title = "kpui panel"
            width = panelWidth
            x = panelX
        }
        try {
            windows.addView(view, params)
            // The finger that pulls it is still on the bar while the focus moves here.
            keepSwipes(view)
            view.requestFocus()
            panel = view
        } catch (e: RuntimeException) {
            // The service was turned off under it (BadTokenException).
            Log.w(TAG, "No panel", e)
        }
    }

    private fun cardParams(): WindowManager.LayoutParams {
        val top = Math.round(model.barHeight * density)
        val height = Math.round(model.screenHeight * density) - top
        return params(height, WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL).apply {
            title = "kpui player"
            y = top
            width = panelWidth
            x = panelX
        }
    }

    override fun showMedia(shown: Boolean) {
        val old = card
        card = null
        if (old != null) quiet { windows.removeView(old) }
        if (!shown || closed) return
        val view = KpuiView(service).apply { isOverlay = true }
        view.setContent(MediaCardView(model))
        try {
            // All below the bar, for a tap beside the card; with the focus, for back.
            windows.addView(view, cardParams())
            // The bar stays see-through over the home screen, so the system's stays away too.
            if (home != null) hideSystemBar(view, hidden = true, ownSwipes = true) else keepSwipes(view)
            view.requestFocus()
            card = view
        } catch (e: RuntimeException) {
            Log.w(TAG, "No player", e)
        }
    }

    // -----------------------------------------------------------------------------------------
    // What the bar shows
    // -----------------------------------------------------------------------------------------

    private val stops = ArrayList<() -> Unit>()

    private fun isLocked(): Boolean = quiet { service.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked } ?: false

    private fun listen() {
        receive(Intent.ACTION_TIME_TICK, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_LOCALE_CHANGED) {
            readClock()
            // The notifications' ages, and what tells nobody when it changes.
            readNotifications()
            readMobile(null)
        }
        receive(Intent.ACTION_BATTERY_CHANGED) { readBattery(it) }
        receive(
            AudioManager.RINGER_MODE_CHANGED_ACTION,
            NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED,
            Intent.ACTION_AIRPLANE_MODE_CHANGED,
        ) { readQuiet() }
        receive(Intent.ACTION_SCREEN_OFF, Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT) { intent ->
            locked = when (intent.action) {
                Intent.ACTION_USER_PRESENT -> false
                // The lock may come a little after the screen went off: until it is on again,
                // the bar is not needed.
                Intent.ACTION_SCREEN_OFF -> true
                else -> isLocked()
            }
            stepAside()
            watchImmersive()
        }
        // The home button and the recent apps close the system's panels, and so this one.
        receive(CLOSE_SYSTEM_DIALOGS) { model.close(); model.closeMedia() }

        val networks = service.getSystemService(ConnectivityManager::class.java)
        val network = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = readWifi(capabilities)
            override fun onLost(network: Network) = readWifi(null)
        }
        if (Build.VERSION.SDK_INT >= 26) quiet {
            networks.registerDefaultNetworkCallback(network, main)
            stops += { networks.unregisterNetworkCallback(network) }
        }
        if (Build.VERSION.SDK_INT >= 31) quiet { stops += SignalWatcher.start(service, ::readMobile) }

        val cameras = service.getSystemService(CameraManager::class.java)
        val torch = object : CameraManager.TorchCallback() {
            override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                if (cameraId == torchCamera) model.torch = enabled
            }
        }
        quiet {
            torchCamera = cameras.cameraIdList.firstOrNull {
                cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            cameras.registerTorchCallback(torch, main)
            stops += { cameras.unregisterTorchCallback(torch) }
        }
    }

    private var torchCamera: String? = null

    private fun receive(vararg actions: String, on: (Intent) -> Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (!closed) on(intent)
            }
        }
        val filter = IntentFilter().apply { actions.forEach(::addAction) }
        // The system sends all of these; exported so that each arrives on every version.
        if (Build.VERSION.SDK_INT >= 33) service.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        else service.registerReceiver(receiver, filter)
        stops += { service.unregisterReceiver(receiver) }
    }

    private inline fun update(change: (BarStatus) -> BarStatus) {
        val next = change(model.status)
        if (next != model.status) model.status = next
    }

    private fun readClock() {
        val now = Date()
        val pattern = DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEdMMMM")
        update { it.copy(time = DateFormat.getTimeFormat(service).format(now), date = DateFormat.format(pattern, now).toString()) }
    }

    private fun readBattery(intent: Intent?) {
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: return
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        update { it.copy(battery = if (level < 0) null else level * 100 / scale, charging = plugged) }
    }

    private fun readQuiet() {
        val filter = quiet { service.getSystemService(NotificationManager::class.java)?.currentInterruptionFilter }
        val ringer = quiet { service.getSystemService(AudioManager::class.java)?.ringerMode }
        update {
            it.copy(
                doNotDisturb = filter != null && filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
                    filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN,
                muted = ringer != null && ringer != AudioManager.RINGER_MODE_NORMAL,
                airplane = quiet { Settings.Global.getInt(service.contentResolver, Settings.Global.AIRPLANE_MODE_ON) != 0 } ?: false,
            )
        }
    }

    private fun readWifi(capabilities: NetworkCapabilities?) {
        val connected = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        update { it.copy(wifi = if (connected) wifiLevel(capabilities!!) else null) }
    }

    private fun wifiLevel(capabilities: NetworkCapabilities): Int {
        if (Build.VERSION.SDK_INT < 30) return 4
        val strength = capabilities.signalStrength
        if (strength == NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED) return 4
        return quiet {
            val wifi = service.getSystemService(WifiManager::class.java)
            wifi.calculateSignalLevel(strength) * 4 / wifi.maxSignalLevel.coerceAtLeast(1)
        }?.coerceIn(0, 4) ?: 4
    }

    /** The mobile network's strength: [signal] as just told, or asked for. */
    private fun readMobile(signal: SignalStrength?) {
        val phone = service.getSystemService(TelephonyManager::class.java)
        val ready = quiet { phone?.simState == TelephonyManager.SIM_STATE_READY } ?: false
        val level = if (!ready) null else quiet {
            (signal ?: if (Build.VERSION.SDK_INT >= 28) phone?.signalStrength else null)?.level
        } ?: model.status.mobile
        // Which kind it is needs the phone permission, which the phone app may have.
        val kind = quiet {
            when (phone?.dataNetworkType) {
                TelephonyManager.NETWORK_TYPE_NR -> "5G"
                TelephonyManager.NETWORK_TYPE_LTE -> "4G"
                TelephonyManager.NETWORK_TYPE_HSPA, TelephonyManager.NETWORK_TYPE_HSPAP, TelephonyManager.NETWORK_TYPE_UMTS -> "3G"
                else -> null
            }
        }
        update { it.copy(mobile = if (ready) level else null, mobileKind = kind) }
    }

    // -----------------------------------------------------------------------------------------
    // Notifications
    // -----------------------------------------------------------------------------------------

    private fun readNotifications() {
        if (closed) return
        model.notificationAccess = BadgeListener.isAllowed(service)
        // Android lets an app see the players only with the same leave as the notifications.
        if (model.notificationAccess) player.start() else player.stop()
        val all = BadgeListener.posted()
        // Only the last of several reads is shown.
        val turn = ++reading
        try {
            worker.execute {
                val summarised = all.filter { !it.isSummary }.map { it.groupKey }.toSet()
                val shown = all
                    .filter { !(it.isSummary && it.groupKey in summarised) && !it.isNowBarCopy }
                    .mapNotNull { sbn -> quiet { describe(sbn) } }
                main.post {
                    if (closed || turn != reading) return@post
                    posted = all.associateBy { it.key }
                    if (model.notifications != shown) model.notifications = shown
                    // Which of them is the player's.
                    player.read()
                }
            }
        } catch (e: RejectedExecutionException) {
            // Closed meanwhile.
        }
    }

    private val StatusBarNotification.isSummary: Boolean get() = notification.flags and Notification.FLAG_GROUP_SUMMARY != 0

    // One UI's own bar posts the playing music a second time for its pill, under a name that is
    // no text for people ("MediaOngoingActivity"); its shade does not show that one either.
    private val StatusBarNotification.isNowBarCopy: Boolean
        get() = packageName == "com.android.systemui" && notification.extras.containsKey(EXTRA_ONE_UI_PILL)

    private fun describe(sbn: StatusBarNotification): BarNotification {
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val most = extras.getInt(Notification.EXTRA_PROGRESS_MAX)
        val progress = if (most > 0 && !extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)) {
            "${(extras.getInt(Notification.EXTRA_PROGRESS) * 100L / most).coerceIn(0, 100)} %"
        } else {
            ""
        }
        val buttons = buttons(sbn.notification)
        return BarNotification(
            key = sbn.key,
            app = appName(sbn),
            // One that draws itself (a timer) may say neither: it is still there to be tapped.
            title = if (title.isEmpty() && text.isEmpty()) appName(sbn) else title,
            text = listOf(text, progress).filter { it.isNotEmpty() }.joinToString(" · "),
            age = age(sbn.shownTime(System.currentTimeMillis())),
            glyph = sbn.notification.smallIcon?.let { glyph(sbn, it) },
            picture = sbn.notification.getLargeIcon()?.let { icon -> picture(sbn, icon) },
            actions = buttons.map { it.title.toString() },
            clearable = sbn.isClearable,
            // Only a player's buttons are pictures in Android's own panel too; other apps often
            // give none, or one that was never meant to be seen.
            actionGlyphs = if (isPlayer(sbn.notification)) buttons.map { button -> button.getIcon()?.let { glyph(sbn, it) } } else emptyList(),
            // Also what Android grouped by itself, an app's fourth notification without a group.
            group = if (sbn.isGroup) sbn.groupKey else "",
            live = if (sbn.isOngoing) short(sbn.notification) else "",
            // Android counts these in its own panel from `when`; the app posts them only once.
            counting = if (extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)) sbn.notification.`when`.coerceAtLeast(0L) else 0L,
            countsDown = extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN),
        )
    }

    /** What [PlayerWatcher] cannot tell by itself: the app's name, its notification, its buttons' looks. */
    // The few letters an app has for the status bar: a journey's next departure, a timer's rest.
    private fun short(notification: Notification): String {
        val own = notification.extras.getCharSequence(JourneyNotes.EXTRA_SHORT_TEXT)?.toString()
        return (own ?: if (Build.VERSION.SDK_INT >= 36) notification.shortCriticalText else null)?.trim().orEmpty()
    }

    private fun describePlayer(packageName: String): PlayerWatcher.App {
        val sbn = posted.values.firstOrNull { it.packageName == packageName && isPlayer(it.notification) }
        val note = sbn?.let { found -> model.notifications.firstOrNull { it.key == found.key } }
        return PlayerWatcher.App(
            name = sbn?.let(::appName) ?: quiet {
                service.packageManager.getApplicationLabel(service.packageManager.getApplicationInfo(packageName, 0)).toString()
            } ?: packageName,
            note = sbn?.key,
            picture = note?.picture,
            info = sbn?.let(::appInfo),
        )
    }

    override fun mediaPosition(): Long = player.position()

    override fun press(key: MediaKey) = player.press(key)

    override fun pressMedia(index: Int) = player.pressButton(index)

    override fun seekMedia(position: Long) = player.seek(position)

    override fun openMedia() {
        val intent = player.screen ?: model.media?.note?.let { posted[it]?.notification?.contentIntent } ?: return
        send(intent)
    }

    private fun isPlayer(notification: Notification): Boolean =
        notification.extras.containsKey(Notification.EXTRA_MEDIA_SESSION) ||
            notification.extras.getString(Notification.EXTRA_TEMPLATE)?.endsWith("MediaStyle") == true

    /** The buttons that only need a press; one that wants an answer typed needs a field first. */
    private fun buttons(notification: Notification): List<Notification.Action> =
        notification.actions.orEmpty().filter { it.remoteInputs.isNullOrEmpty() && !it.title.isNullOrBlank() && it.actionIntent != null }

    private fun age(time: Long): String {
        val minutes = (System.currentTimeMillis() - time) / 60_000
        return when {
            minutes < 1 -> "now"
            minutes < 60 -> "$minutes min"
            minutes < 24 * 60 -> "${minutes / 60} h"
            else -> "${minutes / (24 * 60)} d"
        }
    }

    // The app that posted, as the notification itself carries it: one without an icon in the
    // launcher is not visible to kpui by name.
    @Suppress("DEPRECATION")
    private fun appInfo(sbn: StatusBarNotification): ApplicationInfo? =
        sbn.notification.extras.getParcelable(EXTRA_APP_INFO)
            ?: quiet { service.packageManager.getApplicationInfo(sbn.packageName, 0) }

    private fun appName(sbn: StatusBarNotification): String =
        sbn.notification.extras.getString(EXTRA_SUBSTITUTE_NAME)
            // One of kpui's own apps, which share a package in the development build.
            ?: sbn.notification.extras.getString(AppNotifications.EXTRA_APP).takeIf { sbn.packageName == service.packageName }
            ?: appInfo(sbn)?.let { quiet { service.packageManager.getApplicationLabel(it).toString() } }
            ?: sbn.packageName

    /** [icon] of [sbn]'s app: its small icon, or a button's. */
    private fun glyph(sbn: StatusBarNotification, icon: Icon): Image? {
        val name = if (Build.VERSION.SDK_INT >= 28 && icon.type == Icon.TYPE_RESOURCE) "${sbn.packageName}/${icon.resId}" else null
        if (name != null) glyphs[name]?.let { return it }
        val drawable = load(sbn, icon) ?: return null
        val side = (GLYPH_SIDE * density).toInt()
        return drawable.toImage(side).also { if (name != null) glyphs[name] = it }
    }

    private fun picture(sbn: StatusBarNotification, icon: Icon): Image? = load(sbn, icon)?.toImage((PICTURE_SIDE * density).toInt())

    private fun load(sbn: StatusBarNotification, icon: Icon): Drawable? =
        quiet { icon.loadDrawable(service) } ?: quiet {
            val info = appInfo(sbn)
            if (Build.VERSION.SDK_INT < 28 || info == null || icon.type != Icon.TYPE_RESOURCE) null
            else service.packageManager.getResourcesForApplication(info).getDrawable(icon.resId, null)
        }

    override fun open(notification: BarNotification) {
        val sbn = posted[notification.key] ?: return
        val intent = sbn.notification.contentIntent ?: return
        send(intent)
        // The system's shade takes these away on a tap; from here nobody else does.
        if (sbn.notification.flags and Notification.FLAG_AUTO_CANCEL != 0) BadgeListener.dismiss(sbn.key)
    }

    override fun act(notification: BarNotification, index: Int) {
        val sbn = posted[notification.key] ?: return
        val button = buttons(sbn.notification).getOrNull(index) ?: return
        send(button.actionIntent)
        if (Build.VERSION.SDK_INT >= 31 && button.actionIntent.isActivity) model.close()
    }

    private fun send(intent: PendingIntent) {
        // From Android 14 on, who sends an app's intent says whether it may open a screen with
        // this app's right to do so.
        val options = if (Build.VERSION.SDK_INT >= 34) {
            ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle()
        } else {
            null
        }
        try {
            intent.send(service, 0, null, null, null, null, options)
        } catch (e: PendingIntent.CanceledException) {
            // The app took it back; the notification goes with the next change.
        }
    }

    override fun dismiss(notification: BarNotification) = BadgeListener.dismiss(notification.key)

    // -----------------------------------------------------------------------------------------
    // The panel's buttons
    // -----------------------------------------------------------------------------------------

    override fun setTorch(on: Boolean) {
        val camera = torchCamera ?: return
        // Refused while an app has the camera (CameraAccessException).
        quiet { service.getSystemService(CameraManager::class.java).setTorchMode(camera, on) }
    }

    override fun openSystemPanel() {
        service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
    }

    override fun openSettings() {
        startFirst(service, Intent(service, SettingsActivity::class.java), Intent(Settings.ACTION_SETTINGS))
    }

    override fun requestNotificationAccess() {
        val listener = ComponentName(service, BadgeListener::class.java)
        start(
            if (Build.VERSION.SDK_INT >= 30) {
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, listener.flattenToString())
            } else {
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            },
        )
    }

    private fun start(intent: Intent) {
        quiet { service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    companion object {
        /** The bar that is on the screen, for the launcher, which runs in the same process. */
        var current: StatusBarOverlay? = null
            private set(value) {
                field = value
                onCurrent?.invoke()
            }

        /** Told on the main thread that the bar came or went, or whether it is [covering]. */
        var onCurrent: (() -> Unit)? = null

        /** Puts the bar on the screen; `null` where the system refuses its window. */
        fun open(service: AccessibilityService): StatusBarOverlay? {
            val overlay = StatusBarOverlay(service)
            return try {
                overlay.start()
                current = overlay
                overlay
            } catch (e: RuntimeException) {
                // It runs in the launcher's process: the home screen must not end with it.
                Log.w(TAG, "No status bar", e)
                overlay.close()
                null
            }
        }

        private const val TAG = "KpuiStatusBar"
        private const val IMMERSIVE_CHECK_MILLIS = 700L
        private const val HOME_SETTLES_MILLIS = 1500L
        private const val SYSTEM_BAR_FADES_MILLIS = 550L
        // In logical pixels: less than a drag takes, for the focus to be here in time.
        private const val PULL_STARTS = 2f
        private const val GLYPH_SIDE = 18
        private const val PICTURE_SIDE = 40

        // Extras every notification carries, by names that are not public.
        private const val EXTRA_APP_INFO = "android.appInfo"
        private const val EXTRA_SUBSTITUTE_NAME = "android.substName"

        private const val EXTRA_ONE_UI_PILL = "android.ongoingActivityNoti.style"

        // Intent.ACTION_CLOSE_SYSTEM_DIALOGS: apps may no longer send it, but still hear it.
        private const val CLOSE_SYSTEM_DIALOGS = "android.intent.action.CLOSE_SYSTEM_DIALOGS"

        /** A service has nobody to ask: what needs a permission opens the system's page instead. */
        private val NoAsker = object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = throw UnsupportedOperationException("The status bar has no activity to ask from")
            override suspend fun openSettings() {}
        }
    }
}

/** The mobile network's strength as it changes, from Android 12 on; a class of its own, which older ones never load. */
@android.annotation.TargetApi(31)
private object SignalWatcher {
    fun start(context: Context, changed: (SignalStrength?) -> Unit): () -> Unit {
        val phone = context.getSystemService(TelephonyManager::class.java)
        val callback = object : TelephonyCallback(), TelephonyCallback.SignalStrengthsListener {
            override fun onSignalStrengthsChanged(signalStrength: SignalStrength) = changed(signalStrength)
        }
        phone.registerTelephonyCallback(context.mainExecutor, callback)
        return { phone.unregisterTelephonyCallback(callback) }
    }
}

internal inline fun <T> quiet(read: () -> T?): T? = try {
    read()
} catch (e: Exception) {
    null
}

/**
 * Hides the system's status bar while the window of [view] has the say about it, or shows it.
 * With [ownSwipes] a swipe from the edge does not open the system's shade there, nor bring its
 * bar back for good: it is how kpui's panel is pulled.
 */
internal fun hideSystemBar(view: AndroidView, hidden: Boolean, ownSwipes: Boolean) {
    if (Build.VERSION.SDK_INT < 30) return
    val controller = view.windowInsetsController ?: return
    controller.systemBarsBehavior =
        if (ownSwipes) WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE else WindowInsetsController.BEHAVIOR_DEFAULT
    if (hidden) controller.hide(WindowInsets.Type.statusBars()) else controller.show(WindowInsets.Type.statusBars())
}

/**
 * The time a notification's age counts from. The one it names itself, where it means that to be
 * seen: an app that posts yesterday's missed calls once more still says yesterday, as in Android's
 * own panel. Otherwise when it was posted, also for one that names a time still to [now] come, an
 * appointment's, which has no age.
 */
internal fun StatusBarNotification.shownTime(now: Long): Long {
    val named = notification.`when`
    val shows = notification.extras.getBoolean(Notification.EXTRA_SHOW_WHEN)
    return if (shows && named in 1..now) named else postTime
}

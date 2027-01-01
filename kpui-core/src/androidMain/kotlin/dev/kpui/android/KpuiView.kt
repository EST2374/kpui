package dev.kpui.android

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.drawable.ColorDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.provider.Settings
import android.util.AttributeSet
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.os.Bundle
import android.os.Parcelable
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.window.BackEvent
import android.window.OnBackAnimationCallback
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import dev.kpui.BackEdge
import dev.kpui.CalmScreen
import dev.kpui.Color
import dev.kpui.DARK_OR_LIGHT
import dev.kpui.Cursor
import dev.kpui.DeadKeys
import dev.kpui.Haptic
import dev.kpui.luminance
import dev.kpui.Edges
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.FontScale
import dev.kpui.Modifiers
import dev.kpui.MotionPreference
import dev.kpui.PickedFile
import dev.kpui.PlatformRequest
import dev.kpui.PlatformViewBox
import dev.kpui.Rect
import dev.kpui.SavedState
import dev.kpui.Scene
import dev.kpui.StateSaver
import dev.kpui.SystemAppearance
import dev.kpui.TextSystem
import dev.kpui.Window
import dev.kpui.WindowHost
import dev.kpui.calmRefreshRate
import dev.kpui.steadyFrameRate
import dev.kpui.steadyPixels
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.roundToInt
import android.view.View as AndroidView
import dev.kpui.View as KpuiRootView

/**
 * The view whose edges [SystemAppearance.safeArea] holds: the one in front. Activities of one
 * process share the safe area (the launcher and the apps it starts, say), and each has a view.
 */
private var safeAreaOwner: WeakReference<KpuiView>? = null

/** The activity a view with this [context] is in; `null` in a service's window. */
private fun activityOf(context: Context): Activity? {
    var at: Context? = context
    while (at is ContextWrapper) {
        if (at is Activity) return at
        at = at.baseContext
    }
    return null
}

/**
 * Shows a kpui [dev.kpui.View] inside the Android view system. Use it like any other view, in a
 * layout or as the activity's content:
 *
 * ```
 * class MainActivity : Activity() {
 *     override fun onCreate(savedInstanceState: Bundle?) {
 *         super.onCreate(savedInstanceState)
 *         setKpuiContent { CounterView() }
 *     }
 * }
 * ```
 *
 * Touches arrive in the UI as mouse input, drags scroll the container under the finger, the
 * soft keyboard opens whenever a text input has focus, and the system's back gesture or button
 * goes to the element with [dev.kpui.Div.onBack] while one is shown, and closes the activity
 * otherwise. Screen readers such as TalkBack see the elements' semantics ([dev.kpui.Div.role],
 * [dev.kpui.Window.semantics]) as virtual views.
 *
 * Native views go where the UI has a [dev.kpui.PlatformView] with their key: register them with
 * [addPlatformView]. They are children of this view, placed and clipped after every frame that
 * moves them, and hidden while kpui paints anything over them; one added with `inPlace` (a
 * `TextureView` with a video or a camera's preview) is drawn where it is among kpui's
 * elements instead, so that what kpui paints later, such as a video's controls, lies over
 * it. A touch on one goes to it, and
 * the elements around its box see the touch too, until one of them holds the press
 * ([dev.kpui.Window.holdPress]) or it becomes a scroll: the native view then gets a cancel. A
 * native view that asks its parents not to intercept (a list scrolling inside a widget) keeps
 * the rest of the touch to itself.
 */
class KpuiView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ViewGroup(context, attrs), WindowHost {
    override val textSystem: TextSystem = androidTextSystem()

    /**
     * Physical pixels per logical one. An activity that lists `density` in `configChanges` lives
     * on when the user picks another display size, so it can change ([updateDensity]).
     */
    internal var density = resources.displayMetrics.density
        private set
    private val renderer = AndroidSceneRenderer()

    private var window: Window? = null
    private val accessibility = KpuiAccessibility(this)
    private var appliedDarkStatus: Boolean? = null
    private var appliedDarkButtons: Boolean? = null
    private var appliedWindowColor: Color? = null
    private var told = false
    private var toldGround: Color? = null
    private var toldGroundDark: Boolean? = null
    private var scrimOff = false
    private val barPixels = if (Build.VERSION.SDK_INT >= 26) BarPixels(this) { window?.let { applySystemBars(it, drawn = false) } } else null

    // Whether an input method's last layout is from before its safe area changed.
    private var contentIsStale = false

    // Back: whether an element takes it (setHandlesBack), and from Android 13 on the callback
    // that says so to the system, with the dispatcher it is registered with. Typed `Any` so
    // that older versions never load those classes.
    private var takesBack = false
    private var backCallback: Any? = null
    private var backDispatcher: Any? = null

    // Native views by key, and where the window put their boxes last.
    private val platformViews = LinkedHashMap<Any, AndroidView>()
    private var platformBoxes: List<PlatformViewBox> = emptyList()

    // The native views drawn in place (K12), and whether one is being drawn so right now:
    // dispatchDraw leaves them out, the scene draws them where they lie among the elements.
    private val inPlaceViews = HashSet<AndroidView>()
    private var drawingInPlace = false

    // The native view that shares the touch in progress, and whether it asked to keep the rest
    // of it (requestDisallowInterceptTouchEvent), which the window then no longer sees.
    private var touchTarget: AndroidView? = null
    private var touchTargetKey: Any? = null
    private var touchKeptByTarget = false

    /** What the soft keyboard talks to while a text field has focus; a new one after each restart. */
    private var inputConnection: KpuiInputConnection? = null

    init {
        // A view group draws only its children unless told otherwise.
        setWillNotDraw(false)
        isFocusable = true
        isFocusableInTouchMode = true
        // The UI draws its own focus rings. Android's default highlight would lay a translucent
        // white over the whole window after any key press (a stylus button, a keyboard) and,
        // since this view keeps its focus in touch mode, stay there until the next configuration
        // change: a launcher over the wallpaper looked washed out.
        if (Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
        updateAppearance(resources.configuration)
        KpuiInitProvider.remember(context)
        ImageMemory.watch(context)
        AndroidNotifications.installIfNone(context)
    }

    /**
     * True for a view in a window over the app's own or other apps' (a `WindowManager` overlay of
     * a service). The safe area ([SystemAppearance.safeArea]) and the keyboard's height are one
     * for the whole process and belong to the activity in front: such a view leaves them alone,
     * also while it has the focus, and keeps clear of the system's bars by itself. Set it before
     * the view is added to its window.
     */
    var isOverlay: Boolean = false

    /**
     * Whether the view is an input method's, a soft keyboard's (roadmap K15): made in
     * `InputMethodService.onCreateInputView` and set before [setContent]. Such a view never
     * takes focus or asks for a keyboard (it would ask for itself), takes the height of its
     * content ([Window.contentHeight]) instead of what its parent offers, and tells the system
     * which part of it covers the app through [computeInsets]. Its keys take their fingers with
     * `onTouch`, so that several can be down at once and a key acts within the frame its touch
     * came in.
     *
     * The safe area ([SystemAppearance.safeArea], the navigation bar under the keys) and the
     * light or dark mode come from the input method's window as for an activity, and the
     * system's buttons there lie on the colour drawn at the view's foot. The safe area
     * is one for the whole process, so a keyboard runs in a process of its own
     * (`android:process` on its service, or an app that is only the keyboard): an activity of
     * the same process would otherwise share it, and its own memory would count towards the
     * keyboard's, which the system ends first when memory runs short. Where the keyboard's
     * settings are in that process all the same, see [takeSafeArea].
     */
    var isInputMethod: Boolean = false
        set(value) {
            field = value
            isFocusable = !value
            isFocusableInTouchMode = !value
            requestLayout()
        }

    /**
     * Tells an input method's system which part of the view covers the app, from the elements
     * marked with `inputMethodArea()` (all of the view when none is): call it from
     * `InputMethodService.onComputeInsets`. The app is laid out above that part, and touches
     * outside it go through to the app, so a key's preview drawn above the top row neither
     * pushes the app up nor takes its touches.
     */
    fun computeInsets(outInsets: InputMethodService.Insets) {
        val location = IntArray(2)
        getLocationInWindow(location)
        val area = window?.inputMethodArea()
        val left = location[0] + ((area?.x ?: 0f) * density).toInt()
        val top = location[1] + ((area?.y ?: 0f) * density).toInt()
        val right = if (area == null) location[0] + width else location[0] + ((area.x + area.width) * density).toInt()
        val bottom = if (area == null) location[1] + height else location[1] + ((area.y + area.height) * density).toInt()
        outInsets.contentTopInsets = top
        outInsets.visibleTopInsets = top
        outInsets.touchableInsets = InputMethodService.Insets.TOUCHABLE_INSETS_REGION
        outInsets.touchableRegion.set(left, top, right, bottom)
    }

    /** The view [setKpuiContent] had made for its activity: it ends with the activity. */
    internal var ownContent: KpuiRootView? = null

    /**
     * Gives an input method the safe area of its own window again, after an activity of its
     * process (the keyboard's settings) left that of its own there: the room of the navigation
     * bar would stand empty under the keys. Call it from `InputMethodService.onStartInputView`;
     * Android does not always tell a view that its window shows again, nor of the insets where
     * it keeps the keyboard clear of the bar by itself.
     */
    fun takeSafeArea() {
        if (!isInputMethod) return
        // It is as high as its content, which keeps clear of the bar at the foot.
        if (ownEdges != SystemAppearance.safeArea) {
            contentIsStale = true
            requestLayout()
        }
        claimSafeArea(ownEdges, 0f)
    }

    // The edges an input method's own window has: none until the system tells of some.
    private var ownEdges = Edges.Zero

    /** Sets the root view. Replaces whatever was shown before. */
    fun setContent(root: KpuiRootView) {
        window?.dispose()
        inputConnection?.active = false
        inputConnection = null
        val created = Window(this, root)
        // The window tells gestures apart (roadmap I4) with the system's own distances and times.
        val config = ViewConfiguration.get(context)
        created.touchSettings.apply {
            slop = config.scaledTouchSlop / density
            longPressMillis = ViewConfiguration.getLongPressTimeout().toLong()
            doubleTapMillis = ViewConfiguration.getDoubleTapTimeout().toLong()
            doubleTapSlop = config.scaledDoubleTapSlop / density
            minFlingVelocity = config.scaledMinimumFlingVelocity / density
            maxFlingVelocity = config.scaledMaximumFlingVelocity / density
        }
        window = created
        for ((key, saver) in savers) created.keepState(key, saver)
        restoredState?.let { saved ->
            restoredState = null
            created.restoreState(saved)
        }
        accessibility.attach(created)
        // An activity can end before it ever shows its view, and nothing would tell the window.
        if (!isAttachedToWindow) created.detach()
        invalidate()
    }

    // -----------------------------------------------------------------------------------------
    // Saved state: across the activity's recreation and the process ending in the background
    // -----------------------------------------------------------------------------------------

    // The savers of keepState, registered again with each window that setContent makes; and
    // what onRestoreInstanceState brought before there was a window.
    private val savers = LinkedHashMap<String, StateSaver>()
    private var restoredState: SavedState? = null

    /**
     * Keeps what [saver] saves under [key] when Android drops the activity (a configuration
     * change the activity does not handle, the process ending in the background) and gives it
     * back to the saver in the activity made again, before its first frame: a model's stack of
     * screens (`Nav.saver`), a choice that lives nowhere else. Register it in `onCreate`, after
     * [setContent]; where the scroll containers and lists are is kept without one.
     *
     * The view saves with the views of the activity, which it does only while it has an id:
     * [setKpuiContent] gives it one; a view placed in a layout needs its own. The state goes
     * through the system's saved instance state, which is small (well under a megabyte for the
     * whole activity): keep keys and ids there, not content.
     */
    fun keepState(key: String, saver: StateSaver) {
        savers[key] = saver
        window?.keepState(key, saver)
    }

    override fun onSaveInstanceState(): Parcelable {
        val bundle = Bundle()
        bundle.putParcelable(SUPER_STATE, super.onSaveInstanceState())
        window?.let { bundle.putString(KPUI_STATE, it.saveState().encode()) }
        return bundle
    }

    override fun onRestoreInstanceState(state: Parcelable?) {
        if (state !is Bundle) {
            super.onRestoreInstanceState(state)
            return
        }
        @Suppress("DEPRECATION")
        super.onRestoreInstanceState(state.getParcelable(SUPER_STATE))
        val saved = state.getString(KPUI_STATE)?.let(SavedState::decode) ?: return
        val current = window
        if (current != null) current.restoreState(saved) else restoredState = saved
    }

    private fun updateAppearance(configuration: Configuration) {
        val night = configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        SystemAppearance.isDark = night == Configuration.UI_MODE_NIGHT_YES
        val fontScale = configuration.fontScale
        if (fontScale != (SystemAppearance.fontScale as? AndroidFontScale)?.factor) {
            SystemAppearance.fontScale = if (fontScale == 1f) FontScale.Unscaled else AndroidFontScale(fontScale, resources)
            window?.refresh()
        }
    }

    /**
     * Activities that list `fontScale` and `density` in `android:configChanges` keep their state
     * when the user changes the font size or the display size; the new sizes arrive here.
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateDensity()
        updateAppearance(newConfig)
    }

    /** Takes over the display size; the window lays everything out again for another scale. */
    private fun updateDensity() {
        val now = resources.displayMetrics.density
        if (now == density) return
        density = now
        // The system's bars and cutouts can stay the same pixels, which are other logical ones now.
        requestApplyInsets()
        // Native views keep their logical boxes, and an input method its content's height.
        requestLayout()
        invalidate()
    }

    /**
     * Takes over the system's wish for motion: with "Remove animations" (or an animator
     * duration scale of 0 in the developer options) popups show and hide at once. The setting
     * changes while another app is in front, so it is read when the view comes to the front.
     */
    private fun updateMotion() {
        val scale = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        val wanted = if (scale == 0f) MotionPreference.None else MotionPreference.Full
        if (SystemAppearance.motion != wanted) SystemAppearance.motion = wanted
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        window?.attach()
        // A view hears of no configuration while it is in no window.
        updateDensity()
        updateMotion()
        updateBackCallback()
        accessibility.onAttachedToWindow()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        accessibility.onDetachedFromWindow()
        fingerIsDown = false
        wakeScreen()
        barPixels?.stop()
        if (renderer.dropPictures()) invalidate()
        window?.touchCancel()
        updateBackCallback()
        if (safeAreaOwner?.get() === this) safeAreaOwner = null
        // Models, settings and the list of open windows would otherwise keep every activity that
        // was ever closed, with all its pictures. A view can come back into a window, but not
        // that of an activity that is gone.
        val activity = activityOf(context)
        if (activity?.isDestroyed != true) {
            window?.detach()
            return
        }
        window?.dispose()
        // What the content still does, such as a loop that counts the minutes, would keep it too.
        // When the activity is only made anew, the next one may be about to show the same view.
        val content = ownContent ?: return
        if (!activity.isChangingConfigurations && !content.shown) {
            ownContent = null
            content.release()
        }
    }

    // -----------------------------------------------------------------------------------------
    // Drawing
    // -----------------------------------------------------------------------------------------

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        // The view draws edge to edge; the UI learns through the safe area where system bars,
        // cutouts and the keyboard are, and pads its root accordingly. A keyboard that opens
        // grows the safe area, and the window scrolls the focused field back into view by itself.
        // The safe area is one for the whole process, so only the view in front writes it: a
        // view behind another activity would otherwise leave its keyboard's room there.
        if (isOverlay) return insets
        val area = safeAreaOf(insets)
        // With gestures the bar at the foot is a line that takes no taps.
        SystemAppearance.barHasButtons = when {
            Build.VERSION.SDK_INT >= 30 -> insets.getInsets(WindowInsets.Type.tappableElement()).bottom > 0
            Build.VERSION.SDK_INT >= 29 -> @Suppress("DEPRECATION") (insets.tappableElementInsets.bottom > 0)
            else -> true
        }
        // An input method's window never has focus.
        if (isInputMethod) {
            ownEdges = area
            takeSafeArea()
        } else if (safeAreaOwner?.get().let { it == null || it === this } || hasWindowFocus()) {
            claimSafeArea(area, keyboardOf(insets))
        }
        return insets
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        // The notification shade or a dialog over it moves too, and the window's wish still counts.
        if (!hasWindowFocus) wakeScreen()
        // Back in front, after another activity of this process (or this one's own keyboard,
        // closed while it was hidden) left its own edges in the shared safe area.
        // Asked for from the top: rootWindowInsets still has what the window's own frame took for
        // itself (before Android 15 it keeps its content clear of the bars), and a listener of the
        // app's that changes the insets is asked here too.
        if (hasWindowFocus && !isOverlay) requestApplyInsets()
        if (hasWindowFocus) updateMotion()
        if (hasWindowFocus) askForKeyboardAgain()
        // Behind a dialog, the notification shade or another window, a field keeps the focus
        // and shows no caret, as an EditText does. A window that never has the focus (an input
        // method's, an overlay's) hears nothing here and stays as it is.
        window?.setWindowActive(hasWindowFocus)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        // Behind another app nothing is drawn, and the pictures are as large as the window.
        if (visibility != VISIBLE && renderer.dropPictures()) invalidate()
    }

    private fun claimSafeArea(area: Edges, keyboard: Float) {
        safeAreaOwner = WeakReference(this)
        if (SystemAppearance.safeArea != area) SystemAppearance.safeArea = area
        if (SystemAppearance.keyboardHeight != keyboard) SystemAppearance.keyboardHeight = keyboard
    }

    /** How far the keyboard reaches above the bars at the bottom, in logical pixels; 0 while it is closed. */
    private fun keyboardOf(insets: WindowInsets): Float {
        if (Build.VERSION.SDK_INT < 30) return 0f
        val ime = insets.getInsets(WindowInsets.Type.ime()).bottom
        val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).bottom
        return ((ime - bars).coerceAtLeast(0)) / density
    }

    private fun safeAreaOf(insets: WindowInsets): Edges {
        val left: Int
        val top: Int
        val right: Int
        val bottom: Int
        if (Build.VERSION.SDK_INT >= 30) {
            val bars = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime(),
            )
            left = bars.left; top = bars.top; right = bars.right; bottom = bars.bottom
        } else {
            @Suppress("DEPRECATION")
            run {
                left = insets.systemWindowInsetLeft; top = insets.systemWindowInsetTop
                right = insets.systemWindowInsetRight; bottom = insets.systemWindowInsetBottom
            }
        }
        return Edges(top / density, right / density, bottom / density, left / density)
    }

    override fun onDraw(canvas: Canvas) {
        val current = window ?: return
        // The safe area is the activity's; an overlay is a window elsewhere on the screen.
        current.hasSystemBars = !isOverlay
        current.calmRefreshNanos = calmRefreshNanos()
        val scene = drawFrame(current, width / density, height / density)
        askForFrameRate(steadyFrameRate(current.paceNanos))
        // Not in the frame being drawn: the window's attributes lead to a layout.
        if (calmScreen.frame(current.paceNanos, current.frameTimeNanos, fingerIsDown || !ownsScreen())) post(afterFrame)
        renderer.inPlace = if (inPlaceViews.isEmpty()) null else inPlaceDrawer
        renderer.scale = density
        renderer.renderWindow(canvas, scene, width, height, current.frameTimeNanos)
        applySystemBars(current)
        // A keyboard whose content changed height (another layout, a taller row) is measured
        // again; its first frame at the new height is the next one.
        if (isInputMethod && abs(current.contentHeight(width / density) * density - height) >= 1f) requestLayout()
        // The frame may have replaced the field's text, or moved its caret.
        inputConnection?.sync(external = true)
    }

    // Whether this view is an activity's, and not a keyboard's or an overlay's; and whether its
    // window is being drawn: what [requestFrame] goes by.
    private val inActivity = activityOf(context) != null
    private var drawing = false

    private fun drawFrame(window: Window, width: Float, height: Float): Scene {
        drawing = true
        try {
            return window.draw(width, height, density)
        } finally {
            drawing = false
        }
    }

    // The frames a second the system was last asked for, 0 for none.
    private var askedFrameRate = 0

    /**
     * Tells the system how often the picture changes while only a canvas moves by itself, and
     * slowly, so that the screen need not refresh several times for each of its frames: for a
     * view as large as the window the system takes 60 Hz or the fastest the screen can, by the
     * phone, however seldom it draws. With 0 that is so again. Android takes the wish with the
     * frame being drawn, drops it a tenth of a second after the last frame that had one, and
     * refreshes fast for a touch whatever was asked for.
     */
    private fun askForFrameRate(rate: Int) {
        if (rate == askedFrameRate || Build.VERSION.SDK_INT < 35) return
        askedFrameRate = rate
        requestedFrameRate = if (rate == 0) REQUESTED_FRAME_RATE_CATEGORY_DEFAULT else rate.toFloat()
    }

    private val calmScreen = CalmScreen()
    private var fingerIsDown = false

    // What this view asked the screen for, 0 for nothing.
    private var calmRate = 0f
    private val afterFrame = Runnable { tellScreen() }

    /**
     * Whether what moves on the screen is this view's alone: it fills the window in front, and
     * no Android view in it (a film, another app's widget) could move without its knowing.
     */
    private fun ownsScreen(): Boolean = Build.VERSION.SDK_INT >= 31 && !isOverlay && !isInputMethod &&
        childCount == 0 && hasWindowFocus() && width >= rootView.width && height >= rootView.height

    /**
     * Has the window ask for a slower screen while it is calm, and for nothing again after it.
     * Phones that pass over a view's wish ([askForFrameRate]; One UI does) listen to a window's.
     * The system takes that one literally, touch or not, so it is taken back as soon as a finger
     * comes down or anything else moves.
     */
    private fun tellScreen() {
        if (Build.VERSION.SDK_INT < 31) return
        val mode = display?.mode
        val activity = activity() ?: return
        // Only rates the screen changes to without going dark for a moment, and none beside
        // another app, which may move.
        val rate = if (calmScreen.paceNanos == 0L || mode == null || activity.isInMultiWindowMode) 0f
        else calmRefreshRate(calmScreen.paceNanos, mode.alternativeRefreshRates + mode.refreshRate)
        if (rate == calmRate) return
        val window = activity.window ?: return
        val attributes = window.attributes
        // An app that asks for a rate itself knows better. And a dialog has a window of its own.
        if (attributes.preferredRefreshRate != calmRate || rate != 0f && window.decorView !== rootView) return
        calmRate = rate
        attributes.preferredRefreshRate = rate
        window.attributes = attributes
    }

    /** How long the screen shows a picture while it does as [tellScreen] asked, 0 otherwise: a wish is not always heard. */
    private fun calmRefreshNanos(): Long {
        if (calmRate == 0f) return 0L
        val rate = display?.refreshRate ?: return 0L
        return if (abs(rate - calmRate) < 1f) (1_000_000_000L / rate).toLong() else 0L
    }

    private fun activity(): Activity? {
        var at: Context? = context
        while (at is ContextWrapper && at !is Activity) at = at.baseContext
        return at as? Activity
    }

    /** The fast screen back at once. */
    private fun wakeScreen() {
        if (calmScreen.stop()) tellScreen()
    }

    /**
     * Lets the UI show through the system bars, and gives their signs the shade that is legible
     * on what it draws there: after each frame that was [drawn], and when the pixels behind a bar
     * were looked at.
     */
    private fun applySystemBars(window: Window, drawn: Boolean = true) {
        if (isInputMethod) return applyButtonsUnderKeys(window)
        val activity = context as? Activity ?: return
        // From Android 15 on, apps draw behind the navigation bar, and with three buttons the
        // system lays a scrim over that in the colour of the window's background: a strip of
        // another colour under an app's own bar. The content goes on behind the buttons
        // (Window.intoBars) and their shade is chosen for it, so the scrim goes, also for content
        // that reports no colour. This runs after the decor is built, which reads the theme's
        // value and would overwrite an earlier one.
        if (!scrimOff) {
            scrimOff = true
            if (Build.VERSION.SDK_INT >= 29) activity.window.isNavigationBarContrastEnforced = false
            // There the system also forces dark buttons on every window with a light background,
            // over what the app says about them, until the app names a colour for the bar.
            @Suppress("DEPRECATION")
            if (activity.barsAreClear) activity.window.navigationBarColor = 0
        }
        val color = window.contentColor ?: SystemAppearance.windowColor
        if (color != null && color != appliedWindowColor) {
            appliedWindowColor = color
            // What shows until a frame reaches the window's edges, as while it is resized.
            activity.window.setBackgroundDrawable(ColorDrawable(color.argb))
        }
        val behind = window.lookBehindStatusBar()
        val status = window.isDarkBehindStatusBar(behind)
        tellStatusBarGround(activity, window.statusBarGround(behind), status)
        val atButtons = window.lookBehindButtons()
        val buttons = window.isDarkBehindNavigationBar(atButtons)
        if (drawn) barPixels?.frame(activity, window, window.unknownBehindStatusBar(behind), window.unknownBehindButtons(atButtons))
        if (status == appliedDarkStatus && buttons == appliedDarkButtons) return
        appliedDarkStatus = status
        appliedDarkButtons = buttons
        shadeSigns(activity.window, status, buttons)
    }

    private fun tellStatusBarGround(activity: Activity, color: Color?, dark: Boolean?) {
        @OptIn(ExperimentalKpuiApi::class)
        val listener = onStatusBarGround ?: return
        if (told && color == toldGround && dark == toldGroundDark) return
        told = true
        toldGround = color
        toldGroundDark = dark
        listener(activity, color, dark)
    }

    /**
     * Gives the strip with the system's buttons under an input method's keys the colour the
     * keys lie on. The system fills it by itself otherwise: with a white or dark veil over
     * what the view draws there from Android 15 on, before that in the theme's black.
     */
    private fun applyButtonsUnderKeys(window: Window) {
        val keyboard = (context as? InputMethodService)?.window?.window ?: return
        if (!scrimOff) {
            scrimOff = true
            if (Build.VERSION.SDK_INT >= 29) keyboard.isNavigationBarContrastEnforced = false
        }
        val ground = window.colorAtFoot()
        if (ground.alpha < 0xFF || ground == appliedWindowColor) return
        appliedWindowColor = ground
        val dark = ground.luminance() < DARK_OR_LIGHT
        // Before Android 8 the buttons are always white.
        @Suppress("DEPRECATION")
        if (dark || Build.VERSION.SDK_INT >= 26) keyboard.navigationBarColor = ground.argb
        shadeSigns(keyboard, status = null, buttons = dark)
    }

    /** Light signs over what is dark and dark ones over what is light; `null` leaves a bar's as they are. */
    private fun shadeSigns(target: android.view.Window, status: Boolean?, buttons: Boolean?) {
        if (Build.VERSION.SDK_INT >= 30) {
            var mask = 0
            var light = 0
            if (status != null) {
                mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                if (!status) light = mask
            }
            if (buttons != null) {
                mask = mask or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                if (!buttons) light = light or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            }
            target.insetsController?.setSystemBarsAppearance(light, mask)
        } else {
            @Suppress("DEPRECATION")
            run {
                var flags = systemUiVisibility
                if (status != null) {
                    flags = if (status) flags and SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv() else flags or SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                }
                if (buttons != null && Build.VERSION.SDK_INT >= 26) {
                    flags = if (buttons) flags and SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv() else flags or SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                }
                systemUiVisibility = flags
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Platform views (roadmap K2)
    // -----------------------------------------------------------------------------------------

    /**
     * Shows [view] wherever the UI has a [dev.kpui.PlatformView] with [key], replacing a view
     * added with that key before. Until a frame shows its box, it is invisible.
     *
     * A view is drawn above all of kpui's canvas and hidden while anything kpui paints later
     * covers it. With [inPlace] it is drawn where its box lies among kpui's elements instead,
     * within their clips and opacity, so that what is painted after it, a video's controls or a
     * camera's buttons, shows over it (roadmap K12). That works for views that draw into the
     * window, a `TextureView` among them, but not for a `SurfaceView`, which has a surface of
     * its own. Such a view gets touches only while nothing lies over it.
     */
    @JvmOverloads
    fun addPlatformView(key: Any, view: AndroidView, inPlace: Boolean = false) {
        if (platformViews[key] === view && (view in inPlaceViews) == inPlace) return
        removePlatformView(key)
        platformViews[key] = view
        if (inPlace) inPlaceViews.add(view)
        view.visibility = INVISIBLE
        addView(view)
        place(key, view)
    }

    /** Removes the native view added with [key], if there is one. */
    fun removePlatformView(key: Any) {
        val view = platformViews.remove(key) ?: return
        inPlaceViews.remove(view)
        if (touchTarget === view) {
            touchTarget = null
            touchTargetKey = null
        }
        removeView(view)
    }

    /** The native view added with [key], or `null`. */
    fun platformView(key: Any): AndroidView? = platformViews[key]

    /** The native views that are shown, for screen readers. */
    internal val shownPlatformViews: List<AndroidView>
        get() = platformViews.values.filter { it.visibility == VISIBLE }

    override fun placePlatformViews(boxes: List<PlatformViewBox>) {
        platformBoxes = boxes
        for ((key, view) in platformViews) place(key, view)
    }

    /** Puts [view] where its box is, measured to its size and clipped to what shows of it. */
    private fun place(key: Any, view: AndroidView) {
        val inPlace = view in inPlaceViews
        // What is painted over a view drawn in place lies over it; only a view above the canvas
        // has to give way.
        val box = platformBoxes.firstOrNull { it.key == key && (it.shown || (inPlace && !it.visible.isEmpty && it.opacity > 0f)) }
        if (box == null) {
            if (touchTarget === view) cancelTouchTarget()
            if (view.visibility != INVISIBLE) view.visibility = INVISIBLE
            return
        }
        val b = box.bounds
        val left = (b.x * density).roundToInt()
        val top = (b.y * density).roundToInt()
        val width = steadyPixels(view.measuredWidth, (b.right * density).roundToInt() - left)
        val height = steadyPixels(view.measuredHeight, (b.bottom * density).roundToInt() - top)
        if (view.isLayoutRequested || view.measuredWidth != width || view.measuredHeight != height) {
            view.measure(
                MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
            )
        }
        view.layout(left, top, left + width, top + height)
        val v = box.visible
        // Drawn in place, the scene's clips and layers apply to it as to any element.
        val clip = if (v == b || inPlace) {
            null
        } else {
            android.graphics.Rect(
                (v.x * density).roundToInt() - left, (v.y * density).roundToInt() - top,
                (v.right * density).roundToInt() - left, (v.bottom * density).roundToInt() - top,
            )
        }
        if (view.clipBounds != clip) view.clipBounds = clip
        val alpha = if (inPlace) 1f else box.opacity
        if (view.alpha != alpha) view.alpha = alpha
        if (view.visibility != VISIBLE) view.visibility = VISIBLE
    }

    // Draws the native view of [key] where the scene's marker for it lies, if it is one drawn
    // in place: in the canvas's current transform, clip and layer, at the box's corner.
    private val inPlaceDrawer = { canvas: Canvas, key: Any, x: Float, y: Float ->
        val view = platformViews[key]
        if (view != null && view in inPlaceViews && view.visibility == VISIBLE) {
            canvas.save()
            canvas.translate(x, y)
            canvas.scale(1f / density, 1f / density)
            canvas.translate(-view.left.toFloat(), -view.top.toFloat())
            drawingInPlace = true
            try {
                drawChild(canvas, view, drawingTime)
            } finally {
                drawingInPlace = false
                canvas.restore()
            }
        }
    }

    override fun drawChild(canvas: Canvas, child: AndroidView, drawingTime: Long): Boolean {
        // A view drawn in place was drawn with the scene; dispatchDraw would draw it again on top.
        if (!drawingInPlace && child in inPlaceViews) return false
        return super.drawChild(canvas, child, drawingTime)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Native views get their size from their box when they are placed, in onLayout.
        val width = getDefaultSize(suggestedMinimumWidth, widthMeasureSpec)
        val height = if (isInputMethod && MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.EXACTLY) {
            inputMethodHeight(width, heightMeasureSpec)
        } else {
            getDefaultSize(suggestedMinimumHeight, heightMeasureSpec)
        }
        setMeasuredDimension(width, height)
    }

    /** The height of an input method's content at [width] pixels, within what [spec] allows. */
    private fun inputMethodHeight(width: Int, spec: Int): Int {
        val current = window ?: return 0
        val logicalWidth = width / density
        var wanted = current.contentHeight(logicalWidth)
        if (wanted.isNaN() || contentIsStale) {
            // Before the first frame there is no layout to ask, and after the bars came or moved
            // it is the one from before: one is made, at the most the parent allows, and never
            // shown.
            contentIsStale = false
            val most = if (MeasureSpec.getMode(spec) == MeasureSpec.UNSPECIFIED) resources.displayMetrics.heightPixels else MeasureSpec.getSize(spec)
            drawFrame(current, logicalWidth, most / density)
            wanted = current.contentHeight(logicalWidth)
        }
        val pixels = kotlin.math.ceil(wanted * density).toInt()
        return if (MeasureSpec.getMode(spec) == MeasureSpec.AT_MOST) minOf(pixels, MeasureSpec.getSize(spec)) else pixels
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        // A native view that asked for layout (its content changed) is measured again here.
        for ((key, view) in platformViews) place(key, view)
    }

    override fun takePlatformPress(key: Any) {
        if (touchTargetKey == key) cancelTouchTarget()
    }

    /** Hands [event] to [target] in its own coordinates; returns whether it took it. */
    private fun forward(target: AndroidView, event: MotionEvent): Boolean {
        val copy = MotionEvent.obtain(event)
        copy.offsetLocation((scrollX - target.left).toFloat(), (scrollY - target.top).toFloat())
        val handled = target.dispatchTouchEvent(copy)
        copy.recycle()
        return handled
    }

    /** The native view loses the touch in progress: it gets a cancel and nothing more of it. */
    private fun cancelTouchTarget() {
        val target = touchTarget ?: return
        touchTarget = null
        touchTargetKey = null
        val now = SystemClock.uptimeMillis()
        val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        target.dispatchTouchEvent(cancel)
        cancel.recycle()
    }

    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        super.requestDisallowInterceptTouchEvent(disallowIntercept)
        // The native view keeps the touch: what the window started with it ends without effect.
        if (disallowIntercept && touchTarget != null && !touchKeptByTarget) {
            touchKeptByTarget = true
            window?.touchCancel()
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val current = window ?: return super.dispatchTouchEvent(event)
        val action = event.actionMasked
        fingerIsDown = action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL
        if (fingerIsDown) wakeScreen()
        if (action == MotionEvent.ACTION_DOWN) {
            cancelTouchTarget()
            touchKeptByTarget = false
            val key = current.platformViewAt(event.x / density, event.y / density)
            val view = if (key != null) platformViews[key] else null
            if (view != null && view.visibility == VISIBLE && forward(view, event)) {
                touchTarget = view
                touchTargetKey = key
            }
        } else {
            touchTarget?.let { forward(it, event) }
        }
        if (!touchKeptByTarget) onTouchEvent(event)
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            touchTarget = null
            touchTargetKey = null
            touchKeptByTarget = false
        }
        return true
    }

    // -----------------------------------------------------------------------------------------
    // Accessibility (roadmap M8): the window's semantics as virtual views, see KpuiAccessibility
    // -----------------------------------------------------------------------------------------

    override fun getAccessibilityNodeProvider(): android.view.accessibility.AccessibilityNodeProvider = accessibility

    override fun dispatchHoverEvent(event: MotionEvent): Boolean =
        accessibility.dispatchHoverEvent(event) || super.dispatchHoverEvent(event)

    // -----------------------------------------------------------------------------------------
    // WindowHost
    // -----------------------------------------------------------------------------------------

    override fun requestFrame() {
        if (inActivity) return postInvalidateOnAnimation()
        // Some phones (One UI 9) run no animation callbacks in a process whose last activity went
        // away, and that is what postInvalidateOnAnimation waits for: a keyboard stood still once
        // its settings had been opened and closed. The frame itself is no such callback.
        when {
            handler?.looper?.isCurrentThread != true -> postInvalidate()
            // Asked for at once, the next frame would hold back the thread's other messages until
            // it is drawn, and something that moves by itself would never let them through.
            drawing -> postInvalidate()
            else -> invalidate()
        }
    }

    override fun requestFrameAfter(delayMillis: Long) = postInvalidateDelayed(delayMillis)

    override fun setCursor(cursor: Cursor) {}

    // A field took the focus while this view's window did not have the input focus yet (a field
    // with `autoFocus()` in an activity that is just starting): Android serves no view of such a
    // window, so the keyboard was asked for in vain and has to be asked again.
    private var keyboardOwed = false

    override fun setTextInputActive(active: Boolean) {
        // A keyboard's own field (a search among emoji) gets its text from the keyboard.
        if (isInputMethod) return
        val manager = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        if (active) {
            requestFocus()
            keyboardOwed = !hasWindowFocus()
            manager.restartInput(this)
            manager.showSoftInput(this, 0)
        } else {
            keyboardOwed = false
            manager.hideSoftInputFromWindow(windowToken, 0)
        }
    }

    /**
     * The window has the input focus now: asks for the keyboard that a field asked for before
     * ([keyboardOwed]). Android answered that request with "Ignoring showSoftInput() as view is
     * not served", and where the activity's `windowSoftInputMode` brought the keyboard up all
     * the same, what it typed went to a connection the field did not hear. Posted, because the
     * input method manager learns of the window's focus only after the views did.
     */
    private fun askForKeyboardAgain() {
        if (!keyboardOwed) return
        keyboardOwed = false
        post {
            if (isInputMethod || !isAttachedToWindow || !hasWindowFocus() || window?.acceptsTextInput != true) return@post
            val manager = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            requestFocus()
            manager.restartInput(this)
            manager.showSoftInput(this, 0)
        }
    }

    /** The window inserted what the keyboard composed: it starts over with the field as it is now. */
    override fun resetInputMethod() {
        if (isInputMethod) return
        val manager = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        inputConnection?.active = false
        inputConnection = null
        manager.restartInput(this)
    }

    override fun ask(request: PlatformRequest<*>, answer: (Any?) -> Unit) = PlatformRequests.ask(context, request, answer)

    /**
     * Asks Android [request] for the content shown here and suspends until it answers: a
     * permission, a role, an activity's result ([Window.ask]). An activity asks for what its
     * app needs from a coroutine and hands the answer to its model:
     *
     * ```
     * scope.launch { model.contactsAllowed = view.ask(PermissionRequest(listOf(READ_CONTACTS))).allGranted }
     * ```
     */
    suspend fun <A> ask(request: PlatformRequest<A>): A =
        (window ?: error("KpuiView.ask before setContent")).ask(request)

    override fun setHandlesBack(handles: Boolean) {
        takesBack = handles
        updateBackCallback()
    }

    // The constants of each kind as the system's own apps use them; where one is newer than the
    // phone, the nearest older one. performHapticFeedback leaves them out while the user has
    // touch feedback turned off.
    override fun performHaptic(kind: Haptic) {
        val sdk = Build.VERSION.SDK_INT
        val constant = when (kind) {
            Haptic.KeyPress -> HapticFeedbackConstants.KEYBOARD_TAP
            Haptic.LongPress -> HapticFeedbackConstants.LONG_PRESS
            Haptic.Tick -> if (sdk >= 34) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.CLOCK_TICK
            Haptic.Drop -> if (sdk >= 30) HapticFeedbackConstants.GESTURE_END else HapticFeedbackConstants.VIRTUAL_KEY
            Haptic.Confirm -> if (sdk >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
            Haptic.Reject -> if (sdk >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
            Haptic.TextHandleMove ->
                if (sdk >= 27) HapticFeedbackConstants.TEXT_HANDLE_MOVE else HapticFeedbackConstants.CLOCK_TICK
        }
        performHapticFeedback(constant)
    }

    // The flag of the window this view is in, held while the view is attached and visible, so
    // an activity in the background or a view taken away lets the screen go dark again.
    // WindowHost's function has View's own signature, so this overrides View.setKeepScreenOn
    // too: `keepScreenOn = on` would call itself until the stack ran out (a journey's Start in
    // Maps crashed the whole app on a phone). View's flag is set through super.
    override fun setKeepScreenOn(on: Boolean) {
        super<ViewGroup>.setKeepScreenOn(on)
    }

    // From Android 10 on, gesture navigation takes swipes from the left and right edge as back;
    // these boxes keep it off (a drawer's edge strip). The system honours 200 dp of each edge.
    override fun setSystemGestureExclusion(areas: List<Rect>) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        systemGestureExclusionRects = areas.map {
            android.graphics.Rect(
                (it.x * density).roundToInt(), (it.y * density).roundToInt(),
                (it.right * density).roundToInt(), (it.bottom * density).roundToInt(),
            )
        }
    }

    /**
     * From Android 13 on, the system decides before a back gesture whether the app takes it, to
     * animate going home otherwise, and apps that target 16 or later get no back key at all:
     * a callback is registered exactly while an element takes back. Apps that are not opted in
     * to predictive back below 16 get the key instead, see [onKeyDown].
     */
    private fun updateBackCallback() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val wanted = takesBack && isAttachedToWindow
        val registered = backCallback as OnBackInvokedCallback?
        if (wanted && registered == null) {
            val dispatcher = findOnBackInvokedDispatcher() ?: return
            val callback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                backAnimationCallback()
            } else {
                OnBackInvokedCallback { window?.back() }
            }
            dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
            backCallback = callback
            backDispatcher = dispatcher
        } else if (!wanted && registered != null) {
            (backDispatcher as OnBackInvokedDispatcher).unregisterOnBackInvokedCallback(registered)
            backCallback = null
            backDispatcher = null
        }
    }

    /**
     * From Android 14 on, the callback also hears the gesture while it runs (predictive back),
     * which the window passes to the element that back goes to ([dev.kpui.Div.onBackProgress]).
     * Called only from 14 on: the anonymous class is loaded when it is made.
     */
    private fun backAnimationCallback(): OnBackInvokedCallback = object : OnBackAnimationCallback {
        override fun onBackStarted(backEvent: BackEvent) {
            window?.backStarted(backEvent.progress, edgeOf(backEvent))
        }

        override fun onBackProgressed(backEvent: BackEvent) {
            window?.backProgressed(backEvent.progress, edgeOf(backEvent))
        }

        override fun onBackCancelled() {
            window?.backCancelled()
        }

        override fun onBackInvoked() {
            window?.back()
        }
    }

    private fun edgeOf(event: BackEvent): BackEdge = when (event.swipeEdge) {
        BackEvent.EDGE_LEFT -> BackEdge.Left
        BackEvent.EDGE_RIGHT -> BackEdge.Right
        // EDGE_NONE (Android 16): back from a key or a button that still animates.
        else -> BackEdge.None
    }

    override var clipboardText: String?
        get() {
            val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = manager.primaryClip ?: return null
            if (clip.itemCount == 0) return null
            return clip.getItemAt(0).coerceToText(context)?.toString()
        }
        set(value) {
            val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            manager.setPrimaryClip(ClipData.newPlainText("text", value ?: ""))
        }

    // From the clip's description alone: reading the clip itself has Android tell the user that
    // the app pasted something.
    override val clipboardHasPicture: Boolean
        get() {
            val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            return manager.primaryClipDescription?.hasMimeType("image/*") == true
        }

    override fun clipboardPicture(): PickedFile? {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = manager.primaryClip ?: return null
        val uri = (0 until clip.itemCount).firstNotNullOfOrNull { clip.getItemAt(it).uri } ?: return null
        return pickedFile(context.contentResolver, uri)
    }

    // -----------------------------------------------------------------------------------------
    // Touch
    // -----------------------------------------------------------------------------------------

    // The gestures themselves are told apart in common code (Window.touchDown, roadmap I4);
    // this only translates Android's events, every finger with its id, in logical pixels.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val current = window ?: return false
        val time = event.eventTime
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!isInputMethod) requestFocus()
                current.touchDown(event.getPointerId(0), event.x / density, event.y / density, time, sharedWith = touchTargetKey)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val i = event.actionIndex
                current.touchDown(event.getPointerId(i), event.getX(i) / density, event.getY(i) / density, time)
            }
            MotionEvent.ACTION_MOVE -> {
                // The moves batched since the last event first, so the speed of a fling is right.
                for (h in 0 until event.historySize) {
                    val t = event.getHistoricalEventTime(h)
                    for (i in 0 until event.pointerCount) {
                        current.touchMove(event.getPointerId(i), event.getHistoricalX(i, h) / density, event.getHistoricalY(i, h) / density, t)
                    }
                }
                for (i in 0 until event.pointerCount) {
                    current.touchMove(event.getPointerId(i), event.getX(i) / density, event.getY(i) / density, time)
                }
                if (current.isTouchScrolling || current.isDragging) parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val i = event.actionIndex
                current.touchUp(event.getPointerId(i), event.getX(i) / density, event.getY(i) / density, time)
            }
            MotionEvent.ACTION_UP -> current.touchUp(event.getPointerId(0), event.x / density, event.y / density, time)
            MotionEvent.ACTION_CANCEL -> current.touchCancel()
        }
        // A touch moves the caret or edits (the toolbar's paste) as the user wants: the
        // keyboard hears of it, without starting over.
        inputConnection?.sync(external = false)
        return true
    }

    // -----------------------------------------------------------------------------------------
    // Keyboard
    // -----------------------------------------------------------------------------------------

    private fun modifiers(event: KeyEvent) = Modifiers(
        control = event.isCtrlPressed, shift = event.isShiftPressed, alt = event.isAltPressed, meta = event.isMetaPressed,
    )

    // kpui's name for a key, the one the desktop hosts give it: punctuation and other keys with
    // a character are named by it without Shift, so that Ctrl+/ or Ctrl+] from a hardware
    // keyboard reach shortcuts as they do on the desktop.
    private fun keyName(keyCode: Int, event: KeyEvent): String? = when (keyCode) {
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> "enter"
        KeyEvent.KEYCODE_ESCAPE -> "escape"
        KeyEvent.KEYCODE_DEL -> "backspace"
        KeyEvent.KEYCODE_FORWARD_DEL -> "delete"
        KeyEvent.KEYCODE_TAB -> "tab"
        KeyEvent.KEYCODE_SPACE -> "space"
        KeyEvent.KEYCODE_DPAD_LEFT -> "left"
        KeyEvent.KEYCODE_DPAD_RIGHT -> "right"
        KeyEvent.KEYCODE_DPAD_UP -> "up"
        KeyEvent.KEYCODE_DPAD_DOWN -> "down"
        KeyEvent.KEYCODE_MOVE_HOME -> "home"
        KeyEvent.KEYCODE_MOVE_END -> "end"
        KeyEvent.KEYCODE_PAGE_UP -> "pageup"
        KeyEvent.KEYCODE_PAGE_DOWN -> "pagedown"
        in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> ('a' + (keyCode - KeyEvent.KEYCODE_A)).toString()
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> ('0' + (keyCode - KeyEvent.KEYCODE_0)).toString()
        in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> "f${keyCode - KeyEvent.KEYCODE_F1 + 1}"
        KeyEvent.KEYCODE_INSERT -> "insert"
        else -> {
            val char = event.getUnicodeChar(0)
            if (char != 0 && char and KeyCharacterMap.COMBINING_ACCENT == 0 && !Character.isISOControl(char) && !Character.isWhitespace(char)) {
                String(Character.toChars(char)).lowercase()
            } else {
                null
            }
        }
    }

    /** The character [event] types, or null for a key that types none (an accent waits for its letter) or is part of a shortcut. */
    private fun typedBy(event: KeyEvent): String? {
        val char = event.unicodeChar
        val none = char == 0 || char and KeyCharacterMap.COMBINING_ACCENT != 0 || Character.isISOControl(char)
        return if (none || event.isCtrlPressed || event.isMetaPressed) null else String(Character.toChars(char))
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val current = window ?: return super.onKeyDown(keyCode, event)
        // Back below Android 13, or from apps not opted in to predictive back: taken on the
        // release, as the system does, and only while an element takes it.
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (!takesBack) return super.onKeyDown(keyCode, event)
            event.startTracking()
            return true
        }
        // A keyboard that marked the word at the caret, as Gboard does while one types on a
        // hardware keyboard, lets the keys through. They edit the text beside the word, as in an EditText.
        val name = keyName(keyCode, event)
        if (current.composition != null && (name != null || typedBy(event) != null)) current.finishComposition()
        var handled = false
        name?.let { handled = current.keyDown(it, modifiers(event), event.repeatCount > 0, typedBy(event)) }
        val char = event.unicodeChar
        if (char != 0 && !event.isCtrlPressed && !event.isMetaPressed) {
            val typed = typedText(char)
            if (typed == null) handled = true
            else if (typed.isNotEmpty() && current.textInput(typed)) handled = true
        }
        inputConnection?.sync(external = false)
        return handled || super.onKeyDown(keyCode, event)
    }

    // Dead keys of a hardware keyboard (^ on a German one), whose accent goes on the next character.
    private val deadKeys = DeadKeys { accent, char -> KeyEvent.getDeadChar(accent, char) }

    /**
     * What a key with the character [char] types; `null` for a dead key, which types nothing
     * yet. A dead key's character carries [KeyCharacterMap.COMBINING_ACCENT], which is no code
     * point: typed as it came, it threw and ended the app.
     */
    private fun typedText(char: Int): String? {
        if (char and KeyCharacterMap.COMBINING_ACCENT != 0) {
            deadKeys.dead(char and KeyCharacterMap.COMBINING_ACCENT_MASK)
            return null
        }
        return deadKeys.typed(char)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val current = window ?: return super.onKeyUp(keyCode, event)
        if (keyCode == KeyEvent.KEYCODE_BACK && event.isTracking && !event.isCanceled) {
            return current.back() || super.onKeyUp(keyCode, event)
        }
        val handled = keyName(keyCode, event)?.let { current.keyUp(it, modifiers(event)) } ?: false
        inputConnection?.sync(external = false)
        return handled || super.onKeyUp(keyCode, event)
    }

    override fun onCheckIsTextEditor(): Boolean = !isInputMethod && window?.acceptsTextInput == true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        inputConnection?.active = false
        inputConnection = null
        val current = window ?: return null
        if (isInputMethod || !current.acceptsTextInput) return null
        // A real connection (roadmap M7, part 2): the keyboard composes in the field and reads
        // the text around the caret, see KpuiInputConnection.
        val connection = KpuiInputConnection(this, current)
        connection.describe(outAttrs)
        inputConnection = connection
        return connection
    }

    /** Android asked for a connection after [connection] and did not take it: [connection] is the one in use. */
    internal fun keepConnection(connection: KpuiInputConnection, of: Window) {
        // Not one of the content that was shown before.
        if (window !== of || !of.acceptsTextInput) return
        inputConnection?.active = false
        connection.active = true
        inputConnection = connection
    }

    companion object {
        /**
         * Hears what each activity of this process shows behind the status bar, whenever that
         * changes, on the main thread: for a status bar of one's own that lies over the system's
         * and is to look like the app below it, as the system's does. The colour is one for the
         * whole strip, not opaque where the UI shows a picture there and reported none
         * ([dev.kpui.reportContentBehindBars]), and `null` for a view that does not reach behind
         * the bar. The last value says whether the signs there should be light, `null` where
         * nobody knows.
         */
        @ExperimentalKpuiApi
        var onStatusBarGround: ((activity: Activity, color: Color?, dark: Boolean?) -> Unit)? = null
    }
}

/**
 * Text sizes as Android scales them for the font size the user chose: in proportion up to 130 %
 * and less than that for large text from Android 14 on, as for `sp` units.
 */
private class AndroidFontScale(val factor: Float, resources: android.content.res.Resources) : FontScale {
    private val metrics = resources.displayMetrics

    override fun scale(size: Float): Float =
        if (Build.VERSION.SDK_INT >= 34) {
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size, metrics) / metrics.density
        } else {
            size * factor
        }
}

// Keys of what KpuiView saves of itself in its saved instance state.
private const val SUPER_STATE = "kpui.super"
private const val KPUI_STATE = "kpui.window"

// The id setKpuiContent gives its view, which the system needs to save the view's state.
// Outside the ranges of the app's resources (0x7f...) and the system's (0x01...).
private const val CONTENT_VIEW_ID = 0x0b9c0001

/**
 * Makes a kpui view the content of this activity and returns the hosting [KpuiView]. The view
 * gets an id, so that it saves its state with the activity ([KpuiView.keepState]).
 *
 * The view [root] makes is [released][dev.kpui.Entity.release] once the activity is destroyed and
 * nothing else shows it: its coroutines and subscriptions end. It stays as it is when the
 * activity is destroyed only to be made anew, for a rotation or another language. Models of
 * your own live on until you release them.
 */
fun Activity.setKpuiContent(root: () -> KpuiRootView): KpuiView {
    val view = KpuiView(this)
    view.id = CONTENT_VIEW_ID
    val content = root()
    view.setContent(content)
    view.ownContent = content
    setContentView(view)
    drawBehindSystemBars()
    return view
}

// Whether the system itself draws this activity's content behind clear bars.
private val Activity.barsAreClear: Boolean
    get() = Build.VERSION.SDK_INT >= 35 && applicationInfo.targetSdkVersion >= 35

/**
 * Lets this activity's content fill the window behind the status bar and the navigation bar, and
 * makes the bars clear, so that they look like the app: [setKpuiContent] calls it. An activity
 * that makes its [KpuiView] itself and shows nothing beside it calls it after `setContentView`.
 * The UI keeps its content out of the bars with the safe area ([SystemAppearance.safeArea]),
 * and backgrounds that end at a bar go on behind it.
 *
 * From Android 15 on the system does this for every app that targets it. Before Android 8 the
 * navigation bar stays black: its buttons are always white there.
 */
@Suppress("DEPRECATION")
fun Activity.drawBehindSystemBars() {
    if (barsAreClear) return
    val window = window
    window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
    window.clearFlags(
        WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS or WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION,
    )
    window.statusBarColor = 0
    val clearButtons = Build.VERSION.SDK_INT >= 26
    if (clearButtons) window.navigationBarColor = 0
    if (Build.VERSION.SDK_INT >= 30) {
        window.setDecorFitsSystemWindows(false)
    } else {
        var flags = window.decorView.systemUiVisibility or
            AndroidView.SYSTEM_UI_FLAG_LAYOUT_STABLE or AndroidView.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        if (clearButtons) flags = flags or AndroidView.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        window.decorView.systemUiVisibility = flags
    }
}

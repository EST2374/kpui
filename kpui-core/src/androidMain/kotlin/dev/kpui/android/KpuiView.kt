package dev.kpui.android

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.text.InputType
import android.util.AttributeSet
import android.util.TypedValue
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.OverScroller
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import dev.kpui.Color
import dev.kpui.Cursor
import dev.kpui.Edges
import dev.kpui.FontScale
import dev.kpui.Modifiers
import dev.kpui.SystemAppearance
import dev.kpui.TextSystem
import dev.kpui.Window
import dev.kpui.WindowHost
import kotlin.math.abs
import kotlin.math.hypot
import android.view.View as AndroidView
import dev.kpui.View as KpuiRootView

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
 */
class KpuiView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : AndroidView(context, attrs), WindowHost {
    override val textSystem: TextSystem = androidTextSystem()

    private val density = resources.displayMetrics.density
    private val renderer = AndroidSceneRenderer()
    private val scroller = OverScroller(context)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop / density
    private val minFlingVelocity = ViewConfiguration.get(context).scaledMinimumFlingVelocity.toFloat()

    private var window: Window? = null
    private val accessibility = KpuiAccessibility(this)
    private var appliedDarkContent: Boolean? = null
    private var appliedWindowColor: Color? = null

    /** The window's own contrast setting while translucent content has it switched off. */
    private var themeContrastEnforced: Boolean? = null
    private var velocityTracker: VelocityTracker? = null

    // Gesture state, in logical pixels.
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var gestureDecided = false
    private var scrolling = false
    private var flingX = 0
    private var flingY = 0

    // Back: whether an element takes it (setHandlesBack), and from Android 13 on the callback
    // that says so to the system, with the dispatcher it is registered with. Typed `Any` so
    // that older versions never load those classes.
    private var takesBack = false
    private var backCallback: Any? = null
    private var backDispatcher: Any? = null

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        updateAppearance(resources.configuration)
    }

    /** Sets the root view. Replaces whatever was shown before. */
    fun setContent(root: KpuiRootView) {
        window?.dispose()
        val created = Window(this, root)
        window = created
        accessibility.attach(created)
        invalidate()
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
     * Activities that list `fontScale` in `android:configChanges` keep their state when the user
     * changes the font size; the new size arrives here.
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateAppearance(newConfig)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateBackCallback()
        accessibility.onAttachedToWindow()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        accessibility.onDetachedFromWindow()
        scroller.forceFinished(true)
        updateBackCallback()
    }

    // -----------------------------------------------------------------------------------------
    // Drawing
    // -----------------------------------------------------------------------------------------

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        // The view draws edge to edge; the UI learns through the safe area where system bars,
        // cutouts and the keyboard are, and pads its root accordingly.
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
        // A keyboard that opens grows the safe area, and the window scrolls the focused field
        // back into view by itself.
        SystemAppearance.safeArea = Edges(top / density, right / density, bottom / density, left / density)
        return insets
    }

    override fun onDraw(canvas: Canvas) {
        val current = window ?: return
        canvas.save()
        canvas.scale(density, density)
        val scene = current.draw(width / density, height / density, density)
        renderer.render(canvas, scene)
        canvas.restore()
        applySystemBars(current)
    }

    /** Gives the system bars the colours the UI asks for. */
    private fun applySystemBars(window: Window) {
        val activity = context as? Activity ?: return
        val color = window.contentColor ?: SystemAppearance.windowColor
        if (color != null && color != appliedWindowColor) {
            appliedWindowColor = color
            // From Android 15 on, apps draw behind the navigation bar. With three buttons the
            // system puts a scrim behind them in the colour of the window's background, and
            // forces dark icons if that is light; the theme's background would be what it uses.
            activity.window.setBackgroundDrawable(ColorDrawable(color.argb))
            if (Build.VERSION.SDK_INT >= 29) {
                // Content that lets something show through (a launcher over the wallpaper) would
                // otherwise get a contrast scrim behind three buttons; the content chose the
                // icons' colour for what is behind them. This runs after the decor is built,
                // which reads the theme's value and would overwrite an earlier one.
                val translucent = color.alpha < 0xFF
                if (translucent && themeContrastEnforced == null) {
                    themeContrastEnforced = activity.window.isNavigationBarContrastEnforced
                    activity.window.isNavigationBarContrastEnforced = false
                } else if (!translucent) {
                    themeContrastEnforced?.let { activity.window.isNavigationBarContrastEnforced = it }
                    themeContrastEnforced = null
                }
            }
        }
        val dark = window.contentIsDark ?: SystemAppearance.contentIsDark ?: return
        if (dark == appliedDarkContent) return
        appliedDarkContent = dark
        if (Build.VERSION.SDK_INT >= 30) {
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            activity.window.insetsController?.setSystemBarsAppearance(if (dark) 0 else mask, mask)
        } else {
            @Suppress("DEPRECATION")
            run {
                var flags = systemUiVisibility and SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
                if (Build.VERSION.SDK_INT >= 26) flags = flags and SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
                if (!dark) {
                    flags = flags or SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                    if (Build.VERSION.SDK_INT >= 26) flags = flags or SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                }
                systemUiVisibility = flags
            }
        }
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

    override fun requestFrame() = postInvalidateOnAnimation()

    override fun requestFrameAfter(delayMillis: Long) = postInvalidateDelayed(delayMillis)

    override fun setCursor(cursor: Cursor) {}

    override fun setTextInputActive(active: Boolean) {
        val manager = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        if (active) {
            requestFocus()
            manager.restartInput(this)
            manager.showSoftInput(this, 0)
        } else {
            manager.hideSoftInputFromWindow(windowToken, 0)
        }
    }

    override fun setHandlesBack(handles: Boolean) {
        takesBack = handles
        updateBackCallback()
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
            val callback = OnBackInvokedCallback { window?.back() }
            dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
            backCallback = callback
            backDispatcher = dispatcher
        } else if (!wanted && registered != null) {
            (backDispatcher as OnBackInvokedDispatcher).unregisterOnBackInvokedCallback(registered)
            backCallback = null
            backDispatcher = null
        }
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

    // -----------------------------------------------------------------------------------------
    // Touch
    // -----------------------------------------------------------------------------------------

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val current = window ?: return false
        val x = event.x / density
        val y = event.y / density
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scroller.forceFinished(true)
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }
                downX = x; downY = y; lastX = x; lastY = y
                gestureDecided = false
                scrolling = false
                requestFocus()
                current.mouseMove(x, y)
                // Focus moves when the finger lifts: a touch that turns into a scroll must not
                // take it from a text field and close the keyboard.
                current.mouseDown(x, y, touch = true)
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(event)
                if (!gestureDecided) {
                    val dx = downX - x
                    val dy = downY - y
                    if (hypot(dx, dy) > touchSlop) {
                        gestureDecided = true
                        // Only the dominant direction counts, so a horizontal drag on a slider
                        // inside a vertical list stays a drag.
                        val horizontal = abs(dx) > abs(dy)
                        if (current.canScroll(downX, downY, if (horizontal) dx else 0f, if (horizontal) 0f else dy)) {
                            scrolling = true
                            current.cancelPress()
                            current.mouseExit()
                            parent?.requestDisallowInterceptTouchEvent(true)
                        }
                    }
                }
                if (scrolling) current.scroll(downX, downY, lastX - x, lastY - y) else current.mouseMove(x, y)
                lastX = x; lastY = y
            }
            MotionEvent.ACTION_UP -> {
                if (scrolling) {
                    val tracker = velocityTracker
                    if (tracker != null) {
                        tracker.computeCurrentVelocity(1000)
                        val vx = -tracker.xVelocity
                        val vy = -tracker.yVelocity
                        if (abs(vx) > minFlingVelocity || abs(vy) > minFlingVelocity) {
                            flingX = 0; flingY = 0
                            scroller.fling(0, 0, vx.toInt(), vy.toInt(), Int.MIN_VALUE, Int.MAX_VALUE, Int.MIN_VALUE, Int.MAX_VALUE)
                            postInvalidateOnAnimation()
                        }
                    }
                } else {
                    current.mouseUp(x, y)
                }
                // A finger that lifts is no longer hovering; without this hover styles would stick.
                current.mouseExit()
                velocityTracker?.recycle()
                velocityTracker = null
            }
            MotionEvent.ACTION_CANCEL -> {
                current.cancelPress()
                current.mouseExit()
                velocityTracker?.recycle()
                velocityTracker = null
            }
        }
        return true
    }

    override fun computeScroll() {
        val current = window ?: return
        if (!scroller.computeScrollOffset()) return
        val dx = (scroller.currX - flingX) / density
        val dy = (scroller.currY - flingY) / density
        flingX = scroller.currX
        flingY = scroller.currY
        if ((dx != 0f || dy != 0f) && !current.scroll(downX, downY, dx, dy)) scroller.forceFinished(true)
        if (!scroller.isFinished) postInvalidateOnAnimation()
    }

    // -----------------------------------------------------------------------------------------
    // Keyboard
    // -----------------------------------------------------------------------------------------

    private fun modifiers(event: KeyEvent) = Modifiers(
        control = event.isCtrlPressed, shift = event.isShiftPressed, alt = event.isAltPressed, meta = event.isMetaPressed,
    )

    private fun keyName(keyCode: Int): String? = when (keyCode) {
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
        else -> null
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
        var handled = false
        keyName(keyCode)?.let { handled = current.keyDown(it, modifiers(event), event.repeatCount > 0) }
        val char = event.unicodeChar
        if (char != 0 && !event.isCtrlPressed && !event.isMetaPressed && !Character.isISOControl(char)) {
            if (current.textInput(String(Character.toChars(char)))) handled = true
        }
        return handled || super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val current = window ?: return super.onKeyUp(keyCode, event)
        if (keyCode == KeyEvent.KEYCODE_BACK && event.isTracking && !event.isCanceled) {
            return current.back() || super.onKeyUp(keyCode, event)
        }
        val handled = keyName(keyCode)?.let { current.keyUp(it, modifiers(event)) } ?: false
        return handled || super.onKeyUp(keyCode, event)
    }

    override fun onCheckIsTextEditor(): Boolean = window?.acceptsTextInput == true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val current = window ?: return null
        if (!current.acceptsTextInput) return null
        // kpui keeps the text itself, so the keyboard cannot read it back. Asking for a plain
        // field without suggestions keeps keyboards from relying on that.
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        outAttrs.imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            EditorInfo.IME_FLAG_NO_FULLSCREEN
        return object : BaseInputConnection(this, false) {
            // Length of text the keyboard is still composing; it is replaced on every update.
            private var composing = 0

            private fun removeComposing() {
                repeat(composing) { current.keyDown("backspace") }
                composing = 0
            }

            override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
                removeComposing()
                current.textInput(text.toString())
                composing = text.length
                return true
            }

            override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
                removeComposing()
                current.textInput(text.toString())
                return true
            }

            override fun finishComposingText(): Boolean {
                composing = 0
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                repeat(beforeLength) { current.keyDown("backspace") }
                repeat(afterLength) { current.keyDown("delete") }
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN) onKeyDown(event.keyCode, event)
                else if (event.action == KeyEvent.ACTION_UP) onKeyUp(event.keyCode, event)
                return true
            }

            override fun performEditorAction(actionCode: Int): Boolean {
                current.keyDown("enter")
                return true
            }
        }
    }
}

/**
 * Text sizes as Android scales them for the font size the user chose: in proportion up to 130 %
 * and less than that for large text from Android 14 on, as for `sp` units.
 */
private class AndroidFontScale(val factor: Float, resources: android.content.res.Resources) : FontScale {
    private val metrics = resources.displayMetrics
    private val density = metrics.density

    override fun scale(size: Float): Float =
        if (Build.VERSION.SDK_INT >= 34) {
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size, metrics) / density
        } else {
            size * factor
        }
}

/** Makes a kpui view the content of this activity and returns the hosting [KpuiView]. */
fun Activity.setKpuiContent(root: () -> KpuiRootView): KpuiView {
    val view = KpuiView(this)
    view.setContent(root())
    setContentView(view)
    return view
}

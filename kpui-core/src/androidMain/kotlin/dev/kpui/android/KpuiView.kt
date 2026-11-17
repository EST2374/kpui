package dev.kpui.android

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.os.Build
import android.text.InputType
import android.util.AttributeSet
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
import dev.kpui.Cursor
import dev.kpui.Edges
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
 * Touches arrive in the UI as mouse input, drags scroll the container under the finger, and
 * the soft keyboard opens whenever a text input has focus.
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
    private var appliedDarkContent: Boolean? = null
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

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        updateAppearance(resources.configuration)
    }

    /** Sets the root view. Replaces whatever was shown before. */
    fun setContent(root: KpuiRootView) {
        window?.dispose()
        window = Window(this, root)
        invalidate()
    }

    private fun updateAppearance(configuration: Configuration) {
        val night = configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        SystemAppearance.isDark = night == Configuration.UI_MODE_NIGHT_YES
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateAppearance(newConfig)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        scroller.forceFinished(true)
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
        applySystemBars()
    }

    /** Switches the status and navigation bar icons between light and dark when the UI asks for it. */
    private fun applySystemBars() {
        val dark = SystemAppearance.contentIsDark ?: return
        if (dark == appliedDarkContent) return
        appliedDarkContent = dark
        val activity = context as? Activity ?: return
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
                current.mouseDown(x, y)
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

/** Makes a kpui view the content of this activity and returns the hosting [KpuiView]. */
fun Activity.setKpuiContent(root: () -> KpuiRootView): KpuiView {
    val view = KpuiView(this)
    view.setContent(root())
    setContentView(view)
    return view
}

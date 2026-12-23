package dev.kpui.android

import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import dev.kpui.AccessibilityAction
import dev.kpui.LiveRegion
import dev.kpui.Role
import dev.kpui.SemanticsNode
import dev.kpui.SemanticsUpdate
import dev.kpui.Window
import android.view.View as AndroidView

/**
 * Tells Android's accessibility services (TalkBack, Switch Access, Voice Access) about a
 * [KpuiView]'s window: each node of [Window.semantics] is a virtual view, actions on it go to
 * [Window.performAccessibilityAction], and after each frame what changed is sent as events. It
 * listens to the window only while a service is on.
 */
internal class KpuiAccessibility(private val view: KpuiView) : AccessibilityNodeProvider() {
    private val manager = view.context.getSystemService(AccessibilityManager::class.java)
    private val location = IntArray(2)

    /** The node TalkBack's focus is on, or [NONE]. */
    private var accessibilityFocus = NONE

    /** The node under the finger while exploring by touch, or [NONE]. */
    private var hovered = NONE

    private var window: Window? = null

    private val stateListener = AccessibilityManager.AccessibilityStateChangeListener { listen() }

    fun attach(window: Window?) {
        this.window?.onSemanticsChanged = null
        this.window = window
        accessibilityFocus = NONE
        hovered = NONE
        listen()
    }

    fun onAttachedToWindow() = manager?.addAccessibilityStateChangeListener(stateListener)

    fun onDetachedFromWindow() {
        manager?.removeAccessibilityStateChangeListener(stateListener)
    }

    private val enabled: Boolean get() = manager?.isEnabled == true

    /** Follows the window's changes while a service is on, and not at all otherwise. */
    private fun listen() {
        val current = window ?: return
        current.onSemanticsChanged = if (enabled) ::sendChanges else null
        if (enabled) view.invalidate()
    }

    private fun sendChanges(update: SemanticsUpdate) {
        if (!enabled || !view.isAttachedToWindow) return
        if (update.structure || update.changed.size > MAX_SINGLE_EVENTS) {
            send(AndroidView.NO_ID, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE)
        }
        if (update.changed.size <= MAX_SINGLE_EVENTS) {
            for (id in update.changed) {
                send(id, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, AccessibilityEvent.CONTENT_CHANGE_TYPE_UNDEFINED)
            }
        }
        // A live region's text changed: TalkBack reads a node marked as one when it hears that
        // its text changed, also when the change was inside it.
        for (id in update.live) {
            send(id, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, AccessibilityEvent.CONTENT_CHANGE_TYPE_TEXT)
        }
    }

    /** Sends an event about the virtual view [id], or about the view itself for [AndroidView.NO_ID]. */
    private fun send(id: Int, type: Int, contentChange: Int = 0) {
        val parent = view.parent ?: return
        @Suppress("DEPRECATION")
        val event = AccessibilityEvent.obtain(type)
        event.packageName = view.context.packageName
        if (id == AndroidView.NO_ID) {
            event.setSource(view)
            event.className = view.javaClass.name
        } else {
            event.setSource(view, id)
            val node = window?.semantics()?.node(id)
            if (node != null) {
                event.className = classNameOf(node.role)
                if (node.label.isNotEmpty()) event.text.add(node.label)
            }
        }
        if (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) event.contentChangeTypes = contentChange
        parent.requestSendAccessibilityEvent(view, event)
    }

    // -----------------------------------------------------------------------------------------
    // The nodes
    // -----------------------------------------------------------------------------------------

    override fun createAccessibilityNodeInfo(virtualViewId: Int): AccessibilityNodeInfo? {
        val current = window ?: return null
        val tree = current.semantics()
        if (virtualViewId == HOST_VIEW_ID) {
            @Suppress("DEPRECATION")
            val info = AccessibilityNodeInfo.obtain(view)
            view.onInitializeAccessibilityNodeInfo(info)
            // The view takes focus for the keyboard, but for a screen reader it is only the
            // frame around the elements: as a focusable node, TalkBack would stop on it and
            // read everything inside as one.
            info.isFocusable = false
            info.isClickable = false
            info.isLongClickable = false
            if (Build.VERSION.SDK_INT >= 28) info.isScreenReaderFocusable = false
            info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_FOCUS)
            info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
            for (root in tree.roots) info.addChild(view, root)
            // Native views are children of the view, after the elements they are painted over.
            for (child in view.shownPlatformViews) info.addChild(child)
            return info
        }
        val node = tree.node(virtualViewId) ?: return null
        @Suppress("DEPRECATION")
        val info = AccessibilityNodeInfo.obtain(view, virtualViewId)
        info.packageName = view.context.packageName
        info.className = classNameOf(node.role)
        if (node.parent < 0) info.setParent(view) else info.setParent(view, node.parent)
        for (child in node.children) info.addChild(view, child)

        val density = view.resources.displayMetrics.density
        val bounds = node.visibleBounds
        val inParent = android.graphics.Rect(
            (bounds.x * density).toInt(), (bounds.y * density).toInt(),
            (bounds.right * density).toInt(), (bounds.bottom * density).toInt(),
        )
        @Suppress("DEPRECATION")
        info.setBoundsInParent(inParent)
        view.getLocationOnScreen(location)
        inParent.offset(location[0], location[1])
        info.setBoundsInScreen(inParent)
        info.isVisibleToUser = !bounds.isEmpty

        when (node.role) {
            Role.TextField -> {
                info.text = node.value ?: ""
                if (Build.VERSION.SDK_INT >= 26) info.hintText = node.label
                info.isEditable = node.editable
                node.text?.let { info.setTextSelection(it.selectionStart, it.selectionEnd) }
            }
            else -> {
                if (node.label.isNotEmpty()) info.text = node.label
                if (node.value != null) {
                    if (Build.VERSION.SDK_INT >= 30) info.stateDescription = node.value else info.contentDescription = "${node.label}, ${node.value}"
                }
            }
        }
        // A slider's number, which TalkBack reads as a percentage where it has no value text.
        node.range?.let {
            info.rangeInfo = AccessibilityNodeInfo.RangeInfo.obtain(
                AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_FLOAT, it.min, it.max, it.value,
            )
        }
        if (node.checked != null) {
            info.isCheckable = true
            info.isChecked = node.checked == true
        }
        if (node.role == Role.Heading && Build.VERSION.SDK_INT >= 28) info.isHeading = true
        node.liveRegion?.let {
            info.liveRegion = when (it) {
                LiveRegion.Polite -> AndroidView.ACCESSIBILITY_LIVE_REGION_POLITE
                LiveRegion.Assertive -> AndroidView.ACCESSIBILITY_LIVE_REGION_ASSERTIVE
            }
        }
        if (node.selected != null) info.isSelected = node.selected == true
        // A tree item that folds says so in words, as TalkBack has no state for it.
        if (node.expanded != null && Build.VERSION.SDK_INT >= 30 && node.value == null) {
            info.stateDescription = if (node.expanded == true) "expanded" else "collapsed"
        }
        info.isEnabled = node.enabled
        info.isFocusable = node.focusable
        info.isFocused = node.focused
        info.isAccessibilityFocused = accessibilityFocus == virtualViewId
        info.addAction(
            if (accessibilityFocus == virtualViewId) AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS
            else AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS,
        )
        val actions = node.actions
        if (AccessibilityAction.Default in actions) {
            info.isClickable = true
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
        }
        if (node.focusable) {
            info.addAction(
                if (node.focused) AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_FOCUS
                else AccessibilityNodeInfo.AccessibilityAction.ACTION_FOCUS,
            )
        }
        // A slider steps with the scroll actions, as Android's SeekBar does.
        val forward = AccessibilityAction.ScrollForward in actions || AccessibilityAction.Increment in actions
        val backward = AccessibilityAction.ScrollBackward in actions || AccessibilityAction.Decrement in actions
        if (forward || backward) info.isScrollable = true
        if (forward) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        if (backward) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
        if (AccessibilityAction.Dismiss in actions) {
            info.isDismissable = true
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_DISMISS)
        }
        if (node.editable) {
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_TEXT)
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_SELECTION)
        }
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN)
        return info
    }

    override fun performAction(virtualViewId: Int, action: Int, arguments: Bundle?): Boolean {
        if (virtualViewId == HOST_VIEW_ID) return view.performAccessibilityAction(action, arguments)
        val current = window ?: return false
        val node = current.semantics().node(virtualViewId) ?: return false
        val done = when (action) {
            AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> {
                if (accessibilityFocus == virtualViewId) return false
                val previous = accessibilityFocus
                accessibilityFocus = virtualViewId
                if (previous != NONE) send(previous, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
                send(virtualViewId, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
                view.invalidate()
                true
            }
            AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS -> {
                if (accessibilityFocus != virtualViewId) return false
                accessibilityFocus = NONE
                send(virtualViewId, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
                view.invalidate()
                true
            }
            AccessibilityNodeInfo.ACTION_CLICK -> current.performAccessibilityAction(virtualViewId, AccessibilityAction.Default)
            AccessibilityNodeInfo.ACTION_FOCUS -> current.focusAccessibilityNode(virtualViewId)
            AccessibilityNodeInfo.ACTION_CLEAR_FOCUS -> {
                current.blur()
                true
            }
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> stepOrScroll(current, node, forward = true)
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> stepOrScroll(current, node, forward = false)
            AccessibilityNodeInfo.ACTION_DISMISS -> current.performAccessibilityAction(virtualViewId, AccessibilityAction.Dismiss)
            android.R.id.accessibilityActionShowOnScreen -> current.showAccessibilityNode(virtualViewId)
            AccessibilityNodeInfo.ACTION_SET_TEXT -> {
                val text = arguments?.getCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE)
                current.setTextFromAccessibility(virtualViewId, text?.toString() ?: "")
            }
            AccessibilityNodeInfo.ACTION_SET_SELECTION -> {
                // Without arguments the caret goes to the end, as in Android's own text fields.
                val length = node.value?.length ?: 0
                val start = arguments?.getInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, length) ?: length
                val end = arguments?.getInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, start) ?: start
                current.setTextSelectionFromAccessibility(virtualViewId, start, end)
            }
            else -> false
        }
        if (done) {
            if (action == AccessibilityNodeInfo.ACTION_CLICK) send(virtualViewId, AccessibilityEvent.TYPE_VIEW_CLICKED)
            view.invalidate()
        }
        return done
    }

    private fun stepOrScroll(window: Window, node: SemanticsNode, forward: Boolean): Boolean {
        val step = if (forward) AccessibilityAction.Increment else AccessibilityAction.Decrement
        if (step in node.actions) return window.performAccessibilityAction(node.id, step)
        return window.performAccessibilityAction(node.id, if (forward) AccessibilityAction.ScrollForward else AccessibilityAction.ScrollBackward)
    }

    override fun findFocus(focus: Int): AccessibilityNodeInfo? = when (focus) {
        AccessibilityNodeInfo.FOCUS_ACCESSIBILITY ->
            if (accessibilityFocus != NONE) createAccessibilityNodeInfo(accessibilityFocus) else null
        else -> {
            val current = window
            val focused = current?.semantics()?.nodes?.firstOrNull { it.focused }
            if (focused != null) createAccessibilityNodeInfo(focused.id) else null
        }
    }

    // -----------------------------------------------------------------------------------------
    // Exploring by touch
    // -----------------------------------------------------------------------------------------

    /** Handles a hover event while touch exploration is on; returns whether it did. */
    fun dispatchHoverEvent(event: MotionEvent): Boolean {
        if (manager?.isEnabled != true || !manager.isTouchExplorationEnabled) return false
        val current = window ?: return false
        when (event.action) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                val density = view.resources.displayMetrics.density
                val id = nodeAt(current, event.x / density, event.y / density)
                moveHover(id)
                return id != NONE
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                moveHover(NONE)
                return true
            }
        }
        return false
    }

    private fun moveHover(id: Int) {
        if (id == hovered) return
        val previous = hovered
        hovered = id
        if (id != NONE) send(id, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)
        if (previous != NONE) send(previous, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
    }

    /** The smallest visible node under ([x], [y]), the one a finger means; [NONE] if there is none. */
    private fun nodeAt(window: Window, x: Float, y: Float): Int {
        var best = NONE
        var bestArea = Float.MAX_VALUE
        for (node in window.semantics().nodes) {
            val b = node.visibleBounds
            if (b.isEmpty || x < b.x || y < b.y || x >= b.right || y >= b.bottom) continue
            // A group says nothing itself; what is in it does.
            if (node.role == Role.None && node.label.isEmpty()) continue
            val area = b.width * b.height
            if (area <= bestArea) {
                best = node.id
                bestArea = area
            }
        }
        return best
    }

    private fun classNameOf(role: Role): String = when (role) {
        Role.Button, Role.MenuItem, Role.Tab, Role.TreeItem -> "android.widget.Button"
        Role.Checkbox -> "android.widget.CheckBox"
        Role.Switch -> "android.widget.Switch"
        Role.RadioButton -> "android.widget.RadioButton"
        Role.Slider -> "android.widget.SeekBar"
        Role.ProgressBar -> "android.widget.ProgressBar"
        Role.TextField -> "android.widget.EditText"
        Role.Image -> "android.widget.ImageView"
        Role.ScrollView -> "android.widget.ScrollView"
        Role.List, Role.Tree -> "android.widget.ListView"
        Role.TabList -> "android.widget.TabWidget"
        Role.Text, Role.Heading -> "android.widget.TextView"
        else -> "android.view.View"
    }

    private companion object {
        const val NONE = Int.MIN_VALUE

        /** Changed nodes sent one by one; more than that and the whole content is said to change. */
        const val MAX_SINGLE_EVENTS = 20
    }
}

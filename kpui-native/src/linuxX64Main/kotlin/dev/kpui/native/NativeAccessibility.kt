package dev.kpui.native

import dev.kpui.AccessibilityAction
import dev.kpui.Role
import dev.kpui.SemanticsNode
import dev.kpui.SemanticsTree
import dev.kpui.SemanticsUpdate
import dev.kpui.native.accesskit.*
import kotlinx.cinterop.*

/**
 * Tells screen readers about an [SdlWindow] through AccessKit's Unix adapter, which speaks
 * AT-SPI, so Orca reads kpui's windows (roadmap M8, part 2). The window's [dev.kpui.Window.semantics]
 * becomes AccessKit's tree, node for node (node ids are the semantics ids, the window is node 0);
 * after each frame what changed goes out, and what a screen reader asks for comes back to
 * [dev.kpui.Window.performAccessibilityAction] and its siblings.
 *
 * AccessKit calls from a thread of its own. The C side of `accesskit.def` queues what it hears
 * and wakes the event loop with an event of the loop's [EventLoop.accessibilityType], which
 * brings the loop to [handleRequests] on the UI thread. Nothing is built while no screen reader
 * listens: the window starts reporting changes when AccessKit says one came.
 */
internal class NativeAccessibility private constructor(
    private val host: SdlWindow,
    private val adapter: CPointer<KpuiAccessKit>,
) {
    /** Whether a screen reader listens, as AccessKit last said. */
    var active = false
        private set

    /** Does what AccessKit queued: start or stop listening, or an action of a screen reader. */
    fun handleRequests() = memScoped {
        val request = alloc<KpuiAkRequest>()
        while (kpui_ak_take(adapter, request.ptr) != 0) {
            val text = request.text
            try {
                when (request.kind.toUInt()) {
                    KPUI_AK_ACTIVATED -> activate()
                    KPUI_AK_DEACTIVATED -> deactivate()
                    KPUI_AK_ACTION -> perform(
                        request.action.toUInt(), request.target.toInt(), text?.toKString(),
                        if (request.has_number != 0) request.number else null,
                    )
                }
            } finally {
                if (text != null) kpui_ak_text_free(text)
            }
        }
    }

    private fun activate() {
        active = true
        host.window.onSemanticsChanged = ::send
        windowMoved()
        windowFocused(host.hasInputFocus)
        sendTree(changed = null)
    }

    private fun deactivate() {
        active = false
        host.window.onSemanticsChanged = null
    }

    private fun send(update: SemanticsUpdate) {
        if (!active) return
        // Nodes that came or went change their parents' lists of children: the whole tree goes,
        // and AccessKit works out what differs.
        sendTree(changed = if (update.structure) null else update.changed)
    }

    private fun sendTree(changed: List<Int>?) {
        val tree = host.window.semantics()
        if (kpui_ak_send(adapter, accessKitUpdate(tree, changed, host.title, host.logicalToWindow.toDouble())) == 0) {
            // No one took it: the screen reader went away before AccessKit could tell us.
            deactivate()
        }
    }

    private fun perform(action: UInt, id: Int, text: String?, number: Double?) {
        val window = host.window
        when (action) {
            KPUI_AK_ACTION_CLICK -> window.performAccessibilityAction(id, AccessibilityAction.Default)
            KPUI_AK_ACTION_FOCUS -> window.focusAccessibilityNode(id)
            KPUI_AK_ACTION_INCREMENT -> window.performAccessibilityAction(id, AccessibilityAction.Increment)
            KPUI_AK_ACTION_DECREMENT -> window.performAccessibilityAction(id, AccessibilityAction.Decrement)
            KPUI_AK_ACTION_SCROLL_DOWN, KPUI_AK_ACTION_SCROLL_RIGHT -> window.performAccessibilityAction(id, AccessibilityAction.ScrollForward)
            KPUI_AK_ACTION_SCROLL_UP, KPUI_AK_ACTION_SCROLL_LEFT -> window.performAccessibilityAction(id, AccessibilityAction.ScrollBackward)
            KPUI_AK_ACTION_COLLAPSE -> window.performAccessibilityAction(id, AccessibilityAction.Dismiss)
            KPUI_AK_ACTION_SCROLL_INTO_VIEW -> window.showAccessibilityNode(id)
            KPUI_AK_ACTION_SET_VALUE -> when {
                text != null -> window.setTextFromAccessibility(id, text)
                // A slider is set as AT-SPI's Value interface sets it; kpui's sliders know their
                // steps, so it moves one step towards the number.
                number != null -> {
                    val current = window.semantics().node(id)?.range?.value ?: return
                    when {
                        number > current -> window.performAccessibilityAction(id, AccessibilityAction.Increment)
                        number < current -> window.performAccessibilityAction(id, AccessibilityAction.Decrement)
                    }
                }
            }
        }
    }

    /** The window moved or changed its size: AT-SPI gives positions on the screen (on X11). */
    fun windowMoved() {
        if (!active) return
        val bounds = host.screenBounds()
        kpui_ak_set_window_bounds(
            adapter,
            bounds[0], bounds[1], bounds[2], bounds[3],
            bounds[4], bounds[5], bounds[6], bounds[7],
        )
    }

    fun windowFocused(focused: Boolean) {
        if (active) kpui_ak_set_window_focused(adapter, if (focused) 1 else 0)
    }

    /** Ends the adapter with the window. */
    fun close() {
        if (active) host.window.onSemanticsChanged = null
        active = false
        kpui_ak_free(adapter)
    }

    /** Queues a request as a screen reader would send it, for tests. */
    internal fun simulate(kind: UInt, action: UInt = 0u, target: Int = 0, text: String? = null, number: Double? = null) {
        kpui_ak_simulate(adapter, kind.toInt(), action.toInt(), target.toULong(), text, if (number != null) 1 else 0, number ?: 0.0)
    }

    companion object {
        /** An adapter for [host], or null where AccessKit's library is missing. */
        fun create(host: SdlWindow, eventType: UInt): NativeAccessibility? {
            val adapter = kpui_ak_new(eventType, host.id) ?: return null
            return NativeAccessibility(host, adapter)
        }
    }
}

/** The id of the window's node in AccessKit's tree; the semantics ids start at 1. */
internal const val ACCESSKIT_ROOT_ID = 0uL

/**
 * An AccessKit tree update for [tree]: the whole tree under a window node titled [title] when
 * [changed] is null, else only the nodes [changed]. Positions are logical pixels, which the
 * window node scales by [scale] to the window's coordinates. The caller hands the update to the
 * adapter, which takes it, or frees it.
 */
internal fun accessKitUpdate(tree: SemanticsTree, changed: List<Int>?, title: String, scale: Double): COpaquePointer {
    val focus = tree.nodes.firstOrNull { it.focused }?.id?.toULong() ?: ACCESSKIT_ROOT_ID
    val nodes = changed?.mapNotNull { tree.node(it) } ?: tree.nodes
    val update = kpui_ak_update_new(
        (nodes.size + 1).convert(), focus, if (changed == null) ACCESSKIT_ROOT_ID.toLong() else -1L,
    ) ?: error("AccessKit could not make an update")
    if (changed == null) {
        val root = kpui_ak_node_new(KPUI_AK_ROLE_WINDOW.toInt())
        kpui_ak_node_set_label(root, title)
        kpui_ak_node_set_scale(root, scale)
        for (id in tree.roots) kpui_ak_node_push_child(root, id.toULong())
        kpui_ak_update_push(update, ACCESSKIT_ROOT_ID, root)
    }
    for (node in nodes) kpui_ak_update_push(update, node.id.toULong(), accessKitNode(node))
    return update
}

private fun accessKitNode(node: SemanticsNode): COpaquePointer {
    val made = kpui_ak_node_new(accessKitRole(node.role).toInt()) ?: error("AccessKit could not make a node")
    val bounds = node.bounds
    kpui_ak_node_set_bounds(
        made, bounds.x.toDouble(), bounds.y.toDouble(),
        (bounds.x + bounds.width).toDouble(), (bounds.y + bounds.height).toDouble(),
    )
    if (node.label.isNotEmpty()) {
        // A run of text is a label whose text is its value, as AccessKit wants static text; AT-SPI
        // then reads it as the label's name.
        if (node.role == Role.Text) kpui_ak_node_set_value(made, node.label) else kpui_ak_node_set_label(made, node.label)
    }
    node.value?.let { kpui_ak_node_set_value(made, it) }
    node.range?.let { kpui_ak_node_set_range(made, it.value.toDouble(), it.min.toDouble(), it.max.toDouble()) }
    node.checked?.let { kpui_ak_node_set_toggled(made, (if (it) KPUI_AK_TOGGLED_TRUE else KPUI_AK_TOGGLED_FALSE).toInt()) }
    if (!node.enabled) kpui_ak_node_set_disabled(made)
    if (node.role == Role.TextField && !node.editable) kpui_ak_node_set_read_only(made)
    if (node.role == Role.ScrollView) kpui_ak_node_set_clips_children(made)
    for (action in node.actions) {
        val mapped = when (action) {
            AccessibilityAction.Default -> KPUI_AK_ACTION_CLICK
            AccessibilityAction.Increment -> KPUI_AK_ACTION_INCREMENT
            AccessibilityAction.Decrement -> KPUI_AK_ACTION_DECREMENT
            AccessibilityAction.ScrollForward -> KPUI_AK_ACTION_SCROLL_DOWN
            AccessibilityAction.ScrollBackward -> KPUI_AK_ACTION_SCROLL_UP
            AccessibilityAction.Dismiss -> KPUI_AK_ACTION_COLLAPSE
        }
        kpui_ak_node_add_action(made, mapped.toInt())
    }
    if (node.focusable) kpui_ak_node_add_action(made, KPUI_AK_ACTION_FOCUS.toInt())
    val steps = node.range != null && AccessibilityAction.Increment in node.actions
    if (node.editable || steps) kpui_ak_node_add_action(made, KPUI_AK_ACTION_SET_VALUE.toInt())
    kpui_ak_node_add_action(made, KPUI_AK_ACTION_SCROLL_INTO_VIEW.toInt())
    for (child in node.children) kpui_ak_node_push_child(made, child.toULong())
    return made
}

private fun accessKitRole(role: Role): UInt = when (role) {
    Role.None -> KPUI_AK_ROLE_GENERIC_CONTAINER
    Role.Button -> KPUI_AK_ROLE_BUTTON
    Role.Checkbox -> KPUI_AK_ROLE_CHECK_BOX
    Role.Switch -> KPUI_AK_ROLE_SWITCH
    Role.RadioButton -> KPUI_AK_ROLE_RADIO_BUTTON
    Role.Slider -> KPUI_AK_ROLE_SLIDER
    Role.ProgressBar -> KPUI_AK_ROLE_PROGRESS_INDICATOR
    Role.TextField -> KPUI_AK_ROLE_TEXT_INPUT
    Role.Heading -> KPUI_AK_ROLE_HEADING
    Role.Image -> KPUI_AK_ROLE_IMAGE
    Role.Tab -> KPUI_AK_ROLE_TAB
    Role.MenuItem -> KPUI_AK_ROLE_MENU_ITEM
    Role.Menu -> KPUI_AK_ROLE_MENU
    Role.Dialog -> KPUI_AK_ROLE_DIALOG
    Role.List -> KPUI_AK_ROLE_LIST
    Role.ScrollView -> KPUI_AK_ROLE_SCROLL_VIEW
    Role.Text -> KPUI_AK_ROLE_LABEL
}

/** The update as AccessKit prints it, for tests. */
internal fun accessKitDebug(update: COpaquePointer): String {
    val text = kpui_ak_update_debug(update) ?: return ""
    try {
        return text.toKString()
    } finally {
        kpui_ak_string_free(text)
    }
}

/** Whether AccessKit's library could be loaded. */
internal val accessKitAvailable: Boolean get() = kpui_ak_available() != 0

package dev.kpui.native

import dev.kpui.AccessibilityAction
import dev.kpui.LiveRegion
import dev.kpui.Role
import dev.kpui.SemanticsNode
import dev.kpui.SemanticsText
import dev.kpui.SemanticsTree
import dev.kpui.SemanticsUpdate
import dev.kpui.native.accesskit.*
import kotlinx.cinterop.*

/**
 * Tells screen readers about an [SdlWindow] through AccessKit: its Unix adapter speaks AT-SPI,
 * so Orca reads kpui's windows (roadmap M8, part 2), and its Windows adapter UI Automation, so
 * NVDA and Narrator do. The window's [dev.kpui.Window.semantics]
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
) : WindowAccessibility {
    /** Whether a screen reader listens, as AccessKit last said. */
    var active = false
        private set

    /** Does what AccessKit queued: start or stop listening, or an action of a screen reader. */
    override fun handleRequests(): Unit = memScoped {
        val request = alloc<KpuiAkRequest>()
        while (kpui_ak_take(adapter, request.ptr) != 0) {
            val text = request.text
            try {
                when (request.kind.toUInt()) {
                    KPUI_AK_ACTIVATED -> activate()
                    KPUI_AK_DEACTIVATED -> deactivate()
                    KPUI_AK_ACTION -> if (request.has_selection != 0) {
                        select(request.target, request.anchor_node, request.anchor_index.toInt(), request.focus_node, request.focus_index.toInt())
                    } else {
                        perform(
                            request.action.toUInt(), request.target.toInt(), text?.toKString(),
                            if (request.has_number != 0) request.number else null,
                        )
                    }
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
        // A live region goes along when only a text inside it changed, so that AccessKit sees
        // the live node updated and has it announced.
        sendTree(changed = if (update.structure) null else if (update.live.isEmpty()) update.changed else (update.changed + update.live).distinct())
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

    /**
     * Moves the caret or selects in a text field, as Orca does through AT-SPI's Text interface:
     * the positions name the field's runs and characters in them, which become offsets again.
     * The target may be the field or one of its runs; its low half is the field's id either way.
     */
    private fun select(target: ULong, anchorNode: ULong, anchorIndex: Int, focusNode: ULong, focusIndex: Int) {
        val field = (target and 0xFFFF_FFFFuL).toInt()
        val node = host.window.semantics().node(field) ?: return
        val text = node.value ?: return
        // The runs as they were sent: cut at the same lines.
        val runs = AccessKitTextRuns(text, node.text?.let { t -> IntArray(t.lineCount) { t.lineStart(it) } } ?: intArrayOf(0))
        fun offset(node: ULong, index: Int): Int {
            val run = accessKitRunOf(node)
            return if (run < 0) 0 else runs.offset(run, index)
        }
        host.window.setTextSelectionFromAccessibility(field, offset(anchorNode, anchorIndex), offset(focusNode, focusIndex))
    }

    /** The window moved or changed its size: AT-SPI gives positions on the screen (on X11; Windows asks the HWND). */
    override fun windowMoved() {
        if (!active) return
        val bounds = host.screenBounds()
        kpui_ak_set_window_bounds(
            adapter,
            bounds[0], bounds[1], bounds[2], bounds[3],
            bounds[4], bounds[5], bounds[6], bounds[7],
        )
    }

    override fun windowFocused(focused: Boolean) {
        if (active) kpui_ak_set_window_focused(adapter, if (focused) 1 else 0)
    }

    /** Ends the adapter with the window. */
    override fun close() {
        if (active) host.window.onSemanticsChanged = null
        active = false
        kpui_ak_free(adapter)
    }

    /** Queues a selection as a screen reader would send it, for tests. */
    internal fun simulateSelection(target: Int, anchorNode: ULong, anchorIndex: Int, focusNode: ULong, focusIndex: Int) {
        kpui_ak_simulate_selection(adapter, target.toULong(), anchorNode, anchorIndex.toULong(), focusNode, focusIndex.toULong())
    }

    /** Queues a request as a screen reader would send it, for tests. */
    internal fun simulate(kind: UInt, action: UInt = 0u, target: Int = 0, text: String? = null, number: Double? = null) {
        kpui_ak_simulate(adapter, kind.toInt(), action.toInt(), target.toULong(), text, if (number != null) 1 else 0, number ?: 0.0)
    }

    companion object {
        /**
         * An adapter for [host], or null where AccessKit's library is missing. On Windows
         * [nativeWindow] is the window's HWND, which must not have been shown yet.
         */
        fun create(host: SdlWindow, eventType: UInt, nativeWindow: COpaquePointer? = null): NativeAccessibility? {
            val adapter = kpui_ak_new(eventType, host.id, nativeWindow) ?: return null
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
    for (node in nodes) pushNode(update, node)
    return update
}

/** Adds [node] to [update], and a text field's runs after it. */
private fun pushNode(update: COpaquePointer, node: SemanticsNode) {
    val made = accessKitNode(node)
    val text = node.text
    val value = node.value
    if (text == null || value == null || node.role != Role.TextField) {
        kpui_ak_update_push(update, node.id.toULong(), made)
        return
    }
    val runs = AccessKitTextRuns(value, IntArray(text.lineCount) { text.lineStart(it) })
    for (run in 0 until runs.runCount) kpui_ak_node_push_child(made, accessKitRunId(node.id, run))
    val anchor = runs.position(text.selectionAnchor)
    val focus = runs.position(text.selectionFocus)
    kpui_ak_node_set_text_selection(
        made,
        accessKitRunId(node.id, (anchor shr 32).toInt()), (anchor and 0xFFFF_FFFFL).convert(),
        accessKitRunId(node.id, (focus shr 32).toInt()), (focus and 0xFFFF_FFFFL).convert(),
    )
    kpui_ak_node_add_action(made, KPUI_AK_ACTION_SET_TEXT_SELECTION.toInt())
    kpui_ak_update_push(update, node.id.toULong(), made)
    for (run in 0 until runs.runCount) kpui_ak_update_push(update, accessKitRunId(node.id, run), textRunNode(runs, run, text))
}

/**
 * The [run]th run of a text field as AccessKit's `TextRun`: its text, and where its characters
 * are, from the caret positions the field gave; as wide as its characters, on its line.
 */
private fun textRunNode(runs: AccessKitTextRuns, run: Int, text: SemanticsText): COpaquePointer = memScoped {
    val made = kpui_ak_node_new(KPUI_AK_ROLE_TEXT_RUN.toInt()) ?: error("AccessKit could not make a node")
    val first = runs.runFirsts[run]
    val count = runs.runFirsts[run + 1] - first
    val lengths = allocArray<UByteVar>(maxOf(count, 1))
    val positions = allocArray<FloatVar>(maxOf(count, 1))
    val widths = allocArray<FloatVar>(maxOf(count, 1))
    val words = allocArray<UByteVar>(maxOf(count, 1))
    var wordCount = 0
    // Edges of a character can be in either order in right-to-left text: its box is between them.
    var left = text.caretX(runs.starts[first])
    var right = left
    for (i in 0 until count) {
        val a = text.caretX(runs.starts[first + i])
        val b = text.caretX(runs.starts[first + i + 1])
        left = minOf(left, a, b)
        right = maxOf(right, a, b)
    }
    for (i in 0 until count) {
        val a = text.caretX(runs.starts[first + i])
        val b = text.caretX(runs.starts[first + i + 1])
        lengths[i] = runs.utf8Length(first + i).toUByte()
        positions[i] = minOf(a, b) - left
        widths[i] = kotlin.math.abs(b - a)
        if (runs.isWordStart(first + i)) words[wordCount++] = i.toUByte()
    }
    val line = text.lineBounds(runs.runLines[run])
    kpui_ak_node_set_bounds(made, left.toDouble(), line.y.toDouble(), right.toDouble(), (line.y + line.height).toDouble())
    kpui_ak_node_set_value(made, runs.runText(run))
    kpui_ak_node_set_text_run(made, count.convert(), lengths, positions, widths, wordCount.convert(), words)
    made
}

private fun accessKitNode(node: SemanticsNode): COpaquePointer {
    // A text of several lines is a multi-line input, so that a screen reader reads it by lines.
    val role = if (node.role == Role.TextField && (node.text?.lineCount ?: 1) > 1) KPUI_AK_ROLE_MULTILINE_TEXT_INPUT else accessKitRole(node.role)
    val made = kpui_ak_node_new(role.toInt()) ?: error("AccessKit could not make a node")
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
    node.selected?.let { kpui_ak_node_set_selected(made, if (it) 1 else 0) }
    node.expanded?.let { kpui_ak_node_set_expanded(made, if (it) 1 else 0) }
    if (node.level > 0) kpui_ak_node_set_level(made, node.level)
    node.liveRegion?.let { kpui_ak_node_set_live(made, if (it == LiveRegion.Assertive) 2 else 1) }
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
    Role.Tree -> KPUI_AK_ROLE_TREE
    Role.TreeItem -> KPUI_AK_ROLE_TREE_ITEM
    Role.TabList -> KPUI_AK_ROLE_TAB_LIST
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

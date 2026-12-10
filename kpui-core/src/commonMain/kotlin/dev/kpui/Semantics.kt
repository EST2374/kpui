package dev.kpui

// ---------------------------------------------------------------------------------------------
// Semantics: what a screen reader is told about the window (roadmap M8)
// ---------------------------------------------------------------------------------------------
//
// Elements say what they are with `role`, `label`, `valueText`, `checked` and
// `onAccessibilityAction`; interactive elements get a role from what they do without that. The
// window turns the last painted frame into a [SemanticsTree] when a host asks (`Window.semantics`)
// and, while a host listens (`Window.onSemanticsChanged`), tells it after each frame what changed.
// Nothing of this runs while no host asks: a window without a screen reader pays nothing.

/** What an element is to a screen reader. */
enum class Role {
    /** No role of its own: a group, whose texts and elements are read one by one. */
    None,
    Button,
    Checkbox,
    Switch,
    RadioButton,
    Slider,
    ProgressBar,
    TextField,
    Heading,
    Image,
    Tab,
    MenuItem,
    Menu,
    Dialog,
    List,
    ScrollView,
    /** A run of text, as a loose `text(...)` becomes. */
    Text,
    ;

    /** Whether an element in this role is read as one thing, its texts making its label. */
    internal val merges: Boolean
        get() = when (this) {
            None, Menu, Dialog, List, ScrollView -> false
            else -> true
        }
}

/** What an assistive technology can ask of an element (see [Div.onAccessibilityAction]). */
enum class AccessibilityAction {
    /** What a click or Enter does: press a button, toggle a checkbox. */
    Default,
    /** One step up, as on a slider. */
    Increment,
    /** One step down. */
    Decrement,
    /** Scroll a container on by about a page. */
    ScrollForward,
    /** Scroll back by about a page. */
    ScrollBackward,
    /** Close what the element belongs to, as a popover. */
    Dismiss,
}

/** Where a slider or progress bar stands, as a number between [min] and [max] (see [Div.rangeValue]). */
data class RangeValue(val value: Float, val min: Float, val max: Float)

/** What a [Div] says about itself; an object of its own because few elements have it. */
internal class SemanticsProps {
    var role: Role? = null
    var label: String? = null
    var valueText: String? = null
    var range: RangeValue? = null
    var checked: Boolean? = null
    var actions: ArrayList<Pair<AccessibilityAction, () -> Unit>>? = null

    fun handler(action: AccessibilityAction): (() -> Unit)? = actions?.lastOrNull { it.first == action }?.second
}

/**
 * One element as a screen reader sees it, in window coordinates. [id] stays the same for the
 * same element from frame to frame, so a host can use it as a virtual view id.
 */
class SemanticsNode internal constructor(
    val id: Int,
    /** The [id] of the node this one is in, or -1 for one at the top. */
    val parent: Int,
    val role: Role,
    /** What is read for it: its own label, or the texts inside it for a role that is read as one. */
    val label: String,
    /** A value read after the label, as a slider's "40 %" or a text field's text. */
    val value: String?,
    /** For a checkbox, switch or radio button: whether it is on. */
    val checked: Boolean?,
    /** For a slider or progress bar: where it stands, as a number. */
    val range: RangeValue?,
    val enabled: Boolean,
    val focusable: Boolean,
    val focused: Boolean,
    /** The element's box. */
    val bounds: Rect,
    /** The part of [bounds] that is visible; empty when it is scrolled or clipped away. */
    val visibleBounds: Rect,
    /** The actions [Window.performAccessibilityAction] accepts for it. */
    val actions: Set<AccessibilityAction>,
    /** Whether [Window.setTextFromAccessibility] can change its text. */
    val editable: Boolean,
    /** For a text field: its selection and where its characters are; the text is [value]. */
    val text: SemanticsText? = null,
) {
    /** The nodes inside this one, in reading order. */
    val children: List<Int> get() = childIds

    internal val childIds = ArrayList<Int>(0)

    /** Whether anything but the position differs from [other]: what a host announces again. */
    internal fun sameContentAs(other: SemanticsNode): Boolean =
        role == other.role && label == other.label && value == other.value && checked == other.checked && range == other.range &&
            enabled == other.enabled && focused == other.focused && actions == other.actions &&
            editable == other.editable && focusable == other.focusable && text == other.text

    override fun toString(): String = buildString {
        append(role.name)
        if (label.isNotEmpty()) append(" \"").append(label).append('"')
        if (value != null) append(" value=\"").append(value).append('"')
        if (checked != null) append(if (checked) " checked" else " unchecked")
        if (!enabled) append(" disabled")
        if (focused) append(" focused")
    }
}

/**
 * Where a text field's caret and selection are and where each of its characters lies, so that a
 * screen reader can read by character and word, follow the caret and say what is selected (AT-SPI's
 * Text interface, Android's text traversal). Offsets count UTF-16 units of the field's text, as
 * [TextInput] does.
 */
class SemanticsText internal constructor(
    /** Where the selection began; the same as [selectionFocus] when there is only a caret. */
    val selectionAnchor: Int,
    /** Where the caret is: the end of the selection that moves. */
    val selectionFocus: Int,
    private val edges: FloatArray,
    /** The line the text is on, in window coordinates; as wide as the whole text, scrolled with it. */
    val line: Rect,
) {
    /** The start of the selection. */
    val selectionStart: Int get() = minOf(selectionAnchor, selectionFocus)

    /** The end of the selection. */
    val selectionEnd: Int get() = maxOf(selectionAnchor, selectionFocus)

    /** The x of a caret before the character at [offset] (0 up to the text's length), in window coordinates. */
    fun caretX(offset: Int): Float = edges[offset.coerceIn(0, edges.size - 1)]

    override fun equals(other: Any?): Boolean =
        other is SemanticsText && selectionAnchor == other.selectionAnchor && selectionFocus == other.selectionFocus &&
            line == other.line && edges.contentEquals(other.edges)

    override fun hashCode(): Int = (selectionAnchor * 31 + selectionFocus) * 31 + edges.contentHashCode()

    override fun toString(): String = "SemanticsText($selectionAnchor..$selectionFocus)"
}

/** The semantics of a window's last painted frame, see [Window.semantics]. */
class SemanticsTree internal constructor(private val byId: Map<Int, SemanticsNode>, val roots: List<Int>) {
    /** Every node, in reading order. */
    val nodes: Collection<SemanticsNode> get() = byId.values

    fun node(id: Int): SemanticsNode? = byId[id]

    /** The first node, in reading order, whose label is [label]. */
    fun find(label: String): SemanticsNode? = byId.values.firstOrNull { it.label == label }

    /**
     * The tree as indented lines, one node each (`Button "Save"`, `Checkbox "Agree" checked`),
     * for tests that compare it as a whole.
     */
    fun dump(): String = buildString {
        fun write(id: Int, depth: Int) {
            val node = byId[id] ?: return
            repeat(depth) { append("  ") }
            append(node).append('\n')
            for (child in node.childIds) write(child, depth + 1)
        }
        for (root in roots) write(root, 0)
    }

    override fun toString(): String = dump()
}

/**
 * What changed for a screen reader between two frames: nodes whose content changed or that
 * are new ([changed]), and whether nodes came, went or moved between parents ([structure]).
 */
class SemanticsUpdate internal constructor(val changed: List<Int>, val structure: Boolean)

/** The key of a loose text among the children of the element it is in. */
private data class TextKey(val index: Int)

/**
 * Builds a [SemanticsTree] from what a window painted last. Nodes are the elements that have
 * semantics or take input and were painted (they have a hitbox, whose bounds are exact also for
 * views that were reused); their texts are found by walking the elements, which a reused view
 * keeps. Positions of loose texts come from layout, from the nearest node down: there is no
 * scroll container between the two, since every scroll container is a node.
 */
internal class SemanticsBuilder(private val window: Window) {
    private val nodes = LinkedHashMap<Int, SemanticsNode>()
    private val roots = ArrayList<Int>()
    private val label = StringBuilder()

    fun build(root: Element, popovers: List<Div>): SemanticsTree {
        walk(root, 0f, 0f, parent = null, merging = false, visible = window.windowBounds)
        for (box in popovers) visitNode(box, parent = null)
        return SemanticsTree(nodes, roots)
    }

    /** Adds [node] under [parent] (the top when `null`). */
    private fun attach(node: SemanticsNode, parent: SemanticsNode?) {
        nodes[node.id] = node
        if (parent == null) roots.add(node.id) else parent.childIds.add(node.id)
    }

    /**
     * Walks [element], whose parent's content starts at ([x], [y]): texts go into [label] when
     * [merging], else become nodes under [parent]; elements that are nodes of their own become
     * children of [parent].
     */
    private fun walk(element: Element, x: Float, y: Float, parent: SemanticsNode?, merging: Boolean, visible: Rect) {
        when (element) {
            is Popover -> return
            is ViewElement -> {
                val content = element.shownContent ?: return
                walk(content, x, y, parent, merging, visible)
            }
            is Text -> {
                if (!element.isLaidOut || element.style.display == Display.None) return
                val content = element.content
                if (content.isBlank()) return
                if (merging) {
                    if (label.isNotEmpty()) label.append(' ')
                    label.append(content.trim())
                    return
                }
                val node = element.node
                // Snapped as painting snaps it, so that it lines up with the nodes' hitboxes.
                val bounds = window.snap(x + node.x, y + node.y, node.width, node.height)
                val owner = element.parent?.idOrNull ?: return
                val id = window.semanticsId(ElementId(owner, TextKey(element.indexInParent)))
                attach(
                    SemanticsNode(
                        id, parent?.id ?: -1, element.semanticRole ?: Role.Text, content.trim(), null, null, null,
                        enabled = true, focusable = false, focused = false,
                        bounds = bounds, visibleBounds = bounds.intersect(visible),
                        actions = emptySet(), editable = false,
                    ),
                    parent,
                )
            }
            is Div -> {
                if (!element.isLaidOut || element.node.style.display == Display.None) return
                if (element.isSemanticNode) {
                    if (merging) {
                        // Text that only shows is part of a label, as a text is, in a button or a list row.
                        val shown = (element as? TextInput)?.takeIf { it.isReadOnly }?.currentText
                        if (!shown.isNullOrBlank()) {
                            if (label.isNotEmpty()) label.append(' ')
                            label.append(shown.trim())
                        }
                        return
                    }
                    visitNode(element, parent)
                    return
                }
                val node = element.node
                val left = x + node.x
                val top = y + node.y
                val explicit = element.semantics?.label
                if (merging && explicit != null) {
                    if (label.isNotEmpty()) label.append(' ')
                    label.append(explicit)
                    return
                }
                val children = element.children
                for (i in children.indices) walk(children[i], left, top, parent, merging, visible)
            }
        }
    }

    /** Makes a node of [element], which has semantics or takes input, if it was painted. */
    private fun visitNode(element: Div, parent: SemanticsNode?) {
        val elementId = element.idOrNull ?: return
        val box = window.hitboxBounds(elementId) ?: return
        val visible = window.visibleHitboxBounds(elementId) ?: Rect.Zero
        val props = element.semantics
        val role = props?.role ?: element.impliedRole
        val actions = HashSet<AccessibilityAction>()
        if (element.clickHandler != null || props?.handler(AccessibilityAction.Default) != null) actions.add(AccessibilityAction.Default)
        val scroll = if (element.scrollsY || element.scrollsX) window.scrollStateOf(elementId) else null
        if (scroll != null) {
            if (scroll.scrollY > 0f || scroll.scrollX > 0f) actions.add(AccessibilityAction.ScrollBackward)
            if (scroll.scrollY < scroll.maxScrollY || scroll.scrollX < scroll.maxScrollX) actions.add(AccessibilityAction.ScrollForward)
        }
        props?.actions?.forEach { actions.add(it.first) }
        if (element.endsPointerChain) actions.add(AccessibilityAction.Dismiss)

        val merges = role.merges
        label.setLength(0)
        val childX = box.x - (scroll?.scrollX ?: 0f)
        val childY = box.y - (scroll?.scrollY ?: 0f)
        if (merges) {
            for (child in element.children) walk(child, childX, childY, null, merging = true, visible = visible)
        }
        val text = props?.label ?: (if (merges) label.toString() else "")
        val input = element as? TextInput
        val node = SemanticsNode(
            id = window.semanticsId(elementId),
            parent = parent?.id ?: -1,
            role = role,
            // Text that only shows is read as its text, not as a field's value.
            label = text.ifEmpty { if (input?.isReadOnly == true) input.currentText else input?.placeholderText ?: "" },
            value = props?.valueText ?: input?.currentText?.takeIf { !input.isReadOnly },
            checked = props?.checked,
            range = props?.range,
            enabled = element.enabled,
            focusable = element.focusable,
            focused = window.isFocused(elementId),
            bounds = box,
            visibleBounds = visible,
            actions = actions,
            editable = input != null && !input.isReadOnly,
            text = input?.accessibilityText(box),
        )
        attach(node, parent)
        if (!merges) {
            for (child in element.children) walk(child, childX, childY, node, merging = false, visible = visible)
        }
    }
}

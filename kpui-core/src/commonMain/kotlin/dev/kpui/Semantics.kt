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
    /**
     * A run of text, as a loose `text(...)` becomes. An element that is given this role is read
     * as text and nothing else: what takes clicks inside it, such as each character of a formula,
     * is not read on its own.
     */
    Text,
    /** A tree of [TreeItem]s, as a project's files. */
    Tree,
    /** A row of a [Tree]; [Div.expanded] says whether its children show, [Div.level] how deep it is. */
    TreeItem,
    /** The row of [Tab]s of a tab bar. */
    TabList,
    ;

    /** Whether an element in this role is read as one thing, its texts making its label. */
    internal val merges: Boolean
        get() = when (this) {
            None, Menu, Dialog, List, ScrollView, Tree, TabList -> false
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

/**
 * How a screen reader tells of a change inside an element marked with [Div.liveRegion], which
 * the user is not looking at: a card that moves on by itself, a status that a background task
 * updates, a count of results.
 */
enum class LiveRegion {
    /** Said once the reader has finished what it is saying: most changes. */
    Polite,

    /** Said at once, cutting off what the reader was saying: only what cannot wait, as an error. */
    Assertive,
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
    var selected: Boolean? = null
    var expanded: Boolean? = null
    var level: Int = 0
    var live: LiveRegion? = null
    var text: (AccessibilityTextScope.() -> AccessibilityText?)? = null
    var selectText: ((anchor: Int, focus: Int) -> Unit)? = null
    var setText: ((String) -> Unit)? = null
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
    focused: Boolean,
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
    /** For a tab, a tree item or a list row: whether it is the chosen one; `null` where that means nothing. */
    val selected: Boolean? = null,
    /** For a tree item that has children: whether they show; `null` for one without. */
    val expanded: Boolean? = null,
    /** For a tree item: how deep it is, 1 for the top; 0 where that means nothing. */
    val level: Int = 0,
    /** Whether a change of what is inside is told to the user ([Div.liveRegion]); `null` when not. */
    val liveRegion: LiveRegion? = null,
) {
    /**
     * Whether the node has the keyboard focus. In a focused list, tree or tab list whose rows are
     * not focusable themselves, the selected row has it in the container's place, as ARIA's
     * active descendant: that is where a screen reader's attention goes.
     */
    var focused: Boolean = focused
        internal set

    /** The nodes inside this one, in reading order. */
    val children: List<Int> get() = childIds

    internal val childIds = ArrayList<Int>(0)

    /** Whether anything but the position differs from [other]: what a host announces again. */
    internal fun sameContentAs(other: SemanticsNode): Boolean =
        role == other.role && label == other.label && value == other.value && checked == other.checked && range == other.range &&
            enabled == other.enabled && focused == other.focused && actions == other.actions &&
            editable == other.editable && focusable == other.focusable && text == other.text &&
            selected == other.selected && expanded == other.expanded && level == other.level &&
            liveRegion == other.liveRegion

    override fun toString(): String = buildString {
        append(role.name)
        if (label.isNotEmpty()) append(" \"").append(label).append('"')
        if (value != null) append(" value=\"").append(value).append('"')
        if (checked != null) append(if (checked) " checked" else " unchecked")
        if (selected == true) append(" selected")
        if (expanded != null) append(if (expanded) " expanded" else " collapsed")
        if (level > 0) append(" level=").append(level)
        if (liveRegion != null) append(" live=").append(liveRegion.name.lowercase())
        if (!enabled) append(" disabled")
        if (focused) append(" focused")
    }
}

/**
 * Where a text field's caret and selection are and where each of its characters lies, so that a
 * screen reader can read by character, word and line, follow the caret and say what is selected
 * (AT-SPI's Text interface, Android's text traversal). Offsets count UTF-16 units of the field's
 * text, as [TextInput] does. A text of several lines (a code view's, see [Div.accessibilityText])
 * says where each line starts and lies.
 */
class SemanticsText internal constructor(
    /** Where the selection began; the same as [selectionFocus] when there is only a caret. */
    val selectionAnchor: Int,
    /** Where the caret is: the end of the selection that moves. */
    val selectionFocus: Int,
    private val edges: FloatArray,
    /** The box around all lines, in window coordinates; as wide as the widest, scrolled with the text. */
    val line: Rect,
    private val lineStarts: IntArray = SINGLE_LINE,
    // The top and height of each line, two floats per line; empty for one line, which is [line].
    private val lineBoxes: FloatArray = NO_BOXES,
) {
    /** The start of the selection. */
    val selectionStart: Int get() = minOf(selectionAnchor, selectionFocus)

    /** The end of the selection. */
    val selectionEnd: Int get() = maxOf(selectionAnchor, selectionFocus)

    /** How many lines the text has; at least one. */
    val lineCount: Int get() = lineStarts.size

    /** The offset where the line [index] starts; the first starts at 0. */
    fun lineStart(index: Int): Int = lineStarts[index]

    /** The offset where the line [index] ends: where the next one starts (after its line break), or the text's end. */
    fun lineEnd(index: Int): Int = if (index + 1 < lineStarts.size) lineStarts[index + 1] else edges.size - 1

    /** The line the character at [offset] is on. */
    fun lineOf(offset: Int): Int {
        var low = 0
        var high = lineStarts.size - 1
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (lineStarts[mid] <= offset) low = mid else high = mid - 1
        }
        return low
    }

    /** The box of the line [index], in window coordinates, as wide as [line]. */
    fun lineBounds(index: Int): Rect =
        if (lineBoxes.isEmpty()) line else Rect(line.x, lineBoxes[index * 2], line.width, lineBoxes[index * 2 + 1])

    /** The x of a caret before the character at [offset] (0 up to the text's length), in window coordinates. */
    fun caretX(offset: Int): Float = edges[offset.coerceIn(0, edges.size - 1)]

    override fun equals(other: Any?): Boolean =
        other is SemanticsText && selectionAnchor == other.selectionAnchor && selectionFocus == other.selectionFocus &&
            line == other.line && edges.contentEquals(other.edges) && lineStarts.contentEquals(other.lineStarts) &&
            lineBoxes.contentEquals(other.lineBoxes)

    override fun hashCode(): Int = (selectionAnchor * 31 + selectionFocus) * 31 + edges.contentHashCode()

    override fun toString(): String = "SemanticsText($selectionAnchor..$selectionFocus, $lineCount lines)"

    private companion object {
        val SINGLE_LINE = intArrayOf(0)
        val NO_BOXES = FloatArray(0)
    }
}

/**
 * What [Div.accessibilityText]'s provider runs in: the [window] that asks, whose text system lays
 * out lines as they were painted, and the element's size now.
 */
class AccessibilityTextScope internal constructor(val window: Window, val width: Float, val height: Float)

/**
 * The text an element draws itself shows, for a screen reader: a code view's lines, say, which
 * are no [TextInput]. Given by [Div.accessibilityText] when a screen reader asks; positions are
 * relative to the element's box, so a reused view that moved stays right. An element whose text
 * is too long to hand over whole (a file of 100 000 lines) gives the part around the caret, as
 * the lines in view, and its offsets count from that part's start.
 */
class AccessibilityText(
    /** The text, lines separated by `\n`. */
    val text: String,
    /** Where the selection began, an offset into [text]. */
    val selectionAnchor: Int,
    /** Where the caret is. */
    val selectionFocus: Int,
    /** For each offset from 0 to the text's length, the x of a caret before it, relative to the element's box. */
    val caretXs: FloatArray,
    /** The offset where each line starts, in order; the first is 0. */
    val lineStarts: IntArray,
    /** Each line's top and height, relative to the element's box: two numbers per line. */
    val lineBoxes: FloatArray,
) {
    init {
        require(caretXs.size == text.length + 1) { "caretXs needs one x for each offset from 0 to ${text.length}" }
        require(lineStarts.isNotEmpty() && lineStarts[0] == 0) { "lineStarts begins with 0" }
        require(lineBoxes.size == lineStarts.size * 2) { "lineBoxes needs a top and a height for each line" }
    }

    /** As [SemanticsText] in window coordinates, for an element whose box is [box]. */
    internal fun placedIn(box: Rect): SemanticsText {
        val edges = FloatArray(caretXs.size) { box.x + caretXs[it] }
        var right = 0f
        for (x in caretXs) right = maxOf(right, x)
        val boxes = FloatArray(lineBoxes.size) { if (it % 2 == 0) box.y + lineBoxes[it] else lineBoxes[it] }
        val top = boxes[0]
        val bottom = boxes[boxes.size - 2] + boxes[boxes.size - 1]
        val length = text.length
        return SemanticsText(
            selectionAnchor.coerceIn(0, length), selectionFocus.coerceIn(0, length), edges,
            Rect(box.x, top, right, bottom - top), lineStarts.copyOf(), boxes,
        )
    }
}

/**
 * The semantics of a window's last painted frame, see [Window.semantics]. What lies behind a modal
 * popover or an element with [Div.modal] is not in it.
 */
class SemanticsTree internal constructor(
    private val byId: Map<Int, SemanticsNode>,
    val roots: List<Int>,
    /** The ids of what lies behind something modal: out of reach, but still there. */
    internal val behind: Set<Int> = emptySet(),
) {
    /** Every node, in reading order. */
    val nodes: Collection<SemanticsNode> get() = byId.values

    fun node(id: Int): SemanticsNode? = byId[id]

    /**
     * What a screen reader says for the node [id] as a whole: its label and value, then those
     * of the nodes inside it, in reading order. What a live region says when it changes.
     */
    fun spokenText(id: Int): String = buildString {
        fun add(text: String?) {
            val trimmed = text?.trim()
            if (trimmed.isNullOrEmpty()) return
            if (isNotEmpty()) append(' ')
            append(trimmed)
        }
        fun visit(nodeId: Int) {
            val node = byId[nodeId] ?: return
            add(node.label)
            add(node.value)
            for (child in node.childIds) visit(child)
        }
        visit(id)
    }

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
 * [live] are the live regions ([Div.liveRegion]) whose spoken text ([SemanticsTree.spokenText])
 * changed or that appeared with something to say: a host has them said, at once for
 * [LiveRegion.Assertive], where the platform does not do it by itself.
 */
class SemanticsUpdate internal constructor(
    val changed: List<Int>,
    val structure: Boolean,
    val live: List<Int> = emptyList(),
)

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

    /** The controls met while the texts of the element they are in went into [label]. */
    private val inside = ArrayList<Div>()

    // What lies behind something modal is walked as well, only to keep its ids: it is the same to
    // a screen reader once the dialog is closed.
    private val behind = HashSet<Int>()
    private var covered = false

    /** Builds the tree of [root] and of the open [popovers]; those before [firstInReach], and the root with them, lie behind a modal one. */
    fun build(root: Element, popovers: List<Div>, firstInReach: Int): SemanticsTree {
        covered = firstInReach >= 0
        walk(root, 0f, 0f, parent = null, merging = false, visible = window.windowBounds)
        for (i in popovers.indices) {
            covered = i < firstInReach
            visitNode(popovers[i], parent = null)
        }
        return SemanticsTree(nodes, roots, behind)
    }

    /** Walks the children of [element], whose content starts at ([x], [y]), when they are nodes under [parent]. */
    private fun walkChildren(element: Div, x: Float, y: Float, parent: SemanticsNode?, visible: Rect) {
        val children = element.children
        val around = covered
        val first = element.firstInReach()
        for (i in children.indices) {
            covered = around || i < first
            walk(children[i], x, y, parent, merging = false, visible)
        }
        covered = around
    }

    /** Adds [node] under [parent] (the top when `null`). */
    private fun attach(node: SemanticsNode, parent: SemanticsNode?) {
        if (covered) {
            behind.add(node.id)
            return
        }
        nodes[node.id] = node
        if (parent == null) roots.add(node.id) else parent.childIds.add(node.id)
    }

    /**
     * Walks [element], whose parent's content starts at ([x], [y]): texts go into [label] when
     * [merging], else become nodes under [parent]; elements that are nodes of their own become
     * children of [parent], or, when [merging], wait in [inside] if they take input.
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
                    element.links?.let(inside::addAll)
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
                // Its stretches that take clicks come after it, as buttons beside it would.
                element.links?.forEach { visitNode(it, parent) }
            }
            is Div -> {
                if (!element.isLaidOut || element.node.style.display == Display.None || element.isInert) return
                if (element.isSemanticNode) {
                    if (merging) {
                        if (element.isControl) {
                            inside.add(element)
                            return
                        }
                        // Text that only shows is part of a label, as a text is, in a button or a list row,
                        // and so is the label of something that only shows, as a badge's "3 unread".
                        val named = element.semantics?.label?.takeIf {
                            element.clickHandler == null && !element.focusable && element.textInputHandler == null
                        }
                        val shown = named ?: (element as? TextInput)?.takeIf { it.isReadOnly }?.currentText
                        if (!shown.isNullOrBlank()) {
                            if (label.isNotEmpty()) label.append(' ')
                            label.append(shown.trim())
                        }
                        if (element.semantics?.role != Role.Text) {
                            // Its texts are not read, but what takes input in it is still to be found.
                            val read = label.length
                            val left = x + element.node.x
                            val top = y + element.node.y
                            for (child in element.children) walk(child, left, top, parent, merging = true, visible)
                            label.setLength(read)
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
                if (!merging) {
                    walkChildren(element, left, top, parent, visible)
                    return
                }
                val children = element.children
                for (i in children.indices) walk(children[i], left, top, parent, merging = true, visible)
            }
        }
    }

    /**
     * Makes a node of [element], which has semantics or takes input, if it was painted.
     *
     * A role that is read as one thing takes the texts inside it as its label, but not what takes
     * input there: a tab's close button or a list row's switch comes after it, as a node beside
     * it, since a button cannot hold another for every screen reader. [within] is then the label
     * of what it is in. It names a control that shows whether it is on and has no words, as the
     * switch of a settings row; one that shows nothing either (a checkbox's box) is left out.
     */
    private fun visitNode(element: Div, parent: SemanticsNode?, within: String? = null) {
        val elementId = element.idOrNull ?: return
        val box = window.hitboxBounds(elementId) ?: return
        val visible = window.visibleHitboxBounds(elementId) ?: Rect.Zero
        val props = element.semantics
        var role = props?.role ?: element.impliedRole
        val actions = HashSet<AccessibilityAction>()
        if (element.clickHandler != null || props?.handler(AccessibilityAction.Default) != null) actions.add(AccessibilityAction.Default)
        val scroll = if (element.scrollsY || element.scrollsX) window.scrollStateOf(elementId) else null
        if (scroll != null) {
            if (scroll.offsetY > 0.0 || scroll.scrollX > 0f) actions.add(AccessibilityAction.ScrollBackward)
            if (scroll.offsetY < scroll.rangeY || scroll.scrollX < scroll.maxScrollX) actions.add(AccessibilityAction.ScrollForward)
        }
        props?.actions?.forEach { actions.add(it.first) }
        if (element.endsPointerChain) actions.add(AccessibilityAction.Dismiss)

        label.setLength(0)
        inside.clear()
        val childX = box.x - (scroll?.scrollX ?: 0f)
        val childY = if (scroll == null) box.y else box.y - (scroll.offsetY - element.leftOutAbove).toFloat()
        if (role.merges) {
            for (child in element.children) walk(child, childX, childY, null, merging = true, visible = visible)
        }
        // Copied: a control can hold others.
        var controls: List<Div> = if (inside.isEmpty() || role == Role.Text) emptyList() else ArrayList(inside)
        var text = props?.label ?: label.toString()
        if (controls.isNotEmpty() && text.isEmpty() && props?.role == null && element.clickHandler != null && element !is TextInput) {
            // It takes clicks, but all it has to say is in the controls inside: not a button but
            // what is around them, as the page behind a card that closes when clicked beside it.
            role = Role.None
            controls = emptyList()
        }
        if (within != null && text.isEmpty() && role.merges && element !is TextInput && props?.valueText == null) {
            if (props?.checked != null || props?.range != null) text = within
            else if (props?.text == null && controls.isEmpty()) return
        }
        val merges = role.merges
        val input = element as? TextInput
        val drawn = if (input == null) props?.text?.invoke(AccessibilityTextScope(window, box.width, box.height)) else null
        val node = SemanticsNode(
            id = window.semanticsId(elementId),
            parent = parent?.id ?: -1,
            role = role,
            // Text that only shows is read as its text, not as a field's value.
            label = text.ifEmpty { if (input?.isReadOnly == true) input.currentText else input?.placeholderText ?: "" },
            value = props?.valueText ?: drawn?.text ?: input?.currentText?.takeIf { !input.isReadOnly },
            checked = props?.checked,
            range = props?.range,
            enabled = element.enabled,
            focusable = element.focusable,
            focused = window.isFocused(elementId),
            // Where it is drawn: the upright box around an element that is painted turned.
            bounds = window.inWindow(elementId, box),
            visibleBounds = window.inWindow(elementId, visible),
            actions = actions,
            editable = (input != null && !input.isReadOnly) || (drawn != null && props?.setText != null),
            text = input?.semanticsText(box) ?: drawn?.placedIn(box),
            selected = props?.selected,
            expanded = props?.expanded,
            level = props?.level ?: 0,
            liveRegion = props?.live,
        )
        attach(node, parent)
        for (control in controls) visitNode(control, parent, within = text)
        if (!merges) {
            walkChildren(element, childX, childY, node, visible)
            if (node.focused && (role == Role.List || role == Role.Tree || role == Role.TabList)) passFocusToSelected(node)
        }
    }

    // A focused list's selected row takes its focus for a screen reader, when the row cannot
    // have the focus itself: the keys go to the list, but what they move is the row.
    private fun passFocusToSelected(list: SemanticsNode) {
        for (child in list.childIds) {
            val row = nodes[child] ?: continue
            if (row.selected == true && !row.focusable) {
                row.focused = true
                list.focused = false
                return
            }
        }
    }
}

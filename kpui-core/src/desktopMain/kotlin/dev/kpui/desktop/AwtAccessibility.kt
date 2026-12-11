package dev.kpui.desktop

import dev.kpui.AccessibilityAction
import dev.kpui.Rect
import dev.kpui.Role
import dev.kpui.SemanticsNode
import dev.kpui.SemanticsText
import dev.kpui.SemanticsTree
import dev.kpui.SemanticsUpdate
import dev.kpui.Window
import java.awt.Color
import java.awt.Component
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Font
import java.awt.FontMetrics
import java.awt.Point
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.text.BreakIterator
import java.util.Locale
import javax.accessibility.Accessible
import javax.accessibility.AccessibleAction
import javax.accessibility.AccessibleComponent
import javax.accessibility.AccessibleContext
import javax.accessibility.AccessibleEditableText
import javax.accessibility.AccessibleExtendedText
import javax.accessibility.AccessibleTextSequence
import javax.accessibility.AccessibleRole
import javax.accessibility.AccessibleState
import javax.accessibility.AccessibleStateSet
import javax.accessibility.AccessibleText
import javax.accessibility.AccessibleValue
import javax.swing.SwingUtilities
import javax.swing.text.AttributeSet
import javax.swing.text.SimpleAttributeSet

// ---------------------------------------------------------------------------------------------
// The JVM window for screen readers (roadmap M8)
// ---------------------------------------------------------------------------------------------
//
// AWT hands what a component's AccessibleContext says to the platform's bridge: the Java Access
// Bridge on Windows (NVDA, JAWS), CAccessibility on macOS (VoiceOver) and the ATK wrapper on
// Linux (Orca), where it is a package of its own. The window's surface is one component, so
// its context stands for the whole window, and every node of the window's semantics becomes a
// context of its own below it, kept for the node's id so that a bridge's cached objects stay
// valid from frame to frame. Nothing is built until a bridge asks for the children: a window
// that no screen reader looks at pays nothing.

/**
 * The accessibility of a desktop window: [root] is what the window's surface component returns
 * from `getAccessibleContext`, with the semantics of [window] as its children.
 *
 * Bridges call from threads of their own; every call runs on the UI thread, which [onUiThread]
 * tells (tests, which drive a window from their own thread, pass `{ true }`).
 */
internal class AwtAccessibility(
    private val window: Window,
    private val component: Component,
    private val onUiThread: () -> Boolean = SwingUtilities::isEventDispatchThread,
    /** AWT units per logical pixel of the window, see [desktopScale]. */
    private val unitsPerPixel: () -> Float = { 1f },
) {
    /** The context of the whole window, and of its surface component. */
    val root: AccessibleContext = RootContext()

    private val contexts = HashMap<Int, NodeContext>()

    /** The tree the bridge was told about last; `null` until a bridge first asks. */
    private var shown: SemanticsTree? = null

    init {
        component.addFocusListener(object : FocusAdapter() {
            // The bridge announces the component when it takes focus; what is focused inside
            // it is the active descendant, which the bridge reads next.
            override fun focusGained(e: FocusEvent) {
                val tree = shown ?: return
                val focused = tree.nodes.firstOrNull { it.focused } ?: return
                root.firePropertyChange(AccessibleContext.ACCESSIBLE_ACTIVE_DESCENDANT_PROPERTY, null, context(focused.id))
            }
        })
    }

    /** The window's semantics as of its last frame; the first call starts listening for changes. */
    private fun tree(): SemanticsTree {
        if (shown == null) {
            shown = window.semantics()
            window.onSemanticsChanged = ::changed
        }
        return window.semantics()
    }

    private fun context(id: Int): NodeContext = contexts.getOrPut(id) { NodeContext(id) }

    /** The context of the node [id], or [root] for -1 (a node at the top). */
    private fun parentContext(id: Int): AccessibleContext = if (id < 0) root else context(id)

    private inline fun <T> ui(crossinline block: () -> T): T {
        if (onUiThread()) return block()
        var result: Result<T>? = null
        SwingUtilities.invokeAndWait { result = runCatching { block() } }
        return result!!.getOrThrow()
    }

    // -----------------------------------------------------------------------------------------
    // Events after a frame
    // -----------------------------------------------------------------------------------------

    /** Tells the bridge what differs from the tree it heard about last. */
    private fun changed(update: SemanticsUpdate) {
        val before = shown ?: return
        val after = window.semantics()
        shown = after
        for (id in update.changed) {
            val old = before.node(id) ?: continue
            val new = after.node(id) ?: continue
            contexts[id]?.announce(old, new)
        }
        if (update.structure) announceStructure(before, after)
        val wasFocused = before.nodes.firstOrNull { it.focused }?.id
        val isFocused = after.nodes.firstOrNull { it.focused }?.id
        if (wasFocused != isFocused) {
            root.firePropertyChange(
                AccessibleContext.ACCESSIBLE_ACTIVE_DESCENDANT_PROPERTY,
                wasFocused?.let { contexts[it] }, isFocused?.let { context(it) },
            )
        }
    }

    /** Children that came and went, told to their parents; contexts of nodes that went are dropped. */
    private fun announceStructure(before: SemanticsTree, after: SemanticsTree) {
        fun compare(parent: AccessibleContext, old: List<Int>, new: List<Int>) {
            if (old == new) return
            val kept = HashSet(new)
            for (id in old) {
                if (id !in kept) {
                    val gone = contexts[id] ?: continue
                    parent.firePropertyChange(AccessibleContext.ACCESSIBLE_CHILD_PROPERTY, gone, null)
                }
            }
            val had = HashSet(old)
            for (id in new) {
                if (id !in had) parent.firePropertyChange(AccessibleContext.ACCESSIBLE_CHILD_PROPERTY, null, context(id))
            }
        }
        compare(root, before.roots, after.roots)
        for (node in after.nodes) {
            val old = before.node(node.id) ?: continue
            if (old.parent == node.parent) compare(context(node.id), old.children, node.children)
            else compare(context(node.id), emptyList(), node.children)
        }
        contexts.keys.retainAll { after.node(it) != null }
    }

    // -----------------------------------------------------------------------------------------
    // The window
    // -----------------------------------------------------------------------------------------

    private inner class RootContext : AccessibleContext(), AccessibleComponent {
        override fun getAccessibleRole(): AccessibleRole = AccessibleRole.PANEL

        override fun getAccessibleStateSet(): AccessibleStateSet = ui {
            AccessibleStateSet().apply {
                if (component.isEnabled) add(AccessibleState.ENABLED)
                if (component.isFocusable) add(AccessibleState.FOCUSABLE)
                if (component.hasFocus()) add(AccessibleState.FOCUSED)
                if (component.isVisible) add(AccessibleState.VISIBLE)
                if (component.isShowing) add(AccessibleState.SHOWING)
                add(AccessibleState.OPAQUE)
            }
        }

        override fun getAccessibleParent(): Accessible? = component.parent as? Accessible

        override fun getAccessibleIndexInParent(): Int {
            val parent = component.parent ?: return -1
            return parent.components.indexOf(component)
        }

        override fun getAccessibleChildrenCount(): Int = ui { tree().roots.size }

        override fun getAccessibleChild(i: Int): Accessible? = ui { tree().roots.getOrNull(i)?.let { context(it) } }

        override fun getLocale(): Locale = try {
            component.locale
        } catch (_: Exception) {
            Locale.getDefault()
        }

        override fun getAccessibleComponent(): AccessibleComponent = this

        override fun getBackground(): Color? = component.background
        override fun setBackground(c: Color?) {}
        override fun getForeground(): Color? = component.foreground
        override fun setForeground(c: Color?) {}
        override fun getCursor(): Cursor? = component.cursor
        override fun setCursor(cursor: Cursor?) {}
        override fun getFont(): Font? = component.font
        override fun setFont(f: Font?) {}
        override fun getFontMetrics(f: Font): FontMetrics? = component.getFontMetrics(f)
        override fun isEnabled(): Boolean = component.isEnabled
        override fun setEnabled(b: Boolean) {}
        override fun isVisible(): Boolean = component.isVisible
        override fun setVisible(b: Boolean) {}
        override fun isShowing(): Boolean = component.isShowing
        override fun contains(p: Point): Boolean = component.contains(p)
        override fun getLocationOnScreen(): Point? = if (component.isShowing) component.locationOnScreen else null
        override fun getLocation(): Point = component.location
        override fun setLocation(p: Point?) {}
        override fun getBounds(): Rectangle = component.bounds
        override fun setBounds(r: Rectangle?) {}
        override fun getSize(): Dimension = component.size
        override fun setSize(d: Dimension?) {}
        override fun isFocusTraversable(): Boolean = component.isFocusable
        override fun requestFocus() = component.requestFocusInWindow().let {}
        override fun addFocusListener(l: java.awt.event.FocusListener?) = component.addFocusListener(l)
        override fun removeFocusListener(l: java.awt.event.FocusListener?) = component.removeFocusListener(l)

        override fun getAccessibleAt(p: Point): Accessible? = ui {
            val tree = tree()
            val units = unitsPerPixel()
            nodeAt(tree, tree.roots, p.x / units, p.y / units)?.let { context(it) }
        }
    }

    /** The last of [ids] (the one on top) whose bounds hold the window point ([x], [y]). */
    private fun nodeAt(tree: SemanticsTree, ids: List<Int>, x: Float, y: Float): Int? {
        for (i in ids.indices.reversed()) {
            val node = tree.node(ids[i]) ?: continue
            val visible = node.visibleBounds
            if (x >= visible.x && x < visible.right && y >= visible.y && y < visible.bottom) return node.id
        }
        return null
    }

    // -----------------------------------------------------------------------------------------
    // A node
    // -----------------------------------------------------------------------------------------

    /**
     * The node [id] of the window's semantics. It reads the node anew on every call, so it
     * always tells the last frame; a node that left the tree answers with nothing.
     */
    private inner class NodeContext(val id: Int) :
        AccessibleContext(), Accessible, AccessibleComponent, AccessibleAction, AccessibleValue, AccessibleEditableText,
        AccessibleExtendedText {

        private val node: SemanticsNode? get() = tree().node(id)

        override fun getAccessibleContext(): AccessibleContext = this

        override fun getAccessibleName(): String? = ui { node?.label?.ifEmpty { null }?.let(::forBridge) }

        // What a value says in words ("40 %") goes into the description, since the value is a
        // number; a text field's text is its text.
        override fun getAccessibleDescription(): String? = ui {
            val node = node ?: return@ui null
            if (node.text != null || node.editable) null else node.value?.let(::forBridge)
        }

        override fun getAccessibleRole(): AccessibleRole = ui { awtRole(node?.role ?: Role.None) }

        override fun getAccessibleStateSet(): AccessibleStateSet = ui { stateSet(node) }

        override fun getAccessibleParent(): Accessible? = ui {
            val parent = node?.parent ?: return@ui null
            if (parent < 0) component as? Accessible ?: null else context(parent)
        }

        override fun getAccessibleIndexInParent(): Int = ui {
            val tree = tree()
            val node = tree.node(id) ?: return@ui -1
            val siblings = if (node.parent < 0) tree.roots else tree.node(node.parent)?.children ?: return@ui -1
            siblings.indexOf(id)
        }

        override fun getAccessibleChildrenCount(): Int = ui { node?.children?.size ?: 0 }

        override fun getAccessibleChild(i: Int): Accessible? = ui { node?.children?.getOrNull(i)?.let { context(it) } }

        override fun getLocale(): Locale = root.locale

        override fun getAccessibleComponent(): AccessibleComponent = this

        override fun getAccessibleAction(): AccessibleAction? = ui { if (actionsOf(node).isEmpty()) null else this }

        override fun getAccessibleValue(): AccessibleValue? = ui { if (node?.range != null) this else null }

        override fun getAccessibleText(): AccessibleText? = ui { if (node?.text != null) this else null }

        override fun getAccessibleEditableText(): AccessibleEditableText? = ui { if (node?.editable == true) this else null }

        /** Tells the bridge what differs between [old] and [new], the same node in two frames. */
        fun announce(old: SemanticsNode, new: SemanticsNode) {
            if (old.label != new.label) firePropertyChange(ACCESSIBLE_NAME_PROPERTY, forBridge(old.label), forBridge(new.label))
            if (old.text == null && new.text == null && !new.editable && old.value != new.value) {
                firePropertyChange(ACCESSIBLE_DESCRIPTION_PROPERTY, old.value?.let(::forBridge), new.value?.let(::forBridge))
            }
            if (old.range?.value != new.range?.value) {
                firePropertyChange(ACCESSIBLE_VALUE_PROPERTY, old.range?.value, new.range?.value)
            }
            val oldStates = stateSet(old).toArray().toSet()
            val newStates = stateSet(new).toArray().toSet()
            for (state in oldStates - newStates) firePropertyChange(ACCESSIBLE_STATE_PROPERTY, state, null)
            for (state in newStates - oldStates) firePropertyChange(ACCESSIBLE_STATE_PROPERTY, null, state)
            if (new.editable) announceText(forBridge(old.value ?: ""), forBridge(new.value ?: ""))
            val oldCaret = old.text?.selectionFocus
            val newCaret = new.text?.selectionFocus
            if (oldCaret != newCaret && newCaret != null) firePropertyChange(ACCESSIBLE_CARET_PROPERTY, oldCaret ?: -1, newCaret)
            if (old.text?.selectionStart != new.text?.selectionStart || old.text?.selectionEnd != new.text?.selectionEnd) {
                firePropertyChange(ACCESSIBLE_SELECTION_PROPERTY, null, null)
            }
            if (old.bounds != new.bounds) firePropertyChange(ACCESSIBLE_VISIBLE_DATA_PROPERTY, null, null)
        }

        /**
         * An edit, told as Swing's text components tell it: the offset where the texts begin to
         * differ. The bridges read the text again from there; Linux's takes nothing else.
         */
        private fun announceText(old: String, new: String) {
            if (old == new) return
            var start = 0
            while (start < old.length && start < new.length && old[start] == new[start]) start++
            firePropertyChange(ACCESSIBLE_TEXT_PROPERTY, null, start)
        }

        // --- AccessibleComponent: bounds are relative to the parent, as AWT's are ---

        /** The node's box relative to its parent's, in AWT's whole pixels. */
        private fun relative(node: SemanticsNode): Rectangle {
            val parent = if (node.parent < 0) null else tree().node(node.parent)
            return awtRect(node.bounds, parent?.bounds?.x ?: 0f, parent?.bounds?.y ?: 0f, unitsPerPixel())
        }

        override fun getBounds(): Rectangle? = ui { node?.let { relative(it) } }
        override fun getLocation(): Point? = getBounds()?.location
        override fun getSize(): Dimension? = getBounds()?.size

        override fun getLocationOnScreen(): Point? = ui {
            val node = node ?: return@ui null
            if (!component.isShowing) return@ui null
            val origin = component.locationOnScreen
            val units = unitsPerPixel()
            Point(origin.x + (node.bounds.x * units).toInt(), origin.y + (node.bounds.y * units).toInt())
        }

        override fun contains(p: Point): Boolean = getBounds()?.let { p.x >= 0 && p.y >= 0 && p.x < it.width && p.y < it.height } ?: false

        override fun getAccessibleAt(p: Point): Accessible? = ui {
            val node = node ?: return@ui null
            val units = unitsPerPixel()
            nodeAt(tree(), node.children, node.bounds.x + p.x / units, node.bounds.y + p.y / units)?.let { context(it) }
        }

        override fun isShowing(): Boolean = ui { node?.let { !it.visibleBounds.isEmpty } == true && component.isShowing }
        override fun isVisible(): Boolean = ui { node?.let { !it.visibleBounds.isEmpty } == true }
        override fun isEnabled(): Boolean = ui { node?.enabled == true }
        override fun isFocusTraversable(): Boolean = ui { node?.focusable == true }

        override fun requestFocus() = ui {
            window.showAccessibilityNode(id)
            if (window.focusAccessibilityNode(id)) component.requestFocusInWindow()
            Unit
        }

        override fun getBackground(): Color? = null
        override fun setBackground(c: Color?) {}
        override fun getForeground(): Color? = null
        override fun setForeground(c: Color?) {}
        override fun getCursor(): Cursor? = null
        override fun setCursor(cursor: Cursor?) {}
        override fun getFont(): Font? = null
        override fun setFont(f: Font?) {}
        override fun getFontMetrics(f: Font): FontMetrics? = null
        override fun setEnabled(b: Boolean) {}
        override fun setVisible(b: Boolean) {}
        override fun setLocation(p: Point?) {}
        override fun setBounds(r: Rectangle?) {}
        override fun setSize(d: Dimension?) {}
        override fun addFocusListener(l: java.awt.event.FocusListener?) {}
        override fun removeFocusListener(l: java.awt.event.FocusListener?) {}

        // --- AccessibleAction ---

        override fun getAccessibleActionCount(): Int = ui { actionsOf(node).size }

        override fun getAccessibleActionDescription(i: Int): String? = ui { actionsOf(node).getOrNull(i)?.let(::actionName) }

        override fun doAccessibleAction(i: Int): Boolean = ui {
            val action = actionsOf(node).getOrNull(i) ?: return@ui false
            window.performAccessibilityAction(id, action)
        }

        // --- AccessibleValue: kpui's sliders know their steps, so a value set moves one step towards it ---

        override fun getCurrentAccessibleValue(): Number? = ui { node?.range?.value }
        override fun getMinimumAccessibleValue(): Number? = ui { node?.range?.min }
        override fun getMaximumAccessibleValue(): Number? = ui { node?.range?.max }

        override fun setCurrentAccessibleValue(n: Number?): Boolean = ui {
            val current = node?.range?.value ?: return@ui false
            val wanted = n?.toFloat() ?: return@ui false
            when {
                wanted > current -> window.performAccessibilityAction(id, AccessibilityAction.Increment)
                wanted < current -> window.performAccessibilityAction(id, AccessibilityAction.Decrement)
                else -> true
            }
        }

        // --- AccessibleText: a text field's characters, caret and selection ---

        /** The field's text as it is, for edits. */
        private val raw: String get() = node?.value ?: ""

        /** The field's text as the bridge is told it. */
        private val content: String get() = forBridge(raw)

        override fun getCharCount(): Int = ui { content.length }

        override fun getCaretPosition(): Int = ui { node?.text?.selectionFocus ?: 0 }

        override fun getSelectionStart(): Int = ui { node?.text?.selectionStart ?: 0 }

        override fun getSelectionEnd(): Int = ui { node?.text?.selectionEnd ?: 0 }

        override fun getSelectedText(): String? = ui {
            val text = node?.text ?: return@ui null
            if (text.selectionStart == text.selectionEnd) null else content.substring(text.selectionStart, text.selectionEnd.coerceAtMost(content.length))
        }

        override fun getIndexAtPoint(p: Point): Int = ui {
            val node = node ?: return@ui -1
            val text = node.text ?: return@ui -1
            val units = unitsPerPixel()
            val x = node.bounds.x + p.x / units
            val y = node.bounds.y + p.y / units
            if (y < text.line.y || y >= text.line.bottom) return@ui -1
            for (index in 0 until text.lineCount) {
                val line = text.lineBounds(index)
                if (y < line.y || y >= line.bottom) continue
                for (i in text.lineStart(index) until minOf(text.lineEnd(index), content.length)) {
                    val a = text.caretX(i)
                    val b = text.caretX(i + 1)
                    if (x >= minOf(a, b) && x < maxOf(a, b)) return@ui i
                }
            }
            -1
        }

        override fun getCharacterBounds(i: Int): Rectangle? = ui {
            val node = node ?: return@ui null
            val text = node.text ?: return@ui null
            if (i < 0 || i >= content.length) return@ui null
            val a = text.caretX(i)
            val b = text.caretX(i + 1)
            val line = text.lineBounds(text.lineOf(i))
            // A line break has no width of its own: it is told as a caret's width at the line's end.
            val box = Rect(minOf(a, b), line.y, maxOf(kotlin.math.abs(b - a), if (content[i] == '\n') 1f else 0f), line.height)
            awtRect(box, node.bounds.x, node.bounds.y, unitsPerPixel())
        }

        override fun getAtIndex(part: Int, index: Int): String? = ui { textPart(content, part, index, 0) }
        override fun getAfterIndex(part: Int, index: Int): String? = ui { textPart(content, part, index, 1) }
        override fun getBeforeIndex(part: Int, index: Int): String? = ui { textPart(content, part, index, -1) }

        // AccessibleExtendedText: lines, which the ATK wrapper asks for by line boundaries.
        override fun getTextSequenceAt(part: Int, index: Int): AccessibleTextSequence? = ui { sequence(part, index, 0) }
        override fun getTextSequenceAfter(part: Int, index: Int): AccessibleTextSequence? = ui { sequence(part, index, 1) }
        override fun getTextSequenceBefore(part: Int, index: Int): AccessibleTextSequence? = ui { sequence(part, index, -1) }

        override fun getTextBounds(start: Int, end: Int): Rectangle? = ui {
            val node = node ?: return@ui null
            val text = node.text ?: return@ui null
            if (start < 0 || end > content.length || start >= end) return@ui null
            var box: Rect? = null
            for (i in start until end) {
                val a = text.caretX(i)
                val b = text.caretX(i + 1)
                val line = text.lineBounds(text.lineOf(i))
                val char = Rect(minOf(a, b), line.y, kotlin.math.abs(b - a), line.height)
                box = box?.let { Rect.ltrb(minOf(it.x, char.x), minOf(it.y, char.y), maxOf(it.right, char.right), maxOf(it.bottom, char.bottom)) } ?: char
            }
            box?.let { awtRect(it, node.bounds.x, node.bounds.y, unitsPerPixel()) }
        }

        private fun sequence(part: Int, index: Int, step: Int): AccessibleTextSequence? {
            val text = node?.text
            val range = if (part == AccessibleExtendedText.LINE && text != null) lineRange(text, content.length, index, step)
            else textRange(content, part, index, step)
            return range?.let { AccessibleTextSequence(it.first, it.last + 1, content.substring(it.first, it.last + 1)) }
        }

        override fun getCharacterAttribute(i: Int): AttributeSet = SimpleAttributeSet.EMPTY

        // --- AccessibleEditableText ---

        override fun setTextContents(s: String?) = ui { window.setTextFromAccessibility(id, s ?: ""); Unit }

        override fun insertTextAtIndex(index: Int, s: String?) = ui {
            val text = raw
            val at = index.coerceIn(0, text.length)
            window.setTextFromAccessibility(id, text.substring(0, at) + (s ?: "") + text.substring(at))
            Unit
        }

        override fun getTextRange(startIndex: Int, endIndex: Int): String? = ui { forBridge(range(startIndex, endIndex)) }

        /** The text from [startIndex] to [endIndex], either way round, as it is. */
        private fun range(startIndex: Int, endIndex: Int): String {
            val text = raw
            val start = minOf(startIndex, endIndex).coerceIn(0, text.length)
            val end = maxOf(startIndex, endIndex).coerceIn(0, text.length)
            return text.substring(start, end)
        }

        override fun delete(startIndex: Int, endIndex: Int) = replaceText(startIndex, endIndex, "")

        override fun cut(startIndex: Int, endIndex: Int) {
            val removed = ui { range(startIndex, endIndex) }
            try {
                Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(removed), null)
            } catch (_: Exception) {
                return
            }
            delete(startIndex, endIndex)
        }

        override fun paste(startIndex: Int) {
            val pasted = try {
                Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as? String
            } catch (_: Exception) {
                null
            } ?: return
            insertTextAtIndex(startIndex, pasted)
        }

        override fun replaceText(startIndex: Int, endIndex: Int, s: String?) = ui {
            val text = raw
            val start = minOf(startIndex, endIndex).coerceIn(0, text.length)
            val end = maxOf(startIndex, endIndex).coerceIn(0, text.length)
            window.setTextFromAccessibility(id, text.substring(0, start) + (s ?: "") + text.substring(end))
            Unit
        }

        override fun selectText(startIndex: Int, endIndex: Int) = ui {
            window.setTextSelectionFromAccessibility(id, startIndex, endIndex)
            Unit
        }

        override fun setAttributes(startIndex: Int, endIndex: Int, attributes: AttributeSet?) {}
    }
}

/**
 * Linux's bridge, the ATK wrapper, hands strings on to D-Bus in Java's modified UTF-8, in which
 * a character beyond the BMP (an emoji) is two surrogates that D-Bus rejects as invalid UTF-8,
 * and the process aborts. There each surrogate becomes U+FFFD, which keeps every offset into
 * the text; the other bridges take Java's strings as they are.
 */
internal fun forBridge(text: String, replaceSurrogates: Boolean = surrogatesBreakBridge): String {
    if (!replaceSurrogates || text.none { it.isSurrogate() }) return text
    return buildString(text.length) { for (c in text) append(if (c.isSurrogate()) '\uFFFD' else c) }
}

private val surrogatesBreakBridge: Boolean = System.getProperty("os.name").orEmpty().startsWith("Linux")

/** The actions a bridge can perform on [node], in the order it lists them. */
private fun actionsOf(node: SemanticsNode?): List<AccessibilityAction> {
    if (node == null) return emptyList()
    return AccessibilityAction.entries.filter { it in node.actions }
}

/** What a bridge calls [action]: AWT's names where it has one, so that "click" is a press everywhere. */
private fun actionName(action: AccessibilityAction): String = when (action) {
    AccessibilityAction.Default -> AccessibleAction.CLICK
    AccessibilityAction.Increment -> AccessibleAction.INCREMENT
    AccessibilityAction.Decrement -> AccessibleAction.DECREMENT
    AccessibilityAction.ScrollForward -> "scroll forward"
    AccessibilityAction.ScrollBackward -> "scroll backward"
    AccessibilityAction.Dismiss -> "dismiss"
}

/** AWT's role for [role], the one Swing's own component of that kind has. */
private fun awtRole(role: Role): AccessibleRole = when (role) {
    Role.None -> AccessibleRole.PANEL
    Role.Button -> AccessibleRole.PUSH_BUTTON
    Role.Checkbox -> AccessibleRole.CHECK_BOX
    Role.Switch -> AccessibleRole.TOGGLE_BUTTON
    Role.RadioButton -> AccessibleRole.RADIO_BUTTON
    Role.Slider -> AccessibleRole.SLIDER
    Role.ProgressBar -> AccessibleRole.PROGRESS_BAR
    Role.TextField -> AccessibleRole.TEXT
    Role.Heading -> AccessibleRole.HEADER
    Role.Image -> AccessibleRole.ICON
    Role.Tab -> AccessibleRole.PAGE_TAB
    Role.MenuItem -> AccessibleRole.MENU_ITEM
    Role.Menu -> AccessibleRole.POPUP_MENU
    Role.Dialog -> AccessibleRole.DIALOG
    Role.List -> AccessibleRole.LIST
    Role.ScrollView -> AccessibleRole.SCROLL_PANE
    Role.Text -> AccessibleRole.LABEL
    Role.Tree -> AccessibleRole.TREE
    // AWT has no role for a tree's row; Swing's JTree rows are labels too.
    Role.TreeItem -> AccessibleRole.LABEL
    Role.TabList -> AccessibleRole.PAGE_TAB_LIST
}

/** The states of [node]; an empty set for a node that left the tree. */
private fun stateSet(node: SemanticsNode?): AccessibleStateSet {
    val states = AccessibleStateSet()
    if (node == null) return states
    if (node.enabled) states.add(AccessibleState.ENABLED)
    if (node.focusable) states.add(AccessibleState.FOCUSABLE)
    if (node.focused) states.add(AccessibleState.FOCUSED)
    if (!node.visibleBounds.isEmpty) {
        states.add(AccessibleState.VISIBLE)
        states.add(AccessibleState.SHOWING)
    }
    if (node.checked == true) states.add(AccessibleState.CHECKED)
    if (node.selected != null) states.add(AccessibleState.SELECTABLE)
    if (node.selected == true) states.add(AccessibleState.SELECTED)
    if (node.expanded != null) {
        states.add(AccessibleState.EXPANDABLE)
        states.add(if (node.expanded) AccessibleState.EXPANDED else AccessibleState.COLLAPSED)
    }
    if (node.editable) states.add(AccessibleState.EDITABLE)
    if (node.editable || node.text != null) {
        states.add(if ((node.text?.lineCount ?: 1) > 1) AccessibleState.MULTI_LINE else AccessibleState.SINGLE_LINE)
    }
    if (node.role == Role.Slider) states.add(AccessibleState.HORIZONTAL)
    return states
}

/**
 * [rect], in window coordinates, relative to ([originX], [originY]) in the whole AWT units that
 * cover it, [units] of them to a logical pixel.
 */
private fun awtRect(rect: Rect, originX: Float, originY: Float, units: Float): Rectangle {
    val left = kotlin.math.floor((rect.x - originX) * units).toInt()
    val top = kotlin.math.floor((rect.y - originY) * units).toInt()
    val right = kotlin.math.ceil((rect.right - originX) * units).toInt()
    val bottom = kotlin.math.ceil((rect.bottom - originY) * units).toInt()
    return Rectangle(left, top, right - left, bottom - top)
}

/**
 * The character, word or sentence of [text] at [index] ([step] 0), the one after it (1) or
 * the one before it (-1), as [AccessibleText] asks; `null` past either end.
 */
internal fun textPart(text: String, part: Int, index: Int, step: Int): String? =
    textRange(text, part, index, step)?.let { text.substring(it.first, it.last + 1) }

/** The line of [text] (of [length] UTF-16 units) at [index] ([step] 0), after it (1) or before it (-1), with its line break. */
internal fun lineRange(text: SemanticsText, length: Int, index: Int, step: Int): IntRange? {
    if (index < 0 || index > length) return null
    val line = text.lineOf(index) + step
    if (line !in 0 until text.lineCount) return null
    val start = text.lineStart(line)
    val end = minOf(text.lineEnd(line), length)
    return if (start < end) start until end else null
}

/** Where the part [textPart] gives lies in [text]: its first and last UTF-16 unit. */
internal fun textRange(text: String, part: Int, index: Int, step: Int): IntRange? {
    if (text.isEmpty()) return null
    if (part == AccessibleText.CHARACTER) {
        val at = index + step
        return if (at in text.indices) at..at else null
    }
    val breaks = when (part) {
        AccessibleText.WORD -> BreakIterator.getWordInstance()
        AccessibleText.SENTENCE -> BreakIterator.getSentenceInstance()
        else -> return null
    }
    breaks.setText(text)
    if (index < 0 || index > text.length) return null
    val at = index.coerceAtMost(text.length - 1)
    var start = if (breaks.isBoundary(at)) at else breaks.preceding(at)
    var end = breaks.following(at)
    when (step) {
        1 -> {
            start = end
            end = breaks.next()
        }
        -1 -> {
            end = start
            start = if (start == 0) BreakIterator.DONE else breaks.preceding(start)
        }
    }
    if (start == BreakIterator.DONE || end == BreakIterator.DONE || start >= end) return null
    return start until end
}

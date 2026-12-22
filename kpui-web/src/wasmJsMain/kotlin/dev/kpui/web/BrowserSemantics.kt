package dev.kpui.web

import dev.kpui.AccessibilityAction
import dev.kpui.LiveRegion
import dev.kpui.Role
import dev.kpui.SemanticsNode
import dev.kpui.SemanticsTree
import dev.kpui.SemanticsUpdate
import dev.kpui.Window
import kotlin.math.roundToLong

/**
 * What a screen reader finds of a [BrowserWindow] (roadmap M8 in the browser): the window's
 * semantics as invisible elements with ARIA roles, one per node, laid over the canvas where the
 * node is drawn. A canvas is a picture to the browser; these elements are what it tells the
 * screen reader instead, as AccessKit does natively and Android's node provider does on a phone.
 *
 * Nothing is built until it is turned on ([enabled]), since the page cannot know whether a screen
 * reader runs: until then the layer holds one button for screen readers that turns it on, as
 * Flutter's web pages do. The elements take no pointer events, so the mouse and fingers still
 * reach the canvas; what a screen reader does with them comes back as clicks and focus, which
 * become [Window.performAccessibilityAction] and [Window.focusAccessibilityNode].
 */
internal class BrowserSemantics(
    private val window: Window,
    private val canvas: JsAny,
    private val textarea: JsAny,
    onKey: (Boolean, String, String, Int, Boolean) -> Boolean,
) {
    private val layer: JsAny = jsSemanticsLayer(canvas, ENABLE_LABEL)

    /** The layer's part that holds the nodes' elements, after the button that turns them on. */
    private val top: JsAny = jsNodesOf(layer)
    private val elements = HashMap<Int, JsAny>()

    // Changes heard during a frame, applied once it is drawn: focusing an element from inside
    // the window's frame would run the window's focus handling in the middle of it.
    private var pending: HashSet<Int>? = null
    private var pendingStructure = false
    private var pendingLive: LinkedHashSet<Int>? = null
    private var focusedNode = -1

    /** Whether the elements are kept up to date. Turning it on costs a semantics tree a frame. */
    var enabled: Boolean = false
        set(value) {
            if (value == field) return
            field = value
            jsShowEnableButton(layer, !value)
            if (!value) jsSetAriaHidden(textarea, true)
            if (value) {
                window.onSemanticsChanged = ::heard
                sync(window.semantics(), null)
            } else {
                window.onSemanticsChanged = null
                for (element in elements.values) jsRemove(element)
                elements.clear()
                pending = null
                focusedNode = -1
            }
        }

    init {
        jsAttachSemantics(
            layer,
            onEnable = { enabled = true },
            onClick = ::clicked,
            onFocus = ::focused,
            onKey = onKey,
        )
    }

    /** Takes the elements out of the page. */
    fun close() {
        window.onSemanticsChanged = null
        jsDetachSemantics(layer)
    }

    private fun heard(update: SemanticsUpdate) {
        val changes = pending ?: HashSet<Int>().also { pending = it }
        changes.addAll(update.changed)
        if (update.structure) pendingStructure = true
        if (update.live.isNotEmpty()) (pendingLive ?: LinkedHashSet<Int>().also { pendingLive = it }).addAll(update.live)
    }

    /** Brings the elements up to the frame just drawn; after [Window.draw]. */
    fun afterFrame() {
        if (!enabled) return
        jsPlaceLayer(canvas, layer)
        val changes = pending ?: return
        pending = null
        val structure = pendingStructure
        pendingStructure = false
        val tree = window.semantics()
        sync(tree, if (structure) null else changes)
        val live = pendingLive ?: return
        pendingLive = null
        // The nodes' elements carry their text in labels, whose changes no browser announces:
        // a live region of the page's own says it instead, one for each urgency.
        for (assertive in listOf(false, true)) {
            val said = live.mapNotNull { id ->
                tree.node(id)?.takeIf { (it.liveRegion == LiveRegion.Assertive) == assertive }?.let { tree.spokenText(id) }
            }
            if (said.isNotEmpty()) jsAnnounce(layer, said.joinToString(". "), assertive)
        }
    }

    /** Updates the nodes in [changed], or makes the elements match the whole [tree] when `null`. */
    private fun sync(tree: SemanticsTree, changed: Set<Int>?) {
        if (changed == null) {
            val seen = HashSet<Int>(tree.nodes.size * 2)
            fun place(id: Int, parent: JsAny, parentNode: SemanticsNode?, index: Int) {
                val node = tree.node(id) ?: return
                seen += id
                val element = elements.getOrPut(id) { jsCreateNode(id) }
                describe(element, node, parentNode)
                jsPutChild(parent, element, index)
                node.children.forEachIndexed { i, child -> place(child, element, node, i) }
                jsTrimChildren(element, node.children.size)
            }
            tree.roots.forEachIndexed { i, id -> place(id, top, null, i) }
            jsTrimChildren(top, tree.roots.size)
            val gone = elements.keys.filter { it !in seen }
            for (id in gone) elements.remove(id)
        } else {
            for (id in changed) {
                val node = tree.node(id) ?: continue
                val element = elements[id] ?: continue
                describe(element, node, tree.node(node.parent))
            }
        }
        followFocus(tree)
    }

    /**
     * Gives the page's focus to the element of the node the window focused, where the page's
     * focus is on the canvas or on another of these elements, so that a screen reader reads what
     * Tab moved to. A text field has the textarea instead, which [BrowserWindow] focuses.
     */
    private fun followFocus(tree: SemanticsTree) {
        val node = tree.nodes.firstOrNull { it.focused }
        val id = node?.id ?: -1
        // The textarea is the focused text field to a screen reader, and nothing otherwise.
        val typing = node != null && node.role == Role.TextField
        jsSetAriaHidden(textarea, !typing)
        if (typing) jsSetLabel(textarea, node!!.label)
        if (id == focusedNode) return
        focusedNode = id
        val active = jsActiveElement()
        val ours = active != null && (active == canvas || jsContains(layer, active))
        if (!ours) return
        if (node == null || node.role == Role.TextField) {
            if (active != canvas && node == null) jsFocusElement(canvas)
            return
        }
        elements[id]?.let { jsFocusElement(it) }
    }

    private fun describe(element: JsAny, node: SemanticsNode, parent: SemanticsNode?) {
        val x = node.bounds.x - (parent?.bounds?.x ?: 0f)
        val y = node.bounds.y - (parent?.bounds?.y ?: 0f)
        jsPlace(element, x.toDouble(), y.toDouble(), node.bounds.width.toDouble(), node.bounds.height.toDouble())
        val role = ariaRole(node)
        val ranged = node.role == Role.Slider || node.role == Role.ProgressBar
        val label = when {
            node.role == Role.Text || node.role == Role.TextField || ranged || node.value.isNullOrEmpty() -> node.label
            node.label.isEmpty() -> node.value!!
            else -> node.label + ", " + node.value
        }
        val content = when (node.role) {
            // A text is what it says; a text field's content is its text, read and spelt as such.
            Role.Text -> node.label
            Role.TextField -> node.value ?: ""
            else -> ""
        }
        val range = node.range
        jsDescribe(
            element,
            role = role,
            label = if (node.role == Role.Text) "" else label,
            content = content,
            valueText = if (ranged) node.value ?: "" else "",
            hasRange = ranged && range != null,
            now = range?.value?.let(::tidy) ?: 0.0,
            min = range?.min?.let(::tidy) ?: 0.0,
            max = range?.max?.let(::tidy) ?: 0.0,
            checked = when (node.checked) { true -> "true"; false -> "false"; null -> "" },
            selected = when (node.selected) { true -> "true"; false -> "false"; null -> "" },
            expanded = when (node.expanded) { true -> "true"; false -> "false"; null -> "" },
            level = if (node.role == Role.Heading && node.level == 0) 2 else node.level,
            disabled = !node.enabled,
            focusable = node.focusable,
            multiline = (node.text?.lineCount ?: 1) > 1,
            readOnly = node.role == Role.TextField && !node.editable,
        )
    }

    /** A screen reader pressed the element ([AccessibilityAction.Default]). */
    private fun clicked(id: Int) {
        if (!enabled) return
        val node = window.semantics().node(id) ?: return
        if (node.role == Role.TextField) {
            window.focusAccessibilityNode(id)
        } else if (!window.performAccessibilityAction(id, AccessibilityAction.Default) && node.focusable) {
            window.focusAccessibilityNode(id)
        }
    }

    /** A screen reader moved the page's focus onto the element: the window focuses its node. */
    private fun focused(id: Int) {
        if (!enabled || id == focusedNode) return
        window.showAccessibilityNode(id)
        if (window.focusAccessibilityNode(id)) focusedNode = id
    }

    private companion object {
        /** [value] without a float's noise: 0.4f reads 0.4, not 0.4000000059604645. */
        fun tidy(value: Float): Double = (value.toDouble() * 10_000).roundToLong() / 10_000.0

        const val ENABLE_LABEL = "Turn on screen reader support"

        fun ariaRole(node: SemanticsNode): String = when (node.role) {
            Role.None, Role.ScrollView -> if (node.label.isNotEmpty()) "group" else ""
            Role.Button -> "button"
            Role.Checkbox -> "checkbox"
            Role.Switch -> "switch"
            Role.RadioButton -> "radio"
            Role.Slider -> "slider"
            Role.ProgressBar -> "progressbar"
            Role.TextField -> "textbox"
            Role.Heading -> "heading"
            Role.Image -> "img"
            Role.Tab -> "tab"
            Role.MenuItem -> "menuitem"
            Role.Menu -> "menu"
            Role.Dialog -> "dialog"
            Role.List -> "list"
            Role.Text -> ""
            Role.Tree -> "tree"
            Role.TreeItem -> "treeitem"
            Role.TabList -> "tablist"
        }
    }
}

/**
 * The layer over the canvas: as large as the canvas and where it is, taking no pointer events,
 * holding first the button that turns it on, which only a screen reader finds, then the nodes.
 */
private fun jsSemanticsLayer(canvas: JsAny, enableLabel: String): JsAny = js(
    """(() => {
        const layer = document.createElement('div');
        layer.setAttribute('data-kpui-semantics', '');
        Object.assign(layer.style, {
            position: 'absolute', left: '0px', top: '0px', width: '0px', height: '0px',
            overflow: 'hidden', pointerEvents: 'none', color: 'transparent', background: 'transparent',
            font: '12px sans-serif', zIndex: '1',
        });
        const enable = document.createElement('button');
        enable.textContent = enableLabel;
        enable.setAttribute('data-kpui-enable', '');
        Object.assign(enable.style, {
            position: 'absolute', left: '0px', top: '0px', width: '1px', height: '1px', padding: '0',
            border: '0', margin: '0', overflow: 'hidden', clipPath: 'inset(50%)', whiteSpace: 'nowrap',
            pointerEvents: 'none',
        });
        layer.appendChild(enable);
        const nodes = document.createElement('div');
        Object.assign(nodes.style, { position: 'absolute', left: '0px', top: '0px', width: '100%', height: '100%' });
        layer.appendChild(nodes);
        canvas.parentElement.insertBefore(layer, canvas.nextSibling);
        return layer;
    })()""",
)

private fun jsPlaceLayer(canvas: JsAny, layer: JsAny) {
    js(
        """{
            const left = (canvas.offsetLeft + canvas.clientLeft) + 'px';
            const top = (canvas.offsetTop + canvas.clientTop) + 'px';
            const width = canvas.clientWidth + 'px';
            const height = canvas.clientHeight + 'px';
            const s = layer.style;
            if (s.left !== left) s.left = left;
            if (s.top !== top) s.top = top;
            if (s.width !== width) s.width = width;
            if (s.height !== height) s.height = height;
        }""",
    )
}

private fun jsNodesOf(layer: JsAny): JsAny = js("layer.lastElementChild")

/**
 * Has [text] said through a hidden ARIA live region, made on first use after the button that
 * turns the layer on (the nodes stay last). A text said twice in a row is changed by a space, or
 * the browser would not say it again; it is taken out after a while, so that it is not found
 * when the user reads the page.
 */
private fun jsAnnounce(layer: JsAny, text: String, assertive: Boolean) {
    js(
        """{
        const kind = assertive ? 'assertive' : 'polite';
        let region = layer.querySelector('[data-kpui-live=' + kind + ']');
        if (!region) {
            region = document.createElement('div');
            region.setAttribute('data-kpui-live', kind);
            region.setAttribute('aria-live', kind);
            region.setAttribute('aria-atomic', 'true');
            if (assertive) region.setAttribute('role', 'alert');
            Object.assign(region.style, {
                position: 'absolute', width: '1px', height: '1px', overflow: 'hidden', clipPath: 'inset(50%)',
                whiteSpace: 'nowrap',
            });
            layer.insertBefore(region, layer.firstElementChild.nextSibling);
        }
        const said = region.textContent === text ? text + ' ' : text;
        // A region the page just made is not listened to yet: the text comes a moment later.
        setTimeout(() => { region.textContent = said; }, 50);
        clearTimeout(region.kpuiClear);
        region.kpuiClear = setTimeout(() => { region.textContent = ''; }, 7000);
    }""",
    )
}

/** Shows the button that turns the layer on, or takes it out of the reading order (`hidden`). */
private fun jsShowEnableButton(layer: JsAny, show: Boolean) {
    js("layer.firstElementChild.hidden = !show")
}

/** Clicks, focus and keys from the layer's elements; a screen reader's are clicks and focus. */
private fun jsAttachSemantics(
    layer: JsAny,
    onEnable: () -> Unit,
    onClick: (Int) -> Unit,
    onFocus: (Int) -> Unit,
    onKey: (Boolean, String, String, Int, Boolean) -> Boolean,
) {
    js(
        """{
        const mods = e => (e.ctrlKey ? 1 : 0) | (e.shiftKey ? 2 : 0) | (e.altKey ? 4 : 0) | (e.metaKey ? 8 : 0);
        const nodeOf = e => {
            const element = e.target.closest ? e.target.closest('[data-kpui-node]') : null;
            return element && layer.contains(element) ? Number(element.getAttribute('data-kpui-node')) : -1;
        };
        const click = e => {
            if (e.target.hasAttribute && e.target.hasAttribute('data-kpui-enable')) {
                e.preventDefault();
                onEnable();
                return;
            }
            const id = nodeOf(e);
            if (id >= 0) { e.preventDefault(); onClick(id); }
        };
        const focus = e => { const id = nodeOf(e); if (id >= 0) onFocus(id); };
        const key = down => e => { if (onKey(down, e.code, e.key, mods(e), e.repeat)) e.preventDefault(); };
        // A screen reader that moves to an element out of view scrolls the layer to it: the
        // layer stays put, and the window scrolls its content instead (focusing it does).
        const scroll = () => { if (layer.scrollTop || layer.scrollLeft) { layer.scrollTop = 0; layer.scrollLeft = 0; } };
        const keyDown = key(true);
        const keyUp = key(false);
        layer.addEventListener('click', click);
        layer.addEventListener('focusin', focus);
        layer.addEventListener('keydown', keyDown);
        layer.addEventListener('keyup', keyUp);
        layer.addEventListener('scroll', scroll);
        layer.kpuiDetach = () => {
            layer.removeEventListener('click', click);
            layer.removeEventListener('focusin', focus);
            layer.removeEventListener('keydown', keyDown);
            layer.removeEventListener('keyup', keyUp);
            layer.removeEventListener('scroll', scroll);
            layer.remove();
        };
    }""",
    )
}

private fun jsDetachSemantics(layer: JsAny) { js("{ if (layer.kpuiDetach) layer.kpuiDetach(); }") }

private fun jsCreateNode(id: Int): JsAny = js(
    """(() => {
        const element = document.createElement('div');
        element.setAttribute('data-kpui-node', String(id));
        Object.assign(element.style, { position: 'absolute', margin: '0', padding: '0', outline: 'none', overflow: 'visible', whiteSpace: 'pre-wrap' });
        return element;
    })()""",
)

/** Puts [child] at [index] among [parent]'s children, without moving it when it is there already: a moved element loses the focus. */
private fun jsPutChild(parent: JsAny, child: JsAny, index: Int) {
    js(
        """{
            const at = parent.children[index];
            if (at !== child) parent.insertBefore(child, at || null);
        }""",
    )
}

/** Removes [parent]'s children after the first [count]. */
private fun jsTrimChildren(parent: JsAny, count: Int) {
    js("{ while (parent.children.length > count) parent.lastElementChild.remove(); }")
}

private fun jsRemove(element: JsAny) { js("element.remove()") }

private fun jsPlace(element: JsAny, x: Double, y: Double, width: Double, height: Double) {
    js(
        """{
            const s = element.style;
            s.left = x + 'px'; s.top = y + 'px'; s.width = width + 'px'; s.height = height + 'px';
        }""",
    )
}

private fun jsDescribe(
    element: JsAny,
    role: String,
    label: String,
    content: String,
    valueText: String,
    hasRange: Boolean,
    now: Double,
    min: Double,
    max: Double,
    checked: String,
    selected: String,
    expanded: String,
    level: Int,
    disabled: Boolean,
    focusable: Boolean,
    multiline: Boolean,
    readOnly: Boolean,
) {
    js(
        """{
            const set = (name, value) => {
                if (value === '' || value === null) { if (element.hasAttribute(name)) element.removeAttribute(name); }
                else if (element.getAttribute(name) !== value) element.setAttribute(name, value);
            };
            set('role', role);
            set('aria-label', label);
            set('aria-valuetext', valueText);
            set('aria-valuenow', hasRange ? String(now) : '');
            set('aria-valuemin', hasRange ? String(min) : '');
            set('aria-valuemax', hasRange ? String(max) : '');
            set('aria-checked', checked);
            set('aria-selected', selected);
            set('aria-expanded', expanded);
            set('aria-level', level > 0 ? String(level) : '');
            set('aria-disabled', disabled ? 'true' : '');
            set('aria-multiline', multiline ? 'true' : '');
            set('aria-readonly', readOnly ? 'true' : '');
            set('tabindex', focusable ? '-1' : '');
            // Text of its own goes before the children's elements, as one text node.
            const first = element.firstChild;
            if (content) {
                if (first && first.nodeType === 3) { if (first.data !== content) first.data = content; }
                else element.insertBefore(document.createTextNode(content), first);
            } else if (first && first.nodeType === 3) {
                first.remove();
            }
        }""",
    )
}

private fun jsSetAriaHidden(element: JsAny, hidden: Boolean) {
    js("{ if (hidden) element.setAttribute('aria-hidden', 'true'); else element.removeAttribute('aria-hidden'); }")
}

private fun jsSetLabel(element: JsAny, label: String) {
    js("{ if (element.getAttribute('aria-label') !== label) element.setAttribute('aria-label', label); }")
}

private fun jsActiveElement(): JsAny? = js("document.activeElement")

private fun jsContains(parent: JsAny, child: JsAny): Boolean = js("parent.contains(child)")

private fun jsFocusElement(element: JsAny) { js("element.focus({ preventScroll: true })") }

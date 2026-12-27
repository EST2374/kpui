package dev.kpui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Something a test found in the frame a window painted last: an element that takes input, or a
 * line of text that was drawn. [Window.find] lists them.
 */
class Found internal constructor(
    /** The element's id, the chain of keys from the root; `null` for a text. */
    val id: ElementId?,
    /** The text that was drawn, one line of it; `null` for an element. */
    val text: String?,
    /**
     * Where it was painted, in logical pixels of the window. For a text, the line's advance and
     * one font size from above the baseline, which is close to the box of its letters. For
     * what is painted turned ([rotate]), the upright box around it.
     */
    val bounds: Rect,
    /** The part of [bounds] that no clip cut away; empty when it is scrolled out of view. */
    val visibleBounds: Rect,
    /** Whether [key] is one that `id(...)` gave, not an index among siblings. */
    internal val hasGivenKey: Boolean = false,
    /** Which stretches of which texts, as they were given, a line shows. */
    internal val stretches: List<Stretch> = emptyList(),
) {
    /** The key given to `id(...)` for an element, else its index among its siblings. */
    val key: Any? get() = id?.key

    /** Whether any of it is on the screen. */
    val isVisible: Boolean get() = visibleBounds.width > 0f && visibleBounds.height > 0f

    /** Where a click lands on it: the middle of its visible part. */
    val center: Point get() = (if (isVisible) visibleBounds else bounds).center

    override fun toString(): String {
        val what = if (text != null) "text \"$text\"" else "element $id"
        val b = bounds
        return "$what at (${b.x}, ${b.y}) ${b.width}×${b.height}" + if (isVisible) "" else ", not visible"
    }
}

/**
 * What this window painted in its last frame that [predicate] accepts: first the elements that
 * take input (handlers, focus, scrolling, hover styles), in the order they were painted, so the
 * topmost last; then the lines of text. Popovers come after the tree, as they are painted; one
 * that closed and is on its way out ([PopoverMotion]) is not among them.
 *
 * A test finds what it would click on by what it shows, instead of by coordinates:
 *
 * ```
 * window.find { it.text?.startsWith("Row ") == true }.size
 * window.click(window.find { it.key == "send" }.single())
 * ```
 *
 * An element that takes no input is not among them, whatever its `id`: an empty list for a key
 * can mean that. [boundsOf] says so. Nor is one that [Div.inert] took out of input; its texts are.
 *
 * It looks at the frame as it was drawn: call it after a frame, and draw one after input that
 * changes what is shown (`HeadlessWindow` does that for its own lookups).
 */
fun Window.find(predicate: (Found) -> Boolean = { true }): List<Found> {
    val found = ArrayList<Found>()
    val boxes = hitboxes
    for (i in 0 until boxes.size) {
        // A stretch of a text that takes clicks has a box on every line it is on: one thing to
        // a test, found where it starts.
        if (i > 0 && boxes.ids[i] === boxes.ids[i - 1]) continue
        if (boxes.isInert(i)) continue
        val given = boxes.elements[i]!!.explicitKey != null
        // Where it is drawn: an element painted turned is found by the upright box around it.
        val item = Found(boxes.ids[i]!!, null, boxes.windowBounds(i), boxes.windowVisibleBounds(i), given)
        if (predicate(item)) found.add(item)
    }
    for (item in texts()) if (predicate(item)) found.add(item)
    return found
}

/**
 * What [find] finds inside the element that was given `id(within)`, itself not among it, for
 * what is on the screen several times: the "3" of a table's rows, not that of its page number.
 *
 * ```
 * window.find(within = "rows") { it.text == "3" }.single()
 * ```
 *
 * Elements are those further down its tree; of the texts, those whose middle is drawn in the
 * part of it that shows. The element needs a hitbox, as for [boundsOf], which this fails like.
 */
fun Window.find(within: Any, predicate: (Found) -> Boolean = { true }): List<Found> {
    val container = onlyElement(within)
    return find { it.isIn(container) && predicate(it) }
}

private fun Found.isIn(container: Found): Boolean {
    var ancestor = (id ?: return container.visibleBounds.contains(center)).parent
    while (ancestor != null) {
        if (ancestor == container.id) return true
        ancestor = ancestor.parent
    }
    return false
}

private fun Window.texts(): List<Found> = texts(scene, Rect(0f, 0f, width, height), leavingOpsStart, leavingOpsEnd)

/**
 * The bounds of the element that was given `id(key)` and takes input, as the last frame painted
 * it. Fails, naming what there is, when no such element is visible or several are: a test should
 * not go on with a guess.
 */
fun Window.boundsOf(key: Any): Rect = onlyElement(key).bounds

/** Clicks the middle of the visible part of the element that was given `id(key)`; see [boundsOf]. */
fun Window.click(key: Any) = click(onlyElement(key))

/**
 * Clicks the middle of the line of text that reads exactly [text], as a user clicks a label:
 * the element under it gets the click, a button around the label for instance. A label that
 * wraps is found by all of its text, and clicked in its middle. Fails, naming the texts there
 * are, when none or several such lines are visible. With [within] it looks only inside the
 * element that was given that `id`, as [find] does.
 */
fun Window.clickText(text: String, within: Any? = null) = click(onlyText(text, within))

/** Moves the pointer onto the line of text that reads exactly [text], for hover styles and tooltips. */
fun Window.hoverText(text: String) {
    val at = onlyText(text).center
    mouseMove(at.x, at.y)
}

/**
 * Whether a visible text in the last frame contains [text]. A text that wraps is searched as
 * it was written, across its lines, as far as they show; one that ends in an ellipsis up to
 * there.
 */
fun Window.shows(text: String): Boolean =
    texts().filter { it.isVisible }.let { lines -> (lines + wrapped(lines)).any { it.text!!.contains(text) } }

/**
 * Scrolls the containers around the element that was given `id(key)` so that it shows, as
 * [Window.scrollIntoView] does; it takes effect with the next frame. Fails when there is none.
 */
fun Window.scrollTo(key: Any) {
    var index = -1
    for (i in 0 until hitboxes.size) if (hitboxes.elements[i]!!.explicitKey == key) index = i
    if (index < 0) onlyElement(key)
    scrollIntoView(hitboxes.ids[index]!!)
}

/** Clicks the middle of what [found] is. */
fun Window.click(found: Found) {
    val at = found.center
    click(at.x, at.y)
}

/**
 * Drags files of another program over the middle of the visible part of the element that was
 * given `id(key)`, without letting go; see [Window.dragFiles]. Whether an element would take them.
 */
fun Window.dragFiles(key: Any): Boolean {
    val at = onlyElement(key).center
    return dragFiles(at.x, at.y)
}

/**
 * Lets go of files, dragged out of another program, over the middle of the visible part of the
 * element that was given `id(key)`; see [Window.dropFiles]. Whether an element took them. [files]
 * are what the element can read ([FileDropEvent.files]); a drop in a browser has only those.
 */
fun Window.dropFiles(key: Any, vararg paths: String, files: List<PickedFile> = emptyList()): Boolean {
    val at = onlyElement(key).center
    return dropFiles(at.x, at.y, paths.asList(), files = files)
}

/** Presses and releases the primary button at ([x], [y]), in logical pixels: a click. */
fun Window.click(x: Float, y: Float) {
    mouseDown(x, y)
    mouseUp(x, y)
}

// An index among siblings is a key too, but not one a test gave: `click(2)` means `id(2)`.
private fun Window.elementsWithKey(key: Any): List<Found> =
    find { it.hasGivenKey && it.isVisible && it.key == key }

/**
 * The elements shown in the last frame that were given `id(key)`, whether they take input or
 * not. Only an element that takes input has a hitbox, and with it bounds a lookup can trust: a
 * cached view is painted from its picture, without its elements, so theirs may be old. This
 * names the others in the error of a lookup that found none (FEEDBACK.md, apps 114).
 */
private fun Window.shownWithoutHitbox(key: Any): Boolean {
    fun walk(element: Element): Boolean = when (element) {
        // Painted after the tree, and walked there, from lookupRoots.
        is Popover -> false
        is ViewElement -> element.shownContent?.let { walk(it) } ?: false
        is Div -> element.isLaidOut && element.node.style.display != Display.None &&
            (element.explicitKey == key || element.children.any { walk(it) })
        else -> false
    }
    return lookupRoots.any { walk(it) }
}

private fun Window.onlyElement(key: Any): Found {
    val candidates = elementsWithKey(key)
    if (candidates.isEmpty()) unseen(key)?.let { throw NoSuchElementException("The element with id \"$key\" $it") }
    if (candidates.isEmpty() && shownWithoutHitbox(key)) {
        throw NoSuchElementException(
            "The element with id \"$key\" takes no input, so lookups do not see it: only elements " +
                "with a handler, focus, scrolling or a hover style have a hitbox. Give it a handler, " +
                "find it by what it shows (shows(...), clickText(...)), or give the id to an element " +
                "inside it that takes input.",
        )
    }
    return only(candidates, "element with id \"$key\"") { elementKeys() }
}

/** Why the element that was given `id(key)` and has a hitbox cannot be seen, or `null` where there is none. */
private fun Window.unseen(key: Any): String? {
    val boxes = hitboxes
    var hidden = -1
    for (i in 0 until boxes.size) if (boxes.elements[i]!!.explicitKey == key) hidden = i
    if (hidden < 0) return null
    if (boxes.isInert(hidden)) return "is inert, or inside something that is (Div.inert): it is drawn, but takes no input."
    val box = boxes.windowBounds(hidden)
    val place = "at (${box.x}, ${box.y})"
    if (box.width <= 0f || box.height <= 0f) {
        return "takes input, but is laid out ${box.width}×${box.height} $place, so nothing of it shows. " +
            "Look at the sizes around it: flex1() in a parent whose size comes from its content leaves no room."
    }
    // The nearest element around it whose own box it lies outside of has scrolled or clipped it away.
    var around = boxes.parents[hidden]
    while (around >= 0 && !intersect(box, boxes.windowBounds(around)).isEmpty) around = boxes.parents[around]
    val by = if (around >= 0) "outside of the element ${boxes.ids[around]} around it" else "outside of what the window or a clip around it shows"
    return "takes input, but lies $place, ${box.width}×${box.height}, $by. Scroll it into view first."
}

internal fun Window.onlyText(text: String, within: Any? = null): Found {
    val container = within?.let { onlyElement(it) }
    fun List<Found>.there() = filter { it.isVisible && (container == null || it.isIn(container)) }
    val lines = texts().there()
    val same = lines.filter { it.text == text }.ifEmpty { wrapped(texts()).there().filter { it.text == text } }
    val where = if (within == null) "" else " in \"$within\""
    return only(same, "text \"$text\"$where") { lines.map { "\"${it.text}\"" } }
}

private fun Window.elementKeys(): List<String> = find { it.hasGivenKey && it.isVisible }.map { "\"${it.key}\"" }

private inline fun only(candidates: List<Found>, what: String, available: () -> List<String>): Found {
    if (candidates.size == 1) return candidates[0]
    if (candidates.isEmpty()) {
        val there = available().distinct()
        throw NoSuchElementException(
            "No visible $what in the last frame. " +
                if (there.isEmpty()) "There is none at all." else "There are: ${there.joinToString(", ").take(600)}",
        )
    }
    throw IllegalStateException(
        "${candidates.size} matches for $what in the last frame: ${candidates.joinToString("; ")}. " +
            "Tell them apart with Window.find { } and click the one you mean.",
    )
}

/** The characters of [text] from [start] up to [end], drawn on one line. */
internal class Stretch(val text: String, var start: Int, var end: Int)

/**
 * The texts that take several of the visible [lines], each put together again: as it was given,
 * with the spaces at which it wrapped, from the first character that shows to the last, and the
 * box around its lines.
 */
private fun wrapped(lines: List<Found>): List<Found> {
    val found = ArrayList<Found>()
    var whole: Stretch? = null
    var count = 0
    var bounds = Rect.Zero
    var visible = Rect.Zero
    fun flush() {
        val done = whole
        if (done != null && count > 1) found.add(Found(null, done.text.substring(done.start, done.end), bounds, visible))
        whole = null
    }
    for (line in lines) {
        if (!line.isVisible) continue
        for (stretch in line.stretches) {
            val current = whole
            // The same string again from its start is another element that shows it too.
            if (current != null && current.text === stretch.text && stretch.start >= current.end) {
                current.end = stretch.end
                count++
                bounds = around(bounds, line.bounds)
                visible = around(visible, line.visibleBounds)
            } else {
                flush()
                whole = Stretch(stretch.text, stretch.start, stretch.end)
                count = 1
                bounds = line.bounds
                visible = line.visibleBounds
            }
        }
    }
    flush()
    return found
}

/**
 * The lines of text in [scene], each made of the glyph runs drawn next to each other on one
 * baseline (a line in two fonts or two directions is several runs), with the part of each that
 * the clips in effect leave visible.
 */
private fun texts(scene: Scene, window: Rect, skipFrom: Int, skipTo: Int): List<Found> {
    val found = ArrayList<Found>()
    val clips = ArrayList<Rect>()
    clips.add(window)
    // The turned layers that are open, five numbers each: the point it turns around, the cosine
    // and the sine of its angle, and which clip was around it. And of every open layer, whether
    // it is a turned one.
    val turns = ArrayList<FloatArray>()
    val layers = ArrayList<Boolean>()
    var text: StringBuilder? = null
    var stretches = ArrayList<Stretch>()
    var left = 0f
    var right = 0f
    var baseline = 0f
    var size = 0f
    var clip = window

    // The upright box around [rect] once the open turns are applied, innermost first; with
    // [clipped], each time cut by the clip around the turn.
    fun inWindow(rect: Rect, clipped: Boolean): Rect {
        var box = rect
        for (k in turns.indices.reversed()) {
            val turn = turns[k]
            val cx = box.x + box.width / 2f - turn[0]
            val cy = box.y + box.height / 2f - turn[1]
            val reachX = (box.width * abs(turn[2]) + box.height * abs(turn[3])) / 2f
            val reachY = (box.width * abs(turn[3]) + box.height * abs(turn[2])) / 2f
            val middleX = turn[0] + cx * turn[2] - cy * turn[3]
            val middleY = turn[1] + cx * turn[3] + cy * turn[2]
            box = Rect(middleX - reachX, middleY - reachY, 2f * reachX, 2f * reachY)
            if (clipped) box = intersect(box, clips[turn[4].toInt()])
        }
        return box
    }

    fun add(line: String, bounds: Rect, clip: Rect, stretches: List<Stretch> = emptyList()) {
        if (turns.isEmpty()) {
            found.add(Found(null, line, bounds, intersect(bounds, clip), stretches = stretches))
        } else {
            val visible = inWindow(intersect(bounds, clip), clipped = true)
            found.add(Found(null, line, inWindow(bounds, clipped = false), visible, stretches = stretches))
        }
    }

    fun flush() {
        val line = text ?: return
        add(line.toString(), Rect(left, baseline - size, right - left, size * 1.25f), clip, stretches)
        text = null
        stretches = ArrayList()
    }

    fun stretch(run: GlyphRun) {
        val last = stretches.lastOrNull()
        if (last != null && last.text === run.text) {
            // Runs come as they are drawn, left to right, which is not always as they are read.
            last.start = min(last.start, run.start)
            last.end = max(last.end, run.end)
        } else {
            stretches.add(Stretch(run.text, run.start, run.end))
        }
    }

    val ops = scene.ops
    for (index in ops.indices) {
        // A popover on its way out is a picture of what was there: nothing a test could click.
        if (index in skipFrom until skipTo) continue
        when (val op = ops[index]) {
            is DrawOp.Glyphs -> {
                val run = op.run
                val current = text
                // The next run of the same line starts where this one ended, on the same baseline.
                if (current != null && abs(op.y - baseline) < 0.5f && abs(op.x - right) < 1f && clip == clips.last()) {
                    current.append(op.text)
                    right = op.x + run.advance
                    size = max(size, run.size)
                } else {
                    flush()
                    text = StringBuilder(op.text)
                    left = op.x
                    right = op.x + run.advance
                    baseline = op.y
                    size = run.size
                    clip = clips.last()
                }
                stretch(run)
            }
            is DrawOp.Text -> {
                flush()
                val layout = op.layout
                add(layout.text, Rect(op.x, op.y, layout.width, layout.height), clips.last())
            }
            is DrawOp.PushClip -> {
                flush()
                clips.add(intersect(op.bounds, clips.last()))
            }
            is DrawOp.PopClip -> {
                flush()
                if (clips.size > 1) clips.removeAt(clips.lastIndex)
            }
            is DrawOp.PushLayer -> {
                // A layer that is not turned leaves everything where it is.
                val turned = op.rotation != 0f
                layers.add(turned)
                if (turned) {
                    flush()
                    val radians = op.rotation * (PI / 180.0)
                    turns.add(floatArrayOf(op.originX, op.originY, cos(radians).toFloat(), sin(radians).toFloat(), (clips.size - 1).toFloat()))
                    // In a turned layer the clips begin anew: those around it lie as the window does.
                    clips.add(EVERYWHERE)
                }
            }
            is DrawOp.PopLayer -> if (layers.removeLastOrNull() == true) {
                flush()
                val turn = turns.removeAt(turns.lastIndex)
                while (clips.size > turn[4].toInt() + 1) clips.removeAt(clips.lastIndex)
            }
            else -> {}
        }
    }
    flush()
    return found
}

/** The smallest box that holds both. */
private fun around(a: Rect, b: Rect): Rect {
    val x = min(a.x, b.x)
    val y = min(a.y, b.y)
    return Rect(x, y, max(a.right, b.right) - x, max(a.bottom, b.bottom) - y)
}

private val EVERYWHERE = Rect(-1e9f, -1e9f, 2e9f, 2e9f)

private fun intersect(a: Rect, b: Rect): Rect {
    val x = max(a.x, b.x)
    val y = max(a.y, b.y)
    return Rect(x, y, max(0f, min(a.right, b.right) - x), max(0f, min(a.bottom, b.bottom) - y))
}

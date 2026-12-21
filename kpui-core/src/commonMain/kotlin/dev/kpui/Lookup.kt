package dev.kpui

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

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
     * one font size from above the baseline, which is close to the box of its letters.
     */
    val bounds: Rect,
    /** The part of [bounds] that no clip cut away; empty when it is scrolled out of view. */
    val visibleBounds: Rect,
    /** Whether [key] is one that `id(...)` gave, not an index among siblings. */
    internal val hasGivenKey: Boolean = false,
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
        val given = boxes.elements[i]!!.explicitKey != null
        val item = Found(boxes.ids[i]!!, null, boxes.bounds(i), boxes.visibleBounds(i), given)
        if (predicate(item)) found.add(item)
    }
    for (item in texts(scene, Rect(0f, 0f, width, height), leavingOpsStart, leavingOpsEnd)) if (predicate(item)) found.add(item)
    return found
}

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
 * the element under it gets the click, a button around the label for instance. Fails, naming
 * the texts there are, when none or several such lines are visible.
 */
fun Window.clickText(text: String) = click(onlyText(text))

/** Moves the pointer onto the line of text that reads exactly [text], for hover styles and tooltips. */
fun Window.hoverText(text: String) {
    val at = onlyText(text).center
    mouseMove(at.x, at.y)
}

/** Whether a visible line of text in the last frame contains [text]. */
fun Window.shows(text: String): Boolean = find { it.isVisible && it.text?.contains(text) == true }.isNotEmpty()

/** Clicks the middle of what [found] is. */
fun Window.click(found: Found) {
    val at = found.center
    click(at.x, at.y)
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

private fun Window.onlyText(text: String): Found =
    only(find { it.text == text && it.isVisible }, "text \"$text\"") { find { it.text != null && it.isVisible }.map { "\"${it.text}\"" } }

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

/**
 * The lines of text in [scene], each made of the glyph runs drawn next to each other on one
 * baseline (a line in two fonts or two directions is several runs), with the part of each that
 * the clips in effect leave visible.
 */
private fun texts(scene: Scene, window: Rect, skipFrom: Int, skipTo: Int): List<Found> {
    val found = ArrayList<Found>()
    val clips = ArrayList<Rect>()
    clips.add(window)
    var text: StringBuilder? = null
    var left = 0f
    var right = 0f
    var baseline = 0f
    var size = 0f
    var clip = window

    fun flush() {
        val line = text ?: return
        val bounds = Rect(left, baseline - size, right - left, size * 1.25f)
        found.add(Found(null, line.toString(), bounds, intersect(bounds, clip)))
        text = null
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
            }
            is DrawOp.Text -> {
                flush()
                val layout = op.layout
                val bounds = Rect(op.x, op.y, layout.width, layout.height)
                found.add(Found(null, layout.text, bounds, intersect(bounds, clips.last())))
            }
            is DrawOp.PushClip -> {
                flush()
                clips.add(intersect(op.bounds, clips.last()))
            }
            is DrawOp.PopClip -> {
                flush()
                if (clips.size > 1) clips.removeAt(clips.lastIndex)
            }
            else -> {}
        }
    }
    flush()
    return found
}

private fun intersect(a: Rect, b: Rect): Rect {
    val x = max(a.x, b.x)
    val y = max(a.y, b.y)
    return Rect(x, y, max(0f, min(a.right, b.right) - x), max(0f, min(a.bottom, b.bottom) - y))
}

package dev.kpui

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Sizes a leaf node from its content. `known*` is a definite content-box size or `null`;
 * `available*` is the space on offer: a finite width to wrap at, `0` to ask for the
 * min-content size, or [Float.POSITIVE_INFINITY] to ask for the max-content size.
 */
fun interface MeasureFunction {
    fun measure(knownWidth: Float?, knownHeight: Float?, availableWidth: Float, availableHeight: Float): Size
}

/**
 * The first baseline of a leaf node's content, for [Align.Baseline]: the distance from the top of
 * its content box (inside padding and border) to the line its first glyphs stand on, when the
 * content box is [width] by [height]. NaN when the content has no baseline.
 */
fun interface BaselineFunction {
    fun baseline(width: Float, height: Float): Float
}

/**
 * A leaf's content that is measured from plain numbers: a size that is not known is NaN, and the
 * answer is the width and the height in one number ([packSize]). What a page has thousands of,
 * its texts, measures so: as a [MeasureFunction] each question made an object for every size
 * that is known and one for the answer, and a new text is asked three times. One object does
 * for the measuring and the baseline of an element.
 */
internal abstract class LeafMeasure : MeasureFunction, BaselineFunction {
    abstract fun measurePacked(knownWidth: Float, knownHeight: Float, availableWidth: Float, availableHeight: Float): Long

    final override fun measure(knownWidth: Float?, knownHeight: Float?, availableWidth: Float, availableHeight: Float): Size {
        val size = measurePacked(knownWidth ?: Float.NaN, knownHeight ?: Float.NaN, availableWidth, availableHeight)
        return Size(packedWidth(size), packedHeight(size))
    }
}

/** A width and a height in one number, which a function can return without making an object. */
internal fun packSize(width: Float, height: Float): Long =
    (width.toRawBits().toLong() shl 32) or (height.toRawBits().toLong() and 0xFFFFFFFFL)

internal fun packedWidth(size: Long): Float = Float.fromBits((size ushr 32).toInt())

internal fun packedHeight(size: Long): Float = Float.fromBits(size.toInt())

/**
 * One box in the layout tree. Elements create these, [Layout.compute] fills in the geometry.
 * Positions are relative to the parent's border box.
 */
class LayoutNode(
    val style: Style,
    val children: List<LayoutNode> = emptyList(),
    val measure: MeasureFunction? = null,
) {
    var x = 0f
    var y = 0f
    var width = 0f
    var height = 0f

    /** Extent the children would need without clipping; larger than the box when content overflows. */
    var contentWidth = 0f
    var contentHeight = 0f

    /**
     * Where the content of a leaf (a node with [measure]) has its first baseline, for
     * [Align.Baseline]; `null` for content without one, such as an image. A container takes its
     * baseline from its children.
     */
    var baseline: BaselineFunction? = null

    /**
     * Whether the box runs from the right ([TextDirection.Rtl]): its children are laid out as
     * from the left and then mirrored inside it, so a row fills from the right, `justifyStart`
     * and `itemsStart` mean the right side, a grid's first column is the rightmost, and the
     * left and right of its children's margins and insets swap. Its own paddings and borders
     * are those of the mirror image too; its element paints them so.
     */
    var rtl = false

    // Answers to earlier measurements, nine numbers each: the bits of the six arguments of the
    // question (unknown ones as NaN) and of the resulting width and height, and the layout pass
    // that asked the question last.
    internal var measured: IntArray? = null
    internal var measuredCount = 0

    /** The layout pass that looked into [measured] last, see [Layout.compute]. */
    internal var cachePass = 0

    // The question of the last final layout pass; `width` and `height` are its answer. A node
    // that a cached view keeps across frames is usually asked the same again, and then its
    // subtree stays as it is. Unknown arguments are stored as NaN.
    internal var laidOut = false
    internal var performedKnownW = 0f
    internal var performedKnownH = 0f
    internal var performedAvailW = 0f
    internal var performedAvailH = 0f
    internal var performedParentW = 0f
    internal var performedParentH = 0f

    /**
     * How many final layout passes ran on this node. A cached view compares it with the count
     * at the time it painted to know whether the geometry below this node is still the same.
     */
    internal var layoutPass = 0

    /**
     * The node whose children list this one is in, as of the last time it was put there. The
     * way up from a container whose child changed size, see [Layout.compute].
     */
    internal var parent: LayoutNode? = null

    init {
        for (i in children.indices) children[i].parent = this
    }

    /**
     * Forgets what layout worked out for this node, because its children or something they
     * depend on changed. An element that keeps its node while its view is not rendered again
     * calls this instead of making a new node.
     */
    internal fun invalidateLayout() {
        laidOut = false
        measuredCount = 0
    }
}

/**
 * Children of kept containers that got a node of their own in place of the one laid out
 * before: the container is left as it is if the new node answers every question the old one
 * was asked in the same way (see [LayoutEngine.compute]). Kept by a window and filled while
 * its elements are laid out, so that a frame records them without allocating.
 */
internal class ReplacedNodes {
    var size = 0
        private set
    private var containers = arrayOfNulls<LayoutNode>(8)
    private var olds = arrayOfNulls<LayoutNode>(8)
    private var indices = IntArray(8)

    fun add(container: LayoutNode, index: Int, old: LayoutNode) {
        if (size == indices.size) {
            containers = containers.copyOf(size * 2)
            olds = olds.copyOf(size * 2)
            indices = indices.copyOf(size * 2)
        }
        containers[size] = container
        olds[size] = old
        indices[size] = index
        size++
    }

    fun container(i: Int): LayoutNode = containers[i]!!
    fun old(i: Int): LayoutNode = olds[i]!!
    fun index(i: Int): Int = indices[i]

    fun clear() {
        containers.fill(null, 0, size)
        olds.fill(null, 0, size)
        size = 0
    }
}

/**
 * A flexbox layout engine covering the subset GPUI apps use: block and flex containers, rows and
 * columns, wrapping, grow/shrink/basis, gaps, alignment, min/max sizes, percentages, absolute
 * positioning and scroll containers, and grids with fixed, `fr`, `auto` and `minmax` tracks,
 * spans and placed children. Sizes follow the border-box model.
 */
object Layout {
    // Numbers the layout passes. A number only has to differ from that of the pass before on
    // the same tree, so two threads laying out different trees at once do no harm.
    internal var passes = 0

    /** Sizes and positions [root] and everything below it for a space of [width] by [height]. */
    fun compute(root: LayoutNode, width: Float, height: Float) = LayoutEngine().compute(root, width, height)
}

/** Working data of one flex item while its container is laid out. Unknown lengths are NaN. */
private class Item {
    var node: LayoutNode? = null
    var base = 0f
    var hypothetical = 0f
    var main = 0f
    var cross = 0f
    var minMain = Float.NaN
    var maxMain = Float.NaN
    var minCross = Float.NaN
    var maxCross = Float.NaN
    var effectiveMin = Float.NaN
    var marginMainStart = 0f
    var marginMainEnd = 0f
    var marginCrossStart = 0f
    var marginCrossEnd = 0f
    // Which margins are `auto`; their numbers above are 0 then.
    var autoMainStart = false
    var autoMainEnd = false
    var autoCrossStart = false
    var autoCrossEnd = false
    val autoCross get() = autoCrossStart || autoCrossEnd
    val autoMain get() = autoMainStart || autoMainEnd
    var specCross = Float.NaN
    var knownCross = Float.NaN
    var align = Align.Stretch
    var stretch = false
    /** For [Align.Baseline] in a row: the first baseline from the top of the item's border box. */
    var baseline = 0f
    var contentBased = false
    var grow = 0f
    var shrink = 0f
    var frozen = false
    var violation = 0f
    // In a grid: the first column and row (from 0, -1 while unplaced), how many it covers, and
    // where it sits across its cell horizontally ([align] says where vertically).
    var gridCol = 0
    var gridRow = 0
    var gridColSpan = 1
    var gridRowSpan = 1
    var justify = Align.Stretch
    val marginMain get() = marginMainStart + marginMainEnd
    val marginCross get() = marginCrossStart + marginCrossEnd
}

/**
 * The algorithm behind [Layout], with the memory it works in. A [Window] keeps one, so that
 * laying out a frame allocates nothing once that memory has grown to what its tree needs.
 *
 * Inside, a length that is not known is NaN instead of `null`, and a size travels as two floats
 * packed into a `Long`: boxed numbers and small objects per node were most of what a frame
 * allocated. Flex items and lines live on two stacks; a container takes what it needs above
 * what its ancestors hold and gives it back when it is done.
 */
internal class LayoutEngine {
    private var items = arrayOfNulls<Item>(16)
    private var itemTop = 0
    private var itemsUsed = 0

    // Per line of a container: the index after its last item, its cross size, and where the
    // baselines of its baseline-aligned items line up, from the line's start (NaN for none).
    private var lineEnds = IntArray(8)
    private var lineCross = FloatArray(8)
    private var lineBaselines = FloatArray(8)
    private var lineTop = 0

    // Per column or row of a grid, on a stack like the items: its sizing functions (a fixed
    // minimum and maximum or NaN for content-sized, a flex factor or -1 for none), the base
    // size and growth limit from its content, the size it ends up with and its position.
    private var trackMin = FloatArray(16)
    private var trackMax = FloatArray(16)
    private var trackFlex = FloatArray(16)
    private var trackBase = FloatArray(16)
    private var trackLimit = FloatArray(16)
    private var trackSize = FloatArray(16)
    private var trackPos = FloatArray(16)
    private var trackTop = 0

    // Which cells of the grid being placed are taken, row by row; only needed while one grid's
    // children are placed, before any of them is measured, so grids inside it can reuse it.
    private var cells = BooleanArray(64)
    private var cellRows = 0

    // Number of the pass that is running, see [Layout.passes].
    private var pass = 0

    /**
     * The size of a device pixel in layout units: 1 / the window's scale. Baselines are lined up
     * on device pixels, as painting puts every box on them.
     */
    var pixel = 1f

    /**
     * Lays out [root] in a space of [width] by [height]. Nodes that were laid out before and are
     * asked the same again keep what they have, with everything below them.
     *
     * [replaced] lists children of such kept containers that got another node, which the
     * containers were not told about. Each new node is asked first what the old one was asked
     * by its container, and laid out where the old one was. If all its answers are the same, so
     * is everything the container worked out, and it stays as it is: one changed row of a long
     * list costs that row. If not, the container and every node above it are laid out again.
     */
    fun compute(root: LayoutNode, width: Float, height: Float, replaced: ReplacedNodes? = null) {
        pass = ++Layout.passes
        // An exception from a measure function can have left the stacks as they were.
        itemTop = 0
        lineTop = 0
        trackTop = 0
        try {
            if (replaced != null) {
                for (i in 0 until replaced.size) {
                    val container = replaced.container(i)
                    // Laid out again anyway, by an earlier change below or above it.
                    if (!container.laidOut) continue
                    val index = replaced.index(i)
                    val children = container.children
                    if (index >= children.size) continue
                    // Equal sizes say nothing about baselines, which a row aligned by them reads too.
                    if (alignsByBaseline(container, children[index]) || !answersAsBefore(children[index], replaced.old(i))) {
                        var node: LayoutNode? = container
                        while (node != null) {
                            node.invalidateLayout()
                            node = node.parent
                        }
                    }
                }
            }
            layoutNode(root, width, height, width, height, width, height, perform = true)
            root.x = 0f
            root.y = 0f
        } finally {
            // The items are kept, the nodes they pointed to belong to the frame.
            for (i in 0 until itemsUsed) items[i]?.node = null
            itemsUsed = 0
        }
    }

    /**
     * The height of [root] when it is [width] wide and as tall as its content, worked out
     * without writing any geometry: what a virtualised list asks of a row before it places it.
     * Not to be called while [compute] runs.
     */
    fun measureHeight(root: LayoutNode, width: Float): Float {
        pass = ++Layout.passes
        itemTop = 0
        lineTop = 0
        trackTop = 0
        try {
            val size = layoutNode(
                root, width, Float.NaN, width, Float.POSITIVE_INFINITY, width, Float.NaN, perform = false,
            )
            return heightOf(size)
        } finally {
            for (i in 0 until itemsUsed) items[i]?.node = null
            itemsUsed = 0
        }
    }

    /**
     * Whether [fresh], which took the place of [old] in a container, gives every answer [old]
     * gave: to the questions in its measurements, whatever pass asked them, and to the question
     * of its last final layout, which it is then laid out with, where [old] was.
     */
    private fun answersAsBefore(fresh: LayoutNode, old: LayoutNode): Boolean {
        if (!old.laidOut) return false
        // A container takes some of its children's sizes from their styles, without asking.
        if (fresh.style !== old.style && !sameOuterStyle(fresh.style, old.style)) return false
        val known = old.measured
        if (known != null) {
            for (i in 0 until old.measuredCount) {
                val at = i * MEASUREMENT
                val size = layoutNode(
                    fresh,
                    Float.fromBits(known[at]), Float.fromBits(known[at + 1]),
                    Float.fromBits(known[at + 2]), Float.fromBits(known[at + 3]),
                    Float.fromBits(known[at + 4]), Float.fromBits(known[at + 5]),
                    perform = false,
                )
                if (widthOf(size).toBits() != known[at + 6] || heightOf(size).toBits() != known[at + 7]) return false
            }
        }
        val size = layoutNode(
            fresh,
            old.performedKnownW, old.performedKnownH, old.performedAvailW, old.performedAvailH,
            old.performedParentW, old.performedParentH, perform = true,
        )
        if (widthOf(size) != old.width || heightOf(size) != old.height) return false
        fresh.x = old.x
        fresh.y = old.y
        return true
    }

    /**
     * Whether [child] of [container], or a box on the way up from it, is aligned by its
     * baseline, so that a change of its baseline can move it: a box's baseline is that of a
     * child of it.
     */
    private fun alignsByBaseline(container: LayoutNode, child: LayoutNode): Boolean {
        var node: LayoutNode? = container
        var inner = child
        while (node != null) {
            if ((inner.style.alignSelf ?: node.style.alignItems) == Align.Baseline) return true
            inner = node
            node = node.parent
        }
        return false
    }

    /** Whether [a] and [b] agree on everything a container reads from the style of a child. */
    private fun sameOuterStyle(a: Style, b: Style): Boolean =
        a.display == b.display && a.position == b.position &&
            a.left == b.left && a.top == b.top && a.right == b.right && a.bottom == b.bottom &&
            a.width == b.width && a.height == b.height && same(a.aspectRatio, b.aspectRatio) &&
            a.minWidth == b.minWidth && a.minHeight == b.minHeight &&
            a.maxWidth == b.maxWidth && a.maxHeight == b.maxHeight &&
            a.grow == b.grow && a.shrink == b.shrink && a.basis == b.basis &&
            a.alignSelf == b.alignSelf && a.justifySelf == b.justifySelf && a.margin == b.margin &&
            a.overflowX == b.overflowX && a.overflowY == b.overflowY &&
            a.gridColumnStart == b.gridColumnStart && a.gridColumnSpan == b.gridColumnSpan &&
            a.gridRowStart == b.gridRowStart && a.gridRowSpan == b.gridRowSpan

    /**
     * Called when the running pass looks into the measurements of [node] for the first time.
     * Nodes used to live for one frame; one that a cached view keeps would collect an entry for
     * every size its surroundings ever took. So what the pass before did not ask for is dropped
     * here. Nothing is ever dropped in the middle of a pass: a container asks its children the
     * same questions several times, and an answer lost in between is computed again at every
     * level of nesting.
     */
    private fun startPass(node: LayoutNode) {
        val known = node.measured
        if (known != null && node.measuredCount > KEPT_UNCHECKED) {
            val last = node.cachePass
            var kept = 0
            for (i in 0 until node.measuredCount) {
                val at = i * MEASUREMENT
                if (known[at + 8] != last) continue
                if (kept != i) known.copyInto(known, kept * MEASUREMENT, at, at + MEASUREMENT)
                kept++
            }
            node.measuredCount = kept
        }
        node.cachePass = pass
    }

    private fun same(a: Float, b: Float): Boolean = a == b || (a != a && b != b)

    /** [value] within [min] and [max], either of which may be NaN for "no limit". */
    private fun clamp(value: Float, min: Float, max: Float): Float {
        var r = value
        // Both comparisons are false for NaN, which is what "no limit" needs.
        if (r > max) r = max
        if (r < min) r = min
        return r
    }

    /** A limit on the outer size as a limit on the content box, or NaN. */
    private fun inner(outer: Float, insets: Float): Float = if (outer.isNaN()) Float.NaN else max(0f, outer - insets)

    private fun pack(width: Float, height: Float): Long = packSize(width, height)

    private fun widthOf(size: Long): Float = packedWidth(size)
    private fun heightOf(size: Long): Float = packedHeight(size)

    private fun layoutNode(
        node: LayoutNode,
        knownW: Float, knownH: Float,
        availW: Float, availH: Float,
        parentW: Float, parentH: Float,
        perform: Boolean,
    ): Long {
        if (perform) {
            // Asked before anything else, the style included: for a node kept from an earlier
            // frame, the node itself is then all that has to be fetched from memory.
            if (node.laidOut && same(knownW, node.performedKnownW) && same(knownH, node.performedKnownH) &&
                availW == node.performedAvailW && availH == node.performedAvailH &&
                same(parentW, node.performedParentW) && same(parentH, node.performedParentH)
            ) return pack(node.width, node.height)
        }
        val s = node.style
        if (s.display == Display.None) {
            if (perform) {
                node.width = 0f
                node.height = 0f
                // Laid out as far as it goes: an element that keeps the node tells by this flag
                // whether its parent has to be laid out again.
                node.laidOut = true
                node.performedKnownW = knownW
                node.performedKnownH = knownH
                node.performedAvailW = availW
                node.performedAvailH = availH
                node.performedParentW = parentW
                node.performedParentH = parentH
            }
            return 0L
        }
        if (!perform) {
            if (node.cachePass != pass) startPass(node)
            val known = node.measured
            if (known != null) {
                // `toBits` gives every NaN the same bits, so "unknown" equals "unknown".
                val kw = knownW.toBits()
                val kh = knownH.toBits()
                val aw = availW.toBits()
                val ah = availH.toBits()
                val pw = parentW.toBits()
                val ph = parentH.toBits()
                var i = 0
                val end = node.measuredCount * MEASUREMENT
                while (i < end) {
                    if (known[i] == kw && known[i + 1] == kh && known[i + 2] == aw && known[i + 3] == ah &&
                        known[i + 4] == pw && known[i + 5] == ph
                    ) {
                        known[i + 8] = pass
                        return pack(Float.fromBits(known[i + 6]), Float.fromBits(known[i + 7]))
                    }
                    i += MEASUREMENT
                }
            }
        }

        // A size or a limit below zero (`w((room - 40).px)` in a narrow window) counts as zero:
        // a box of negative size would pull what comes after it over what comes before.
        val minW = s.minWidth.resolve(parentW)
        val maxW = max(0f, s.maxWidth.resolve(parentW))
        val minH = s.minHeight.resolve(parentH)
        val maxH = max(0f, s.maxHeight.resolve(parentH))
        var w = if (!knownW.isNaN()) knownW else max(0f, clamp(s.width.resolve(parentW), minW, maxW))
        var h = if (!knownH.isNaN()) knownH else max(0f, clamp(s.height.resolve(parentH), minH, maxH))
        // One side known and a ratio given: the other follows, within its limits (NaN > 0 is false).
        val ratio = s.aspectRatio
        if (ratio > 0f) {
            if (!w.isNaN() && h.isNaN()) {
                h = max(0f, clamp(w / ratio, minH, maxH))
            } else if (w.isNaN() && !h.isNaN()) {
                w = max(0f, clamp(h * ratio, minW, maxW))
            }
        }

        val measure = node.measure
        val result = if (measure != null) {
            val padding = s.padding
            val border = s.borderWidths
            val horizontal = (padding.left + border.left) + (padding.right + border.right)
            val vertical = (padding.top + border.top) + (padding.bottom + border.bottom)
            val innerW = inner(w, horizontal)
            val innerH = inner(h, vertical)
            var aW = if (!innerW.isNaN()) innerW else max(0f, availW - horizontal)
            if (innerW.isNaN() && !maxW.isNaN()) aW = min(aW, max(0f, maxW - horizontal))
            var aH = if (!innerH.isNaN()) innerH else max(0f, availH - vertical)
            if (innerH.isNaN() && !maxH.isNaN()) aH = min(aH, max(0f, maxH - vertical))
            val contentW: Float
            val contentH: Float
            if (measure is LeafMeasure) {
                val m = measure.measurePacked(innerW, innerH, aW, aH)
                contentW = packedWidth(m)
                contentH = packedHeight(m)
            } else {
                val m = measure.measure(if (innerW.isNaN()) null else innerW, if (innerH.isNaN()) null else innerH, aW, aH)
                contentW = m.width
                contentH = m.height
            }
            pack(
                if (!w.isNaN()) w else clamp(contentW + horizontal, minW, maxW),
                if (!h.isNaN()) h else clamp(contentH + vertical, minH, maxH),
            )
        } else {
            // The container's items and lines go on the stacks above those of its ancestors.
            val itemBase = itemTop
            val lineBase = lineTop
            val trackBase = trackTop
            val size = if (s.display == Display.Grid) {
                layoutGrid(node, w, h, availW, availH, minW, maxW, minH, maxH, perform)
            } else {
                layoutContainer(node, w, h, availW, availH, minW, maxW, minH, maxH, perform)
            }
            itemTop = itemBase
            lineTop = lineBase
            trackTop = trackBase
            size
        }

        if (perform) {
            node.width = widthOf(result)
            node.height = heightOf(result)
            node.laidOut = true
            node.performedKnownW = knownW
            node.performedKnownH = knownH
            node.performedAvailW = availW
            node.performedAvailH = availH
            node.performedParentW = parentW
            node.performedParentH = parentH
            node.layoutPass++
        } else {
            // Kept for the rest of this pass whatever their number; `startPass` thins them out.
            var known = node.measured
            val at = node.measuredCount * MEASUREMENT
            if (known == null) {
                known = IntArray(2 * MEASUREMENT)
                node.measured = known
            } else if (at == known.size) {
                known = known.copyOf(known.size * 2)
                node.measured = known
            }
            known[at] = knownW.toBits()
            known[at + 1] = knownH.toBits()
            known[at + 2] = availW.toBits()
            known[at + 3] = availH.toBits()
            known[at + 4] = parentW.toBits()
            known[at + 5] = parentH.toBits()
            known[at + 6] = widthOf(result).toBits()
            known[at + 7] = heightOf(result).toBits()
            known[at + 8] = pass
            node.measuredCount++
        }
        return result
    }

    /**
     * The item at [index] of the stack, made on first use and then reused for every frame.
     * Inlined by Kotlin itself: it runs several times per child, and Kotlin/Native's code
     * generator leaves it a call (M9).
     */
    @Suppress("NOTHING_TO_INLINE")
    private inline fun item(index: Int): Item = items[index] ?: newItem(index)

    private fun newItem(index: Int): Item = Item().also { items[index] = it }

    private fun pushLine(end: Int) {
        if (lineTop == lineEnds.size) {
            lineEnds = lineEnds.copyOf(lineTop * 2)
            lineCross = lineCross.copyOf(lineTop * 2)
            lineBaselines = lineBaselines.copyOf(lineTop * 2)
        }
        lineEnds[lineTop++] = end
    }

    private fun measureItem(
        item: Item, isRow: Boolean,
        knownMain: Float, knownCross: Float, availMain: Float, availCross: Float,
        innerW: Float, innerH: Float,
    ): Long =
        if (isRow) layoutNode(item.node!!, knownMain, knownCross, availMain, availCross, innerW, innerH, false)
        else layoutNode(item.node!!, knownCross, knownMain, availCross, availMain, innerW, innerH, false)

    private fun layoutContainer(
        node: LayoutNode,
        w: Float, h: Float,
        availW: Float, availH: Float,
        minW: Float, maxW: Float, minH: Float, maxH: Float,
        perform: Boolean,
    ): Long {
        val s = node.style
        val isBlock = s.display == Display.Block
        val isRow = !isBlock && s.direction == FlexDirection.Row
        val padding = s.padding
        val border = s.borderWidths
        val insetLeft = padding.left + border.left
        val insetTop = padding.top + border.top
        val horizontal = insetLeft + (padding.right + border.right)
        val vertical = insetTop + (padding.bottom + border.bottom)

        val innerW = inner(w, horizontal)
        val innerH = inner(h, vertical)
        var availInnerW = if (!innerW.isNaN()) innerW else max(0f, availW - horizontal)
        if (innerW.isNaN() && !maxW.isNaN()) availInnerW = min(availInnerW, max(0f, maxW - horizontal))
        var availInnerH = if (!innerH.isNaN()) innerH else max(0f, availH - vertical)
        if (innerH.isNaN() && !maxH.isNaN()) availInnerH = min(availInnerH, max(0f, maxH - vertical))

        val mainKnown = if (isRow) innerW else innerH
        val crossKnown = if (isRow) innerH else innerW
        val mainAvail = if (isRow) availInnerW else availInnerH
        val crossAvail = if (isRow) availInnerH else availInnerW
        val gapMain = if (isBlock) 0f else if (isRow) s.gapX else s.gapY
        val gapCross = if (isBlock) 0f else if (isRow) s.gapY else s.gapX
        val wrap = s.wrap && !isBlock
        // Block layout never shrinks its children, and neither does a container that scrolls
        // along its main axis: overflowing is the whole point there.
        val noShrink = isBlock || (if (isRow) s.overflowX else s.overflowY) == Overflow.Scroll
        val insetMain = if (isRow) horizontal else vertical
        val insetCross = if (isRow) vertical else horizontal
        val minInnerMain = inner(if (isRow) minW else minH, insetMain)
        val maxInnerMain = inner(if (isRow) maxW else maxH, insetMain)
        val minInnerCross = inner(if (isRow) minH else minW, insetCross)
        val maxInnerCross = inner(if (isRow) maxH else maxW, insetCross)

        // --- 1. Collect in-flow items and determine their flex base size -------------------
        val children = node.children
        val childCount = children.size
        // Room for every child is taken before the first one is measured: measuring lays out
        // the child's own children, which take theirs above.
        val base = itemTop
        if (base + childCount > items.size) items = items.copyOf(max(base + childCount, items.size * 2))
        itemTop = base + childCount
        if (itemTop > itemsUsed) itemsUsed = itemTop
        val lineBase = lineTop

        var count = 0
        var hasAbsolute = false
        for (c in 0 until childCount) {
            val child = children[c]
            val cs = child.style
            if (cs.position == Position.Absolute) hasAbsolute = true
            if (cs.display == Display.None || cs.position == Position.Absolute) continue
            val item = item(base + count++)
            item.node = child
            val mg = cs.margin
            if (isRow) setMargins(item, mg.left, mg.right, mg.top, mg.bottom)
            else setMargins(item, mg.top, mg.bottom, mg.left, mg.right)
            item.minMain = (if (isRow) cs.minWidth else cs.minHeight).resolve(mainKnown)
            item.maxMain = max(0f, (if (isRow) cs.maxWidth else cs.maxHeight).resolve(mainKnown))
            item.minCross = (if (isRow) cs.minHeight else cs.minWidth).resolve(crossKnown)
            item.maxCross = max(0f, (if (isRow) cs.maxHeight else cs.maxWidth).resolve(crossKnown))
            item.specCross = max(0f, clamp((if (isRow) cs.height else cs.width).resolve(crossKnown), item.minCross, item.maxCross))
            // A block honours alignment as a column would: `center()` on a box without `row()`
            // centers its content, where CSS would quietly ignore it. Unset, it stretches.
            item.align = cs.alignSelf ?: s.alignItems
            // Baselines run along a row; across a column they would need vertical text. An item
            // with an `auto` margin across is placed by its margins instead, as in CSS.
            if (item.align == Align.Baseline && (!isRow || item.autoCross)) item.align = Align.Start
            // In a flex line such an item keeps its own size; in a block it fills the width up
            // to its maximum and its margins centre what is left, as CSS's `mx-auto` does.
            item.stretch = item.align == Align.Stretch && item.specCross.isNaN() && (isBlock || !item.autoCross)
            item.grow = if (isBlock) 0f else cs.grow
            item.shrink = if (noShrink) 0f else cs.shrink
            item.knownCross = when {
                !item.specCross.isNaN() -> item.specCross
                item.stretch && !crossKnown.isNaN() && !wrap ->
                    clamp(max(0f, crossKnown - item.marginCross), item.minCross, item.maxCross)
                else -> Float.NaN
            }

            val basis = if (isBlock) Float.NaN else cs.basis.resolve(mainKnown)
            val specMain = (if (isRow) cs.width else cs.height).resolve(mainKnown)
            item.contentBased = false
            item.base = when {
                !basis.isNaN() -> max(0f, basis)
                !specMain.isNaN() -> max(0f, specMain)
                else -> {
                    item.contentBased = true
                    val size = measureItem(
                        item, isRow, Float.NaN, item.knownCross,
                        Float.POSITIVE_INFINITY, max(0f, crossAvail - item.marginCross), innerW, innerH,
                    )
                    if (isRow) widthOf(size) else heightOf(size)
                }
            }
            item.hypothetical = clamp(item.base, item.minMain, item.maxMain)
            item.main = item.hypothetical
        }

        // --- 2. Break into lines ------------------------------------------------------------
        // Line k holds the items from the end of line k - 1 up to lineEnds[lineBase + k].
        var lineCount = 0
        if (wrap) {
            val limit = if (!mainKnown.isNaN()) mainKnown else mainAvail
            var inLine = 0
            var used = 0f
            for (i in 0 until count) {
                val item = item(base + i)
                val extent = item.hypothetical + item.marginMain
                if (inLine > 0 && used + gapMain + extent > limit + 0.01f) {
                    pushLine(i)
                    lineCount++
                    inLine = 0
                    used = 0f
                }
                used += (if (inLine == 0) 0f else gapMain) + extent
                inLine++
            }
        }
        pushLine(count)
        lineCount++

        // A column, or a block, that takes its width from its content knows that width only
        // after step 4, and a child it then stretches is no longer as high as it was when asked
        // on its own: a row whose text takes the room left beside a button has none for it
        // there, and is as high as the text with a letter on each line. Such children are asked
        // again at the width they get, and the two steps run a second time with their heights.
        var contentMain: Float
        var innerMain: Float
        var contentCross: Float
        var innerCross: Float
        var from: Int
        var widthFound = isRow || wrap || !crossKnown.isNaN()
        while (true) {
            // --- 3. Resolve flexible lengths along the main axis --------------------------------
            contentMain = 0f
            from = 0
            for (line in 0 until lineCount) {
                val to = lineEnds[lineBase + line]
                val gaps = gapMain * max(0, to - from - 1)
                var hypotheticalSum = gaps
                for (i in from until to) {
                    val item = item(base + i)
                    hypotheticalSum += item.hypothetical + item.marginMain
                }
                val target = if (!mainKnown.isNaN()) mainKnown else clamp(
                    if (mainAvail.isFinite()) min(hypotheticalSum, mainAvail) else hypotheticalSum,
                    minInnerMain, maxInnerMain,
                )
                resolveFlexible(base + from, base + to, target, gaps, hypotheticalSum, isRow, crossAvail, innerW, innerH)
                var used = gaps
                for (i in from until to) {
                    val item = item(base + i)
                    used += item.main + item.marginMain
                }
                contentMain = max(contentMain, used)
                from = to
            }
            innerMain = if (!mainKnown.isNaN()) mainKnown else clamp(contentMain, minInnerMain, maxInnerMain)

            // --- 4. Cross sizes -----------------------------------------------------------------
            contentCross = gapCross * max(0, lineCount - 1)
            from = 0
            for (line in 0 until lineCount) {
                val to = lineEnds[lineBase + line]
                var extent = 0f
                // Baseline-aligned items: the most any of them has above its baseline and below it.
                var above = Float.NaN
                var below = 0f
                for (i in from until to) {
                    val item = item(base + i)
                    item.cross = if (!item.knownCross.isNaN()) {
                        item.knownCross
                    } else {
                        val size = measureItem(
                            item, isRow, item.main, Float.NaN,
                            item.main, max(0f, crossAvail - item.marginCross), innerW, innerH,
                        )
                        clamp(if (isRow) heightOf(size) else widthOf(size), item.minCross, item.maxCross)
                    }
                    if (item.align == Align.Baseline) {
                        // An item without a baseline stands on its bottom edge.
                        val b = baselineOf(item.node!!, item.main, item.cross, innerW, innerH)
                        // Rounded as painting rounds positions. The line of baselines is on a pixel,
                        // so the item's box is too, and whatever in it sits half a pixel off its top
                        // (a text input's text, centred in its box) is rounded the way it was here.
                        item.baseline = if (b.isNaN()) item.cross else floor(b / pixel + 0.5f) * pixel
                        val top = item.marginCrossStart + item.baseline
                        above = if (above.isNaN()) top else max(above, top)
                        below = max(below, item.cross + item.marginCross - top)
                    } else {
                        extent = max(extent, item.cross + item.marginCross)
                    }
                }
                if (!above.isNaN()) {
                    // On a device pixel, with the items' baselines (see above).
                    above = ceil(above / pixel) * pixel
                    extent = max(extent, above + below)
                }
                lineBaselines[lineBase + line] = above
                lineCross[lineBase + line] = extent
                contentCross += extent
                from = to
            }
            innerCross = if (!crossKnown.isNaN()) crossKnown else clamp(contentCross, minInnerCross, maxInnerCross)
            if (widthFound) break
            widthFound = true
            var heightsChanged = false
            for (i in 0 until count) {
                val item = item(base + i)
                if (!item.stretch || !item.contentBased) continue
                val cross = clamp(max(0f, innerCross - item.marginCross), item.minCross, item.maxCross)
                if (abs(cross - item.cross) < 0.01f) continue
                item.knownCross = cross
                val size = measureItem(
                    item, false, Float.NaN, cross,
                    Float.POSITIVE_INFINITY, max(0f, crossAvail - item.marginCross), innerW, innerH,
                )
                val height = heightOf(size)
                if (height != item.base) {
                    item.base = height
                    item.hypothetical = clamp(height, item.minMain, item.maxMain)
                    heightsChanged = true
                }
            }
            if (!heightsChanged) break
        }
        if (!wrap) lineCross[lineBase] = innerCross
        from = 0
        for (line in 0 until lineCount) {
            val to = lineEnds[lineBase + line]
            for (i in from until to) {
                val item = item(base + i)
                if (item.stretch) {
                    item.cross = clamp(max(0f, lineCross[lineBase + line] - item.marginCross), item.minCross, item.maxCross)
                }
            }
            from = to
        }

        val outerW = if (!w.isNaN()) w else (if (isRow) innerMain else innerCross) + horizontal
        val outerH = if (!h.isNaN()) h else (if (isRow) innerCross else innerMain) + vertical
        if (!perform) return pack(outerW, outerH)

        // --- 5. Position children -----------------------------------------------------------
        val finalInnerW = max(0f, outerW - horizontal)
        val finalInnerH = max(0f, outerH - vertical)
        val mainStart = if (isRow) insetLeft else insetTop
        var crossCursor = if (isRow) insetTop else insetLeft
        var extentX = 0f
        var extentY = 0f
        from = 0
        for (line in 0 until lineCount) {
            val to = lineEnds[lineBase + line]
            val inLine = to - from
            var used = gapMain * max(0, inLine - 1)
            var autoMargins = 0
            for (i in from until to) {
                val item = item(base + i)
                used += item.main + item.marginMain
                if (item.autoMainStart) autoMargins++
                if (item.autoMainEnd) autoMargins++
            }
            val free = innerMain - used
            var lead = 0f
            var between = gapMain
            // `auto` margins take the free space before `justify` sees any, as in CSS.
            val autoShare = if (autoMargins > 0 && free > 0f) free / autoMargins else 0f
            if (autoShare == 0f) when (s.justify) {
                Justify.Start -> {}
                Justify.Center -> lead = free / 2f
                Justify.End -> lead = free
                Justify.SpaceBetween -> if (inLine > 1 && free > 0f) between += free / (inLine - 1)
                Justify.SpaceAround -> if (inLine > 0 && free > 0f) {
                    val space = free / inLine
                    lead = space / 2f
                    between += space
                }
                Justify.SpaceEvenly -> if (free > 0f) {
                    val space = free / (inLine + 1)
                    lead = space
                    between += space
                }
            }
            var mainCursor = mainStart + lead
            val lineExtent = lineCross[lineBase + line]
            for (i in from until to) {
                val item = item(base + i)
                val crossFree = lineExtent - item.cross - item.marginCross
                val crossOffset = if (item.autoCross) {
                    autoOffset(crossFree, item.autoCrossStart, item.autoCrossEnd)
                } else when (item.align) {
                    Align.Center -> crossFree / 2f
                    Align.End -> crossFree
                    Align.Baseline -> lineBaselines[lineBase + line] - item.marginCrossStart - item.baseline
                    else -> 0f
                }
                if (item.autoMainStart) mainCursor += autoShare
                val mainPos = mainCursor + item.marginMainStart
                val crossPos = crossCursor + item.marginCrossStart + crossOffset
                val child = item.node!!
                // The margins come from the item, not from the child's style: with thousands of
                // children, every further object fetched per child is what this loop costs.
                if (isRow) {
                    layoutNode(child, item.main, item.cross, item.main, item.cross, finalInnerW, finalInnerH, true)
                    child.x = mainPos
                    child.y = crossPos
                    extentX = max(extentX, mainPos + child.width + item.marginMainEnd)
                    extentY = max(extentY, crossPos + child.height + item.marginCrossEnd)
                } else {
                    layoutNode(child, item.cross, item.main, item.cross, item.main, finalInnerW, finalInnerH, true)
                    child.x = crossPos
                    child.y = mainPos
                    extentX = max(extentX, crossPos + child.width + item.marginCrossEnd)
                    extentY = max(extentY, mainPos + child.height + item.marginMainEnd)
                }
                mainCursor += item.main + item.marginMain + between
                if (item.autoMainEnd) mainCursor += autoShare
            }
            crossCursor += lineExtent + gapCross
            from = to
        }
        node.contentWidth = max(outerW, extentX + padding.right + border.right)
        node.contentHeight = max(outerH, extentY + padding.bottom + border.bottom)

        // --- 6. Absolutely positioned children, against the padding box ----------------------
        if (hasAbsolute) placeAbsolute(node, outerW, outerH)
        if (node.rtl) mirror(node, outerW)
        return pack(outerW, outerH)
    }

    /**
     * Mirrors the children of [node], which is [outerW] wide, as [LayoutNode.rtl] asks: what
     * was laid out from the left now runs from the right, margins, paddings and insets with it.
     * A box that scrolls sideways mirrors its content within all of it, so none of it lies left
     * of where scrolling can reach.
     */
    private fun mirror(node: LayoutNode, outerW: Float) {
        val width = if (node.style.overflowX == Overflow.Scroll) max(outerW, node.contentWidth) else outerW
        val children = node.children
        for (c in children.indices) {
            val child = children[c]
            if (child.style.display == Display.None) continue
            child.x = width - child.x - child.width
        }
    }

    /** Puts an item's margins on its main and cross axes; `auto` (NaN) ones count as 0 and are flagged. */
    private fun setMargins(item: Item, mainStart: Float, mainEnd: Float, crossStart: Float, crossEnd: Float) {
        item.autoMainStart = mainStart.isNaN()
        item.autoMainEnd = mainEnd.isNaN()
        item.autoCrossStart = crossStart.isNaN()
        item.autoCrossEnd = crossEnd.isNaN()
        item.marginMainStart = if (item.autoMainStart) 0f else mainStart
        item.marginMainEnd = if (item.autoMainEnd) 0f else mainEnd
        item.marginCrossStart = if (item.autoCrossStart) 0f else crossStart
        item.marginCrossEnd = if (item.autoCrossEnd) 0f else crossEnd
    }

    /**
     * Where `auto` margins at the [start] and/or [end] put a box with [free] space beside it: in
     * the middle for both, at the end for one at the start. Without free space they are 0 and
     * the box stays at the start.
     */
    private fun autoOffset(free: Float, start: Boolean, end: Boolean): Float = when {
        free <= 0f -> 0f
        start && end -> free / 2f
        start -> free
        else -> 0f
    }

    /** Lays out the absolutely positioned children of [node], which is [outerW] by [outerH], against its padding box. */
    private fun placeAbsolute(node: LayoutNode, outerW: Float, outerH: Float) {
        val s = node.style
        val padding = s.padding
        val border = s.borderWidths
        val children = node.children
        val boxW = max(0f, outerW - (border.left + border.right))
        val boxH = max(0f, outerH - (border.top + border.bottom))
        for (c in children.indices) {
            val child = children[c]
            val cs = child.style
            if (cs.display == Display.None || cs.position != Position.Absolute) continue
            val mg = cs.margin
            // `auto` margins (NaN) count as 0, except between two insets around a box of its
            // own size, which they centre or push aside, as in CSS.
            val ml = if (mg.left.isNaN()) 0f else mg.left
            val mr = if (mg.right.isNaN()) 0f else mg.right
            val mt = if (mg.top.isNaN()) 0f else mg.top
            val mb = if (mg.bottom.isNaN()) 0f else mg.bottom
            val left = cs.left.resolve(boxW)
            val right = cs.right.resolve(boxW)
            val top = cs.top.resolve(boxH)
            val bottom = cs.bottom.resolve(boxH)
            val ownW = cs.width.resolve(boxW)
            val ownH = cs.height.resolve(boxH)
            var knownChildW = ownW
            if (knownChildW.isNaN() && !left.isNaN() && !right.isNaN()) {
                knownChildW = max(0f, boxW - left - right - ml - mr)
            }
            var knownChildH = ownH
            if (knownChildH.isNaN() && !top.isNaN() && !bottom.isNaN()) {
                knownChildH = max(0f, boxH - top - bottom - mt - mb)
            }
            // A size that is known is not clamped again by `layoutNode`, so its limits apply here:
            // a sheet between two insets is no wider than its maximum.
            knownChildW = max(0f, clamp(knownChildW, cs.minWidth.resolve(boxW), cs.maxWidth.resolve(boxW)))
            knownChildH = max(0f, clamp(knownChildH, cs.minHeight.resolve(boxH), cs.maxHeight.resolve(boxH)))
            val size = layoutNode(child, knownChildW, knownChildH, boxW, boxH, boxW, boxH, true)
            // Without a size of its own the box fills the space between its insets and nothing
            // is left for the margins, unless a maximum kept it smaller.
            val autoX = if (!left.isNaN() && !right.isNaN()) {
                autoOffset(boxW - left - right - widthOf(size) - ml - mr, mg.left.isNaN(), mg.right.isNaN())
            } else 0f
            val autoY = if (!top.isNaN() && !bottom.isNaN()) {
                autoOffset(boxH - top - bottom - heightOf(size) - mt - mb, mg.top.isNaN(), mg.bottom.isNaN())
            } else 0f
            child.x = border.left + when {
                !left.isNaN() -> left + ml + autoX
                !right.isNaN() -> boxW - right - widthOf(size) - mr
                else -> padding.left + ml
            }
            child.y = border.top + when {
                !top.isNaN() -> top + mt + autoY
                !bottom.isNaN() -> boxH - bottom - heightOf(size) - mb
                else -> padding.top + mt
            }
        }
    }

    // --- Grid -------------------------------------------------------------------------------

    private fun layoutGrid(
        node: LayoutNode,
        w: Float, h: Float,
        availW: Float, availH: Float,
        minW: Float, maxW: Float, minH: Float, maxH: Float,
        perform: Boolean,
    ): Long {
        val s = node.style
        val padding = s.padding
        val border = s.borderWidths
        val insetLeft = padding.left + border.left
        val insetTop = padding.top + border.top
        val horizontal = insetLeft + (padding.right + border.right)
        val vertical = insetTop + (padding.bottom + border.bottom)
        val innerW = inner(w, horizontal)
        val innerH = inner(h, vertical)
        var availInnerW = if (!innerW.isNaN()) innerW else max(0f, availW - horizontal)
        if (innerW.isNaN() && !maxW.isNaN()) availInnerW = min(availInnerW, max(0f, maxW - horizontal))
        var availInnerH = if (!innerH.isNaN()) innerH else max(0f, availH - vertical)
        if (innerH.isNaN() && !maxH.isNaN()) availInnerH = min(availInnerH, max(0f, maxH - vertical))

        // --- 1. Collect in-flow items -------------------------------------------------------
        val children = node.children
        val childCount = children.size
        val base = itemTop
        if (base + childCount > items.size) items = items.copyOf(max(base + childCount, items.size * 2))
        itemTop = base + childCount
        if (itemTop > itemsUsed) itemsUsed = itemTop
        val fit = s.gridColumnFit
        val templateCols = if (fit > 0f) columnsThatFit(fit, s.gapX, availInnerW, childCount) else s.gridColumns.size
        val templateRows = s.gridRows.size
        var cols = max(1, templateCols)
        var count = 0
        var hasAbsolute = false
        for (c in 0 until childCount) {
            val child = children[c]
            val cs = child.style
            if (cs.position == Position.Absolute) hasAbsolute = true
            if (cs.display == Display.None || cs.position == Position.Absolute) continue
            val item = item(base + count++)
            item.node = child
            val mg = cs.margin
            // In a grid, main is horizontal and cross vertical.
            setMargins(item, mg.left, mg.right, mg.top, mg.bottom)
            if (cs.gridColumnSpan < 0) {
                item.gridCol = 0
                item.gridColSpan = max(1, templateCols)
            } else {
                item.gridCol = cs.gridColumnStart - 1
                item.gridColSpan = max(1, cs.gridColumnSpan)
            }
            item.gridRow = cs.gridRowStart - 1
            item.gridRowSpan = max(1, cs.gridRowSpan)
            cols = max(cols, if (item.gridCol >= 0) item.gridCol + item.gridColSpan else item.gridColSpan)
            // Baselines would need the rows to line up their items; a grid places them at the start.
            val align = cs.alignSelf ?: s.alignItems
            item.align = if (align == Align.Baseline) Align.Start else align
            val justify = cs.justifySelf ?: s.justifyItems
            item.justify = if (justify == Align.Baseline) Align.Start else justify
        }

        // --- 2. Place them in cells ---------------------------------------------------------
        val rows = placeGridItems(base, count, cols, templateRows)

        // --- 3. Size the columns, then the rows at those widths -------------------------------
        val colBase = trackTop
        pushTracks(cols)
        for (c in 0 until cols) {
            if (fit > 0f && c < templateCols) {
                // Shares of the width; a grid narrower than one column has it as wide as itself.
                trackMin[colBase + c] = min(fit, availInnerW)
                trackMax[colBase + c] = Float.NaN
                trackFlex[colBase + c] = 1f
            } else {
                setTrack(colBase + c, if (c < templateCols) s.gridColumns[c] else Auto, innerW)
            }
        }
        val rowBase = trackTop
        pushTracks(rows)
        for (r in 0 until rows) setTrack(rowBase + r, if (r < templateRows) s.gridRows[r] else s.gridAutoRows, innerH)

        val gapX = s.gapX
        val gapY = s.gapY
        for (i in 0 until count) {
            val item = item(base + i)
            val from = colBase + item.gridCol
            val to = from + item.gridColSpan
            var needMin = false
            var needMax = false
            for (t in from until to) {
                if (trackMin[t].isNaN()) needMin = true
                if (if (trackFlex[t] < 0f) trackMax[t].isNaN() else innerW.isNaN()) needMax = true
            }
            item.base = if (needMin) widthContribution(item, minContent = true) else 0f
            item.hypothetical = if (needMax) widthContribution(item, minContent = false) else 0f
        }
        val contentW = sizeTracks(
            colBase, cols, base, count, columns = true, gapX,
            innerW, availInnerW, inner(minW, horizontal), inner(maxW, horizontal),
        )
        val finalInnerW = if (!innerW.isNaN()) innerW else clamp(contentW, inner(minW, horizontal), inner(maxW, horizontal))
        placeTracks(colBase, cols, gapX, insetLeft, finalInnerW - contentW, s.justify)

        for (i in 0 until count) {
            val item = item(base + i)
            val areaW = areaSize(colBase + item.gridCol, item.gridColSpan, gapX)
            val child = item.node!!
            val cs = child.style
            val marginX = item.marginMainStart + item.marginMainEnd
            val ownW = cs.width.resolve(areaW)
            val minItemW = cs.minWidth.resolve(areaW)
            val maxItemW = cs.maxWidth.resolve(areaW)
            item.main = when {
                !ownW.isNaN() -> max(0f, clamp(ownW, minItemW, maxItemW))
                // `auto` margins keep it at its own size, as in CSS.
                item.justify == Align.Stretch && !item.autoMain -> max(0f, clamp(areaW - marginX, minItemW, maxItemW))
                // Fits its content into the cell, wrapping where it has to.
                else -> widthOf(layoutNode(child, Float.NaN, Float.NaN, max(0f, areaW - marginX), Float.POSITIVE_INFINITY, areaW, Float.NaN, false))
            }
            val height = heightOf(layoutNode(child, item.main, Float.NaN, item.main, Float.POSITIVE_INFINITY, areaW, Float.NaN, false))
            item.cross = height
            val marginY = item.marginCrossStart + item.marginCrossEnd
            // A box that scrolls may be smaller than its content, as in a flex line.
            item.base = if (cs.overflowY != Overflow.Visible && cs.height.resolve(Float.NaN).isNaN()) {
                val m = cs.minHeight.resolve(Float.NaN)
                (if (m.isNaN()) 0f else m) + marginY
            } else {
                height + marginY
            }
            item.hypothetical = height + marginY
        }
        val contentH = sizeTracks(
            rowBase, rows, base, count, columns = false, gapY,
            innerH, availInnerH, inner(minH, vertical), inner(maxH, vertical),
        )
        val finalInnerH = if (!innerH.isNaN()) innerH else clamp(contentH, inner(minH, vertical), inner(maxH, vertical))

        val outerW = if (!w.isNaN()) w else finalInnerW + horizontal
        val outerH = if (!h.isNaN()) h else finalInnerH + vertical
        if (!perform) return pack(outerW, outerH)

        // --- 4. Position the items in their cells ---------------------------------------------
        placeTracks(rowBase, rows, gapY, insetTop, 0f, Justify.Start)
        var extentX = 0f
        var extentY = 0f
        for (i in 0 until count) {
            val item = item(base + i)
            val child = item.node!!
            val cs = child.style
            val col = colBase + item.gridCol
            val row = rowBase + item.gridRow
            val areaW = areaSize(col, item.gridColSpan, gapX)
            val areaH = areaSize(row, item.gridRowSpan, gapY)
            val marginX = item.marginMainStart + item.marginMainEnd
            val marginY = item.marginCrossStart + item.marginCrossEnd
            val ownH = cs.height.resolve(areaH)
            val minItemH = cs.minHeight.resolve(areaH)
            val maxItemH = cs.maxHeight.resolve(areaH)
            val itemW = item.main
            val itemH = when {
                !ownH.isNaN() -> max(0f, clamp(ownH, minItemH, maxItemH))
                item.align == Align.Stretch && !item.autoCross -> max(0f, clamp(areaH - marginY, minItemH, maxItemH))
                else -> item.cross
            }
            val freeX = areaW - marginX - itemW
            val freeY = areaH - marginY - itemH
            val x = trackPos[col] + item.marginMainStart + when {
                item.autoMain -> autoOffset(freeX, item.autoMainStart, item.autoMainEnd)
                item.justify == Align.Center -> freeX / 2f
                item.justify == Align.End -> freeX
                else -> 0f
            }
            val y = trackPos[row] + item.marginCrossStart + when {
                item.autoCross -> autoOffset(freeY, item.autoCrossStart, item.autoCrossEnd)
                item.align == Align.Center -> freeY / 2f
                item.align == Align.End -> freeY
                else -> 0f
            }
            layoutNode(child, itemW, itemH, itemW, itemH, areaW, areaH, true)
            child.x = x
            child.y = y
            extentX = max(extentX, x + child.width + item.marginMainEnd)
            extentY = max(extentY, y + child.height + item.marginCrossEnd)
        }
        // Tracks wider than the grid (fixed ones that do not fit) overflow as content does.
        if (cols > 0) extentX = max(extentX, trackPos[colBase + cols - 1] + trackSize[colBase + cols - 1])
        if (rows > 0) extentY = max(extentY, trackPos[rowBase + rows - 1] + trackSize[rowBase + rows - 1])
        node.contentWidth = max(outerW, extentX + padding.right + border.right)
        node.contentHeight = max(outerH, extentY + padding.bottom + border.bottom)
        if (hasAbsolute) placeAbsolute(node, outerW, outerH)
        if (node.rtl) mirror(node, outerW)
        return pack(outerW, outerH)
    }

    /** How many columns at least [fit] wide stand in [room]; without an end to it, one for every child. */
    private fun columnsThatFit(fit: Float, gap: Float, room: Float, children: Int): Int = when {
        room == Float.POSITIVE_INFINITY -> max(1, children)
        // A hair of tolerance, so that rounding does not cost the last column.
        else -> max(1, floor((room + gap + 0.01f) / (fit + gap)).toInt())
    }

    /** Takes [count] tracks on top of the track stack. */
    private fun pushTracks(count: Int) {
        val end = trackTop + count
        if (end > trackSize.size) {
            val size = max(end, trackSize.size * 2)
            trackMin = trackMin.copyOf(size)
            trackMax = trackMax.copyOf(size)
            trackFlex = trackFlex.copyOf(size)
            trackBase = trackBase.copyOf(size)
            trackLimit = trackLimit.copyOf(size)
            trackSize = trackSize.copyOf(size)
            trackPos = trackPos.copyOf(size)
        }
        trackTop = end
    }

    /** Writes the sizing functions of [track] to track [t]. A percentage of an unknown [size] acts as auto, as in CSS. */
    private fun setTrack(t: Int, track: GridTrack, size: Float) {
        var min = Float.NaN
        var max = Float.NaN
        var flex = -1f
        when (track) {
            is Fr -> flex = max(0f, track.value)
            is MinMax -> {
                min = track.min.resolve(size)
                val m = track.max
                if (m is Fr) flex = max(0f, m.value) else if (m is Length) max = m.resolve(size)
            }
            is Length -> {
                min = track.resolve(size)
                max = min
            }
        }
        if (!min.isNaN() && !max.isNaN() && max < min) max = min
        trackMin[t] = min
        trackMax[t] = max
        trackFlex[t] = flex
    }

    /**
     * Gives the items from [base] to [base] + [count] their cells in a grid of [cols] columns,
     * as CSS's sparse row-by-row placement does: first those with a row of their own, then the
     * others in order, each in the first free cells after the one before. Returns the number of
     * rows, at least [templateRows].
     */
    private fun placeGridItems(base: Int, count: Int, cols: Int, templateRows: Int): Int {
        cellRows = 0
        var rows = templateRows
        for (i in 0 until count) {
            val item = item(base + i)
            if (item.gridRow < 0) continue
            if (item.gridCol < 0) {
                var c = 0
                while (c + item.gridColSpan < cols && !cellsFree(item.gridRow, c, item.gridRowSpan, item.gridColSpan, cols)) c++
                // A full row takes it at its start, over what is there.
                if (!cellsFree(item.gridRow, c, item.gridRowSpan, item.gridColSpan, cols)) c = 0
                item.gridCol = c
            }
            takeCells(item, cols)
            rows = max(rows, item.gridRow + item.gridRowSpan)
        }
        var cursorRow = 0
        var cursorCol = 0
        for (i in 0 until count) {
            val item = item(base + i)
            // Placed above, with a row of its own.
            if (item.gridRow >= 0) continue
            val span = item.gridColSpan
            if (item.gridCol >= 0) {
                if (item.gridCol < cursorCol) cursorRow++
                cursorCol = item.gridCol
                while (!cellsFree(cursorRow, cursorCol, item.gridRowSpan, span, cols)) cursorRow++
            } else {
                while (true) {
                    if (cursorCol + span > cols) {
                        cursorRow++
                        cursorCol = 0
                    }
                    if (cellsFree(cursorRow, cursorCol, item.gridRowSpan, span, cols)) break
                    cursorCol++
                }
            }
            item.gridRow = cursorRow
            item.gridCol = cursorCol
            takeCells(item, cols)
            rows = max(rows, cursorRow + item.gridRowSpan)
            cursorCol += span
        }
        return rows
    }

    /** Makes room for [rows] rows of [cols] cells, the new ones free. */
    private fun ensureCellRows(rows: Int, cols: Int) {
        if (rows <= cellRows) return
        val needed = rows * cols
        if (needed > cells.size) cells = cells.copyOf(max(needed, cells.size * 2))
        cells.fill(false, cellRows * cols, needed)
        cellRows = rows
    }

    private fun cellsFree(row: Int, col: Int, rowSpan: Int, colSpan: Int, cols: Int): Boolean {
        ensureCellRows(row + rowSpan, cols)
        for (r in row until row + rowSpan) {
            for (c in col until col + colSpan) if (cells[r * cols + c]) return false
        }
        return true
    }

    private fun takeCells(item: Item, cols: Int) {
        ensureCellRows(item.gridRow + item.gridRowSpan, cols)
        for (r in item.gridRow until item.gridRow + item.gridRowSpan) {
            for (c in item.gridCol until item.gridCol + item.gridColSpan) cells[r * cols + c] = true
        }
    }

    /**
     * The width an item asks of the columns it covers, margins included: as narrow as its
     * content can be ([minContent]) or as wide as it wants to be. A box that scrolls sideways
     * may be as narrow as its minimum, as in a flex line.
     */
    private fun widthContribution(item: Item, minContent: Boolean): Float {
        val child = item.node!!
        val cs = child.style
        val margins = item.marginMainStart + item.marginMainEnd
        if (minContent && cs.overflowX != Overflow.Visible && cs.width.resolve(Float.NaN).isNaN()) {
            val m = cs.minWidth.resolve(Float.NaN)
            return (if (m.isNaN()) 0f else m) + margins
        }
        val availW = if (minContent) 0f else Float.POSITIVE_INFINITY
        return widthOf(layoutNode(child, Float.NaN, Float.NaN, availW, Float.POSITIVE_INFINITY, Float.NaN, Float.NaN, false)) + margins
    }

    /** The size of [span] tracks from [from] with the gaps between them. */
    private fun areaSize(from: Int, span: Int, gap: Float): Float {
        var size = gap * (span - 1)
        for (t in from until from + span) size += trackSize[t]
        return size
    }

    /** Positions [n] tracks from [tb], starting at [start], with [free] space to share as [justify] says. */
    private fun placeTracks(tb: Int, n: Int, gap: Float, start: Float, free: Float, justify: Justify) {
        var lead = 0f
        var between = gap
        when (justify) {
            Justify.Start -> {}
            Justify.Center -> lead = free / 2f
            Justify.End -> lead = free
            Justify.SpaceBetween -> if (n > 1 && free > 0f) between += free / (n - 1)
            Justify.SpaceAround -> if (n > 0 && free > 0f) {
                lead = free / n / 2f
                between += free / n
            }
            Justify.SpaceEvenly -> if (free > 0f) {
                lead = free / (n + 1)
                between += lead
            }
        }
        var cursor = start + lead
        for (t in tb until tb + n) {
            trackPos[t] = cursor
            cursor += trackSize[t] + between
        }
    }

    /**
     * Sizes the [n] columns or rows from [tb] for the items from [base] to [base] + [count],
     * whose contributions are in [Item.base] (smallest) and [Item.hypothetical] (largest), as
     * CSS's track sizing does, simplified where noted. [known] is the grid's content size along
     * this axis or NaN, [avail] the space on offer otherwise. Returns the size of the tracks
     * with their gaps.
     */
    private fun sizeTracks(
        tb: Int, n: Int, base: Int, count: Int, columns: Boolean, gap: Float,
        known: Float, avail: Float, minInner: Float, maxInner: Float,
    ): Float {
        if (n == 0) return 0f
        val inf = Float.POSITIVE_INFINITY
        for (t in tb until tb + n) {
            val min = trackMin[t]
            val max = trackMax[t]
            trackBase[t] = if (min.isNaN()) 0f else min
            trackLimit[t] = if (trackFlex[t] >= 0f || max.isNaN()) inf else max
        }
        // Items in one track that is not flexible.
        var maxSpan = 1
        for (i in 0 until count) {
            val item = item(base + i)
            val span = if (columns) item.gridColSpan else item.gridRowSpan
            if (span > maxSpan) maxSpan = span
            if (span != 1) continue
            val t = tb + if (columns) item.gridCol else item.gridRow
            if (trackFlex[t] >= 0f) continue
            if (trackMin[t].isNaN()) trackBase[t] = max(trackBase[t], item.base)
            if (trackMax[t].isNaN()) trackLimit[t] = if (trackLimit[t] == inf) item.hypothetical else max(trackLimit[t], item.hypothetical)
        }
        for (t in tb until tb + n) {
            if (trackLimit[t] == inf && trackFlex[t] < 0f) trackLimit[t] = trackBase[t]
            if (trackLimit[t] < trackBase[t]) trackLimit[t] = trackBase[t]
        }
        // Items over several tracks, none of them flexible, by increasing span: what they need
        // beyond the tracks' sizes is shared equally by the content-sized tracks among them
        // (CSS first fills tracks up to their limits; kpui shares it out at once).
        for (span in 2..maxSpan) {
            for (i in 0 until count) {
                val item = item(base + i)
                if ((if (columns) item.gridColSpan else item.gridRowSpan) != span) continue
                val from = tb + if (columns) item.gridCol else item.gridRow
                val to = from + span
                var flexible = false
                var sumBase = gap * (span - 1)
                var sumLimit = sumBase
                var minTracks = 0
                var maxTracks = 0
                for (t in from until to) {
                    if (trackFlex[t] >= 0f) flexible = true
                    sumBase += trackBase[t]
                    sumLimit += trackLimit[t]
                    if (trackMin[t].isNaN()) minTracks++
                    if (trackMax[t].isNaN()) maxTracks++
                }
                if (flexible) continue
                val extraBase = item.base - sumBase
                val extraLimit = item.hypothetical - sumLimit
                for (t in from until to) {
                    if (extraBase > 0f && trackMin[t].isNaN()) trackBase[t] += extraBase / minTracks
                    if (extraLimit > 0f && trackMax[t].isNaN()) trackLimit[t] += extraLimit / maxTracks
                    if (trackLimit[t] < trackBase[t]) trackLimit[t] = trackBase[t]
                }
            }
        }
        // Items over flexible tracks: their smallest size goes to the content-sized minimums of
        // those tracks (a `1.fr` column is never narrower than the words in it).
        for (i in 0 until count) {
            val item = item(base + i)
            val span = if (columns) item.gridColSpan else item.gridRowSpan
            val from = tb + if (columns) item.gridCol else item.gridRow
            val to = from + span
            var sumBase = gap * (span - 1)
            var flexMinTracks = 0
            for (t in from until to) {
                sumBase += trackBase[t]
                if (trackFlex[t] >= 0f && trackMin[t].isNaN()) flexMinTracks++
            }
            val extra = item.base - sumBase
            if (flexMinTracks == 0 || extra <= 0f) continue
            for (t in from until to) {
                if (trackFlex[t] >= 0f && trackMin[t].isNaN()) trackBase[t] += extra / flexMinTracks
            }
        }
        for (t in tb until tb + n) {
            if (trackFlex[t] >= 0f || trackLimit[t] < trackBase[t]) trackLimit[t] = trackBase[t]
        }

        // The space to fill: the grid's own size, or what its content wants within what is on
        // offer, as a flex line takes it.
        if (!known.isNaN()) return finishTracks(tb, n, base, count, columns, gap, known)
        if (avail == 0f) return finishTracks(tb, n, base, count, columns, gap, 0f)
        var total = finishTracks(tb, n, base, count, columns, gap, Float.NaN)
        val most = if (maxInner.isNaN()) avail else min(avail, maxInner)
        if (total > most + 0.01f) total = finishTracks(tb, n, base, count, columns, gap, most)
        if (!minInner.isNaN() && total < minInner - 0.01f) total = finishTracks(tb, n, base, count, columns, gap, minInner)
        return total
    }

    /**
     * Grows the tracks from their base sizes into [space]: content-sized ones up to their
     * limits, then flexible ones by their factors, then columns with an `auto` maximum into
     * what is left. [space] NaN sizes them for their content alone; 0 keeps them at their
     * smallest, as CSS does for a min-content size.
     */
    private fun finishTracks(tb: Int, n: Int, base: Int, count: Int, columns: Boolean, gap: Float, space: Float): Float {
        val gaps = gap * (n - 1)
        var hasFlex = false
        var used = gaps
        for (t in tb until tb + n) {
            trackSize[t] = trackBase[t]
            used += trackBase[t]
            if (trackFlex[t] >= 0f) hasFlex = true
        }
        if (space == 0f) return used
        // Content-sized tracks grow up to their limits, sharing the free space equally.
        if (space.isNaN()) {
            for (t in tb until tb + n) if (trackFlex[t] < 0f) trackSize[t] = trackLimit[t]
        } else {
            var free = space - used
            var rounds = n
            while (free > 0.001f && rounds-- > 0) {
                var growing = 0
                for (t in tb until tb + n) if (trackFlex[t] < 0f && trackSize[t] < trackLimit[t]) growing++
                if (growing == 0) break
                val share = free / growing
                for (t in tb until tb + n) {
                    if (trackFlex[t] >= 0f || trackSize[t] >= trackLimit[t]) continue
                    val grown = min(share, trackLimit[t] - trackSize[t])
                    trackSize[t] += grown
                    free -= grown
                }
            }
        }
        if (hasFlex) {
            var fr = 0f
            if (space.isNaN()) {
                // As large as the flexible tracks' content needs it.
                for (t in tb until tb + n) {
                    val flex = trackFlex[t]
                    if (flex >= 0f) fr = max(fr, if (flex > 1f) trackBase[t] / flex else trackBase[t])
                }
                for (i in 0 until count) {
                    val item = item(base + i)
                    val span = if (columns) item.gridColSpan else item.gridRowSpan
                    val from = tb + if (columns) item.gridCol else item.gridRow
                    var flexible = false
                    for (t in from until from + span) if (trackFlex[t] >= 0f) flexible = true
                    if (flexible) fr = max(fr, frSize(from, from + span, item.hypothetical - gap * (span - 1)))
                }
            } else {
                fr = frSize(tb, tb + n, space - gaps)
            }
            for (t in tb until tb + n) {
                if (trackFlex[t] >= 0f) trackSize[t] = max(trackBase[t], fr * trackFlex[t])
            }
        }
        // Columns with an `auto` maximum stretch into what is still free, as in CSS. Rows do
        // not: a grid stacks its rows at the top as a block stacks its children, and `fr` rows
        // are there to fill its height.
        if (columns && !space.isNaN()) {
            var free = space - gaps
            var stretching = 0
            for (t in tb until tb + n) {
                free -= trackSize[t]
                if (trackFlex[t] < 0f && trackMax[t].isNaN()) stretching++
            }
            if (free > 0f && stretching > 0) {
                val share = free / stretching
                for (t in tb until tb + n) if (trackFlex[t] < 0f && trackMax[t].isNaN()) trackSize[t] += share
            }
        }
        used = gaps
        for (t in tb until tb + n) used += trackSize[t]
        return used
    }

    /**
     * The size of one `fr` when the tracks from [from] to [to] fill [space] (gaps taken off), as
     * CSS finds it: a flexible track whose base size is more than its share keeps its base size
     * and leaves the rest to the others. Uses [trackPos] as scratch for which tracks still flex.
     */
    private fun frSize(from: Int, to: Int, space: Float): Float {
        for (t in from until to) trackPos[t] = if (trackFlex[t] >= 0f) 1f else 0f
        for (round in 0..to - from) {
            var leftover = space
            var flexSum = 0f
            for (t in from until to) {
                if (trackPos[t] == 1f) flexSum += trackFlex[t] else leftover -= trackSize[t]
            }
            if (flexSum == 0f) return 0f
            val fr = leftover / max(flexSum, 1f)
            var changed = false
            for (t in from until to) {
                if (trackPos[t] == 1f && fr * trackFlex[t] < trackBase[t]) {
                    trackPos[t] = 0f
                    changed = true
                }
            }
            if (!changed) return max(0f, fr)
        }
        return 0f
    }

    /**
     * The first baseline of [node] when it is [width] by [height], from the top of its border
     * box, or NaN when it has none: from its [LayoutNode.baseline] for a leaf, from its
     * children for a container, which is laid out at that size to find where they are.
     */
    private fun baselineOf(node: LayoutNode, width: Float, height: Float, parentW: Float, parentH: Float): Float {
        if (node.measure != null) return leafBaseline(node, width, height)
        if (node.children.isEmpty()) return Float.NaN
        // The geometry this writes is what the final pass asks for again, or is replaced by it.
        val itemBase = itemTop
        val lineBase = lineTop
        val trackBase = trackTop
        layoutNode(node, width, height, width, height, parentW, parentH, perform = true)
        itemTop = itemBase
        lineTop = lineBase
        trackTop = trackBase
        return laidOutBaseline(node)
    }

    private fun leafBaseline(node: LayoutNode, width: Float, height: Float): Float {
        val function = node.baseline ?: return Float.NaN
        val s = node.style
        val padding = s.padding
        val border = s.borderWidths
        val left = padding.left + border.left
        val top = padding.top + border.top
        val contentW = max(0f, width - left - (padding.right + border.right))
        val contentH = max(0f, height - top - (padding.bottom + border.bottom))
        val b = function.baseline(contentW, contentH)
        return if (b.isNaN()) b else top + b
    }

    /**
     * The first baseline of [node] as it is laid out now, from the top of its border box. A
     * container takes that of its first in-flow child; a row the first child that has one, or
     * the first baseline-aligned one, since its children stand side by side on one line.
     */
    private fun laidOutBaseline(node: LayoutNode): Float {
        if (node.measure != null) return leafBaseline(node, node.width, node.height)
        val s = node.style
        val row = s.display == Display.Flex && s.direction == FlexDirection.Row
        val children = node.children
        var first = Float.NaN
        for (c in children.indices) {
            val child = children[c]
            val cs = child.style
            if (cs.display == Display.None || cs.position == Position.Absolute) continue
            val b = laidOutBaseline(child)
            if (!row) return if (b.isNaN()) b else child.y + b
            if (b.isNaN()) continue
            if ((cs.alignSelf ?: s.alignItems) == Align.Baseline) return child.y + b
            if (first.isNaN()) first = child.y + b
        }
        return first
    }

    /** The smallest main size a shrinking item may get when its style gives no minimum. */
    private fun automaticMinimum(item: Item, isRow: Boolean, crossAvail: Float, innerW: Float, innerH: Float): Float {
        val cs = item.node!!.style
        val overflow = if (isRow) cs.overflowX else cs.overflowY
        return when {
            overflow != Overflow.Visible -> 0f
            !item.contentBased -> 0f
            isRow -> min(
                item.base,
                widthOf(
                    measureItem(
                        item, true, Float.NaN, item.knownCross, 0f, max(0f, crossAvail - item.marginCross), innerW, innerH,
                    ),
                ),
            )
            else -> item.base
        }
    }

    /**
     * The "resolve flexible lengths" loop of the flexbox spec for a single line: the items from
     * [from] up to [to] on the stack.
     */
    private fun resolveFlexible(
        from: Int, to: Int,
        target: Float,
        gaps: Float,
        hypotheticalSum: Float,
        isRow: Boolean, crossAvail: Float, innerW: Float, innerH: Float,
    ) {
        val growing = target > hypotheticalSum
        if (abs(target - hypotheticalSum) < 0.001f) {
            for (i in from until to) {
                val item = item(i)
                item.main = item.hypothetical
            }
            return
        }
        for (i in from until to) {
            val item = item(i)
            val factor = if (growing) item.grow else item.shrink
            item.main = item.hypothetical
            item.frozen = factor == 0f ||
                (growing && item.base > item.hypothetical) || (!growing && item.base < item.hypothetical)
            if (!item.frozen && !growing) {
                item.effectiveMin =
                    if (!item.minMain.isNaN()) item.minMain else automaticMinimum(item, isRow, crossAvail, innerW, innerH)
            }
        }
        for (round in 0..to - from) {
            var free = target - gaps
            var factorSum = 0f
            var unfrozen = 0
            for (i in from until to) {
                val item = item(i)
                free -= item.marginMain + (if (item.frozen) item.main else item.base)
                if (!item.frozen) {
                    unfrozen++
                    factorSum += if (growing) item.grow else item.shrink * item.base
                }
            }
            if (unfrozen == 0) return
            if (factorSum <= 0f) {
                for (i in from until to) {
                    val item = item(i)
                    if (!item.frozen) { item.main = item.hypothetical; item.frozen = true }
                }
                return
            }
            var totalViolation = 0f
            for (i in from until to) {
                val item = item(i)
                if (item.frozen) continue
                val share = if (growing) item.grow / factorSum else item.shrink * item.base / factorSum
                val raw = item.base + free * share
                val low = if (growing) item.minMain else item.effectiveMin
                val clamped = max(0f, clamp(raw, low, item.maxMain))
                item.main = clamped
                item.violation = clamped - raw
                totalViolation += item.violation
            }
            if (abs(totalViolation) < 0.0001f) return
            for (i in from until to) {
                val item = item(i)
                if (item.frozen) continue
                if ((totalViolation > 0f && item.violation > 0f) || (totalViolation < 0f && item.violation < 0f)) {
                    item.frozen = true
                }
            }
        }
    }

    private companion object {
        /** A node may keep this many measurements without anyone asking whether they are still used. */
        const val KEPT_UNCHECKED = 8

        /** How many numbers one measurement takes. */
        const val MEASUREMENT = 9
    }
}

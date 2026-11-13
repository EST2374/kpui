package dev.kpui

import kotlin.math.abs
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
 * One box in the layout tree. Elements create these every frame, [Layout.compute] fills in the
 * geometry. Positions are relative to the parent's border box.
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

    internal val cache = ArrayList<CacheEntry>(2)

    /** The layout pass that looked into [cache] last, see [Layout.compute]. */
    internal var cachePass = 0

    // The question and the answer of the last final layout pass. A node that a cached view
    // keeps across frames is usually asked the same again, and then its subtree stays as it is.
    // `null` arguments are stored as NaN.
    internal var performed: Size? = null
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
}

internal class CacheEntry(
    val knownW: Float?, val knownH: Float?,
    val availW: Float, val availH: Float,
    val parentW: Float?, val parentH: Float?,
    val result: Size,
) {
    /** The layout pass that asked this question last. */
    var pass = 0
}

/**
 * A flexbox layout engine covering the subset GPUI apps use: block and flex containers, rows and
 * columns, wrapping, grow/shrink/basis, gaps, alignment, min/max sizes, percentages, absolute
 * positioning and scroll containers. Sizes follow the border-box model.
 */
object Layout {
    /** A node may keep this many measurements without anyone asking whether they are still used. */
    private const val KEPT_UNCHECKED = 8

    // Numbers the calls of `compute`. A number only has to differ from that of the pass before
    // on the same tree, so two threads laying out different trees at once do no harm.
    private var passes = 0

    fun compute(root: LayoutNode, width: Float, height: Float) {
        layoutNode(root, width, height, width, height, width, height, perform = true, pass = ++passes)
        root.x = 0f
        root.y = 0f
    }

    /**
     * Called when [pass] looks into the measurements of [node] for the first time. Nodes used
     * to live for one frame; one that a cached view keeps would collect an entry for every
     * size its surroundings ever took. So what the pass before did not ask for is dropped here.
     * Nothing is ever dropped in the middle of a pass: a container asks its children the same
     * questions several times, and an answer lost in between is computed again at every level
     * of nesting.
     */
    private fun startPass(node: LayoutNode, pass: Int) {
        val entries = node.cache
        if (entries.size > KEPT_UNCHECKED) {
            val last = node.cachePass
            var kept = 0
            for (i in entries.indices) {
                val entry = entries[i]
                if (entry.pass == last) entries[kept++] = entry
            }
            while (entries.size > kept) entries.removeAt(entries.lastIndex)
        }
        node.cachePass = pass
    }

    private fun same(value: Float?, stored: Float): Boolean = if (value == null) stored.isNaN() else value == stored

    private fun clamp(value: Float, min: Float?, max: Float?): Float {
        var r = value
        if (max != null && r > max) r = max
        if (min != null && r < min) r = min
        return r
    }

    private fun layoutNode(
        node: LayoutNode,
        knownW: Float?, knownH: Float?,
        availW: Float, availH: Float,
        parentW: Float?, parentH: Float?,
        perform: Boolean,
        pass: Int,
    ): Size {
        if (perform) {
            // Asked before anything else, the style included: for a node kept from an earlier
            // frame, the node itself is then all that has to be fetched from memory.
            val done = node.performed
            if (done != null && same(knownW, node.performedKnownW) && same(knownH, node.performedKnownH) &&
                availW == node.performedAvailW && availH == node.performedAvailH &&
                same(parentW, node.performedParentW) && same(parentH, node.performedParentH)
            ) return done
        }
        val s = node.style
        if (s.display == Display.None) {
            if (perform) { node.width = 0f; node.height = 0f }
            return Size.Zero
        }
        if (!perform) {
            if (node.cachePass != pass) startPass(node, pass)
            val entries = node.cache
            for (i in entries.indices) {
                val e = entries[i]
                if (e.knownW == knownW && e.knownH == knownH && e.availW == availW && e.availH == availH &&
                    e.parentW == parentW && e.parentH == parentH
                ) {
                    e.pass = pass
                    return e.result
                }
            }
        }

        val minW = s.minWidth.resolve(parentW)
        val maxW = s.maxWidth.resolve(parentW)
        val minH = s.minHeight.resolve(parentH)
        val maxH = s.maxHeight.resolve(parentH)
        val w = knownW ?: s.width.resolve(parentW)?.let { clamp(it, minW, maxW) }
        val h = knownH ?: s.height.resolve(parentH)?.let { clamp(it, minH, maxH) }
        val pb = s.padding + s.borderWidths

        val measure = node.measure
        val result = if (measure != null) {
            val innerW = w?.let { max(0f, it - pb.horizontal) }
            val innerH = h?.let { max(0f, it - pb.vertical) }
            var aW = innerW ?: max(0f, availW - pb.horizontal)
            if (innerW == null && maxW != null) aW = min(aW, max(0f, maxW - pb.horizontal))
            var aH = innerH ?: max(0f, availH - pb.vertical)
            if (innerH == null && maxH != null) aH = min(aH, max(0f, maxH - pb.vertical))
            val m = measure.measure(innerW, innerH, aW, aH)
            Size(
                w ?: clamp(m.width + pb.horizontal, minW, maxW),
                h ?: clamp(m.height + pb.vertical, minH, maxH),
            )
        } else {
            layoutContainer(node, w, h, availW, availH, minW, maxW, minH, maxH, perform, pass)
        }

        if (perform) {
            node.width = result.width
            node.height = result.height
            node.performed = result
            node.performedKnownW = knownW ?: Float.NaN
            node.performedKnownH = knownH ?: Float.NaN
            node.performedAvailW = availW
            node.performedAvailH = availH
            node.performedParentW = parentW ?: Float.NaN
            node.performedParentH = parentH ?: Float.NaN
            node.layoutPass++
        } else {
            val entry = CacheEntry(knownW, knownH, availW, availH, parentW, parentH, result)
            entry.pass = pass
            node.cache.add(entry)
        }
        return result
    }

    private class Item(val node: LayoutNode) {
        var base = 0f
        var hypothetical = 0f
        var main = 0f
        var cross = 0f
        var minMain: Float? = null
        var maxMain: Float? = null
        var minCross: Float? = null
        var maxCross: Float? = null
        var effectiveMin: Float? = null
        var marginMainStart = 0f
        var marginMainEnd = 0f
        var marginCrossStart = 0f
        var marginCrossEnd = 0f
        var specCross: Float? = null
        var knownCross: Float? = null
        var align = Align.Stretch
        var stretch = false
        var contentBased = false
        var grow = 0f
        var shrink = 0f
        var frozen = false
        var violation = 0f
        val marginMain get() = marginMainStart + marginMainEnd
        val marginCross get() = marginCrossStart + marginCrossEnd
    }

    private fun layoutContainer(
        node: LayoutNode,
        w: Float?, h: Float?,
        availW: Float, availH: Float,
        minW: Float?, maxW: Float?, minH: Float?, maxH: Float?,
        perform: Boolean,
        pass: Int,
    ): Size {
        val s = node.style
        val isBlock = s.display == Display.Block
        val isRow = !isBlock && s.direction == FlexDirection.Row
        val pb = s.padding + s.borderWidths

        val innerW = w?.let { max(0f, it - pb.horizontal) }
        val innerH = h?.let { max(0f, it - pb.vertical) }
        var availInnerW = innerW ?: max(0f, availW - pb.horizontal)
        if (innerW == null && maxW != null) availInnerW = min(availInnerW, max(0f, maxW - pb.horizontal))
        var availInnerH = innerH ?: max(0f, availH - pb.vertical)
        if (innerH == null && maxH != null) availInnerH = min(availInnerH, max(0f, maxH - pb.vertical))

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
        val pbMain = if (isRow) pb.horizontal else pb.vertical
        val pbCross = if (isRow) pb.vertical else pb.horizontal
        val minInnerMain = (if (isRow) minW else minH)?.let { max(0f, it - pbMain) }
        val maxInnerMain = (if (isRow) maxW else maxH)?.let { max(0f, it - pbMain) }
        val minInnerCross = (if (isRow) minH else minW)?.let { max(0f, it - pbCross) }
        val maxInnerCross = (if (isRow) maxH else maxW)?.let { max(0f, it - pbCross) }

        fun measureItem(item: Item, knownMain: Float?, knownCross: Float?, availMain: Float, availCross: Float): Size =
            if (isRow) layoutNode(item.node, knownMain, knownCross, availMain, availCross, innerW, innerH, false, pass)
            else layoutNode(item.node, knownCross, knownMain, availCross, availMain, innerW, innerH, false, pass)

        fun mainOf(size: Size) = if (isRow) size.width else size.height
        fun crossOf(size: Size) = if (isRow) size.height else size.width

        // --- 1. Collect in-flow items and determine their flex base size -------------------
        val items = ArrayList<Item>(node.children.size)
        var hasAbsolute = false
        for (child in node.children) {
            val cs = child.style
            if (cs.position == Position.Absolute) hasAbsolute = true
            if (cs.display == Display.None || cs.position == Position.Absolute) continue
            val item = Item(child)
            val mg = cs.margin
            if (isRow) {
                item.marginMainStart = mg.left; item.marginMainEnd = mg.right
                item.marginCrossStart = mg.top; item.marginCrossEnd = mg.bottom
            } else {
                item.marginMainStart = mg.top; item.marginMainEnd = mg.bottom
                item.marginCrossStart = mg.left; item.marginCrossEnd = mg.right
            }
            item.minMain = (if (isRow) cs.minWidth else cs.minHeight).resolve(mainKnown)
            item.maxMain = (if (isRow) cs.maxWidth else cs.maxHeight).resolve(mainKnown)
            item.minCross = (if (isRow) cs.minHeight else cs.minWidth).resolve(crossKnown)
            item.maxCross = (if (isRow) cs.maxHeight else cs.maxWidth).resolve(crossKnown)
            item.specCross = (if (isRow) cs.height else cs.width).resolve(crossKnown)
                ?.let { clamp(it, item.minCross, item.maxCross) }
            item.align = if (isBlock) Align.Stretch else (cs.alignSelf ?: s.alignItems)
            item.stretch = item.align == Align.Stretch && item.specCross == null
            item.grow = if (isBlock) 0f else cs.grow
            item.shrink = if (noShrink) 0f else cs.shrink
            item.knownCross = item.specCross
                ?: if (item.stretch && crossKnown != null && !wrap) {
                    clamp(max(0f, crossKnown - item.marginCross), item.minCross, item.maxCross)
                } else null

            val basis = if (isBlock) null else cs.basis.resolve(mainKnown)
            val specMain = (if (isRow) cs.width else cs.height).resolve(mainKnown)
            item.base = when {
                basis != null -> basis
                specMain != null -> specMain
                else -> {
                    item.contentBased = true
                    mainOf(
                        measureItem(
                            item, null, item.knownCross,
                            Float.POSITIVE_INFINITY, max(0f, crossAvail - item.marginCross),
                        ),
                    )
                }
            }
            item.hypothetical = clamp(item.base, item.minMain, item.maxMain)
            item.main = item.hypothetical
            items.add(item)
        }

        // --- 2. Break into lines ------------------------------------------------------------
        val lines = ArrayList<List<Item>>()
        if (!wrap) {
            lines.add(items)
        } else {
            val limit = mainKnown ?: mainAvail
            var current = ArrayList<Item>()
            var used = 0f
            for (item in items) {
                val extent = item.hypothetical + item.marginMain
                if (current.isNotEmpty() && used + gapMain + extent > limit + 0.01f) {
                    lines.add(current)
                    current = ArrayList()
                    used = 0f
                }
                used += (if (current.isEmpty()) 0f else gapMain) + extent
                current.add(item)
            }
            lines.add(current)
        }

        // --- 3. Resolve flexible lengths along the main axis --------------------------------
        fun automaticMinimum(item: Item): Float {
            val cs = item.node.style
            val overflow = if (isRow) cs.overflowX else cs.overflowY
            return when {
                overflow != Overflow.Visible -> 0f
                !item.contentBased -> 0f
                isRow -> min(
                    item.base,
                    mainOf(measureItem(item, null, item.knownCross, 0f, max(0f, crossAvail - item.marginCross))),
                )
                else -> item.base
            }
        }

        var contentMain = 0f
        for (line in lines) {
            val gaps = gapMain * max(0, line.size - 1)
            var hypotheticalSum = gaps
            for (item in line) hypotheticalSum += item.hypothetical + item.marginMain
            val target = mainKnown ?: clamp(
                if (mainAvail.isFinite()) min(hypotheticalSum, mainAvail) else hypotheticalSum,
                minInnerMain, maxInnerMain,
            )
            resolveFlexible(line, target, gaps, hypotheticalSum, ::automaticMinimum)
            var used = gaps
            for (item in line) used += item.main + item.marginMain
            contentMain = max(contentMain, used)
        }
        val innerMain = mainKnown ?: clamp(contentMain, minInnerMain, maxInnerMain)

        // --- 4. Cross sizes -----------------------------------------------------------------
        val lineCross = FloatArray(lines.size)
        var contentCross = gapCross * max(0, lines.size - 1)
        for ((index, line) in lines.withIndex()) {
            var extent = 0f
            for (item in line) {
                item.cross = item.knownCross ?: clamp(
                    crossOf(measureItem(item, item.main, null, item.main, max(0f, crossAvail - item.marginCross))),
                    item.minCross, item.maxCross,
                )
                extent = max(extent, item.cross + item.marginCross)
            }
            lineCross[index] = extent
            contentCross += extent
        }
        val innerCross = crossKnown ?: clamp(contentCross, minInnerCross, maxInnerCross)
        if (!wrap) lineCross[0] = innerCross
        for ((index, line) in lines.withIndex()) {
            for (item in line) {
                if (item.stretch) {
                    item.cross = clamp(max(0f, lineCross[index] - item.marginCross), item.minCross, item.maxCross)
                }
            }
        }

        val outerW = w ?: ((if (isRow) innerMain else innerCross) + pb.horizontal)
        val outerH = h ?: ((if (isRow) innerCross else innerMain) + pb.vertical)
        if (!perform) return Size(outerW, outerH)

        // --- 5. Position children -----------------------------------------------------------
        val finalInnerW = max(0f, outerW - pb.horizontal)
        val finalInnerH = max(0f, outerH - pb.vertical)
        val mainStart = if (isRow) pb.left else pb.top
        var crossCursor = if (isRow) pb.top else pb.left
        // Boxed once instead of once per child.
        val childParentW: Float? = finalInnerW
        val childParentH: Float? = finalInnerH
        var extentX = 0f
        var extentY = 0f
        for ((index, line) in lines.withIndex()) {
            val count = line.size
            var used = gapMain * max(0, count - 1)
            for (item in line) used += item.main + item.marginMain
            val free = innerMain - used
            var lead = 0f
            var between = gapMain
            when (if (isBlock) Justify.Start else s.justify) {
                Justify.Start -> {}
                Justify.Center -> lead = free / 2f
                Justify.End -> lead = free
                Justify.SpaceBetween -> if (count > 1 && free > 0f) between += free / (count - 1)
                Justify.SpaceAround -> if (count > 0 && free > 0f) {
                    val space = free / count
                    lead = space / 2f
                    between += space
                }
                Justify.SpaceEvenly -> if (free > 0f) {
                    val space = free / (count + 1)
                    lead = space
                    between += space
                }
            }
            var mainCursor = mainStart + lead
            for (item in line) {
                val crossFree = lineCross[index] - item.cross - item.marginCross
                val crossOffset = when (item.align) {
                    Align.Center -> crossFree / 2f
                    Align.End -> crossFree
                    else -> 0f
                }
                val mainPos = mainCursor + item.marginMainStart
                val crossPos = crossCursor + item.marginCrossStart + crossOffset
                val child = item.node
                // The margins come from the item, not from the child's style: with thousands of
                // children, every further object fetched per child is what this loop costs.
                if (isRow) {
                    layoutNode(child, item.main, item.cross, item.main, item.cross, childParentW, childParentH, true, pass)
                    child.x = mainPos
                    child.y = crossPos
                    extentX = max(extentX, mainPos + child.width + item.marginMainEnd)
                    extentY = max(extentY, crossPos + child.height + item.marginCrossEnd)
                } else {
                    layoutNode(child, item.cross, item.main, item.cross, item.main, childParentW, childParentH, true, pass)
                    child.x = crossPos
                    child.y = mainPos
                    extentX = max(extentX, crossPos + child.width + item.marginCrossEnd)
                    extentY = max(extentY, mainPos + child.height + item.marginMainEnd)
                }
                mainCursor += item.main + item.marginMain + between
            }
            crossCursor += lineCross[index] + gapCross
        }
        node.contentWidth = max(outerW, extentX + s.padding.right + s.borderWidths.right)
        node.contentHeight = max(outerH, extentY + s.padding.bottom + s.borderWidths.bottom)

        // --- 6. Absolutely positioned children, against the padding box ----------------------
        if (!hasAbsolute) return Size(outerW, outerH)
        val border = s.borderWidths
        val boxW = max(0f, outerW - border.horizontal)
        val boxH = max(0f, outerH - border.vertical)
        for (child in node.children) {
            val cs = child.style
            if (cs.display == Display.None || cs.position != Position.Absolute) continue
            val mg = cs.margin
            val left = cs.left.resolve(boxW)
            val right = cs.right.resolve(boxW)
            val top = cs.top.resolve(boxH)
            val bottom = cs.bottom.resolve(boxH)
            val knownChildW = cs.width.resolve(boxW)
                ?: if (left != null && right != null) max(0f, boxW - left - right - mg.horizontal) else null
            val knownChildH = cs.height.resolve(boxH)
                ?: if (top != null && bottom != null) max(0f, boxH - top - bottom - mg.vertical) else null
            val size = layoutNode(child, knownChildW, knownChildH, boxW, boxH, boxW, boxH, true, pass)
            child.x = border.left + when {
                left != null -> left + mg.left
                right != null -> boxW - right - size.width - mg.right
                else -> s.padding.left + mg.left
            }
            child.y = border.top + when {
                top != null -> top + mg.top
                bottom != null -> boxH - bottom - size.height - mg.bottom
                else -> s.padding.top + mg.top
            }
        }
        return Size(outerW, outerH)
    }

    /** The "resolve flexible lengths" loop of the flexbox spec for a single line. */
    private fun resolveFlexible(
        line: List<Item>,
        target: Float,
        gaps: Float,
        hypotheticalSum: Float,
        automaticMinimum: (Item) -> Float,
    ) {
        val growing = target > hypotheticalSum
        if (abs(target - hypotheticalSum) < 0.001f) {
            for (item in line) item.main = item.hypothetical
            return
        }
        for (item in line) {
            val factor = if (growing) item.grow else item.shrink
            item.main = item.hypothetical
            item.frozen = factor == 0f ||
                (growing && item.base > item.hypothetical) || (!growing && item.base < item.hypothetical)
            if (!item.frozen && !growing) item.effectiveMin = item.minMain ?: automaticMinimum(item)
        }
        repeat(line.size + 1) {
            var free = target - gaps
            var factorSum = 0f
            var unfrozen = 0
            for (item in line) {
                free -= item.marginMain + (if (item.frozen) item.main else item.base)
                if (!item.frozen) {
                    unfrozen++
                    factorSum += if (growing) item.grow else item.shrink * item.base
                }
            }
            if (unfrozen == 0) return
            if (factorSum <= 0f) {
                for (item in line) if (!item.frozen) { item.main = item.hypothetical; item.frozen = true }
                return
            }
            var totalViolation = 0f
            for (item in line) {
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
            for (item in line) {
                if (item.frozen) continue
                if ((totalViolation > 0f && item.violation > 0f) || (totalViolation < 0f && item.violation < 0f)) {
                    item.frozen = true
                }
            }
        }
    }
}

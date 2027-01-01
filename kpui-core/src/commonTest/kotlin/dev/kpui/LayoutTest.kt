package dev.kpui

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LayoutTest {
    private fun box(vararg children: LayoutNode, style: Style.() -> Unit = {}): LayoutNode =
        LayoutNode(Style().apply(style), children.toList())

    private fun leaf(width: Float, height: Float): LayoutNode =
        LayoutNode(Style(), measure = { kw, kh, _, _ -> Size(kw ?: width, kh ?: height) })

    private fun assertBox(node: LayoutNode, x: Float, y: Float, width: Float, height: Float) {
        assertEquals(listOf(x, y, width, height), listOf(node.x, node.y, node.width, node.height))
    }

    @Test
    fun rowPlacesFixedChildrenWithGap() {
        val a = box { width = 50.px; height = 20.px }
        val b = box { width = 30.px; height = 40.px }
        val root = box(a, b) { display = Display.Flex; gapX = 10f; alignItems = Align.Start }
        Layout.compute(root, 200f, 100f)
        assertBox(a, 0f, 0f, 50f, 20f)
        assertBox(b, 60f, 0f, 30f, 40f)
    }

    @Test
    fun anAspectRatioGivesTheSideThatIsNotKnown() {
        // A width of its own: as high as the ratio says.
        val page = box { width = 200.px; aspectRatio = 2f }
        // Stretched across a column: the column's width, then its height from that.
        val photo = box { aspectRatio = 4f / 3f }
        // A height of its own in a row: its width follows.
        val square = box { height = 50.px; aspectRatio = 1f }
        val tall = box(square) { display = Display.Flex; alignItems = Align.Start }
        val column = box(page, photo, tall) { display = Display.Flex; direction = FlexDirection.Column }
        Layout.compute(column, 300f, 800f)
        assertEquals(listOf(200f, 100f), listOf(page.width, page.height))
        assertEquals(listOf(300f, 225f), listOf(photo.width, photo.height))
        assertEquals(listOf(50f, 50f), listOf(square.width, square.height))
        assertEquals(325f, tall.y)
        // A limit wins over the ratio.
        val capped = box { width = 200.px; maxHeight = 40.px; aspectRatio = 2f }
        Layout.compute(box(capped) { display = Display.Flex; alignItems = Align.Start }, 300f, 300f)
        assertEquals(40f, capped.height)
    }

    @Test
    fun growSharesFreeSpaceByFactor() {
        val a = box { grow = 1f; basis = Px.Zero }
        val b = box { grow = 3f; basis = Px.Zero }
        val root = box(a, b) { display = Display.Flex }
        Layout.compute(root, 400f, 100f)
        assertBox(a, 0f, 0f, 100f, 100f)
        assertBox(b, 100f, 0f, 300f, 100f)
    }

    @Test
    fun aWeightSharesTheRoomWhateverIsInside() {
        val root = div {
            row()
            div { flex1(); div { w(300.px) } }
            div { flexWeight(3f) }
        }
        val styles = root.children.map { (it as Div).style }
        val a = box(box { width = 300.px }) { grow = styles[0].grow; shrink = styles[0].shrink; basis = styles[0].basis; minWidth = 0.px }
        val b = box { grow = styles[1].grow; shrink = styles[1].shrink; basis = styles[1].basis }
        Layout.compute(box(a, b) { display = Display.Flex }, 400f, 100f)
        assertEquals(listOf(100f, 300f), listOf(a.width, b.width))
    }

    @Test
    fun fixedSizesShrinkProportionallyWhenTheyOverflow() {
        val a = box { width = 200.px }
        val b = box { width = 100.px }
        val root = box(a, b) { display = Display.Flex }
        Layout.compute(root, 150f, 50f)
        assertEquals(100f, a.width)
        assertEquals(50f, b.width)
    }

    @Test
    fun shrinkZeroKeepsSize() {
        val a = box { width = 200.px; shrink = 0f }
        val b = box { width = 100.px }
        val root = box(a, b) { display = Display.Flex }
        Layout.compute(root, 250f, 50f)
        assertEquals(200f, a.width)
        assertEquals(50f, b.width)
    }

    @Test
    fun columnStretchesChildrenAcross() {
        val a = box { height = 30.px }
        val b = box { height = 20.px; width = 40.px }
        val root = box(a, b) { display = Display.Flex; direction = FlexDirection.Column; gapY = 5f }
        Layout.compute(root, 120f, 300f)
        assertBox(a, 0f, 0f, 120f, 30f)
        assertBox(b, 0f, 35f, 40f, 20f)
    }

    @Test
    fun centerAlignsOnBothAxes() {
        val child = box { width = 40.px; height = 20.px }
        val root = box(child) { display = Display.Flex; alignItems = Align.Center; justify = Justify.Center }
        Layout.compute(root, 100f, 100f)
        assertBox(child, 30f, 40f, 40f, 20f)
    }

    @Test
    fun spaceBetweenPushesChildrenApart() {
        val a = box { width = 20.px }
        val b = box { width = 20.px }
        val c = box { width = 20.px }
        val root = box(a, b, c) { display = Display.Flex; justify = Justify.SpaceBetween }
        Layout.compute(root, 100f, 10f)
        assertEquals(listOf(0f, 40f, 80f), listOf(a.x, b.x, c.x))
    }

    @Test
    fun paddingAndBorderShrinkTheContentBox() {
        val child = box { grow = 1f }
        val root = box(child) {
            display = Display.Flex
            padding = Edges.all(10f)
            borderWidths = Edges.all(2f)
        }
        Layout.compute(root, 100f, 60f)
        assertBox(child, 12f, 12f, 76f, 36f)
    }

    @Test
    fun marginsOffsetAndSeparate() {
        val a = box { width = 10.px; height = 10.px; margin = Edges(5f, 5f, 5f, 5f) }
        val b = box { width = 10.px; height = 10.px }
        val root = box(a, b) { display = Display.Flex; alignItems = Align.Start }
        Layout.compute(root, 100f, 100f)
        assertBox(a, 5f, 5f, 10f, 10f)
        assertEquals(20f, b.x)
    }

    @Test
    fun blockStacksChildrenAtFullWidth() {
        val a = leaf(30f, 12f)
        val b = leaf(50f, 18f)
        val root = box(a, b)
        Layout.compute(root, 200f, 200f)
        assertBox(a, 0f, 0f, 200f, 12f)
        assertBox(b, 0f, 12f, 200f, 18f)
    }

    @Test
    fun aBlockCentersItsStackWhenAskedTo() {
        // An avatar's initials in a plain box: no row() needed for center() to work.
        val a = leaf(30f, 12f)
        val b = leaf(50f, 18f)
        val root = box(a, b) { alignItems = Align.Center; justify = Justify.Center }
        Layout.compute(root, 100f, 100f)
        // Still stacked: the pair is 30 tall, centred as a whole, each child across on its own.
        assertBox(a, 35f, 35f, 30f, 12f)
        assertBox(b, 25f, 47f, 50f, 18f)
    }

    @Test
    fun aBlockChildCanAlignItself() {
        val a = leaf(30f, 12f)
        val b = LayoutNode(Style().apply { alignSelf = Align.End }, measure = { kw, kh, _, _ -> Size(kw ?: 50f, kh ?: 18f) })
        val root = box(a, b) { justify = Justify.End }
        Layout.compute(root, 100f, 100f)
        assertBox(a, 0f, 70f, 100f, 12f)
        assertBox(b, 50f, 82f, 50f, 18f)
    }

    @Test
    fun containerTakesTheSizeOfItsContent() {
        val a = leaf(30f, 12f)
        val b = leaf(50f, 18f)
        val inner = box(a, b) { display = Display.Flex; gapX = 4f; padding = Edges.all(3f) }
        val root = box(inner) { display = Display.Flex; alignItems = Align.Start }
        Layout.compute(root, 300f, 300f)
        assertBox(inner, 0f, 0f, 90f, 24f)
    }

    @Test
    fun percentagesResolveAgainstTheParent() {
        val child = box { width = Fraction(0.5f); height = Fraction(0.25f) }
        val root = box(child) { display = Display.Flex; alignItems = Align.Start }
        Layout.compute(root, 200f, 80f)
        assertBox(child, 0f, 0f, 100f, 20f)
    }

    @Test
    fun minAndMaxClampFlexedSizes() {
        val a = box { grow = 1f; maxWidth = 60.px }
        val b = box { grow = 1f }
        val root = box(a, b) { display = Display.Flex }
        Layout.compute(root, 200f, 10f)
        assertEquals(60f, a.width)
        assertEquals(140f, b.width)
    }

    @Test
    fun wrapStartsANewLine() {
        val items = List(3) { box { width = 60.px; height = 20.px } }
        val root = box(*items.toTypedArray()) { display = Display.Flex; wrap = true; gapX = 10f; gapY = 5f }
        Layout.compute(root, 140f, 200f)
        assertBox(items[0], 0f, 0f, 60f, 20f)
        assertBox(items[1], 70f, 0f, 60f, 20f)
        assertBox(items[2], 0f, 25f, 60f, 20f)
    }

    @Test
    fun absoluteChildrenUseInsets() {
        val pinned = box { position = Position.Absolute; right = 10.px; bottom = 5.px; width = 20.px; height = 20.px }
        val stretched = box { position = Position.Absolute; left = 4.px; right = 4.px; top = 4.px; height = 8.px }
        val flow = box { height = 10.px }
        val root = box(pinned, stretched, flow)
        Layout.compute(root, 100f, 100f)
        assertBox(pinned, 70f, 75f, 20f, 20f)
        assertBox(stretched, 4f, 4f, 92f, 8f)
        assertBox(flow, 0f, 0f, 100f, 10f)
    }

    @Test
    fun anAbsoluteBoxKeepsToItsSmallestAndLargestSize() {
        val sized = box {
            position = Position.Absolute
            width = 500.px; maxWidth = 300.px; height = 10.px; minHeight = 40.px
        }
        val half = box {
            position = Position.Absolute; left = 0.px; right = 0.px; bottom = 0.px
            width = 100.percent; maxWidth = 50.percent; height = 10.px
        }
        // A sheet as wide as the window on a phone and no wider than 300 on a desktop, where
        // its margins centre it.
        val sheet = box {
            position = Position.Absolute; left = 0.px; top = 0.px; right = 0.px; bottom = 0.px
            maxWidth = 300.px; maxHeight = 50.px; margin = Edges.all(autoM)
        }
        Layout.compute(box(sized, half, sheet), 1000f, 100f)
        assertBox(sized, 0f, 0f, 300f, 40f)
        assertBox(half, 0f, 90f, 500f, 10f)
        assertBox(sheet, 350f, 25f, 300f, 50f)
    }

    @Test
    fun aSizeBelowZeroCountsAsZero() {
        // What `w((room - 40).px)` gives in a window narrower than 40.
        val gone = box { width = (-20).px; height = (-10).px }
        val next = box { width = 10.px; height = 10.px }
        val limited = box { width = 30.px; maxWidth = (-5).px; height = 10.px; maxHeight = (-5).px }
        val last = box { width = 10.px; height = 10.px }
        val pinned = box { position = Position.Absolute; left = 50.px; top = 0.px; width = (-8).px; height = (-8).px }
        val row = box(gone, next, limited, last, pinned) { display = Display.Flex; alignItems = Align.Start }
        Layout.compute(row, 100f, 100f)
        assertBox(gone, 0f, 0f, 0f, 0f)
        assertBox(next, 0f, 0f, 10f, 10f)
        assertBox(limited, 10f, 0f, 0f, 0f)
        assertBox(last, 10f, 0f, 10f, 10f)
        assertBox(pinned, 50f, 0f, 0f, 0f)

        val above = box { height = (-20).px; basis = (-20).px }
        val below = box { height = 10.px }
        val column = box(above, below) { display = Display.Flex; direction = FlexDirection.Column }
        Layout.compute(column, 100f, 100f)
        assertBox(above, 0f, 0f, 100f, 0f)
        assertBox(below, 0f, 0f, 100f, 10f)
    }

    @Test
    fun hiddenChildrenTakeNoSpace() {
        val hidden = box { display = Display.None; width = 50.px }
        val visible = box { width = 20.px }
        val root = box(hidden, visible) { display = Display.Flex }
        Layout.compute(root, 100f, 10f)
        assertEquals(0f, visible.x)
    }

    @Test
    fun scrollContainerKeepsChildSizesAndReportsContentExtent() {
        val rows = List(5) { box { height = 40.px } }
        val root = box(*rows.toTypedArray()) {
            display = Display.Flex
            direction = FlexDirection.Column
            overflowY = Overflow.Scroll
        }
        Layout.compute(root, 100f, 100f)
        assertEquals(40f, rows[0].height)
        assertEquals(160f, rows[4].y)
        assertEquals(200f, root.contentHeight)
    }

    @Test
    fun contentSizedChildDoesNotShrinkBelowItsContentInAColumn() {
        val text = leaf(80f, 30f)
        val filler = box { grow = 1f; basis = Px.Zero }
        val root = box(text, filler) { display = Display.Flex; direction = FlexDirection.Column }
        Layout.compute(root, 100f, 20f)
        assertEquals(30f, text.height)
    }

    @Test
    fun aColumnThatGetsItsWidthFromItsContentMeasuresItsChildrenAtThatWidth() {
        // A dialog: as wide as what is in it, but at least 280. Its row has a name that takes
        // the room left beside a button, so asked on its own the row is as wide as the button.
        fun name() = words(6) { grow = 1f; shrink = 1f; basis = Px.Zero }
        fun row(name: LayoutNode) = box(name, leaf(40f, 20f)) { display = Display.Flex }
        // Where a dialog is: in the middle of a page, which asks it for its width and its height at once.
        fun page(child: LayoutNode) =
            box(child) { display = Display.Flex; direction = FlexDirection.Column; alignItems = Align.Start }

        val widened = row(name())
        val dialog = box(widened) { display = Display.Flex; direction = FlexDirection.Column; minWidth = 280.px }
        Layout.compute(page(dialog), 400f, 400f)
        assertBox(widened, 0f, 0f, 280f, 20f)
        assertBox(dialog, 0f, 0f, 280f, 20f)

        // The same when its widest child gives the width, and with what comes after the row.
        val beside = row(name())
        val wide = leaf(200f, 10f)
        val last = leaf(50f, 10f)
        val column = box(wide, beside, last) { display = Display.Flex; direction = FlexDirection.Column }
        Layout.compute(page(column), 400f, 400f)
        assertBox(beside, 0f, 10f, 200f, 20f)
        assertEquals(30f, last.y)
        assertBox(column, 0f, 0f, 200f, 40f)

        // A block does it as a column does.
        val inBlock = row(name())
        val block = box(inBlock) { minWidth = 280.px }
        Layout.compute(page(block), 400f, 400f)
        assertBox(block, 0f, 0f, 280f, 20f)

        // And a box that is placed by its edges, as a popover is.
        val inPopover = row(name())
        val popover = box(inPopover) {
            display = Display.Flex; direction = FlexDirection.Column; minWidth = 280.px
            position = Position.Absolute; left = 10.px; top = 10.px
        }
        Layout.compute(box(popover), 400f, 400f)
        assertBox(popover, 10f, 10f, 280f, 20f)

        // A child that keeps its own width keeps its height too.
        val own = words(6) { alignSelf = Align.Start; maxWidth = 30.px }
        val keeps = box(own, leaf(200f, 10f)) { display = Display.Flex; direction = FlexDirection.Column }
        Layout.compute(page(keeps), 400f, 400f)
        assertBox(own, 0f, 0f, 30f, 20f)
    }

    // -----------------------------------------------------------------------------------------
    // Measurements kept across passes
    // -----------------------------------------------------------------------------------------

    /** Like text: 60 wide on one line, wraps down to 10 and gets taller as it gets narrower. */
    private fun textLike(calls: IntArray): LayoutNode = LayoutNode(Style(), measure = { kw, _, aw, _ ->
        calls[0]++
        val width = kw ?: aw.coerceIn(10f, 60f)
        Size(width, if (width >= 60f) 10f else 10f * kotlin.math.ceil(60f / width))
    })

    /** [depth] containers inside each other, each with two texts next to the inner container. */
    private fun nested(depth: Int, calls: IntArray, style: Style.(Int) -> Unit): LayoutNode {
        var node = LayoutNode(Style().apply { style(0) }, listOf(textLike(calls), textLike(calls)))
        for (level in 1..depth) {
            node = LayoutNode(Style().apply { style(level) }, listOf(textLike(calls), textLike(calls), node))
        }
        return node
    }

    private fun mostMeasurements(node: LayoutNode): Int =
        maxOf(node.measuredCount, node.children.maxOfOrNull { mostMeasurements(it) } ?: 0)

    @Test
    fun deepTreesAreMeasuredOncePerQuestion() {
        // These ask a node more questions in one pass than a small cache holds. An answer that
        // is dropped in between is computed again at every level, 100 000 times and more here.
        val layouts = mapOf<String, Style.(Int) -> Unit>(
            "centred rows" to { display = Display.Flex; alignItems = Align.Center },
            "wrapping rows" to { display = Display.Flex; wrap = true },
            "rows and columns" to { level ->
                display = Display.Flex
                direction = if (level % 2 == 0) FlexDirection.Row else FlexDirection.Column
            },
        )
        for ((name, style) in layouts) {
            val calls = IntArray(1)
            Layout.compute(nested(16, calls, style), 300f, 200f)
            assertEquals(true, calls[0] < 5_000, "$name: ${calls[0]} measure calls")
        }
    }

    @Test
    fun aTreeLaidOutAgainKeepsOnlyTheMeasurementsItStillUses() {
        val calls = IntArray(1)
        val root = nested(8, calls) { display = Display.Flex; alignItems = Align.Center }
        Layout.compute(root, 300f, 200f)
        val onePass = mostMeasurements(root)

        // The same question again: nothing is measured, nothing is laid out.
        calls[0] = 0
        val passes = root.layoutPass
        Layout.compute(root, 300f, 200f)
        assertEquals(0, calls[0])
        assertEquals(passes, root.layoutPass)

        // A window being resized asks a new question in every frame.
        for (width in 301..360) Layout.compute(root, width.toFloat(), 200f)
        assertEquals(true, mostMeasurements(root) <= 2 * onePass + 8, "kept ${mostMeasurements(root)} of $onePass")

        // And what it kept still gives the same layout as a fresh tree.
        val fresh = nested(8, IntArray(1)) { display = Display.Flex; alignItems = Align.Center }
        Layout.compute(fresh, 360f, 200f)
        fun geometry(node: LayoutNode): List<Float> =
            listOf(node.x, node.y, node.width, node.height) + node.children.flatMap { geometry(it) }
        assertEquals(geometry(fresh), geometry(root))
    }

    @Test
    fun contentExtentIncludesTheMarginsOfTheLastChild() {
        val wide = box { width = 150.px; height = 20.px; margin = Edges(0f, 7f, 0f, 0f) }
        val row = box(wide) { display = Display.Flex; width = 100.px; overflowX = Overflow.Scroll }
        val tall = box { width = 20.px; height = 150.px; margin = Edges(0f, 0f, 9f, 0f) }
        val column = box(tall) {
            display = Display.Flex; direction = FlexDirection.Column; height = 100.px; overflowY = Overflow.Scroll
        }
        val block = box(box { height = 150.px; margin = Edges(0f, 0f, 5f, 0f) }) { height = 100.px; overflowY = Overflow.Scroll }
        Layout.compute(box(row, column, block), 400f, 400f)
        assertEquals(157f, row.contentWidth)
        assertEquals(159f, column.contentHeight)
        assertEquals(155f, block.contentHeight)
    }

    /** A leaf [width] by [height] whose content has its first baseline at [baseline]. */
    private fun texty(width: Float, height: Float, baseline: Float, style: Style.() -> Unit = {}): LayoutNode =
        LayoutNode(Style().apply(style), measure = { kw, kh, _, _ -> Size(kw ?: width, kh ?: height) }).apply {
            this.baseline = BaselineFunction { _, _ -> baseline }
        }

    @Test
    fun aRowLinesUpTheFirstBaselinesOfItsChildren() {
        val small = texty(40f, 20f, 16f)
        val large = texty(30f, 40f, 30f)
        // No baseline: it stands on its bottom edge.
        val image = leaf(20f, 10f)
        val row = box(small, large, image) { display = Display.Flex; gapX = 5f; alignItems = Align.Baseline }
        Layout.compute(box(row) { display = Display.Flex; alignItems = Align.Start }, 300f, 300f)
        assertBox(small, 0f, 14f, 40f, 20f)
        assertBox(large, 45f, 0f, 30f, 40f)
        assertBox(image, 80f, 20f, 20f, 10f)
        // 30 above the shared baseline (the large text), 10 below it (also the large text).
        assertBox(row, 0f, 0f, 100f, 40f)
    }

    @Test
    fun anItemThatHangsBelowTheBaselineMakesTheRowTaller() {
        val a = texty(10f, 20f, 16f)
        // Its baseline is high up in a tall box: 4 above, 46 below.
        val b = texty(10f, 50f, 4f)
        val row = box(a, b) { display = Display.Flex; alignItems = Align.Baseline }
        Layout.compute(box(row) { display = Display.Flex; alignItems = Align.Start }, 300f, 300f)
        assertBox(a, 0f, 0f, 10f, 20f)
        assertBox(b, 10f, 12f, 10f, 50f)
        assertEquals(62f, row.height)
    }

    @Test
    fun paddingBorderAndMarginsCountTowardsTheBaseline() {
        // Content baseline 10, below 5 of padding and 2 of border: 17 from the top of its box.
        val padded = texty(30f, 20f, 10f) { padding = Edges(5f, 0f, 0f, 0f); borderWidths = Edges.all(2f) }
        // 20 from the top of its box, and 6 of margin above that.
        val plain = texty(30f, 24f, 20f) { margin = Edges(6f, 0f, 0f, 0f) }
        val row = box(padded, plain) { display = Display.Flex; alignItems = Align.Baseline }
        Layout.compute(box(row) { display = Display.Flex; alignItems = Align.Start }, 300f, 300f)
        // The measured size of the padded leaf is its content plus insets: 30 + 4 by 20 + 5 + 4.
        assertBox(padded, 0f, 9f, 34f, 29f)
        assertBox(plain, 34f, 6f, 30f, 24f)
    }

    @Test
    fun aBoxTakesTheBaselineOfItsFirstChild() {
        val label = texty(40f, 20f, 15f)
        // A card: a title on top of a second line, inside padding. Its baseline is the title's.
        val title = texty(60f, 30f, 24f)
        val card = box(title, texty(60f, 20f, 15f)) { padding = Edges.all(8f) }
        val row = box(label, card) { display = Display.Flex; alignItems = Align.Baseline }
        Layout.compute(box(row) { display = Display.Flex; alignItems = Align.Start }, 300f, 300f)
        // The card's baseline is 8 + 24 = 32 from its top; the label's 15.
        assertBox(card, 40f, 0f, 76f, 66f)
        assertBox(label, 0f, 17f, 40f, 20f)
    }

    @Test
    fun aRowInsideTakesTheBaselineOfItsFirstChildThatHasOne() {
        // An input: an icon first, then its text, in a row of their own.
        val icon = leaf(16f, 16f)
        val text = texty(80f, 20f, 15f)
        val input = box(icon, text) { display = Display.Flex; alignItems = Align.Center; padding = Edges.all(6f) }
        val label = texty(40f, 20f, 15f)
        val row = box(label, input) { display = Display.Flex; alignItems = Align.Baseline }
        Layout.compute(box(row) { display = Display.Flex; alignItems = Align.Start }, 300f, 300f)
        // The input is 32 tall, its text at 6 from its top: baseline 21. The label moves down 6.
        assertBox(input, 40f, 0f, 108f, 32f)
        assertBox(label, 0f, 6f, 40f, 20f)
    }

    @Test
    fun selfBaselineAlignsOnlyTheItemsThatAskForIt() {
        val a = texty(10f, 20f, 16f) { alignSelf = Align.Baseline }
        val b = texty(10f, 40f, 30f) { alignSelf = Align.Baseline }
        val c = texty(10f, 10f, 8f)
        val row = box(a, b, c) { display = Display.Flex; alignItems = Align.End; height = 60.px }
        Layout.compute(box(row) { display = Display.Flex; alignItems = Align.Start }, 300f, 300f)
        // The baseline items line up at the start of the line; the other one keeps its own alignment.
        assertBox(a, 0f, 14f, 10f, 20f)
        assertBox(b, 10f, 0f, 10f, 40f)
        assertBox(c, 20f, 50f, 10f, 10f)
    }

    @Test
    fun inAColumnOrABlockBaselineActsAsStart() {
        val a = texty(40f, 20f, 16f)
        val b = texty(60f, 20f, 16f)
        val column = box(a, b) { display = Display.Flex; direction = FlexDirection.Column; alignItems = Align.Baseline; width = 100.px }
        val c = texty(40f, 20f, 16f)
        val block = box(c) { alignItems = Align.Baseline; width = 100.px }
        Layout.compute(box(column, block) { display = Display.Flex; alignItems = Align.Start }, 300f, 300f)
        assertBox(a, 0f, 0f, 40f, 20f)
        assertBox(b, 0f, 20f, 60f, 20f)
        assertBox(c, 0f, 0f, 40f, 20f)
    }

    @Test
    fun eachWrappedLineHasABaselineOfItsOwn() {
        val a = texty(60f, 20f, 16f)
        val b = texty(60f, 30f, 24f)
        val c = texty(60f, 20f, 16f)
        val d = texty(60f, 40f, 10f)
        val row = box(a, b, c, d) { display = Display.Flex; wrap = true; width = 130.px; alignItems = Align.Baseline }
        Layout.compute(box(row) { display = Display.Flex; alignItems = Align.Start }, 300f, 300f)
        // Line 1: baseline at 24, 30 tall. Line 2: c 16 above, d 30 below it: 46 tall.
        assertBox(a, 0f, 8f, 60f, 20f)
        assertBox(b, 60f, 0f, 60f, 30f)
        assertBox(c, 0f, 30f, 60f, 20f)
        assertBox(d, 60f, 36f, 60f, 40f)
        assertEquals(76f, row.height)
    }

    @Test
    fun aKeptRowIsLaidOutAgainWhenAChildsBaselineMovesAtTheSameSize() {
        val label = texty(40f, 20f, 15f)
        val old = texty(40f, 20f, 15f)
        val children = mutableListOf(label, old)
        val row = LayoutNode(Style().apply { display = Display.Flex; alignItems = Align.Baseline }, children)
        val root = box(row) { display = Display.Flex; alignItems = Align.Start }
        val engine = LayoutEngine()
        engine.compute(root, 300f, 300f)
        assertBox(label, 0f, 0f, 40f, 20f)

        // The same size, the glyphs lower: a larger font in a box of fixed height, say.
        val fresh = texty(40f, 20f, 19f)
        children[1] = fresh
        fresh.parent = row
        val replaced = ReplacedNodes().apply { add(row, 1, old) }
        engine.compute(root, 300f, 300f, replaced)
        assertBox(label, 0f, 4f, 40f, 20f)
        assertBox(fresh, 40f, 0f, 40f, 20f)
        assertEquals(24f, row.height)
    }

    // --- Grid (L1) -------------------------------------------------------------------------

    private fun grid(vararg children: LayoutNode, style: Style.() -> Unit): LayoutNode =
        box(*children) { display = Display.Grid; style() }

    private val equal = minmax(Px.Zero, 1.fr)

    /** [count] words of [word] wide on lines of [lineHeight]: wraps to the width it is given. */
    private fun words(count: Int, word: Float = 10f, lineHeight: Float = 10f, style: Style.() -> Unit = {}): LayoutNode =
        LayoutNode(Style().apply(style), measure = { kw, _, aw, _ ->
            val room = kw ?: aw
            val perLine = max(1, min(count, floor(room / word).toInt()))
            Size(kw ?: perLine * word, ((count + perLine - 1) / perLine) * lineHeight)
        })

    @Test
    fun gridFillsEqualColumnsRowByRow() {
        val a = leaf(0f, 20f)
        val b = leaf(0f, 30f)
        val c = leaf(0f, 10f)
        val d = leaf(0f, 40f)
        val e = leaf(0f, 10f)
        val g = grid(a, b, c, d, e) { gridColumns = listOf(equal, equal, equal); gapX = 10f; gapY = 5f }
        Layout.compute(box(g), 320f, 500f)
        assertBox(a, 0f, 0f, 100f, 30f)
        assertBox(b, 110f, 0f, 100f, 30f)
        assertBox(c, 220f, 0f, 100f, 30f)
        assertBox(d, 0f, 35f, 100f, 40f)
        assertBox(e, 110f, 35f, 100f, 40f)
        assertBox(g, 0f, 0f, 320f, 75f)
    }

    @Test
    fun gridHasAsManyColumnsAsFit() {
        val tiles = List(5) { leaf(0f, 20f) }
        val g = grid(*tiles.toTypedArray()) { gridColumnFit = 100f; gapX = 10f; gapY = 5f }
        Layout.compute(box(g), 320f, 500f)
        assertBox(tiles[2], 220f, 0f, 100f, 20f)
        assertBox(tiles[4], 110f, 25f, 100f, 20f)
        assertBox(g, 0f, 0f, 320f, 45f)

        // A pixel less and there are two, which share what is left.
        Layout.compute(box(g), 319f, 500f)
        assertBox(tiles[1], 164.5f, 0f, 154.5f, 20f)
        assertBox(tiles[2], 0f, 25f, 154.5f, 20f)
        assertEquals(70f, g.height)

        // Narrower than one column, it still has one, and nothing sticks out.
        Layout.compute(box(g), 60f, 500f)
        assertBox(tiles[1], 0f, 25f, 60f, 20f)

        // Few children do not stretch over the row, and one can ask for all of it.
        val a = leaf(0f, 20f)
        val wide = leaf(0f, 10f).apply { style.gridColumnStart = 1; style.gridColumnSpan = -1 }
        Layout.compute(box(grid(a, wide) { gridColumnFit = 100f; gapX = 10f }), 320f, 500f)
        assertBox(a, 0f, 0f, 100f, 20f)
        assertBox(wide, 0f, 20f, 320f, 10f)
    }

    @Test
    fun aGridOfColumnsThatFitInsidePaddingAndARowTakesTheRoomItGets() {
        val tiles = List(3) { leaf(0f, 20f) }
        val side = leaf(100f, 10f).apply { style.shrink = 0f }
        val g = grid(*tiles.toTypedArray()) { gridColumnFit = 90f; padding = Edges.all(10f); grow = 1f; basis = 0.px; minWidth = 0.px }
        Layout.compute(box(side, g) { display = Display.Flex; alignItems = Align.Start }, 300f, 500f)
        assertBox(g, 100f, 0f, 200f, 60f)
        assertBox(tiles[1], 100f, 10f, 90f, 20f)
        assertBox(tiles[2], 10f, 30f, 90f, 20f)
    }

    @Test
    fun gridMixesFixedFlexibleAndAutoColumns() {
        val a = leaf(20f, 10f)
        val b = leaf(20f, 10f)
        val c = leaf(50f, 10f)
        val g = grid(a, b, c) { gridColumns = listOf(100.px, 1.fr, Auto) }
        Layout.compute(box(g), 400f, 500f)
        assertBox(a, 0f, 0f, 100f, 10f)
        assertBox(b, 100f, 0f, 250f, 10f)
        assertBox(c, 350f, 0f, 50f, 10f)
    }

    @Test
    fun frColumnsShareWhatIsLeftByTheirFactors() {
        val a = leaf(0f, 10f)
        val b = leaf(0f, 10f)
        val g = grid(a, b) { gridColumns = listOf(1.fr, 2.fr); gapX = 10f }
        Layout.compute(box(g), 310f, 500f)
        assertBox(a, 0f, 0f, 100f, 10f)
        assertBox(b, 110f, 0f, 200f, 10f)
    }

    @Test
    fun autoColumnsTakeTheirContentAndShareTheRest() {
        val a = leaf(40f, 10f)
        val b = leaf(60f, 10f)
        val g = grid(a, b) { gridColumns = listOf(Auto, Auto) }
        Layout.compute(box(g), 200f, 500f)
        assertBox(a, 0f, 0f, 90f, 10f)
        assertBox(b, 90f, 0f, 110f, 10f)
    }

    @Test
    fun anFrColumnIsNeverNarrowerThanItsContentUnlessMinmaxSaysSo() {
        val a = words(3, word = 70f)
        val b = leaf(0f, 10f)
        Layout.compute(box(grid(a, b) { gridColumns = listOf(1.fr, 1.fr) }), 100f, 500f)
        assertBox(a, 0f, 0f, 70f, 30f)
        assertBox(b, 70f, 0f, 30f, 30f)

        val c = words(3, word = 70f)
        val d = leaf(0f, 10f)
        Layout.compute(box(grid(c, d) { gridColumns = listOf(equal, equal) }), 100f, 500f)
        assertBox(c, 0f, 0f, 50f, 30f)
        assertBox(d, 50f, 0f, 50f, 30f)
    }

    @Test
    fun rowsAreAsTallAsTheTextWrappedInTheirColumns() {
        val a = words(12)
        val b = leaf(0f, 10f)
        val g = grid(a, b) { gridColumns = listOf(60.px, 1.fr) }
        Layout.compute(box(g), 160f, 500f)
        assertBox(a, 0f, 0f, 60f, 20f)
        assertBox(b, 60f, 0f, 100f, 20f)
    }

    @Test
    fun aScrollingChildDoesNotWidenItsColumn() {
        val wide = leaf(300f, 10f)
        val a = box(wide) { overflowX = Overflow.Scroll }
        val b = leaf(0f, 10f)
        Layout.compute(box(grid(a, b) { gridColumns = listOf(1.fr, 1.fr) }), 100f, 500f)
        assertBox(a, 0f, 0f, 50f, 10f)
        assertBox(b, 50f, 0f, 50f, 10f)
    }

    @Test
    fun childrenSpanColumnsAndRows() {
        val a = leaf(0f, 10f).apply { style.gridColumnSpan = 2 }
        val b = leaf(0f, 10f)
        val c = leaf(0f, 30f).apply { style.gridRowSpan = 2 }
        val d = leaf(0f, 10f)
        val e = leaf(0f, 10f)
        val g = grid(a, b, c, d, e) { gridColumns = listOf(equal, equal, equal) }
        Layout.compute(box(g), 300f, 500f)
        assertBox(a, 0f, 0f, 200f, 10f)
        assertBox(b, 200f, 0f, 100f, 10f)
        // c needs 30 over two rows that d and e make 10 and 0: each gets half of the 20 missing.
        assertBox(c, 0f, 10f, 100f, 30f)
        assertBox(d, 100f, 10f, 100f, 20f)
        assertBox(e, 200f, 10f, 100f, 20f)
        assertEquals(40f, g.height)
    }

    @Test
    fun childrenPlacedByHandAreLeftAloneByTheOthers() {
        val a = leaf(0f, 10f).apply { style.gridColumnStart = 2; style.gridRowStart = 2 }
        val b = leaf(0f, 10f)
        val c = leaf(0f, 10f)
        val d = leaf(0f, 10f).apply { style.gridColumnStart = 1 }
        val e = leaf(0f, 10f)
        val g = grid(a, b, c, d, e) { gridColumns = listOf(equal, equal, equal) }
        Layout.compute(box(g), 300f, 500f)
        assertBox(a, 100f, 10f, 100f, 10f)
        assertBox(b, 0f, 0f, 100f, 10f)
        assertBox(c, 100f, 0f, 100f, 10f)
        // Column 1 lies before the cursor, so d goes to the next row; e skips a's cell.
        assertBox(d, 0f, 10f, 100f, 10f)
        assertBox(e, 200f, 10f, 100f, 10f)
    }

    @Test
    fun aChildSpanningAllColumnsTakesARowOfItsOwn() {
        val a = leaf(0f, 10f)
        val b = leaf(0f, 10f).apply { style.gridColumnStart = 1; style.gridColumnSpan = -1 }
        val c = leaf(0f, 10f)
        Layout.compute(box(grid(a, b, c) { gridColumns = listOf(equal, equal, equal) }), 300f, 500f)
        assertBox(a, 0f, 0f, 100f, 10f)
        assertBox(b, 0f, 10f, 300f, 10f)
        assertBox(c, 0f, 20f, 100f, 10f)
    }

    @Test
    fun childrenAreAlignedInTheirCells() {
        val a = leaf(40f, 20f)
        val b = leaf(10f, 60f).apply { style.justifySelf = Align.End }
        val g = grid(a, b) {
            gridColumns = listOf(equal, equal); alignItems = Align.Center; justifyItems = Align.Center
        }
        Layout.compute(box(g), 200f, 500f)
        assertBox(a, 30f, 20f, 40f, 20f)
        assertBox(b, 190f, 0f, 10f, 60f)
    }

    @Test
    fun frRowsShareTheGridsHeight() {
        val a = leaf(0f, 10f)
        val b = leaf(0f, 10f)
        val g = grid(a, b) { gridRows = listOf(1.fr, 3.fr) }
        Layout.compute(g, 100f, 200f)
        assertBox(a, 0f, 0f, 100f, 50f)
        assertBox(b, 0f, 50f, 100f, 150f)
    }

    @Test
    fun autoRowsKeepTheirContentsHeightInATallGrid() {
        val a = leaf(0f, 10f)
        val b = leaf(0f, 20f)
        val g = grid(a, b) { gapY = 5f }
        Layout.compute(g, 100f, 200f)
        assertBox(a, 0f, 0f, 100f, 10f)
        assertBox(b, 0f, 15f, 100f, 20f)
        assertBox(g, 0f, 0f, 100f, 200f)
    }

    @Test
    fun aGridWithoutAWidthIsAsWideAsItsContent() {
        val a = leaf(30f, 10f)
        val b = leaf(50f, 10f)
        val g = grid(a, b) { gridColumns = listOf(equal, equal); gapX = 10f }
        Layout.compute(box(g) { display = Display.Flex; alignItems = Align.Start }, 300f, 300f)
        assertBox(g, 0f, 0f, 110f, 10f)
        assertBox(a, 0f, 0f, 50f, 10f)
        assertBox(b, 60f, 0f, 50f, 10f)
    }

    @Test
    fun percentColumnsAndImplicitRows() {
        val a = leaf(0f, 10f)
        val b = leaf(0f, 10f)
        val c = leaf(0f, 10f)
        val g = grid(a, b, c) { gridColumns = listOf(25.percent, Auto); gridAutoRows = 40.px }
        Layout.compute(box(g), 200f, 500f)
        assertBox(a, 0f, 0f, 50f, 40f)
        assertBox(b, 50f, 0f, 150f, 40f)
        assertBox(c, 0f, 40f, 50f, 40f)
        assertEquals(80f, g.height)
    }

    @Test
    fun justifyPlacesColumnsThatDoNotFill() {
        val a = leaf(0f, 10f)
        val b = leaf(0f, 10f)
        val g = grid(a, b) { gridColumns = listOf(50.px, 50.px); justify = Justify.Center }
        Layout.compute(box(g), 200f, 500f)
        assertBox(a, 50f, 0f, 50f, 10f)
        assertBox(b, 100f, 0f, 50f, 10f)
    }

    @Test
    fun aKeptGridIsLaidOutAgainAtAnotherWidth() {
        val a = words(6)
        val b = leaf(0f, 10f)
        val root = box(grid(a, b) { gridColumns = listOf(equal, equal) })
        val engine = LayoutEngine()
        engine.compute(root, 120f, 500f)
        assertBox(a, 0f, 0f, 60f, 10f)
        engine.compute(root, 60f, 500f)
        assertBox(a, 0f, 0f, 30f, 20f)
        assertBox(b, 30f, 0f, 30f, 20f)
        engine.compute(root, 120f, 500f)
        assertBox(a, 0f, 0f, 60f, 10f)
        assertBox(b, 60f, 0f, 60f, 10f)
    }

    @Test
    fun gridsNestAndPlaceAbsoluteChildren() {
        val inner1 = leaf(0f, 10f)
        val inner2 = leaf(0f, 10f)
        val innerGrid = grid(inner1, inner2) { gridColumns = listOf(equal, equal); gapX = 10f }
        val side = leaf(0f, 30f)
        val badge = box { position = Position.Absolute; right = 0.px; top = 0.px; width = 8.px; height = 8.px }
        val g = grid(innerGrid, side, badge) { gridColumns = listOf(1.fr, 100.px); padding = Edges.all(5f) }
        Layout.compute(box(g), 320f, 500f)
        assertBox(innerGrid, 5f, 5f, 210f, 30f)
        assertBox(inner1, 0f, 0f, 100f, 10f)
        assertBox(inner2, 110f, 0f, 100f, 10f)
        assertBox(side, 215f, 5f, 100f, 30f)
        assertBox(badge, 312f, 0f, 8f, 8f)
    }

    // --- margin: auto (L3) -----------------------------------------------------------------

    private val autoM = Float.NaN

    private fun sized(width: Float, height: Float, style: Style.() -> Unit = {}): LayoutNode =
        box { this.width = width.px; this.height = height.px; style() }

    @Test
    fun anAutoMarginPushesTheRestOfARowToItsEnd() {
        val a = sized(30f, 10f)
        val b = sized(20f, 10f) { margin = Edges(0f, 0f, 0f, autoM) }
        val c = sized(20f, 10f)
        val row = box(a, b, c) { display = Display.Flex; alignItems = Align.Start; justify = Justify.Center }
        Layout.compute(row, 200f, 100f)
        // The auto margin takes all the free space; `justify` finds none left.
        assertBox(a, 0f, 0f, 30f, 10f)
        assertBox(b, 160f, 0f, 20f, 10f)
        assertBox(c, 180f, 0f, 20f, 10f)
    }

    @Test
    fun autoMarginsShareTheFreeSpaceEqually() {
        val a = sized(20f, 10f) { margin = Edges(0f, autoM, 0f, 0f) }
        val b = sized(20f, 10f) { margin = Edges(0f, 0f, 0f, autoM) }
        val c = sized(20f, 10f) { margin = Edges(0f, autoM, 0f, autoM) }
        val row = box(a, b, c) { display = Display.Flex; alignItems = Align.Start }
        Layout.compute(row, 200f, 100f)
        // 140 free over four auto margins: 35 each.
        assertBox(a, 0f, 0f, 20f, 10f)
        assertBox(b, 90f, 0f, 20f, 10f)
        assertBox(c, 145f, 0f, 20f, 10f)
    }

    @Test
    fun autoMarginsAreZeroWithoutFreeSpace() {
        val a = sized(40f, 10f) { shrink = 0f }
        val b = sized(40f, 10f) { shrink = 0f; margin = Edges(0f, 0f, 0f, autoM) }
        Layout.compute(box(a, b) { display = Display.Flex }, 50f, 100f)
        assertEquals(40f, b.x)
    }

    @Test
    fun autoMarginsAcrossALineCentreInsteadOfStretching() {
        val a = box(leaf(30f, 20f)) { margin = Edges(autoM, 0f, autoM, 0f) }
        val b = box(leaf(30f, 20f)) { margin = Edges(autoM, 0f, 0f, 0f) }
        val row = box(a, b) { display = Display.Flex; height = 100.px }
        Layout.compute(row, 200f, 100f)
        assertBox(a, 0f, 40f, 30f, 20f)
        assertBox(b, 30f, 80f, 30f, 20f)
    }

    @Test
    fun anAutoTopMarginPutsAFooterAtTheBottomOfAColumn() {
        val content = sized(50f, 20f)
        val footer = box { height = 20.px; margin = Edges(autoM, 0f, 0f, 0f) }
        val column = box(content, footer) { display = Display.Flex; direction = FlexDirection.Column }
        Layout.compute(column, 100f, 200f)
        assertBox(footer, 0f, 180f, 100f, 20f)
    }

    @Test
    fun aBlockCentresAChildWithAutoMarginsAtItsMaximumWidth() {
        val page = box { height = 10.px; maxWidth = 100.px; margin = Edges(0f, autoM, 0f, autoM) }
        val narrow = box(leaf(40f, 10f)) { margin = Edges(0f, autoM, 0f, autoM) }
        val plain = box { height = 10.px; margin = Edges(0f, autoM, 0f, 0f) }
        Layout.compute(box(page, narrow, plain), 300f, 200f)
        assertBox(page, 100f, 0f, 100f, 10f)
        // Without a maximum it fills the block, leaving the margins nothing, as in CSS.
        assertBox(narrow, 0f, 10f, 300f, 10f)
        assertBox(plain, 0f, 20f, 300f, 10f)
    }

    @Test
    fun autoMarginsCentreAChildInItsGridCell() {
        val a = box(leaf(40f, 20f)) { margin = Edges.all(autoM) }
        val b = leaf(0f, 60f)
        val g = grid(a, b) { gridColumns = listOf(equal, equal) }
        Layout.compute(box(g), 200f, 200f)
        assertBox(a, 30f, 20f, 40f, 20f)
    }

    @Test
    fun autoMarginsCentreAnAbsoluteBoxBetweenItsInsets() {
        val dialog = box {
            position = Position.Absolute; left = 0.px; top = 0.px; right = 0.px; bottom = 0.px
            width = 40.px; height = 20.px; margin = Edges.all(autoM)
        }
        val cover = box {
            position = Position.Absolute; left = 0.px; top = 0.px; right = 0.px; bottom = 0.px
            margin = Edges.all(autoM)
        }
        Layout.compute(box(dialog, cover), 200f, 100f)
        assertBox(dialog, 80f, 40f, 40f, 20f)
        // Stretched between its insets, it leaves its margins no room.
        assertBox(cover, 0f, 0f, 200f, 100f)
    }

    @Test
    fun aLaterMarginReplacesAutoAndAutoStylesCompareEqual() {
        val style = StyleScope(Style()).mxAuto().ml(8.px).style
        assertEquals(8f, style.margin.left)
        assertTrue(style.margin.right.isNaN())
        // Kept containers compare their children's styles; an auto margin must equal itself.
        assertEquals(StyleScope(Style()).mAuto().style, StyleScope(Style()).mAuto().style)
    }
}

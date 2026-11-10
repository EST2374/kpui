package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals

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
    fun growSharesFreeSpaceByFactor() {
        val a = box { grow = 1f; basis = Px.Zero }
        val b = box { grow = 3f; basis = Px.Zero }
        val root = box(a, b) { display = Display.Flex }
        Layout.compute(root, 400f, 100f)
        assertBox(a, 0f, 0f, 100f, 100f)
        assertBox(b, 100f, 0f, 300f, 100f)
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
}

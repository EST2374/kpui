package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals

/** Boxes that run from the right ([LayoutNode.rtl], `textDirection(TextDirection.Rtl)`) are mirrored. */
class MirroredLayoutTest {
    private fun box(vararg children: LayoutNode, rtl: Boolean = false, style: Style.() -> Unit = {}): LayoutNode =
        LayoutNode(Style().apply(style), children.toList()).also { it.rtl = rtl }

    private fun assertBox(node: LayoutNode, x: Float, y: Float, width: Float, height: Float) {
        assertEquals(listOf(x, y, width, height), listOf(node.x, node.y, node.width, node.height))
    }

    @Test
    fun aRowFromTheRightFillsFromTheRightWithItsPaddingsAndMarginsMirrored() {
        val a = box { width = 50.px; height = 20.px }
        val b = box { width = 30.px; height = 20.px; margin = Edges(0f, 0f, 0f, 5f) }
        val root = box(a, b, rtl = true) {
            display = Display.Flex; gapX = 10f; alignItems = Align.Start; padding = Edges(0f, 0f, 0f, 10f)
        }
        Layout.compute(root, 200f, 100f)
        // From the left a would be at 10 and b at 75: mirrored in the 200 of the row.
        assertBox(a, 140f, 0f, 50f, 20f)
        assertBox(b, 95f, 0f, 30f, 20f)
    }

    @Test
    fun startAndEndSwapSidesInABoxFromTheRight() {
        val a = box { width = 50.px; height = 20.px }
        val end = box(a, rtl = true) { display = Display.Flex; justify = Justify.End }
        Layout.compute(end, 200f, 100f)
        assertEquals(0f, a.x, "justifyEnd is the left")
        val b = box { width = 50.px; height = 20.px }
        val column = box(b, rtl = true) { display = Display.Flex; direction = FlexDirection.Column; alignItems = Align.Start }
        Layout.compute(column, 200f, 100f)
        assertEquals(150f, b.x, "itemsStart in a column is the right")
        val c = box { width = 50.px; height = 20.px }
        val block = box(c, rtl = true)
        Layout.compute(block, 200f, 100f)
        assertBox(c, 150f, 0f, 50f, 20f)
    }

    @Test
    fun aGridFromTheRightPutsItsFirstColumnAtTheRight() {
        val cells = Array(4) { box { height = 10.px } }
        val grid = box(*cells, rtl = true) {
            display = Display.Grid
            gridColumns = listOf(40.px, 60.px, 100.px)
        }
        Layout.compute(grid, 200f, 100f)
        assertEquals(listOf(160f, 100f, 0f, 160f), cells.map { it.x })
        assertEquals(listOf(40f, 60f, 100f, 40f), cells.map { it.width })
    }

    @Test
    fun insetsOfAnAbsoluteChildSwapToo() {
        val pinned = box { position = Position.Absolute; left = 10.px; top = 5.px; width = 30.px; height = 30.px }
        val loose = box { position = Position.Absolute; width = 20.px; height = 20.px }
        val root = box(pinned, loose, rtl = true) { width = 200.px; height = 100.px; padding = Edges.all(4f) }
        Layout.compute(root, 200f, 100f)
        assertBox(pinned, 160f, 5f, 30f, 30f)
        assertBox(loose, 176f, 4f, 20f, 20f)
    }

    @Test
    fun aBoxFromTheLeftInsideOneFromTheRightIsPlacedFromTheRightAndKeepsItsInside() {
        val first = box { width = 20.px; height = 10.px }
        val second = box { width = 20.px; height = 10.px }
        val inner = box(first, second) { display = Display.Flex; width = 100.px; padding = Edges(0f, 0f, 0f, 5f) }
        val root = box(inner, rtl = true) { display = Display.Flex; alignItems = Align.Start }
        Layout.compute(root, 300f, 100f)
        assertEquals(200f, inner.x)
        assertEquals(listOf(5f, 25f), listOf(first.x, second.x))
    }

    // ---------------------------------------------------------------------------------------------

    private class Mirrored : View() {
        var direction by state(TextDirection.Rtl)
        override fun render(): Element = div {
            textDirection(direction)
            div {
                id("row"); flex(); gap(10.px); pl(10.px); borderL(4.px); borderColor(Color.Black)
                div { id("first"); w(50.px); h(20.px); onClick { } }
                div { id("second"); w(30.px); h(20.px); onClick { } }
            }
        }
    }

    @Test
    fun aDivFromTheRightIsTheMirrorImageOfItsStyle() {
        val view = Mirrored()
        val window = Window(FakeHost(), view)
        window.draw(200f, 100f)
        // From the left: the border of 4 and the padding of 10 put "first" at 14, "second" at 74.
        assertEquals(Rect(136f, 0f, 50f, 20f), window.boundsOf("first"))
        assertEquals(Rect(96f, 0f, 30f, 20f), window.boundsOf("second"))
        val border = window.scene.ops.filterIsInstance<DrawOp.Quad>().single { !it.borderWidths.isZero }
        assertEquals(Edges(0f, 4f, 0f, 0f), border.borderWidths, "the border is on the right")
        // Told otherwise, it lays out again without being rendered differently.
        view.direction = TextDirection.Ltr
        window.draw(200f, 100f)
        assertEquals(Rect(14f, 0f, 50f, 20f), window.boundsOf("first"))
        assertEquals(Edges(0f, 0f, 0f, 4f), window.scene.ops.filterIsInstance<DrawOp.Quad>().single { !it.borderWidths.isZero }.borderWidths)
    }
}

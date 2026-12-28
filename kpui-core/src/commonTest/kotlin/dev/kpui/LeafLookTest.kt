package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class LookView(private val content: () -> Element) : View() {
    override fun render(): Element = content()
}

/**
 * `opacity` and `rotate` on the elements without children (text, image, icon, canvas): each
 * paints into a layer as a `div` does, and an element that asks for neither has none.
 */
class LeafLookTest {
    private fun ops(content: Div.() -> Unit): List<DrawOp> {
        val window = Window(FakeHost(), LookView { div { div { ml(50.px); mt(90.px); w(100.px); content() } } })
        window.draw(200f, 200f)
        return window.scene.ops
    }

    private val leaves: List<Pair<String, Div.(Styled.() -> Unit) -> Unit>> = listOf(
        "text" to { look -> text("Hi") { look() } },
        "image" to { look -> img(Image(4, 4, Any())) { size(20.px); look() } },
        "icon" to { look -> icon("M0 0h24v24z") { size(20.px); look() } },
        "canvas" to { look -> canvas({ size(100.px, 20.px); look() }) { quad(Rect(0f, 0f, width, height), Color.Black) } },
    )

    @Test
    fun aFadedLeafPaintsIntoALayerOfItsOpacity() {
        for ((name, leaf) in leaves) {
            val ops = ops { leaf { opacity(0.4f) } }
            val layer = ops.filterIsInstance<DrawOp.PushLayer>().singleOrNull() ?: error("$name: no layer")
            assertEquals(0.4f, layer.opacity, name)
            assertEquals(0f, layer.rotation, name)
            // What it paints lies between the layer's begin and its end.
            val begin = ops.indexOf(layer)
            val end = ops.indexOf(DrawOp.PopLayer)
            assertTrue(end > begin + 1, "$name: nothing in its layer")
            assertEquals(ops.lastIndex, end, name)
        }
    }

    @Test
    fun aLeafThatIsOpaqueAndUprightHasNoLayer() {
        for ((name, leaf) in leaves) {
            assertTrue(ops { leaf { opacity(1f); rotate(0f) } }.none { it is DrawOp.PushLayer }, name)
        }
    }

    @Test
    fun aTurnedLeafPaintsIntoALayerTurnedAroundItsMiddle() {
        // The canvas is 100 by 20 at (50, 90): its middle is (100, 100).
        val ops = ops { canvas({ size(100.px, 20.px); rotate(90f); opacity(0.5f) }) { quad(Rect(0f, 0f, width, height), Color.Black) } }
        val layer = ops.filterIsInstance<DrawOp.PushLayer>().single()
        assertEquals(90f, layer.rotation)
        assertEquals(0.5f, layer.opacity)
        assertEquals(100f, layer.originX)
        assertEquals(100f, layer.originY)
        assertEquals(DrawOp.PopLayer, ops.last())
    }

    @Test
    fun aHiddenLeafLeavesNoLayerBehind() {
        for ((name, leaf) in leaves) {
            assertTrue(ops { leaf { opacity(0.4f); hidden() } }.none { it is DrawOp.PushLayer || it is DrawOp.PopLayer }, name)
        }
    }
}

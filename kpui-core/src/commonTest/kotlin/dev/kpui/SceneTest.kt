package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals

class SceneTest {
    @Test
    fun aLayerKeepsItsOpacityWhenTheSceneGrowsForIt() {
        // The first operation of a scene, and later ones at every size the arrays grow to.
        val scene = Scene()
        val expected = ArrayList<Float>()
        for (i in 0 until 200) {
            val opacity = (i % 10 + 1) / 10f
            scene.pushLayer(opacity)
            expected.add(opacity)
            scene.popLayer()
        }
        assertEquals(expected, scene.ops.filterIsInstance<DrawOp.PushLayer>().map { it.opacity })
    }

    @Test
    fun aLayerKeepsHowItMixesAndAVisitorThatDoesNotKnowHowDrawsItPlain() {
        val scene = Scene()
        scene.pushLayer(0.5f, BlendMode.Multiply)
        scene.popLayer()
        scene.pushLayer(0.25f)
        scene.popLayer()
        val copy = Scene()
        for (op in scene.ops) copy.add(op)
        val layers = copy.ops.filterIsInstance<DrawOp.PushLayer>()
        assertEquals(listOf(BlendMode.Multiply, BlendMode.Normal), layers.map { it.blend })
        assertEquals(listOf(0.5f, 0.25f), layers.map { it.opacity })
        val plain = ArrayList<Float>()
        copy.replay(object : SceneVisitor by LottieTest.Nothing {
            override fun pushLayer(opacity: Float) { plain.add(opacity) }
            override fun pushLayer(opacity: Float, blend: BlendMode) = super<SceneVisitor>.pushLayer(opacity, blend)
        })
        assertEquals(listOf(0.5f, 0.25f), plain)
    }

    @Test
    fun aLineAndACircleAreNumbersThatReadAsTheShapesTheyLookLike() {
        val scene = Scene()
        scene.line(1f, 2f, 30f, 40f, rgb(0x112233), 3f)
        scene.circle(50f, 60f, 5f, rgb(0x445566))
        assertEquals(0, scene.objectCount, "no object is kept for either")
        val line = scene.ops[0] as DrawOp.Vector
        assertEquals(listOf(1f, 2f, 30f, 40f), line.path.coordinates.take(4))
        assertEquals(rgb(0x112233), line.stroke)
        assertEquals(null, line.fill)
        assertEquals(3f, line.strokeWidth)
        val circle = scene.ops[1] as DrawOp.Quad
        assertEquals(Rect(45f, 55f, 10f, 10f), circle.bounds)
        assertEquals(Corners.all(5f), circle.radii)
        assertEquals(rgb(0x445566), circle.fill)
    }

    @Test
    fun aLineAndACircleMoveWithTheCornerTheyBelongTo() {
        val moved = Scene()
        moved.line(10f, 20f, 0.3f, 0.7f, 5.1f, 9.9f, Color.Black, 1f)
        moved.circle(10f, 20f, 3.3f, 4.4f, 2f, Color.Black)
        moved.translate(7f / 3f, 100f / 3f, 3f)
        val anew = Scene()
        anew.line(37f / 3f, 160f / 3f, 0.3f, 0.7f, 5.1f, 9.9f, Color.Black, 1f)
        anew.circle(37f / 3f, 160f / 3f, 3.3f, 4.4f, 2f, Color.Black)
        assertEquals(anew.floats.take(anew.floatCount), moved.floats.take(moved.floatCount))
    }

    @Test
    fun aLineOrACircleOverAPlatformViewCoversIt() {
        fun covered(draw: Scene.() -> Unit): Boolean {
            val scene = Scene()
            scene.platformView("map", Rect(10f, 10f, 20f, 20f))
            scene.draw()
            return scene.findPlatformViews(Rect(0f, 0f, 100f, 100f)).single().covered
        }
        assertEquals(true, covered { line(0f, 0f, 15f, 15f, Color.Black, 1f) })
        assertEquals(true, covered { line(0f, 8f, 50f, 8f, Color.Black, 6f) }, "its width reaches in")
        assertEquals(false, covered { line(0f, 8f, 50f, 8f, Color.Black, 2f) })
        assertEquals(true, covered { circle(5f, 20f, 6f, Color.Black) })
        val triangle = Path().moveTo(0f, 0f).lineTo(6f, 0f).lineTo(6f, 6f).close()
        assertEquals(true, covered { path(triangle, 5f, 20f, PathPaint(Color.Black)) })
        assertEquals(false, covered { path(triangle, 2f, 20f, PathPaint(Color.Black)) })
        val soft = Path().moveTo(0f, 0f).lineTo(6f, 0f).lineTo(6f, 6f).close().blurred(4f)
        assertEquals(true, covered { path(soft, 2f, 20f, PathPaint(Color.Black)) }, "a soft edge reaches further")
        assertEquals(true, covered { vector(soft, 2f, 20f, 1f, 1f, Color.Black, null, 0f) })
        assertEquals(false, covered { circle(5f, 20f, 4f, Color.Black) })
        assertEquals(false, covered { circle(20f, 20f, 4f, Color.Transparent) })
    }

    @Test
    fun aPictureIsDrawnInItsOwnColoursOrInOne() {
        val image = Image(4, 4, "pixels")
        val box = Rect(1f, 2f, 8f, 8f)
        val all = Rect(0f, 0f, 4f, 4f)
        val scene = Scene()
        scene.picture(image, box, all, Corners.Zero)
        scene.picture(image, box, all, Corners.Zero, rgb(0x112233))
        scene.picture(image, box, all, Corners.Zero, Color.Transparent)
        val pictures = scene.ops.map { it as DrawOp.Picture }
        assertEquals(listOf(null, rgb(0x112233)), pictures.map { it.tint }, "nothing is drawn in no colour")
        // Written again from the operations, and moved as a cached view is.
        val again = Scene().apply { scene.ops.forEach(::add); translate(10f, 0f, 1f) }
        assertEquals(listOf(null, rgb(0x112233)), again.ops.map { (it as DrawOp.Picture).tint })
        assertEquals(Rect(11f, 2f, 8f, 8f), (again.ops[1] as DrawOp.Picture).bounds)
    }

    @Test
    fun anImgTakesTheColourOfTheTextAroundIt() {
        val image = Image(4, 4, "pixels")
        val window = Window(FakeHost(), object : View() {
            override fun render(): Element = div {
                textColor(rgb(0x445566))
                img(image)
                img(image) { tint() }
                img(image) { tint(rgb(0x112233)) }
                img(image) { tint(); tint(null) }
            }
        })
        assertEquals(
            listOf(null, rgb(0x445566), rgb(0x112233), null),
            window.draw(100f, 100f).ops.filterIsInstance<DrawOp.Picture>().map { it.tint },
        )
    }

    @Test
    fun aPictureIsDrawnThroughAColourMatrix() {
        val image = Image(4, 4, "pixels")
        val box = Rect(1f, 2f, 8f, 8f)
        val scene = Scene()
        scene.picture(image, box, Rect(0f, 0f, 4f, 4f), Corners.Zero, ColorMatrix.Sepia)
        scene.picture(image, box, Rect(0f, 0f, 4f, 4f), Corners.Zero, ColorMatrix.brightness(0f))
        scene.quad(box, Corners.Zero, Color.White)
        assertEquals(listOf(ColorMatrix.Sepia, null), scene.ops.filterIsInstance<DrawOp.Picture>().map { it.filter }, "nothing to change is no filter")
        val again = Scene().apply { scene.ops.forEach(::add); translate(10f, 0f, 1f) }
        assertEquals(ColorMatrix.Sepia, (again.ops[0] as DrawOp.Picture).filter)
        assertEquals(Rect(11f, 2f, 8f, 8f), (again.ops[2] as DrawOp.Quad).bounds, "what follows is read from its own place")
    }

    @Test
    fun anImgAndACanvasTakeAColourFilter() {
        val image = Image(4, 4, "pixels")
        val window = Window(FakeHost(), object : View() {
            override fun render(): Element = div {
                img(image)
                img(image) { colorFilter(ColorMatrix.Invert) }
                img(image) { colorFilter(ColorMatrix.Invert); colorFilter(null) }
                img(image) { colorFilter(ColorMatrix.Invert); tint(rgb(0x112233)) }
                canvas { image(image, Rect(0f, 0f, 4f, 4f), ColorMatrix.Grayscale) }
            }
        })
        val pictures = window.draw(100f, 100f).ops.filterIsInstance<DrawOp.Picture>()
        assertEquals(listOf(null, ColorMatrix.Invert, null, null, ColorMatrix.Grayscale), pictures.map { it.filter })
        assertEquals(rgb(0x112233), pictures[3].tint, "a tint leaves no colours to change")
    }
}

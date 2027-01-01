package dev.kpui.desktop

import dev.kpui.*
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/** What Skia draws of a mesh with a [Finish]: light at each pixel, what it mirrors, relief and glow. */
class FinishSkiaTest {
    private class SceneView(val lighting: Lighting, val mesh: Mesh) : View() {
        override fun render(): Element = canvas({ size(100.px) }) {
            scene3d(Camera(Point3D(0f, 0f, 5f), fieldOfView = 30f), lighting) { mesh(mesh) }
        }
    }

    /** The colours [mesh] is drawn in, 100 by 100, in the middle of which it is. */
    private fun draw(mesh: Mesh, lighting: Lighting): (x: Int, y: Int) -> Color {
        val host = HeadlessWindow(100, 100) { SceneView(lighting, mesh) }
        val pixels = ImageIO.read(host.renderPng().inputStream())
        host.dispose()
        return { x, y -> Color(pixels.getRGB(x, y)) }
    }

    private fun ball(finish: Finish?, color: Color = rgb(0xB03030)) = Mesh.sphere(1f, color, segments = 48, rings = 24).also { it.finish = finish }

    // The pixels of a row or column through the ball's middle; around it is the window's white.
    private val across = 15..84

    // Neither sun nor sky: only what a test puts there.
    private val dark = Surroundings(Color.Black, Color.Black, Color.Black)
    private fun light(sun: Color = Color.Black, ambient: Color = Color.Black, around: Surroundings = dark, points: List<PointLight> = emptyList()) =
        Lighting(Point3D(0f, 0f, 1f), sun, ambient, points, surroundings = around)

    @Test
    fun aMattFinishLooksAsNoneDoes() {
        val sun = light(rgb(0xC0C0C0), rgb(0x303030))
        val without = draw(ball(null), sun)
        val with = draw(ball(Finish(metallic = 0f, roughness = 1f)), sun)
        for (y in 10 until 90 step 5) for (x in 10 until 90 step 5) {
            val a = without(x, y)
            val b = with(x, y)
            // A little shine is on everything, on chalk as well.
            assertTrue(abs(a.red - b.red) <= 12 && abs(a.green - b.green) <= 14 && abs(a.alpha - b.alpha) <= 1, "$x, $y: $a and $b")
        }
    }

    @Test
    fun metalMirrorsWhatIsAroundIt() {
        val around = light(around = Surroundings(above = rgb(0x0000FF), horizon = rgb(0x00FF00), below = rgb(0xFF0000)))
        val at = draw(ball(Finish(metallic = 1f, roughness = 0f), Color.White), around)
        // A ball mirrors straight up where it is turned halfway there.
        assertTrue(at(50, 20).let { it.blue > 200 && it.red < 60 }, "above: ${at(50, 20)}")
        assertTrue(at(50, 80).let { it.red > 200 && it.blue < 60 }, "below: ${at(50, 80)}")
        // Its own colour is that of what it mirrors.
        val copper = draw(ball(Finish(metallic = 1f, roughness = 0f), rgb(0x800000)), around)
        assertTrue(copper(50, 80).red in 100..160 && copper(50, 20).blue < 40, "${copper(50, 80)}, ${copper(50, 20)}")
        // Paint mirrors little of it where one looks straight at it.
        val paint = draw(ball(Finish(metallic = 0f, roughness = 0f), Color.White), around)
        assertTrue(paint(50, 72).red < 90, "${paint(50, 72)}")
    }

    @Test
    fun theSmootherTheSmallerTheHighlight() {
        fun bright(roughness: Float): Int {
            val at = draw(ball(Finish(metallic = 1f, roughness = roughness), Color.White), light(sun = Color.White))
            return across.count { at(it, 50).red > 128 }
        }
        val wide = bright(0.6f)
        val narrow = bright(0.25f)
        assertTrue(narrow in 1 until wide, "$narrow and $wide pixels")
        // A lamp to the right has its highlight there.
        val lamp = light(points = listOf(PointLight(Point3D(4f, 0f, 4f), Color.White, 20f)))
        val at = draw(ball(Finish(metallic = 1f, roughness = 0.3f), Color.White), lamp)
        val highlight = across.filter { at(it, 50).red > 200 }
        assertTrue(highlight.isNotEmpty() && highlight.average() in 60.0..74.0, "at $highlight")
    }

    @Test
    fun aSpotIsRoundOnTheSmallestMesh() {
        // Two triangles, lit at each pixel: the cone is as sharp as the light says, here 0.5 wide on the sheet.
        val chalk = Finish(metallic = 0f, roughness = 1f)
        val lamp = Point3D(0.2f, 0f, 2f)
        fun at(softness: Float) = draw(
            sheet(chalk), light(points = listOf(SpotLight(lamp, Point3D(0.2f, 0f, 0f), Color.White, 20f, angle = 28.07f, softness = softness))),
        )
        val sharp = at(0f)
        val unit = 100f / (2f * 5f * kotlin.math.tan(Math.toRadians(15.0)).toFloat())
        for (y in 20 until 80) for (x in 20 until 80) {
            val far = kotlin.math.hypot((x + 0.5f - 50f) / unit - 0.2f, (y + 0.5f - 50f) / unit)
            if (abs(far - 0.5f) < 0.04f) continue
            assertTrue(if (far < 0.5f) sharp(x, y).red > 160 else sharp(x, y).red < 5, "$far from its middle: ${sharp(x, y)}")
        }
        val soft = at(1f)
        val row = (57 until 74 step 4).map { soft(it, 50).red }
        assertTrue(row.first() > 200 && row.zipWithNext().all { (a, b) -> b < a } && row.last() < 60, "$row")
    }

    @Test
    fun whatGlowsIsSeenInTheDark() {
        val night = light()
        assertTrue(draw(ball(Finish()), night)(50, 50).red < 5)
        assertTrue(draw(ball(Finish(glow = rgb(0x4080C0))), night)(50, 50).let { abs(it.red - 0x40) < 4 && abs(it.green - 0x80) < 4 && abs(it.blue - 0xC0) < 4 })
    }

    /** A sheet facing the camera, on which pictures lie upright and once. */
    private fun sheet(finish: Finish, color: Color = Color.White): Mesh {
        val mesh = Mesh()
        for ((x, y) in listOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f)) mesh.vertex(x, y, 0f, 0f, 0f, 1f, color)
        mesh.triangle(0, 1, 2)
        mesh.triangle(0, 2, 3)
        mesh.finish = finish
        mesh.paint(null, floatArrayOf(0f, 1f, 1f, 1f, 1f, 0f, 0f, 0f), IntArray(4) { color.argb })
        return mesh
    }

    private fun picture(width: Int, height: Int, argb: (x: Int, y: Int) -> Int) =
        TrianglePicture(imageOfPixels(width, height, IntArray(width * height) { argb(it % width, it / width) }), smooth = false)

    @Test
    fun aNormalPictureTiltsTheSurface() {
        // Four fields that lean right, up, left and down: each mirrors, or is lit, by where it faces.
        val lean = picture(2, 2) { x, y ->
            when (x + 2 * y) { 0 -> 0xFFDA80DA.toInt(); 1 -> 0xFF80DADA.toInt(); 2 -> 0xFF2580DA.toInt(); else -> 0xFF8025DA.toInt() }
        }
        val finish = Finish(metallic = 0f, roughness = 1f, normalPicture = lean)
        fun lit(direction: Point3D) = draw(sheet(finish), Lighting(direction, Color.White, Color.Black, surroundings = dark)).let { at ->
            listOf(at(35, 35).red, at(65, 35).red, at(35, 65).red, at(65, 65).red)
        }
        assertTrue(lit(Point3D(1f, 0f, 0f)).let { (right, up, left, down) -> right > 120 && up < 30 && left < 30 && down < 30 }, "${lit(Point3D(1f, 0f, 0f))}")
        assertTrue(lit(Point3D(0f, 1f, 0f)).let { (right, up, left, down) -> up > 120 && right < 30 && left < 30 && down < 30 }, "${lit(Point3D(0f, 1f, 0f))}")
        assertTrue(lit(Point3D(-1f, 0f, 0f)).let { it[2] > 120 && it[0] < 30 })
        assertTrue(lit(Point3D(0f, -1f, 0f)).let { it[3] > 120 && it[1] < 30 })
    }

    @Test
    fun picturesSayWhatIsMetalAndWhatGlows() {
        // Left of metal, right not; below in a crease that no light from around reaches.
        val shares = picture(2, 2) { x, y -> 0xFF000000.toInt() or (if (y == 0) 0xFF0000 else 0) or 0xFF00 or (if (x == 0) 0xFF else 0) }
        val at = draw(sheet(Finish(metallic = 1f, roughness = 1f, roughMetalPicture = shares), rgb(0x808080)), light(ambient = Color.White))
        assertTrue(at(35, 35).red < 20 && at(65, 35).red in 120..136, "${at(35, 35)}, ${at(65, 35)}")
        assertTrue(at(65, 65).red < 20, "${at(65, 65)}")
        val glows = picture(2, 1) { x, _ -> if (x == 0) 0xFFFFFFFF.toInt() else 0xFF000000.toInt() }
        val lamp = draw(sheet(Finish(glow = rgb(0xFF8000), glowPicture = glows)), light())
        assertTrue(lamp(35, 50).let { it.red > 250 && abs(it.green - 128) < 4 } && lamp(65, 50).red < 5, "${lamp(35, 50)}, ${lamp(65, 50)}")
    }
}

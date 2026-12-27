package dev.kpui

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 3D in a canvas (K16): transforms, the mesh builders, projection, culling, clipping, sorting, light. */
class Scene3DTest {
    private class SceneView(
        val draw: Scene3DScope.() -> Unit, val camera: () -> Camera, val lighting: () -> Lighting, val side: Float = 100f,
    ) : View() {
        var frame by state(0)

        override fun render(): Element = div {
            size(side.px); flexNone()
            canvas({ size(side.px) }) {
                frame.let { }
                scene3d(camera(), lighting()) { draw() }
            }
        }
    }

    /** Puts a picture on [mesh]: each vertex at a place of its own, in a colour of its own. */
    private fun paint(mesh: Mesh) {
        val n = mesh.vertexCount
        mesh.paint(TrianglePicture(Image(1, 1, "a picture")), FloatArray(n * 2) { it * 0.01f }, IntArray(n) { 0xFF000000.toInt() or (it * 7919) })
    }

    private fun assertSamePictures(expected: DrawOp.Triangles, actual: DrawOp.Triangles, what: String = "") {
        val b = expected.pictures
        val a = actual.pictures
        assertEquals(b == null, a == null, what)
        if (a == null || b == null) return
        assertContentEquals(b.finishLight?.numbers, a.finishLight?.numbers, what)
        for (t in 0 until expected.count) {
            val finish = if (b.finishLight == null) null else b.finishes[t]
            if (b.finishLight != null) assertTrue(a.finishes[t] === finish, what)
            if (finish != null) {
                for (k in 0 until 18) assertEquals(b.faces[t * 18 + k], a.faces[t * 18 + k], what)
                for (k in 0 until 3) assertEquals(b.tints[t * 3 + k], a.tints[t * 3 + k], what)
            }
            assertTrue(a.pictures[t] === b.pictures[t], what)
            if (b.pictures[t] == null) continue
            for (k in 0 until 6) assertEquals(b.places[t * 6 + k], a.places[t * 6 + k], what)
            for (k in 0 until 3) assertEquals(b.light[t * 3 + k], a.light[t * 3 + k], what)
        }
    }

    @Test
    fun anImageOnARectangleStandsUprightAndFacesTheViewer() {
        val image = Image(3, 2, "a photo")
        val photo = Mesh.picture(image, 3f, 2f, segments = 2, color = rgb(0x102030))
        assertEquals(8, photo.triangleCount)
        for (v in 0 until photo.vertexCount) {
            val p = photo.position(v)
            assertEquals(p.x / 3f + 0.5f, photo.places[v * 2], 1e-6f)
            assertEquals(0.5f - p.y / 2f, photo.places[v * 2 + 1], 1e-6f, "an image's rows count from its top")
        }
        val drawn = triangles(lighting = Lighting(color = rgb(0x000000), ambient = Color.White)) { mesh(photo) }.single()
        assertEquals(8, drawn.count)
        assertTrue(drawn.pictures!!.pictures.take(8).all { it!!.image === image })
        assertTrue(drawn.pictures!!.light.take(24).all { it == -1 }, "its colour is for who draws no pictures only")
        assertTrue(drawn.colors.take(24).all { it == rgb(0x102030).argb })
        assertEquals(0, triangles { mesh(photo, Transform3D().rotateY(180f)) }.sumOf { it.count }, "nothing from behind")
        // Two with the same image on one mesh stay pictures only if they share it as a mesh.
        assertTrue(Mesh().add(photo).add(photo, Transform3D().translate(0f, 3f, 0f)).painted)
    }

    @Test
    fun aPictureGoesWithItsTrianglesAndTakesTheLight() {
        val sheet = Mesh()
        // Facing the camera, one corner behind it: the cut takes its place in the picture too.
        for ((x, y, z) in listOf(Triple(-1f, 0f, 0f), Triple(1f, 0f, 0f), Triple(0f, 1f, 0f))) sheet.vertex(x, y, z, 0f, 0f, 1f, rgb(0x102030))
        sheet.triangle(0, 1, 2)
        sheet.paint(TrianglePicture(Image(1, 1, "a picture")), floatArrayOf(0f, 1f, 1f, 1f, 0.5f, 0f), intArrayOf(-1, 0xFF808080.toInt(), 0x40FFFFFF))
        val light = Lighting(direction = Point3D(0f, 0f, 1f), color = rgb(0x808080), ambient = rgb(0x000000))
        val plain = Mesh.box(0.5f, 0.5f, 0.5f, rgb(0xD9603B))
        val drawn = triangles(lighting = light) {
            mesh(sheet)
            mesh(plain, Transform3D().translate(0f, 0f, 1f))
        }.single()
        val pictures = drawn.pictures!!
        assertTrue(pictures.pictures[0] === sheet.picture, "the sheet lies behind the box")
        assertTrue((1 until drawn.count).all { pictures.pictures[it] == null })
        assertEquals(listOf(0f, 1f, 1f, 1f, 0.5f, 0f), pictures.places.take(6))
        assertEquals(listOf(0xFF808080.toInt(), 0xFF404040.toInt(), 0x40808080), pictures.light.take(3), "half of the light")
        assertEquals(0xFF081018.toInt(), drawn.colors[0], "and the colour for who draws no pictures")
        // Its shadow has none, and a scene without pictures says so.
        val shadow = castShadows(ops(above, Lighting(direction = Point3D(0f, 1f, 0f))) { mesh(sheet, Transform3D().translate(0f, 1f, 0f).rotateX(-90f), castsShadow = true) })
        assertNull(shadow.pictures)
        assertNull(triangles { mesh(plain) }.single().pictures)
        // Half of it behind the near plane.
        val cut = triangles(Camera(Point3D(0f, 0f, 0.5f), fieldOfView = 90f, near = 0.5f), light) { mesh(sheet, Transform3D().rotateX(90f).translate(0f, 0f, 0f)) }
        for (op in cut) for (i in 0 until op.count * 6) assertTrue(op.pictures!!.places[i] in 0f..1f)
    }

    @Test
    fun aMeshIsTintedAndFadedAsItIsDrawn() {
        val camera = Camera(Point3D(0f, 0f, 5f), fieldOfView = 60f)
        val lighting = Lighting(color = Color.Black, ambient = rgb(0x808080))
        val half = Color.White.withAlpha(0.5f)
        val card = Mesh.box(1f, 1f, 1f, rgb(0xC86432))
        fun colors(tint: Color, mesh: Mesh = card, lit: Boolean = false) =
            triangles(camera, lighting) { mesh(mesh, lit = lit, tint = tint) }.single().colors.distinct().map { Color(it) }

        assertEquals(listOf(rgb(0xC86432)), colors(Color.White))
        assertEquals(listOf(rgb(0xC86432).withAlpha(0.5f)), colors(half))
        assertEquals(listOf(rgb(0xC80000)), colors(rgb(0xFF0000)))
        assertEquals(listOf(rgb(0x643219).withAlpha(0.5f)), colors(half, lit = true), "the light falls on the tinted colour")
        assertEquals(emptyList(), triangles(camera, lighting) { mesh(card, tint = Color.White.withAlpha(0f)) }, "faded to nothing")

        // A picture and a finish are worked out by the renderer, from colours that go with them.
        card.finish = Finish(metallic = 1f)
        val shiny = triangles(camera, lighting) { mesh(card, tint = half) }.single().pictures!!
        assertEquals(rgb(0xC86432).withAlpha(0.5f).argb, shiny.tints[0])
        val picture = Mesh.box(1f, 1f, 1f, Color.White).also(::paint)
        val whole = triangles(camera, lighting) { mesh(picture, lit = false) }.single().pictures!!.light
        val faded = triangles(camera, lighting) { mesh(picture, lit = false, tint = half) }.single().pictures!!.light
        assertEquals(Color(whole[0]).withAlpha(0.5f).argb, faded[0])
    }

    @Test
    fun aMeshThatFadesIsWorkedOutAnewAndItsShadowIsNot() {
        var tint = Color.White
        var scope: Scene3DScope? = null
        val card = Mesh.box(1f, 1f, 1f, rgb(0x808080))
        val draw: Scene3DScope.() -> Unit = {
            scope = this
            mesh(card, lit = false, castsShadow = true, tint = tint)
        }
        val view = SceneView(draw, { Camera(Point3D(0f, 3f, 5f), fieldOfView = 60f) }, { Lighting.Default })
        val window = Window(FakeHost(), view)
        fun drawn(): List<DrawOp.Triangles> {
            view.frame++
            window.draw(100f, 100f)
            return window.scene.ops.filterIsInstance<DrawOp.Triangles>()
        }
        repeat(3) { drawn() }
        assertEquals(2, scope!!.copiedCalls)
        tint = Color.White.withAlpha(0.5f)
        assertEquals(rgb(0x808080).withAlpha(0.5f).argb, drawn().last().colors[0])
        assertEquals(1, scope!!.copiedCalls)
        tint = Color.White.withAlpha(0f)
        assertEquals(1, drawn().size, "the shadow alone")
    }

    @Test
    fun aFinishGoesWithItsTrianglesAsTheCameraSeesThem() {
        val gold = Finish(metallic = 1f, roughness = 0.2f)
        fun ball(finish: Finish?) = Mesh.sphere(1f, rgb(0xE0B050), segments = 12, rings = 8).also { it.finish = finish }
        val camera = Camera(Point3D(5f, 0f, 0f), fieldOfView = 60f)
        val lighting = Lighting(direction = Point3D(1f, 0f, 0f), points = listOf(
            PointLight(Point3D(0f, 50f, 0f), Color.White, 3f), PointLight(Point3D(3f, 0f, 0f), rgb(0xFF0000), 4f),
        ))
        val shiny = triangles(camera, lighting) { mesh(ball(gold)) }.single()
        val matt = triangles(camera, lighting) { mesh(ball(null)) }.single()
        assertNull(matt.pictures)
        assertContentEquals(matt.colors, shiny.colors, "lit at its vertices for who cannot do more")
        val pictures = shiny.pictures!!
        for (t in 0 until shiny.count) {
            assertTrue(pictures.finishes[t] === gold)
            assertNull(pictures.pictures[t])
            for (k in 0 until 3) {
                assertEquals(rgb(0xE0B050).argb, pictures.tints[t * 3 + k], "its own colour, without light")
                val f = t * 18 + k * 6
                // The middle of the ball is five in front of the camera, and its surface faces away from there.
                for ((i, middle) in listOf(0f, 0f, -5f).withIndex()) {
                    assertNear(pictures.faces[f + i] - middle, pictures.faces[f + 3 + i], 0.01f, "corner $k of triangle $t")
                }
            }
        }
        val light = pictures.finishLight!!.numbers
        assertEquals(listOf(0f, 0f, 1f, 1f), light.take(4).map { if (abs(it) < 1e-6f) 0f else it }, "the sun is behind the camera, one lamp reaches the ball")
        assertEquals(listOf(-2f, 4f), listOf(light[8 * 4 + 2], light[8 * 4 + 3]), "it hangs two in front of the camera")
        assertEquals(1f, light[9 * 4])

        assertNull(triangles(camera, Lighting(finishes = false)) { mesh(ball(gold)) }.single().pictures, "the scene wants none")
        assertNull(triangles(camera) { mesh(ball(gold), lit = false) }.single().pictures, "what is not lit has none")
        val shadow = castShadows(ops(above, Lighting(direction = Point3D(0f, 1f, 0f))) { mesh(ball(gold), Transform3D().translate(0f, 1f, 0f), castsShadow = true) })
        assertNull(shadow.pictures)
    }

    /** What a finish is lit by follows the camera and the light, also where the mesh stood still. */
    @Test
    fun aFinishThatChangesIsDrawnAnew() {
        val ball = Mesh.sphere(1f, rgb(0xE0B050), segments = 12, rings = 8)
        var lighting = Lighting()
        val view = SceneView({ mesh(ball) }, { Camera(Point3D(0f, 0f, 5f)) }, { lighting })
        val window = Window(FakeHost(), view)
        fun frame(): DrawOp.Triangles {
            view.frame++
            window.draw(100f, 100f)
            return window.scene.ops.filterIsInstance<DrawOp.Triangles>().single()
        }
        repeat(3) { assertNull(frame().pictures) }
        val metal = Finish(metallic = 1f)
        ball.finish = metal
        repeat(3) { assertTrue(frame().pictures!!.finishes[0] === metal) }
        val before = frame().pictures!!.edition
        lighting = Lighting(surroundings = Surroundings(above = rgb(0x0000FF), horizon = Color.White, below = Color.Black))
        val changed = frame().pictures!!
        assertEquals(listOf(0f, 0f, 1f), changed.finishLight!!.numbers.slice(20..22))
        assertTrue(changed.edition != before || changed.finishes[0] === metal)
        lighting = Lighting(finishes = false)
        assertTrue(frame().pictures.let { it == null || it.finishLight == null || it.finishes[0] == null })
        lighting = Lighting()
        assertTrue(frame().pictures!!.finishes[0] === metal)
        ball.finish = null
        assertTrue(frame().pictures.let { it == null || it.finishLight == null || it.finishes[0] == null })
    }

    @Test
    fun halfFloatsKeepWhatElevenBitsCan() {
        val exact = listOf(0f, 1f, -1f, 0.5f, 0.25f, -2.5f, 1024f, 65504f, 1f / 16777216f, 6.1035156e-5f)
        for (value in exact) assertEquals(value, FinishCorners.halfOf(value))
        assertEquals(0x3C00, FinishCorners.toHalf(1f))
        assertEquals(0xC000, FinishCorners.toHalf(-2f))
        assertEquals(65504f, FinishCorners.halfOf(1e9f), "nothing becomes endless")
        val random = Random(3)
        repeat(2000) {
            val value = (random.nextFloat() - 0.5f) * 200f
            assertNear(value, FinishCorners.halfOf(value), abs(value) / 2048f + 1e-7f)
        }
    }

    /** The triangles one frame of [draw] writes, with the window at 100 by 100. */
    private fun triangles(
        camera: Camera = Camera(Point3D(0f, 0f, 5f), fieldOfView = 90f),
        lighting: Lighting = Lighting.Default,
        draw: Scene3DScope.() -> Unit,
    ): List<DrawOp.Triangles> {
        val window = Window(FakeHost(), SceneView(draw, { camera }, { lighting }))
        window.draw(100f, 100f)
        return window.scene.ops.filterIsInstance<DrawOp.Triangles>()
    }

    /** Every operation one frame of [draw] writes, with the window at 100 by 100. */
    private fun ops(
        camera: Camera = Camera(Point3D(0f, 0f, 5f), fieldOfView = 90f),
        lighting: Lighting = Lighting.Default,
        draw: Scene3DScope.() -> Unit,
    ): List<DrawOp> {
        val window = Window(FakeHost(), SceneView(draw, { camera }, { lighting }))
        window.draw(100f, 100f)
        // Hundreds of them are drawn in here, and an open window is kept with all its arrays.
        return window.scene.ops.also { window.dispose() }
    }

    // Ten above the origin looking straight down, -z up the canvas: at the ground a unit is
    // five pixels, and (x, 0, z) lands on (50 + 5x, 50 + 5z).
    private val above = Camera(Point3D(0f, 10f, 0f), target = Point3D.Origin, fieldOfView = 90f, up = Point3D(0f, 0f, -1f))

    /** The triangles drawn in the shadows' layer of [ops]. */
    private fun castShadows(ops: List<DrawOp>): DrawOp.Triangles {
        val layer = ops.indexOfFirst { it is DrawOp.PushLayer }
        assertTrue(layer >= 0, "a layer for the shadows")
        assertEquals(DrawOp.PopLayer, ops[layer + 2])
        return ops[layer + 1] as DrawOp.Triangles
    }

    /**
     * A call that comes again as it was is copied from the last frame (from the third on: the
     * second keeps it, or the first after a change of what rested before), and every frame looks as if drawn afresh, whatever changes in between:
     * a mesh's transform, its colours or shape, the camera, the light, the calls themselves.
     */
    @Test
    fun aCallThatComesAgainIsCopiedAndLooksTheSame() {
        val floor = Mesh.plane(8f, 8f, rgb(0x9CC484), segments = 4)
        val box = Mesh.box(1f, 1.5f, 1f, rgb(0xD9603B))
        val ball = Mesh.sphere(0.5f, rgb(0x3B7DD8), segments = 8, rings = 4)
        val turn = Transform3D()
        var angle = 20f
        var withBall = true
        var camera = Camera(Point3D(0f, 3f, 6f), target = Point3D(0f, 0.5f, 0f), near = 1f)
        var sun = Point3D(-0.4f, 1f, 0.6f)
        var scope: Scene3DScope? = null
        val draw: Scene3DScope.() -> Unit = {
            scope = this
            ground(floor)
            mesh(box, turn.reset().rotateY(angle), castsShadow = true)
            if (withBall) mesh(ball, Transform3D().translate(1.5f, 0.5f, 0f))
            softShadow(-1.5f, 0.5f, 0.6f)
            // Through the near plane: the cut vertices are kept too.
            mesh(box, Transform3D().translate(0f, 2.5f, 5f))
        }
        val lighting = { Lighting(direction = sun, shadows = CastShadows(softness = 0.3f)) }
        val view = SceneView(draw, { camera }, lighting)
        val window = Window(FakeHost(), view)

        // How many frames in a row the window's scene has given what it wrote before.
        var unchanged = 0
        fun frame(copied: Int?, change: () -> Unit = {}) {
            change()
            view.frame++
            window.draw(100f, 100f)
            if (copied != null) assertEquals(copied, scope!!.copiedCalls, "calls copied")
            unchanged = scope!!.unchangedFrames
            val drawn = window.scene.ops.filterIsInstance<DrawOp.Triangles>()
            val fresh = triangles(camera, lighting(), draw)
            assertEquals(fresh.size, drawn.size)
            for ((a, b) in drawn.zip(fresh)) {
                assertEquals(b.count, a.count)
                assertContentEquals(b.xy.copyOf(b.count * 6), a.xy.copyOf(a.count * 6))
                assertContentEquals(b.colors.copyOf(b.count * 3), a.colors.copyOf(a.count * 3))
                assertContentEquals(b.depths?.copyOf(b.count * 3), a.depths?.copyOf(a.count * 3))
            }
        }

        frame(0)
        frame(0)
        frame(6)
        // With every call copied the frame is the last one's: it is not sorted and written
        // again, and what the scene gets is still what drawing afresh gives.
        assertEquals(1, unchanged)
        frame(6)
        assertEquals(2, unchanged)
        // The box turns: it is worked out again, every frame, and the rest copied.
        frame(4) { angle = 50f }
        assertEquals(0, unchanged)
        frame(4) { angle = 80f }
        frame(4)
        frame(6)
        // Recoloured or grown, a mesh is worked out again. As it rested before, it is taken to
        // do so now, and kept at once.
        frame(5) { ball.recolor(rgb(0xF2C94C)) }
        frame(6)
        frame(6)
        // Without the ball, the calls after it are in other places.
        frame(3) { withBall = false }
        frame(5)
        frame(5)
        // A new camera or sun: nothing is kept.
        frame(0) { camera = Camera(Point3D(1f, 3f, 6f), target = Point3D(0f, 0.5f, 0f), near = 1f) }
        frame(5)
        frame(0) { sun = Point3D(0.5f, 1f, 0.2f) }
        frame(5)
        // Twice in a row, and it is not kept at once again.
        frame(0) { sun = Point3D(0.5f, 1f, 0.3f) }
        frame(0) { sun = Point3D(0.5f, 1f, 0.4f) }
        frame(0)
        frame(5)
        // The same camera and light made anew: still the same.
        frame(5) { camera = Camera(Point3D(1f, 3f, 6f), target = Point3D(0f, 0.5f, 0f), near = 1f) }
        // A wider lens from the same place: what stood still is seen anew.
        frame(null) { camera = Camera(Point3D(1f, 3f, 6f), target = Point3D(0f, 0.5f, 0f), near = 1f, fieldOfView = 70f) }
        repeat(3) { frame(null) }
    }

    /** What a frame's 3D cost, as [Window.onFrameStats] and the inspector tell it. */
    @Test
    fun theFramesStatsSayWhatMovedIn3D() {
        // Enough triangles that stand still for their order to be kept.
        val floor = Mesh.plane(8f, 8f, Color.White, segments = 16)
        val box = Mesh.box(1f, 1f, 1f, Color.White)
        val turn = Transform3D()
        var angle = 0f
        var scope: Scene3DScope? = null
        val draw: Scene3DScope.() -> Unit = {
            scope = this
            ground(floor)
            mesh(box, turn.reset().rotateY(angle))
        }
        val view = SceneView(draw, { Camera(Point3D(0f, 6f, 6f), fieldOfView = 90f) }, { Lighting.Default })
        val window = Window(FakeHost(), view)
        var numbers = emptyList<Int>()
        window.onFrameStats = {
            numbers = listOf(it.scenes3d, it.trianglesCopied, it.trianglesWorkedOut, it.trianglesSorted)
            assertTrue(it.scene3dNanos in 0..it.paintNanos)
        }
        fun frame(turned: Float = 0f): List<Int> {
            angle += turned
            view.frame++
            window.draw(100f, 100f)
            return numbers
        }

        frame()
        val all = scope!!.keptTriangles
        assertEquals(listOf(1, 0, all, all), numbers, "all of it is new")
        frame()
        assertEquals(listOf(1, all, 0, 0), frame(), "nothing moved")
        repeat(4) { frame(turned = 90f) }
        val still = numbers[1]
        assertTrue(still >= 256, "the floor is copied: $numbers")
        assertEquals(listOf(1, still, all - still, all - still), numbers, "only the box is worked out and sorted")

        // A view that replays what it painted draws no 3D.
        window.draw(100f, 100f)
        assertEquals(listOf(0, 0, 0, 0), numbers)

        window.inspecting = true
        frame(turned = 90f)
        window.draw(100f, 100f)
        val texts = window.scene.ops.filterIsInstance<DrawOp.Text>().map { it.layout.text }
        assertTrue(texts.any { it.startsWith("3D ") && it.endsWith(" ms: $all triangles, ${all - still} worked out, ${all - still} sorted") }, "$texts")
        window.dispose()
    }

    /** A lamp that flickers costs only the meshes it reaches their light; the others are copied. */
    @Test
    fun aLampChangesOnlyWhatItReaches() {
        val box = Mesh.box(1f, 1f, 1f, Color.White)
        var strength = 1f
        var at = Point3D(-3f, 2f, 0f)
        var scope: Scene3DScope? = null
        val draw: Scene3DScope.() -> Unit = {
            scope = this
            // Its shadow is a call of its own, and no lamp's business.
            mesh(box, Transform3D().translate(-3f, 0f, 0f), castsShadow = true)
            mesh(box, Transform3D().translate(3f, 0f, 0f))
            mesh(box, Transform3D().translate(0f, 0f, 0f), lit = false)
        }
        val camera = Camera(Point3D(0f, 2f, 6f), fieldOfView = 90f)
        val lighting = { Lighting(points = listOf(PointLight(at, Color.Black.mix(Color.White, strength), range = 3f))) }
        val view = SceneView(draw, { camera }, lighting)
        val window = Window(FakeHost(), view)
        fun frame(copied: Int, change: () -> Unit = {}) {
            change()
            view.frame++
            window.draw(100f, 100f)
            assertEquals(copied, scope!!.copiedCalls)
            val drawn = window.scene.ops.filterIsInstance<DrawOp.Triangles>().last()
            val fresh = triangles(camera, lighting(), draw).last()
            assertContentEquals(fresh.colors.copyOf(fresh.count * 3), drawn.colors.copyOf(drawn.count * 3))
        }
        frame(0)
        frame(0)
        frame(4)
        frame(3) { strength = 0.7f }
        frame(3) { strength = 0.9f }
        frame(3)
        frame(4)
        // Carried over to the other box, it lights that one and leaves the first, dark now, at rest.
        frame(2) { at = Point3D(3f, 2f, 0f) }
        frame(4)
    }

    /** How bright a floor of 1 by 1 fields around the origin is at a corner (x, z) under [lamp], from 0 to 255. */
    private fun floorUnder(lamp: PointLight): (x: Int, z: Int) -> Int {
        val floor = Mesh.plane(12f, 12f, Color.White, segments = 12)
        val drawn = triangles(above, Lighting(color = Color.Black, ambient = Color.Black, points = listOf(lamp))) { mesh(floor) }.single()
        return { x, z ->
            val at = (0 until drawn.count * 3).first { abs(drawn.xy[2 * it] - 50f - x * 5f) < 0.1f && abs(drawn.xy[2 * it + 1] - 50f - z * 5f) < 0.1f }
            Color(drawn.colors[at]).red
        }
    }

    @Test
    fun aSpotLightsWhatIsInItsCone() {
        val lamp = Point3D(0f, 4f, 0f)
        val all = floorUnder(PointLight(lamp, range = 40f))
        // 60 degrees to each side reach 6.9 on the floor, 30 degrees 2.3.
        val sharp = floorUnder(SpotLight(lamp, Point3D.Origin, range = 40f, angle = 60f, softness = 0f))
        for (x in -5..5) for (z in -5..5) {
            val inside = x * x + z * z < 2.3f * 2.3f
            assertEquals(if (inside) all(x, z) else 0, sharp(x, z), "$x, $z")
        }
        assertTrue(all(5, 0) > 40, "the lamp itself lights that: ${all(5, 0)}")
        // Soft from the middle on, it is as bright there and fades outwards to the same rim.
        val soft = floorUnder(SpotLight(lamp, Point3D.Origin, range = 40f, angle = 60f, softness = 1f))
        assertEquals(all(0, 0), soft(0, 0))
        assertTrue(soft(1, 0) in 1 until all(1, 0) && soft(2, 0) in 1 until soft(1, 0) && soft(3, 0) == 0, "${soft(1, 0)}, ${soft(2, 0)}")
        // Leaning, it lights the floor where it points; how far its target is does not matter.
        val aside = floorUnder(SpotLight(lamp, Point3D(3f, 0f, 0f), range = 40f, angle = 20f))
        val further = floorUnder(SpotLight(lamp, Point3D(6f, -4f, 0f), range = 40f, angle = 20f))
        assertEquals(all(3, 0), aside(3, 0))
        for (x in -5..5) assertEquals(aside(x, 0), further(x, 0))
        assertEquals(0, aside(0, 0))
        // At 180 degrees it lights all that is in front of it, and without a way to shine all around.
        assertEquals(all(5, 5), floorUnder(SpotLight(lamp, Point3D.Origin, range = 40f, angle = 180f, softness = 0f))(5, 5))
        assertEquals(all(5, 5), floorUnder(SpotLight(lamp, lamp, range = 40f, angle = 10f))(5, 5))
        assertFailsWith<IllegalArgumentException> { SpotLight(lamp, Point3D.Origin, angle = 0f) }
        assertFailsWith<IllegalArgumentException> { SpotLight(lamp, Point3D.Origin, softness = 1.5f) }
    }

    /** A spot that wanders costs only what it falls on its light, and never leaves out what it reaches. */
    @Test
    fun aSpotChangesOnlyWhatItFallsOn() {
        val box = Mesh.box(1f, 1f, 1f, Color.White)
        val camera = Camera(Point3D(0f, 2f, 9f), fieldOfView = 90f)
        val dice = Random(5)
        var spot = SpotLight(Point3D(0f, 3f, 0f), Point3D(-3f, 0f, 0f), angle = 30f)
        var scope: Scene3DScope? = null
        val draw: Scene3DScope.() -> Unit = {
            scope = this
            for (x in -4..4) mesh(box, Transform3D().translate(x * 1.5f, 0f, 0f))
        }
        val lighting = { Lighting(ambient = Color.Black, color = Color.Black, points = listOf(spot)) }
        val view = SceneView(draw, { camera }, lighting)
        val window = Window(FakeHost(), view)
        window.draw(100f, 100f)
        view.frame++
        window.draw(100f, 100f)
        spot = SpotLight(spot.position, Point3D(-3f, 0f, 0.5f), angle = 30f)
        view.frame++
        window.draw(100f, 100f)
        assertTrue(scope!!.copiedCalls >= 5, "${scope!!.copiedCalls} of nine boxes were left as they were")
        // Left out only where nothing of it arrives: a corner far away, in no triangle, makes the
        // same box one that every lamp may reach.
        val wide = Mesh.box(1f, 1f, 1f, Color.White).apply { vertex(80f, 0f, 0f, 0f, 1f, 0f, Color.White) }
        var dark = 0
        repeat(400) {
            fun number(from: Float, to: Float) = from + dice.nextFloat() * (to - from)
            val light = SpotLight(
                Point3D(number(-4f, 4f), number(-1f, 4f), number(-3f, 4f)), Point3D(number(-4f, 4f), number(-1f, 4f), number(-3f, 4f)),
                range = 30f, angle = number(1f, 180f), softness = dice.nextFloat(),
            )
            val alone = Lighting(ambient = Color.Black, color = Color.Black, points = listOf(light))
            val lit = triangles(camera, alone) { mesh(box) }.single()
            val expected = triangles(camera, alone) { mesh(wide) }.single()
            assertContentEquals(expected.colors.copyOf(expected.count * 3), lit.colors.copyOf(lit.count * 3), "${light.position} to ${light.target}, ${light.angle}")
            if (lit.colors.copyOf(lit.count * 3).all { it == Color.Black.argb }) dark++
        }
        assertTrue(dark in 40..360, "$dark of 400 missed the box")
    }

    /** A shadow cast on its own is the one the mesh would cast, without the mesh. */
    @Test
    fun aShadowCanBeCastByAnotherMesh() {
        val box = Mesh.box(2f, 3f, 2f, Color.White)
        val lighting = Lighting(direction = Point3D(1f, 1f, 0f), shadows = CastShadows(softness = 0.2f))
        val both = ops(above, lighting) { mesh(box, castsShadow = true) }
        val alone = ops(above, lighting) { castShadow(box) }
        val a = castShadows(both)
        val b = castShadows(alone)
        assertContentEquals(a.xy.copyOf(a.count * 6), b.xy.copyOf(b.count * 6))
        assertContentEquals(a.colors.copyOf(a.count * 3), b.colors.copyOf(b.count * 3))
        assertEquals(1, alone.filterIsInstance<DrawOp.Triangles>().size, "only the shadow")
        // The sun below the horizon: none.
        assertEquals(0, ops(above, Lighting(direction = Point3D(0f, -1f, 0f))) { castShadow(box) }.filterIsInstance<DrawOp.Triangles>().size)
    }

    /**
     * What is left out because its whole mesh is outside the view, or because no lamp reaches
     * it, is nothing one would have seen: the same scene with meshes that seem to reach
     * everywhere, for a vertex no triangle uses lies far off, comes out the same.
     */
    @Test
    fun leavingOutWholeMeshesChangesNothingOneSees() {
        val random = kotlin.random.Random(7)
        fun number(from: Float, to: Float) = from + (to - from) * random.nextFloat()
        val shapes = listOf(
            Mesh.box(1f, 1.5f, 0.6f, rgb(0xD9603B)), Mesh.sphere(0.7f, rgb(0x3B7DD8), segments = 7, rings = 4),
            Mesh.cone(0.4f, 2f, rgb(0x9CC484), segments = 5),
        )
        val everywhere = shapes.map { shape ->
            Mesh().add(shape).also {
                it.vertex(-900f, -900f, -900f, 0f, 1f, 0f, Color.White)
                it.vertex(900f, 900f, 900f, 0f, 1f, 0f, Color.White)
            }
        }
        var drawn = 0
        repeat(60) {
            val places = List(30) {
                val t = Transform3D().translate(number(-14f, 14f), number(-2f, 4f), number(-14f, 14f)).rotateY(number(0f, 360f)).rotateX(number(0f, 90f))
                // Some slanted, some mirrored.
                if (it % 3 == 0) t.scale(number(0.2f, 3f), number(0.2f, 3f), if (it % 2 == 0) 1f else -1f).rotateZ(number(0f, 180f)) else t
            }
            val eye = Point3D(number(-6f, 6f), number(1f, 5f), number(-6f, 6f))
            val camera = Camera(eye, Point3D(number(-6f, 6f), 0f, number(-6f, 6f)), fieldOfView = number(30f, 80f), near = 1f, far = 16f)
            val lighting = Lighting(
                direction = Point3D(number(-2f, 2f), 1f, number(-2f, 2f)),
                points = List(3) { PointLight(Point3D(number(-8f, 8f), number(0f, 3f), number(-8f, 8f)), rgb(0xFFC080), range = number(1f, 6f)) },
                shadows = CastShadows(softness = 0.4f),
            )
            fun picture(meshes: List<Mesh>): List<List<String>> = ops(camera, lighting) {
                places.forEachIndexed { i, place -> mesh(meshes[i % 3], place, castsShadow = i % 2 == 0) }
            }.filterIsInstance<DrawOp.Triangles>().map { op ->
                (0 until op.count).map { t ->
                    // Only the depths, and with them the order of what is equally far, may differ.
                    (0 until 6).joinToString { op.xy[t * 6 + it].toString() } + (0 until 3).joinToString { op.colors[t * 3 + it].toString() }
                }.sorted()
            }
            val a = picture(shapes)
            val b = picture(everywhere)
            assertEquals(b, a)
            drawn += a.sumOf { it.size }
        }
        assertTrue(drawn > 1000, "there was something to see")
    }

    /**
     * Of what moves, the triangles beside the canvas are left out before they are lit and
     * sorted. A call that comes again as it was is kept whole, so the second frame of the same
     * scene shows what leaving nothing out gives: not a corner, a colour or a depth differs.
     */
    @Test
    fun leavingOutWhatLiesBesideTheCanvasChangesNothing() {
        var spared = 0
        for (seed in 0 until 24) {
            val random = Random(seed)
            // A long row of houses that goes by, and a floor and a pole that stand.
            val houses = Mesh()
            for (k in 0 until 24) {
                val shape = if (k % 3 == 0) Mesh.sphere(0.5f, rgb(0x3B7DD8), segments = 8, rings = 5) else Mesh.box(0.6f, 1f + random.nextFloat(), 0.6f, rgb(0xD9603B))
                houses.add(shape, Transform3D().translate(k * 1.1f - 13f, random.nextFloat() * 3f - 1f, random.nextFloat() * 3f - 2f).rotateY(random.nextFloat() * 90f))
            }
            if (seed % 4 == 0) paint(houses)
            if (seed % 5 == 0) houses.finish = Finish(metallic = 1f)
            val floor = Mesh.plane(12f, 12f, rgb(0x9CC484), segments = 16)
            val pole = Mesh.cylinder(0.1f, 3f, rgb(0x808080))
            var x = 0f
            var scope: Scene3DScope? = null
            val draw: Scene3DScope.() -> Unit = {
                scope = this
                smoothEdges = seed % 2 == 0
                mendOverlaps = seed % 7 == 0
                ground(floor)
                mesh(pole, layer = 1)
                mesh(houses, Transform3D().translate(x, 0f, 0f).rotateY(seed * 3f), castsShadow = seed % 3 != 0)
            }
            val camera = Camera(Point3D(0f, 1.5f, 5f), target = Point3D(0f, 0.5f, 0f), near = 1.5f, fieldOfView = 40f)
            val lighting = Lighting(shadows = CastShadows(softness = if (seed % 2 == 0) 0.2f else 0f), fog = Fog(Color.White, 5f, 15f))
            val view = SceneView(draw, { camera }, { lighting })
            val window = Window(FakeHost(), view)
            for (frame in 0 until 8) {
                x += 0.37f
                view.frame++
                window.draw(100f, 100f)
                val whole = SceneView(draw, { camera }, { lighting })
                val moving = scope!!
                val other = Window(FakeHost(), whole)
                other.draw(100f, 100f)
                whole.frame++
                other.draw(100f, 100f)
                spared += scope!!.keptTriangles - moving.keptTriangles
                assertEquals(other.scene.ops.map { it::class }, window.scene.ops.map { it::class }, "seed $seed, frame $frame")
                for ((a, b) in window.scene.ops.filterIsInstance<DrawOp.Triangles>().zip(other.scene.ops.filterIsInstance<DrawOp.Triangles>())) {
                    assertEquals(b.count, a.count, "seed $seed, frame $frame")
                    assertContentEquals(b.xy, a.xy, "seed $seed, frame $frame")
                    assertContentEquals(b.colors, a.colors, "seed $seed, frame $frame")
                    assertContentEquals(b.depths, a.depths, "seed $seed, frame $frame")
                    assertSamePictures(b, a, "seed $seed, frame $frame")
                }
            }
        }
        assertTrue(spared > 24 * 8 * 100, "only $spared triangles were left out")
    }

    /** A canvas that grows shows what lay beside it, also of what stood still and was copied. */
    @Test
    fun aWiderCanvasShowsWhatLayBesideIt() {
        val row = Mesh()
        for (k in -10..10) row.add(Mesh.box(0.5f, 0.5f, 0.5f, Color.White), Transform3D().translate(k.toFloat(), 0f, 0f))
        val draw: Scene3DScope.() -> Unit = { mesh(row) }
        fun view() = object : View() {
            var frame by state(0)
            override fun render(): Element = canvas({ size(100.percent, 100.px) }) { frame.let { }; scene3d(Camera(Point3D(0f, 0f, 5f), fieldOfView = 40f)) { draw() } }
        }
        for (before in 1..4) {
            val kept = view()
            val window = Window(FakeHost(), kept)
            repeat(before) { kept.frame++; window.draw(100f, 100f) }
            kept.frame++
            window.draw(300f, 100f)
            val fresh = Window(FakeHost(), view())
            fresh.draw(300f, 100f)
            val a = window.scene.ops.filterIsInstance<DrawOp.Triangles>().single()
            val b = fresh.scene.ops.filterIsInstance<DrawOp.Triangles>().single()
            assertEquals(b.count, a.count, "after $before frames")
            assertContentEquals(b.xy.copyOf(b.count * 6), a.xy.copyOf(a.count * 6))
        }
    }

    /**
     * While a figure moves through a scene that stands still, only the figure's triangles are
     * sorted and put between the others: every frame must look as if all of them were sorted.
     */
    @Test
    fun whatStoodStillIsNotSortedAgainAndLooksTheSame() {
        var merged = 0
        for (seed in 0 until 30) {
            val random = Random(seed)
            val floor = Mesh.plane(12f, 12f, rgb(0x9CC484), segments = 6)
            val ball = Mesh.sphere(0.7f, rgb(0x3B7DD8), segments = 12, rings = 8)
            val box = Mesh.box(0.5f, 1.5f, 0.5f, rgb(0xD9603B))
            // In every third scene some carry a picture: what stands, what moves, or the floor.
            if (seed % 3 == 0) {
                for (mesh in listOf(floor, ball, box)) if (random.nextBoolean()) paint(mesh)
            }
            // And in every fourth some are of metal, with a lamp that shines on them.
            if (seed % 4 == 0) {
                for (mesh in listOf(floor, ball, box)) if (random.nextBoolean()) mesh.finish = Finish(metallic = 1f)
            }
            // Things that stand in the scene, some with a shadow, some on a layer of their own;
            // the figure is drawn after some of them and before the others.
            val things = List(8) { floatArrayOf(random.nextFloat() * 8 - 4, random.nextFloat(), random.nextFloat() * 8 - 5) }
            val layers = List(8) { if (random.nextInt(4) == 0) random.nextInt(-1, 3) else 0 }
            val casts = List(8) { random.nextInt(3) == 0 }
            val figureAt = random.nextInt(9)
            val figureLayer = if (random.nextInt(3) == 0) random.nextInt(0, 5) else 0
            val figureCasts = random.nextBoolean()
            var x = -3f
            var scope: Scene3DScope? = null
            val draw: Scene3DScope.() -> Unit = {
                scope = this
                smoothEdges = seed % 5 == 0
                ground(floor)
                for (i in 0..8) {
                    if (i == figureAt) {
                        mesh(box, Transform3D().translate(x, 0.8f, 0.3f).rotateY(x * 40f), layer = figureLayer, castsShadow = figureCasts)
                        mesh(ball, Transform3D().translate(x, 1.9f, 0.3f).scale(0.5f), layer = figureLayer, castsShadow = figureCasts)
                    }
                    if (i < 8) mesh(ball, Transform3D().translate(things[i][0], things[i][1], things[i][2]), layer = layers[i], castsShadow = casts[i])
                }
            }
            val camera = Camera(Point3D(0f, 2.5f, 7f), target = Point3D(0f, 0.5f, 0f), near = 1.5f)
            val lighting = Lighting(shadows = CastShadows(softness = if (seed % 2 == 0) 0.2f else 0f), fog = Fog(Color.White, 5f, 15f),
                points = if (seed % 4 == 0) listOf(PointLight(Point3D(2f, 2f, 0f), rgb(0xFF8040), 3f)) else emptyList())
            val view = SceneView(draw, { camera }, { lighting })
            val window = Window(FakeHost(), view)
            for (frame in 0 until 14) {
                // Now and then it stands for a frame, or something else moves as well; less than
                // four pixels each, from which on smooth edges are not what they are at rest.
                if (frame != 7) x += 0.19f
                if (frame == 10) things[3][0] += 0.2f
                view.frame++
                window.draw(100f, 100f)
                merged += if (scope!!.mergedFrames > 0) 1 else 0
                val drawn = window.scene.ops
                val fresh = ops(camera, lighting, draw)
                assertSameTriangles(fresh, drawn, "seed $seed, frame $frame")
                val pictured = fresh.filterIsInstance<DrawOp.Triangles>()
                if (pictured.none { it.pictures != null }) continue
                // A scene with pictures is not taken apart.
                assertEquals(fresh.map { it::class }, drawn.map { it::class }, "seed $seed, frame $frame")
                for ((a, b) in drawn.filterIsInstance<DrawOp.Triangles>().zip(pictured)) assertSamePictures(b, a, "seed $seed, frame $frame")
            }
        }
        assertTrue(merged > 100, "$merged of 420 frames sorted the figure alone")
    }

    /**
     * Figures that rest for a while and move on, as somebody who breathes does: they do not
     * count to what stands still, so that this is not sorted anew each time one of them moves,
     * and every frame looks as if drawn afresh.
     */
    @Test
    fun whatRestsBetweenItsMovesDoesNotHaveTheRestSortedAgain() {
        var sorted = 0
        for (seed in 0 until 6) {
            val random = Random(seed)
            val floor = Mesh.plane(12f, 12f, rgb(0x9CC484), segments = 20)
            val ball = Mesh.sphere(0.7f, rgb(0x3B7DD8), segments = 12, rings = 8)
            val figures = FloatArray(3) { it * 1.5f - 2f }
            // For how many frames each still rests.
            val rests = IntArray(3)
            var scope: Scene3DScope? = null
            val draw: Scene3DScope.() -> Unit = {
                scope = this
                smoothEdges = true
                ground(floor)
                for (i in 0 until 9) {
                    if (i % 3 == 0) mesh(ball, Transform3D().translate(figures[i / 3], 0.7f, i / 3 - 1f), layer = if (seed % 3 == i / 3) 1 else 0, castsShadow = i == 3)
                    mesh(ball, Transform3D().translate(i - 4f, 0.7f, i % 4 - 2f), castsShadow = i % 2 == 0)
                }
            }
            val camera = Camera(Point3D(0f, 2.5f, 7f), target = Point3D(0f, 0.5f, 0f), near = 1.5f)
            val lighting = Lighting(shadows = CastShadows(softness = 0.2f))
            val view = SceneView(draw, { camera }, { lighting })
            val window = Window(FakeHost(), view)
            for (frame in 0 until 160) {
                for (i in figures.indices) if (rests[i]-- <= 0) {
                    figures[i] += 0.03f
                    // Up to a second, and once so long that it stands still as the others do.
                    rests[i] = if (frame == 100) 48 else random.nextInt(if (seed % 2 == 0) 4 else 24)
                }
                view.frame++
                window.draw(100f, 100f)
                if (frame >= 10 && scope!!.mergedFrames == 0 && scope!!.unchangedFrames == 0) sorted++
                if (frame % 4 != 0 && frame != 101) continue
                assertSameTriangles(ops(camera, lighting, draw), window.scene.ops, "seed $seed, frame $frame")
            }
        }
        assertTrue(sorted <= 6 * 7, "$sorted of 900 frames sorted all of it")
    }

    /**
     * What [ops] draw, as numbers: the coordinates, colours and depths of the
     * triangles that follow each other, in however many operations they come, and an empty
     * array where a clip or a layer is between them.
     */
    private fun numbers(ops: List<DrawOp>): List<IntArray> {
        val rows = ArrayList<IntArray>()
        for (op in ops) {
            if (op !is DrawOp.Triangles) {
                rows.add(IntArray(0))
                continue
            }
            val numbers = IntArray(op.count * 12)
            for (t in 0 until op.count) {
                for (k in 0 until 6) numbers[t * 12 + k] = op.xy[t * 6 + k].toRawBits()
                for (k in 0 until 3) {
                    numbers[t * 12 + 6 + k] = op.colors[t * 3 + k]
                    numbers[t * 12 + 9 + k] = (op.depths?.get(t * 3 + k) ?: 0f).toRawBits()
                }
            }
            if (rows.last().isEmpty()) rows.add(numbers) else rows[rows.lastIndex] += numbers
        }
        return rows
    }

    private fun assertSameTriangles(expected: List<DrawOp>, actual: List<DrawOp>, what: String) {
        val b = numbers(expected)
        val a = numbers(actual)
        assertEquals(b.size, a.size, what)
        for (i in b.indices) assertTrue(b[i].contentEquals(a[i]), "$what, part $i")
    }

    /**
     * What lies before and behind a moving figure goes to the scene as it did in the frame
     * before, in arrays that say so by their edition; the frame still looks as if drawn afresh.
     */
    @Test
    fun whatStandsStillBeforeAndBehindAFigureKeepsItsEdition() {
        val floor = Mesh.plane(12f, 12f, rgb(0x9CC484), segments = 20)
        val ball = Mesh.sphere(0.7f, rgb(0x3B7DD8), segments = 24, rings = 16)
        val box = Mesh.box(0.5f, 1.5f, 0.5f, rgb(0xD9603B))
        var x = 0f
        var z = 0f
        var camera = Camera(Point3D(0f, 2.5f, 7f), target = Point3D(0f, 0.5f, 0f), near = 1.5f)
        val lighting = Lighting(shadows = CastShadows(softness = 0.2f))
        val draw: Scene3DScope.() -> Unit = {
            ground(floor)
            mesh(box, Transform3D().translate(x, 0.8f, z), castsShadow = true)
            for (i in 0 until 4) {
                mesh(ball, Transform3D().translate(i * 1.5f - 2.2f, 0.7f, -3f), castsShadow = true)
                mesh(ball, Transform3D().translate(i * 1.5f - 2.2f, 0.7f, 3f), castsShadow = true)
            }
        }
        val view = SceneView(draw, { camera }, { lighting })
        val window = Window(FakeHost(), view)
        val random = Random(5)
        // What each array held with its last edition, and how many triangles came as they were.
        val held = ArrayList<Triple<FloatArray, Int, FloatArray>>()
        var still = 0
        var all = 0
        for (frame in 0 until 400) {
            // To and fro, and now and then further than before.
            x = 2f * sin(frame * 0.2f)
            z = cos(frame * 0.13f) + if (frame > 300) random.nextFloat() else 0f
            if (frame == 200) camera = Camera(Point3D(1f, 2.5f, 7f), target = Point3D(0f, 0.5f, 0f), near = 1.5f)
            view.frame++
            window.draw(100f, 100f)
            if (frame % 7 == 0) assertSameTriangles(ops(camera, lighting, draw), window.scene.ops, "frame $frame")
            window.scene.replay(TrianglesOnly { xy, _, count, edition ->
                all += count
                if (edition != 0) {
                    val now = xy.copyOf(count * 6)
                    val before = held.indexOfFirst { it.first === xy }
                    if (before >= 0 && held[before].second == edition) {
                        assertTrue(now.contentEquals(held[before].third), "frame $frame: the same edition")
                        still += count
                    } else {
                        if (before >= 0) held.removeAt(before)
                        held.add(Triple(xy, edition, now))
                    }
                }
            })
        }
        assertTrue(still > all * 0.8f, "$still of $all triangles came as they were")
    }

    /**
     * What stands between two things that move, a carriage before a town and behind the grass,
     * comes as it was too, and is given up in the frame in which something moves through it.
     */
    @Test
    fun whatStandsStillBetweenWhatMovesKeepsItsEdition() {
        val floor = Mesh.plane(12f, 12f, rgb(0x9CC484), segments = 20)
        val town = Mesh.sphere(0.8f, rgb(0x9CC484), segments = 24, rings = 16)
        val carriage = Mesh.sphere(1f, rgb(0x3B7DD8), segments = 32, rings = 24)
        val lamp = Mesh.box(0.2f, 0.2f, 0.2f, rgb(0xD9603B))
        val camera = Camera(Point3D(0f, 1f, 7f))
        var x = 0f
        var inside = false
        val draw: Scene3DScope.() -> Unit = {
            ground(floor, Transform3D().translate(0f, -1f, 0f))
            mesh(town, Transform3D().translate(x, 0f, -3f))
            mesh(carriage, Transform3D().translate(-1f, 0f, 0f), layer = 1)
            mesh(carriage, Transform3D().translate(1f, 0f, 0f), layer = 1)
            mesh(lamp, Transform3D().translate(x, 0.5f, if (inside) 0.5f else 3f), layer = if (inside) 1 else 2)
        }
        val view = SceneView(draw, { camera }, { Lighting() })
        val window = Window(FakeHost(), view)
        var last = emptyList<Pair<FloatArray, Int>>()
        for (frame in 0 until 40) {
            x = sin(frame * 0.3f)
            inside = frame in 20 until 30
            view.frame++
            window.draw(100f, 100f)
            assertSameTriangles(ops(camera, Lighting(), draw), window.scene.ops, "frame $frame")
            val pieces = ArrayList<Triple<FloatArray, Int, Int>>()
            window.scene.replay(TrianglesOnly { xy, _, count, edition -> pieces.add(Triple(xy, count, edition)) })
            val same = pieces.filter { (xy, _, edition) -> edition != 0 && last.any { it.first === xy && it.second == edition } }
            if (frame in 8 until 20 || frame >= 36) {
                assertEquals(listOf(true, false, true, false), pieces.map { it in same }, "frame $frame: floor, town, carriages, lamp")
                assertEquals(2, same.size, "frame $frame")
                assertTrue(same.last().second > 600, "frame $frame: ${same.last().second} triangles")
            }
            last = pieces.map { it.first to it.third }
        }
    }

    /**
     * In a page that scrolls the canvas ends at other pixels in every frame, and its size is
     * the same all the same: what stands still in a scene goes on doing so. And what moves in it
     * is numbered, as the window draws it several times before the scene is painted again.
     */
    @Test
    fun aSceneInAPageThatScrollsKeepsWhatItHas() {
        val floor = Mesh.plane(12f, 12f, rgb(0x9CC484), segments = 20)
        val ball = Mesh.sphere(0.7f, rgb(0x3B7DD8), segments = 24, rings = 16)
        val sizes = HashSet<Pair<Float, Float>>()
        var x = 0f
        val scene = SceneView({
            ground(floor)
            sizes.add(width to height)
            mesh(ball, Transform3D().translate(0f, 0.7f, -2f))
            mesh(ball, Transform3D().translate(x, 0.7f, 2f))
        }, { Camera(Point3D(0f, 2.5f, 7f)) }, { Lighting() }, side = 73.3f)
        val page = object : View() {
            override fun render(): Element = div {
                size(100.px); overflowYScroll()
                div { h(31.3.px); flexNone() }
                child(scene)
                div { h(400.px); flexNone() }
            }
        }
        val window = Window(FakeHost(), page)
        fun pieces(): List<Pair<FloatArray, Int>> {
            window.draw(100f, 100f, scale = 2.625f)
            val pieces = ArrayList<Pair<FloatArray, Int>>()
            window.scene.replay(TrianglesOnly { xy, _, _, edition -> pieces.add(xy to edition) })
            return pieces
        }
        var last = pieces()
        for (frame in 0 until 80) {
            window.scroll(50f, 50f, 0f, if (frame < 40) 1.5238096f else -1.5238096f)
            val moves = frame % 4 == 0
            if (moves) { x = sin(frame * 0.1f); scene.frame++ }
            val now = pieces()
            val same = now.count { (xy, edition) -> edition != 0 && last.any { it.first === xy && it.second == edition } }
            if (!moves) assertEquals(now.size, same, "frame $frame: only elsewhere")
            else if (frame > 24) assertTrue(same in 1 until now.size, "frame $frame: $same of ${now.size} as they were")
            last = now
        }
        assertEquals(1, sizes.size, "the canvas's size: $sizes")
    }

    /** Few triangles and many are sorted in other ways, which give the same order. */
    @Test
    fun manyTrianglesAreSortedLikeFew() {
        val random = Random(3)
        for (many in listOf(300, 1500, 5000)) {
            val leaf = Mesh.plane(0.1f, 0.1f, rgb(0x9CC484))
            val leaves = Mesh()
            repeat(many / 2) {
                leaves.add(leaf, Transform3D().translate(random.nextFloat() * 4 - 2, random.nextFloat() * 4 - 2, random.nextFloat() * 8 - 4).rotateX(90f))
            }
            val drawn = ops(Camera(Point3D(0f, 0f, 12f)), Lighting()) { mesh(leaves); mesh(leaves, Transform3D().translate(0f, 0f, 0.01f), layer = 1) }
                .filterIsInstance<DrawOp.Triangles>().single()
            assertEquals(2 * leaves.triangleCount, drawn.count)
            // A sheet that faces the camera has one depth, and a higher layer all lower ones.
            for (t in 1 until drawn.count) {
                val before = drawn.depths!![t * 3 - 3]
                assertTrue(drawn.depths!![t * 3] <= before + 1e-4f, "triangle $t of ${drawn.count}")
            }
        }
    }

    /** A depth buffer compares the triangles of one operation, so there all that stands above the ground stays one. */
    @Test
    fun aDepthBufferGetsTheSceneInOnePiece() {
        val ball = Mesh.sphere(0.7f, rgb(0x3B7DD8), segments = 32, rings = 24)
        val host = object : WindowHost by FakeHost() {
            override val hasDepthBuffer: Boolean get() = true
        }
        var x = 0f
        val view = SceneView({
            mesh(ball, Transform3D().translate(0f, 0f, -2f))
            mesh(ball, Transform3D().translate(x, 0f, 0f).scale(0.3f))
            mesh(ball, Transform3D().translate(0f, 0f, 2f))
        }, { Camera(Point3D(0f, 0f, 7f)) }, { Lighting() })
        val window = Window(host, view)
        repeat(6) {
            x += 0.1f
            view.frame++
            window.draw(100f, 100f)
            assertEquals(1, window.scene.ops.filterIsInstance<DrawOp.Triangles>().size)
        }
    }

    /**
     * A canvas that is the root of its view has no parent to keep a scene in: the view's own
     * state holds it, so that its calls are copied as well (the weather's scene is one).
     */
    @Test
    fun aCanvasAtTheRootOfItsViewKeepsItsScene() {
        class Stage : View() {
            var frame by state(0)
            var scope: Scene3DScope? = null
            var drawn = 0
            val box = Mesh.box(1f, 1f, 1f, Color.White)

            override fun render(): Element = canvas({ size(100.px) }) {
                frame.let { }
                scene3d(Camera(Point3D(0f, 0f, 5f), fieldOfView = 90f)) {
                    scope = this
                    drawn++
                    mesh(box)
                }
            }
        }

        class Page(val stage: Stage) : View() {
            override fun render(): Element = div { size(100.px); child(stage) }
        }

        val stage = Stage()
        val window = Window(FakeHost(), Page(stage))
        val scopes = HashSet<Scene3DScope>()
        repeat(3) {
            stage.frame++
            window.draw(100f, 100f)
            scopes.add(stage.scope!!)
        }
        assertEquals(3, stage.drawn)
        assertEquals(1, scopes.size, "one scope, kept")
        assertEquals(1, stage.scope!!.copiedCalls)
    }

    private fun DrawOp.Triangles.xs() = (0 until count * 3).map { xy[2 * it] }
    private fun DrawOp.Triangles.ys() = (0 until count * 3).map { xy[2 * it + 1] }

    private fun assertNear(expected: Float, actual: Float, tolerance: Float = 0.001f, what: String = "") {
        assertTrue(abs(expected - actual) <= tolerance, "$what: expected $expected, got $actual")
    }

    // -----------------------------------------------------------------------------------------
    // Transforms
    // -----------------------------------------------------------------------------------------

    @Test
    fun laterCallsWorkInTheCoordinatesOfEarlierOnes() {
        // Turned a quarter about y, then moved: the move is along the turned x, which is -z.
        val t = Transform3D().rotateY(90f).translate(1f, 0f, 0f)
        val p = t.apply(Point3D.Origin)
        assertNear(0f, p.x); assertNear(0f, p.y); assertNear(-1f, p.z)
        // Moved, then turned: the point turns about its own place and stays where it was moved.
        val q = Transform3D().translate(1f, 0f, 0f).rotateY(90f).apply(Point3D(0f, 0f, 1f))
        assertNear(2f, q.x); assertNear(0f, q.z)
    }

    @Test
    fun rotationsTurnAnticlockwiseSeenFromTheirAxis() {
        val x = Transform3D().rotateX(90f).apply(Point3D(0f, 1f, 0f))
        assertNear(1f, x.z, what = "y towards z")
        val y = Transform3D().rotateY(90f).apply(Point3D(0f, 0f, 1f))
        assertNear(1f, y.x, what = "z towards x")
        val z = Transform3D().rotateZ(90f).apply(Point3D(1f, 0f, 0f))
        assertNear(1f, z.y, what = "x towards y")
    }

    @Test
    fun multiplyAppliesTheOtherInsideThis() {
        val a = Transform3D().translate(0f, 2f, 0f)
        val b = Transform3D().scale(3f)
        val p = Transform3D().set(a).multiply(b).apply(Point3D(1f, 1f, 1f))
        assertEquals(Point3D(3f, 5f, 3f), p)
        assertEquals(Point3D(3f, 5f, 3f), Transform3D().translate(0f, 2f, 0f).scale(3f).apply(Point3D(1f, 1f, 1f)))
    }

    // -----------------------------------------------------------------------------------------
    // Meshes
    // -----------------------------------------------------------------------------------------

    @Test
    fun aRoundedBoxFillsItsBoundsWithRoundEdgesAndFacesOutwards() {
        val box = Mesh.roundedBox(2f, 1f, 0.6f, 0.2f, Color.White, segments = 3)
        assertFacesOutwards(box, Point3D(0f, 0.5f, 0f), "rounded box")
        var lo = Point3D(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE)
        var hi = Point3D(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        for (v in 0 until box.vertexCount) {
            val p = box.position(v)
            lo = Point3D(minOf(lo.x, p.x), minOf(lo.y, p.y), minOf(lo.z, p.z))
            hi = Point3D(maxOf(hi.x, p.x), maxOf(hi.y, p.y), maxOf(hi.z, p.z))
            // Nothing beyond the round of an edge: a corner's points lie on a ball of the radius.
            val dx = maxOf(0f, abs(p.x) - 0.8f); val dy = maxOf(0f, abs(p.y - 0.5f) - 0.3f); val dz = maxOf(0f, abs(p.z) - 0.1f)
            assertNear(0.2f, kotlin.math.sqrt(dx * dx + dy * dy + dz * dz).let { if (it == 0f) 0.2f else it }, 0.0005f, "on the round")
        }
        assertNear(-1f, lo.x); assertNear(1f, hi.x)
        assertNear(0f, lo.y); assertNear(1f, hi.y)
        assertNear(-0.3f, lo.z); assertNear(0.3f, hi.z)
        // A face's middle is flat and faces straight out; the corners are cut off.
        assertTrue((0 until box.vertexCount).none { abs(box.position(it).x) > 0.9f && abs(box.position(it).y - 0.5f) > 0.45f && abs(box.position(it).z) > 0.25f })

        // As thick as twice the radius it is a capsule standing up, without flat strips.
        val capsule = Mesh.roundedBox(0.2f, 1f, 0.2f, 0.1f, Color.White, segments = 3)
        assertFacesOutwards(capsule, Point3D(0f, 0.5f, 0f), "capsule")
        assertTrue(capsule.triangleCount < box.triangleCount)
    }

    /**
     * Every triangle turns anticlockwise about its vertices' normals, and those point away
     * from [inside], a point within the closed shape.
     */
    private fun assertFacesOutwards(mesh: Mesh, inside: Point3D, name: String) {
        assertTrue(mesh.triangleCount > 0, "$name has triangles")
        for (t in 0 until mesh.triangleCount) {
            val a = mesh.position(mesh.corner(t, 0))
            val b = mesh.position(mesh.corner(t, 1))
            val c = mesh.position(mesh.corner(t, 2))
            val face = (b - a) cross (c - a)
            assertTrue(face.length > 1e-6f, "$name: triangle $t has an area")
            val middle = (a + b + c) * (1f / 3f)
            assertTrue(face dot (middle - inside) > 0f, "$name: triangle $t faces outwards")
            for (k in 0..2) {
                val n = mesh.normal(mesh.corner(t, k))
                assertTrue(n dot face > 0f, "$name: the normal of corner $k of triangle $t agrees with its turn")
                assertNear(1f, n.length, 0.001f, "$name: normal length")
            }
        }
    }

    @Test
    fun theBuildersMakeClosedShapesThatFaceOutwards() {
        val box = Mesh.box(2f, 1f, 3f, Color.White)
        assertEquals(12, box.triangleCount)
        assertFacesOutwards(box, Point3D(0f, 0.5f, 0f), "box")
        assertFacesOutwards(Mesh.cylinder(1f, 2f, Color.White, segments = 8), Point3D(0f, 1f, 0f), "cylinder")
        assertFacesOutwards(Mesh.cylinder(1f, 2f, Color.White, segments = 8, smooth = false), Point3D(0f, 1f, 0f), "flat cylinder")
        assertFacesOutwards(Mesh.cone(1f, 2f, Color.White, segments = 8), Point3D(0f, 0.5f, 0f), "cone")
        assertFacesOutwards(Mesh.sphere(1f, Color.White, segments = 10), Point3D.Origin, "sphere")
        assertFacesOutwards(Mesh.sphere(1f, Color.White, segments = 10, smooth = false), Point3D.Origin, "flat sphere")
        // A vase: wide, narrow, wide again, closed at the bottom.
        val vase = Mesh.lathe(listOf(Point(0f, 0f), Point(1f, 0f), Point(0.5f, 1f), Point(0.8f, 2f), Point(0f, 2f)), Color.White, 12)
        assertFacesOutwards(vase, Point3D(0f, 1f, 0f), "vase")
    }

    @Test
    fun aCylinderKeepsSharpRimsAndRoundSides() {
        val cylinder = Mesh.cylinder(1f, 2f, Color.White, segments = 8)
        for (v in 0 until cylinder.vertexCount) {
            val p = cylinder.position(v)
            val n = cylinder.normal(v)
            val onCap = abs(n.y) > 0.99f
            val onSide = abs(n.y) < 0.01f
            assertTrue(onCap || onSide, "vertex $v at $p has normal $n: a rim would bend it between side and cap")
            if (onSide) assertNear(1f, Point3D(p.x, 0f, p.z) dot n, 0.001f, "side normal points from the axis")
        }
    }

    @Test
    fun extrudingAnIconGivesItDepthTheRightWayUp() {
        // A triangle pointing up on screen (y downwards), and a square, in one path.
        val path = Path().moveTo(0f, 10f).lineTo(10f, 10f).lineTo(5f, 0f).close()
            .moveTo(20f, 0f).lineTo(30f, 0f).lineTo(30f, 10f).lineTo(20f, 10f).close()
        val mesh = Mesh.extrude(path, 2f, Color.White)
        // Triangle: 1 + 1 caps, 3 sides of 2; square: 2 + 2 caps, 4 sides of 2.
        assertEquals(1 + 1 + 6 + 2 + 2 + 8, mesh.triangleCount)
        val tip = (0 until mesh.vertexCount).map { mesh.position(it) }.filter { it.x == 5f }.maxOf { it.y }
        assertEquals(0f, tip, "the tip is the highest point: y is mirrored")
        val zs = (0 until mesh.vertexCount).map { mesh.position(it).z }.toSet()
        assertEquals(setOf(-1f, 1f), zs)
    }

    @Test
    fun earsCutAConcaveOutline() {
        // An L, anticlockwise with y up.
        val xs = floatArrayOf(0f, 2f, 2f, 1f, 1f, 0f)
        val ys = floatArrayOf(0f, 0f, 1f, 1f, 3f, 3f)
        val ears = Mesh.triangulate(xs, ys)
        assertEquals(12, ears.size)
        var area = 0f
        for (t in 0 until 4) {
            val a = ears[3 * t]; val b = ears[3 * t + 1]; val c = ears[3 * t + 2]
            val twice = (xs[b] - xs[a]) * (ys[c] - ys[a]) - (ys[b] - ys[a]) * (xs[c] - xs[a])
            assertTrue(twice > 0f, "ear $t turns anticlockwise")
            area += twice / 2f
        }
        assertNear(4f, area, what = "the ears cover the L")
    }

    @Test
    fun addingWithAMirrorKeepsFrontsOutside() {
        val mirrored = Mesh().add(Mesh.box(1f, 1f, 1f, Color.White), Transform3D().scale(-1f, 1f, 1f))
        assertFacesOutwards(mirrored, Point3D(0f, 0.5f, 0f), "mirrored box")
    }

    // -----------------------------------------------------------------------------------------
    // Projection, culling, clipping, sorting
    // -----------------------------------------------------------------------------------------

    @Test
    fun aCameraIsMadeFromWhatItShouldShow() {
        val center = Point3D(3f, 1f, -2f)
        // The whole canvas, from the front and from above the right; then its lower right quarter.
        for (into in listOf(Rect(0f, 0f, 100f, 100f), Rect(50f, 50f, 40f, 30f))) {
            for ((yaw, pitch) in listOf(0f to 0f, 40f to 25f, -120f to -10f)) {
                val camera = Camera.framing(center, 2f, 100f, 100f, into, yaw, pitch)
                var middle: Point? = null
                var top: Point? = null
                var side: Point? = null
                val back = (camera.position - camera.target).normalized()
                val right = (Point3D(0f, 1f, 0f) cross back).normalized()
                val up = back cross right
                triangles(camera) {
                    middle = project(center)
                    top = project(center + up * 2f)
                    side = project(center + right * 2f)
                }
                val shown = minOf(into.width, into.height) / 2f
                val name = "into $into from $yaw, $pitch"
                assertEquals(into.x + into.width / 2f, middle!!.x, 0.01f, name)
                assertEquals(into.y + into.height / 2f, middle!!.y, 0.01f, name)
                // The ball's widest ring lies a little behind where the eye sees its rim.
                val ring = shown - (middle!!.y - top!!.y)
                assertTrue(ring > 0f && ring < shown * 0.1f, "$name: its top is ${middle!!.y - top!!.y} px above its middle, of $shown")
                assertEquals(middle!!.y - top!!.y, side!!.x - middle!!.x, 0.01f, name)
                assertEquals(middle!!.y, side!!.y, 0.01f, name)
            }
        }
        // Seen from the front it stands on +z, from the right on +x, from above higher than the ball.
        assertTrue(Camera.framing(center, 2f, 100f, 100f).position.z > center.z + 2f)
        assertTrue(Camera.framing(center, 2f, 100f, 100f, yaw = 90f).position.x > center.x + 2f)
        assertTrue(Camera.framing(center, 2f, 100f, 100f, pitch = 60f).position.y > center.y + 2f)
    }

    @Test
    fun aCameraTellsHowLargeAUnitIs() {
        // Ten in front of a camera with a right angle from top to bottom, a canvas of 100 shows 20 units.
        val camera = Camera(Point3D(0f, 0f, 10f), fieldOfView = 90f)
        assertEquals(5f, camera.pixelsPerUnit(10f, 100f), 0.001f)
        var origin: Point? = null
        var above: Point? = null
        triangles(camera) {
            origin = project(Point3D.Origin)
            above = project(Point3D(0f, 1f, 0f))
        }
        assertEquals(camera.pixelsPerUnit(10f, 100f), origin!!.y - above!!.y, 0.001f)
    }

    @Test
    fun aPointIsProjectedThroughTheCamera() {
        var origin: Point? = null
        var right: Point? = null
        var behind: Point? = Point(0f, 0f)
        triangles {
            origin = project(Point3D.Origin)
            right = project(Point3D(1f, 1f, 0f))
            behind = project(Point3D(0f, 0f, 6f))
        }
        assertEquals(Point(50f, 50f), origin)
        // Five away with 90° from top to bottom: one unit is a fifth of half the canvas; y is up.
        val r = assertNotNull(right)
        assertNear(60f, r.x); assertNear(40f, r.y)
        assertNull(behind)
    }

    @Test
    fun facesTurnedAwayAreLeftOut() {
        // Straight at the front of a box: only its front shows.
        val ops = triangles(Camera(Point3D(0f, 0.5f, 5f), target = Point3D(0f, 0.5f, 0f), fieldOfView = 60f)) {
            mesh(Mesh.box(1f, 1f, 1f, Color.White))
        }
        assertEquals(1, ops.size)
        assertEquals(2, ops[0].count)
    }

    @Test
    fun aMirroredTransformStillShowsTheFronts() {
        val ops = triangles(Camera(Point3D(0f, 0.5f, 5f), target = Point3D(0f, 0.5f, 0f), fieldOfView = 60f)) {
            mesh(Mesh.box(1f, 1f, 1f, Color.White), Transform3D().scale(-1f, 1f, 1f))
        }
        assertEquals(2, ops.single().count)
    }

    @Test
    fun whatCrossesTheNearPlaneIsCutThere() {
        // A floor reaching from far away to behind the camera: what is drawn of it stops at
        // the near plane, which here is below the bottom of the canvas.
        val ops = triangles(Camera(Point3D(0f, 1f, 0f), target = Point3D(0f, 1f, -1f), fieldOfView = 90f, near = 0.5f)) {
            mesh(Mesh.plane(4f, 20f, Color.White), Transform3D().translate(0f, 0f, -5f))
        }
        val op = ops.single()
        assertTrue(op.count in 1..4, "the cut floor is one or two triangles per triangle, not ${op.count}")
        for (i in 0 until op.count * 6) assertTrue(op.xy[i].isFinite(), "coordinate $i is finite")
        // The near edge, half a unit ahead and one below the eye, lies at 1 / 0.5 = 2 half
        // heights below the middle: y = 50 + 2 * 50 = 150.
        val lowest = (0 until op.count * 3).maxOf { op.xy[2 * it + 1] }
        assertNear(150f, lowest, 0.01f)
    }

    @Test
    fun whatIsBehindTheCameraIsNotDrawn() {
        val ops = triangles { mesh(Mesh.box(1f, 1f, 1f, Color.White), Transform3D().translate(0f, 0f, 8f)) }
        assertTrue(ops.isEmpty())
    }

    @Test
    fun farTrianglesAreDrawnFirst() {
        val near = rgb(0xFF0000)
        val far = rgb(0x0000FF)
        val ops = triangles(lighting = Lighting(ambient = Color.White, color = Color.Black)) {
            // The near one first, so that only the sort can put it last.
            mesh(Mesh.box(1f, 1f, 0.1f, near), Transform3D().translate(0f, -0.5f, 1f))
            mesh(Mesh.box(4f, 4f, 0.1f, far), Transform3D().translate(0f, -2f, -2f))
        }
        val op = ops.single()
        val colours = (0 until op.count).map { op.colors[3 * it] }
        assertEquals(far.argb, colours.first())
        assertEquals(near.argb, colours.last())
    }

    @Test
    fun theGroundLiesUnderEverythingAndShadowsOnIt() {
        val ground = rgb(0x00FF00)
        val thing = rgb(0xFF0000)
        val ops = triangles(Camera(Point3D(0f, 3f, 6f), target = Point3D.Origin), Lighting(ambient = Color.White, color = Color.Black)) {
            // A thing far behind, then the ground, which reaches nearer than it.
            mesh(Mesh.box(1f, 1f, 1f, thing), Transform3D().translate(0f, 0f, -3f))
            softShadow(0f, -3f, 1f)
            ground(Mesh.plane(20f, 20f, ground))
        }
        val op = ops.single()
        val colours = (0 until op.count).map { Color(op.colors[3 * it]) }
        val firstShadow = colours.indexOfFirst { it.red == 0 && it.green == 0 && it.alpha < 255 }
        assertEquals(ground, colours.first())
        assertTrue(firstShadow > 0, "the shadow comes after the ground")
        assertTrue(colours.indexOfFirst { it == thing } > firstShadow, "the thing comes after its shadow")
    }

    // -----------------------------------------------------------------------------------------
    // Shadows cast
    // -----------------------------------------------------------------------------------------

    @Test
    fun aMeshCastsItsOutlineOnTheGroundAwayFromTheSun() {
        // The sun at 45° from +x: a unit cube on the ground throws a shadow one unit long to -x.
        val lighting = Lighting(direction = Point3D(1f, 1f, 0f), shadows = CastShadows(Color(0x80000000.toInt())))
        val ops = ops(above, lighting) { mesh(Mesh.box(1f, 1f, 1f, Color.White), castsShadow = true) }
        assertNear(0x80 / 255f, (ops.first { it is DrawOp.PushLayer } as DrawOp.PushLayer).opacity)
        val shadow = castShadows(ops)
        // From x = -1.5 (the top, moved a unit) to 0.5 (the foot), across the cube's depth.
        assertNear(42.5f, shadow.xs().min(), 0.01f, "left")
        assertNear(52.5f, shadow.xs().max(), 0.01f, "right")
        assertNear(47.5f, shadow.ys().min(), 0.01f, "top")
        assertNear(52.5f, shadow.ys().max(), 0.01f, "bottom")
        // Opaque in a layer that is not, so that overlaps are no darker.
        for (i in 0 until shadow.count * 3) assertEquals(Color.Black.argb, shadow.colors[i])
        // Only the faces turned to the sun, the top and the right side: four triangles.
        assertEquals(4, shadow.count)
    }

    @Test
    fun shadowsLieBetweenTheGroundAndTheRestInOneLayer() {
        val ground = rgb(0x00FF00)
        val ops = ops(Camera(Point3D(0f, 4f, 6f), target = Point3D.Origin), Lighting(direction = Point3D(0.5f, 1f, 0.3f))) {
            mesh(Mesh.box(1f, 1f, 1f, Color.White), castsShadow = true)
            mesh(Mesh.box(1f, 2f, 1f, Color.White), Transform3D().translate(0.8f, 0f, 0f), castsShadow = true)
            ground(Mesh.plane(20f, 20f, ground))
        }
        val kinds = ops.filter { it is DrawOp.Triangles || it is DrawOp.PushLayer || it == DrawOp.PopLayer }
            .map { it::class.simpleName }
        assertEquals(listOf("Triangles", "PushLayer", "Triangles", "PopLayer", "Triangles"), kinds)
        val triangles = ops.filterIsInstance<DrawOp.Triangles>()
        assertTrue((0 until triangles[0].count * 3).all { Color(triangles[0].colors[it]).green > 0 }, "the ground first")
        assertTrue((0 until triangles[2].count * 3).none { Color(triangles[2].colors[it]) == ground }, "and only the ground")
    }

    @Test
    fun theShadowsLayerIsClippedToWhereTheyLie() {
        val lighting = Lighting(direction = Point3D(1f, 1f, 0f), shadows = CastShadows())
        val box = Mesh.box(1f, 1f, 1f, Color.White)
        val ops = ops(above, lighting) { mesh(box, castsShadow = true) }
        val at = ops.indexOfFirst { it is DrawOp.PushLayer }
        // The shadow is from 42.5 to 52.5 and from 47.5 to 52.5: whole pixels, and one more.
        assertEquals(Rect(41f, 46f, 13f, 8f), (ops[at - 1] as DrawOp.PushClip).bounds)
        assertEquals(listOf(DrawOp.PopLayer, DrawOp.PopClip), ops.subList(at + 2, at + 4))
        assertEquals(ops.count { it is DrawOp.PushClip }, ops.count { it == DrawOp.PopClip })
        // One that reaches out of the canvas is clipped to what shows of it.
        val beside = ops(above, lighting) { mesh(box, Transform3D().translate(-9f, 0f, 0f), castsShadow = true) }
        val clip = beside[beside.indexOfFirst { it is DrawOp.PushLayer } - 1] as DrawOp.PushClip
        assertEquals(0f, clip.bounds.x)
        assertTrue(clip.bounds.right in 7f..10f, "was ${clip.bounds}")
    }

    @Test
    fun withoutShadowsCastTheSceneStaysOneOperation() {
        val box = Mesh.box(1f, 1f, 1f, Color.White)
        // Not asked for, and asked for with the sun below the horizon.
        for (cast in listOf(false, true)) {
            val ops = ops(above, Lighting(direction = Point3D(0.3f, -1f, 0f))) {
                ground(Mesh.plane(20f, 20f, Color.White))
                mesh(box, castsShadow = cast)
            }
            assertTrue(ops.none { it is DrawOp.PushLayer }, "no layer (castsShadow = $cast)")
            assertEquals(1, ops.filterIsInstance<DrawOp.Triangles>().size)
        }
    }

    @Test
    fun aLowSunMakesLongFaintShadows() {
        // The sun 5.7° high: a shadow ten times the height, cut to eight, and about half as dark.
        val lighting = Lighting(direction = Point3D(1f, 0.1f, 0f), shadows = CastShadows(Color(0x80000000.toInt())))
        val ops = ops(above, lighting) { mesh(Mesh.box(1f, 1f, 1f, Color.White), castsShadow = true) }
        val opacity = (ops.first { it is DrawOp.PushLayer } as DrawOp.PushLayer).opacity
        assertNear(0x80 / 255f * 0.1f / sqrt(1.01f) / 0.2f, opacity, 0.001f, "opacity")
        // The top's far edge lies eight units beyond the cube's left side, at x = -8.5.
        assertNear(50f + 5f * -8.5f, castShadows(ops).xs().min(), 0.01f, "the far end")
    }

    @Test
    fun whatIsBelowTheGroundThrowsNoShadowTowardsTheSun() {
        val lighting = Lighting(direction = Point3D(1f, 1f, 0f))
        val ops = ops(above, lighting) {
            mesh(Mesh.box(1f, 1f, 1f, Color.White), Transform3D().translate(0f, -0.5f, 0f), castsShadow = true)
        }
        val xs = castShadows(ops).xs()
        // The top, half a unit up, moves half a unit to -x; the sunk foot stays at x = 0.5.
        assertNear(45f, xs.min(), 0.01f, "left")
        assertNear(52.5f, xs.max(), 0.01f, "right")
    }

    @Test
    fun aBoxsEdgesAreFoundAcrossItsSharpCorners() {
        // Each face has its own four vertices; welded, the box has 8 corners and 18 edges (its
        // 12 and a diagonal per face), each between two triangles.
        val box = Mesh.box(1f, 1f, 1f, Color.White)
        assertEquals(8, box.weldCount)
        assertEquals(18, box.edgeCount)
        val edges = box.edges()
        assertTrue((0 until box.edgeCount).all { edges[it * 4 + 3] >= 0 }, "closed")
        // A plane's outline is open: four rim edges have one triangle only.
        val plane = Mesh.plane(1f, 1f, Color.White)
        assertEquals(4, (0 until plane.edgeCount).count { plane.edges()[it * 4 + 3] == -1 })
        // Changing the shape finds them again.
        box.add(Mesh.box(1f, 1f, 1f, Color.White), Transform3D().translate(3f, 0f, 0f))
        assertEquals(36, box.edgeCount)
    }

    @Test
    fun aSoftRimFadesOutwardsAndWidensWithHeight() {
        // As before, with a rim of 0.2 a unit of height: the top's shadow grows by 0.2 on its
        // three open sides, and the foot, on the ground, stays sharp.
        val lighting = Lighting(direction = Point3D(1f, 1f, 0f), shadows = CastShadows(softness = 0.2f))
        for (transform in listOf(null, Transform3D().scale(-1f, 1f, 1f))) {
            val shadow = castShadows(ops(above, lighting) { mesh(Mesh.box(1f, 1f, 1f, Color.White), transform, castsShadow = true) })
            val what = if (transform == null) "plain" else "mirrored"
            assertNear(41.5f, shadow.xs().min(), 0.01f, "$what: left")
            assertNear(52.5f, shadow.xs().max(), 0.01f, "$what: right")
            assertNear(46.5f, shadow.ys().min(), 0.01f, "$what: top")
            assertNear(53.5f, shadow.ys().max(), 0.01f, "$what: bottom")
            val alphas = (0 until shadow.count * 3).map { Color(shadow.colors[it]).alpha }.toSet()
            assertEquals(setOf(0, 255), alphas, "$what: solid inside, clear at the rim's outer edge")
        }
    }

    @Test
    fun fogFadesShadowsWithTheGround() {
        val sky = rgb(0x88AAFF)
        val lighting = Lighting(direction = Point3D(1f, 1f, 0f), fog = Fog(sky, 1f, 2f))
        // Everything is ten away, in the fog.
        val shadow = castShadows(ops(above, lighting) { mesh(Mesh.box(1f, 1f, 1f, Color.White), castsShadow = true) })
        for (i in 0 until shadow.count * 3) assertEquals(sky.argb, shadow.colors[i])
    }

    // -----------------------------------------------------------------------------------------
    // Light
    // -----------------------------------------------------------------------------------------

    @Test
    fun facesTowardsTheLightAreBrighter() {
        val camera = Camera(Point3D(3f, 4f, 5f), target = Point3D(0f, 0.5f, 0f))
        // Sun straight from above, no ambient: the top is lit fully, the sides not at all.
        val ops = triangles(camera, Lighting(direction = Point3D(0f, 1f, 0f), ambient = Color.Black)) {
            mesh(Mesh.box(1f, 1f, 1f, Color.White))
        }
        val colours = ops.single().colors.take(ops.single().count * 3).map { Color(it) }.toSet()
        assertEquals(setOf(Color.White, Color.Black), colours)
    }

    @Test
    fun scaledMeshesKeepTheirLightAndStretchedOnesTurnIt() {
        // A triangle facing the camera whose normals lean towards +x, lit by a sun from +x.
        fun leaning(length: Float) = Mesh().apply {
            val n = length / kotlin.math.sqrt(2f)
            val a = vertex(-0.5f, -0.5f, 0f, n, n, 0f, Color.White)
            val b = vertex(0.5f, -0.5f, 0f, n, n, 0f, Color.White)
            val c = vertex(0f, 0.5f, 0f, n, n, 0f, Color.White)
            triangle(a, b, c)
        }
        val sun = Lighting(direction = Point3D(1f, 0f, 0f), ambient = Color.Black)
        fun red(mesh: Mesh, transform: Transform3D?) =
            Color(triangles(lighting = sun) { mesh(mesh, transform) }.single().colors[0]).red.toFloat()
        val leaningBy45 = 255f / kotlin.math.sqrt(2f)
        assertNear(leaningBy45, red(leaning(1f), null), 1f, "as built")
        assertNear(leaningBy45, red(leaning(3f), null), 1f, "a normal given longer counts as one of length 1")
        assertNear(leaningBy45, red(leaning(1f), Transform3D().scale(3f)), 1f, "scaled the same way along every axis")
        // Twice as wide, the surface leans less: its normal (1, 1, 0) becomes (1, 2, 0).
        assertNear(255f / kotlin.math.sqrt(5f), red(leaning(1f), Transform3D().scale(2f, 1f, 1f)), 1f, "stretched along x")
    }

    @Test
    fun aLampLightsWhatIsNearIt() {
        val camera = Camera(Point3D(0f, 0.5f, 5f), target = Point3D(0f, 0.5f, 0f))
        val dark = Lighting(direction = Point3D(0f, -1f, 0f), ambient = Color.Black)
        val lamp = Lighting(
            direction = Point3D(0f, -1f, 0f), ambient = Color.Black,
            points = listOf(PointLight(Point3D(0f, 0.5f, 2f), Color.White, range = 4f)),
        )
        val unlit = triangles(camera, dark) { mesh(Mesh.box(1f, 1f, 1f, Color.White)) }.single()
        val lit = triangles(camera, lamp) { mesh(Mesh.box(1f, 1f, 1f, Color.White)) }.single()
        assertEquals(Color.Black.argb, unlit.colors[0])
        // Each corner of the front is √2.75 from the lamp of range 4, which is 1.5 in front of it.
        val distance = kotlin.math.sqrt(2.75f)
        val strength = 1.5f / distance * (1f - distance / 4f) * (1f - distance / 4f)
        assertNear(255f * strength, Color(lit.colors[0]).red.toFloat(), 1f)
    }

    @Test
    fun fogFadesDistantColoursTowardsItsOwn() {
        val sky = rgb(0x88AAFF)
        val lighting = Lighting(ambient = Color.White, color = Color.Black, fog = Fog(sky, start = 2f, end = 6f))
        val ops = triangles(lighting = lighting) {
            mesh(Mesh.box(1f, 1f, 0.01f, Color.Black), Transform3D().translate(0f, -0.5f, 3f)) // 2 away: none
            mesh(Mesh.box(1f, 1f, 0.01f, Color.Black), Transform3D().translate(0f, -0.5f, -5f)) // 10 away: all
        }
        val op = ops.single()
        val colours = (0 until op.count * 3).map { Color(op.colors[it]) }
        assertTrue(colours.any { it == sky }, "the far box is the fog's colour")
        assertTrue(colours.any { it.red < 40 && it.blue < 40 }, "the near one keeps nearly its own")
    }

    @Test
    fun steadyFramesKeepTheirArrays() {
        val view = SceneView({ mesh(Mesh.sphere(1f, Color.White, segments = 12)) }, { Camera(Point3D(0f, 0f, 5f)) }, { Lighting.Default })
        val window = Window(FakeHost(), view)
        window.draw(100f, 100f)
        val first = window.scene.ops.filterIsInstance<DrawOp.Triangles>().single()
        // DrawOp copies the arrays; the scene's own must be the same objects frame after frame.
        fun arrays(): Pair<Any?, Any?> {
            var xy: Any? = null
            var colors: Any? = null
            window.scene.replay(TrianglesOnly { a, b, _, _ -> xy = a; colors = b })
            return xy to colors
        }
        val before = arrays()
        view.frame++
        window.draw(100f, 100f)
        val again = window.scene.ops.filterIsInstance<DrawOp.Triangles>().single()
        assertEquals(first.count, again.count)
        assertTrue(before.first === arrays().first && before.second === arrays().second, "the same arrays")
    }

    @Test
    fun steadyFramesWithShadowsKeepTheirArrays() {
        val view = SceneView(
            {
                ground(Mesh.plane(20f, 20f, Color.White))
                mesh(Mesh.sphere(1f, Color.White, segments = 12), Transform3D().translate(0f, 1f, 0f), castsShadow = true)
            },
            { Camera(Point3D(0f, 3f, 6f)) },
            { Lighting(shadows = CastShadows(softness = 0.2f)) },
        )
        val window = Window(FakeHost(), view)
        fun arrays(): List<Any> {
            val all = ArrayList<Any>()
            window.scene.replay(TrianglesOnly { a, b, _, _ -> all.add(a); all.add(b) })
            return all
        }
        window.draw(100f, 100f)
        val before = arrays()
        assertEquals(6, before.size, "ground, shadows and the rest")
        view.frame++
        window.draw(100f, 100f)
        val after = arrays()
        assertTrue(before.indices.all { before[it] === after[it] }, "the same arrays")
    }
}

/** A visitor that ignores everything but triangles, which it hands to [onTriangles]. */
private class TrianglesOnly(val onTriangles: (xy: FloatArray, colors: IntArray, count: Int, edition: Int) -> Unit) : SceneVisitor {
    override fun quad(
        x: Float, y: Float, width: Float, height: Float,
        topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float, fill: Fill?,
        borderTop: Float, borderRight: Float, borderBottom: Float, borderLeft: Float, borderColor: Color,
    ) {}
    override fun shadow(
        x: Float, y: Float, width: Float, height: Float,
        topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float, shadow: BoxShadow,
    ) {}
    override fun text(layout: TextLayout, x: Float, y: Float) {}
    override fun glyphs(run: GlyphRun, x: Float, y: Float, color: Color) {}
    override fun picture(
        image: Image, x: Float, y: Float, width: Float, height: Float,
        sourceX: Float, sourceY: Float, sourceWidth: Float, sourceHeight: Float,
        topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
    ) {}
    override fun vector(path: Path, x: Float, y: Float, scaleX: Float, scaleY: Float, fill: Color, stroke: Color, strokeWidth: Float) {}
    override fun pushClip(x: Float, y: Float, width: Float, height: Float, topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float) {}
    override fun popClip() {}
    override fun pushLayer(opacity: Float) {}
    override fun popLayer() {}
    override fun triangles(xy: FloatArray, colors: IntArray, count: Int, x: Float, y: Float) = error("comes with an edition")
    override fun triangles(
        xy: FloatArray, colors: IntArray, count: Int, x: Float, y: Float, depths: FloatArray?, pictures: TrianglePictures?, edition: Int,
    ) = onTriangles(xy, colors, count, edition)
}

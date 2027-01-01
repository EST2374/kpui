package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.viewer.Backdrop
import dev.kpui.examples.apps.viewer.ViewerContent
import dev.kpui.examples.apps.viewer.ViewerFile
import dev.kpui.examples.apps.viewer.ViewerModel
import dev.kpui.examples.apps.viewer.ViewerView
import dev.kpui.examples.apps.viewer.viewerFiles
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers

/** The animation viewer on the samples the desktop's program brings, and on files that are wrong. */
class ViewerTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val samples = File("../desktop/viewer-samples")
    private val scratch = File("build/viewer").apply { mkdirs() }

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private fun file(name: String, bytes: ByteArray) = ViewerFile(name) { bytes }

    private fun sample(name: String) = file(name, File(samples, name).readBytes())

    private fun model(vararg names: String) =
        ViewerModel(names.map(::sample), Dispatchers.Unconfined)

    private fun window(model: ViewerModel, width: Int = 1100, height: Int = 760, dark: Boolean = false): HeadlessWindow =
        HeadlessWindow(width, height, clock = VirtualClock()) { ViewerView(model, kpuiThemes(if (dark) ThemeMode.Dark else ThemeMode.Light, snackbars = true)) }.also {
            host = it
            model.start()
            it.renderFrame()
            it.renderFrame()
        }

    /** Waits for a file that is read from the disk, on another thread, and shows it; until then there is nothing to play. */
    private fun HeadlessWindow.showWhatIsRead() {
        checkNotNull(clock).awaitBackground()
        renderFrame()
    }

    /** Lets [millis] pass with the frames a screen would show in them. */
    private fun HeadlessWindow.play(millis: Long) {
        repeat((millis / 20).toInt()) {
            advance(20)
            renderFrame()
        }
    }

    @Test
    fun everySampleIsShown() {
        val model = model("planet.glb", "jelly.glb", "walker.glb", "camp.glb", "stage.glb", "sunset.json", "heart.json", "dots.gif", "bubbles.webp")
        val window = window(model)
        for (item in model.samples) {
            model.select(item)
            window.renderFrame()
            window.play(700)
            assertNull(model.failure)
            assertTrue(model.duration > 0f, item.name)
            assertTrue(window.shows(model.facts), item.name)
            File(scratch, item.name.substringBefore('.') + ".png").writeBytes(window.renderPng(maxFrames = 1))
        }
    }

    @Test
    fun aDarkPhone() {
        val model = model("planet.glb", "sunset.json")
        val window = window(model, 412, 860, dark = true)
        window.play(900)
        File(scratch, "phone.png").writeBytes(window.renderPng(maxFrames = 1))
        assertTrue(window.shows("Open files"))
        window.clickText("Squares")
        assertEquals(Backdrop.Squares, model.backdrop)
    }

    /** A phone on its side: the player beside the stage, which would have no height above it. */
    @Test
    fun aLowWindowHasThePlayerBesideTheStage() {
        val model = model("planet.glb", "sunset.json")
        for (width in listOf(780, 568)) {
            host?.dispose()
            val window = window(model, width, 300)
            window.play(300)
            File(scratch, "low-$width.png").writeBytes(window.renderPng(maxFrames = 1))
            val stage = window.boundsOf("stage")
            val player = window.boundsOf("player")
            assertTrue(stage.height > 200f && stage.width > 200f, "$stage")
            assertTrue(player.x >= stage.right && player.right <= width && player.bottom <= 300f, "$player")
            assertTrue(window.shows("Open files"))
            window.clickText("sunset.json")
            assertEquals("sunset.json", model.selected?.name)
            model.select(model.samples.first())
        }
    }

    @Test
    fun aWindowWithoutRoomForItIsNoError() {
        val model = model("heart.json", "planet.glb", "dots.gif")
        val window = window(model, 120, 90)
        for (item in model.samples) {
            model.select(item)
            window.play(100)
        }
    }

    @Test
    fun itPlaysStopsAndGoesToAMoment() {
        val model = model("heart.json")
        val window = window(model)
        window.play(500)
        assertEquals(0.5f, model.position, 0.03f)
        window.click("play")
        assertFalse(model.playing)
        window.play(200)
        assertEquals(0.5f, model.position, 0.03f)
        val stopped = window.renderPng(maxFrames = 1)
        model.seek(1.5f)
        assertFalse(stopped.contentEquals(window.renderPng(maxFrames = 1)), "another moment is another picture")
        assertEquals(1.5f, model.position, 0.001f)
        model.speed = 2f
        model.play(true)
        // Two seconds long: 1.5 s and twice 0.4 s are 0.3 s into the next round.
        window.play(420)
        assertEquals(0.3f, model.position, 0.05f)
    }

    /** A tube of a few tall faces in one of [around] × 40 small ones, whose order a sort by their middles gets wrong. */
    private fun tubeInTube(around: Int): ByteArray {
        val places = ArrayList<Float>()
        val corners = ArrayList<Int>()
        fun tube(radius: Float, half: Float, segments: Int, rings: Int) {
            val first = places.size / 3
            for (ring in 0..rings) for (k in 0 until segments) {
                val turn = 2 * Math.PI * k / segments
                places += listOf(radius * Math.sin(turn).toFloat(), half * (2f * ring / rings - 1f), radius * Math.cos(turn).toFloat())
            }
            for (ring in 0 until rings) for (k in 0 until segments) {
                val a = first + ring * segments + k
                val b = first + ring * segments + (k + 1) % segments
                corners += listOf(a, b, b + segments, a, b + segments, a + segments)
            }
        }
        tube(0.95f, 1.6f, 9, 1)
        tube(1.06f, 0.5f, around, 40)
        val bytes = java.nio.ByteBuffer.allocate((places.size + corners.size) * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (place in places) bytes.putFloat(place)
        for (corner in corners) bytes.putInt(corner)
        val data = java.util.Base64.getEncoder().encodeToString(bytes.array())
        return """{"asset":{"version":"2.0"},"buffers":[{"uri":"data:application/octet-stream;base64,$data","byteLength":${bytes.capacity()}}],
            "bufferViews":[{"buffer":0,"byteLength":${places.size * 4}},{"buffer":0,"byteOffset":${places.size * 4},"byteLength":${corners.size * 4}}],
            "accessors":[{"bufferView":0,"componentType":5126,"count":${places.size / 3},"type":"VEC3"},{"bufferView":1,"componentType":5125,"count":${corners.size},"type":"SCALAR"}],
            "meshes":[{"primitives":[{"attributes":{"POSITION":0},"indices":1}]}],"nodes":[{"mesh":0}],"scenes":[{"nodes":[0]}],"scene":0}""".encodeToByteArray()
    }

    @Test
    fun aLargeModelIsPutInOrderOnceItStands() {
        for (large in listOf(false, true)) {
            val model = model("heart.json")
            val window = window(model)
            model.open(listOf(file("tubes.gltf", tubeInTube(if (large) 150 else 40))))
            window.play(300)
            assertNull(model.failure)
            model.turning = false
            model.ground = false
            window.play(300)
            // The model's own triangles in the order they are drawn, and how many more fade out around its outline.
            fun drawn(): Pair<List<Float>, Int> = window.window.scene.ops.filterIsInstance<DrawOp.Triangles>().last().let { op ->
                val own = ArrayList<Float>()
                var faded = 0
                for (t in 0 until op.count) {
                    if ((0..2).any { op.colors[t * 3 + it] ushr 24 == 0 }) faded++ else for (k in t * 6 until t * 6 + 6) own += op.xy[k]
                }
                own to faded
            }
            model.orbit(30f, 0f)
            window.renderFrame()
            val (moving, smoothMoving) = drawn()
            window.play(300)
            val (standing, smoothStanding) = drawn()
            assertEquals(moving.size, standing.size)
            assertEquals(large, moving != standing, if (large) "it moves as it is sorted, and is put right after" else "a small one is right all along")
            assertTrue(smoothStanding > 0, "its outline is smooth once it stands")
            assertEquals(large, smoothMoving == 0, if (large) "it moves with its edges as they are" else "a small one has smooth edges all along")
        }
    }

    @Test
    fun aDragTurnsAModelAndMovesAPicture() {
        val model = model("jelly.glb", "heart.json")
        val window = window(model)
        val yaw = model.yaw
        val stage = window.window.boundsOf("stage")!!
        fun drag() {
            val x = stage.x + stage.width / 2f
            val y = stage.y + stage.height / 2f
            window.window.mouseDown(x, y, MouseButton.Left)
            window.window.mouseMove(x + 50f, y + 20f)
            window.window.mouseUp(x + 50f, y + 20f, MouseButton.Left)
        }
        drag()
        assertNotEquals(yaw, model.yaw)
        assertEquals(0f, model.panX)
        model.step(1)
        window.renderFrame()
        drag()
        assertEquals(50f, model.panX)
        assertEquals(20f, model.panY)
        window.window.scroll(stage.x + stage.width / 2f, stage.y + stage.height / 2f, 0f, -200f)
        assertTrue(model.zoom > 1.3f)
        window.renderFrame()
        window.clickText("Reset")
        assertEquals(1f, model.zoom)
        assertEquals(0f, model.panX)
    }

    @Test
    fun aModelIsSeenThroughItsCamerasInItsLight() {
        val model = model("camp.glb", "jelly.glb")
        val window = window(model)
        model.play(false)
        assertTrue("own light" in model.facts)
        assertEquals(listOf("By the fire", "Flight"), model.cameras.map { it.name })
        // Each triangle by itself: of two that are equally far away either may come first.
        fun picture(): Set<List<Any>> {
            window.renderFrame()
            return window.window.scene.ops.filterIsInstance<DrawOp.Triangles>()
                .flatMap { op -> (0 until op.count).map { op.xy.slice(it * 6 until it * 6 + 6) + op.colors.slice(it * 3 until it * 3 + 3) } }.toSet()
        }
        val around = picture()
        window.clickText("By the fire")
        assertEquals(0, model.seenThrough)
        val byTheFire = picture()
        assertNotEquals(around, byTheFire)
        window.clickText("Its light")
        assertNotEquals(byTheFire, picture())
        window.clickText("Its light")
        assertEquals(byTheFire, picture())
        // A drag takes the model in hand again, a mere click does not.
        val stage = window.window.boundsOf("stage")!!
        val x = stage.x + stage.width / 2f
        val y = stage.y + stage.height / 2f
        window.window.mouseDown(x, y, MouseButton.Left)
        window.window.mouseMove(x, y)
        assertEquals(0, model.seenThrough)
        window.window.mouseMove(x + 40f, y)
        window.window.mouseUp(x + 40f, y, MouseButton.Left)
        assertEquals(ViewerModel.AROUND, model.seenThrough)
        window.clickText("Flight")
        // The next file has neither.
        model.step(1)
        window.renderFrame()
        assertEquals(ViewerModel.AROUND, model.seenThrough)
        assertFalse(window.shows("Around it") || window.shows("Its light"))
    }

    @Test
    fun aModelsAnimationsAreChosen() {
        val model = model("jelly.glb")
        val window = window(model)
        val names = assertIs<ViewerContent.Model>(model.content).model.animations.map { it.name }
        assertEquals(2, names.size)
        // Both bend the same jelly: one at a time.
        assertEquals(0, model.animation)
        window.clickText(names[1])
        assertEquals(1, model.animation)
        window.renderFrame()
        window.clickText("At rest")
        assertEquals(0f, model.duration)
    }

    @Test
    fun whatCannotBeShownIsSaidInWords() {
        val model = model("heart.json")
        val window = window(model)
        fun open(name: String, bytes: ByteArray): String {
            model.open(listOf(file(name, bytes)))
            // It fades in.
            window.play(300)
            assertNull(model.content)
            if (name == "scene.blend") File(scratch, "failure.png").writeBytes(window.renderPng(maxFrames = 1))
            return model.failure!!.also { assertTrue(window.shows(it.take(12)), it) }
        }
        assertTrue("choose File, Export, glTF 2.0" in open("scene.blend", "BLENDER-v500".encodeToByteArray()))
        assertTrue("Blender can import it" in open("chair.fbx", "Kaydara FBX Binary".encodeToByteArray()))
        assertTrue("is empty" in open("nothing.json", ByteArray(0)))
        assertTrue("could not be read" in open("cut.glb", File(samples, "jelly.glb").readBytes().copyOf(5000)))
        assertTrue("could not be read" in open("other.json", "{\"a\": 1}".encodeToByteArray()))
        val gltf = """{"asset":{"version":"2.0"},"buffers":[{"uri":"box.bin","byteLength":36}],"bufferViews":[{"buffer":0,"byteLength":36}],
            "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}],"meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}],
            "nodes":[{"mesh":0}],"scenes":[{"nodes":[0]}]}"""
        assertTrue("needs box.bin from the same folder" in open("box.gltf", gltf.encodeToByteArray()))
        // The next file that is one takes the words away.
        model.open(listOf(sample("dots.gif")))
        window.renderFrame()
        assertNull(model.failure)
        assertIs<ViewerContent.Frames>(model.content)
    }

    /** In how many of the frames of a second, on a screen of some 143 Hz, the stage or the timeline draws anew. */
    private fun framesPainted(model: ViewerModel): Int {
        val window = window(model)
        window.play(1000) // what moves when the window opens
        var painted = 0
        repeat(1000 / 7) {
            val before = model.position
            window.advance(7)
            window.renderFrame()
            // The model's time goes on when one of the two canvases asks for it.
            if (model.position != before) painted++
        }
        window.dispose()
        return painted
    }

    @Test
    fun aLottieIsDrawnAsOftenAsItsFileSaysWithItsTimelineAtAnySpeed() {
        val slow = File(samples, "heart.json").readText().replace("\"fr\":60", "\"fr\":25").encodeToByteArray()
        for (speed in ViewerModel.SPEEDS) {
            val model = ViewerModel(listOf(file("heart.json", slow)), Dispatchers.Unconfined)
            model.speed = speed
            assertTrue(framesPainted(model) in 24..26, "at speed $speed")
        }
        assertTrue(framesPainted(model("heart.json")) in 59..61)
    }

    @Test
    fun aGifIsDrawnOnceForEachOfItsPicturesWithItsTimeline() {
        // 40 ms a picture.
        assertTrue(framesPainted(model("dots.gif")) in 24..26)
    }

    @Test
    fun filesAnotherAppHandsOverAreOpened() {
        fun handed(name: String, read: suspend () -> ByteArray) = PickedFile(name, null, null, read)
        val gltf = """{"asset":{"version":"2.0"},"buffers":[{"uri":"my%20box.bin","byteLength":36}],"bufferViews":[{"buffer":0,"byteLength":36}],
            "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}],"meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}],
            "nodes":[{"mesh":0}],"scenes":[{"nodes":[0]}]}"""
        val model = model("heart.json")
        val window = window(model)
        // A model shared with its buffer is one entry, whichever of the two comes first.
        model.openPicked(listOf(handed("my box.bin") { ByteArray(36) }, handed("box.gltf") { gltf.encodeToByteArray() }))
        window.renderFrame()
        assertNull(model.failure)
        assertIs<ViewerContent.Model>(model.content)
        assertEquals(listOf("box.gltf"), model.opened.map { it.name })
        // A file its app no longer gives, and one that does not fit into memory.
        model.openPicked(listOf(handed("gone.gif") { throw java.io.IOException("no grant") }))
        window.renderFrame()
        assertEquals("gone.gif could not be read. Something unexpected went wrong (no grant).", model.failure)
        model.openPicked(listOf(handed("huge.glb") { throw OutOfMemoryError() }))
        window.renderFrame()
        assertEquals("huge.glb is too large to be shown", model.failure)
        model.openPicked(listOf(handed("dots.gif") { File(samples, "dots.gif").readBytes() }))
        window.renderFrame()
        assertIs<ViewerContent.Frames>(model.content)
    }

    @Test
    fun aPngPlaysIfItIsAnimated() {
        // Two pictures of a single pixel, red and blue, for a tenth of a second each.
        val animated = Base64.decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAACGFjVEwAAAACAAAAAPONk3AAAAAaZmNUTAAAAAAAAAABAAAAAQAA" +
                "AAAAAAAAAAEACgAAWn8w0AAAAAxJREFUeJxj+M/AAAADAQEAyf6S7wAAABpmY1RMAAAAAQAAAAEAAAABAAAAAAAAAAAAAQAKAADB" +
                "DNoEAAAAEGZkQVQAAAACeJxjYGD4DwABAwEAaL/t9AAAAABJRU5ErkJggg==",
        )
        val still = ByteArrayOutputStream().also {
            ImageIO.write(BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB), "png", it)
        }.toByteArray()
        val model = model("heart.json")
        val window = window(model)
        model.open(listOf(file("dots.png", animated)))
        window.renderFrame()
        val frames = assertIs<ViewerContent.Frames>(model.content).animation
        assertEquals(2, frames.frameCount)
        assertEquals(0.2f, model.duration, 0.001f)
        model.open(listOf(file("still.png", still)))
        window.renderFrame()
        assertIs<ViewerContent.Still>(model.content)
    }

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
            }
        }
        return out.toByteArray()
    }

    @Test
    fun whatIsPackedIsUnpackedOnce() {
        // An archive called a model, in an archive: one that held itself was unpacked without end.
        val model = model()
        val window = window(model)
        val inner = zip("jelly.glb" to File(samples, "jelly.glb").readBytes())
        for (name in listOf("jelly.glb", "jelly.json")) {
            model.open(listOf(file("jelly.zip", zip(name to inner))))
            window.play(300)
            assertNull(model.content)
            assertTrue("jelly.zip holds another packed file" in model.failure!!, model.failure)
        }
    }

    @Test
    fun aPackedLottieAndAZippedModelAreUnpacked() {
        val model = model()
        val window = window(model)
        model.open(listOf(file("heart.lottie", zip("manifest.json" to "{}".encodeToByteArray(), "a/heart.json" to File(samples, "heart.json").readBytes()))))
        window.renderFrame()
        assertIs<ViewerContent.Vector>(model.content)
        model.open(listOf(file("jelly.zip", zip("jelly/readme.txt" to ByteArray(3), "jelly/jelly.glb" to File(samples, "jelly.glb").readBytes()))))
        window.renderFrame()
        assertIs<ViewerContent.Model>(model.content)
        assertEquals(listOf("jelly.zip", "heart.lottie"), model.opened.map { it.name })
    }

    @Test
    fun filesDroppedOnItAreOpened() {
        val model = model("heart.json")
        val window = window(model)
        window.dropFiles("stage", File(samples, "dots.gif").absolutePath, File(samples, "jelly.glb").absolutePath)
        window.showWhatIsRead()
        assertEquals(setOf("dots.gif", "jelly.glb"), model.opened.map { it.name }.toSet())
        // The whole window takes them, not the stage alone.
        window.dropFiles("play", File(samples, "sunset.json").absolutePath)
        window.showWhatIsRead()
        assertEquals("sunset.json", model.selected?.name)
        assertIs<ViewerContent.Vector>(model.content)
    }

    @Test
    fun aFolderDroppedOntoAPageOpensWithoutWhatIsNotShown() {
        val model = model("heart.json")
        val window = window(model)
        fun file(name: String, bytes: ByteArray) = PickedFile(name, bytes.size.toLong()) { bytes }
        // A browser hands over what is in the folder, and no paths.
        window.dropFiles("stage", files = listOf(file("license.txt", ByteArray(5)), file("dots.gif", File(samples, "dots.gif").readBytes())))
        window.renderFrame()
        assertEquals(listOf("dots.gif"), model.opened.map { it.name })
        assertIs<ViewerContent.Frames>(model.content)
        // Alone it is opened, for the viewer to say why it does not show it.
        window.dropFiles("stage", files = listOf(file("model.blend", ByteArray(5) { 1 })))
        window.renderFrame()
        assertEquals("model.blend", model.selected?.name)
        assertTrue(model.failure.orEmpty().contains("Blender"))
    }

    @Test
    fun filesHeldOverItAreToldWhatLettingGoDoes() {
        val model = model("heart.json")
        val window = window(model)
        fun hint() = window.find { it.text == "Drop to open" }.isNotEmpty()
        assertFalse(hint())
        // The whole window takes files, so the hint comes wherever they are held over it.
        window.dragFiles("play")
        window.renderPng()
        assertTrue(hint())
        window.window.dragFilesExit()
        window.renderPng()
        assertFalse(hint())
        window.dragFiles("stage")
        window.dropFiles("stage", File(samples, "dots.gif").absolutePath)
        window.renderPng()
        assertFalse(hint())
        assertEquals("dots.gif", model.selected?.name)
    }

    @Test
    fun aFolderStandsForWhatItHolds() {
        val folder = File(scratch, "folder").apply { deleteRecursively(); mkdirs() }
        File(folder, "heart.json").writeBytes(ByteArray(1))
        File(folder, "notes.txt").writeBytes(ByteArray(1))
        val chair = File(folder, "chair").apply { mkdirs() }
        for (name in listOf("chair.gltf", "chair.bin", "wood.png")) File(chair, name).writeBytes(name.encodeToByteArray())
        val files = viewerFiles(listOf(folder))
        assertEquals(listOf("chair.gltf", "heart.json"), files.map { it.name })
        assertEquals("wood.png", files[0].beside("wood.png")?.decodeToString())
        assertNull(files[0].beside("../notes.txt"), "outside the model's folder")
        // The files of a model dropped one by one are that model, not three files.
        assertEquals(listOf("chair.gltf"), viewerFiles(chair.listFiles()!!.toList()).map { it.name })
    }
}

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

    /** Lets [millis] pass with the frames a screen would show in them. */
    private fun HeadlessWindow.play(millis: Long) {
        repeat((millis / 20).toInt()) {
            advance(20)
            renderFrame()
        }
    }

    @Test
    fun everySampleIsShown() {
        val model = model("planet.glb", "jelly.glb", "walker.glb", "sunset.json", "heart.json", "dots.gif", "bubbles.webp")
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
    fun aPackedLottieAndAZippedModelAreUnpacked() {
        fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use { zip ->
                for ((name, bytes) in entries) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(bytes)
                }
            }
            return out.toByteArray()
        }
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
        window.renderFrame()
        assertEquals(setOf("dots.gif", "jelly.glb"), model.opened.map { it.name }.toSet())
        // The whole window takes them, not the stage alone.
        window.dropFiles("play", File(samples, "sunset.json").absolutePath)
        window.renderFrame()
        assertEquals("sunset.json", model.selected?.name)
        assertIs<ViewerContent.Vector>(model.content)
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

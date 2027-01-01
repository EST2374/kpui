package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.NioProjectFs
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageTypeSpecifier
import javax.imageio.metadata.IIOMetadataNode
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pictures of a project in place of its code: opened, looked at closely, and never written. */
class PictureUiTest {
    private val root = Files.createTempDirectory("kpui-editor-pictures").toFile()
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()

    @AfterTest
    fun reset() {
        host?.dispose()
        root.deleteRecursively()
    }

    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    // A round badge on nothing, with as much around it as makes the picture as wide as asked for.
    private fun badge(width: Int, height: Int, color: Color = Color(0x3B82F6)) = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB).apply {
        val g = createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        val side = minOf(width, height)
        g.color = color
        g.fillOval((width - side) / 2, (height - side) / 2, side, side)
        g.color = Color.WHITE
        g.fillRect(width / 2 - side / 10, height / 2 - side / 4, side / 5, side / 2)
        g.dispose()
    }

    private fun put(name: String, picture: BufferedImage, kind: String = name.substringAfterLast('.')): String {
        val file = File(root, name)
        assertTrue(ImageIO.write(picture, kind, file), name)
        return file.invariantSeparatorsPath
    }

    private fun putMoving(name: String, vararg frames: BufferedImage): String {
        val file = File(root, name)
        val writer = ImageIO.getImageWritersByFormatName("gif").next()
        ImageIO.createImageOutputStream(file).use { out ->
            writer.output = out
            writer.prepareWriteSequence(null)
            for (frame in frames) {
                val metadata = writer.getDefaultImageMetadata(ImageTypeSpecifier(frame), null)
                val tree = metadata.getAsTree(metadata.nativeMetadataFormatName) as IIOMetadataNode
                val control = (0 until tree.length).map { tree.item(it) as IIOMetadataNode }.first { it.nodeName == "GraphicControlExtension" }
                control.setAttribute("delayTime", "10")
                metadata.setFromTree(metadata.nativeMetadataFormatName, tree)
                writer.writeToSequence(IIOImage(frame, null, metadata), null)
            }
            writer.endWriteSequence()
        }
        writer.dispose()
        return file.invariantSeparatorsPath
    }

    private fun window(theme: Theme = Theme.light(), scale: Float = 1f, width: Int = 1000, height: Int = 700): Pair<IdeView, HeadlessWindow> {
        val ide = IdeView(NioProjectFs, root.invariantSeparatorsPath)
        val window = HeadlessWindow(width, height, scale = scale, clock = clock) { Themed(theme, ide) }
        host = window
        pass(window)
        return ide to window
    }

    private fun pass(window: HeadlessWindow, millis: Long = 1) {
        clock.advance(millis)
        repeat(5) {
            window.renderFrame()
            clock.advance(1)
            Thread.sleep(3)
        }
        window.renderFrame()
    }

    private fun until(window: HeadlessWindow, what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!done()) {
            assertTrue(System.currentTimeMillis() < end, "waited in vain: $what")
            pass(window)
        }
    }

    private fun open(ide: IdeView, window: HeadlessWindow, path: String): EditorView {
        ide.open(path)
        until(window, path) { ide.activeEditor?.loading == false }
        pass(window)
        return ide.activeEditor!!
    }

    private fun picture(window: HeadlessWindow): Rect = window.boundsOf("pictureItself")

    @Test
    fun aPictureShowsInPlaceOfTheCode() {
        val path = put("logo.png", badge(64, 40))
        val (ide, window) = window()
        val editor = open(ide, window, path)
        assertNotNull(editor.picture)
        assertNull(editor.error)
        assertTrue(window.shows("64 × 40 · ${File(path).length()} B"))
        // As large as it is and in the middle; what a text would say of itself is not there.
        val at = picture(window)
        assertEquals(64f, at.width)
        assertEquals(40f, at.height)
        val area = window.boundsOf("pictureScroll")
        assertTrue(abs(at.center.x - area.center.x) < 1f && abs(at.center.y - area.center.y) < 1f, "$at in $area")
        assertFalse(window.shows("UTF-8"))
        // And the code is back with a file that has some.
        File(root, "Main.kt").writeText("fun main() {}\n")
        assertNull(open(ide, window, File(root, "Main.kt").invariantSeparatorsPath).picture)
        assertTrue(window.shows("UTF-8"))
    }

    @Test
    fun everyKindIsShown() {
        val opaque = BufferedImage(30, 20, BufferedImage.TYPE_INT_RGB)
        val webp = File(root, "d.webp").apply {
            val bitmap = org.jetbrains.skia.Bitmap().apply { allocN32Pixels(30, 20) }
            writeBytes(org.jetbrains.skia.Image.makeFromBitmap(bitmap).encodeToData(org.jetbrains.skia.EncodedImageFormat.WEBP)!!.bytes)
        }.invariantSeparatorsPath
        val files = listOf(put("a.png", badge(30, 20)), put("b.jpg", opaque), put("B.JPEG", opaque, "jpg"), putMoving("c.gif", badge(30, 20)), webp)
        val (ide, window) = window()
        for (path in files) {
            val editor = open(ide, window, path)
            assertNull(editor.error, path)
            assertEquals(30f to 20f, editor.picture?.let { it.width to it.height }, path)
        }
    }

    @Test
    fun oneThatMovesPlays() {
        val path = putMoving("spinner.gif", badge(60, 60, Color.RED), badge(60, 60, Color.GREEN))
        val (ide, window) = window()
        open(ide, window, path)
        assertTrue(window.shows("60 × 60 · ${File(path).length().let { if (it < 1000) "$it B" else "${Math.round(it / 1000.0)} kB" }} · 2 frames"))
        fun shown(): Int {
            val at = picture(window)
            return ImageIO.read(window.renderPng(1).inputStream()).getRGB((at.x + 12f).toInt(), at.center.y.toInt())
        }
        val seen = HashSet<Int>()
        repeat(6) {
            seen += shown()
            window.advance(50)
        }
        assertEquals(setOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt()), seen)
    }

    @Test
    fun aLargeOneIsSeenWholeAndThenCloser() {
        val path = put("wide.png", badge(3000, 1000))
        val (ide, window) = window()
        open(ide, window, path)
        val area = window.boundsOf("pictureScroll")
        val whole = picture(window)
        assertTrue(whole.x > area.x && whole.right < area.right, "$whole in $area")
        assertEquals(3f, whole.width / whole.height, 0.01f)
        window.click("actual")
        pass(window)
        assertTrue(window.shows("100%"))
        assertEquals(3000f, picture(window).width)
        // What was in the middle still is.
        assertTrue(abs(picture(window).center.x - area.center.x) < 1f, "${picture(window)} in $area")
        window.click("larger")
        pass(window)
        assertTrue(window.shows("150%"))
        window.click("smaller")
        window.click("smaller")
        pass(window)
        assertTrue(window.shows("75%"))
        window.click("whole")
        pass(window)
        assertEquals(whole, picture(window))
        // The keys do the same where the picture has the keyboard.
        window.click(area.center.x, area.center.y)
        window.window.keyDown("1")
        pass(window)
        assertEquals(3000f, picture(window).width)
        window.window.keyDown("0")
        pass(window)
        assertEquals(whole, picture(window))
    }

    @Test
    fun theWheelZoomsWhereThePointerIsAndTheMousePulls() {
        val path = put("wide.png", badge(3000, 1000))
        val (ide, window) = window()
        open(ide, window, path)
        window.click("actual")
        pass(window)
        val area = window.boundsOf("pictureScroll")
        val x = area.x + 100f
        val y = area.y + 80f
        fun under(): Point = picture(window).let { Point((x - it.x) / it.width, (y - it.y) / it.height) }
        val before = under()
        // Twice before the next frame, as a touchpad does.
        repeat(2) { window.window.scroll(x, y, 0f, -120f, Modifiers(control = true)) }
        pass(window)
        assertTrue(picture(window).width > 4000f, "${picture(window)}")
        val after = under()
        assertTrue(abs(before.x - after.x) < 0.001f && abs(before.y - after.y) < 0.001f, "$before is still under the pointer: $after")
        // Without Ctrl it scrolls.
        val still = picture(window)
        window.window.scroll(x, y, 0f, 50f)
        pass(window)
        assertEquals(still.y - 50f, picture(window).y, 1f)
        val from = picture(window)
        window.window.mouseDown(x, y)
        for (i in 1..4) window.window.mouseMove(x + 15f * i, y + 5f * i)
        window.window.mouseUp(x + 60f, y + 20f)
        pass(window)
        assertEquals(from.x + 60f, picture(window).x, 1f)
        assertEquals(from.y + 20f, picture(window).y, 1f)
        // A finger scrolls it too.
        val again = picture(window)
        window.drag("pictureScroll", -80f, -40f, holdMillis = 200)
        pass(window)
        assertTrue(picture(window).x < again.x - 50f && picture(window).y < again.y - 20f, "$again to ${picture(window)}")
    }

    @Test
    fun twoFingersZoomIt() {
        val (ide, window) = window(width = 390, height = 780)
        open(ide, window, put("wide.png", badge(3000, 1000)))
        val whole = picture(window)
        val x = whole.center.x
        val y = whole.center.y
        val touch = window.window
        var millis = 1000L
        touch.touchDown(0, x - 20f, y, millis)
        touch.touchDown(1, x + 20f, y, millis)
        for (i in 1..8) {
            window.advance(16)
            millis += 16
            touch.touchMove(0, x - 20f - 10f * i, y, millis)
            touch.touchMove(1, x + 20f + 10f * i, y, millis)
        }
        touch.touchUp(1, x + 100f, y, millis)
        touch.touchUp(0, x - 100f, y, millis)
        pass(window)
        val near = picture(window)
        assertTrue(near.width > 3f * whole.width, "$whole to $near")
        assertEquals(x, near.center.x, 2f)
        assertEquals(y, near.center.y, 2f)
    }

    @Test
    fun aPictureIsNeverWritten() {
        val path = put("logo.png", badge(64, 40))
        val bytes = File(path).readBytes()
        val (ide, window) = window()
        val editor = open(ide, window, path)
        editor.save()
        editor.saveUnasked()
        ide.saveAll()
        editor.code.document.type("text")
        editor.saveUnasked()
        editor.openFind()
        pass(window, AUTO_SAVE_DELAY + 50)
        pass(window)
        assertFalse(editor.findOpen)
        assertTrue(bytes.contentEquals(File(path).readBytes()))
    }

    @Test
    fun whatAnotherProgramDrawsShows() {
        val path = put("logo.png", badge(64, 40))
        val (ide, window) = window()
        val editor = open(ide, window, path)
        val first = editor.picture
        editor.followDisk()
        repeat(5) { pass(window) }
        assertTrue(first === editor.picture, "nothing changed")
        put("logo.png", badge(100, 80))
        editor.followDisk()
        until(window, "the new picture") { editor.picture?.width == 100f }
        // Half written, or gone: what was there stays.
        File(path).writeBytes(File(path).readBytes().copyOf(60))
        editor.followDisk()
        repeat(5) { pass(window, 100) }
        File(path).delete()
        editor.followDisk()
        repeat(5) { pass(window, 100) }
        assertEquals(100f, editor.picture?.width)
        assertNull(editor.error)
    }

    @Test
    fun whatCannotBeShownSaysWhy() {
        val (ide, window) = window()
        fun said(name: String, bytes: ByteArray): String? {
            File(root, name).writeBytes(bytes)
            return open(ide, window, File(root, name).invariantSeparatorsPath).error
        }
        assertEquals("This is no picture that the editor can show", said("none.png", ByteArray(100)))
        val whole = File(put("logo.png", badge(64, 40))).readBytes()
        val damaged = said("damaged.png", whole.copyOf(40))
        assertTrue(damaged.orEmpty().startsWith("The picture cannot be shown: "), damaged)
        // Its header says a hundred thousand pixels a side.
        val huge = whole.copyOf().also { for (at in listOf(16, 20)) byteArrayOf(0, 1, 0x86.toByte(), 0xA0.toByte()).copyInto(it, at) }
        assertTrue("100000 × 100000 pixels" in said("huge.png", huge).orEmpty())
        // What stands for a file that Git LFS has not fetched is text.
        val pointer = "version https://git-lfs.github.com/spec/v1\n"
        assertNull(said("pointer.png", pointer.toByteArray()))
        assertNull(ide.activeEditor!!.picture)
        assertEquals(pointer, ide.activeEditor!!.code.document.rope.toString())
    }

    @Test
    fun theKeyboardGoesAlong() {
        File(root, "Main.kt").writeText("fun main() {}\n")
        val path = put("logo.png", badge(64, 40))
        val (ide, window) = window()
        val code = open(ide, window, File(root, "Main.kt").invariantSeparatorsPath)
        code.focus()
        pass(window)
        assertTrue(code.isFocused)
        val editor = open(ide, window, path)
        assertTrue(editor.isFocused, "the picture has it")
        ide.open(File(root, "Main.kt").invariantSeparatorsPath)
        pass(window)
        assertTrue(code.isFocused, "and gives it back")
    }

    @Test
    fun theKeyboardGoesToWhatWasReadBeforeTheFirstFrame() {
        File(root, "Main.kt").writeText("fun main() {}\n")
        val (ide, window) = window()
        ide.open(File(root, "Main.kt").invariantSeparatorsPath)
        // Nothing draws while a file is read, as when it takes less than a frame.
        clock.awaitBackground()
        ide.activeEditor!!.focus()
        pass(window)
        assertTrue(ide.activeEditor!!.isFocused)
        ide.open(put("logo.png", badge(64, 40)))
        clock.awaitBackground()
        assertNotNull(ide.activeEditor!!.picture)
        pass(window)
        assertTrue(ide.activeEditor!!.isFocused, "the picture has it")
    }

    @Test
    fun aFileThatComesLateLeavesTheKeyboardWhereItWent() {
        File(root, "Main.kt").writeText("fun main() {}\n")
        val (ide, window) = window()
        open(ide, window, File(root, "Main.kt").invariantSeparatorsPath).focus()
        pass(window)
        ide.open(put("logo.png", badge(64, 40)))
        // Drawn while it is read, and the user goes on to the tree before it is there.
        window.window.draw(1000f, 700f, 1f, window.timeNanos)
        val editor = ide.activeEditor!!
        assertTrue(editor.loading && editor.isFocused)
        window.window.blur()
        until(window, "the picture") { !editor.loading }
        pass(window)
        assertFalse(editor.isFocused)
    }

    @Test
    fun writesItsPictures() {
        val out = File("build/editor").apply { mkdirs() }
        val logo = put("logo.png", badge(480, 320))
        put("wide.png", badge(3000, 1000))
        File(root, "Main.kt").writeText("fun main() {}\n")
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) {
            val (ide, window) = window(theme, scale = 2f)
            open(ide, window, logo)
            window.screenshot(File(out, "picture-$name.png"))
            open(ide, window, File(root, "wide.png").invariantSeparatorsPath)
            window.click("actual")
            pass(window)
            window.screenshot(File(out, "picture-close-$name.png"))
            window.dispose()
            val (small, phone) = window(theme, scale = 2f, width = 390, height = 780)
            open(small, phone, logo)
            phone.screenshot(File(out, "picture-phone-$name.png"))
            phone.dispose()
        }
        host = null
    }
}

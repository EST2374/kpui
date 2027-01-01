package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.GitChange
import dev.kpui.editor.model.NioProjectFs
import dev.kpui.editor.model.fileSize
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What changed in a picture, from a real repository: both of them show, not that they are no text. */
class GitPicturesTest {
    private val root = Files.createTempDirectory("kpui-editor-git-pictures").toRealPath().toFile()
    private val clock = VirtualClock()
    private var host: HeadlessWindow? = null

    @AfterTest
    fun reset() {
        host?.dispose()
        root.deleteRecursively()
    }

    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    private fun run(command: String) {
        val builder = ProcessBuilder("sh", "-c", command).directory(root).redirectErrorStream(true)
        builder.environment() += mapOf("GIT_CONFIG_GLOBAL" to "/dev/null", "GIT_CONFIG_SYSTEM" to "/dev/null")
        val process = builder.start()
        val said = process.inputStream.bufferedReader().readText()
        assertEquals(0, process.waitFor(), "$command: $said")
    }

    private fun badge(name: String, side: Int, color: Color, round: Boolean = true) {
        val picture = BufferedImage(side, side, BufferedImage.TYPE_INT_ARGB)
        val g = picture.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = java.awt.Color(color.red, color.green, color.blue)
        if (round) g.fillOval(0, 0, side, side) else g.fillRoundRect(0, 0, side, side, side / 3, side / 3)
        g.color = java.awt.Color.WHITE
        g.fillRect(side * 2 / 5, side / 4, side / 5, side / 2)
        g.dispose()
        val file = File(root, name)
        file.parentFile.mkdirs()
        ImageIO.write(picture, "png", file)
    }

    // One that changed, one that is gone, one that is new, one that Git LFS keeps, and one that only has another name.
    private fun repository() {
        badge("art/logo.png", 160, Color(0x3B82F6))
        badge("art/old.png", 40, Color(0x3B82F6))
        badge("art/kept.png", 30, Color(0x111111))
        File(root, "art/large.png").writeText("version https://git-lfs.github.com/spec/v1\noid sha256:4d7a\nsize 12345\n")
        run("git init -q -b main && git config user.name T && git config user.email t@example.org && git config commit.gpgsign false && git add . && git commit -q -m first")
        badge("art/logo.png", 200, Color(0xF97316), round = false)
        badge("art/new.png", 24, Color(0x16A34A))
        badge("art/large.png", 300, Color(0x16A34A))
        run("rm art/old.png && git mv art/kept.png art/named.png")
    }

    private fun open(theme: Theme = Theme.light(), scale: Float = 1f, width: Int = 1200, height: Int = 760): Pair<IdeView, HeadlessWindow> {
        val ide = IdeView(NioProjectFs, root.invariantSeparatorsPath)
        val window = HeadlessWindow(width, height, scale = scale, clock = clock) { Themed(theme, ide) }
        host = window
        until(window, "Git") { ide.gitStatus != null }
        ide.openCommit()
        until(window, "the files") { ide.commits?.status != null }
        return ide to window
    }

    private fun until(window: HeadlessWindow, what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!done()) {
            assertTrue(System.currentTimeMillis() < end, "waited in vain: $what")
            clock.advance(50)
            repeat(5) {
                window.renderFrame()
                clock.advance(1)
                Thread.sleep(3)
            }
        }
        repeat(3) { window.renderFrame() }
    }

    private fun HeadlessWindow.pictures(): List<Rect> = find { it.key == "pictureItself" }.map { it.bounds }.sortedBy { it.x + it.y }

    @Test
    fun aChangedPictureShowsBesideWhatItWas() {
        repository()
        val (ide, window) = open()
        val tool = ide.commits!!
        window.clickText("logo.png")
        until(window, "both") { window.pictures().size == 2 }
        val (before, after) = window.pictures()
        assertEquals(160f to 200f, before.width to after.width)
        assertTrue(before.right < after.x)
        assertTrue(window.shows("Before") && window.shows("After") && !window.shows("Not a text"))
        assertNull(tool.comparison.diff)
        assertTrue(tool.isTicked("${root.invariantSeparatorsPath}/art/logo.png"), "it goes in as a whole")

        // One is looked at closer; that and the list's keys stay when the file is written once more.
        val larger = window.find { it.key == "larger" }.maxBy { it.bounds.x }.bounds
        window.click(larger.x + 5f, larger.y + 5f)
        window.renderFrame()
        assertEquals(listOf(160f, 300f), window.pictures().map { it.width })
        window.click(after.x + 50f, after.y + 50f)
        badge("art/logo.png", 200, Color(0x16A34A))
        val said = "200 × 200 · ${fileSize(File(root, "art/logo.png").length())}"
        assertFalse(window.shows(said))
        ide.followGit()
        until(window, "the other picture") { window.shows(said) }
        assertEquals(listOf(160f, 300f), window.pictures().map { it.width })
        window.window.keyDown(Keys.Escape)
        window.renderFrame()
        assertFalse(tool.isComparing, "the list still has the keys")
    }

    @Test
    fun oneSideShowsAloneAndSaysWhatIsMissing() {
        repository()
        val (ide, window) = open()
        val tool = ide.commits!!
        window.clickText("old.png")
        until(window, "the one that is gone") { window.shows("Deleted") }
        assertEquals(40f, window.pictures().single().width)
        window.clickText("new.png")
        // Exactly that: the list of files says "New files" all along.
        until(window, "the new one") { window.find { it.text == "New" }.isNotEmpty() }
        assertEquals(24f, window.pictures().single().width)
        window.clickText("large.png")
        until(window, "one of Git LFS") { window.shows("A text is here in its place, as Git LFS leaves one") }
        assertEquals(300f, window.pictures().single().width)
        assertTrue(window.shows("Before"))
        window.clickText("named.png")
        until(window, "the renamed one") { window.shows("The picture is the same") }
        assertTrue(window.pictures().isEmpty())

        // One that ends too early says so, and the other one still shows.
        val logo = File(root, "art/logo.png")
        logo.writeBytes(logo.readBytes().copyOf(40))
        window.clickText("logo.png")
        until(window, "the damaged one") { window.pictures().size == 1 && window.shows("After") }
        assertEquals(160f, window.pictures().single().width)
        // Two texts are compared as texts, whatever they are called.
        File(root, "art/large.png").writeText("version https://git-lfs.github.com/spec/v1\noid sha256:4d7b\nsize 12345\n")
        window.clickText("large.png")
        until(window, "the texts") { tool.comparison.diff != null }
        assertTrue(window.shows("+1") && window.shows("oid sha256:4d7b"))
        assertTrue(window.pictures().isEmpty())
    }

    @Test
    fun soTheyDoInTheLogAndInAStash() {
        repository()
        run("git add -A && git commit -q -m second")
        badge("art/logo.png", 90, Color(0x16A34A))
        val (ide, window) = open()
        val tool = ide.commits!!
        tool.show(null)
        run("git stash push -q -m half")
        ide.followGit()
        until(window, "the stash") { tool.stashes.size == 1 }
        tool.open(tool.stashes.single())
        until(window, "its files") { tool.stashedFiles.isNotEmpty() }
        tool.showStashed(tool.stashedFiles.single())
        until(window, "both of the stash") { window.pictures().map { it.width } == listOf(200f, 90f) }
        ide.closeCommit()

        ide.openLog()
        val log = assertNotNull(ide.log)
        until(window, "the commits") { log.commits.size == 2 }
        log.select(log.commits.first())
        until(window, "the commit's files") { log.files.isNotEmpty() }
        log.show(log.files.single { it.path.endsWith("logo.png") })
        until(window, "both of the commit") { window.pictures().map { it.width } == listOf(160f, 200f) }
        log.show(log.files.single { it.change == GitChange.Deleted })
        until(window, "the one that it deleted") { window.shows("Deleted") }
    }

    @Test
    fun writesItsPictures() {
        val out = File("build/editor").apply { mkdirs() }
        repository()
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) {
            val (_, window) = open(theme, scale = 2f)
            window.clickText("logo.png")
            until(window, "both") { window.pictures().size == 2 }
            window.screenshot(File(out, "git-pictures-$name.png"))
            window.dispose()
            val (small, phone) = open(theme, scale = 2f, width = 390, height = 780)
            small.commits!!.show("${root.invariantSeparatorsPath}/art/logo.png")
            until(phone, "both on a phone") { phone.pictures().size == 2 }
            phone.pictures().let { (before, after) -> assertTrue(before.bottom < after.y) }
            phone.screenshot(File(out, "git-pictures-phone-$name.png"))
            phone.dispose()
        }
        host = null
    }
}

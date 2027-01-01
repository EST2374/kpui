package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.NioProjectFs
import dev.kpui.editor.model.PageSide
import java.awt.Color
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

/** Markdown and AsciiDoc as pages and SVG as pictures beside their text. */
class PageUiTest {
    private val root = Files.createTempDirectory("kpui-editor-pages").toFile()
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

    private fun window(theme: Theme = Theme.light(), scale: Float = 1f, width: Int = 1300, height: Int = 800): Pair<IdeView, HeadlessWindow> {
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
            pass(window, 50)
        }
    }

    private fun put(name: String, text: String): String = File(root, name).apply { parentFile.mkdirs(); writeText(text) }.invariantSeparatorsPath

    private fun open(ide: IdeView, window: HeadlessWindow, path: String): EditorView {
        ide.open(path)
        until(window, path) { ide.activeEditor?.path == path && ide.activeEditor?.loading == false && ide.activeEditor?.page.let { it == null || it.page != null } }
        pass(window)
        return ide.activeEditor!!
    }

    private fun HeadlessWindow.pixels(): BufferedImage = ImageIO.read(renderPng().inputStream())

    private fun EditorView.text() = code.document.rope.toString()

    @Test
    fun theButtonsChooseWhatShows() {
        val path = put("README.md", "# Hello\n\nSome **bold** words\n")
        val (ide, window) = window()
        val editor = open(ide, window, path)
        assertEquals(PageSide.Both, editor.side)
        assertTrue(window.shows("Some bold words"))
        assertTrue(window.boundsOf("page").x > window.boundsOf("code").x + 200f)
        window.click("side:Page")
        pass(window)
        assertTrue(window.find { it.key == "code" }.isEmpty())
        assertTrue(window.shows("Some bold words"))
        assertTrue(editor.isFocused)
        // It is kept, and counts for the next file.
        assertEquals(PageSide.Page, ide.settings.pageSide)
        assertEquals(PageSide.Page, open(ide, window, put("b.adoc", "== Other\n")).side)
        window.click("side:Text")
        pass(window)
        assertTrue(window.find { it.key == "page" }.isEmpty())
        // A file of code has none of it.
        assertNull(open(ide, window, put("a.kt", "val a = 1\n")).page)
        assertTrue(window.find { it.key == "pageBar" }.isEmpty())
    }

    @Test
    fun thePageFollowsTheText() {
        val path = put("a.md", (1..60).joinToString("\n\n") { "## Part $it\n\nWords of part $it" })
        val (ide, window) = window()
        val editor = open(ide, window, path)
        editor.focus()
        editor.code.document.setCaret(0)
        window.window.textInput("New words\n\n")
        until(window, "the page to follow") { window.shows("New words") }
        // Scrolled to its middle, the page is there too; at its end, at the end.
        editor.code.scroll.scrollToY(editor.code.lineHeight * editor.code.rope.lineOf(editor.text().indexOf("## Part 30\n")))
        until(window, "part 30") { window.shows("Words of part 30") }
        editor.code.scroll.scrollToBottom()
        until(window, "part 60") { window.shows("Words of part 60") }
    }

    @Test
    fun aTaskIsTickedInTheText() {
        val path = put("todo.md", "- [ ] one\n- [x] two\n")
        val (ide, window) = window()
        val editor = open(ide, window, path)
        window.click("tick:0")
        until(window, "the tick") { editor.text() == "- [x] one\n- [x] two\n" }
        window.click("tick:1")
        until(window, "the other") { editor.text() == "- [x] one\n- [ ] two\n" }
        editor.code.document.undo()
        assertEquals("- [x] one\n- [x] two\n", editor.text())
    }

    @Test
    fun linksLeadToFilesHeadingsAndTheWeb() {
        val target = put("docs/my guide.md", "# Guide\n\n" + "Words\n\n".repeat(80) + "## The end\n\nLast\n")
        put("src/A.kt", "class A\n")
        val path = put("README.md", "[guide](docs/my%20guide.md#the-end)\n\n[code](src/A.kt)\n\n[gone](src/B.kt)\n\n[out](../../etc/passwd)\n\n[web](https://a.b)\n\n[run](file:///bin/sh)\n")
        val asked = ArrayList<String>()
        val (ide, window) = window()
        ide.onOpenUrl = { asked += it }
        open(ide, window, path)
        window.click("link0:https://a.b")
        assertEquals(listOf("https://a.b"), asked)
        // Nothing but addresses of the web is handed on.
        assertTrue(window.find { it.key == "link0:file:///bin/sh" }.isEmpty())
        window.click("link0:../../etc/passwd")
        window.click("link0:src/B.kt")
        pass(window)
        assertEquals(path, ide.activeEditor?.path)
        window.click("link0:docs/my%20guide.md#the-end")
        until(window, "the guide's end") { ide.activeEditor?.path == target && window.shows("Last") }
        open(ide, window, path)
        window.click("link0:src/A.kt")
        until(window, "the code") { ide.activeEditor?.fileName == "A.kt" }
    }

    @Test
    fun picturesComeFromTheProject() {
        ImageIO.write(BufferedImage(40, 20, BufferedImage.TYPE_INT_RGB).also { it.createGraphics().apply { color = Color.ORANGE; fillRect(0, 0, 40, 20) } }, "png", File(root, "img").also { it.mkdirs() }.resolve("a.png"))
        val (ide, window) = window()
        ide.changeSettings(ide.settings.copy(pageSide = PageSide.Page))
        open(ide, window, put("docs/a.md", "![Here](../img/a.png)\n\n![Gone](b.png)\n\n![Web](https://a.b/c.png)\n"))
        until(window, "the picture") { window.window.semantics().toString().contains("Here") && !window.shows("Here") }
        assertTrue(window.shows("Gone"))
        assertTrue(window.shows("Web"))
    }

    @Test
    fun searchingShowsTheText() {
        val (ide, window) = window()
        ide.changeSettings(ide.settings.copy(pageSide = PageSide.Page))
        val editor = open(ide, window, put("a.md", "# One\n"))
        assertEquals(PageSide.Page, editor.side)
        editor.openFind()
        pass(window)
        assertEquals(PageSide.Text, editor.side)
        // Only here, and until one of the buttons is pressed.
        assertEquals(PageSide.Page, ide.settings.pageSide)
        window.click("side:Page")
        pass(window)
        assertEquals(PageSide.Page, editor.side)
    }

    @Test
    fun aNarrowViewShowsOne() {
        val (ide, window) = window(width = 390, height = 800)
        val editor = open(ide, window, put("a.md", "# One\n\nWords\n"))
        assertEquals(PageSide.Text, editor.side)
        assertTrue(window.find { it.key == "side:Both" }.isEmpty())
        window.click("side:Page")
        pass(window)
        assertTrue(window.shows("Words"))
        assertEquals(PageSide.Page, editor.side)
    }

    @Test
    fun aNewNameDecidesWhatTheFileIs() {
        val (ide, window) = window()
        val editor = open(ide, window, put("a.txt", "# One\n"))
        assertNull(editor.page)
        editor.moved(File(root, "a.md").invariantSeparatorsPath)
        until(window, "the page") { editor.page?.page != null }
        assertNotNull(editor.page)
    }

    private fun openDrawing(ide: IdeView, window: HeadlessWindow, path: String): EditorView {
        ide.open(path)
        until(window, path) { ide.activeEditor?.path == path && ide.activeEditor?.loading == false && window.shows("shown without") }
        return ide.activeEditor!!
    }

    @Test
    fun anSvgFileShowsAsAPictureBesideItsText() {
        val path = put("icon.svg", "<svg viewBox=\"0 0 24 12\"><rect width=\"24\" height=\"12\" fill=\"red\" filter=\"url(#a)\"/></svg>\n")
        val (ide, window) = window()
        val editor = openDrawing(ide, window, path)
        assertNull(editor.page)
        assertTrue(window.shows("24 × 12"))
        assertTrue(window.shows("filters"))
        val picture = window.boundsOf("pictureArea")
        assertTrue(picture.x > window.boundsOf("code").x + 200f)
        // As large as there is room for, since it is sharp in any size.
        fun at(x: Float, y: Float) = window.pixels().let { Color(it.getRGB(x.toInt(), y.toInt())) }
        val middle = Point(picture.x + picture.width / 2f, picture.y + picture.height / 2f)
        assertEquals(Color.RED, at(middle.x, middle.y))
        assertEquals(Color.RED, at(middle.x - 200f, middle.y - 90f))
        // It follows what is typed, and stays while that makes no sense.
        editor.code.document.replaceRanges(listOf(editor.text().indexOf("red").let { it..it + 2 }), listOf("blue"))
        editor.code.refresh()
        until(window, "the other colour") { at(middle.x, middle.y) == Color.BLUE }
        editor.code.document.replaceRanges(listOf(0..3), listOf("<sv"))
        editor.code.refresh()
        pass(window, 500)
        pass(window, 500)
        assertEquals(Color.BLUE, at(middle.x, middle.y))
        window.click("side:Page")
        pass(window)
        assertTrue(window.find { it.key == "code" }.isEmpty())
        assertTrue(editor.isFocused)
        // Another file has none.
        assertNull(open(ide, window, put("a.kt", "val a = 1\n")).drawing)
    }

    @Test
    fun anAndroidDrawableShowsAsAPictureToo() {
        File(root, "res/values").mkdirs()
        File(root, "res/drawable-night").mkdirs()
        put("res/values/colors.xml", "<resources>\n    <color name=\"tea\">#0000FF</color>\n</resources>\n")
        fun vector(color: String) = "<!-- Ours -->\n<vector xmlns:android=\"http://schemas.android.com/apk/res/android\"\n    android:width=\"24dp\" android:height=\"12dp\"\n" +
            "    android:viewportWidth=\"2\" android:viewportHeight=\"1\">\n    <path android:pathData=\"M0,0h2v1h-2z\" android:fillColor=\"$color\" />\n</vector>\n"
        val (ide, window) = window()
        val editor = open(ide, window, put("res/drawable-night/ic_tea.xml", vector("@color/tea")))
        until(window, "the picture") { window.shows("24 × 12") }
        fun middle() = window.boundsOf("pictureArea").let { Color(window.pixels().getRGB((it.x + it.width / 2f).toInt(), (it.y + it.height / 2f).toInt())) }
        assertEquals(Color.BLUE, middle())
        editor.code.document.replaceRanges(listOf(editor.text().indexOf("@color/tea").let { it..it + 9 }), listOf("#F00"))
        editor.code.refresh()
        until(window, "the other colour") { middle() == Color.RED }
        // Other files of Android's stay the text they are.
        assertNull(open(ide, window, "${root.invariantSeparatorsPath}/res/values/colors.xml").drawing)
    }

    @Test
    fun aFileWithoutAPictureSaysSo() {
        val (ide, window) = window()
        val editor = open(ide, window, put("new.svg", ""))
        until(window, "the words") { window.shows("There is no picture in this file yet") }
        editor.focus()
        window.window.textInput("<svg width='7' height='9'/>")
        until(window, "the picture") { window.shows("7 × 9") }
        assertNotNull(editor.drawing)
    }

    @Test
    fun aPageShowsSvgPicturesAndFollowsThem() {
        val picture = put("a.svg", "<svg width='40' height='30'><rect width='40' height='30' fill='red'/></svg>")
        val (ide, window) = window()
        ide.changeSettings(ide.settings.copy(pageSide = PageSide.Page))
        open(ide, window, put("a.md", "![Here](a.svg)\n"))
        fun shows(color: Color) = window.pixels().let { shot -> (0 until shot.width * shot.height step 7).any { shot.getRGB(it % shot.width, it / shot.width) == color.rgb } }
        until(window, "the picture") { shows(Color.RED) }
        File(picture).writeText("<svg width='40' height='30'><rect width='40' height='30' fill='blue'/></svg>")
        until(window, "the new one") { shows(Color.BLUE) }
    }

    /** Pictures to look at in `build/editor`; run by hand and with the others. */
    @Test
    fun draws() {
        val repo = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "docs").isDirectory }
        val out = File("build/editor").apply { mkdirs() }
        ImageIO.write(ImageIO.read(File(repo, "docs/images").walk().first { it.extension == "png" }), "png", File(root, "shot.png"))
        put("sample.md", SAMPLE)
        put("sample.adoc", SAMPLE_ADOC)
        put("README.md", File(repo, "README.md").readText())
        File(repo, "docs/images").copyRecursively(File(root, "docs/images"))
        File(repo, "docs/images/diagrams/frame-layers.svg").copyTo(File(root, "layers.svg"))
        File(repo, "examples/editor/desktop/src/main/desktop/kpui-editor.svg").copyTo(File(root, "icon.svg"))
        File(repo, "examples/android/src/main/res/drawable/ic_weather_foreground.xml").copyTo(File(root, "ic_weather.xml"))
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) {
            for (file in listOf("sample.md", "sample.adoc", "README.md", "layers.svg", "icon.svg", "ic_weather.xml")) {
                val (ide, window) = window(theme, scale = 2f, width = 1500, height = 1000)
                ide.onOpenUrl = {}
                open(ide, window, File(root, file).invariantSeparatorsPath)
                pass(window, 300)
                pass(window, 300)
                window.screenshot(File(out, "page-$file-$name.png"))
                window.dispose()
                host = null
            }
        }
        val (ide, window) = window(Theme.light(), scale = 2f, width = 390, height = 800)
        ide.changeSettings(ide.settings.copy(pageSide = PageSide.Page))
        open(ide, window, File(root, "sample.md").invariantSeparatorsPath)
        pass(window, 300)
        window.screenshot(File(out, "page-phone.png"))
    }

    private companion object {
        val SAMPLE = """
            |# A page of everything
            |
            |Running text with **bold**, *italic*, `code`, ~~struck out~~ and [a link](https://kpui.dev), long enough that it takes more than one line in the column beside the code.
            |
            |## A list
            |
            |- first
            |  - inside, with `code`
            |  - and again
            |- second
            |- [x] done
            |- [ ] not yet
            |
            |1. one
            |2. two
            |
            |> Somebody said this once, and others wrote it down.
            |
            |> [!TIP]
            |> Press **Ctrl+S**.
            |
            |```kotlin
            |fun main() {
            |    val names = listOf("a", "b") // two
            |    println(names.size)
            |}
            |```
            |
            || Key | What it does | Since |
            ||:----|:------------:|------:|
            || `F5` | Runs the project's program again | 1.0 |
            || `Ctrl+B` | Goes to the declaration | 2.3 |
            |
            |![A screenshot](shot.png)
        """.trimMargin()

        val SAMPLE_ADOC = """
            |= The kpui handbook
            |The authors
            |:url: https://kpui.dev
            |
            |== Beginning
            |
            |Text with *bold*, _italic_, `mono`, #marked# words and {url}[a link]. H~2~O and x^2^.
            |
            |NOTE: Notes stand out a little.
            |
            |.Main.kt
            |[source,kotlin]
            |----
            |fun main() = println("hi") // <1>
            |----
            |<1> Says hi.
            |
            |Then a list:
            |
            |* one
            |** two
            |* three
            |
            |CPU:: Does the work
            |RAM:: Forgets it
            |
            |[WARNING]
            |====
            |Hot, and it says:
            |
            |. do this
            |. then that
            |====
            |
            |[quote,Ada]
            |____
            |Wise words.
            |____
            |
            |****
            |Beside the text.
            |****
            |
            |[%header,cols="1,3"]
            ||===
            ||Key |Meaning
            ||Enter |Goes on
            ||Escape |Goes back
            ||===
        """.trimMargin()
    }
}

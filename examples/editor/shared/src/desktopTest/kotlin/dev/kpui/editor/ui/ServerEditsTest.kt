package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.NioProjectFs
import dev.kpui.editor.model.lsp.FakeLanguageServer
import dev.kpui.editor.model.lsp.LanguageServerSpec
import dev.kpui.editor.model.lsp.MemoryTransport
import dev.kpui.editor.model.lsp.asBoolean
import dev.kpui.editor.model.lsp.asString
import dev.kpui.editor.model.lsp.get
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue

/** What a language server wants changed in files that are not open, on a real disk. */
class ServerEditsTest {
    private class Themed(private val inner: View) : View() {
        override fun render() = themed(Theme.light()) { col(); sizeFull(); child(inner) }
    }

    private val clock = VirtualClock()
    private val serverScope = CoroutineScope(SupervisorJob() + clock)
    private lateinit var server: FakeLanguageServer
    private var host: HeadlessWindow? = null
    private lateinit var top: File
    private val folder get() = File(top, "shop")
    private val beside get() = File(top, "beside.ts")

    private val line = "import { user } from \"./user\";\n"
    private val changed = "import { guest } from \"./user\";\n"

    // The same line under a comment that an old Windows editor saved: its ö and ß are no UTF-8.
    private val old = "$line// größer\n".toByteArray(Charsets.ISO_8859_1)

    @BeforeTest
    fun makeFolder() {
        top = Files.createTempDirectory("kpui-server-edits").toRealPath().toFile()
        File(folder, "model").mkdirs()
        for (name in listOf("main.ts", "page.ts")) File(folder, name).writeText(line)
        File(folder, "old.ts").writeBytes(old)
        File(folder, "user.ts").writeText("export const user = 1;\n")
        beside.writeText(line)
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        serverScope.cancel()
        top.deleteRecursively()
    }

    private fun uri(path: String) = "file://" + (if (path.startsWith("/")) "" else "/") + path

    private fun uri(file: File) = uri(file.invariantSeparatorsPath)

    // Another name for what the first line imports, in each of the files.
    private fun edit(vararg uris: String) = mapOf("documentChanges" to uris.map {
        mapOf("textDocument" to mapOf("uri" to it, "version" to null), "edits" to listOf(mapOf("range" to FakeLanguageServer.range(0, 9, to = 13), "newText" to "guest")))
    })

    private fun open(answer: (method: String) -> Any? = { null }): Pair<IdeView, HeadlessWindow> {
        val (client, end) = MemoryTransport.pair()
        server = FakeLanguageServer(end)
        server.start(serverScope)
        server.answer = { method, _ -> answer(method) }
        val ide = IdeView(NioProjectFs, folder.invariantSeparatorsPath, listOf(LanguageServerSpec("Fake", mapOf(".ts" to "typescript")) { client }))
        ide.changeSettings(ide.settings.copy(autoSave = false))
        val window = HeadlessWindow(1000, 640, clock = clock) { Themed(ide) }
        host = window
        pass(window)
        ide.open(File(folder, "main.ts").invariantSeparatorsPath)
        until(window, "the file and its server") { ide.activeEditor?.loading == false && uri(File(folder, "main.ts")) in server.texts }
        return ide to window
    }

    private fun pass(window: HeadlessWindow) {
        repeat(4) {
            Thread.sleep(3)
            clock.advance(20)
            window.renderFrame()
        }
    }

    private fun until(window: HeadlessWindow, what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!done()) {
            assertTrue(System.currentTimeMillis() < end, "waited in vain: $what")
            pass(window)
        }
        pass(window)
    }

    // Has the server ask for an edit of its own; returns whether it was told that all of it was made.
    private fun ask(window: HeadlessWindow, edit: Map<String, Any?>): Boolean? {
        runBlocking { server.applyEdit(7, edit) }
        until(window, "the reply") { server.replyTo(7) != null }
        return server.replyTo(7)["result"]["applied"].asBoolean()
    }

    private fun text(ide: IdeView) = ide.activeEditor!!.code.document.rope.toString()

    @Test
    fun aRenameSparesAFileThatIsNotUtf8AndNamesIt() {
        val (ide, window) = open { method ->
            when (method) {
                "textDocument/prepareRename" -> mapOf("range" to FakeLanguageServer.range(0, 9, to = 13), "placeholder" to "user")
                "textDocument/rename" -> edit(uri(File(folder, "main.ts")), uri(File(folder, "old.ts")), uri(File(folder, "page.ts")))
                else -> null
            }
        }
        val code = ide.activeEditor!!.code
        ide.activeEditor!!.revealOffset(10)
        code.focus.focus()
        pass(window)
        window.window.keyDown("f6", Modifiers(shift = true))
        until(window, "the field") { code.renameOpen }
        for (c in "guest") window.window.textInput(c.toString())
        pass(window)
        window.window.keyDown(Keys.Enter)
        until(window, "the file after it, which is changed all the same") { File(folder, "page.ts").readText() == changed }
        assertContentEquals(old, File(folder, "old.ts").readBytes())
        until(window, "the message") { window.shows("Could not rename everywhere. Not UTF-8 and left as it is: old.ts") }
        window.screenshot(File("build/editor").apply { mkdirs() }.resolve("rename-left-alone.png"))
        assertEquals(changed, text(ide))
    }

    @Test
    fun theImportsOfAFileThatIsNotUtf8StayWhenAServerFollowsAMove() {
        val (ide, window) = open { method ->
            if (method == "workspace/willRenameFiles") edit(uri(File(folder, "old.ts")), uri(beside), uri(File(folder, "page.ts"))) else null
        }
        val user = File(folder, "user.ts").invariantSeparatorsPath
        ide.select(user)
        ide.openMoveFile()
        until(window, "the folders") { ide.mover!!.folders().any { it.file.relative == "model" } }
        for (c in "model") window.window.textInput(c.toString())
        pass(window)
        window.window.keyDown(Keys.Enter)
        until(window, "the last file") { File(folder, "page.ts").readText() == changed }
        assertTrue(File(folder, "model/user.ts").exists())
        assertContentEquals(old, File(folder, "old.ts").readBytes())
        assertEquals(line, beside.readText())
        // The status bar has no room for the whole path that follows.
        until(window, "the message") { window.shows("Could not change every import. Not UTF-8 and left as it is: old.ts. Outside the project and left as it is:") }
    }

    @Test
    fun aServersOwnEditStaysInTheProject() {
        val (_, window) = open()
        // Once by its path, once by two dots on the way, which a URI may also write in hexadecimal digits.
        for (address in listOf(uri(beside), uri(folder) + "/model/../../beside.ts", uri(folder) + "/%2E%2E/beside.ts")) {
            File(folder, "page.ts").writeText(line)
            val made = ask(window, edit(address, uri(folder) + "/model/../page.ts"))
            assertEquals(line, beside.readText(), address)
            assertEquals(false, made, address)
            until(window, "the message") { window.shows("Could not change every file. Outside the project and left as it is: ${beside.invariantSeparatorsPath}") }
            assertEquals(changed, File(folder, "page.ts").readText(), "dots that stay in the project do no harm")
            server.messages.clear()
        }
    }

    @Test
    fun aServersEditFollowsNoLinkOutOfTheProject() {
        assumeTrue(File.separatorChar == '/')
        val link = File(folder, "link.ts")
        Files.createSymbolicLink(link.toPath(), beside.toPath())
        val (_, window) = open()
        val made = ask(window, edit(uri(link), uri(File(folder, "page.ts"))))
        assertEquals(line, beside.readText())
        assertEquals(false, made)
        until(window, "the message") { window.shows("Outside the project and left as it is: ${link.path}") }
        assertTrue(Files.isSymbolicLink(link.toPath()))
        assertEquals(changed, File(folder, "page.ts").readText())
    }

    /** What the user opened is theirs to edit, wherever it is: the change is seen, and undo takes it back. */
    @Test
    fun aFileFromElsewhereThatIsOpenIsEdited() {
        val (ide, window) = open()
        ide.open(beside.invariantSeparatorsPath)
        until(window, "the file") { ide.activeEditor?.path == beside.invariantSeparatorsPath && ide.activeEditor?.loading == false }
        assertEquals(true, ask(window, edit(uri(beside))))
        assertEquals(changed, text(ide))
        assertEquals(line, beside.readText(), "nobody saved it")
    }
}

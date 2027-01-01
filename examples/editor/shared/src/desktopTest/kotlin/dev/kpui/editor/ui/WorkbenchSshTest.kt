package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.EditorStore
import dev.kpui.editor.model.MemoryStore
import dev.kpui.editor.model.RecentProjects
import dev.kpui.editor.model.StartPlan
import dev.kpui.editor.model.TestDisk
import dev.kpui.editor.model.remote.FakeSftpServer
import dev.kpui.editor.model.remote.RemoteException
import dev.kpui.editor.model.remote.Sftp
import dev.kpui.editor.model.remote.SshFs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The desktop editor's window with a project on another machine: asking for it, working in it, coming back to it. */
class WorkbenchSshTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val server = FakeSftpServer(scope).apply {
        put("/home/me/app/src/Main.kt", "fun main() {\n    println(\"Hello\")\n}\n")
        put("/home/me/app/README.md", "# App\n")
        put("/srv/site/index.html", "<html></html>\n")
    }
    private var opened = 0
    private var closed = 0

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        scope.cancel()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    private val local = "/home/est/Work/kpui"

    private fun disk() = TestDisk("$local/settings.gradle.kts" to "rootProject.name = \"kpui\"\n", "$local/notes.txt" to "local\n")

    private fun bench(fs: TestDisk = disk(), store: EditorStore = MemoryStore()): Workbench {
        val bench = Workbench(fs, emptyList(), "/home/est", store, fs::exists)
        bench.openElsewhere = { address ->
            if (address.host != "server") throw RemoteException("There is no machine called ${address.host}")
            opened++
            val files = SshFs(scope) { Sftp(server.connect(), scope).also { it.start() } }
            val asked = files.realPath(address.path ?: ".")
            if (files.isFolder(asked) == null) throw RemoteException("There is no $asked on ${address.host}")
            ElsewhereProject(files, asked, address.url(asked), address.host) {
                closed++
                files.close()
            }
        }
        return bench
    }

    private fun open(bench: Workbench, path: String? = null, theme: Theme = Theme.light()): HeadlessWindow {
        val window = HeadlessWindow(1100, 700, clock = clock) { Themed(theme, bench) }
        host = window
        bench.start(StartPlan(path, emptyList(), emptyList(), emptyList()))
        settle(window)
        return window
    }

    // Lets the coroutines run: the connection answers on other threads.
    private fun settle(window: HeadlessWindow) {
        repeat(12) {
            clock.advance(10)
            window.renderFrame()
            Thread.sleep(3)
        }
    }

    private fun HeadlessWindow.key(key: String, modifiers: Modifiers = Modifiers.None) {
        window.keyDown(key, modifiers)
        settle(this)
    }

    private fun HeadlessWindow.type(text: String) {
        for (c in text) window.textInput(c.toString())
        settle(this)
    }

    private fun HeadlessWindow.press(id: Any) {
        click(id)
        settle(this)
    }

    @Test
    fun aFolderOnAnotherMachineOpensFromTheStartScreenAndIsWorkedIn() {
        val store = MemoryStore()
        val bench = bench(store = store)
        val window = open(bench)
        assertTrue(window.shows("Open over SSH…"))
        window.press("openSsh")
        assertTrue(bench.asksForSsh)
        assertTrue(window.shows("user@machine:/folder"))
        window.type("me@server:app")
        window.key(Keys.Enter)
        assertFalse(bench.asksForSsh, bench.sshProblem)
        val ide = assertNotNull(bench.ide)
        assertEquals("/home/me/app", ide.root)
        assertEquals(listOf("src", "README.md"), ide.tree.rows.map { it.entry.name })
        assertTrue(window.shows("server"), "the machine is named beside the project")
        assertEquals(listOf("ssh://me@server/home/me/app"), RecentProjects.decode(store.texts.getValue(EditorStore.RECENT)).paths)

        // A file is read from there, changed, and saved there.
        ide.open("/home/me/app/src/Main.kt")
        settle(window)
        assertTrue(window.shows("println"))
        val editor = assertNotNull(ide.editorOf("/home/me/app/src/Main.kt"))
        editor.code.focus.focus()
        settle(window)
        window.type("// over ssh\n")
        window.key("s", Modifiers(control = true))
        settle(window)
        assertEquals("// over ssh\nfun main() {\n    println(\"Hello\")\n}\n", server.text("/home/me/app/src/Main.kt"))
        assertFalse(editor.isModified)

        // Closed, it is on the start screen by its address, and opens from there with its files.
        bench.closeProject()
        settle(window)
        assertNull(bench.ide)
        assertEquals(1, closed)
        assertTrue(window.shows("me@server/home/me/app"))
        window.press("recent:ssh://me@server/home/me/app")
        settle(window)
        val again = assertNotNull(bench.ide)
        assertEquals("/home/me/app", again.root)
        assertEquals(2, opened)
        assertNotNull(again.editorOf("/home/me/app/src/Main.kt"), "the tab came back")
    }

    @Test
    fun whyAMachineCouldNotBeReachedStaysInTheQuestion() {
        val bench = bench()
        val window = open(bench)
        window.press("openSsh")
        window.key(Keys.Enter)
        assertEquals("Type where the folder is: user@machine:/folder", bench.sshProblem)
        window.type("-oProxyCommand=x:/y")
        window.key(Keys.Enter)
        assertTrue(window.shows("That is no address. It reads like this: user@machine:/folder"))
        // Typing takes the complaint away.
        window.key("a", Modifiers(control = true))
        window.type("nowhere:/srv")
        assertNull(bench.sshProblem)
        window.key(Keys.Enter)
        assertTrue(window.shows("There is no machine called nowhere"))
        assertTrue(bench.asksForSsh)
        assertNull(bench.ide)
        window.key("a", Modifiers(control = true))
        window.type("server:/srv/nothing")
        window.press("sshOpen")
        assertTrue(window.shows("There is no /srv/nothing on server"))
        window.press("sshCancel")
        assertFalse(bench.asksForSsh)
        assertEquals(0, closed)
    }

    @Test
    fun aProjectOfThisMachineAndOneOfAnotherTakeTurns() {
        val store = MemoryStore()
        val bench = bench(store = store)
        val window = open(bench, local)
        assertEquals(local, bench.ide!!.root)
        // From the menu of a project, as from the start screen.
        window.window.dispatch(OpenOverSsh)
        settle(window)
        assertTrue(bench.asksForSsh)
        window.type("ssh://server/srv/site")
        window.key(Keys.Enter)
        assertEquals("/srv/site", bench.ide!!.root)
        assertEquals(listOf("index.html"), bench.ide!!.tree.rows.map { it.entry.name })
        // The project of this machine is among the recent ones, and going back ends the connection.
        assertEquals(listOf(local), bench.ide!!.recentProjects.map { it.path })
        bench.openPath(local)
        settle(window)
        assertEquals(local, bench.ide!!.root)
        assertEquals(1, closed)
        assertEquals(listOf("ssh://server/srv/site"), bench.ide!!.recentProjects.map { it.path })
        assertEquals(listOf("site"), bench.ide!!.recentProjects.map { it.name })
        // A file of this machine that is opened while the other one's project shows gets a project of its own.
        bench.openPath("ssh://server/srv/site")
        settle(window)
        assertEquals("/srv/site", bench.ide!!.root)
        bench.openFile("$local/notes.txt")
        settle(window)
        assertEquals(local, bench.ide!!.root)
        assertNotNull(bench.ide!!.editorOf("$local/notes.txt"))
        assertEquals(2, closed)
    }

    @Test
    fun pictures() {
        val out = File("build/editor").apply { mkdirs() }
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) {
            val store = MemoryStore()
            store.write(EditorStore.RECENT, "ssh://me@server/home/me/app\n$local\n")
            val bench = bench(store = store)
            val window = open(bench, theme = theme)
            window.press("openSsh")
            window.type("est@nowhere:/srv/app")
            File(out, "ssh-ask-$name.png").writeBytes(window.renderPng())
            window.key(Keys.Enter)
            File(out, "ssh-refused-$name.png").writeBytes(window.renderPng())
            window.press("ssh:ssh://me@server/home/me/app")
            settle(window)
            bench.ide!!.open("/home/me/app/src/Main.kt")
            settle(window)
            File(out, "ssh-project-$name.png").writeBytes(window.renderPng())
            window.dispose()
        }
    }
}

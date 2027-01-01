package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.launcher.AppCatalog
import dev.kpui.examples.apps.launcher.CommandEvent
import dev.kpui.examples.apps.launcher.CommandOutput
import dev.kpui.examples.apps.launcher.CommandRunner
import dev.kpui.examples.apps.launcher.DeviceValue
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherCommands
import dev.kpui.examples.apps.launcher.LauncherLayout
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.MemoryStore
import dev.kpui.examples.apps.launcher.SampleCatalog
import dev.kpui.examples.apps.launcher.ShellRunner
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue

/** The search as a command line (roadmap H13a): with a table for a shell, and with the machine's. */
class CommandsTest {
    private val asked = ArrayList<String>()
    private var ended = 0

    private val table = CommandRunner { command ->
        asked.add(command)
        flow {
            when (command) {
                "df -h" -> {
                    emit(CommandEvent.Output("Filesystem  Use%\n/data"))
                    emit(CommandEvent.Output("        61%\n"))
                    emit(CommandEvent.Ended(0))
                }
                "false" -> emit(CommandEvent.Ended(1))
                "ping" -> try {
                    emit(CommandEvent.Output("64 bytes\n"))
                    awaitCancellation()
                } finally {
                    ended++
                }
                else -> throw IOException("no shell")
            }
        }
    }

    private fun launcher(store: MemoryStore = MemoryStore(), runner: CommandRunner? = table, catalog: AppCatalog = SampleCatalog(), test: HeadlessWindow.(LauncherModel) -> Unit) {
        val model = LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" }, store = store, commandRunner = runner)
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { LauncherView(model) }
        try {
            window.renderPng()
            window.test(model)
        } finally {
            window.dispose()
            model.release()
        }
    }

    private fun HeadlessWindow.type(model: LauncherModel, text: String) {
        if (!model.drawerOpen) {
            model.openDrawer()
            advance(600)
            renderPng()
            clickText("Search apps")
        }
        window.textInput(text)
        renderPng()
    }

    private fun HeadlessWindow.enter() {
        window.keyDown("enter")
        advance(200)
        renderPng()
    }

    private fun HeadlessWindow.says(text: String) = assertTrue(shows(text), "“$text” does not show")

    @Test
    fun aCommandRunsAndShowsItsOutputAndHowItEnded() = launcher { model ->
        model.changeSettings { it.copy(commands = true) }
        type(model, "> df -h")
        assertEquals(TextKind.Literal, window.focusedTextKind, "a keyboard would correct the command")
        assertTrue(model.searchResults.isEmpty(), "nothing of it goes to a search")
        enter()
        assertEquals(listOf("df -h"), asked)
        val run = assertNotNull(model.commands?.current)
        assertEquals(listOf("Filesystem  Use%", "/data        61%"), run.lines)
        assertEquals(0, run.code)
        says("Done")
        window.click("command-copy")
        assertEquals("Filesystem  Use%\n/data        61%", window.clipboardText)

        // An error says its code, and one that cannot start that it did not.
        model.search(">false")
        model.launchFirstMatch()
        advance(200)
        renderPng()
        says("Ended with code 1")
        model.search("> nothing")
        model.launchFirstMatch()
        advance(200)
        renderPng()
        says("The shell did not start")
    }

    @Test
    fun withoutTheSettingItIsASearch() = launcher { model ->
        type(model, "> df -h")
        assertNull(model.typedCommand)
        assertEquals(1, model.searchResults.size)
        model.openSettings()
        advance(600)
        renderPng()
        scrollSettingsTo("commands-on")
        window.click("commands-on")
        assertTrue(model.settings.commands)
        model.closeSettings()
        assertTrue(asked.isEmpty())
    }

    @Test
    fun withoutAShellThereAreNoCommands() {
        val store = MemoryStore("kpui-launcher 3\ndock\nset commands on\ncmd df%20-h\n")
        launcher(store, runner = null) { model ->
            type(model, "> df -h")
            assertNull(model.typedCommand)
            model.changeSettings { it.copy(homeLabels = false) }
        }
        assertEquals(listOf("df -h"), LauncherLayout.parse(store.load())?.commands, "but what was kept elsewhere stays")
    }

    @Test
    fun aKeptCommandRunsWithOneTapInTheNextLauncherToo() {
        val store = MemoryStore()
        launcher(store) { model ->
            model.changeSettings { it.copy(commands = true) }
            type(model, "> df -h")
            window.click("command-keep")
            renderPng()
            assertEquals(listOf("df -h"), model.commands?.saved)
            assertTrue(asked.isEmpty(), "keeping it is not running it")
        }
        launcher(store) { model ->
            type(model, ">")
            window.click("command-kept-0")
            advance(200)
            renderPng()
            assertEquals("> df -h", model.query)
            assertEquals(listOf("df -h"), asked)
            says("Done")
            window.click("command-keep")
            assertEquals(emptyList(), model.commands?.saved)
        }
        assertEquals(emptyList(), LauncherLayout.parse(store.load())?.commands)
    }

    @Test
    fun nothingRunsOnUnseen() = launcher { model ->
        model.changeSettings { it.copy(commands = true) }
        type(model, "> ping")
        enter()
        says("Running")
        window.click("command")
        renderPng()
        assertEquals(1, ended, "a tap stops it")
        says("Stopped")
        assertEquals(listOf("64 bytes"), model.commands?.current?.lines, "what it wrote stays")

        for (close in listOf({ model.closeDrawer() }, { model.leave() })) {
            val before = ended
            model.openDrawer()
            model.search("> ping")
            model.launchFirstMatch()
            advance(600)
            assertTrue(model.commands?.current?.running == true)
            close()
            advance(600)
            assertEquals(before + 1, ended)
            assertNull(model.commands?.current)
        }
    }

    @Test
    fun outputIsPlainText() {
        fun of(vararg pieces: String) = CommandOutput().apply { pieces.forEach(::add) }.lines()
        assertEquals(listOf("red", "plain"), of("\u001b[3", "1mred\u001b", "[0m\nplain"), "colours cut in two")
        assertEquals(listOf("title"), of("\u001b]0;a window\u0007title"))
        assertEquals(listOf("100 %", "done"), of("10 %\r50 %\r", "100 %\r\n", "done"))
        assertEquals(listOf("a       b"), of("a\tb"))
        assertEquals(listOf("", "x"), of("\nx"))
        assertEquals(listOf(500, 500, 200), of("x".repeat(1200)).map { it.length })
        val long = CommandOutput().apply { repeat(1500) { add("$it\n") } }
        assertEquals(500, long.dropped)
        assertEquals("500" to "1499", long.lines().let { it.first() to it.last() })
    }

    @Test
    fun aSearchTellsWhatTheDeviceIsLike() {
        var reads = 0
        val phone = object : AppCatalog by SampleCatalog() {
            override suspend fun deviceValues() =
                listOf(DeviceValue("IP address", "10.0.0.7"), DeviceValue("Battery temperature", "3${++reads}.0 °C", listOf("Akku")))
        }
        launcher(MemoryStore("kpui-launcher 3\ndock\nset commands on\n"), catalog = phone) { model ->
            type(model, "akk")
            advance(100)
            renderPng()
            assertTrue(shows("31.0 °C"))
            assertFalse(shows("10.0.0.7"), "the query does not name it")
            clickText("31.0 °C")
            assertEquals("31.0 °C", window.clipboardText)
            advance(3100)
            renderPng()
            assertTrue(shows("32.0 °C"), "read again while it is in sight")
            model.search("messages")
            advance(10_000)
            assertEquals(2, reads, "nobody looks at it")
            model.search("ip")
            advance(100)
            renderPng()
            assertTrue(shows("10.0.0.7"))
            model.changeSettings { it.copy(commands = false) }
            renderPng()
            assertFalse(shows("10.0.0.7"))
        }
    }

    @Test
    fun aQueryIsACommandAfterTheSign() {
        assertEquals("ls", LauncherCommands.of(" > ls "))
        assertEquals("", LauncherCommands.of(">"))
        assertNull(LauncherCommands.of("ls > x"))
    }

    @Test
    fun theShellRunsPipesAndEndsWhenNobodyListens() = runBlocking {
        // The launcher offers no commands without such a shell, as on Windows.
        assumeTrue(java.io.File("/bin/sh").canExecute())
        // As the shell names its folder: on macOS the temporary ones are behind a link.
        val home = Files.createTempDirectory("kpui-commands").toRealPath().toFile()
        val shell = ShellRunner("/bin/sh", java.io.File(home, "home"))
        fun List<CommandEvent>.text() = filterIsInstance<CommandEvent.Output>().joinToString("") { it.text }
        try {
            withTimeout(20_000) {
                val said = shell.run("echo grün | tr a-z A-Z; pwd; cat; echo no >&2; exit 3").toList()
                assertEquals(CommandEvent.Ended(3), said.last())
                assertEquals(listOf(java.io.File(home, "home").path, "no"), said.text().lines().drop(1).filter { it.isNotEmpty() })
                // Endless: the first piece is enough, and the shell goes with the listener.
                val pid = shell.run("echo \$\$; while true; do echo more; sleep 0.05; done").first() as CommandEvent.Output
                val process = ProcessHandle.of(pid.text.lines().first().toLong())
                while (process.isPresent && process.get().isAlive) Thread.sleep(20)
                assertEquals(1_000_000 * 2, shell.run("yes | head -n 1000000").toList().text().length, "nothing is lost")
                assertFalse(runCatching { ShellRunner("/no/shell", home).run("ls").toList() }.isSuccess)
            }
        } finally {
            home.deleteRecursively()
        }
    }
}

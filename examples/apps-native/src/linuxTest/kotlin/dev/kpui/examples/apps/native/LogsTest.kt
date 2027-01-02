package dev.kpui.examples.apps.native

import dev.kpui.ThemeMode
import dev.kpui.examples.apps.logs.LogFile
import dev.kpui.examples.apps.logs.LogLevel
import dev.kpui.examples.apps.logs.LogModel
import dev.kpui.examples.apps.logs.LogsView
import dev.kpui.examples.apps.logs.SampleLogs
import dev.kpui.examples.apps.logs.logsThemes
import dev.kpui.examples.platform.PosixFolder
import dev.kpui.kpuiTest
import dev.kpui.native.HeadlessWindow
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fputs
import platform.posix.mkdir
import platform.posix.truncate

/** The log viewer as a program for Linux has it: its views drawn without Skia, a file read where it lies without Java. */
class LogsTest {
    private val place = "/tmp/kpui-logs-${Random.nextLong().toULong()}"
    private val folder = PosixFolder(place)

    @AfterTest
    fun clean() {
        for (file in folder.list().orEmpty()) folder.delete(file.name)
        folder.delete("")
    }

    // Written behind what is there, as a program writes its log: the viewer holds the file open.
    private fun append(name: String, text: String) {
        val file = fopen("$place/$name", "a") ?: error("$name cannot be written")
        fputs(text, file)
        fclose(file)
    }

    @Test
    fun theSamplesAreDrawn() = kpuiTest {
        for ((name, mode) in listOf("logs" to ThemeMode.Light, "logs-dark" to ThemeMode.Dark)) {
            val model = LogModel("service.log (made-up)")
            model.append(SampleLogs.text(2_000))
            val host = HeadlessWindow(1200, 780, scale = 2f) { LogsView(model, logsThemes(mode)) }
            host.settle()
            assertTrue(model.total > 2_000, "${model.total} lines")
            assertTrue(host.shows("service.log (made-up)"))
            picture(host, name)
            model.release()
            host.dispose()
        }
    }

    @Test
    fun aFileIsReadWhereItLiesAndFollowedAsItGrows() = kpuiTest { clock ->
        folder.write("server.log", "2026-12-18 10:00:00 INFO a - one\n2026-12-18 10:00:01 WARN b - Grüße aus 東京\n".encodeToByteArray())
        val model = LogModel("server.log", io = Dispatchers.Unconfined)
        val host = HeadlessWindow(1000, 700) { LogsView(model, logsThemes(ThemeMode.Light)) }
        model.openFile("server.log", follow = true) { LogFile.Seekable(folder.open("server.log")) }
        clock.advance(0)
        host.renderFrame()
        assertTrue(model.reading, "a followed file is never through")
        assertEquals(listOf("one", "Grüße aus 東京"), (0 until model.total).map { model.line(it).message })

        append("server.log", "2026-12-18 10:00:02 ERROR c - three\n2026-12-18 10:00:03 INFO d - par")
        clock.advance(600)
        assertEquals(listOf("one", "Grüße aus 東京", "three"), (0 until model.total).map { model.line(it).message }, "half a line waits for its break")
        assertEquals(1, model.counts[LogLevel.Error.ordinal])

        // The filter reads the lines from the file in blocks and looks for the word in their bytes.
        model.filter("grüße")
        host.settle()
        assertTrue(host.shows("Grüße aus 東京") && !host.shows("three"))
        model.filter("")
        host.settle()

        // A file that became shorter was rotated, and is read again from its start.
        truncate("$place/server.log", 0)
        append("server.log", "2026-12-18 11:00:00 WARN e - new\n")
        clock.advance(600)
        assertEquals(listOf("new"), (0 until model.total).map { model.line(it).message })
        model.release()
        host.dispose()
    }

    private fun picture(host: HeadlessWindow, name: String) {
        mkdir("build", 0x1FFu)
        mkdir("build/apps", 0x1FFu)
        assertTrue(host.screenshot("build/apps/$name.png"))
    }
}

package dev.kpui.desktop

import dev.kpui.Subscription
import java.io.File
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A program without a window, in a process of its own, since what it is about is when that ends. */
class KeepRunningTest {
    @Test
    fun aProgramRunsOnWithoutAWindowUntilNobodyNeedsItAnyMore() {
        val output = File.createTempFile("kpui-keep-running", ".txt")
        try {
            val program = ProcessBuilder(
                File(System.getProperty("java.home"), "bin/java").path, "-Djava.awt.headless=true",
                "-cp", System.getProperty("java.class.path"), "dev.kpui.desktop.KeepRunningTestKt",
            ).redirectError(ProcessBuilder.Redirect.INHERIT).redirectOutput(output).start()
            try {
                assertTrue(program.waitFor(60, TimeUnit.SECONDS), "it never ended")
            } finally {
                program.destroyForcibly()
            }
            assertEquals("first given back\nstill here\n", output.readText().replace("\r", ""))
            assertEquals(0, program.exitValue())
        } finally {
            output.delete()
        }
    }
}

/** Two things need the program: the first soon no more, the second for longer than AWT's threads live without a window. */
fun main() = application {
    val first: Subscription = keepRunning()
    val second = keepRunning()
    first.cancel()
    first.cancel()
    println("first given back")
    Thread {
        Thread.sleep(2_500)
        SwingUtilities.invokeLater {
            println("still here")
            second.cancel()
        }
    }.apply { isDaemon = true }.start()
}

package dev.kpui.editor.model

import java.io.File
import java.nio.file.Files
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assume.assumeTrue
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [PowerProfile.SCRIPT] as the JVM's editor runs it, with a `gdbus` of the test's own on the path. */
class PowerProfileWatchTest {
    private val folder: File = Files.createTempDirectory("kpui-power").toFile()
    private val said = LinkedBlockingQueue<Boolean>()

    @AfterTest
    fun remove() {
        folder.deleteRecursively()
    }

    /**
     * Stands in for `gdbus`: answers the question for the names in [known] with [profile], and
     * as a monitor says [changes] and then stays, as the real one does, until it is stopped.
     * It writes down what it was asked, and the monitor's process.
     */
    private fun gdbus(known: String, profile: String, changes: List<String>) {
        // Windows has no such shell, and the editor asks no other system than Linux (PowerProfileWatch.available).
        assumeTrue(File("/bin/sh").canExecute())
        val script = listOf(
            "#!/bin/sh",
            "# gdbus call|monitor --system --dest NAME --object-path PATH ...",
            "printf '%s\\n' \"\$*\" >> '$folder/asked'",
            "case ' $known ' in *\" \$4 \"*) ;; *) echo 'no such name' >&2; exit 1 ;; esac",
            "if [ \"\$1\" = call ]; then printf '%s\\n' \"(<'$profile'>,)\"; exit; fi",
            "printf '%s\\n' \"Monitoring signals on object \$6 owned by \$4\"",
        ) + changes.map {
            "printf '%s\\n' \"\$6: org.freedesktop.DBus.Properties.PropertiesChanged ('\$4', {'ActiveProfile': <'$it'>}, @as [])\""
        } + listOf(
            "echo \$\$ > '$folder/monitor'",
            "exec sleep 600",
        )
        File(folder, "gdbus").apply {
            writeText(script.joinToString("\n", postfix = "\n"))
            setExecutable(true)
        }
    }

    private fun watch() = PowerProfileWatch("PATH='$folder':\"\$PATH\"\n" + PowerProfile.SCRIPT) { said += it }

    private fun next(): Boolean? = said.poll(20, TimeUnit.SECONDS)

    private fun asked(): List<String> = File(folder, "asked").takeIf { it.exists() }?.readLines().orEmpty()

    private fun waitFor(what: String, check: () -> Boolean) {
        val until = System.nanoTime() + 20_000_000_000L
        while (!check()) {
            assertTrue(System.nanoTime() < until, what)
            Thread.sleep(20)
        }
    }

    @Test
    fun theProfileAndItsChangesAreSaid() {
        gdbus(PowerProfile.NAMES[0], "power-saver", listOf("balanced", "power-saver"))
        val watch = watch()
        assertEquals(listOf(true, false, true), listOf(next(), next(), next()))
        val name = PowerProfile.NAMES[0]
        val path = "/org/freedesktop/UPower/PowerProfiles"
        assertEquals(
            listOf(
                "call --system --dest $name --object-path $path --method org.freedesktop.DBus.Properties.Get $name ActiveProfile",
                "monitor --system --dest $name --object-path $path",
            ),
            asked(),
        )
        // Closing ends the monitor too: nothing of the editor stays behind.
        val monitor = File(folder, "monitor")
        waitFor("the monitor started") { monitor.exists() && monitor.readText().isNotBlank() }
        val process = ProcessHandle.of(monitor.readText().trim().toLong()).orElseThrow()
        assertTrue(process.isAlive)
        watch.close()
        waitFor("the monitor ended") { !process.isAlive }
        assertNull(said.poll(), "and nothing more is said")
    }

    @Test
    fun anOlderDaemonIsAskedByItsOwnName() {
        gdbus(PowerProfile.NAMES[1], "balanced", listOf("power-saver"))
        watch().use {
            assertEquals(listOf(false, true), listOf(next(), next()))
            assertEquals(
                listOf(PowerProfile.NAMES[0], PowerProfile.NAMES[1], PowerProfile.NAMES[1]),
                asked().map { it.substringAfter("--dest ").substringBefore(' ') },
            )
            assertTrue("--object-path /net/hadess/PowerProfiles" in asked().last())
        }
    }

    @Test
    fun withoutADaemonNothingIsSaidAndNothingStays() {
        gdbus("", "balanced", emptyList())
        watch().use {
            waitFor("both names were asked") { asked().size == 2 }
            assertNull(said.poll(300, TimeUnit.MILLISECONDS))
        }
    }

    @Test
    fun withoutGdbusNothingIsSaid() {
        // A path with nothing on it but the shell's own tools.
        PowerProfileWatch("PATH='$folder'\n" + PowerProfile.SCRIPT) { said += it }.use {
            assertNull(said.poll(500, TimeUnit.MILLISECONDS))
        }
    }
}

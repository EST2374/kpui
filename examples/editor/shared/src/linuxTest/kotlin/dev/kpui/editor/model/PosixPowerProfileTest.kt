package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.cstr
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.toKString
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import platform.posix.kill
import platform.posix.mkdtemp
import platform.posix.system

/** [PowerProfile.SCRIPT] as the native editor runs it, with a `gdbus` of the test's own on the path. */
@OptIn(ExperimentalForeignApi::class)
class PosixPowerProfileTest {
    // Stands in for `gdbus` as in the JVM's PowerProfileWatchTest: answers for the names in
    // [known], says [changes] as a monitor and then stays until it is stopped.
    private suspend fun gdbus(folder: String, known: String, profile: String, changes: List<String>) {
        val script = listOf(
            "#!/bin/sh",
            "printf '%s\\n' \"\$*\" >> '$folder/asked'",
            "case ' $known ' in *\" \$4 \"*) ;; *) echo 'no such name' >&2; exit 1 ;; esac",
            "if [ \"\$1\" = call ]; then printf '%s\\n' \"(<'$profile'>,)\"; exit; fi",
            "printf '%s\\n' \"Monitoring signals on object \$6 owned by \$4\"",
        ) + changes.map {
            "printf '%s\\n' \"\$6: org.freedesktop.DBus.Properties.PropertiesChanged ('\$4', {'ActiveProfile': <'$it'>}, @as [])\""
        } + listOf(
            "echo \$\$ > '$folder/monitor.new'; mv '$folder/monitor.new' '$folder/monitor'",
            "exec sleep 600",
        )
        PosixProjectFs.write("$folder/gdbus", script.joinToString("\n", postfix = "\n"))
        system("chmod +x '$folder/gdbus'")
    }

    private fun folder(): String = memScoped { mkdtemp("/tmp/kpui-power-XXXXXX".cstr.getPointer(this))!!.toKString() }

    @Test
    fun theProfileAndItsChangesAreSaidAndClosingEndsTheMonitor() = runBlocking {
        val folder = folder()
        try {
            gdbus(folder, PowerProfile.NAMES[0], "power-saver", listOf("balanced", "power-saver"))
            val said = Channel<Boolean>(Channel.UNLIMITED)
            val watch = PosixPowerProfile("PATH='$folder':\"\$PATH\"\n" + PowerProfile.SCRIPT) { said.trySend(it) }
            assertEquals(listOf(true, false, true), withTimeout(20_000) { List(3) { said.receive() } })
            val name = PowerProfile.NAMES[0]
            val path = "/org/freedesktop/UPower/PowerProfiles"
            withTimeout(20_000) { while (PosixProjectFs.isFolder("$folder/monitor") == null) delay(20) }
            assertEquals(
                "call --system --dest $name --object-path $path --method org.freedesktop.DBus.Properties.Get $name ActiveProfile\n" +
                    "monitor --system --dest $name --object-path $path\n",
                PosixProjectFs.read("$folder/asked"),
            )
            val monitor = PosixProjectFs.read("$folder/monitor").trim().toInt()
            assertEquals(0, kill(monitor, 0), "the monitor runs")
            watch.close()
            // Nothing of the editor stays behind.
            withTimeout(20_000) { while (kill(monitor, 0) == 0) delay(20) }
            watch.close()
        } finally {
            system("rm -rf '$folder'")
        }
    }

    @Test
    fun anOlderDaemonIsAskedByItsOwnNameAndNoDaemonSaysNothing() = runBlocking {
        val folder = folder()
        try {
            gdbus(folder, PowerProfile.NAMES[1], "balanced", listOf("power-saver"))
            val said = Channel<Boolean>(Channel.UNLIMITED)
            val watch = PosixPowerProfile("PATH='$folder':\"\$PATH\"\n" + PowerProfile.SCRIPT) { said.trySend(it) }
            assertEquals(listOf(false, true), withTimeout(20_000) { List(2) { said.receive() } })
            assertTrue("--object-path /net/hadess/PowerProfiles" in PosixProjectFs.read("$folder/asked"))
            watch.close()

            system("rm -f '$folder/asked'")
            gdbus(folder, "", "balanced", emptyList())
            val silent = PosixPowerProfile("PATH='$folder':\"\$PATH\"\n" + PowerProfile.SCRIPT) { said.trySend(it) }
            withTimeout(20_000) { while (PosixProjectFs.isFolder("$folder/asked") == null || PosixProjectFs.read("$folder/asked").lines().size < 3) delay(20) }
            assertEquals(null, withTimeoutOrNull(300) { said.receive() })
            silent.close()
        } finally {
            system("rm -rf '$folder'")
        }
    }
}

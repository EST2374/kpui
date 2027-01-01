package dev.kpui.shell

import kotlinx.cinterop.ExperimentalForeignApi
import platform.posix.*
import kotlin.test.*

/**
 * The start script `install/kpui-shell` with a stand-in for the program, which writes down what it
 * was started with: locking has to reach the lock screen while no shell runs, since that is when
 * somebody presses the key and walks away.
 */
@OptIn(ExperimentalForeignApi::class)
class StartScriptTest {
    private val folder = "/tmp/kpui-start-script-test-${getpid()}"
    private val calls = "$folder/calls"

    /** [running] is whether a shell answers on the bus; [locks] whether the lock screen can lock. */
    private fun install(running: Boolean, locks: Boolean = true, session: String = "") {
        makeDirectories("$folder/app")
        makeDirectories("$folder/config/kpui-shell")
        assertNotNull(output("cp install/kpui-shell ${quote("$folder/kpui-shell")}"), "the tests run in examples/shell")
        val program = """
            #!/bin/sh
            echo "${'$'}*" >> ${quote(calls)}
            case "${'$'}1" in
                msg) ${if (running) ":" else "echo 'kpui-shell is not running'"} ;;
                lock) exit ${if (locks) 0 else NOT_LOCKED} ;;
            esac
        """.trimIndent()
        assertTrue(writeText("$folder/app/kpui-shell.kexe", program + "\n"))
        assertNotNull(output("chmod +x ${quote("$folder/app/kpui-shell.kexe")} ${quote("$folder/kpui-shell")}"))
        if (session.isNotEmpty()) assertTrue(writeText("$folder/config/kpui-shell/session.sh", session))
    }

    /** What the program was started with, a line each, after the script ran with [arguments]. */
    private fun run(arguments: String): List<String> {
        // Its own folders, so that neither the session's additions nor a running shell's pid file are read.
        output("env -u KPUI_SHELL_LOCK XDG_CONFIG_HOME=${quote("$folder/config")} XDG_RUNTIME_DIR=${quote(folder)} sh ${quote("$folder/kpui-shell")} $arguments")
        return readText(calls)?.lines()?.filter { it.isNotEmpty() } ?: emptyList()
    }

    @AfterTest fun removeFolder() { output("rm -r ${quote(folder)}") }

    @Test fun lockingGoesThroughTheShellWhereItRuns() {
        install(running = true)
        assertEquals(listOf("msg lock"), run("lock"))
    }

    @Test fun withoutAShellTheLockScreenIsStartedItself() {
        install(running = false)
        assertEquals(listOf("msg lock", "lock"), run("lock"))
    }

    @Test fun theKeyThatLocksWorksWhileTheShellIsDown() {
        install(running = false)
        assertEquals(listOf("msg lock", "lock"), run("msg lock"))
    }

    @Test fun whatStandsInForTheShellLocksOnlyWhenTheLockScreenCannot() {
        val session = "fallback_msg() { echo \"fallback \$*\" >> ${quote(calls)}; }\n"
        install(running = false, locks = true, session = session)
        assertEquals(listOf("msg lock", "lock"), run("msg lock"))
        unlink(calls)
        install(running = false, locks = false, session = session)
        assertEquals(listOf("msg lock", "lock", "fallback lock"), run("msg lock"))
        // Anything else still goes to it as before.
        unlink(calls)
        assertEquals(listOf("msg calendar", "fallback calendar"), run("msg calendar"))
    }
}

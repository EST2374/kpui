package dev.kpui.shell

import kotlinx.cinterop.toKString
import kotlinx.coroutines.runBlocking
import platform.posix.*
import kotlin.test.*

/** What is asked of NetworkManager, which is a script of the test's own here. */
class ConnectionsTest {
    private val folder = "/tmp/kpui-connections-test-${getpid()}"
    private val before = listOf("PATH", "DBUS_SYSTEM_BUS_ADDRESS").associateWith { getenv(it)?.toKString() }

    @BeforeTest fun makeFolder() {
        makeDirectories(folder)
        setenv("PATH", "$folder:${before["PATH"]}", 1)
        // No bus, so that nobody asks the machine's own.
        setenv("DBUS_SYSTEM_BUS_ADDRESS", "unix:path=$folder/none", 1)
    }

    @AfterTest fun removeFolder() {
        for ((name, value) in before) if (value == null) unsetenv(name) else setenv(name, value, 1)
        output("rm -r ${quote(folder)}")
    }

    @Test fun aFailedTryTakesOnlyItsOwnConnectionAway() {
        // It knows a VPN and a Wi-Fi, keeps a connection for the try and fails.
        val script = """#!/bin/sh
case "${'$'}*" in
    *"connection show") echo vpn-1:vpn; echo wifi-1:802-11-wireless; [ -e $folder/tried ] && echo wifi-2:802-11-wireless; true ;;
    *"wifi connect"*) touch $folder/tried; exit 4 ;;
    *delete*) echo "${'$'}*" >> $folder/deleted ;;
esac
"""
        writeText("$folder/nmcli", script)
        chmod("$folder/nmcli", 0x1C0u)
        val model = ShellModel(object : ShellSystem {})
        runBlocking { Connections(model, Bus(system = true)) { it() }.connect(Wifi("Work VPN", "00:11", 80, secured = true, active = false, saved = null), null) }
        assertEquals("Could not connect to Work VPN", model.trouble)
        assertEquals("connection delete uuid wifi-2\n", readText("$folder/deleted"))
    }

    @Test fun onlyTheOneThatIsNewWasMade() {
        assertEquals("c", madeSince(listOf("a", "b"), listOf("b", "c", "a")))
        assertNull(madeSince(listOf("a"), listOf("a")))
        assertNull(madeSince(listOf("a", "b"), listOf("a")))
        assertNull(madeSince(listOf("a"), listOf("a", "b", "c")), "nobody can tell which of them it was")
        assertNull(madeSince(null, listOf("a")), "all of them would look new")
        assertNull(madeSince(listOf("a"), null))
    }
}

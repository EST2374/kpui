package dev.kpui.shell

import kotlinx.coroutines.delay
import platform.posix.SIGTERM
import platform.posix.getpid
import platform.posix.kill
import platform.posix.remove
import platform.posix.setenv
import platform.posix.unsetenv

/** A bus of the test's own that [Bus] takes for the system's until [end]; it does not run where there is no `dbus-daemon`. */
internal class OwnSystemBus {
    private val socket = "/tmp/kpui-shell-bus-${getpid()}"
    private val daemon = output("dbus-daemon --session --fork --nopidfile --print-pid --address=unix:path=$socket")?.trim()?.toIntOrNull()
    val runs: Boolean get() = daemon != null

    init { if (runs) setenv("DBUS_SYSTEM_BUS_ADDRESS", "unix:path=$socket", 1) }

    /** Until somebody owns [name]. */
    suspend fun waitFor(name: String) {
        val bus = Bus(system = true)
        while (bus.call("org.freedesktop.DBus", "/", "org.freedesktop.DBus", "NameHasOwner", "s", name)?.first() != true) delay(20)
    }

    fun end() {
        daemon?.let { kill(it, SIGTERM) }
        unsetenv("DBUS_SYSTEM_BUS_ADDRESS")
        remove(socket)
    }
}

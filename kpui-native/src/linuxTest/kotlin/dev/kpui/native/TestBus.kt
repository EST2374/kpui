package dev.kpui.native

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.toKString
import platform.posix.SIGTERM
import platform.posix.X_OK
import platform.posix.access
import platform.posix.fgets
import platform.posix.getenv
import platform.posix.getpid
import platform.posix.kill
import platform.posix.pclose
import platform.posix.popen
import platform.posix.remove

/** A `dbus-daemon` of a test's own, at [path], which cannot start the desktop's own programs. */
internal class TestBus private constructor(val path: String, private val daemon: Int) {
    fun stop() {
        kill(daemon, SIGTERM)
        remove(path)
    }

    companion object {
        private var count = 0

        /** Starts one that keeps its settings in [folder], or answers null where the program is missing. */
        fun start(folder: TestFolder): TestBus? {
            if (getenv("PATH")?.toKString().orEmpty().split(':').none { access("$it/dbus-daemon", X_OK) == 0 }) return null
            val path = "/tmp/kpui-bus-${getpid()}-${count++}"
            put(
                "${folder.path}/bus.conf",
                """
                <!DOCTYPE busconfig PUBLIC "-//freedesktop//DTD D-Bus Bus Configuration 1.0//EN" "http://www.freedesktop.org/standards/dbus/1.0/busconfig.dtd">
                <busconfig><type>session</type><listen>unix:path=$path</listen><auth>EXTERNAL</auth>
                <policy context="default"><allow send_destination="*"/><allow receive_sender="*"/><allow own="*"/></policy></busconfig>
                """.trimIndent().encodeToByteArray(),
            )
            val started = popen("dbus-daemon --config-file='${folder.path}/bus.conf' --fork --print-pid=1", "r") ?: error("no shell")
            val said = memScoped {
                val buffer = allocArray<ByteVar>(256)
                fgets(buffer, 256, started)?.toKString().orEmpty().trim()
            }
            pclose(started)
            return TestBus(path, said.toIntOrNull() ?: error("dbus-daemon did not start: $said"))
        }
    }
}

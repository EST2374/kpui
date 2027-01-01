package dev.kpui.shell

import dev.kpui.shell.idle.*
import kotlinx.cinterop.*
import platform.posix.*
import kotlin.test.*

class IdleWatchTest {
    @Test fun aWatchThatEndedByItselfCanStillBeStopped() {
        val before = getenv("WAYLAND_DISPLAY")?.toKString()
        // No compositor, so that it ends at once, as in one that does not tell who is idle.
        setenv("WAYLAND_DISPLAY", "/tmp/kpui-no-compositor-${getpid()}", 1)
        try {
            val watch = assertNotNull(idle_open(60_000, 0, staticCFunction { _, _ -> }))
            val (reads, writes) = watch.pointed.wake[0] to watch.pointed.wake[1]
            idle_run(watch)
            assertEquals(-1, fcntl(reads, F_GETFD), "its own end is closed")
            assertNotEquals(-1, fcntl(writes, F_GETFD))
            idle_stop(watch)
            assertEquals(-1, fcntl(writes, F_GETFD), "and the other one, not a number that happened to be there")
        } finally {
            if (before == null) unsetenv("WAYLAND_DISPLAY") else setenv("WAYLAND_DISPLAY", before, 1)
        }
    }
}

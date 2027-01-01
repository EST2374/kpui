package dev.kpui.shell

import kotlin.concurrent.AtomicInt
import kotlinx.cinterop.*
import kotlinx.coroutines.*
import platform.linux.sockaddr_un
import platform.posix.*
import kotlin.test.*

/** Following a compositor whose socket is the test's own. */
class DesktopFollowTest {
    private val folder = "/tmp/kpui-follow-test-${getpid()}"
    private val socketPath = "$folder/.socket2.sock"

    @AfterTest fun cleanUp() {
        unlink(socketPath)
        rmdir(folder)
    }

    private fun listen(): Int = memScoped {
        makeDirectories(folder)
        val address = alloc<sockaddr_un>()
        memset(address.ptr, 0, sizeOf<sockaddr_un>().convert())
        address.sun_family = AF_UNIX.convert()
        for ((i, byte) in socketPath.encodeToByteArray().withIndex()) address.sun_path[i] = byte
        val fd = socket(AF_UNIX, SOCK_STREAM or SOCK_CLOEXEC, 0)
        assertEquals(0, bind(fd, address.ptr.reinterpret(), sizeOf<sockaddr_un>().convert()))
        assertEquals(0, listen(fd, 4))
        fd
    }

    /** The next connection, or a failed test after five seconds. */
    private fun next(server: Int): Int = memScoped {
        val waiting = alloc<pollfd>()
        waiting.fd = server
        waiting.events = POLLIN.convert()
        assertEquals(1, poll(waiting.ptr, 1u, 5_000), "it connects")
        accept(server, null, null)
    }

    private class Enough : Exception()

    @Test fun aConnectionThatEndsIsMadeAgain() = runBlocking {
        val windows = AtomicInt(0)
        val layouts = AtomicInt(0)
        val waits = AtomicInt(0)
        val following = async(Dispatchers.Default) {
            // The first try is made before there is a socket.
            assertFailsWith<Enough> { Hyprland(folder).keepFollowing({ windows.incrementAndGet() }, { layouts.incrementAndGet() }) { if (waits.incrementAndGet() == 60) throw Enough(); usleep(50_000u) } }
        }
        while (waits.value == 0) delay(10)
        assertEquals(0, windows.value)
        val server = listen()
        for (connection in 1..2) {
            val fd = next(server)
            "workspace>>2\nignored>>\n".encodeToByteArray().let { bytes -> bytes.usePinned { write(fd, it.addressOf(0), bytes.size.convert()) } }
            // Once for being connected, and once for the event.
            withTimeout(5_000) { while (windows.value < connection * 2) delay(10) }
            assertEquals(connection * 2, windows.value)
            assertEquals(connection, layouts.value)
            close(fd)
        }
        close(server)
        unlink(socketPath)
        following.await()
        Unit
    }
}

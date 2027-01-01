package dev.kpui.editor.model.debug

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.runBlocking
import platform.posix.AF_INET
import platform.posix.SOCK_STREAM
import platform.posix.accept
import platform.posix.bind
import platform.posix.close
import platform.posix.getsockname
import platform.posix.listen
import platform.posix.recv
import platform.posix.send
import platform.posix.sockaddr_in
import platform.posix.socket
import platform.posix.socklen_tVar
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** [PosixLinks] with a listener in this process. */
@OptIn(ExperimentalForeignApi::class)
class PosixLinksTest {
    // A socket that listens at a port of this machine that was free, and that port.
    private fun listener(): Pair<Int, Int> = memScoped {
        val fd = socket(AF_INET, SOCK_STREAM, 0)
        val address = alloc<sockaddr_in>()
        address.sin_family = AF_INET.convert()
        address.sin_port = 0u
        address.sin_addr.s_addr = 0x0100007Fu
        assertEquals(0, bind(fd, address.ptr.reinterpret(), sizeOf<sockaddr_in>().convert()))
        assertEquals(0, listen(fd, 1))
        val size = alloc<socklen_tVar>()
        size.value = sizeOf<sockaddr_in>().convert()
        assertEquals(0, getsockname(fd, address.ptr.reinterpret(), size.ptr))
        val port = address.sin_port.toInt()
        fd to (((port and 0xFF) shl 8) or (port ushr 8))
    }

    @Test
    fun carriesBytesBothWaysAndHearsOfTheEnd() = runBlocking {
        val (listening, port) = listener()
        val link = assertNotNull(PosixLinks.connect(port))
        val other = accept(listening, null, null)
        link.send("JDWP-Handshake".encodeToByteArray())
        val buffer = ByteArray(64)
        val count = buffer.usePinned { recv(other, it.addressOf(0), buffer.size.convert(), 0) }.toInt()
        assertEquals("JDWP-Handshake", buffer.decodeToString(0, count))
        val answer = byteArrayOf(0, -1, 7)
        answer.usePinned { send(other, it.addressOf(0), answer.size.convert(), 0) }
        assertContentEquals(answer, link.receive())
        close(other)
        assertNull(link.receive())
        link.close()
        close(listening)
        Unit
    }

    @Test
    fun theLastWordsArrive() = runBlocking {
        val (listening, port) = listener()
        val link = assertNotNull(PosixLinks.connect(port))
        val other = accept(listening, null, null)
        link.close("bye".encodeToByteArray())
        assertNull(link.receive())
        val buffer = ByteArray(64)
        var count = 0
        while (true) {
            val more = buffer.usePinned { recv(other, it.addressOf(count), (buffer.size - count).convert(), 0) }.toInt()
            if (more <= 0) break
            count += more
        }
        assertEquals("bye", buffer.decodeToString(0, count))
        close(other)
        close(listening)
        Unit
    }

    @Test
    fun whereNobodyListensThereIsNoLink() = runBlocking {
        val (listening, port) = listener()
        close(listening)
        assertNull(PosixLinks.connect(port))
    }
}

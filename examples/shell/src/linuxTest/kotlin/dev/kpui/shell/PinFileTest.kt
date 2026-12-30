package dev.kpui.shell

import kotlin.test.*
import kotlinx.cinterop.*

class PinFileTest {
    @Test
    fun onlyTheHashIsKeptAndOnlyForTheUser() = memScoped {
        val path = "build/pin-test/pin"
        val file = PinFile(path)
        file.remove()
        assertFalse(file.exists)
        assertFalse(file.matches(""))

        assertTrue(file.write("4711"))
        assertTrue(file.exists)
        assertTrue(file.matches("4711"))
        assertFalse(file.matches("4712"))
        assertFalse("4711" in readText(path)!!.take(20))
        val stat = alloc<platform.posix.stat>()
        assertEquals(0, platform.posix.stat(path, stat.ptr))
        assertEquals(0x180u, stat.st_mode and 0x1FFu)

        // The same PIN looks different the next time.
        val before = readText(path)
        file.write("4711")
        assertNotEquals(before, readText(path))
        file.remove()
        assertFalse(file.exists)
    }
}

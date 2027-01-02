package dev.kpui.examples.platform

import kotlin.test.Test
import kotlin.test.assertEquals

/** What is left of memory, as Linux says it in `/proc/meminfo`. */
class LinuxMemoryTest {
    @Test
    fun whatTheKernelCountsAsAvailableIsRead() {
        assertEquals(6_100_000L * 1024, availableIn("MemTotal:       16000000 kB\nMemFree:          200000 kB\nMemAvailable:    6100000 kB\nBuffers: 1 kB\n"))
        // A kernel before 3.14 does not say.
        assertEquals(null, availableIn("MemTotal:       16000000 kB\nMemFree:          200000 kB\n"))
    }
}
